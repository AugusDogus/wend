package dev.augie.wend.mapsbridge;

import android.content.Context;
import android.os.Bundle;
import android.util.Log;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import org.luckypray.dexkit.DexKitBridge;
import org.luckypray.dexkit.query.FindMethod;
import org.luckypray.dexkit.query.enums.StringMatchType;
import org.luckypray.dexkit.query.matchers.MethodMatcher;
import org.luckypray.dexkit.result.FieldUsingType;
import org.luckypray.dexkit.result.MethodData;
import org.luckypray.dexkit.result.UsingFieldData;

/**
 * Runs inside Google Maps. Hands Wend what Maps' own speed box shows beside its map: the posted
 * speed limit and the car's speed, in Maps' units, each time either changes. Maps keeps both in
 * one holder (its dump calls it "SpeedLimitManager"), with the units, and tells its view to bind
 * again after each change. Maps' code is obfuscated, so these are found by what they do (DexKit),
 * once per Maps build:
 *
 * <ul>
 * <li>Maps' setter of the speed is the one method that turns meters a second into km/h or mph
 *     ({@value #KMH} and {@value #MPH}) and takes a float. It writes the holder's float (meters a
 *     second) and int (the speed as shown) fields, reads its units (an enum, which it compares
 *     with one of its constants), and tells its view through the one method it calls that returns nothing
 *     and takes nothing, on the type of one of the holder's fields.
 * <li>Maps' setter of the limit is the one method of the same class that takes an int and the
 *     units; the int field of the holder it writes is the limit.
 * <li>The view is told through that type's one private method; every change goes through it.
 * </ul>
 *
 * <p>Each report is a call of {@code speed} on Wend's provider with the extras {@link #LIMIT} and
 * {@link #SPEED}, -1 for what Maps does not know, and {@link #KMH}.
 */
final class MapsSpeed {
    static final String LIMIT = "limit", SPEED = "speed", KMH = "kmh";
    /** Meters a second in km/h and in mph, as Maps converts them. */
    private static final float TO_KMH = 3.6f, TO_MPH = 2.2369363f;
    private static final String CACHE_VERSION = "1";
    private static final List<String> PRIMITIVES = java.util.Arrays.asList(
            "boolean", "byte", "char", "short", "int", "long", "float", "double");

    private final TripReporter reporter;
    private final Class<?> holder;
    private final Field limit, speed, units;
    /** Per view type: its field that holds Maps' speed holder. */
    private final java.util.Map<Class<?>, Field> holders = new java.util.HashMap<>();
    /** What was reported last, for Wend's asking again; null before the first report. */
    private Bundle last;

    private MapsSpeed(TripReporter reporter, Class<?> holder, Field limit, Field speed, Field units) {
        this.reporter = reporter;
        this.holder = holder;
        this.limit = limit;
        this.speed = speed;
        this.units = units;
    }

