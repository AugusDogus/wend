package dev.augie.wend.grokbridge;

import android.app.Application;
import android.content.ContentProviderClient;
import android.os.Bundle;
import android.util.Log;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.concurrent.TimeUnit;
import java.util.zip.GZIPOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Makes Grok Bot's face engine for Wend from Grok Bot's own JavaScript, once per version of it.
 * The bundle Grok Bot runs is its newest over-the-air update, else the one in its APK. This module
 * carries {@code libfacerun.so}, an executable (named as a library so Android lets an app run it)
 * that reads a bundle's face worklets, with all they hold, into one script; Wend runs that script
 * (its {@code GrokFace}). Wend keeps it; nothing of Grok Bot's is in Wend or in this module.
 * Off the main thread.
 */
final class FaceMaker {
    private static final String WEND = "dev.augie.wend.grokcall", MODULE = "dev.augie.wend.grokbridge";
    private static final long RUN_SECONDS = 60;

    private FaceMaker() { }

    static void make(Application app) {
        try {
            File bundle = liveBundle(app);
            String version = bundle.getName() + ":" + bundle.length() + ":" + bundle.lastModified();
            try (ContentProviderClient wend = app.getContentResolver().acquireUnstableContentProviderClient(WEND)) {
                if (wend == null) return;
                Bundle have = wend.call("faceVersion", null, null);
                if (have != null && version.equals(have.getString("version"))) return;
                File out = new File(app.getCacheDir(), "wend-face.js");
                run(app, bundle, out);
                byte[] script = Files.readAllBytes(out.toPath());
                ByteArrayOutputStream gzip = new ByteArrayOutputStream();
                try (GZIPOutputStream zip = new GZIPOutputStream(gzip)) { zip.write(script); }
                Bundle extras = new Bundle();
                extras.putByteArray("gzip", gzip.toByteArray());
                wend.call("face", version, extras);
                Log.i(GrokBridge.TAG, "Made Grok Bot's face engine for Wend from " + version + ": " + script.length + " bytes, "
                        + gzip.size() + " sent");
                if (!out.delete()) out.deleteOnExit();
            }
        } catch (Exception failed) {
            Log.w(GrokBridge.TAG, "Could not make Grok Bot's face engine for Wend; Wend keeps the last one it has, or draws the bot without it."
                    + " It is tried again when Grok Bot next starts", failed);
        }
    }

    /** The JavaScript Grok Bot runs: its newest update's bundle, else its APK's, copied out to a file. */
    private static File liveBundle(Application app) throws IOException {
        File updates = new File(app.getApplicationInfo().dataDir, "files/.expo-internal");
        File newest = null;
        File[] files = updates.listFiles((dir, name) -> name.endsWith(".bundle"));
        if (files != null) for (File file : files) if (newest == null || file.lastModified() > newest.lastModified()) newest = file;
        if (newest != null) return newest;
        File copy = new File(app.getCacheDir(), "wend-index.android.bundle");
        File apk = new File(app.getApplicationInfo().sourceDir);
        if (copy.isFile() && copy.lastModified() >= apk.lastModified()) return copy;
        try (ZipFile zip = new ZipFile(apk)) {
            ZipEntry entry = zip.getEntry("assets/index.android.bundle");
            if (entry == null) throw new IOException("Grok Bot has no update bundle and its APK no assets/index.android.bundle");
            try (InputStream in = zip.getInputStream(entry); FileOutputStream out = new FileOutputStream(copy)) {
                byte[] buffer = new byte[65536];
                for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
            }
        }
        return copy;
    }

    private static void run(Application app, File bundle, File out) throws Exception {
        String libs = app.getPackageManager().getApplicationInfo(MODULE, 0).nativeLibraryDir;
        File runner = new File(libs, "libfacerun.so");
        if (!runner.canExecute()) throw new IOException("This module's face runner is missing at " + runner + "; build it into the module's jniLibs");
        Process process = new ProcessBuilder(runner.getPath(), bundle.getPath(), out.getPath()).redirectErrorStream(true).start();
        String said;
        try (InputStream in = process.getInputStream()) {
            ByteArrayOutputStream text = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            for (int n; (n = in.read(buffer)) > 0; ) if (text.size() < 4096) text.write(buffer, 0, n);
            said = text.toString("UTF-8").trim();
        }
        if (!process.waitFor(RUN_SECONDS, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new IOException("The face runner took over " + RUN_SECONDS + " s on " + bundle);
        }
        if (process.exitValue() != 0) throw new IOException("The face runner failed (" + process.exitValue() + ") on " + bundle + ": " + said);
    }
}
