package dev.augie.wend.thermal;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage.LoadPackageParam;

/**
 * Starts Android's thermal service in the system server, as stock Android 10 does during boot.
 * Hal9k's PX6 ROM keeps the service's code but never starts it, so no {@code thermalservice} binder
 * exists, and every app whose WebView asks for the thermal status (Spotify, Qute, Gmail) crashes in
 * {@code PowerManager}. Started, the service answers with no thermal HAL present as Android does on
 * any such device: status none, listeners accepted. On a ROM that starts it, this does nothing.
 */
public final class ThermalService implements IXposedHookLoadPackage {
    private static final String TAG = "wend-thermal: ";
    private static final String SERVICE = "thermalservice";

    @Override public void handleLoadPackage(LoadPackageParam lpparam) {
        if (!"android".equals(lpparam.packageName)) return;
        try {
            // LSPosed loads modules from within startBootstrapServices, so the next step is hooked:
            // started first thing there, the service still sees the boot phases it waits for.
            XposedHelpers.findAndHookMethod("com.android.server.SystemServer", lpparam.classLoader,
                    "startOtherServices", new XC_MethodHook() {
                        @Override protected void beforeHookedMethod(MethodHookParam param) {
                            start(param.thisObject, lpparam.classLoader);
                        }
                    });
        } catch (Throwable error) {
            XposedBridge.log(TAG + "not installed; WebView apps keep crashing without the thermal service: " + error);
        }
    }

    /** Whether a {@code thermalservice} binder is registered (ServiceManager is hidden API). */
    private static boolean registered() {
        return XposedHelpers.callStaticMethod(XposedHelpers.findClass("android.os.ServiceManager", null),
                "getService", SERVICE) != null;
    }

    /** Never throws: a failure here must not stop the system server from booting. */
    private static void start(Object systemServer, ClassLoader classes) {
        try {
            if (registered()) {
                XposedBridge.log(TAG + "the system already has " + SERVICE + "; nothing to do");
                return;
            }
            Object manager = XposedHelpers.getObjectField(systemServer, "mSystemServiceManager");
            Class<?> service = XposedHelpers.findClass("com.android.server.power.ThermalManagerService", classes);
            XposedHelpers.callMethod(manager, "startService", new Class<?>[]{Class.class}, service);
            XposedBridge.log(TAG + "started " + SERVICE + ": " + registered());
        } catch (Throwable error) {
            XposedBridge.log(TAG + "could not start " + SERVICE + "; the system boots without it, as before: " + error);
        }
    }
}
