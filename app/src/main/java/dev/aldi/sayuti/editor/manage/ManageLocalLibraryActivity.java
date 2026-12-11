package dev.aldi.sayuti.editor.manage;

import static dev.aldi.sayuti.editor.manage.LocalLibrariesUtil.createLibraryMap;
import static dev.aldi.sayuti.editor.manage.LocalLibrariesUtil.deleteSelectedLocalLibraries;
import static dev.aldi.sayuti.editor.manage.LocalLibrariesUtil.getAllLocalLibraries;
import static dev.aldi.sayuti.editor.manage.LocalLibrariesUtil.getLocalLibFile;
import static dev.aldi.sayuti.editor.manage.LocalLibrariesUtil.getLocalLibraries;
import static dev.aldi.sayuti.editor.manage.LocalLibrariesUtil.rewriteLocalLibFile;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.format.DateUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.SwitchCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.besome.sketch.lib.base.BaseAppCompatActivity;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.gson.Gson;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import a.a.a.MA;
import a.a.a.UiUtils;
import mod.hey.studios.build.BuildSettings;
import mod.hey.studios.project.ProjectSettings;
import mod.hey.studios.util.Helper;
import pro.sketchware.R;
import pro.sketchware.databinding.ManageLocallibrariesBinding;
import pro.sketchware.databinding.ViewItemLocalLibSearchBinding;
import pro.sketchware.utility.AnalyticsHelper;
import pro.sketchware.utility.FileUtil;
import pro.sketchware.utility.SketchwareUtil;

public class ManageLocalLibraryActivity extends BaseAppCompatActivity {

    private static final String PREF_NAME = "local_lib_categories_v2";
    private static final String KEY_CUSTOM_CATS = "custom_categories";
    private static final String KEY_LIB_CAT_PREFIX = "lib_cat_";

    private static final String CAT_ALL = "All";
    private static final String CAT_LATEST_BATCH = "Latest Batch";
    private static final String CAT_ENABLED = "Enabled";
    private static final String CAT_UI = "UI & Glass";
    private static final String CAT_ANDROIDX = "AndroidX";
    private static final String CAT_KOTLIN = "Kotlin";
    private static final String CAT_NETWORK = "Network";
    private static final String CAT_OTHER = "Other";

    private static final String[] BUILTIN_CATEGORIES = {
            CAT_ALL, CAT_LATEST_BATCH, CAT_ENABLED, CAT_UI, CAT_ANDROIDX, CAT_KOTLIN, CAT_NETWORK, CAT_OTHER
    };

    private final LibraryAdapter adapter = new LibraryAdapter();
    private final SearchAdapter searchAdapter = new SearchAdapter();
    private final List<LocalLibrary> allLoadedLibraries = new ArrayList<>();
    private final Map<String, Long> libraryTimestamps = new HashMap<>();
    private final Map<String, Long> libraryByteSizes = new HashMap<>();
    private final Map<String, String> librarySizeLabels = new HashMap<>();
    private final Map<String, Integer> libraryFileCounts = new HashMap<>();
    private final Map<String, String> libraryPackages = new HashMap<>();
    private final Map<String, String> librarySources = new HashMap<>();
    private final Map<String, Integer> libraryBatchIds = new HashMap<>();
    private final Set<String> customCategories = new LinkedHashSet<>();

    private ArrayList<HashMap<String, Object>> projectUsedLibs = new ArrayList<>();
    private boolean notAssociatedWithProject;
    private boolean searchBarExpanded;
    private BuildSettings buildSettings;
    private ManageLocallibrariesBinding binding;
    private String scId;
    private String selectedCategory = CAT_ALL;
    private SharedPreferences prefs;

