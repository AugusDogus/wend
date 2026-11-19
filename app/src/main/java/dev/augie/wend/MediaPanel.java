package dev.augie.wend;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.media.MediaDescription;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;
import android.view.Gravity;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.List;
import java.util.ArrayList;
import java.util.function.Supplier;

// Created in code with its required navigation action, never inflated from XML.
@android.annotation.SuppressLint("ViewConstructor")
final class MediaPanel extends LinearLayout {
    private final MediaSessionManager sessions;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ImageView artwork;
    private final EmbeddedVideo video;
    private final TextView title;
    private final TextView artist;
    private final TextView openApp;
    private final MediaProgress progress;
    /** The art shown, and the picture the card's glass was last tinted by; null for none. */
    private Bitmap shownArt, tintedBy;
    /** The music app whose name and icon (drawn once, as a bitmap) the card shows. */
    private String iconPackage, appLabel = "media app";
    private Bitmap appIcon;
    /** The card's glass color now, which the video's corners paint over the background too. */
    private int glass = Ui.GLASS;
    /** Moves the progress line along once a second while a track plays. */
    private final Runnable tick = this::tick;
    private final ImageButton previous;
    private final ImageButton play;
    private final ImageButton next;
    private final Supplier<String> musicApp;
    private MediaController controller;
    private MediaController videoController;
    /** Whether the selected video's card makes way for another app that plays. */
    private boolean videoAside;
    private boolean started;
    private final MediaSessionSubscriptions subscriptions = new MediaSessionSubscriptions(handler, this::refresh);
    private final MediaSessionManager.OnActiveSessionsChangedListener sessionListener = this::select;

    /** Uses the build's default music app; kept for tests and callers without a settings host. */
    MediaPanel(Activity context, Runnable openMusic, Runnable openVideo, Runnable videoPresentationEnded) {
        this(context, () -> BuildConfig.MUSIC_PACKAGE, openMusic, openVideo, videoPresentationEnded);
    }

