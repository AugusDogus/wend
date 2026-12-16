package dev.augie.wend.mapsbridge;

import android.content.Context;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.os.Process;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;

/**
 * Wend's own drawing code, loaded from Wend's APK into Maps' process (its classes by a loader of
 * this bridge's, its resources by its package), so the row Maps draws for
 * Wend ({@link WendRow}) is drawn by the very code that draws Wend's: its glass, continuous
 * corners, icon shape, clock and trip card. Package-private members of Wend's are reached by
 * reflection; a Wend that lacks one fails to load here, and Wend then draws its own row.
 *
 * <p>A copy of Wend's {@code MapsGuidance} lives in this class loader, fed the guidance this
 * bridge reports to Wend ({@link #guidance}), so the trip card here shows what Wend's would.
 * Main thread.
 */
final class WendCode {
    static final String WEND = "dev.augie.wend";
    /** The tag of the dock's Apps tile, which opens Wend's drawer, among the pins' packages. */
    static final Object APPS = new Object();

    /** Wend's package, with its code; its views are made in it, so they take Wend's resources. */
    final Context context;
    /** When the Wend loaded here was installed: a newer install is loaded again. */
    final long installed;
    private final ClassLoader code;
    final int space, cardRadius, innerRadius, button, gap;
    private final Method dp, glass, ripple, render, appIcon, clock, clockIn, appsTile, askToEnd, askingToEnd, hold, card, reported;

    private WendCode(Context maps) throws ReflectiveOperationException, PackageManager.NameNotFoundException {
        // Wend's resources by its package, but its classes from its APK by a loader of this one's:
        // a package's code included in a process makes Android kill that process whenever the
        // package is updated, and Maps would close, its guidance with it, at each install of Wend.
        context = maps.createPackageContext(WEND, Context.CONTEXT_IGNORE_SECURITY);
        android.content.pm.ApplicationInfo wend = maps.getPackageManager().getApplicationInfo(WEND, 0);
        installed = installed(maps);
        code = new dalvik.system.PathClassLoader(wend.sourceDir, Context.class.getClassLoader());
        dp = method("Ui", "dp", Context.class, int.class);
        glass = method("Ui", "glass", Context.class);
        ripple = method("Ui", "ripple", Context.class, int.class);
        appIcon = method("Ui", "appIcon", Context.class, Bitmap.class, float.class);
        render = method("AppIcon", "render", Drawable.class, int.class);
        clock = method("Dock", "clock", Context.class, int.class, int.class);
        clockIn = method("HomeStage", "clockIn", Context.class, View.class, boolean.class);
        appsTile = method("Dock", "appsTile", Context.class);
        askToEnd = method("GuidanceCard", "askToEnd", boolean.class);
        askingToEnd = method("GuidanceCard", "askingToEnd");
        hold = method("GuidanceCard", "hold", boolean.class);
        card = method("GuidanceCard", "card");
        reported = method("MapsGuidance", "reportedByMaps", Bundle.class);
        space = px(constant("Ui", "SPACE_DP"));
        cardRadius = px(constant("Ui", "CARD_RADIUS_DP"));
        innerRadius = px(constant("Ui", "INNER_RADIUS_DP"));
        button = px(constant("DockLayout", "BUTTON_DP"));
        gap = px(constant("DockLayout", "GAP_DP"));
    }

    /** Wend's code, or a reason it could not be loaded. */
    static WendCode load(Context maps) throws ReflectiveOperationException, PackageManager.NameNotFoundException {
        return new WendCode(maps);
    }

    /** When Wend was last installed, as Android says now. */
    static long installed(Context maps) throws PackageManager.NameNotFoundException {
        return maps.getPackageManager().getPackageInfo(WEND, 0).lastUpdateTime;
    }

    private Method method(String type, String name, Class<?>... params) throws ReflectiveOperationException {
        Method method = code.loadClass(WEND + "." + type).getDeclaredMethod(name, params);
        method.setAccessible(true);
        return method;
    }

    private int constant(String type, String name) throws ReflectiveOperationException {
        Field field = code.loadClass(WEND + "." + type).getDeclaredField(name);
        field.setAccessible(true);
        return field.getInt(null);
    }

    private int px(int dps) throws ReflectiveOperationException { return (int) dp.invoke(null, context, dps); }

    private static IllegalStateException broken(String what, ReflectiveOperationException error) {
        return new IllegalStateException("Wend's " + what + " failed in Maps' process; Wend's row there stops drawing", error);
    }

    /** {@code HomeStage.clockIn(context, Dock.clock(context, 24, 13), true)}: Hug's clock in its glass. */
    View clockChip() throws ReflectiveOperationException {
        View time = (View) clock.invoke(null, context, 24, 13);
        return (View) clockIn.invoke(null, context, time, true);
    }