    private final ActivityResultLauncher<String[]> inbuiltFileManagerLibPicker =
            registerForActivityResult(new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri != null) {
                    String name = "library_" + System.currentTimeMillis() + ".aar";
                    try (android.database.Cursor c = getContentResolver().query(uri, null, null, null, null)) {
                        if (c != null && c.moveToFirst()) {
                            int idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                            if (idx >= 0) name = c.getString(idx);
                        }
                    } catch (Exception ignored) {}
                    SketchwareUtil.toast("Importing " + name + " in background...");
                    BackgroundDependencyManager.installFromUriInBackground(
                            this,
                            notAssociatedWithProject ? null : scId,
                            uri,
                            name,
                            this::runLoadLocalLibrariesTask
                    );
                }
            });

    private TextView summaryStatsView;
    private LinearLayout categoryChipRow;
    private MaterialCardView batchBannerCard;
    private TextView batchTitleView;
    private TextView batchSubView;
    private TextView btnEnableBatch;
    private TextView btnDisableBatch;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        enableEdgeToEdgeNoContrast();
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        loadCustomCategories();

        binding = ManageLocallibrariesBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        applyModernLightTheme();
        setupHeaderPanels();

        {
            View view1 = binding.searchBar;
            ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) view1.getLayoutParams();
            int end = lp.getMarginEnd();
            int start = lp.getMarginStart();
            ViewCompat.setOnApplyWindowInsetsListener(view1, (v, i) -> {
                Insets insets = i.getInsets(WindowInsetsCompat.Type.displayCutout());
                lp.setMarginEnd(end + insets.right);
                lp.setMarginStart(start + insets.left);
                v.setLayoutParams(lp);
                return i;
            });
        }

        {
            View view1 = binding.contextualToolbarContainer;
            int left = view1.getPaddingLeft();
            int top = view1.getPaddingTop();
            int right = view1.getPaddingRight();
            int bottom = view1.getPaddingBottom();
            ViewCompat.setOnApplyWindowInsetsListener(view1, (v, i) -> {
                Insets insets = i.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
                v.setPadding(left + insets.left, top + insets.top, right + insets.right, bottom);
                return i;
            });
        }

        {
            View view1 = binding.librariesList;
            int left = view1.getPaddingLeft();
            int top = view1.getPaddingTop();
            int right = view1.getPaddingRight();
            int bottom = view1.getPaddingBottom();
            ViewCompat.setOnApplyWindowInsetsListener(view1, (v, i) -> {
                Insets insets = i.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
                v.setPadding(left + insets.left, top, right + insets.right, bottom + insets.bottom);
                return i;
            });
        }

        {
            View view1 = binding.searchList;
            int left = view1.getPaddingLeft();
            int top = view1.getPaddingTop();
            int right = view1.getPaddingRight();
            int bottom = view1.getPaddingBottom();
            ViewCompat.setOnApplyWindowInsetsListener(view1, (v, i) -> {
                Insets insets = i.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
                v.setPadding(left + insets.left, top, right + insets.right, bottom + insets.bottom);
                return i;
            });
        }

        {
            View view1 = binding.downloadLibraryButton;
            ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) view1.getLayoutParams();
            int bottom = lp.bottomMargin;
            ViewCompat.setOnApplyWindowInsetsListener(view1, (v, i) -> {
                Insets insets = i.getInsets(WindowInsetsCompat.Type.systemBars());
                lp.bottomMargin = bottom + insets.bottom;
                v.setLayoutParams(lp);
                return i;
            });
        }

        if (getIntent().hasExtra("sc_id")) {
            scId = Objects.requireNonNull(getIntent().getStringExtra("sc_id"));
            buildSettings = new BuildSettings(scId);
            notAssociatedWithProject = scId.equals("system");
        }

        adapter.setOnLocalLibrarySelectedStateChangedListener(item -> {
            long selectedItemCount = getSelectedLocalLibrariesCount();
            if (selectedItemCount > 0 && adapter.isSelectionModeEnabled) {
                binding.contextualToolbar.setTitle(String.valueOf(selectedItemCount));
                expandContextualToolbar();
            } else {
                adapter.isSelectionModeEnabled = false;
                collapseContextualToolbar();
            }
        });

        binding.librariesList.setAdapter(adapter);
        binding.searchList.setAdapter(searchAdapter);

        binding.searchBar.setNavigationOnClickListener(v -> {
            if (!UiUtils.a()) {
                getOnBackPressedDispatcher().onBackPressed();
            }
        });

        binding.contextualToolbar.setNavigationOnClickListener(v -> hideContextualToolbarAndClearSelection());
        binding.contextualToolbar.setOnMenuItemClickListener(item -> {
            int id = item.getItemId();
            if (id == R.id.action_select_all) {
                setLocalLibrariesSelected(true);
                binding.contextualToolbar.setTitle(String.valueOf(getSelectedLocalLibrariesCount()));
                return true;
            } else if (id == R.id.action_delete_selected_local_libraries) {
                k();
                Executors.newSingleThreadExecutor().execute(() -> {
                    deleteSelectedLocalLibraries(scId, adapter.getLocalLibraries(), projectUsedLibs);
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        h();
                        SketchwareUtil.toast(Helper.getResString(R.string.common_word_deleted_successfully));
                        adapter.isSelectionModeEnabled = false;
                        collapseContextualToolbar();
                        runLoadLocalLibrariesTask();
                    });
                });
                return true;
            }
            return false;
        });

        binding.downloadLibraryButton.setOnClickListener(v -> {
            if (getSupportFragmentManager().findFragmentByTag("library_downloader_dialog") != null) {
                return;
            }
            Bundle bundle = new Bundle();
            bundle.putBoolean("notAssociatedWithProject", notAssociatedWithProject);
            bundle.putSerializable("buildSettings", buildSettings);
            bundle.putString("localLibFile", getLocalLibFile(scId).getAbsolutePath());
            bundle.putInt("minSdk", new ProjectSettings(scId).getMinSdkVersion());

            LibraryDownloaderDialogFragment fragment = new LibraryDownloaderDialogFragment();
            fragment.setArguments(bundle);
            fragment.setOnLibraryDownloadedTask(this::runLoadLocalLibrariesTask);
            fragment.show(getSupportFragmentManager(), "library_downloader_dialog");
        });

        binding.downloadLibraryButton.setOnLongClickListener(v -> {
            final android.widget.EditText input = new android.widget.EditText(this);
            input.setHint("com.github.styropyr0:Prismal:v1.0.9");
            int pad = dp(18);
            android.widget.FrameLayout container = new android.widget.FrameLayout(this);
            container.setPadding(pad, dp(8), pad, 0);
            container.addView(input);

            new MaterialAlertDialogBuilder(this)
                    .setTitle("Background Dependency Download")
                    .setMessage("Uses Android inbuilt DownloadManager in background. Enter Maven/JitPack coordinate or auto-detect missing project dependencies:")
                    .setView(container)
                    .setPositiveButton("Download", (d, w) -> {
                        String coord = input.getText().toString().trim();
                        if (!coord.isEmpty()) {
                            SketchwareUtil.toast("Downloading in background via DownloadManager...");
                            BackgroundDependencyManager.downloadCoordinateInBackground(
                                    this,
                                    notAssociatedWithProject ? null : scId,
                                    coord,
                                    this::runLoadLocalLibrariesTask
                            );
                        }
                    })
                    .setNeutralButton("Auto-Detect App Deps", (d, w) -> {
                        if (notAssociatedWithProject) {
                            SketchwareUtil.toast("Open from a project to auto-detect dependencies.");
                            return;
                        }
                        SketchwareUtil.toast("Scanning & downloading missing dependencies...");
                        BackgroundDependencyManager.autoResolveMissingDependenciesAsync(
                                this,
                                scId,
                                this::runLoadLocalLibrariesTask
                        );
                    })
                    .setNegativeButton("File Manager (.aar/.jar)", (d, w) ->
                            inbuiltFileManagerLibPicker.launch(new String[]{"*/*"}))
                    .show();
            return true;
        });

        binding.searchView.getEditText().addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void afterTextChanged(Editable s) {
                String value = s.toString().trim();
                searchAdapter.filter(allLoadedLibraries, value);
                if (value.length() > 2) {
                    AnalyticsHelper.logFeatureSearch(ManageLocalLibraryActivity.this, value, "local_libraries");
                }
            }

            @Override
            public void onTextChanged(CharSequence newText, int start, int before, int count) {}
        });

        runLoadLocalLibrariesTask();

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (searchBarExpanded) {
                    hideContextualToolbarAndClearSelection();
                } else if (binding.searchView.isShowing()) {
                    binding.searchView.hide();
                } else {
                    finish();
                }
            }
        });
    }

    private void applyModernLightTheme() {
        int bgLight = Color.parseColor("#F5F7FB");
        binding.getRoot().setBackgroundColor(bgLight);
        binding.appBarLayout.setBackgroundColor(bgLight);
        binding.appBarLayout.setElevation(0f);
        binding.librariesList.setBackgroundColor(bgLight);
        binding.librariesList.setClipToPadding(false);
        binding.librariesList.setPadding(dp(12), dp(4), dp(12), dp(92));
        binding.searchBar.setBackgroundTintList(ColorStateList.valueOf(Color.WHITE));
        binding.searchBar.setElevation(dp(2));
        binding.downloadLibraryButton.setBackgroundTintList(ColorStateList.valueOf(Color.parseColor("#0F172A")));
        binding.downloadLibraryButton.setTextColor(Color.WHITE);
        binding.downloadLibraryButton.setIconTint(ColorStateList.valueOf(Color.WHITE));
        binding.downloadLibraryButton.setElevation(dp(6));
    }

    private void setupHeaderPanels() {
        // 1. Compact Stats Strip (Total count, Enabled count, Total MB)
        summaryStatsView = new TextView(this);
        summaryStatsView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        summaryStatsView.setTypeface(Typeface.DEFAULT_BOLD);
        summaryStatsView.setTextColor(Color.parseColor("#64748B"));
        summaryStatsView.setPadding(dp(18), dp(2), dp(18), dp(6));
        summaryStatsView.setVisibility(View.GONE);
        binding.appBarLayout.addView(summaryStatsView, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        ));

        // 2. Horizontal Category Filter Strip
        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        hsv.setClipToPadding(false);
        hsv.setPadding(dp(14), dp(2), dp(14), dp(8));

        categoryChipRow = new LinearLayout(this);
        categoryChipRow.setOrientation(LinearLayout.HORIZONTAL);
        categoryChipRow.setGravity(Gravity.CENTER_VERTICAL);
        hsv.addView(categoryChipRow);
        binding.appBarLayout.addView(hsv, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        ));

        // 3. Latest Download Batch Quick-Control Banner
        batchBannerCard = new MaterialCardView(this);
        batchBannerCard.setRadius(dp(18));
        batchBannerCard.setCardElevation(dp(2));
        batchBannerCard.setStrokeWidth(dp(1));
        batchBannerCard.setStrokeColor(Color.parseColor("#C7D2FE"));
        batchBannerCard.setCardBackgroundColor(Color.parseColor("#EEF2FF"));
        batchBannerCard.setVisibility(View.GONE);

        LinearLayout.LayoutParams bannerLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        );
        bannerLp.setMargins(dp(14), dp(0), dp(14), dp(8));
        batchBannerCard.setLayoutParams(bannerLp);

        LinearLayout inner = new LinearLayout(this);
        inner.setOrientation(LinearLayout.HORIZONTAL);
        inner.setGravity(Gravity.CENTER_VERTICAL);
        inner.setPadding(dp(14), dp(11), dp(12), dp(11));

        LinearLayout textCol = new LinearLayout(this);
        textCol.setOrientation(LinearLayout.VERTICAL);
        textCol.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        batchTitleView = new TextView(this);
        batchTitleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        batchTitleView.setTypeface(Typeface.DEFAULT_BOLD);
        batchTitleView.setTextColor(Color.parseColor("#1E1B4B"));

        batchSubView = new TextView(this);
        batchSubView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        batchSubView.setTextColor(Color.parseColor("#4338CA"));

        textCol.addView(batchTitleView);
        textCol.addView(batchSubView);
        inner.addView(textCol);

        btnEnableBatch = makePillAction("Enable All", Color.parseColor("#4F46E5"), Color.WHITE);
        btnEnableBatch.setOnClickListener(v -> toggleCurrentBatch(true));

        btnDisableBatch = makePillAction("Off", Color.WHITE, Color.parseColor("#475569"));
        LinearLayout.LayoutParams offLp = (LinearLayout.LayoutParams) btnDisableBatch.getLayoutParams();
        offLp.setMarginStart(dp(6));
        btnDisableBatch.setLayoutParams(offLp);
        btnDisableBatch.setOnClickListener(v -> toggleCurrentBatch(false));

        inner.addView(btnEnableBatch);
        inner.addView(btnDisableBatch);
        batchBannerCard.addView(inner);
        binding.appBarLayout.addView(batchBannerCard);

        renderCategoryChips();
    }

    private TextView makePillAction(String text, int bgColor, int txtColor) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextColor(txtColor);
        tv.setPadding(dp(12), dp(6), dp(12), dp(6));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(999));
        bg.setColor(bgColor);
        if (bgColor == Color.WHITE) {
            bg.setStroke(dp(1), Color.parseColor("#CBD5E1"));
        }
        tv.setBackground(bg);
        tv.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        ));
        return tv;
    }

    private void toggleCurrentBatch(boolean enable) {
        if (notAssociatedWithProject) return;
        int changed = 0;
        for (LocalLibrary lib : allLoadedLibraries) {
            Integer bId = libraryBatchIds.get(lib.getName());
            if (bId != null && bId == 1) {
                setLibraryEnabled(lib.getName(), enable);
                changed++;
            }
        }
        rewriteLocalLibFile(scId, new Gson().toJson(projectUsedLibs));
        updateSummaryStats();
        renderCategoryChips();
        adapter.notifyDataSetChanged();
        SketchwareUtil.toast((enable ? "Enabled " : "Disabled ") + changed + " libraries in Latest Batch");
    }

    private void updateSummaryStats() {
        if (summaryStatsView == null || allLoadedLibraries.isEmpty()) {
            if (summaryStatsView != null) summaryStatsView.setVisibility(View.GONE);
            return;
        }
        int enabledCount = 0;
        long totalBytes = 0L;
        for (LocalLibrary lib : allLoadedLibraries) {
            if (isUsedLibrary(lib.getName())) enabledCount++;
            Long b = libraryByteSizes.get(lib.getName());
            if (b != null) totalBytes += b;
        }
        summaryStatsView.setVisibility(View.VISIBLE);
        String sizePart = totalBytes > 0L ? (" · " + formatByteSize(totalBytes) + " total") : "";
        String activePart = notAssociatedWithProject ? "" : (" · " + enabledCount + " active");
        summaryStatsView.setText(allLoadedLibraries.size() + " dependencies" + activePart + sizePart);
    }

    private void renderCategoryChips() {
        if (categoryChipRow == null) return;
        categoryChipRow.removeAllViews();

        List<String> allCats = new ArrayList<>();
        for (String c : BUILTIN_CATEGORIES) allCats.add(c);
        for (String c : customCategories) {
            if (!allCats.contains(c)) allCats.add(c);
        }

        for (String cat : allCats) {
            int count = countForCategory(cat);
            if (!CAT_ALL.equals(cat) && !CAT_ENABLED.equals(cat) && !CAT_LATEST_BATCH.equals(cat)
                    && !customCategories.contains(cat) && count == 0 && !allLoadedLibraries.isEmpty()) {
                continue;
            }
            boolean active = cat.equals(selectedCategory);

            TextView chip = new TextView(this);
            String label = allLoadedLibraries.isEmpty() ? cat : (cat + " · " + count);
            chip.setText(label);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            chip.setTypeface(Typeface.DEFAULT, active ? Typeface.BOLD : Typeface.NORMAL);
            chip.setTextColor(active ? Color.WHITE : Color.parseColor("#334155"));
            chip.setPadding(dp(14), dp(8), dp(14), dp(8));

            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(999));
            if (active) {
                bg.setColor(Color.parseColor("#0F172A"));
            } else {
                bg.setColor(Color.WHITE);
                bg.setStroke(dp(1), Color.parseColor("#E2E8F0"));
            }
            chip.setBackground(bg);

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
            );
            lp.setMarginEnd(dp(8));
            chip.setLayoutParams(lp);
            chip.setOnClickListener(v -> {
                selectedCategory = cat;
                renderCategoryChips();
                applyCategoryFilter();
            });
            categoryChipRow.addView(chip);
        }

        // "+ Category" chip
        TextView addChip = new TextView(this);
        addChip.setText("+ Category");
        addChip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        addChip.setTypeface(Typeface.DEFAULT_BOLD);
        addChip.setTextColor(Color.parseColor("#4F46E5"));
        addChip.setPadding(dp(14), dp(8), dp(14), dp(8));
        GradientDrawable addBg = new GradientDrawable();
        addBg.setCornerRadius(dp(999));
        addBg.setColor(Color.parseColor("#EEF2FF"));
        addBg.setStroke(dp(1), Color.parseColor("#C7D2FE"));
        addChip.setBackground(addBg);
        addChip.setOnClickListener(v -> showCreateCategoryDialog(null));
        categoryChipRow.addView(addChip);
    }

    private void showCreateCategoryDialog(@Nullable String assignLibName) {
        EditText et = new EditText(this);
        et.setHint("e.g. LiquidGlass, Dialer, Firebase");
        int pad = dp(20);
        LinearLayout box = new LinearLayout(this);
        box.setPadding(pad, dp(10), pad, 0);
        box.addView(et, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        new MaterialAlertDialogBuilder(this)
                .setTitle("Create Custom Category")
                .setView(box)
                .setPositiveButton("Save", (d, w) -> {
                    String name = et.getText().toString().trim();
                    if (!name.isEmpty()) {
                        customCategories.add(name);
                        saveCustomCategories();
                        if (assignLibName != null) {
                            prefs.edit().putString(KEY_LIB_CAT_PREFIX + assignLibName, name).apply();
                        }
                        selectedCategory = name;
                        renderCategoryChips();
                        applyCategoryFilter();
                    }
                })
                .setNegativeButton(R.string.common_word_cancel, null)
                .show();
    }

    private void loadCustomCategories() {
        String raw = prefs.getString(KEY_CUSTOM_CATS, "");
        customCategories.clear();
        if (!raw.isEmpty()) {
            for (String s : raw.split("\\|\\|")) {
                if (!s.trim().isEmpty()) customCategories.add(s.trim());
            }
        }
    }

    private void saveCustomCategories() {
        prefs.edit().putString(KEY_CUSTOM_CATS, TextUtils.join("||", customCategories)).apply();
    }

    private int countForCategory(String cat) {
        if (CAT_ALL.equals(cat)) return allLoadedLibraries.size();
        int c = 0;
        for (LocalLibrary lib : allLoadedLibraries) {
            if (CAT_LATEST_BATCH.equals(cat)) {
                Integer b = libraryBatchIds.get(lib.getName());
                if (b != null && b == 1) c++;
            } else if (CAT_ENABLED.equals(cat)) {
                if (isUsedLibrary(lib.getName())) c++;
            } else if (cat.equals(getEffectiveCategory(lib.getName()))) {
                c++;
            }
        }
        return c;
    }

    private void applyCategoryFilter() {
        List<LocalLibrary> filtered = new ArrayList<>();
        for (LocalLibrary lib : allLoadedLibraries) {
            if (CAT_ALL.equals(selectedCategory)) {
                filtered.add(lib);
            } else if (CAT_LATEST_BATCH.equals(selectedCategory)) {
                Integer b = libraryBatchIds.get(lib.getName());
                if (b != null && b == 1) filtered.add(lib);
            } else if (CAT_ENABLED.equals(selectedCategory)) {
                if (isUsedLibrary(lib.getName())) filtered.add(lib);
            } else if (selectedCategory.equals(getEffectiveCategory(lib.getName()))) {
                filtered.add(lib);
            }
        }
        adapter.setLocalLibraries(filtered);
        binding.noContentLayout.setVisibility(filtered.isEmpty() ? View.VISIBLE : View.GONE);

        int batchCount = countForCategory(CAT_LATEST_BATCH);
        if (!notAssociatedWithProject && batchCount > 1 && (CAT_ALL.equals(selectedCategory) || CAT_LATEST_BATCH.equals(selectedCategory))) {
            long batchBytes = 0L;
            for (LocalLibrary lib : allLoadedLibraries) {
                Integer b = libraryBatchIds.get(lib.getName());
                if (b != null && b == 1) {
                    Long sz = libraryByteSizes.get(lib.getName());
                    if (sz != null) batchBytes += sz;
                }
            }
            batchBannerCard.setVisibility(View.VISIBLE);
            String szStr = batchBytes > 0L ? (" · " + formatByteSize(batchBytes)) : "";
            batchTitleView.setText("Latest Batch · " + batchCount + " libs" + szStr);
            long latestTs = allLoadedLibraries.isEmpty() ? 0L : getTimestamp(allLoadedLibraries.get(0).getName());
            String ago = latestTs > 0L
                    ? DateUtils.getRelativeTimeSpanString(latestTs, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()
                    : "Recent";
            batchSubView.setText("Downloaded " + ago + " · 1-tap toggle all");
        } else {
            batchBannerCard.setVisibility(View.GONE);
        }
    }

    private void runLoadLocalLibrariesTask() {
        k();
        new Handler().postDelayed(() -> new LoadLocalLibrariesTask(this).execute(), 350L);
    }

    private List<LocalLibrary> getAdapterLocalLibraries() {
        return adapter.getLocalLibraries();
    }

    private void hideContextualToolbarAndClearSelection() {
        adapter.isSelectionModeEnabled = false;
        if (collapseContextualToolbar()) {
            setLocalLibrariesSelected(false);
        }
    }

    public void setLocalLibrariesSelected(boolean selected) {
        for (LocalLibrary library : getAdapterLocalLibraries()) {
            library.setSelected(selected);
        }
        adapter.notifyDataSetChanged();
    }

    private void expandContextualToolbar() {
        searchBarExpanded = true;
        binding.searchBar.expand(binding.contextualToolbarContainer, binding.appBarLayout);
    }

    private boolean collapseContextualToolbar() {
        searchBarExpanded = false;
        return binding.searchBar.collapse(binding.contextualToolbarContainer, binding.appBarLayout);
    }

    private long getSelectedLocalLibrariesCount() {
        long count = 0;
        for (LocalLibrary library : getAdapterLocalLibraries()) {
            if (library.isSelected()) count++;
        }
        return count;
    }

    private void loadLibraries() {
        var localLibraries = getAllLocalLibraries();
        if (!notAssociatedWithProject) {
            projectUsedLibs = getLocalLibraries(scId);
        } else {
            projectUsedLibs = new ArrayList<>();
        }

        libraryTimestamps.clear();
        libraryByteSizes.clear();
        librarySizeLabels.clear();
        libraryFileCounts.clear();
        libraryPackages.clear();
        librarySources.clear();
        libraryBatchIds.clear();

        File libsRoot = new File(FileUtil.getExternalStorageDir(), ".sketchware/libs/local_libs");
        Pattern pkgPat = Pattern.compile("package\\s*=\\s*\"([^\"]+)\"");

        for (LocalLibrary lib : localLibraries) {
            String name = lib.getName();
            File libDir = new File(libsRoot, name);
            long[] stats = new long[3]; // [0]=bytes, [1]=fileCount, [2]=latestModified
            stats[2] = libDir.exists() ? libDir.lastModified() : 0L;
            scanDirStats(libDir, stats);

            libraryTimestamps.put(name, stats[2]);
            libraryByteSizes.put(name, stats[0]);
            libraryFileCounts.put(name, (int) stats[1]);

            String rawSize = lib.getSize();
            String formattedSize = stats[0] > 0L
                    ? formatByteSize(stats[0])
                    : (rawSize != null && !rawSize.trim().isEmpty() ? rawSize.trim() : "0 KB");
            librarySizeLabels.put(name, formattedSize);

            String pkg = readManifestPackage(new File(libDir, "AndroidManifest.xml"), pkgPat);
            libraryPackages.put(name, pkg);
            librarySources.put(name, detectSourceOrigin(name, pkg));
        }

        // Strict Latest Downloaded First
        localLibraries.sort((lib1, lib2) -> {
            long t1 = getTimestamp(lib1.getName());
            long t2 = getTimestamp(lib2.getName());
            int cmp = Long.compare(t2, t1);
            if (cmp != 0) return cmp;
            return lib1.getName().compareToIgnoreCase(lib2.getName());
        });

        // Cluster downloads within 90 seconds into numbered Download Batches (Batch #1 = Latest!)
        int currentBatch = 1;
        long prevTs = -1L;
        for (LocalLibrary lib : localLibraries) {
            long ts = getTimestamp(lib.getName());
            if (prevTs != -1L && Math.abs(prevTs - ts) > 90_000L) {
                currentBatch++;
            }
            libraryBatchIds.put(lib.getName(), currentBatch);
            prevTs = ts;
        }

        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;
            allLoadedLibraries.clear();
            allLoadedLibraries.addAll(localLibraries);
            updateSummaryStats();
            renderCategoryChips();
            applyCategoryFilter();
        });
    }

    private void scanDirStats(File dir, long[] stats) {
        if (dir == null || !dir.exists()) return;
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            long mod = f.lastModified();
            if (mod > stats[2]) stats[2] = mod;
            if (f.isDirectory()) {
                scanDirStats(f, stats);
            } else {
                stats[0] += f.length();
                stats[1] += 1;
            }
        }
    }

    private String formatByteSize(long bytes) {
        if (bytes < 1024L) return bytes + " B";
        double kb = bytes / 1024.0;
        if (kb < 1024.0) return String.format(Locale.US, kb >= 100 ? "%.0f KB" : "%.1f KB", kb);
        double mb = kb / 1024.0;
        if (mb < 1024.0) return String.format(Locale.US, "%.2f MB", mb);
        double gb = mb / 1024.0;
        return String.format(Locale.US, "%.2f GB", gb);
    }

    private String readManifestPackage(File manifest, Pattern pkgPat) {
        if (!manifest.exists()) return "";
        try (BufferedReader br = new BufferedReader(new FileReader(manifest))) {
            StringBuilder sb = new StringBuilder();
            String line;
            int lines = 0;
            while ((line = br.readLine()) != null && lines < 15) {
                sb.append(line).append(' ');
                lines++;
            }
            Matcher m = pkgPat.matcher(sb.toString());
            if (m.find()) return m.group(1);
        } catch (Exception ignored) {}
        return "";
    }

    private long getTimestamp(String name) {
        Long ts = libraryTimestamps.get(name);
        return ts != null ? ts : 0L;
    }

    private String getDisplaySize(LocalLibrary lib) {
        String s = librarySizeLabels.get(lib.getName());
        if (s != null && !s.isEmpty()) return s;
        String fallback = lib.getSize();
        return (fallback != null && !fallback.isEmpty()) ? fallback : "0 KB";
    }

    private String getEffectiveCategory(String name) {
        String custom = prefs.getString(KEY_LIB_CAT_PREFIX + name, null);
        if (custom != null && !custom.isEmpty()) return custom;

        String n = (name + " " + libraryPackages.getOrDefault(name, "")).toLowerCase(Locale.US);
        if (n.contains("liquidglass") || n.contains("material") || n.contains("lottie")
                || n.contains("glide") || n.contains("coil") || n.contains("shimmer")
                || n.contains("recyclerview") || n.contains("constraintlayout")
                || n.contains("cardview") || n.contains("viewpager") || n.contains("swiperefresh")) {
            return CAT_UI;
        }
        if (n.startsWith("androidx") || n.contains("androidx.") || n.contains("appcompat")
                || n.contains("core-ktx") || n.contains("lifecycle") || n.contains("fragment")
                || n.contains("activity") || n.contains("vectordrawable") || n.contains("annotation")) {
            return CAT_ANDROIDX;
        }
        if (n.contains("kotlin") || n.contains("coroutine") || n.contains("jetbrains")) {
            return CAT_KOTLIN;
        }
        if (n.contains("retrofit") || n.contains("okhttp") || n.contains("okio")
                || n.contains("gson") || n.contains("moshi") || n.contains("volley")
                || n.contains("ktor") || n.contains("room") || n.contains("sqlite")) {
            return CAT_NETWORK;
        }
        return CAT_OTHER;
    }

    private String detectSourceOrigin(String name, String pkg) {
        String combined = (name + " " + pkg).toLowerCase(Locale.US);
        if (combined.contains("liquidglass") || combined.contains("qwea0") || combined.startsWith("com.github.")) {
            return "JitPack";
        }
        if (combined.contains("androidx") || combined.contains("com.google.android")) {
            return "Google";
        }
        if (combined.contains("kotlin") || combined.contains("jetbrains")) {
            return "JetBrains";
        }
        return "Maven";
    }

    private boolean isUsedLibrary(String libraryName) {
        if (!notAssociatedWithProject && projectUsedLibs != null) {
            for (Map<String, Object> libraryMap : projectUsedLibs) {
                if (libraryName.equals(String.valueOf(libraryMap.get("name")))) {
                    return true;
                }
            }
        }
        return false;
    }

    private void setLibraryEnabled(String name, boolean enable) {
        if (notAssociatedWithProject) return;
        int idx = -1;
        for (int i = 0; i < projectUsedLibs.size(); i++) {
            if (name.equals(String.valueOf(projectUsedLibs.get(i).get("name")))) {
                idx = i;
                break;
            }
        }
        if (enable && idx == -1) {
            projectUsedLibs.add(createLibraryMap(name, null));
            AnalyticsHelper.logAddLibrary(ManageLocalLibraryActivity.this, name, "local_library");
        } else if (!enable && idx != -1) {
            projectUsedLibs.remove(idx);
        }
    }

    private void showLibraryDetailsDialog(LocalLibrary lib) {
        String name = lib.getName();
        String pkg = libraryPackages.getOrDefault(name, "");
        String src = librarySources.getOrDefault(name, "Maven");
        String cat = getEffectiveCategory(name);
        Integer batch = libraryBatchIds.get(name);
        Integer fileCount = libraryFileCounts.get(name);
        long ts = getTimestamp(name);
        String timeStr = ts > 0L
                ? DateUtils.getRelativeTimeSpanString(ts, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()
                : "Unknown";

        String info = "Folder: " + name + "\n"
                + (pkg.isEmpty() ? "" : "Package: " + pkg + "\n")
                + "Size: " + getDisplaySize(lib) + (fileCount != null && fileCount > 0 ? " (" + fileCount + " files)" : "") + "\n"
                + "Source: " + src + "\n"
                + "Category: " + cat + "\n"
                + "Download Batch: #" + (batch != null ? batch : 1) + " (" + timeStr + ")";

        new MaterialAlertDialogBuilder(this)
                .setTitle("Dependency Details")
                .setMessage(info)
                .setPositiveButton("Change Category", (d, w) -> showCategoryPickerForLibrary(name))
                .setNegativeButton(R.string.common_word_ok, null)
                .show();
    }

    private void showCategoryPickerForLibrary(String libName) {
        List<String> cats = new ArrayList<>();
        cats.add(CAT_UI);
        cats.add(CAT_ANDROIDX);
        cats.add(CAT_KOTLIN);
        cats.add(CAT_NETWORK);
        cats.add(CAT_OTHER);
        for (String c : customCategories) {
            if (!cats.contains(c)) cats.add(c);
        }
        cats.add("+ Create New Category...");
        String[] arr = cats.toArray(new String[0]);

        new MaterialAlertDialogBuilder(this)
                .setTitle("Move to Category")
                .setItems(arr, (d, which) -> {
                    if (which == arr.length - 1) {
                        showCreateCategoryDialog(libName);
                    } else {
                        prefs.edit().putString(KEY_LIB_CAT_PREFIX + libName, arr[which]).apply();
                        renderCategoryChips();
                        applyCategoryFilter();
                    }
                })
                .setNegativeButton(R.string.common_word_cancel, null)
                .show();
    }

    private int dp(int value) {
        return (int) TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics()
        );
    }

    public interface OnLocalLibrarySelectedStateChangedListener {
        void invoke(LocalLibrary library);
    }

    private static class LoadLocalLibrariesTask extends MA {
        private final WeakReference<ManageLocalLibraryActivity> activity;

        public LoadLocalLibrariesTask(ManageLocalLibraryActivity activity) {
            super(activity);
            this.activity = new WeakReference<>(activity);
            activity.addTask(this);
        }

        @Override
        public void a() {
            if (activity.get() != null) activity.get().h();
        }

        @Override
        public void a(String idk) {
            if (activity.get() != null) activity.get().h();
        }

        @Override
        public void b() {
            try {
                if (activity.get() != null) activity.get().loadLibraries();
            } catch (Exception e) {
                e.printStackTrace();
            }
        }
    }

    public class LibraryAdapter extends RecyclerView.Adapter<LibraryAdapter.ViewHolder> {
        private final List<LocalLibrary> localLibraries = new ArrayList<>();
        public boolean isSelectionModeEnabled;
        private @Nullable OnLocalLibrarySelectedStateChangedListener onLocalLibrarySelectedStateChangedListener;

        @NonNull
        @Override
        public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            Context ctx = parent.getContext();
            MaterialCardView card = new MaterialCardView(ctx);
            RecyclerView.LayoutParams clp = new RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
            );
            clp.setMargins(dp(4), dp(4), dp(4), dp(7));
            card.setLayoutParams(clp);
            card.setRadius(dp(20));
            card.setCheckable(true);

            LinearLayout root = new LinearLayout(ctx);
            root.setOrientation(LinearLayout.HORIZONTAL);
            root.setGravity(Gravity.CENTER_VERTICAL);
            root.setPadding(dp(14), dp(14), dp(12), dp(14));

            // Left Squircle Badge + Active Dot
            FrameLayout badgeBox = new FrameLayout(ctx);
            badgeBox.setLayoutParams(new LinearLayout.LayoutParams(dp(46), dp(46)));

            TextView badge = new TextView(ctx);
            badge.setGravity(Gravity.CENTER);
            badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            badge.setTypeface(Typeface.DEFAULT_BOLD);
            badge.setLayoutParams(new FrameLayout.LayoutParams(dp(44), dp(44), Gravity.CENTER));
            badgeBox.addView(badge);

            View activeDot = new View(ctx);
            GradientDrawable dotBg = new GradientDrawable();
            dotBg.setShape(GradientDrawable.OVAL);
            dotBg.setColor(Color.parseColor("#16A34A"));
            dotBg.setStroke(dp(2), Color.WHITE);
            activeDot.setBackground(dotBg);
            FrameLayout.LayoutParams dotLp = new FrameLayout.LayoutParams(dp(12), dp(12), Gravity.BOTTOM | Gravity.END);
            activeDot.setLayoutParams(dotLp);
            badgeBox.addView(activeDot);
            root.addView(badgeBox);

            // Center Info Column
            LinearLayout center = new LinearLayout(ctx);
            center.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            mlp.setMarginStart(dp(12));
            mlp.setMarginEnd(dp(8));
            center.setLayoutParams(mlp);

            // Row 1: Title + NEW badge
            LinearLayout titleRow = new LinearLayout(ctx);
            titleRow.setOrientation(LinearLayout.HORIZONTAL);
            titleRow.setGravity(Gravity.CENTER_VERTICAL);

            TextView tvTitle = new TextView(ctx);
            tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
            tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
            tvTitle.setTextColor(Color.parseColor("#0F172A"));
            tvTitle.setSingleLine(true);
            tvTitle.setEllipsize(TextUtils.TruncateAt.MARQUEE);
            tvTitle.setMarqueeRepeatLimit(-1);
            tvTitle.setSelected(true);
            tvTitle.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView tvNew = new TextView(ctx);
            tvNew.setText("NEW");
            tvNew.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
            tvNew.setTypeface(Typeface.DEFAULT_BOLD);
            tvNew.setTextColor(Color.parseColor("#15803D"));
            tvNew.setPadding(dp(7), dp(2), dp(7), dp(2));
            GradientDrawable newBg = new GradientDrawable();
            newBg.setCornerRadius(dp(999));
            newBg.setColor(Color.parseColor("#DCFCE7"));
            tvNew.setBackground(newBg);
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            );
            nlp.setMarginStart(dp(6));
            tvNew.setLayoutParams(nlp);

            titleRow.addView(tvTitle);
            titleRow.addView(tvNew);

            // Row 2: Package / Batch + Time
            TextView tvPkg = new TextView(ctx);
            tvPkg.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            tvPkg.setTextColor(Color.parseColor("#64748B"));
            tvPkg.setSingleLine(true);
            tvPkg.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams pkgLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            );
            pkgLp.topMargin = dp(2);
            tvPkg.setLayoutParams(pkgLp);

            // Row 3: Size Pill + Category Pill + Source Pill (Size always visible first!)
            LinearLayout pillsRow = new LinearLayout(ctx);
            pillsRow.setOrientation(LinearLayout.HORIZONTAL);
            pillsRow.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams prlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            );
            prlp.topMargin = dp(7);
            pillsRow.setLayoutParams(prlp);

            TextView pillSize = makeTagPill(ctx, Color.parseColor("#F1F5F9"), Color.parseColor("#0F172A"), Color.parseColor("#E2E8F0"));
            TextView pillCat = makeTagPill(ctx, Color.parseColor("#EEF2FF"), Color.parseColor("#4338CA"), 0);
            TextView pillSrc = makeTagPill(ctx, Color.parseColor("#F8FAFC"), Color.parseColor("#475569"), Color.parseColor("#E2E8F0"));

            pillsRow.addView(pillSize);
            pillsRow.addView(pillCat);
            pillsRow.addView(pillSrc);

            center.addView(titleRow);
            center.addView(tvPkg);
            center.addView(pillsRow);
            root.addView(center);

            SwitchCompat sw = new SwitchCompat(ctx);
            styleSwitch(sw);
            root.addView(sw);

            card.addView(root);
            return new ViewHolder(card, badge, activeDot, tvTitle, tvNew, tvPkg, pillSize, pillCat, pillSrc, sw);
        }

        private TextView makeTagPill(Context ctx, int bgColor, int txtColor, int strokeColor) {
            TextView tv = new TextView(ctx);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
            tv.setTypeface(Typeface.DEFAULT_BOLD);
            tv.setTextColor(txtColor);
            tv.setSingleLine(true);
            tv.setPadding(dp(8), dp(3), dp(8), dp(3));
            GradientDrawable gd = new GradientDrawable();
            gd.setCornerRadius(dp(8));
            gd.setColor(bgColor);
            if (strokeColor != 0) {
                gd.setStroke(dp(1), strokeColor);
            }
            tv.setBackground(gd);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            );
            lp.setMarginEnd(dp(6));
            tv.setLayoutParams(lp);
            return tv;
        }

        private void styleSwitch(SwitchCompat sw) {
            int[][] states = new int[][]{
                    new int[]{android.R.attr.state_checked},
                    new int[]{-android.R.attr.state_checked}
            };
            sw.setThumbTintList(new ColorStateList(states, new int[]{
                    Color.parseColor("#16A34A"),
                    Color.parseColor("#94A3B8")
            }));
            sw.setTrackTintList(new ColorStateList(states, new int[]{
                    Color.parseColor("#BBF7D0"),
                    Color.parseColor("#E2E8F0")
            }));
        }

        @Override
        public void onBindViewHolder(ViewHolder h, int position) {
            LocalLibrary library = localLibraries.get(position);
            String name = library.getName();
            boolean enabled = isUsedLibrary(name);
            String cat = getEffectiveCategory(name);
            String src = librarySources.getOrDefault(name, "Maven");
            String pkg = libraryPackages.getOrDefault(name, "");
            long ts = getTimestamp(name);
            Integer batch = libraryBatchIds.get(name);

            h.tvTitle.setText(name);
            String ago = ts > 0L
                    ? DateUtils.getRelativeTimeSpanString(ts, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()
                    : "";
            String subPrefix = pkg.isEmpty() ? ("Batch #" + (batch != null ? batch : 1)) : pkg;
            h.tvPkg.setText(ago.isEmpty() ? subPrefix : (subPrefix + " · " + ago));

            h.pillSize.setText(getDisplaySize(library));
            h.pillCat.setText(cat);
            h.pillSrc.setText(src);

            boolean isRecent = ts > 0L && (System.currentTimeMillis() - ts) < 15 * 60_000L;
            h.tvNew.setVisibility(isRecent ? View.VISIBLE : View.GONE);
            h.activeDot.setVisibility(enabled ? View.VISIBLE : View.GONE);

            styleBadge(h.badge, cat, name);
            styleModernCard(h.card, library.isSelected(), enabled);

            h.pillCat.setOnClickListener(v -> showCategoryPickerForLibrary(name));

            h.card.setOnClickListener(v -> {
                if (isSelectionModeEnabled) {
                    toggleLocalLibrary(h.card, library, onLocalLibrarySelectedStateChangedListener);
                } else if (!notAssociatedWithProject) {
                    h.sw.performClick();
                } else {
                    showLibraryDetailsDialog(library);
                }
            });

            h.card.setOnLongClickListener(v -> {
                if (!isSelectionModeEnabled) {
                    showLibraryDetailsDialog(library);
                }
                return true;
            });

            h.sw.setOnCheckedChangeListener(null);
            h.sw.setChecked(enabled);
            if (!notAssociatedWithProject) {
                h.sw.setEnabled(true);
                h.sw.setOnClickListener(v -> {
                    boolean nowChecked = h.sw.isChecked();
                    setLibraryEnabled(name, nowChecked);
                    rewriteLocalLibFile(scId, new Gson().toJson(projectUsedLibs));
                    h.activeDot.setVisibility(nowChecked ? View.VISIBLE : View.GONE);
                    styleModernCard(h.card, library.isSelected(), nowChecked);
                    updateSummaryStats();
                    renderCategoryChips();
                });
            } else {
                h.sw.setEnabled(false);
            }
        }

        private void styleBadge(TextView badge, String cat, String name) {
            int bgColor;
            int fgColor;
            String code;
            if (CAT_UI.equals(cat)) {
                bgColor = Color.parseColor("#E0F2FE");
                fgColor = Color.parseColor("#0284C7");
                code = "UI";
            } else if (CAT_ANDROIDX.equals(cat)) {
                bgColor = Color.parseColor("#EEF2FF");
                fgColor = Color.parseColor("#4F46E5");
                code = "AX";
            } else if (CAT_KOTLIN.equals(cat)) {
                bgColor = Color.parseColor("#F3E8FF");
                fgColor = Color.parseColor("#7E22CE");
                code = "KT";
            } else if (CAT_NETWORK.equals(cat)) {
                bgColor = Color.parseColor("#FEF3C7");
                fgColor = Color.parseColor("#B45309");
                code = "NW";
            } else {
                bgColor = Color.parseColor("#F1F5F9");
                fgColor = Color.parseColor("#334155");
                code = name.length() >= 2 ? name.substring(0, 2).toUpperCase(Locale.US) : "LB";
            }
            badge.setText(code);
            badge.setTextColor(fgColor);
            GradientDrawable gd = new GradientDrawable();
            gd.setCornerRadius(dp(14));
            gd.setColor(bgColor);
            badge.setBackground(gd);
        }

        private void styleModernCard(MaterialCardView card, boolean selected, boolean enabled) {
            card.setChecked(selected);
            card.setCardElevation(enabled || selected ? dp(3) : dp(1));
            card.setStrokeWidth(dp(1));
            if (selected) {
                card.setCardBackgroundColor(Color.parseColor("#EFF6FF"));
                card.setStrokeColor(Color.parseColor("#2563EB"));
            } else if (enabled) {
                card.setCardBackgroundColor(Color.parseColor("#F0FDF4"));
                card.setStrokeColor(Color.parseColor("#86EFAC"));
            } else {
                card.setCardBackgroundColor(Color.WHITE);
                card.setStrokeColor(Color.parseColor("#E2E8F0"));
            }
        }

        @Override
        public int getItemCount() {
            return localLibraries.size();
        }

        public void setOnLocalLibrarySelectedStateChangedListener(
                @Nullable OnLocalLibrarySelectedStateChangedListener onLocalLibrarySelectedStateChangedListener) {
            this.onLocalLibrarySelectedStateChangedListener = onLocalLibrarySelectedStateChangedListener;
        }

        private void toggleLocalLibrary(MaterialCardView card, LocalLibrary library,
                                        @Nullable OnLocalLibrarySelectedStateChangedListener listener) {
            library.setSelected(!library.isSelected());
            styleModernCard(card, library.isSelected(), isUsedLibrary(library.getName()));
            if (listener != null) listener.invoke(library);
        }

        public List<LocalLibrary> getLocalLibraries() {
            return localLibraries;
        }

        public void setLocalLibraries(List<LocalLibrary> list) {
            this.localLibraries.clear();
            this.localLibraries.addAll(list);
            notifyDataSetChanged();
        }

        public static class ViewHolder extends RecyclerView.ViewHolder {
            final MaterialCardView card;
            final TextView badge;
            final View activeDot;
            final TextView tvTitle;
            final TextView tvNew;
            final TextView tvPkg;
            final TextView pillSize;
            final TextView pillCat;
            final TextView pillSrc;
            final SwitchCompat sw;

            ViewHolder(MaterialCardView card, TextView badge, View activeDot, TextView tvTitle,
                       TextView tvNew, TextView tvPkg, TextView pillSize, TextView pillCat,
                       TextView pillSrc, SwitchCompat sw) {
                super(card);
                this.card = card;
                this.badge = badge;
                this.activeDot = activeDot;
                this.tvTitle = tvTitle;
                this.tvNew = tvNew;
                this.tvPkg = tvPkg;
                this.pillSize = pillSize;
                this.pillCat = pillCat;
                this.pillSrc = pillSrc;
                this.sw = sw;
            }
        }
    }

    public class SearchAdapter extends RecyclerView.Adapter<SearchAdapter.ViewHolder> {
        private final List<LocalLibrary> filteredLocalLibraries = new ArrayList<>();

        @NonNull
        @Override
        public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            var itemBinding = ViewItemLocalLibSearchBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false);
            return new ViewHolder(itemBinding);
        }

        @Override
        public void onBindViewHolder(ViewHolder holder, int position) {
            var itemBinding = holder.binding;
            var library = filteredLocalLibraries.get(position);
            String name = library.getName();
            boolean enabled = isUsedLibrary(name);

            itemBinding.libraryName.setText(name);
            itemBinding.libraryName.setTextColor(Color.parseColor("#0F172A"));
            itemBinding.librarySize.setText(getDisplaySize(library) + " · " + getEffectiveCategory(name) + " · " + librarySources.getOrDefault(name, "Maven"));
            itemBinding.librarySize.setTextColor(Color.parseColor("#64748B"));
            itemBinding.libraryName.setSelected(true);

            itemBinding.materialSwitch.setOnClickListener(null);
            itemBinding.materialSwitch.setChecked(enabled);
            if (!notAssociatedWithProject) {
                itemBinding.materialSwitch.setEnabled(true);
                itemBinding.getRoot().setOnClickListener(v -> itemBinding.materialSwitch.performClick());
                itemBinding.materialSwitch.setOnClickListener(v -> {
                    setLibraryEnabled(name, itemBinding.materialSwitch.isChecked());
                    rewriteLocalLibFile(scId, new Gson().toJson(projectUsedLibs));
                    updateSummaryStats();
                    renderCategoryChips();
                    adapter.notifyDataSetChanged();
                });
            } else {
                itemBinding.materialSwitch.setEnabled(false);
            }
        }

        @Override
        public int getItemCount() {
            return filteredLocalLibraries.size();
        }

        public void filter(List<LocalLibrary> localLibraries, String query) {
            filteredLocalLibraries.clear();
            if (query.isEmpty()) {
                filteredLocalLibraries.addAll(localLibraries);
            } else {
                String q = query.toLowerCase(Locale.US);
                for (LocalLibrary library : localLibraries) {
                    String name = library.getName();
                    String pkg = libraryPackages.getOrDefault(name, "");
                    String cat = getEffectiveCategory(name);
                    String src = librarySources.getOrDefault(name, "");
                    if (name.toLowerCase(Locale.US).contains(q)
                            || pkg.toLowerCase(Locale.US).contains(q)
                            || cat.toLowerCase(Locale.US).contains(q)
                            || src.toLowerCase(Locale.US).contains(q)) {
                        filteredLocalLibraries.add(library);
                    }
                }
            }
            notifyDataSetChanged();
        }

        public static class ViewHolder extends RecyclerView.ViewHolder {
            private final ViewItemLocalLibSearchBinding binding;

            public ViewHolder(@NonNull ViewItemLocalLibSearchBinding binding) {
                super(binding.getRoot());
                this.binding = binding;
            }
        }
    }
}
