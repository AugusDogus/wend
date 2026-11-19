package dev.augie.wend;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 29)
public class DockTest {
    private final Context context = RuntimeEnvironment.getApplication();

    @Test @Config(shadows = UnavailableLauncherApps.class)
    public void aFailedAppListStillShowsTheInstalledPins() {
        TestApps.installInPackageManager(context, BuildConfig.MAPS_PACKAGE, "Maps");
        AppCatalog catalog = TestApps.loadedCatalog(context);
        assertEquals(AppCatalog.Status.FAILED, catalog.status());

        Dock dock = dock(catalog, DockPins.defaults(5));

        // The music app is not installed, so only Maps is pinned, before Settings at the bar's end.
        assertEquals(Arrays.asList("Maps", "Settings"), buttons(dock));
    }

    @Test @Config(shadows = UnavailableLauncherApps.class)
    public void retryingAFailedAppListKeepsTheDockButtons() {
        TestApps.installInPackageManager(context, BuildConfig.MAPS_PACKAGE, "Maps");
        AppCatalog catalog = TestApps.loadedCatalog(context);
        Dock dock = dock(catalog, DockPins.defaults(5));

        catalog.retryIfFailed();

        assertEquals(AppCatalog.Status.LOADING, catalog.status());
        assertEquals(Arrays.asList("Maps", "Settings"), buttons(dock));
    }

    @Test @Config(qualifiers = "hdpi")
    public void aFullDockFitsThePx6ScreenWith48dpTargets() {
        int capacity = DockLayout.pinCapacity(853);
        List<String> packages = new ArrayList<>();
        for (int i = 0; i < capacity; i++) {
            String packageName = "com.app" + i + ".launcher";
            TestApps.install(context, packageName, "App " + i);
            packages.add(packageName);
        }
        Dock dock = dock(TestApps.loadedCatalog(context), DockPins.parse(String.join(",", packages), capacity));
        // The bar spans the 853 dp screen inside its margins.
        int width = Ui.dp(context, 853 - 2 * Ui.MARGIN_DP), height = Ui.dp(context, DockLayout.BAR_DP);

        dock.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        dock.layout(0, 0, width, height);

        List<View> buttons = imageButtons(dock);
        assertEquals(capacity + 1, buttons.size());
        int target = Ui.dp(context, 48);
        for (View button : buttons) {
            assertTrue(button.getContentDescription() + " is " + button.getWidth() + " x " + button.getHeight() + " px",
                    button.getWidth() >= target && button.getHeight() >= target);
        }
        // The pins are centered between the bar's ends, the clock's and Settings', and clear of both.
        int side = Ui.dp(context, DockLayout.SIDE_DP), space = Ui.dp(context, Ui.SPACE_DP);
        android.graphics.Rect first = place(dock, buttons.get(0)), last = place(dock, buttons.get(capacity - 1));
        android.graphics.Rect settings = place(dock, buttons.get(capacity));
        assertEquals("Settings", buttons.get(capacity).getContentDescription());
        assertTrue("Pins clear the clock's end", first.left >= space + side);
        assertTrue("Pins clear Settings' end", last.right <= width - space - side);
        assertEquals("Centered", first.left - space - side, width - space - side - last.right, 1);
        assertEquals("Settings' glyph ends the bar's padding from its right", width - space,
                settings.right - buttons.get(capacity).getPaddingRight());
        assertEquals("Icons sit the bar's padding from its top", space, first.top);
    }

    private static android.graphics.Rect place(android.view.ViewGroup parent, View child) {
        android.graphics.Rect rect = new android.graphics.Rect();
        child.getDrawingRect(rect);
        parent.offsetDescendantRectToMyCoords(child, rect);
        return rect;
    }

    private Dock dock(AppCatalog catalog, DockPins pins) {
        return new Dock(context, catalog, pins, new Dock.Actions() {
            @Override public void openApp(String packageName) { }
            @Override public void showApps() { }
            @Override public void dragApps(float up) { }
            @Override public void releaseApps(float upVelocity) { }
            @Override public void showSettings() { }
        });
    }

    /** The dock's buttons top to bottom, by their spoken labels. */
    private static List<String> buttons(View dock) {
        List<String> labels = new ArrayList<>();
        for (View button : imageButtons(dock)) labels.add(String.valueOf(button.getContentDescription()));
        return labels;
    }

    private static List<View> imageButtons(View view) {
        List<View> buttons = new ArrayList<>();
        if (view instanceof ImageButton) buttons.add(view);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) buttons.addAll(imageButtons(group.getChildAt(i)));
        }
        return buttons;
    }
}
