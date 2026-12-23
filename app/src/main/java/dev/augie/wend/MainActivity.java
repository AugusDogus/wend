package dev.augie.wend;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

public final class MainActivity extends Activity {
    private MapPanel maps;
    private MediaPanel media;
    private LinearLayout content;
    private LauncherSettings settings;
    private Dock dock;
    private int dockCapacity;
    private static final int HUG_PINS = 3;
    private FrostedBackdrop backdrop;
    private MovingBackground background;
    private AppDrawer drawer;
    private SettingsSheet settingsSheet;
    private boolean resumed;
    private final LiveSurfaceWindow.Listener floatingVideo = new LiveSurfaceWindow.Listener() {
        @Override public void settled(FloatingPlacement.Corner corner) {
            settings.setFloatingVideoCorner(corner);
        }
        @Override public void fullscreen() { swapToVideo(); }
        // It returns to its card paused, as closing Android's PiP stops the video.
        @Override public void closed() { media.pauseVideo(); }
    };
    private final LiveSurfaceWindow.Listener floatingMaps = new LiveSurfaceWindow.Listener() {
        @Override public void settled(FloatingPlacement.Corner corner) {
            settings.setFloatingMapsCorner(corner);
        }
        @Override public void fullscreen() { swapToMaps(); }
        // Maps keeps navigating in its panel; its window's end returns it there.
        @Override public void closed() { }
    };

