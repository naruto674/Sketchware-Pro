package pro.sketchware.activities.main.activities;

import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;
import android.util.Log;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.IdRes;
import androidx.annotation.NonNull;
import androidx.appcompat.app.ActionBarDrawerToggle;
import androidx.core.splashscreen.SplashScreen;
import androidx.drawerlayout.widget.DrawerLayout;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.fragment.app.FragmentTransaction;

import com.besome.sketch.design.DesignActivity;
import com.besome.sketch.lib.base.BasePermissionAppCompatActivity;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.snackbar.Snackbar;
import com.google.android.material.tabs.TabLayout;
import com.google.firebase.FirebaseApp;
import com.google.firebase.analytics.FirebaseAnalytics;
import com.google.firebase.messaging.FirebaseMessaging;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import a.a.a.DB;
import a.a.a.DeviceUtils;
import a.a.a.MapUtils;
import a.a.a.lC;
import mod.hey.studios.project.ProjectTracker;
import mod.hey.studios.project.backup.BackupFactory;
import mod.hey.studios.project.backup.BackupRestoreManager;
import mod.hey.studios.util.Helper;
import mod.hilal.saif.activities.tools.ConfigActivity;
import mod.tyron.backup.SingleCopyTask;
import pro.sketchware.R;
import pro.sketchware.activities.about.AboutActivity;
import pro.sketchware.activities.main.fragments.projects.ProjectsFragment;
import pro.sketchware.activities.main.fragments.projects_store.ProjectsStoreFragment;
import pro.sketchware.databinding.MainBinding;
import pro.sketchware.lib.base.BottomSheetDialogView;
import pro.sketchware.utility.DataResetter;
import pro.sketchware.utility.FileUtil;
import pro.sketchware.utility.SketchwareUtil;
import pro.sketchware.utility.UI;

public class MainActivity extends BasePermissionAppCompatActivity {
    private static final String PROJECTS_FRAGMENT_TAG = "projects_fragment";
    private static final int MENU_IMPORT_SMART_ZIP = 9101;
    private String pendingZipTargetProjectId = null;
    private boolean pendingZipCreateNewProject = false;

