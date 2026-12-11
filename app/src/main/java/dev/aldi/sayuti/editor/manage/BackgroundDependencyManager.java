package dev.aldi.sayuti.editor.manage;

import android.app.Activity;
import android.app.DownloadManager;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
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
 * Verifies all required project dependencies:
 * 1. Scans project sources/layouts/dependencies.txt.
 * 2. Checks if already downloaded in .sketchware/libs/local_libs/ (never re-downloads existing libs).
 * 3. Downloads missing libs via Android's inbuilt DownloadManager.
 * 4. Turns ON (enables) every verified dependency in the project's local_library file.
 * 5. Displays a live Terminal Popup with a top "Copy" button for errors/logs before compile starts.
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
            StringBuilder log = new StringBuilder();
            String folder = resolveSingleCoordinate(appCtx, scId, coord, log, null);
            if (onCompleteOnMain != null) {
                new Handler(Looper.getMainLooper()).post(onCompleteOnMain);
            }
            new Handler(Looper.getMainLooper()).post(() ->
                    SketchwareUtil.toast(folder != null
                            ? "Dependency ready & ON: " + folder
                            : "Failed to download: " + coord));
        });
    }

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
        Set<String> required = detectProjectDependencies(scId);
        if (required.isEmpty()) return;
        StringBuilder log = new StringBuilder();
        for (String coord : required) {
            resolveSingleCoordinate(context.getApplicationContext(), scId, coord, log, null);
        }
    }

    /**
     * Runs full dependency check + download + ON verification with a live Terminal Popup
     * that includes a top "Copy" button for copying any terminal errors.
     * Returns true if compile should proceed, false if user aborted after an error.
     */
    public static boolean resolveAndVerifyWithTerminalPopup(Activity activity, String scId) {
        if (scId == null || scId.trim().isEmpty()) return true;
        Set<String> required = detectProjectDependencies(scId);
        if (required.isEmpty()) {
            return true;
        }

        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            autoResolveMissingDependenciesSync(activity, scId);
            return true;
        }

        final Context appCtx = activity.getApplicationContext();
        final Handler mainHandler = new Handler(Looper.getMainLooper());
        final StringBuilder terminalBuffer = new StringBuilder();
        final CountDownLatch dialogDoneLatch = new CountDownLatch(1);
        final boolean[] shouldContinueCompile = {true};

        final TextView[] tvTerminalRef = new TextView[1];
        final ScrollView[] scrollRef = new ScrollView[1];
        final TextView[] tvStatusRef = new TextView[1];
        final AlertDialog[] dialogRef = new AlertDialog[1];

        Runnable showDialogTask = () -> {
            if (activity.isFinishing() || activity.isDestroyed()) {
                dialogDoneLatch.countDown();
                return;
            }

            LinearLayout root = new LinearLayout(activity);
            root.setOrientation(LinearLayout.VERTICAL);
            int pad = dp(activity, 16);
            root.setPadding(pad, pad, pad, dp(activity, 8));

            // Top bar with title + Copy button
            LinearLayout topBar = new LinearLayout(activity);
            topBar.setOrientation(LinearLayout.HORIZONTAL);
            topBar.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams topLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
            );
            topLp.bottomMargin = dp(activity, 10);
            topBar.setLayoutParams(topLp);

            TextView tvTitle = new TextView(activity);
            tvTitle.setText("Dependency Terminal");
            tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
            tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
            tvTitle.setTextColor(Color.parseColor("#0F172A"));
            LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            tvTitle.setLayoutParams(titleLp);

            MaterialButton btnCopy = new MaterialButton(activity);
            btnCopy.setText("Copy");
            btnCopy.setAllCaps(false);
            btnCopy.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            btnCopy.setCornerRadius(dp(activity, 12));
            btnCopy.setOnClickListener(v -> {
                ClipboardManager cm = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) {
                    cm.setPrimaryClip(ClipData.newPlainText("Dependency Terminal Log", terminalBuffer.toString()));
                    SketchwareUtil.toast("Terminal error & logs copied!");
                }
            });

            topBar.addView(tvTitle);
            topBar.addView(btnCopy);
            root.addView(topBar);

            TextView tvStatus = new TextView(activity);
            tvStatus.setText("Checking " + required.size() + " required dependency(s)...");
            tvStatus.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            tvStatus.setTextColor(Color.parseColor("#475569"));
            LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
            );
            stLp.bottomMargin = dp(activity, 8);
            tvStatus.setLayoutParams(stLp);
            tvStatusRef[0] = tvStatus;
            root.addView(tvStatus);

            ScrollView scroll = new ScrollView(activity);
            LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(activity, 240)
            );
            scroll.setLayoutParams(scrollLp);
            GradientDrawable termBg = new GradientDrawable();
            termBg.setColor(Color.parseColor("#0B1220"));
            termBg.setCornerRadius(dp(activity, 12));
            scroll.setBackground(termBg);
            scroll.setPadding(dp(activity, 12), dp(activity, 10), dp(activity, 12), dp(activity, 10));

            TextView tvTerminal = new TextView(activity);
            tvTerminal.setTypeface(Typeface.MONOSPACE);
            tvTerminal.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            tvTerminal.setTextColor(Color.parseColor("#E2E8F0"));
            tvTerminal.setTextIsSelectable(true);
            scroll.addView(tvTerminal);

            tvTerminalRef[0] = tvTerminal;
            scrollRef[0] = scroll;
            root.addView(scroll);

            AlertDialog dlg = new MaterialAlertDialogBuilder(activity)
                    .setView(root)
                    .setCancelable(false)
                    .setPositiveButton("Continue Compile", (d, w) -> {
                        shouldContinueCompile[0] = true;
                        dialogDoneLatch.countDown();
                    })
                    .setNegativeButton("Stop Build", (d, w) -> {
                        shouldContinueCompile[0] = false;
                        dialogDoneLatch.countDown();
                    })
                    .create();
            dialogRef[0] = dlg;
            dlg.show();
            if (dlg.getButton(AlertDialog.BUTTON_POSITIVE) != null) {
                dlg.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
            }
        };

        mainHandler.post(showDialogTask);

        final boolean[] hasAnyError = {false};
        LogSink sink = line -> {
            synchronized (terminalBuffer) {
                terminalBuffer.append(line).append('\n');
            }
            mainHandler.post(() -> {
                if (tvTerminalRef[0] != null) {
                    tvTerminalRef[0].setText(terminalBuffer.toString());
                }
                if (scrollRef[0] != null) {
                    scrollRef[0].post(() -> scrollRef[0].fullScroll(ScrollView.FOCUS_DOWN));
                }
            });
        };

        sink.append("[SCAN] Project ID: " + scId);
        sink.append("[SCAN] Required dependencies (" + required.size() + "): " + required);

        for (String coord : required) {
            sink.append("\n[CHECK] " + coord);
            String folder = resolveSingleCoordinate(appCtx, scId, coord, terminalBuffer, sink);
            if (folder == null) {
                hasAnyError[0] = true;
                sink.append("[ERROR] Failed to download/verify: " + coord);
            } else {
                boolean isOn = isLibraryEnabledInProject(scId, folder);
                if (!isOn) {
                    attachLibraryToProject(scId, folder);
                    isOn = isLibraryEnabledInProject(scId, folder);
                }
                if (isOn) {
                    sink.append("[VERIFY] OK -> Downloaded + ON in project (" + folder + ")");
                } else {
                    hasAnyError[0] = true;
                    sink.append("[ERROR] Downloaded (" + folder + ") but failed to turn ON in local_library.");
                }
            }
        }

        mainHandler.post(() -> {
            AlertDialog dlg = dialogRef[0];
            if (dlg == null || !dlg.isShowing()) {
                dialogDoneLatch.countDown();
                return;
            }
            if (dlg.getButton(AlertDialog.BUTTON_POSITIVE) != null) {
                dlg.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);
            }
            if (!hasAnyError[0]) {
                if (tvStatusRef[0] != null) {
                    tvStatusRef[0].setText("All dependencies verified & ON! Starting compile...");
                    tvStatusRef[0].setTextColor(Color.parseColor("#16A34A"));
                }
                mainHandler.postDelayed(() -> {
                    try {
                        if (dlg.isShowing()) dlg.dismiss();
                    } catch (Exception ignored) {}
                    shouldContinueCompile[0] = true;
                    dialogDoneLatch.countDown();
                }, 650L);
            } else {
                if (tvStatusRef[0] != null) {
                    tvStatusRef[0].setText("Dependency error detected! Tap Copy above to copy terminal log.");
                    tvStatusRef[0].setTextColor(Color.parseColor("#DC2626"));
                }
            }
        });

        try {
            dialogDoneLatch.await(300, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            shouldContinueCompile[0] = false;
        }
        return shouldContinueCompile[0];
    }

    private interface LogSink {
        void append(String line);
    }

    private static String resolveSingleCoordinate(
            Context context,
            String scId,
            String coordinate,
            StringBuilder logOut,
            LogSink sink
    ) {
        String existingFolder = findExistingLocalLibraryFolder(coordinate);
        if (existingFolder != null) {
            if (sink != null) sink.append("[SKIP] Already downloaded -> " + existingFolder + " (skipping download)");
            if (scId != null && !scId.trim().isEmpty()) {
                attachLibraryToProject(scId, existingFolder);
                if (sink != null) sink.append("[ON] Enabled in project: " + existingFolder);
            }
            return existingFolder;
        }

        if (sink != null) sink.append("[DOWNLOAD] Not found locally. Starting inbuilt DownloadManager...");
        boolean ok = downloadAndInstallSync(context, scId, coordinate, sink);
        if (!ok) return null;
        return folderNameForCoordinate(coordinate);
    }

    /**
     * Checks ALL folders in .sketchware/libs/local_libs/ by folder name, config packageName,
     * and AndroidManifest package so an already-downloaded dependency is NEVER downloaded twice.
     */
    public static String findExistingLocalLibraryFolder(String coordinate) {
        File root = getLocalLibsRoot();
        if (!root.exists() || !root.isDirectory()) return null;

        String expectedFolder = folderNameForCoordinate(coordinate);
        String[] parts = coordinate.trim().split(":");
        String group = parts.length >= 1 ? parts[0].trim().toLowerCase(Locale.US) : "";
        String artifact = parts.length >= 2 ? parts[1].trim().toLowerCase(Locale.US) : "";
        String expectedPkg = findPackagePrefixForCoordinate(coordinate);

        File[] dirs = root.listFiles();
        if (dirs == null) return null;

        for (File dir : dirs) {
            if (!dir.isDirectory()) continue;
            File jar = new File(dir, "classes.jar");
            if (!jar.exists() || jar.length() <= 0) continue;

            String name = dir.getName();
            String lowerName = name.toLowerCase(Locale.US);
            if (name.equalsIgnoreCase(expectedFolder)
                    || (!artifact.isEmpty() && (lowerName.equals(artifact) || lowerName.startsWith(artifact + "_") || lowerName.startsWith(artifact + "-")))) {
                return name;
            }

            String cfgPkg = readPackageFromLibDir(dir).toLowerCase(Locale.US);
            if (!cfgPkg.isEmpty()) {
                if ((!expectedPkg.isEmpty() && cfgPkg.equals(expectedPkg))
                        || (!group.isEmpty() && !artifact.isEmpty() && cfgPkg.contains(artifact))) {
                    return name;
                }
            }
        }
        return null;
    }

    private static String findPackagePrefixForCoordinate(String coordinate) {
        for (Map.Entry<String, String> entry : KNOWN_PACKAGE_MAP.entrySet()) {
            if (entry.getValue().equalsIgnoreCase(coordinate.trim())) {
                String k = entry.getKey();
                return k.endsWith(".") ? k.substring(0, k.length() - 1) : k;
            }
        }
        return "";
    }

    private static String readPackageFromLibDir(File dir) {
        File cfg = new File(dir, "config");
        if (cfg.exists()) {
            try {
                JSONObject obj = new JSONObject(readTextSafe(cfg));
                String p = obj.optString("packageName", "");
                if (!p.isEmpty()) return p;
            } catch (Exception ignored) {}
        }
        File manifest = new File(dir, "AndroidManifest.xml");
        if (manifest.exists()) {
            Matcher m = Pattern.compile("package\\s*=\\s*\"([^\"]+)\"").matcher(readTextSafe(manifest));
            if (m.find()) return m.group(1);
        }
        return "";
    }

    public static Set<String> detectProjectDependencies(String scId) {
        Set<String> coords = new LinkedHashSet<>();
        File projectDir = getProjectDir(scId);
        if (!projectDir.exists()) return coords;

        // 1. Explicit dependencies.txt or build.gradle if present
        Pattern depPattern = Pattern.compile("([a-zA-Z0-9_.-]+:[a-zA-Z0-9_.-]+:[a-zA-Z0-9_.+-]+)");
        for (String metaName : new String[]{"dependencies.txt", "build.gradle", "build.gradle.kts"}) {
            File metaFile = new File(projectDir, metaName);
            if (metaFile.exists() && metaFile.isFile()) {
                String content = readTextSafe(metaFile);
                Matcher m = depPattern.matcher(content);
                while (m.find()) {
                    String found = m.group(1);
                    if (!isBuiltInSketchwareGroup(found)) {
                        coords.add(found);
                    }
                }
            }
        }

        // 2. Scan Java/Kotlin & Layout XML files for external library packages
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

    private static boolean isBuiltInSketchwareGroup(String coord) {
        String c = coord.toLowerCase(Locale.US);
        return c.startsWith("androidx.")
                || c.startsWith("com.google.android.material:")
                || c.startsWith("org.jetbrains.kotlin:");
    }

    public static boolean isCoordinateInstalled(String coordinate) {
        return findExistingLocalLibraryFolder(coordinate) != null;
    }

    public static String folderNameForCoordinate(String coordinate) {
        String[] parts = coordinate.trim().split(":");
        if (parts.length >= 3) {
            return parts[1].replaceAll("[^A-Za-z0-9._-]", "_") + "_" + parts[2].replaceAll("[^A-Za-z0-9._-]", "_");
        }
        return coordinate.replaceAll("[^A-Za-z0-9._-]", "_");
    }

    public static boolean downloadAndInstallSync(Context context, String scId, String coordinate, LogSink sink) {
        String[] parts = coordinate.trim().split(":");
        if (parts.length < 3) {
            if (sink != null) sink.append("[ERROR] Invalid coordinate format (expected group:artifact:version): " + coordinate);
            return false;
        }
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
        if (sink != null) sink.append("[GET] " + aarUrl);
        File downloaded = enqueueAndWaitWithDownloadManager(context, aarUrl, folderName + ".aar", artifact + " " + version, sink);
        boolean isAar = true;
        if (downloaded == null || !downloaded.exists() || downloaded.length() < 128) {
            if (downloaded != null) downloaded.delete();
            if (sink != null) sink.append("[FALLBACK] Trying JAR: " + jarUrl);
            downloaded = enqueueAndWaitWithDownloadManager(context, jarUrl, folderName + ".jar", artifact + " " + version, sink);
            isAar = false;
        }
        if (downloaded == null || !downloaded.exists() || downloaded.length() < 128) {
            if (sink != null) sink.append("[ERROR] DownloadManager returned empty/failed file for " + coordinate);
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

            File jar = new File(targetDir, "classes.jar");
            if (!jar.exists() || jar.length() <= 0) {
                if (sink != null) sink.append("[ERROR] classes.jar missing after unpack in " + targetDir.getAbsolutePath());
                return false;
            }

            if (scId != null && !scId.trim().isEmpty()) {
                attachLibraryToProject(scId, folderName);
                if (sink != null) sink.append("[ON] Turned ON in project: " + folderName);
            }
            return true;
        } catch (Exception e) {
            StringWriter sw = new StringWriter();
            e.printStackTrace(new PrintWriter(sw));
            if (sink != null) sink.append("[EXCEPTION] " + sw.toString());
            Log.e(TAG, "Failed to install downloaded dependency: " + coordinate, e);
            return false;
        }
    }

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
                SketchwareUtil.toast(finalOk ? "Dependency imported & ON!" : "Failed to import dependency file.");
            });
        });
    }

    private static File enqueueAndWaitWithDownloadManager(
            Context context,
            String url,
            String fileName,
            String displayTitle,
            LogSink sink
    ) {
        DownloadManager dm = (DownloadManager) context.getSystemService(Context.DOWNLOAD_SERVICE);
        if (dm == null) {
            if (sink != null) sink.append("[ERROR] Android DownloadManager service unavailable.");
            return null;
        }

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
            if (sink != null) sink.append("[ERROR] DownloadManager enqueue failed: " + e.getMessage());
            return null;
        }

        final CountDownLatch latch = new CountDownLatch(1);
        final boolean[] success = {false};

        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context ctx, Intent intent) {
                long id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L);
                if (id == downloadId) {
                    success[0] = checkDownloadSuccess(dm, downloadId, sink);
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
            } catch (Exception ignored) {}
        }

        return (success[0] && destFile.exists()) ? destFile : null;
    }

    private static boolean checkDownloadSuccess(DownloadManager dm, long downloadId, LogSink sink) {
        DownloadManager.Query q = new DownloadManager.Query().setFilterById(downloadId);
        try (Cursor c = dm.query(q)) {
            if (c != null && c.moveToFirst()) {
                int statusIdx = c.getColumnIndex(DownloadManager.COLUMN_STATUS);
                int reasonIdx = c.getColumnIndex(DownloadManager.COLUMN_REASON);
                int status = statusIdx >= 0 ? c.getInt(statusIdx) : -1;
                if (status == DownloadManager.STATUS_SUCCESSFUL) {
                    return true;
                }
                int reason = reasonIdx >= 0 ? c.getInt(reasonIdx) : -1;
                if (sink != null) sink.append("[ERROR] DownloadManager failed (status=" + status + ", reason=" + reason + ")");
            }
        } catch (Exception e) {
            if (sink != null) sink.append("[ERROR] Query failed: " + e.getMessage());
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
        } catch (Exception ignored) {}
    }

    public static boolean isLibraryEnabledInProject(String scId, String libraryFolderName) {
        if (scId == null || libraryFolderName == null) return false;
        File localLibFile = new File(getProjectDir(scId), "local_library");
        if (!localLibFile.exists()) return false;
        try {
            String raw = readTextSafe(localLibFile).trim();
            if (raw.isEmpty()) return false;
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.optJSONObject(i);
                if (obj != null && libraryFolderName.equals(obj.optString("name"))) {
                    return true;
                }
            }
        } catch (Exception ignored) {}
        return false;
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

    private static int dp(Context ctx, int dp) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, dp, ctx.getResources().getDisplayMetrics()));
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
        } catch (Exception ignored) {}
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
