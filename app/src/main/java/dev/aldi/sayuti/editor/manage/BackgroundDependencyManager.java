package dev.aldi.sayuti.editor.manage;

import android.app.DownloadManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.Cursor;
import android.net.Uri;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.core.content.ContextCompat;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import pro.sketchware.utility.FileUtil;
import pro.sketchware.utility.SketchwareUtil;

/**
 * Downloads missing Maven / JitPack dependencies in the background using Android's
 * inbuilt DownloadManager, unpacks AAR/JAR into .sketchware/libs/local_libs/,
 * and auto-attaches them to the active Sketchware Pro project.
 */
public final class BackgroundDependencyManager {

    private static final String TAG = "BgDependencyManager";

    private static final Map<String, String> KNOWN_PACKAGE_MAP = new LinkedHashMap<>();
    static {
        KNOWN_PACKAGE_MAP.put("com.matrix.prismal", "com.github.styropyr0:Prismal:v1.0.9");
        KNOWN_PACKAGE_MAP.put("com.airbnb.lottie", "com.airbnb.android:lottie:6.4.0");
        KNOWN_PACKAGE_MAP.put("com.bumptech.glide", "com.github.bumptech.glide:glide:4.16.0");
        KNOWN_PACKAGE_MAP.put("coil.", "io.coil-kt:coil:2.6.0");
        KNOWN_PACKAGE_MAP.put("retrofit2.", "com.squareup.retrofit2:retrofit:2.11.0");
        KNOWN_PACKAGE_MAP.put("okhttp3.", "com.squareup.okhttp3:okhttp:4.12.0");
        KNOWN_PACKAGE_MAP.put("com.google.code.gson", "com.google.code.gson:gson:2.10.1");
    }

    private BackgroundDependencyManager() {}

    public static File getLocalLibsRoot() {
        return new File(FileUtil.getExternalStorageDir(), ".sketchware/libs/local_libs");
    }

    public static File getProjectDir(String scId) {
        return new File(FileUtil.getExternalStorageDir(), ".sketchware/data/" + scId);
    }

    /**
     * Enqueues a dependency coordinate (e.g. com.github.styropyr0:Prismal:v1.0.9)
     * in Android's inbuilt DownloadManager in the background, unpacks it into local_libs,
     * and optionally attaches it to scId.
     */
    public static void downloadCoordinateInBackground(
            Context context,
            String scId,
            String coordinate,
            Runnable onCompleteOnMain
    ) {
        if (context == null || coordinate == null || coordinate.trim().isEmpty()) return;
        final Context appCtx = context.getApplicationContext();
        final String coord = coordinate.trim();

        Executors.newSingleThreadExecutor().execute(() -> {
            boolean ok = downloadAndInstallSync(appCtx, scId, coord);
            if (onCompleteOnMain != null) {
                new Handler(Looper.getMainLooper()).post(onCompleteOnMain);
            }
            if (ok) {
                new Handler(Looper.getMainLooper()).post(() ->
                        SketchwareUtil.toast("Dependency ready: " + folderNameForCoordinate(coord)));
            }
        });
    }

    /**
     * Scans project sources & manifest for required dependencies and automatically
     * downloads any missing ones via Android's inbuilt DownloadManager.
     */
    public static void autoResolveMissingDependenciesAsync(Context context, String scId, Runnable onDone) {
        if (context == null || scId == null || scId.trim().isEmpty()) return;
        final Context appCtx = context.getApplicationContext();
        Executors.newSingleThreadExecutor().execute(() -> {
            autoResolveMissingDependenciesSync(appCtx, scId);
            if (onDone != null) {
                new Handler(Looper.getMainLooper()).post(onDone);
            }
        });
    }

    public static void autoResolveMissingDependenciesSync(Context context, String scId) {
        if (context == null || scId == null || scId.trim().isEmpty()) return;
        Context appCtx = context.getApplicationContext();

        Set<String> requiredCoords = detectProjectDependencies(scId);
        if (requiredCoords.isEmpty()) return;

        for (String coord : requiredCoords) {
            if (!isCoordinateInstalled(coord)) {
                new Handler(Looper.getMainLooper()).post(() ->
                        SketchwareUtil.toast("Auto-downloading missing dependency: " + coord));
                downloadAndInstallSync(appCtx, scId, coord);
            } else {
                attachLibraryToProject(scId, folderNameForCoordinate(coord));
            }
        }
    }