    /**
     * Finds Maps' speed holder in Maps, or in what was kept of an earlier search of this Maps
     * build, and hooks it. Off the main thread: a first search takes seconds.
     */
    static MapsSpeed install(TripReporter reporter, Context maps, String apk) throws ReflectiveOperationException {
        File apkFile = new File(apk);
        String mapsBuild = apk + ":" + apkFile.length() + ":" + apkFile.lastModified() + ":" + CACHE_VERSION;
        File cache = new File(maps.getFilesDir(), "wend-maps-bridge-speed.properties");
        Properties names = new Properties();
        try { names.load(new java.io.StringReader(new String(Files.readAllBytes(cache.toPath()), StandardCharsets.UTF_8))); }
        catch (IOException | RuntimeException none) { names.clear(); }
        ClassLoader loader = maps.getClassLoader();
        if (!mapsBuild.equals(names.getProperty("mapsBuild"))) {
            long started = System.currentTimeMillis();
            names = search(apk);
            names.setProperty("mapsBuild", mapsBuild);
            try (java.io.Writer out = Files.newBufferedWriter(cache.toPath(), StandardCharsets.UTF_8)) {
                names.store(out, "What Wend's Maps bridge found of Maps' speed box in this Maps build; deleted, it is found again");
            } catch (IOException | RuntimeException error) {
                Log.w(MapsBridge.TAG, "Could not keep what was found of Maps' speed box; it is found again next time", error);
            }
            Log.i(MapsBridge.TAG, "Found Maps' speed box in " + (System.currentTimeMillis() - started) + " ms: " + names);
        }
        Class<?> holder = loader.loadClass(names.getProperty("holder"));
        MapsSpeed speed = new MapsSpeed(reporter, holder, field(holder, names.getProperty("limit")),
                field(holder, names.getProperty("speed")), field(holder, names.getProperty("units")));
        Class<?> notifier = loader.loadClass(names.getProperty("notifier"));
        Method bind = null;
        for (Method method : notifier.getDeclaredMethods()) {
            if (!Modifier.isPrivate(method.getModifiers()) || Modifier.isStatic(method.getModifiers())) continue;
            if (method.getParameterTypes().length != 0 || method.getReturnType() != void.class) continue;
            if (bind != null) throw new NoSuchMethodException("Maps' speed box notifier " + notifier.getName() + " binds two ways");
            bind = method;
        }
        if (bind == null) throw new NoSuchMethodException("Maps' speed box notifier " + notifier.getName() + " binds no view");
        XposedBridge.hookMethod(bind, new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam param) { speed.bound(param.thisObject); }
        });
        return speed;
    }

    /** Maps told the view of its speed box, through {@code notifier}, to show it again. */
    private void bound(Object notifier) {
        try {
            Object box = holderOf(notifier);
            if (box == null) return;
            Bundle report = new Bundle();
            report.putInt(LIMIT, limit.getInt(box));
            report.putInt(SPEED, speed.getInt(box));
            Object unit = units.get(box);
            report.putBoolean(KMH, unit != null && "KILOMETERS".equals(((Enum<?>) unit).name()));
            synchronized (this) {
                if (last != null && same(last, report)) return;
                last = report;
            }
            reporter.tellWend("speed", null, report);
        } catch (ReflectiveOperationException | RuntimeException error) {
            Log.w(MapsBridge.TAG, "Could not read Maps' speed box; Wend shows what it last heard", error);
        }
    }

    /** @return the speed holder {@code notifier}'s view model holds, or null if it is another of Maps' views */
    private Object holderOf(Object notifier) throws IllegalAccessException {
        for (Field field : notifier.getClass().getDeclaredFields()) {
            if (field.getType().isPrimitive() || Modifier.isStatic(field.getModifiers())) continue;
            field.setAccessible(true);
            Object model = field.get(notifier);
            if (model == null) continue;
            Field held;
            synchronized (holders) {
                if (!holders.containsKey(model.getClass())) holders.put(model.getClass(), find(model));
                held = holders.get(model.getClass());
            }
            if (held != null) {
                Object box = held.get(model);
                if (holder.isInstance(box)) return box;
            }
        }
        return null;
    }

    /** @return {@code model}'s field that holds Maps' speed holder now, or null */
    private Field find(Object model) throws IllegalAccessException {
        for (Field field : model.getClass().getDeclaredFields()) {
            if (field.getType().isPrimitive() || Modifier.isStatic(field.getModifiers())) continue;
            field.setAccessible(true);
            if (holder.isInstance(field.get(model))) return field;
        }
        return null;
    }

    /** Wend asked again, as it does when it starts. */
    void again() {
        Bundle report;
        synchronized (this) { report = last; }
        if (report != null) reporter.tellWend("speed", null, report);
    }

    private static boolean same(Bundle a, Bundle b) {
        return a.getInt(LIMIT) == b.getInt(LIMIT) && a.getInt(SPEED) == b.getInt(SPEED) && a.getBoolean(KMH) == b.getBoolean(KMH);
    }

    private static Properties search(String apk) throws ReflectiveOperationException {
        System.loadLibrary("dexkit");
        try (DexKitBridge dex = DexKitBridge.create(apk)) {
            Properties names = new Properties();
            MethodData setSpeed = only(dex.findMethod(FindMethod.create().matcher(MethodMatcher.create()
                    .usingNumbers(TO_KMH, TO_MPH).paramTypes("float").returnType("void", StringMatchType.Equals, false))),
                    "a float setter that converts to km/h and mph");
            String holder = null, speed = null, units = null;
            for (UsingFieldData using : setSpeed.getUsingFields()) {
                if (using.getUsingType() == FieldUsingType.Write && using.getField().getTypeName().equals("float")) {
                    holder = using.getField().getClassName();
                }
            }
            if (holder == null) throw new NoSuchFieldException("Maps' speed setter " + setSpeed + " keeps no meters a second");
            // The units are an enum: the setter compares the holder's units with one of its constants.
            String unitsType = null, notifier = null;
            for (UsingFieldData using : setSpeed.getUsingFields()) {
                if (using.getField().getClassName().equals(using.getField().getTypeName())) unitsType = using.getField().getTypeName();
            }
            List<String> types = new ArrayList<>();
            for (UsingFieldData using : setSpeed.getUsingFields()) {
                if (!using.getField().getClassName().equals(holder)) continue;
                String type = using.getField().getTypeName(), name = using.getField().getFieldName();
                if (using.getUsingType() == FieldUsingType.Write && type.equals("int")) speed = only(speed, name, "speed");
                // Maps' own classes are in no package: a primitive is told by its name.
                if (using.getUsingType() != FieldUsingType.Read || PRIMITIVES.contains(type)) continue;
                if (type.equals(unitsType)) units = only(units, name, "units");
                else types.add(type);
            }
            if (speed == null) throw new NoSuchFieldException("Maps' speed setter " + setSpeed + " shows no speed");
            if (units == null) throw new NoSuchFieldException("Maps' speed setter " + setSpeed + " reads no units");
            for (MethodData invoked : setSpeed.getInvokes()) {
                if (types.contains(invoked.getClassName()) && invoked.getParamTypeNames().isEmpty()
                        && invoked.getReturnTypeName().equals("void")) {
                    notifier = only(notifier, invoked.getClassName(), "notifier");
                }
            }
            if (notifier == null) throw new NoSuchMethodException("Maps' speed setter " + setSpeed + " tells no view");
            MethodData setLimit = only(dex.findMethod(FindMethod.create().matcher(MethodMatcher.create()
                    .declaredClass(setSpeed.getClassName(), StringMatchType.Equals, false).paramTypes("int", unitsType)
                    .returnType("void", StringMatchType.Equals, false))), "a limit setter beside the speed setter");
            String limit = null;
            for (UsingFieldData using : setLimit.getUsingFields()) {
                if (using.getUsingType() == FieldUsingType.Write && using.getField().getClassName().equals(holder)
                        && using.getField().getTypeName().equals("int")) {
                    limit = only(limit, using.getField().getFieldName(), "limit");
                }
            }
            if (limit == null) throw new NoSuchFieldException("Maps' limit setter " + setLimit + " keeps no limit");
            names.setProperty("holder", holder);
            names.setProperty("speed", speed);
            names.setProperty("units", units);
            names.setProperty("limit", limit);
            names.setProperty("notifier", notifier);
            return names;
        }
    }

    private static String only(String found, String another, String what) throws NoSuchFieldException {
        if (found != null && !found.equals(another)) throw new NoSuchFieldException("Maps' speed box has two of its " + what);
        return another;
    }

    private static MethodData only(List<MethodData> found, String what) throws NoSuchMethodException {
        if (found.size() != 1) throw new NoSuchMethodException("Maps has " + found.size() + " of " + what + ", not one");
        return found.get(0);
    }

    private static Field field(Class<?> type, String name) throws NoSuchFieldException {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }
}