    /**
     * @param musicApp supplies the chosen music app's package; read live, so the panel follows
     *     the setting without being rebuilt
     * @param openVideo opens the video app, as a tap on the video card does
     * @param videoPresentationEnded runs when a fullscreen or floating video has finished
     */
    MediaPanel(Activity context, Supplier<String> musicApp, Runnable openMusic, Runnable openVideo,
            Runnable videoPresentationEnded) {
        super(context);
        this.musicApp = musicApp;
        sessions = context.getSystemService(MediaSessionManager.class);
        setOrientation(VERTICAL);
        // A player: art, title and controls centered in the card, as VIVID Car Launcher lays it out.
        setGravity(Gravity.CENTER);
        setBackground(Ui.glass(context));
        int padding = Ui.dp(context, Ui.SPACE_DP);
        setPadding(padding, padding, padding, padding);
        video = new EmbeddedVideo(context, openVideo, () -> {
            if (!started) unsubscribe();
            videoPresentationEnded.run();
        });
        LayoutParams videoLayout = new LayoutParams(-1, -2);
        videoLayout.bottomMargin = Ui.dp(context, Ui.SPACE_DP);
        addView(video, videoLayout);
        artwork = new ImageView(context);
        artwork.setScaleType(ImageView.ScaleType.FIT_XY);
        artwork.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        // Sized so the whole player fits the PX6's card (372 dp tall) with a one-line title.
        int art = Ui.dp(context, 112);
        LayoutParams imageLayout = new LayoutParams(art, art);
        imageLayout.bottomMargin = Ui.dp(context, Ui.SPACE_DP);
        addView(artwork, imageLayout);
        title = Ui.text(context, "Nothing playing", 21, Ui.TEXT);
        title.setTypeface(Ui.medium());
        title.setGravity(Gravity.CENTER);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        addView(title, new LayoutParams(-1, -2));
        artist = Ui.text(context, "Choose something to play", 14, Ui.MUTED);
        artist.setGravity(Gravity.CENTER);
        artist.setSingleLine(true);
        artist.setEllipsize(TextUtils.TruncateAt.END);
        LayoutParams artistLayout = new LayoutParams(-1, -2);
        artistLayout.topMargin = Ui.dp(context, 6);
        addView(artist, artistLayout);
        progress = new MediaProgress(context);
        LayoutParams progressLayout = new LayoutParams(-1, Ui.dp(context, 3));
        progressLayout.setMargins(Ui.dp(context, Ui.SPACE_DP), Ui.dp(context, Ui.SPACE_DP), Ui.dp(context, Ui.SPACE_DP), 0);
        addView(progress, progressLayout);
        LinearLayout controls = new LinearLayout(context);
        controls.setGravity(Gravity.CENTER);
        previous = Ui.iconButton(context, Ui.Icon.PREVIOUS, "Previous track", () -> {
            if (controller != null) controller.getTransportControls().skipToPrevious();
        });
        play = Ui.iconButton(context, Ui.Icon.PLAY, "Play", () -> {
            if (controller == null) return;
            if (isPlaying(controller.getPlaybackState())) controller.getTransportControls().pause();
            else controller.getTransportControls().play();
        });
        next = Ui.iconButton(context, Ui.Icon.NEXT, "Next track", () -> {
            if (controller != null) controller.getTransportControls().skipToNext();
        });
        // Play is the big round control between the skips, white with a dark glyph.
        int round = Ui.dp(context, 60);
        play.setBackground(Ui.pressable(oval(Ui.TEXT)));
        play.setPadding(Ui.dp(context, 16), Ui.dp(context, 16), Ui.dp(context, 16), Ui.dp(context, 16));
        LayoutParams skip = new LayoutParams(Ui.dp(context, 56), Ui.dp(context, 56));
        LayoutParams middle = new LayoutParams(round, round);
        middle.setMargins(Ui.dp(context, 28), 0, Ui.dp(context, 28), 0);
        controls.addView(previous, skip);
        controls.addView(play, middle);
        controls.addView(next, new LayoutParams(skip));
        LayoutParams controlsLayout = new LayoutParams(-1, Ui.dp(context, 64));
        controlsLayout.topMargin = Ui.dp(context, Ui.SPACE_DP / 2);
        addView(controls, controlsLayout);
        openApp = Ui.action(context, "Open music", openMusic);
        openApp.setSingleLine(true);
        openApp.setEllipsize(TextUtils.TruncateAt.END);
        openApp.setTextColor(Ui.TEXT);
        openApp.setTextSize(15);
        openApp.setBackground(Ui.pressable(new SquircleDrawable(0x24FFFFFF, Ui.dp(context, 24))));
        openApp.setPadding(Ui.dp(context, 18), 0, Ui.dp(context, 24), 0);
        openApp.setCompoundDrawablePadding(Ui.dp(context, 10));
        LayoutParams openLayout = new LayoutParams(-2, Ui.dp(context, 48));
        openLayout.topMargin = Ui.dp(context, Ui.SPACE_DP / 2);
        addView(openApp, openLayout);
        render();
    }

    private static android.graphics.drawable.GradientDrawable oval(int color) {
        android.graphics.drawable.GradientDrawable shape = new android.graphics.drawable.GradientDrawable();
        shape.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        shape.setColor(color);
        return shape;
    }

    /** The moving background behind Wend: the video card's corners copy it, under the card's glass. */
    void showOver(MovingBackground background) { video.roundCorners(background, () -> glass); }

    String musicPackage() { return controller == null ? musicApp.get() : controller.getPackageName(); }

    /** The chosen music app changed: re-pick among sessions and relabel the Open button. */
    void onMusicAppChanged() {
        if (started && sessions != null) refresh();
        else render();
    }
    /** @param reached runs once the live video shows whole and receives touches */
    boolean openVideoFullscreen(Runnable open, Runnable reached) { return video.openFullscreen(open, reached); }
    /** Whether a live video presentation is showing outside its card, or about to. */
    boolean videoPresenting() { return video.presenting(); }
    void resumeVideo() { video.resume(); }
    void homeVideo() { video.home(); }
    void suspendVideo() { video.suspend(); }
    void videoOpened() { video.fullscreenOpened(); }
    /** A sheet or fullscreen Maps is about to cover the video card. */
    void videoCardCovered() { video.cardCovered(); }
    /** Nothing of Wend's covers the video card any more. */
    void videoCardShown() { video.cardShown(); }