    @Override public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        settings = new LauncherSettings(getSharedPreferences(LauncherSettings.PREFERENCES, MODE_PRIVATE));
        AppCatalog.get(this); // Loads apps in the background so the drawer opens with them.
        // The wheel's voice key calls Grok (GrokWheel); without the unit's MCU, nothing.
        GrokWheel.start(this, HeadUnit.mcu());
        // While Maps speaks its guidance, Grok's calls do not hear it (GuidanceVoice).
        GuidanceVoice.start(this);
        MapsTrips.ask(this);
        backdrop = new FrostedBackdrop(this);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        hideSystemBars();
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        // The moving background is behind everything; the still gradient shows until its first frame.
        FrameLayout screen = new FrameLayout(this);
        screen.setBackground(Ui.wallpaper());
        background = new MovingBackground(this);
        screen.addView(background, new FrameLayout.LayoutParams(-1, -1));
        int inset = BuildConfig.WINDOWED_MAPS ? getResources().getDimensionPixelSize(
                getResources().getIdentifier("status_bar_height", "dimen", "android")) : 0;
        root.setPadding(0, inset, 0, 0);
        dockCapacity = dockCapacity(this);
        dock = new Dock(this, AppCatalog.get(this), settings.dockPins(dockCapacity), new Dock.Actions() {
            @Override public void openApp(String packageName) { AppLaunch.open(MainActivity.this, packageName); }
            @Override public void showApps() { MainActivity.this.showApps(); }
            @Override public void dragApps(float up) {
                if (!drawer().following()) media.videoCardCovered();
                drawer().follow(up);
            }
            @Override public void releaseApps(float upVelocity) { drawer().release(upVelocity); }
            @Override public void showSettings() { MainActivity.this.showSettings(); }
        });
        // Glass cards over the moving background: Maps and media side by side, the dock bar below.
        int margin = Ui.dp(this, Ui.MARGIN_DP);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.HORIZONTAL);
        content.setPadding(margin, margin, margin, 0);
        root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout.LayoutParams bar = new LinearLayout.LayoutParams(-1, Ui.dp(this, DockLayout.BAR_DP));
        bar.setMargins(margin, Ui.dp(this, Ui.CARD_GAP_DP), margin, margin);
        root.addView(dock, bar);
        rootLayout = root;
        dockBar = bar;
        maps = BuildConfig.WINDOWED_MAPS ? new WindowedMaps(this) : new EmbeddedMaps(this, settings::resumeGuidance);
        maps.showOver(background);
        media = new MediaPanel(this, settings::musicApp, this::openMusic, this::openVideo,
                () -> maps.returnFromFloating());
        media.showOver(background);
        dock.showOver(background);
        // The dock and the map side are places in the car, not reading order, so the row of
        // panels never mirrors; each panel still lays out its own content for the locale.
        root.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        for (View panel : new View[]{dock, maps, media}) panel.setLayoutDirection(View.LAYOUT_DIRECTION_LOCALE);
        screen.addView(root, new FrameLayout.LayoutParams(-1, -1));
        arrangePanels();
        content.postDelayed(checkVariant, 1000);
        setContentView(screen);
        // Build the sheets and their tiles when the launcher is idle, not on the first tap.
        Looper.myQueue().addIdleHandler(() -> {
            if (drawer == null && !isDestroyed()) drawer = new AppDrawer(this, AppCatalog.get(this), settings, backdrop, this::showSettings);
            return false;
        });
        Looper.myQueue().addIdleHandler(() -> {
            if (settingsSheet == null && !isDestroyed()) settingsSheet = createSettingsSheet();
            return false;
        });
    }

    private static int dockCapacity(Activity activity) {
        // PROTOTYPE: Hug's dock fits three pins and its Apps tile between the trip and the clock.
        if (HomeStage.Variant.of(systemProperty("debug.wend.home")) == HomeStage.Variant.FUSED_HUG) return HUG_PINS;
        DisplayMetrics real = new DisplayMetrics();
        activity.getWindowManager().getDefaultDisplay().getRealMetrics(real);
        // The launcher is landscape-only, so the dock bar spans the display's longer side.
        int width = Math.max(real.widthPixels, real.heightPixels);
        return DockLayout.pinCapacity(Math.round(width / real.density));
    }

    private void showApps() {
        media.videoCardCovered();
        drawer().show();
    }

    private void openMusic() { AppLaunch.open(this, media.musicPackage()); }

    /** The video card's app, even while another app owns the media controls. */
    private void openVideo() { AppLaunch.open(this, EmbeddedVideo.PACKAGE); }

    /**
     * The floating video grows over fullscreen Maps. Hidden beneath it, Maps returns to its
     * panel's display and Wend comes forward; Maps then emerges floating when allowed.
     */
    private void swapToVideo() {
        media.expandVideo(() -> maps.returnBeneathVideo(settings.floatingMaps()
                ? () -> floatMaps(LiveSurfaceWindow.Entry.EMERGING) : null));
    }

    void openMapsFullscreen() {
        // Maps sweeps over the card before Wend stops.
        media.videoCardCovered();
        maps.openFullscreen(new MapPanel.Covering() {
            @Override public Rect starting() {
                // An app that came to the front while Maps prepared has paused Wend, before
                // the video could watch for it: nothing floats above that app.
                FloatingPlacement.Corner corner = resumed ? videoCorner() : null;
                return corner == null ? null : media.floatVideo(corner, floatingVideo);
            }
            // Wend still shows: a video that floated for Maps returns to its card.
            @Override public void abandoned() { media.homeVideo(); media.videoCardShown(); }
        });
    }

    /** Where the video floats over fullscreen Maps, or null when it should not float. */
    private FloatingPlacement.Corner videoCorner() {
        return settings.floatingVideo() ? settings.floatingVideoCorner() : null;
    }

    /**
     * Floating Maps takes the screen as fullscreen Maps. Under a frozen frame, the fullscreen video
     * steps aside, then emerges floating above Maps when allowed.
     */
    private void swapToMaps() {
        maps.openFullscreenFromFloating(new MapPanel.Takeover() {
            @Override public void covered() { media.videoBeneathMaps(videoCorner(), floatingVideo); }
            @Override public void revealed() { media.emergeVideo(); }
            // Above the video app Wend is stopped, and the video stays where it is.
            @Override public void failed() { if (resumed) media.homeVideo(); }
        });
    }

    /** Live video expands from its card; Maps then leaves its panel for a corner above it. */
    boolean openVideoFullscreen(Runnable open) {
        if (!media.openVideoFullscreen(open, () -> { })) return false;
        if (media.videoPresenting()) floatMaps(LiveSurfaceWindow.Entry.FROM_CARD);
        return true;
    }

    private void floatMaps(LiveSurfaceWindow.Entry entry) {
        if (settings.floatingMaps()) maps.floatAboveVideo(settings.floatingMapsCorner(), floatingMaps, entry);
    }

    // A virtual display can keep Home started behind another fullscreen app on Android 10.
    // Remove native Maps overlays explicitly instead of relying on onStop.
    void externalAppOpening() { maps.suspend(); media.suspendVideo(); }
    void externalAppFailed() { maps.resume(); media.resumeVideo(); }

    /**
     * Wend opens the video app itself on the main display (a paused or unavailable preview,
     * or no live video): live Maps floats above it when allowed, as above the live video.
     */
    void videoAppOpening() {
        externalAppOpening();
        if (settings.floatingMaps()) maps.floatAboveVideoApp(settings.floatingMapsCorner(), floatingMaps);
    }
    void videoOpened() { media.videoOpened(); }

    /** PROTOTYPE: Home laid out another way ({@link HomeStage}), from {@code debug.wend.home}, checked each second. */
    private HomeStage stage;
    private LinearLayout rootLayout;
    private LinearLayout.LayoutParams dockBar;
    private final Runnable checkVariant = new Runnable() {
        @Override public void run() {
            HomeStage.Variant wanted = HomeStage.Variant.of(systemProperty("debug.wend.home"));
            HomeStage.Variant now = stage == null || stage.getVisibility() != View.VISIBLE ? HomeStage.Variant.NONE : stage.variant();
            if (wanted != now) {
                android.util.Log.i("WendHome", "Home layout " + now + " -> " + wanted);
                arrangePanels();
            }
            content.postDelayed(this, 1000);
        }
    };

    private static String systemProperty(String name) {
        try {
            return (String) Class.forName("android.os.SystemProperties").getMethod("get", String.class, String.class).invoke(null, name, "");
        } catch (ReflectiveOperationException | RuntimeException none) {
            return "";
        }
    }

    private void arrangePanels() {
        HomeStage.Variant variant = HomeStage.Variant.of(systemProperty("debug.wend.home"));
        if (variant != HomeStage.Variant.NONE) {
            content.removeAllViews();
            if (dock.getParent() == rootLayout) rootLayout.removeView(dock);
            if (stage == null) {
                stage = new HomeStage(this, maps, media, dock);
                stage.grokCard.showOver(background);
                ((FrameLayout) rootLayout.getParent()).addView(stage, new FrameLayout.LayoutParams(-1, -1));
            }
            // Its corners, as Home's own layout gives them, when Wend starts in the stage.
            maps.setInnerCorners(settings.mapSide() == LauncherSettings.MapSide.RIGHT);
            rootLayout.setVisibility(View.GONE);
            stage.setVisibility(View.VISIBLE);
            stage.show(variant, settings.mapSide() == LauncherSettings.MapSide.RIGHT);
            return;
        }
        if (stage != null) {
            stage.release();
            stage.setVisibility(View.GONE);
            if (dock.getParent() == null) rootLayout.addView(dock, dockBar);
            rootLayout.setVisibility(View.VISIBLE);
        }
        content.removeAllViews();
        int percent = settings.mapWidth().percent;
        LinearLayout.LayoutParams mapLayout = new LinearLayout.LayoutParams(0, -1, percent);
        LinearLayout.LayoutParams mediaLayout = new LinearLayout.LayoutParams(0, -1, 100 - percent);
        boolean mapsOnRight = settings.mapSide() == LauncherSettings.MapSide.RIGHT;
        maps.setInnerCorners(mapsOnRight);
        // The two cards keep a gap between them, where the background shows.
        (mapsOnRight ? mapLayout : mediaLayout).leftMargin = Ui.dp(this, Ui.CARD_GAP_DP);
        if (mapsOnRight) {
            content.addView(media, mediaLayout);
            content.addView(maps, mapLayout);
        } else {
            content.addView(maps, mapLayout);
            content.addView(media, mediaLayout);
        }
    }

    private AppDrawer drawer() {
        if (drawer == null) drawer = new AppDrawer(this, AppCatalog.get(this), settings, backdrop, this::showSettings);
        return drawer;
    }

    private void showSettings() {
        media.videoCardCovered();
        if (settingsSheet == null) settingsSheet = createSettingsSheet();
        settingsSheet.show();
    }

    private SettingsSheet createSettingsSheet() {
        SettingsSheet.Host host = new SettingsSheet.Host() {
            @Override public void onLayoutChanged() { arrangePanels(); }
            @Override public void onDockChanged(DockPins pins) { dock.setPins(pins); }
            @Override public void onMusicAppChanged() { media.onMusicAppChanged(); }
        };
        return new SettingsSheet(this, backdrop, AppCatalog.get(this), settings, dockCapacity, host);
    }

    @Override protected void onStart() {
        super.onStart();
        overridePendingTransition(0, 0);
        maps.resume();
        media.start();
        background.active(true);
    }
    @Override protected void onResume() { super.onResume(); resumed = true; }
    @Override protected void onPause() { resumed = false; super.onPause(); }
    @Override protected void onStop() {
        if (drawer != null) drawer.dismiss();
        if (settingsSheet != null) settingsSheet.dismiss();
        maps.suspend();
        media.stop();
        background.active(false);
        super.onStop();
    }
    @Override protected void onDestroy() {
        if (drawer != null) drawer.release();
        if (settingsSheet != null) settingsSheet.release();
        backdrop.release();
        dock.release();
        media.release();
        maps.release();
        super.onDestroy();
    }
    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        String requested = intent.getStringExtra(CarControls.OPEN_APP);
        if (requested != null) {
            // An agent opens an app, as a tap in the drawer does.
            if (drawer != null) drawer.close();
            if (settingsSheet != null) settingsSheet.close();
            AppLaunch.open(this, requested);
            return;
        }
        if (intent.getBooleanExtra(CarControls.SHOW_APPS, false)) {
            if (settingsSheet != null) settingsSheet.close();
            showApps();
            return;
        }
        // Home slides an open sheet away.
        if (drawer != null) drawer.close();
        if (settingsSheet != null) settingsSheet.close();
        hideSystemBars();
        // Moving an embedded task fullscreen can leave Home started. Its return intent
        // must restore Maps even when Android does not deliver another onStart.
        // Floating Maps lands over its panel first; the fullscreen video then shrinks into its
        // card below it, and the end of that presentation hands Maps back to its panel.
        // Together: the video starts shrinking now, not once Maps has landed.
        if (media.videoPresenting()) media.homeVideo();
        maps.home(() -> {
            media.homeVideo();
            if (!media.videoPresenting()) maps.returnFromFloating();
        });
    }
    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (!hasFocus) return;
        hideSystemBars();
        // A sheet that covered the card has closed.
        media.videoCardShown();
    }
    @Override public void onBackPressed() { hideSystemBars(); }

    private void hideSystemBars() {
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }
}
