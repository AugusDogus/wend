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

        // The music app is not installed, so only Maps is pinned.
        assertEquals(Arrays.asList("Maps"), buttons(dock));
    }

    @Test @Config(shadows = UnavailableLauncherApps.class)
    public void retryingAFailedAppListKeepsTheDockButtons() {
        TestApps.installInPackageManager(context, BuildConfig.MAPS_PACKAGE, "Maps");
        AppCatalog catalog = TestApps.loadedCatalog(context);
        Dock dock = dock(catalog, DockPins.defaults(5));

        catalog.retryIfFailed();

        assertEquals(AppCatalog.Status.LOADING, catalog.status());
        assertEquals(Arrays.asList("Maps"), buttons(dock));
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
        assertEquals(capacity, buttons.size());
        int target = Ui.dp(context, 48);
        for (View button : buttons) {
            assertTrue(button.getContentDescription() + " is " + button.getWidth() + " x " + button.getHeight() + " px",
                    button.getWidth() >= target && button.getHeight() >= target);
        }
        // The pins keep to the left half, clear of the drawer's handle at the bar's center.
        View handle = dock.getChildAt(1);
        assertEquals("All apps", handle.getContentDescription());
        View lastPin = buttons.get(buttons.size() - 1), firstPin = buttons.get(0);
        android.graphics.Rect last = new android.graphics.Rect(), first = new android.graphics.Rect();
        lastPin.getDrawingRect(last);
        dock.offsetDescendantRectToMyCoords(lastPin, last);
        firstPin.getDrawingRect(first);
        dock.offsetDescendantRectToMyCoords(firstPin, first);
        assertTrue("The last pin ends at " + last.right + " px, past the handle at " + handle.getLeft(),
                last.right <= handle.getLeft());
        // Icons sit the bar's padding in from its top, as from its left end.
        int space = Ui.dp(context, Ui.SPACE_DP);
        assertEquals(space, first.left);
        assertEquals(space, first.top);
    }

    private Dock dock(AppCatalog catalog, DockPins pins) {
        return new Dock(context, catalog, pins, new Dock.Actions() {
            @Override public void openApp(String packageName) { }
            @Override public void showApps() { }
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