    public static Set<String> detectProjectDependencies(String scId) {
        Set<String> coords = new LinkedHashSet<>();
        File projectDir = getProjectDir(scId);
        if (!projectDir.exists()) return coords;

        // 1. Check explicit dependencies.txt or build.gradle if present in project
        Pattern depPattern = Pattern.compile("([a-zA-Z0-9_.-]+:[a-zA-Z0-9_.-]+:[a-zA-Z0-9_.+-]+)");
        for (String metaName : new String[]{"dependencies.txt", "build.gradle", "build.gradle.kts"}) {
            File metaFile = new File(projectDir, metaName);
            if (metaFile.exists() && metaFile.isFile()) {
                String content = readTextSafe(metaFile);
                Matcher m = depPattern.matcher(content);
                while (m.find()) {
                    coords.add(m.group(1));
                }
            }
        }

        // 2. Scan Java/Kotlin & Layout XML files for known library packages
        List<File> sourceFiles = new ArrayList<>();
        collectFiles(new File(projectDir, "files/java"), sourceFiles);
        collectFiles(new File(projectDir, "files/resource/layout"), sourceFiles);

        for (File f : sourceFiles) {
            String lower = f.getName().toLowerCase(Locale.US);
            if (!(lower.endsWith(".kt") || lower.endsWith(".java") || lower.endsWith(".xml"))) continue;
            String content = readTextSafe(f);
            for (Map.Entry<String, String> entry : KNOWN_PACKAGE_MAP.entrySet()) {
                if (content.contains(entry.getKey())) {
                    coords.add(entry.getValue());
                }
            }
        }
        return coords;
    }

    public static boolean isCoordinateInstalled(String coordinate) {
        String folderName = folderNameForCoordinate(coordinate);
        File libDir = new File(getLocalLibsRoot(), folderName);
        if (!libDir.exists()) return false;
        File jar = new File(libDir, "classes.jar");
        return jar.exists() && jar.length() > 0;
    }

    public static String folderNameForCoordinate(String coordinate) {
        String[] parts = coordinate.trim().split(":");
        if (parts.length >= 3) {
            return parts[1].replaceAll("[^A-Za-z0-9._-]", "_") + "_" + parts[2].replaceAll("[^A-Za-z0-9._-]", "_");
        }
        return coordinate.replaceAll("[^A-Za-z0-9._-]", "_");
    }

    public static boolean downloadAndInstallSync(Context context, String scId, String coordinate) {
        String[] parts = coordinate.trim().split(":");
        if (parts.length < 3) return false;
        String group = parts[0].trim();
        String artifact = parts[1].trim();
        String version = parts[2].trim();

        String groupPath = group.replace('.', '/');
        String baseRepo = group.startsWith("com.github.")
                ? "https://jitpack.io/"
                : "https://repo1.maven.org/maven2/";

        String aarUrl = baseRepo + groupPath + "/" + artifact + "/" + version + "/" + artifact + "-" + version + ".aar";
        String jarUrl = baseRepo + groupPath + "/" + artifact + "/" + version + "/" + artifact + "-" + version + ".jar";

        String folderName = folderNameForCoordinate(coordinate);
        File downloaded = enqueueAndWaitWithDownloadManager(context, aarUrl, folderName + ".aar", artifact + " " + version);
        boolean isAar = true;
        if (downloaded == null || !downloaded.exists() || downloaded.length() < 128) {
            if (downloaded != null) downloaded.delete();
            downloaded = enqueueAndWaitWithDownloadManager(context, jarUrl, folderName + ".jar", artifact + " " + version);
            isAar = false;
        }
        if (downloaded == null || !downloaded.exists() || downloaded.length() < 128) {
            Log.e(TAG, "Failed to download dependency via DownloadManager: " + coordinate);
            return false;
        }

        try {
            File targetDir = new File(getLocalLibsRoot(), folderName);
            if (!targetDir.exists()) targetDir.mkdirs();

            if (isAar) {
                unpackAar(downloaded, targetDir, group);
            } else {
                copyFile(downloaded, new File(targetDir, "classes.jar"));
                ensureConfigFile(targetDir, group);
            }
            downloaded.delete();

            if (scId != null && !scId.trim().isEmpty()) {
                attachLibraryToProject(scId, folderName);
            }
            return true;
        } catch (Exception e) {
            Log.e(TAG, "Failed to install downloaded dependency: " + coordinate, e);
            return false;
        }
    }

