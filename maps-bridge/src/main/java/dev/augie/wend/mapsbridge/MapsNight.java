package dev.augie.wend.mapsbridge;

import android.content.Context;
import android.util.Log;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Properties;
import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.MethodData;

/**
 * Keeps Maps' navigation in its night colors while Maps is in Wend's card. Maps switches its map
 * and its guidance screens to day colors in daylight ("Color scheme: Automatic"), and its day
 * screens draw dark text for white panels, which Wend's dark glass ({@link PanelStyle}) makes
 * unreadable. Maps decides in its navigation night mode controller, found by the name it gives
 * itself in its debug dump: its yes-or-no answers (night time, in a tunnel, forced to night) all
 * say yes while Maps is in the card, as if its color scheme were set to Night; in fullscreen Maps
 * decides as before.
 */
final class MapsNight {
    private static final String DUMP_NAME = "GmmNavigationNightModeController";
    /** Bump when what is searched for changes, so caches of an older search are not trusted. */
    private static final int CACHE_VERSION = 1;

    private MapsNight() { }

    /** Finds Maps' night mode controller, once per Maps build, and hooks it. Off the main thread. */
    static void install(Context maps, String apk) throws ReflectiveOperationException {
        File apkFile = new File(apk);
        String mapsBuild = apk + ":" + apkFile.length() + ":" + apkFile.lastModified() + ":" + CACHE_VERSION;
        File cache = new File(maps.getFilesDir(), "wend-maps-bridge-night.properties");
        Properties names = new Properties();
        try { names.load(new java.io.StringReader(new String(Files.readAllBytes(cache.toPath()), StandardCharsets.UTF_8))); }
        catch (IOException | RuntimeException none) { names.clear(); }
        if (!mapsBuild.equals(names.getProperty("mapsBuild"))) {
            names.setProperty("controller", search(apk));
            names.setProperty("mapsBuild", mapsBuild);
            try (java.io.Writer out = Files.newBufferedWriter(cache.toPath(), StandardCharsets.UTF_8)) {
                names.store(out, "Maps' navigation night mode controller in this Maps build; deleted, it is found again");
            } catch (IOException | RuntimeException error) {
                Log.w(MapsBridge.TAG, "Could not keep where Maps decides its night colors; it is found again next time", error);
            }
        }
        Class<?> controller = maps.getClassLoader().loadClass(names.getProperty("controller"));
        int hooked = 0;
        for (Method method : controller.getDeclaredMethods()) {
            if (Modifier.isStatic(method.getModifiers()) || method.getParameterCount() != 0 || method.getReturnType() != boolean.class) continue;
            XposedBridge.hookMethod(method, new XC_MethodHook() {
                @Override protected void afterHookedMethod(MethodHookParam param) {
                    if (PanelStyle.inPanel) param.setResult(true);
                }
            });
            hooked++;
        }
        if (hooked == 0) throw new NoSuchMethodException("Maps' night mode controller " + controller.getName() + " has no yes-or-no answers");
        Log.i(MapsBridge.TAG, "Maps keeps its night colors in Wend's card (" + controller.getName() + ", " + hooked + " answers)");
    }

    private static String search(String apk) throws NoSuchMethodException {
        System.loadLibrary("dexkit");
        try (DexKitBridge dex = DexKitBridge.create(apk)) {
            List<MethodData> found = dex.findMethod(FindMethod.create().matcher(MethodMatcher.create().usingStrings(DUMP_NAME)));
            if (found.size() != 1) throw new NoSuchMethodException("Maps has " + found.size() + " methods naming " + DUMP_NAME + ", not one");
            return found.get(0).getClassName();
        }
    }
}