    /** Keeps a playing video visible above fullscreen Maps; returns the card it left, or null. */
    Rect floatVideo(FloatingPlacement.Corner corner, LiveSurfaceWindow.Listener listener) {
        return video.floatAboveMaps(corner, listener);
    }
    /** @param reached runs once the video shows whole and receives touches */
    void expandVideo(Runnable reached) { video.expand(reached); }
    /** @param corner where the video floats once Maps shows, or null to end its presentation */
    void videoBeneathMaps(FloatingPlacement.Corner corner, LiveSurfaceWindow.Listener listener) {
        video.yieldToMaps(corner, listener);
    }
    void emergeVideo() { video.emergeAboveMaps(); }
    /** The video card's video pauses, such as when its floating window is closed. */
    void pauseVideo() { if (videoController != null) videoController.getTransportControls().pause(); }

    void start() {
        started = true;
        if (sessions == null) {
            title.setText(R.string.media_service_unavailable);
            artist.setText(R.string.open_music_directly);
            return;
        }
        try {
            sessions.addOnActiveSessionsChangedListener(sessionListener, null, handler);
            refresh();
            video.resume();
        } catch (SecurityException error) {
            Log.e("Wend", "MEDIA_CONTENT_CONTROL permission was not granted", error);
            title.setText(R.string.media_controls_unavailable);
            artist.setText(R.string.open_music_directly);
        }
    }

    void stop() {
        started = false;
        handler.removeCallbacks(tick);
        video.suspend();
        // A floating video still needs its session's pause, title, and end updates.
        if (!video.floating()) unsubscribe();
    }

    private void unsubscribe() {
        if (sessions != null) sessions.removeOnActiveSessionsChangedListener(sessionListener);
        subscriptions.clear();
        bind(null);
    }

    void release() { videoController = null; video.release(); }

    private void refresh() {
        if (sessions == null) return;
        try { select(sessions.getActiveSessions(null)); }
        catch (SecurityException error) {
            Log.e("Wend", "Cannot read active media sessions", error);
            bind(null);
            title.setText(R.string.media_controls_unavailable);
        }
    }

    private void select(List<MediaController> active) {
        List<MediaController> observed = active == null ? new ArrayList<>() : new ArrayList<>(active);
        // YouTube deactivates a paused session when backgrounded, although its
        // task still owns the selected video. Keep reading that session's live
        // metadata until its title clears, it is destroyed, or its task closes.
        if (videoController != null && !subscriptions.isDestroyed(videoController)
                && hasVideoTask() && observed.stream().noneMatch(candidate ->
                        EmbeddedVideo.PACKAGE.equals(candidate.getPackageName()))) {
            observed.add(videoController);
        }
        subscriptions.update(observed);
        MediaController selected = null;
        MediaController selectedVideo = null;
        MediaController playing = null;
        if (!observed.isEmpty()) {
            for (MediaController candidate : observed) {
                if (playing == null && isPlaying(candidate.getPlaybackState())) playing = candidate;
                MediaMetadata metadata = candidate.getMetadata();
                CharSequence videoTitle = metadata == null ? null : metadata.getDescription().getTitle();
                if (VideoCardState.fromMedia(candidate.getPackageName(), videoTitle, false)
                        == VideoCardState.THUMBNAIL) selectedVideo = candidate;
                if (selected == null || candidate.getPackageName().equals(musicApp.get())) selected = candidate;
            }
        }
        // Audio controls follow playback. A paused video steps aside while another app plays, so
        // the card shows one thing at a time; it is kept, and its card returns when that stops.
        if (playing != null) selected = playing;
        else if (selectedVideo != null) selected = selectedVideo;
        videoController = selectedVideo;
        videoAside = selectedVideo != null && playing != null
                && !playing.getSessionToken().equals(selectedVideo.getSessionToken());
        bind(selected);
    }