    /**
     * Installs a local .aar or .jar selected via Android's inbuilt File Manager (SAF Uri).
     */
    public static void installFromUriInBackground(
            Context context,
            String scId,
            Uri uri,
            String displayName,
            Runnable onCompleteOnMain
    ) {
        if (context == null || uri == null) return;
        final Context appCtx = context.getApplicationContext();
        Executors.newSingleThreadExecutor().execute(() -> {
            boolean ok = false;
            try {
                File tmpDir = new File(appCtx.getCacheDir(), "sw_dep_import");
                if (!tmpDir.exists()) tmpDir.mkdirs();
                String cleanName = (displayName == null || displayName.trim().isEmpty())
                        ? "ImportedLib_" + System.currentTimeMillis()
                        : displayName.trim();
                boolean isAar = cleanName.toLowerCase(Locale.US).endsWith(".aar");
                String folderName = cleanName.replaceAll("\\.(aar|jar|zip)$", "")
                        .replaceAll("[^A-Za-z0-9._-]", "_");
                if (folderName.isEmpty()) folderName = "ImportedLib_" + System.currentTimeMillis();

                File tmpFile = new File(tmpDir, cleanName);
                try (java.io.InputStream is = appCtx.getContentResolver().openInputStream(uri);
                     FileOutputStream fos = new FileOutputStream(tmpFile)) {
                    if (is != null) {
                        byte[] buf = new byte[8192];
                        int n;
                        while ((n = is.read(buf)) > 0) fos.write(buf, 0, n);
                    }
                }

                if (tmpFile.exists() && tmpFile.length() > 0) {
                    File targetDir = new File(getLocalLibsRoot(), folderName);
                    if (!targetDir.exists()) targetDir.mkdirs();
                    if (isAar || cleanName.toLowerCase(Locale.US).endsWith(".zip")) {
                        unpackAar(tmpFile, targetDir, folderName);
                    } else {
                        copyFile(tmpFile, new File(targetDir, "classes.jar"));
                        ensureConfigFile(targetDir, folderName);
                    }
                    tmpFile.delete();
                    if (scId != null && !scId.trim().isEmpty()) {
                        attachLibraryToProject(scId, folderName);
                    }
                    ok = true;
                }
            } catch (Exception e) {
                Log.e(TAG, "Failed importing dependency from File Manager Uri", e);
            }

            final boolean finalOk = ok;
            new Handler(Looper.getMainLooper()).post(() -> {
                if (onCompleteOnMain != null) onCompleteOnMain.run();
                SketchwareUtil.toast(finalOk ? "Dependency imported!" : "Failed to import dependency file.");
            });
        });
    }