    /** Wend's trip card ({@code GuidanceCard.Shape.TRIP} over the map), with the press ripple Hug gives it. */
    View tripCard() throws ReflectiveOperationException {
        Class<?> type = code.loadClass(WEND + ".GuidanceCard");
        Class<?> shape = code.loadClass(WEND + ".GuidanceCard$Shape");
        Object trip = shape.getMethod("valueOf", String.class).invoke(null, "TRIP");
        java.lang.reflect.Constructor<?> make = type.getDeclaredConstructor(Context.class, shape, boolean.class);
        make.setAccessible(true);
        View card = (View) make.newInstance(context, trip, true);
        card.setForeground((Drawable) ripple.invoke(null, context, constant("Ui", "CARD_RADIUS_DP")));
        return card;
    }

    /** Sets the trip card's {@code changed} hook, called as Maps' guidance starts, changes or ends. */
    void onTripChanged(View trip, Runnable changed) throws ReflectiveOperationException {
        Field field = trip.getClass().getDeclaredField("changed");
        field.setAccessible(true);
        field.set(trip, changed);
    }

    boolean routed(View trip) {
        try { return card.invoke(trip) != null; }
        catch (ReflectiveOperationException error) { throw broken("GuidanceCard.card", error); }
    }

    void askToEnd(View trip, boolean ask) {
        try { askToEnd.invoke(trip, ask); }
        catch (ReflectiveOperationException error) { throw broken("GuidanceCard.askToEnd", error); }
    }

    boolean askingToEnd(View trip) {
        try { return (boolean) askingToEnd.invoke(trip); }
        catch (ReflectiveOperationException error) { throw broken("GuidanceCard.askingToEnd", error); }
    }

    void hold(View trip, boolean keep) {
        try { hold.invoke(trip, keep); }
        catch (ReflectiveOperationException error) { throw broken("GuidanceCard.hold", error); }
    }

    /** Maps' guidance, as this bridge reports it to Wend, for the trip card here. */
    void guidance(Bundle report) {
        try { reported.invoke(null, report); }
        catch (ReflectiveOperationException error) { throw broken("MapsGuidance.reportedByMaps", error); }
    }

    /**
     * The dock as Hug shapes it ({@code Dock.Shape.PINS}): glass, a row inset by the padding, the
     * pins centered between two spacers, each a button with the app's icon rendered and shaped as
     * Wend's {@code AppCatalog} and {@code Dock.bind} do. Apps not installed are left out, as there.
     */
    View dock(List<String> packages) throws ReflectiveOperationException {
        FrameLayout dock = new FrameLayout(context);
        dock.setBackground((Drawable) glass.invoke(null, context));
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(new View(context), new LinearLayout.LayoutParams(0, 1, 1));
        LinearLayout slots = new LinearLayout(context);
        slots.setOrientation(LinearLayout.HORIZONTAL);
        slots.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(slots, new LinearLayout.LayoutParams(-2, -1));
        row.addView(new View(context), new LinearLayout.LayoutParams(0, 1, 1));
        FrameLayout.LayoutParams inset = new FrameLayout.LayoutParams(-1, -1);
        inset.setMargins(space, space, space, space);
        dock.addView(row, inset);
        LauncherApps launcher = context.getSystemService(LauncherApps.class);
        int iconSize = px(constant("AppCatalog", "ICON_DP")), densityDpi = context.getResources().getDisplayMetrics().densityDpi;
        for (String name : packages) {
            List<LauncherActivityInfo> activities = launcher.getActivityList(name, Process.myUserHandle());
            if (activities.isEmpty()) continue;
            Bitmap icon = (Bitmap) render.invoke(null, activities.get(0).getBadgedIcon(densityDpi), iconSize);
            ImageButton pin = new ImageButton(context);
            pin.setScaleType(ImageView.ScaleType.FIT_XY);
            pin.setBackground(null);
            pin.setPadding(0, 0, 0, 0);
            pin.setForeground((Drawable) ripple.invoke(null, context, constant("Ui", "INNER_RADIUS_DP")));
            pin.setImageDrawable((Drawable) appIcon.invoke(null, context, icon, (float) innerRadius));
            pin.setTag(name);
            LinearLayout.LayoutParams slot = new LinearLayout.LayoutParams(button, button);
            if (slots.getChildCount() > 0) slot.leftMargin = gap;
            slots.addView(pin, slot);
        }
        // Wend's Apps tile, after the pins as in Wend's dock.
        View tile = (View) appsTile.invoke(null, context);
        tile.setTag(APPS);
        LinearLayout.LayoutParams slot = new LinearLayout.LayoutParams(button, button);
        if (slots.getChildCount() > 0) slot.leftMargin = gap;
        slots.addView(tile, slot);
        return dock;
    }

    /** The pin buttons of a {@link #dock}, in order; each's tag is its package, the Apps tile's {@link #APPS}. */
    static LinearLayout slots(View dock) {
        LinearLayout row = (LinearLayout) ((FrameLayout) dock).getChildAt(0);
        return (LinearLayout) row.getChildAt(1);
    }
}