    private final ActivityResultLauncher<String[]> smartZipPickerLauncher =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri != null) {
                    if (pendingZipCreateNewProject) {
                        pendingZipCreateNewProject = false;
                        createNewProjectAndImportZip(uri);
                    } else if (pendingZipTargetProjectId != null) {
                        String targetId = pendingZipTargetProjectId;
                        pendingZipTargetProjectId = null;
                        importSmartZipIntoProject(uri, targetId, false);
                    }
                } else {
                    pendingZipCreateNewProject = false;
                    pendingZipTargetProjectId = null;
                }
            });
    private static final String PROJECTS_STORE_FRAGMENT_TAG = "projects_store_fragment";
    private ActionBarDrawerToggle drawerToggle;
    private DB u;
    private Snackbar storageAccessDenied;
    private MainBinding binding;
    private final OnBackPressedCallback closeDrawer = new OnBackPressedCallback(false) {
        @Override
        public void handleOnBackPressed() {
            binding.drawerLayout.closeDrawers();
        }
    };
    private ProjectsFragment projectsFragment;
    private ProjectsStoreFragment projectsStoreFragment;
    private Fragment activeFragment;
    @IdRes
    private int currentNavItemId = R.id.item_projects;

    public final ActivityResultLauncher<Intent> programInfoLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                Intent data = result.getData();
                if (result.getResultCode() == RESULT_OK && data != null) {
                    DataResetter.a(this, data.getBooleanExtra("onlyConfig", true));
                }
            });

    private static boolean isFirebaseInitialized(Context context) {
        try {
            return FirebaseApp.getApps(context) != null && !FirebaseApp.getApps(context).isEmpty();
        } catch (Exception e) {
            return false;
        }
    }

    @Override
    // onRequestPermissionsResult but for Storage access only, and only when granted
    public void g(int i) {
        if (i == 9501) {
            allFilesAccessCheck();

            if (activeFragment instanceof ProjectsFragment) {
                projectsFragment.refreshProjectsList();
            }
        }
    }

    @Override
    public void h(int i) {
        Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
        intent.setData(Uri.parse("package:" + getApplicationContext().getPackageName()));
        startActivity(intent);
    }

    @Override
    public void l() {
    }

    @Override
    public void m() {
    }

    public void n() {
        if (activeFragment instanceof ProjectsFragment) {
            projectsFragment.refreshProjectsList();
        }
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        drawerToggle.onConfigurationChanged(newConfig);
    }

    @Override
    public void onCreate(Bundle savedInstanceState) {
        SplashScreen.installSplashScreen(this);
        super.onCreate(savedInstanceState);
        enableEdgeToEdgeNoContrast();

        binding = MainBinding.inflate(getLayoutInflater());

        setContentView(binding.getRoot());
        setSupportActionBar(binding.toolbar);

        binding.statusBarOverlapper.setMinimumHeight(UI.getStatusBarHeight(this));
        UI.addSystemWindowInsetToPadding(binding.appbar, true, false, true, false);

        u = new DB(getApplicationContext(), "U1");
        int u1I0 = u.a("U1I0", -1);
        long u1I1 = u.e("U1I1");
        if (u1I1 <= 0) {
            u.a("U1I1", System.currentTimeMillis());
        }
        if (System.currentTimeMillis() - u1I1 > /* (a day) */ 1000 * 60 * 60 * 24) {
            u.a("U1I0", Integer.valueOf(u1I0 + 1));
        }

        Objects.requireNonNull(getSupportActionBar()).setDisplayHomeAsUpEnabled(true);
        getSupportActionBar().setTitle(null);

        getOnBackPressedDispatcher().addCallback(this, closeDrawer);

        drawerToggle = new ActionBarDrawerToggle(this, binding.drawerLayout, R.string.app_name, R.string.app_name);
        binding.drawerLayout.addDrawerListener(drawerToggle);
        binding.drawerLayout.addDrawerListener(new DrawerLayout.DrawerListener() {
            @Override
            public void onDrawerSlide(@NonNull View drawerView, float slideOffset) {
            }

            @Override
            public void onDrawerOpened(@NonNull View drawerView) {
                closeDrawer.setEnabled(true);
            }

            @Override
            public void onDrawerClosed(@NonNull View drawerView) {
                closeDrawer.setEnabled(false);
            }

            @Override
            public void onDrawerStateChanged(int newState) {
            }
        });

        boolean hasStorageAccess = isStoragePermissionGranted();
        if (!hasStorageAccess) {
            showNoticeNeedStorageAccess();
        }
        if (hasStorageAccess) {
            allFilesAccessCheck();
        }

        if (Intent.ACTION_VIEW.equals(getIntent().getAction())) {
            Uri data = getIntent().getData();
            if (data != null) {
                new SingleCopyTask(this, new SingleCopyTask.CallBackTask() {
                    @Override
                    public void onCopyPreExecute() {
                    }

                    @Override
                    public void onCopyProgressUpdate(int progress) {
                    }

                    @Override
                    public void onCopyPostExecute(@NonNull String path, boolean wasSuccessful, @NonNull String reason) {
                        if (wasSuccessful) {
                            BackupRestoreManager manager = new BackupRestoreManager(MainActivity.this, projectsFragment);

                            if (BackupFactory.zipContainsFile(path, "local_libs")) {
                                new MaterialAlertDialogBuilder(MainActivity.this)
                                        .setTitle(R.string.common_word_warning)
                                        .setMessage(BackupRestoreManager.getRestoreIntegratedLocalLibrariesMessage(false, -1, -1, null))
                                        .setPositiveButton(R.string.common_word_copy, (dialog, which) -> manager.doRestore(path, true))
                                        .setNegativeButton(R.string.main_dont_copy, (dialog, which) -> manager.doRestore(path, false))
                                        .setNeutralButton(R.string.common_word_cancel, null)
                                        .show();
                            } else {
                                manager.doRestore(path, true);
                            }

                            // Clear intent so it doesn't duplicate
                            getIntent().setData(null);
                        } else {
                            SketchwareUtil.toastError(Helper.getResString(R.string.main_failed_copy_backup_temp, reason), Toast.LENGTH_LONG);
                        }
                    }
                }).copyFile(data);
            }
        }

        binding.tabs.setClipToOutline(true);
        binding.tabs.addOnTabSelectedListener(new TabLayout.OnTabSelectedListener() {
            @Override
            public void onTabSelected(TabLayout.Tab tab) {
                int position = tab.getPosition();
                if (position == 0) {
                    navigateToProjectsFragment();
                } else if (position == 1) {
                    navigateToSketchubFragment();
                }
            }

            @Override
            public void onTabUnselected(TabLayout.Tab tab) {}

            @Override
            public void onTabReselected(TabLayout.Tab tab) {}
        });
        UI.addSystemWindowInsetToMargin(binding.tabs, true, false, true, true);
        UI.addSystemWindowInsetToMargin(binding.createNewProject, false, false, true, true);

        if (savedInstanceState != null) {
            projectsFragment = (ProjectsFragment) getSupportFragmentManager().findFragmentByTag(PROJECTS_FRAGMENT_TAG);
            projectsStoreFragment = (ProjectsStoreFragment) getSupportFragmentManager().findFragmentByTag(PROJECTS_STORE_FRAGMENT_TAG);
            currentNavItemId = savedInstanceState.getInt("selected_tab_id");
            Fragment current = getFragmentForNavId(currentNavItemId);
            if (current instanceof ProjectsFragment) {
                activeFragment = projectsStoreFragment;
                navigateToProjectsFragment();
            } else if (current instanceof ProjectsStoreFragment) {
                activeFragment = projectsFragment;
                navigateToSketchubFragment();
            }

            return;
        }

        navigateToProjectsFragment();
    }

    private Fragment getFragmentForNavId(int navItemId) {
        if (navItemId == R.id.item_projects) {
            return projectsFragment;
        } else if (navItemId == R.id.item_sketchub) {
            return projectsStoreFragment;
        }
        throw new IllegalArgumentException();
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt("selected_tab_id", currentNavItemId);
    }

    private void navigateToProjectsFragment() {
        if (projectsFragment == null) {
            projectsFragment = new ProjectsFragment();
        }

        boolean shouldShow = true;
        FragmentManager fm = getSupportFragmentManager();
        FragmentTransaction transaction = fm.beginTransaction();

        binding.createNewProject.show();
        if (activeFragment != null) transaction.hide(activeFragment);
        if (fm.findFragmentByTag(PROJECTS_FRAGMENT_TAG) == null) {
            shouldShow = false;
            transaction.add(binding.container.getId(), projectsFragment, PROJECTS_FRAGMENT_TAG);
        }
        if (shouldShow) transaction.show(projectsFragment);
        transaction.commit();

        activeFragment = projectsFragment;
        currentNavItemId = R.id.item_projects;
        TabLayout.Tab projectsTab = binding.tabs.getTabAt(0);
        if (projectsTab != null && !projectsTab.isSelected()) {
            projectsTab.select();
        }
    }

    private void navigateToSketchubFragment() {
        if (projectsStoreFragment == null) {
            projectsStoreFragment = new ProjectsStoreFragment();
        }

        boolean shouldShow = true;
        FragmentManager fm = getSupportFragmentManager();
        FragmentTransaction transaction = fm.beginTransaction();

        binding.createNewProject.hide();
        if (activeFragment != null) transaction.hide(activeFragment);
        if (fm.findFragmentByTag(PROJECTS_STORE_FRAGMENT_TAG) == null) {
            shouldShow = false;
            transaction.add(binding.container.getId(), projectsStoreFragment, PROJECTS_STORE_FRAGMENT_TAG);
        }
        if (shouldShow) transaction.show(projectsStoreFragment);
        transaction.commit();

        activeFragment = projectsStoreFragment;
        currentNavItemId = R.id.item_sketchub;
        TabLayout.Tab storeTab = binding.tabs.getTabAt(1);
        if (storeTab != null && !storeTab.isSelected()) {
            storeTab.select();
        }
    }

    @NonNull
    private BottomSheetDialogView getBottomSheetDialogView() {
        BottomSheetDialogView bottomSheetDialog = new BottomSheetDialogView(this);
        bottomSheetDialog.setTitle(Helper.getResString(R.string.main_major_changes_title));
        bottomSheetDialog.setDescription(Helper.getResString(R.string.main_major_changes_description));

        bottomSheetDialog.setPositiveButton(Helper.getResString(R.string.main_view_changes), (dialog, which) -> {
            ConfigActivity.setSetting(ConfigActivity.SETTING_CRITICAL_UPDATE_REMINDER, true);
            Intent launcher = new Intent(this, AboutActivity.class);
            launcher.putExtra("select", "changelog");
            startActivity(launcher);
        });
        bottomSheetDialog.setCancelable(false);
        return bottomSheetDialog;
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        MenuItem importZipItem = menu.add(Menu.NONE, MENU_IMPORT_SMART_ZIP, Menu.NONE, "Import ZIP");
        importZipItem.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
        return super.onCreateOptionsMenu(menu);
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        if (drawerToggle.onOptionsItemSelected(item)) {
            return true;
        } else if (item.getItemId() == MENU_IMPORT_SMART_ZIP) {
            showSmartZipModeDialog();
            return true;
        } else {
            return super.onOptionsItemSelected(item);
        }
    }

    private void showSmartZipModeDialog() {
        String[] options = new String[]{
                "New Project (Auto-Create from ZIP)",
                "Old Project (Clean Replace)"
        };
        new MaterialAlertDialogBuilder(this)
                .setTitle("Import ZIP")
                .setItems(options, (dialog, which) -> {
                    if (which == 0) {
                        pendingZipCreateNewProject = true;
                        pendingZipTargetProjectId = null;
                        smartZipPickerLauncher.launch(new String[]{"application/zip", "application/octet-stream", "*/*"});
                    } else {
                        showSmartZipProjectPicker();
                    }
                })
                .setNegativeButton(R.string.common_word_cancel, null)
                .show();
    }

    private void showSmartZipProjectPicker() {
        ArrayList<HashMap<String, Object>> projects = lC.a();
        if (projects.isEmpty()) {
            SketchwareUtil.toastError("Koi existing project nahi mila. New Project option use karein.");
            return;
        }
        Collections.sort(projects, (a, b) -> {
            try {
                int idA = Integer.parseInt(MapUtils.c(a, "sc_id"));
                int idB = Integer.parseInt(MapUtils.c(b, "sc_id"));
                return Integer.compare(idB, idA);
            } catch (Exception e) {
                return 0;
            }
        });

        String[] projectIds = new String[projects.size()];
        String[] labels = new String[projects.size()];
        for (int i = 0; i < projects.size(); i++) {
            HashMap<String, Object> p = projects.get(i);
            String id = MapUtils.c(p, "sc_id");
            String appName = MapUtils.c(p, "my_app_name");
            String pkg = MapUtils.c(p, "my_sc_pkg_name");
            projectIds[i] = id;
            labels[i] = (appName.isEmpty() ? "Project" : appName) + " (" + pkg + ") • ID: " + id;
        }

        new MaterialAlertDialogBuilder(this)
                .setTitle("Select Project (Old Files Auto-Clear)")
                .setItems(labels, (dialog, which) -> {
                    pendingZipCreateNewProject = false;
                    pendingZipTargetProjectId = projectIds[which];
                    smartZipPickerLauncher.launch(new String[]{"application/zip", "application/octet-stream", "*/*"});
                })
                .setNegativeButton(R.string.common_word_cancel, null)
                .show();
    }

    private void createNewProjectAndImportZip(Uri zipUri) {
        SketchwareUtil.toast("Scanning ZIP & creating project...");
        Executors.newSingleThreadExecutor().execute(() -> {
            try {
                byte[] zipBytes = readAllBytesFromUri(zipUri);
                String detectedPkg = detectPackageFromZipBytes(zipBytes);
                String appName = deriveAppNameFromPackage(detectedPkg);
                String wsName = appName.replaceAll("[^A-Za-z0-9]", "");
                if (wsName.isEmpty()) wsName = lC.c();

                String newScId = lC.b();
                HashMap<String, Object> projMap = new HashMap<>();
                projMap.put("sc_id", newScId);
                projMap.put("my_sc_pkg_name", detectedPkg);
                projMap.put("my_app_name", appName);
                projMap.put("my_ws_name", wsName);
                projMap.put("sc_ver_code", "1");
                projMap.put("sc_ver_name", "1.0");
                projMap.put("sketchware_ver", 150);
                projMap.put("proj_type", 0);
                projMap.put("custom_icon", false);
                projMap.put("isIconAdaptive", false);
                projMap.put("color_accent", -16740915);
                projMap.put("color_primary", -16740915);
                projMap.put("color_primary_dark", -16743230);
                projMap.put("color_control_highlight", 536907213);
                projMap.put("color_control_normal", -11053224);
                projMap.put("my_sc_reg_dt", new SimpleDateFormat("yyyyMMddHHmmss", Locale.US).format(new Date()));

                lC.a(newScId, projMap);

                extractZipBytesIntoProject(zipBytes, newScId, false);

                runOnUiThread(() -> {
                    if (projectsFragment != null) {
                        projectsFragment.refreshProjectsList();
                    }
                    SketchwareUtil.toast("Created " + appName + " (" + detectedPkg + ") • ID " + newScId);
                    openProjectInDesignActivity(newScId);
                });
            } catch (Exception e) {
                runOnUiThread(() -> SketchwareUtil.toastError("Auto-create failed: " + e.getMessage(), Toast.LENGTH_LONG));
            }
        });
    }

    private void importSmartZipIntoProject(Uri zipUri, String scId, boolean autoOpen) {
        SketchwareUtil.toast("Cleaning old files & importing into Project " + scId + "...");
        Executors.newSingleThreadExecutor().execute(() -> {
            try {
                byte[] zipBytes = readAllBytesFromUri(zipUri);
                String summary = extractZipBytesIntoProject(zipBytes, scId, true);

                runOnUiThread(() -> {
                    if (projectsFragment != null) {
                        projectsFragment.refreshProjectsList();
                    }
                    if (autoOpen) {
                        openProjectInDesignActivity(scId);
                    } else {
                        new MaterialAlertDialogBuilder(MainActivity.this)
                                .setTitle("Clean Import Complete")
                                .setMessage(summary)
                                .setPositiveButton("Open Project", (d, w) -> openProjectInDesignActivity(scId))
                                .setNegativeButton(R.string.common_word_ok, null)
                                .show();
                    }
                });
            } catch (Exception e) {
                runOnUiThread(() -> SketchwareUtil.toastError("ZIP import failed: " + e.getMessage(), Toast.LENGTH_LONG));
            }
        });
    }

    private String extractZipBytesIntoProject(byte[] zipBytes, String scId, boolean clearOldFiles) throws IOException {
        int codeCount = 0;
        int drawableCount = 0;
        int layoutCount = 0;
        int valuesCount = 0;
        int otherResCount = 0;
        boolean manifestImported = false;

        File projectBase = new File(FileUtil.getExternalStorageDir(), ".sketchware/data/" + scId);
        File javaDir = new File(projectBase, "files/java");
        File resBase = new File(projectBase, "files/resource");

        if (clearOldFiles) {
            deleteDirContents(javaDir);
            String[] resBuckets = {"drawable", "drawable-nodpi", "layout", "values", "values-night", "anim", "color", "menu", "xml"};
            for (String bucket : resBuckets) {
                deleteDirContents(new File(resBase, bucket));
            }
            File oldManifest = new File(projectBase, "custom_AndroidManifest.xml");
            if (oldManifest.exists()) {
                oldManifest.delete();
            }
        }

        javaDir.mkdirs();

        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zipBytes))) {
            ZipEntry entry;
            byte[] buffer = new byte[8192];
            while ((entry = zis.getNextEntry()) != null) {
                if (entry.isDirectory()) continue;
                String rawName = entry.getName().replace('\\', '/');
                String lower = rawName.toLowerCase(Locale.US);
                String baseName = rawName.contains("/") ? rawName.substring(rawName.lastIndexOf('/') + 1) : rawName;
                if (baseName.isEmpty() || baseName.startsWith(".") || lower.contains("__macosx/")) continue;

                File targetFile = null;
                if (baseName.equalsIgnoreCase("custom_AndroidManifest.xml") || baseName.equalsIgnoreCase("AndroidManifest.xml")) {
                    targetFile = new File(projectBase, "custom_AndroidManifest.xml");
                    manifestImported = true;
                } else if (lower.endsWith(".kt") || lower.endsWith(".java")) {
                    targetFile = new File(javaDir, baseName);
                    codeCount++;
                } else if (lower.contains("/drawable-nodpi/") || lower.startsWith("drawable-nodpi/")) {
                    targetFile = new File(resBase, "drawable/" + baseName);
                    drawableCount++;
                } else if (lower.contains("/drawable/") || lower.startsWith("drawable/")) {
                    targetFile = new File(resBase, "drawable/" + baseName);
                    drawableCount++;
                } else if (lower.contains("/layout/") || lower.startsWith("layout/")) {
                    targetFile = new File(resBase, "layout/" + baseName);
                    layoutCount++;
                } else if (lower.contains("/values-night/") || lower.startsWith("values-night/")) {
                    targetFile = new File(resBase, "values-night/" + baseName);
                    valuesCount++;
                } else if (lower.contains("/values/") || lower.startsWith("values/")) {
                    targetFile = new File(resBase, "values/" + baseName);
                    valuesCount++;
                } else if (lower.contains("/anim/") || lower.startsWith("anim/")) {
                    targetFile = new File(resBase, "anim/" + baseName);
                    otherResCount++;
                } else if (lower.contains("/color/") || lower.startsWith("color/")) {
                    targetFile = new File(resBase, "color/" + baseName);
                    otherResCount++;
                } else if (lower.contains("/menu/") || lower.startsWith("menu/")) {
                    targetFile = new File(resBase, "menu/" + baseName);
                    otherResCount++;
                } else if (lower.contains("/xml/") || lower.startsWith("xml/")) {
                    targetFile = new File(resBase, "xml/" + baseName);
                    otherResCount++;
                }

                if (targetFile != null) {
                    File parent = targetFile.getParentFile();
                    if (parent != null && !parent.exists()) parent.mkdirs();
                    try (FileOutputStream fos = new FileOutputStream(targetFile)) {
                        int len;
                        while ((len = zis.read(buffer)) > 0) {
                            fos.write(buffer, 0, len);
                        }
                    }
                }
                zis.closeEntry();
            }
        }

        File buildCfg = new File(projectBase, "build_config");
        if (!buildCfg.exists()) {
            FileUtil.writeFile(buildCfg.getAbsolutePath(), "{\"dexer\":\"D8\"}");
        }

        return "Smart ZIP Import Done (Project " + scId + "):\n"
                + "• Old Files Cleared: " + (clearOldFiles ? "Yes" : "Fresh Project") + "\n"
                + "• Kotlin/Java: " + codeCount + "\n"
                + "• Drawables: " + drawableCount + "\n"
                + "• Layouts: " + layoutCount + "\n"
                + "• Values: " + valuesCount + "\n"
                + "• Other Res: " + otherResCount + "\n"
                + "• Custom Manifest: " + (manifestImported ? "Imported" : "Not in ZIP");
    }

    private void openProjectInDesignActivity(String scId) {
        Intent intent = new Intent(MainActivity.this, DesignActivity.class);
        ProjectTracker.setScId(scId);
        intent.putExtra("sc_id", scId);
        intent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        startActivity(intent);
    }

    private byte[] readAllBytesFromUri(Uri uri) throws IOException {
        try (InputStream is = getContentResolver().openInputStream(uri);
             ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
            if (is == null) throw new IOException("Cannot open selected ZIP");
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) != -1) {
                baos.write(buf, 0, n);
            }
            return baos.toByteArray();
        }
    }

    private String detectPackageFromZipBytes(byte[] zipBytes) {
        Pattern pkgPattern = Pattern.compile("^\\s*package\\s+([a-zA-Z_][a-zA-Z0-9_.]*)", Pattern.MULTILINE);
        Pattern manifestPkgPattern = Pattern.compile("package\\s*=\\s*\"([a-zA-Z_][a-zA-Z0-9_.]*)\"");
        String manifestFallback = null;

        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zipBytes))) {
            ZipEntry entry;
            byte[] buf = new byte[4096];
            while ((entry = zis.getNextEntry()) != null) {
                if (entry.isDirectory()) continue;
                String name = entry.getName().replace('\\', '/').toLowerCase(Locale.US);
                if (name.contains("__macosx/")) continue;

                if (name.endsWith(".kt") || name.endsWith(".java")) {
                    ByteArrayOutputStream sb = new ByteArrayOutputStream();
                    int len;
                    while ((len = zis.read(buf)) > 0 && sb.size() < 4096) {
                        sb.write(buf, 0, len);
                    }
                    String head = new String(sb.toByteArray(), StandardCharsets.UTF_8);
                    Matcher m = pkgPattern.matcher(head);
                    if (m.find()) {
                        return m.group(1);
                    }
                } else if (name.endsWith("androidmanifest.xml") && manifestFallback == null) {
                    ByteArrayOutputStream sb = new ByteArrayOutputStream();
                    int len;
                    while ((len = zis.read(buf)) > 0 && sb.size() < 8192) {
                        sb.write(buf, 0, len);
                    }
                    String head = new String(sb.toByteArray(), StandardCharsets.UTF_8);
                    Matcher m = manifestPkgPattern.matcher(head);
                    if (m.find()) {
                        manifestFallback = m.group(1);
                    }
                }
                zis.closeEntry();
            }
        } catch (Exception ignored) {
        }
        return manifestFallback != null ? manifestFallback : "com.sketchware.imported";
    }

    private String deriveAppNameFromPackage(String pkg) {
        if (pkg == null || pkg.isEmpty()) return "ImportedApp";
        String[] parts = pkg.split("\\.");
        String last = parts[parts.length - 1].replaceAll("[^A-Za-z0-9]", "");
        if (last.isEmpty()) return "ImportedApp";
        return Character.toUpperCase(last.charAt(0)) + last.substring(1);
    }

    private void deleteDirContents(File dir) {
        if (dir == null || !dir.exists()) return;
        File[] children = dir.listFiles();
        if (children == null) return;
        for (File child : children) {
            if (child.isDirectory()) {
                deleteDirContents(child);
            }
            child.delete();
        }
    }

    @Override
    public void onPostCreate(Bundle savedInstanceState) {
        super.onPostCreate(savedInstanceState);
        drawerToggle.syncState();
        if (isFirebaseInitialized(this)) {
            FirebaseMessaging.getInstance().subscribeToTopic("all");
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        /* Check if the device is running low on storage space */
        long freeMegabytes = DeviceUtils.c();
        if (freeMegabytes < 100 && freeMegabytes > 0) {
            showNoticeNotEnoughFreeStorageSpace();
        }
        if (isStoragePermissionGranted() && storageAccessDenied != null && storageAccessDenied.isShown()) {
            storageAccessDenied.dismiss();
        }
        Bundle bundle = new Bundle();
        bundle.putString(FirebaseAnalytics.Param.SCREEN_NAME, "MainActivity");
        bundle.putString(FirebaseAnalytics.Param.SCREEN_CLASS, "MainActivity");
        mAnalytics.logEvent(FirebaseAnalytics.Event.SCREEN_VIEW, bundle);
    }

    private void allFilesAccessCheck() {
        if (Build.VERSION.SDK_INT > 29) {
            File optOutFile = new File(getFilesDir(), ".skip_all_files_access_notice");
            boolean granted = Environment.isExternalStorageManager();

            if (!optOutFile.exists() && !granted) {
                MaterialAlertDialogBuilder dialog = new MaterialAlertDialogBuilder(this);
                dialog.setIcon(R.drawable.ic_expire_48dp);
                dialog.setTitle(R.string.title_android_11_storage_access);
                dialog.setMessage(R.string.main_android11_storage_permission_message);
                dialog.setPositiveButton(R.string.common_word_settings, (v, which) -> {
                    FileUtil.requestAllFilesAccessPermission(this);
                    v.dismiss();
                });
                dialog.setNegativeButton(R.string.common_word_skip, null);
                dialog.setNeutralButton(R.string.common_word_don_t_show_anymore, (v, which) -> {
                    try {
                        if (!optOutFile.createNewFile())
                            throw new IOException("Failed to create file " + optOutFile);
                    } catch (IOException e) {
                        Log.e("MainActivity", "Error while trying to create " + "\"Don't show Android 11 hint\" dialog file: " + e.getMessage(), e);
                    }
                    v.dismiss();
                });
                dialog.show();
            }
        }
    }

    private void showNoticeNeedStorageAccess() {
        MaterialAlertDialogBuilder dialog = new MaterialAlertDialogBuilder(this);
        dialog.setTitle(R.string.common_message_permission_title_storage);
        dialog.setIcon(R.drawable.color_about_96);
        dialog.setMessage(R.string.common_message_permission_need_load_project);
        dialog.setPositiveButton(R.string.common_word_ok, (v, which) -> {
            v.dismiss();
            requestStoragePermission(9501);
        });
        dialog.show();
    }

    private void showNoticeNotEnoughFreeStorageSpace() {
        MaterialAlertDialogBuilder dialog = new MaterialAlertDialogBuilder(this);
        dialog.setTitle(R.string.common_message_insufficient_storage_space_title);
        dialog.setIcon(R.drawable.high_priority_96_red);
        dialog.setMessage(R.string.common_message_insufficient_storage_space);
        dialog.setPositiveButton(R.string.common_word_ok, null);
        dialog.show();
    }

    public void s() {
        if (storageAccessDenied == null || !storageAccessDenied.isShown()) {
            storageAccessDenied = Snackbar.make(binding.layoutCoordinator, Helper.getResString(R.string.common_message_permission_denied), Snackbar.LENGTH_INDEFINITE);
            storageAccessDenied.setAction(Helper.getResString(R.string.common_word_settings), v -> {
                storageAccessDenied.dismiss();
                requestStoragePermission(9501);
            });
            storageAccessDenied.setActionTextColor(Color.YELLOW);
            storageAccessDenied.show();
        }
    }

}