    @SuppressWarnings("deprecation")
    private boolean hasVideoTask() {
        ActivityManager manager = getContext().getSystemService(ActivityManager.class);
        if (manager == null) return false;
        for (ActivityManager.RunningTaskInfo task : manager.getRunningTasks(Integer.MAX_VALUE)) {
            if (task.baseActivity != null && EmbeddedVideo.PACKAGE.equals(task.baseActivity.getPackageName())) return true;
        }
        return false;
    }

    private void bind(MediaController selected) {
        if (controller != null && selected != null
                && controller.getSessionToken().equals(selected.getSessionToken())) {
            render();
            return;
        }
        controller = selected;
        render();
    }

    private void render() {
        PlaybackState playback = controller == null ? null : controller.getPlaybackState();
        boolean playing = isPlaying(playback);
        boolean youTube = controller != null && EmbeddedVideo.PACKAGE.equals(controller.getPackageName());
        MediaMetadata metadata = controller == null ? null : controller.getMetadata();
        MediaDescription description = metadata == null ? null : metadata.getDescription();
        CharSequence track = description == null ? null : description.getTitle();
        CharSequence subtitle = description == null ? null : description.getSubtitle();
        title.setText(TextUtils.isEmpty(track) ? "Nothing playing" : track);
        artist.setText(TextUtils.isEmpty(subtitle) ? "Choose something to play" : subtitle);
        Bitmap bitmap = description == null ? null : description.getIconBitmap();
        if (bitmap == null && metadata != null) bitmap = metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
        MediaMetadata videoMetadata = videoController == null ? null : videoController.getMetadata();
        MediaDescription videoDescription = videoMetadata == null ? null : videoMetadata.getDescription();
        PlaybackState videoPlayback = videoController == null ? null : videoController.getPlaybackState();
        VideoCardState videoState = videoAside ? VideoCardState.HIDDEN : VideoCardState.fromMedia(
                videoController == null ? null : videoController.getPackageName(),
                videoDescription == null ? null : videoDescription.getTitle(),
                videoPlayback != null && videoPlayback.getState() == PlaybackState.STATE_PLAYING);
        Bitmap videoArt = videoDescription == null ? null : videoDescription.getIconBitmap();
        if (videoArt == null && videoMetadata != null) videoArt = videoMetadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
        // The card's play control promises only what the session can do: YouTube's stopped,
        // deactivated session cannot play from here, and a tap on the card opens the video.
        long videoActions = videoPlayback == null ? 0 : videoPlayback.getActions();
        VideoCardCover.Control control = videoState == VideoCardState.THUMBNAIL
                && (videoActions & (PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PLAY_PAUSE)) != 0
                ? VideoCardCover.Control.PLAY : VideoCardCover.Control.NONE;
        video.update(videoState, control, videoDescription == null ? null : videoDescription.getTitle(), videoArt);
        MediaController videoSession = videoController;
        FloatingMenu.Playback floating = videoState == VideoCardState.HIDDEN ? FloatingMenu.Playback.NONE
                : FloatingMenu.Playback.of(videoPlayback);
        video.playback(floating, () -> {
            Log.i("WendVideo", "Floating control " + (floating == FloatingMenu.Playback.PLAYING ? "pause" : "play")
                    + " for " + (videoSession == null ? "no session" : videoSession.getPackageName()));
            if (videoSession == null) return;
            if (floating == FloatingMenu.Playback.PLAYING) videoSession.getTransportControls().pause();
            else videoSession.getTransportControls().play();
        });
        PackageManager pm = getContext().getPackageManager();
        String label;
        if (!musicPackage().equals(iconPackage)) {
            iconPackage = musicPackage();
            appIcon = null;
            try {
                android.content.pm.ApplicationInfo info = pm.getApplicationInfo(iconPackage, 0);
                appLabel = pm.getApplicationLabel(info).toString();
                appIcon = Ui.bitmap(pm.getApplicationIcon(info), Ui.dp(getContext(), 64));
            } catch (PackageManager.NameNotFoundException error) {
                appLabel = "media app";
            }
        }
        label = appLabel;
        boolean showsVideo = youTube || videoState != VideoCardState.HIDDEN;
        if (showsVideo) {
            artwork.setVisibility(GONE);
            artwork.setImageDrawable(null);
        } else if (bitmap != null) {
            artwork.setVisibility(VISIBLE);
            artwork.setScaleType(ImageView.ScaleType.FIT_XY);
            artwork.setPadding(0, 0, 0, 0);
            artwork.setBackground(null);
            if (shownArt != bitmap) artwork.setImageDrawable(Ui.inner(getContext(), 0).picture(bitmap));
        } else {
            // Nothing to show: the music app's own icon in the art's place, so the card keeps its shape.
            artwork.setVisibility(VISIBLE);
            artwork.setScaleType(ImageView.ScaleType.FIT_CENTER);
            int inset = Ui.dp(getContext(), 30);
            artwork.setPadding(inset, inset, inset, inset);
            artwork.setBackground(Ui.inner(getContext(), 0x1AFFFFFF));
            // The app's icon cut to the same continuous corners, at an icon's proportions ({@link Ui#ICON_CORNER}).
            artwork.setImageDrawable(appIcon == null ? null
                    : new SquircleDrawable(0, Ui.dp(getContext(), 52) * Ui.ICON_CORNER).picture(appIcon));
        }
        shownArt = showsVideo ? null : bitmap;
        // The card takes on a little of what it shows, as VIVID's does.
        Bitmap shown = videoState != VideoCardState.HIDDEN ? videoArt : bitmap;
        if (shown != tintedBy) {
            tintedBy = shown;
            glass = shown == null ? Ui.GLASS : Ui.tintedGlass(averageColor(shown), .3f);
            setBackground(Ui.glass(getContext(), glass));
            video.invalidateCorners();
        }
        openApp.setText(label);
        openApp.setContentDescription("Open " + label);
        if (appIcon != null) {
            int size = Ui.dp(getContext(), 24);
            SquircleDrawable small = new SquircleDrawable(0, size * Ui.ICON_CORNER).picture(appIcon);
            small.setBounds(0, 0, size, size);
            openApp.setCompoundDrawablesRelative(small, null, null, null);
        } else {
            openApp.setCompoundDrawablesRelative(null, null, null, null);
        }
        play.setImageDrawable(new Ui.Symbol(playing ? Ui.Icon.PAUSE : Ui.Icon.PLAY, Ui.BACKGROUND));
        long duration = metadata == null ? 0 : metadata.getLong(MediaMetadata.METADATA_KEY_DURATION);
        float played = youTube || videoState != VideoCardState.HIDDEN ? -1
                : MediaProgress.played(playback, duration, android.os.SystemClock.elapsedRealtime());
        progress.setVisibility(played < 0 ? INVISIBLE : VISIBLE);
        progress.show(Math.max(0, played));
        handler.removeCallbacks(tick);
        if (playing && played >= 0 && started) handler.postDelayed(tick, 1000);
        play.setContentDescription(playing ? "Pause" : "Play");
        long actions = playback == null ? 0 : playback.getActions();
        enable(play, (actions & (PlaybackState.ACTION_PLAY_PAUSE
                | (playing ? PlaybackState.ACTION_PAUSE : PlaybackState.ACTION_PLAY))) != 0);
        enable(previous, (actions & PlaybackState.ACTION_SKIP_TO_PREVIOUS) != 0);
        enable(next, (actions & PlaybackState.ACTION_SKIP_TO_NEXT) != 0);
    }

    /** @return the picture's average color, which its glass tint takes from */
    static int averageColor(Bitmap picture) {
        Bitmap one = Bitmap.createScaledBitmap(picture, 1, 1, true);
        int color = one.getPixel(0, 0);
        if (one != picture) one.recycle();
        return color;
    }

    private void tick() {
        if (started) render();
    }

    private static boolean isPlaying(PlaybackState state) {
        return state != null && (state.getState() == PlaybackState.STATE_PLAYING
                || state.getState() == PlaybackState.STATE_BUFFERING
                || state.getState() == PlaybackState.STATE_CONNECTING);
    }

    private static void enable(ImageButton button, boolean enabled) {
        button.setEnabled(enabled);
        button.setAlpha(enabled ? 1 : 0.3f);
    }
}