    private static File enqueueAndWaitWithDownloadManager(
            Context context,
            String url,
            String fileName,
            String displayTitle
    ) {
        DownloadManager dm = (DownloadManager) context.getSystemService(Context.DOWNLOAD_SERVICE);
        if (dm == null) return null;

        File extDir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
        if (extDir == null) return null;
        File subDir = new File(extDir, "sw_deps");
        if (!subDir.exists()) subDir.mkdirs();
        File destFile = new File(subDir, fileName);
        if (destFile.exists()) destFile.delete();

        DownloadManager.Request req = new DownloadManager.Request(Uri.parse(url));
        req.setTitle("Downloading " + displayTitle);
        req.setDescription("Sketchware Pro dependency");
        req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
        req.setAllowedOverMetered(true);
        req.setAllowedOverRoaming(true);
        req.setDestinationInExternalFilesDir(context, Environment.DIRECTORY_DOWNLOADS, "sw_deps/" + fileName);

        final long downloadId;
        try {
            downloadId = dm.enqueue(req);
        } catch (Exception e) {
            Log.e(TAG, "DownloadManager enqueue failed for " + url, e);
            return null;
        }

        final CountDownLatch latch = new CountDownLatch(1);
        final boolean[] success = {false};

        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context ctx, Intent intent) {
                long id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L);
                if (id == downloadId) {
                    success[0] = checkDownloadSuccess(dm, downloadId);
                    latch.countDown();
                }
            }
        };

        try {
            ContextCompat.registerReceiver(
                    context,
                    receiver,
                    new IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE),
                    ContextCompat.RECEIVER_EXPORTED
            );
            latch.await(180, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            try {
                context.unregisterReceiver(receiver);
            } catch (Exception ignored) {
            }
        }

        return (success[0] && destFile.exists()) ? destFile : null;
    }

    private static boolean checkDownloadSuccess(DownloadManager dm, long downloadId) {
        DownloadManager.Query q = new DownloadManager.Query().setFilterById(downloadId);
        try (Cursor c = dm.query(q)) {
            if (c != null && c.moveToFirst()) {
                int statusIdx = c.getColumnIndex(DownloadManager.COLUMN_STATUS);
                if (statusIdx >= 0) {
                    return c.getInt(statusIdx) == DownloadManager.STATUS_SUCCESSFUL;
                }
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    private static void unpackAar(File aarFile, File targetDir, String fallbackPkg) throws IOException {
        byte[] buf = new byte[8192];
        String detectedPkg = fallbackPkg;
        try (ZipInputStream zis = new ZipInputStream(new FileInputStream(aarFile))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (entry.isDirectory()) continue;
                String name = entry.getName().replace('\\', '/');
                if (name.contains("..")) continue;

                File out;
                if (name.equals("classes.jar")
                        || name.equals("AndroidManifest.xml")
                        || name.equals("R.txt")
                        || name.equals("proguard.txt")
                        || name.startsWith("res/")
                        || name.startsWith("assets/")
                        || name.startsWith("jni/")) {
                    out = new File(targetDir, name);
                } else {
                    zis.closeEntry();
                    continue;
                }

                File parent = out.getParentFile();
                if (parent != null && !parent.exists()) parent.mkdirs();
                try (FileOutputStream fos = new FileOutputStream(out)) {
                    int len;
                    while ((len = zis.read(buf)) > 0) {
                        fos.write(buf, 0, len);
                    }
                }
                if (name.equals("AndroidManifest.xml")) {
                    String manifest = readTextSafe(out);
                    Matcher m = Pattern.compile("package\\s*=\\s*\"([^\"]+)\"").matcher(manifest);
                    if (m.find()) {
                        detectedPkg = m.group(1);
                    }
                }
                zis.closeEntry();
            }
        }
        ensureConfigFile(targetDir, detectedPkg);
    }

    private static void ensureConfigFile(File targetDir, String packageName) {
        try {
            File cfg = new File(targetDir, "config");
            JSONObject obj = new JSONObject();
            obj.put("packageName", packageName == null ? "" : packageName);
            FileUtil.writeFile(cfg.getAbsolutePath(), obj.toString());
        } catch (Exception ignored) {
        }
    }

    public static void attachLibraryToProject(String scId, String libraryFolderName) {
        if (scId == null || scId.trim().isEmpty() || libraryFolderName == null) return;
        File localLibFile = new File(getProjectDir(scId), "local_library");
        try {
            JSONArray arr = new JSONArray();
            if (localLibFile.exists()) {
                String raw = readTextSafe(localLibFile).trim();
                if (!raw.isEmpty()) {
                    arr = new JSONArray(raw);
                }
            }
            Set<String> existing = new HashSet<>();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.optJSONObject(i);
                if (obj != null) existing.add(obj.optString("name"));
            }
            if (!existing.contains(libraryFolderName)) {
                JSONObject entry = new JSONObject();
                entry.put("name", libraryFolderName);
                arr.put(entry);
                FileUtil.writeFile(localLibFile.getAbsolutePath(), arr.toString());
            }
        } catch (Exception e) {
            Log.e(TAG, "Failed attaching library " + libraryFolderName + " to project " + scId, e);
        }
    }

    private static void collectFiles(File dir, List<File> out) {
        if (dir == null || !dir.exists()) return;
        File[] list = dir.listFiles();
        if (list == null) return;
        for (File f : list) {
            if (f.isDirectory()) collectFiles(f, out);
            else out.add(f);
        }
    }

    private static String readTextSafe(File f) {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new FileReader(f))) {
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line).append('\n');
            }
        } catch (Exception ignored) {
        }
        return sb.toString();
    }

    private static void copyFile(File src, File dst) throws IOException {
        File parent = dst.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        try (FileInputStream fis = new FileInputStream(src);
             FileOutputStream fos = new FileOutputStream(dst)) {
            byte[] buf = new byte[8192];
            int len;
            while ((len = fis.read(buf)) > 0) {
                fos.write(buf, 0, len);
            }
        }
    }
}
