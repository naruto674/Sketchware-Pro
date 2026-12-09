package dev.aldi.sayuti.editor.manage;

import static dev.aldi.sayuti.editor.manage.LocalLibrariesUtil.createLibraryMap;
import static dev.aldi.sayuti.editor.manage.LocalLibrariesUtil.deleteSelectedLocalLibraries;
import static dev.aldi.sayuti.editor.manage.LocalLibrariesUtil.getAllLocalLibraries;
import static dev.aldi.sayuti.editor.manage.LocalLibrariesUtil.getLocalLibFile;
import static dev.aldi.sayuti.editor.manage.LocalLibrariesUtil.getLocalLibraries;
import static dev.aldi.sayuti.editor.manage.LocalLibrariesUtil.rewriteLocalLibFile;

import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.text.Editable;
import android.text.TextWatcher;
import android.text.format.DateUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.RecyclerView;

import com.besome.sketch.lib.base.BaseAppCompatActivity;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.gson.Gson;

import java.io.File;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Executors;

import a.a.a.MA;
import a.a.a.UiUtils;
import mod.hey.studios.build.BuildSettings;
import mod.hey.studios.project.ProjectSettings;
import mod.hey.studios.util.Helper;
import pro.sketchware.R;
import pro.sketchware.databinding.ManageLocallibrariesBinding;
import pro.sketchware.databinding.ViewItemLocalLibBinding;
import pro.sketchware.databinding.ViewItemLocalLibSearchBinding;
import pro.sketchware.utility.AnalyticsHelper;
import pro.sketchware.utility.FileUtil;
import pro.sketchware.utility.SketchwareUtil;

public class ManageLocalLibraryActivity extends BaseAppCompatActivity {
    private static final String CAT_ALL = "All";
    private static final String CAT_ENABLED = "Enabled";
    private static final String CAT_UI = "UI & Glass";
    private static final String CAT_ANDROIDX = "AndroidX";
    private static final String CAT_KOTLIN = "Kotlin";
    private static final String CAT_NETWORK = "Network & Data";
    private static final String CAT_OTHER = "Other";

    private static final String[] CATEGORIES = {
            CAT_ALL, CAT_ENABLED, CAT_UI, CAT_ANDROIDX, CAT_KOTLIN, CAT_NETWORK, CAT_OTHER
    };

    private final LibraryAdapter adapter = new LibraryAdapter();
    private final SearchAdapter searchAdapter = new SearchAdapter();
    private final List<LocalLibrary> allLoadedLibraries = new ArrayList<>();
    private final Map<String, Long> libraryTimestamps = new HashMap<>();
    private final Map<String, String> librarySources = new HashMap<>();

    private ArrayList<HashMap<String, Object>> projectUsedLibs = new ArrayList<>();
    private boolean notAssociatedWithProject;
    private boolean searchBarExpanded;
    private BuildSettings buildSettings;
    private ManageLocallibrariesBinding binding;
    private String scId;
    private String selectedCategory = CAT_ALL;
    private LinearLayout categoryChipRow;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        enableEdgeToEdgeNoContrast();
        super.onCreate(savedInstanceState);
        binding = ManageLocallibrariesBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        applyModernLightTheme();
        setupCategoryBar();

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

        binding.searchView.getEditText().addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                String value = s.toString().trim();
                searchAdapter.filter(allLoadedLibraries, value);
                if (value.length() > 2) {
                    AnalyticsHelper.logFeatureSearch(ManageLocalLibraryActivity.this, value, "local_libraries");
                }
            }

            @Override
            public void onTextChanged(CharSequence newText, int start, int before, int count) {
            }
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
        binding.getRoot().setBackgroundColor(Color.parseColor("#F5F7FB"));
        binding.appBarLayout.setBackgroundColor(Color.parseColor("#F5F7FB"));
        binding.librariesList.setBackgroundColor(Color.parseColor("#F5F7FB"));
        binding.librariesList.setClipToPadding(false);
        binding.searchBar.setBackgroundTintList(ColorStateList.valueOf(Color.WHITE));
        binding.downloadLibraryButton.setBackgroundTintList(ColorStateList.valueOf(Color.parseColor("#2563EB")));
        binding.downloadLibraryButton.setTextColor(Color.WHITE);
        binding.downloadLibraryButton.setIconTint(ColorStateList.valueOf(Color.WHITE));
    }

    private void setupCategoryBar() {
        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        hsv.setClipToPadding(false);
        hsv.setPadding(dp(16), dp(4), dp(16), dp(10));

        categoryChipRow = new LinearLayout(this);
        categoryChipRow.setOrientation(LinearLayout.HORIZONTAL);
        categoryChipRow.setGravity(Gravity.CENTER_VERTICAL);
        hsv.addView(categoryChipRow);

        binding.appBarLayout.addView(hsv, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
        ));
        renderCategoryChips();
    }

    private void renderCategoryChips() {
        if (categoryChipRow == null) return;
        categoryChipRow.removeAllViews();

        for (String cat : CATEGORIES) {
            int count = countForCategory(cat);
            if (!CAT_ALL.equals(cat) && !CAT_ENABLED.equals(cat) && count == 0 && !allLoadedLibraries.isEmpty()) {
                continue;
            }
            boolean active = cat.equals(selectedCategory);

            TextView chip = new TextView(this);
            String label = allLoadedLibraries.isEmpty() ? cat : (cat + " · " + count);
            chip.setText(label);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            chip.setTypeface(Typeface.DEFAULT, active ? Typeface.BOLD : Typeface.NORMAL);
            chip.setTextColor(active ? Color.WHITE : Color.parseColor("#334155"));
            chip.setPadding(dp(14), dp(7), dp(14), dp(7));

            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(dp(999));
            if (active) {
                bg.setColor(Color.parseColor("#2563EB"));
            } else {
                bg.setColor(Color.WHITE);
                bg.setStroke(dp(1), Color.parseColor("#CBD5E1"));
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
    }

    private int countForCategory(String cat) {
        if (CAT_ALL.equals(cat)) return allLoadedLibraries.size();
        int c = 0;
        for (LocalLibrary lib : allLoadedLibraries) {
            if (CAT_ENABLED.equals(cat)) {
                if (isUsedLibrary(lib.getName())) c++;
            } else if (cat.equals(detectCategory(lib.getName()))) {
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
            } else if (CAT_ENABLED.equals(selectedCategory)) {
                if (isUsedLibrary(lib.getName())) filtered.add(lib);
            } else if (selectedCategory.equals(detectCategory(lib.getName()))) {
                filtered.add(lib);
            }
        }
        adapter.setLocalLibraries(filtered);
        binding.noContentLayout.setVisibility(filtered.isEmpty() ? View.VISIBLE : View.GONE);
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
            if (library.isSelected()) {
                count++;
            }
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
        librarySources.clear();
        File libsRoot = new File(FileUtil.getExternalStorageDir(), ".sketchware/libs/local_libs");
        for (LocalLibrary lib : localLibraries) {
            String name = lib.getName();
            File libDir = new File(libsRoot, name);
            long latestMod = libDir.exists() ? libDir.lastModified() : 0L;
            File[] inner = libDir.listFiles();
            if (inner != null) {
                for (File f : inner) {
                    if (f.lastModified() > latestMod) latestMod = f.lastModified();
                }
            }
            libraryTimestamps.put(name, latestMod);
            librarySources.put(name, detectSourceOrigin(name));
        }

        // Latest downloaded ALWAYS appears at the top!
        localLibraries.sort((lib1, lib2) -> {
            long t1 = libraryTimestamps.containsKey(lib1.getName()) ? libraryTimestamps.get(lib1.getName()) : 0L;
            long t2 = libraryTimestamps.containsKey(lib2.getName()) ? libraryTimestamps.get(lib2.getName()) : 0L;
            int cmp = Long.compare(t2, t1);
            if (cmp != 0) return cmp;
            return lib1.getName().compareToIgnoreCase(lib2.getName());
        });

        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;
            allLoadedLibraries.clear();
            allLoadedLibraries.addAll(localLibraries);
            renderCategoryChips();
            applyCategoryFilter();
        });
    }

    private String detectCategory(String name) {
        String n = name.toLowerCase(Locale.US);
        if (n.contains("liquidglass") || n.contains("material") || n.contains("lottie")
                || n.contains("glide") || n.contains("coil") || n.contains("shimmer")
                || n.contains("recyclerview") || n.contains("constraintlayout")
                || n.contains("cardview") || n.contains("viewpager") || n.contains("swiperefresh")) {
            return CAT_UI;
        }
        if (n.startsWith("androidx") || n.contains("appcompat") || n.contains("core-ktx")
                || n.contains("lifecycle") || n.contains("fragment") || n.contains("activity")
                || n.contains("vectordrawable") || n.contains("annotation")) {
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

    private String detectSourceOrigin(String name) {
        String n = name.toLowerCase(Locale.US);
        if (n.contains("liquidglass") || n.startsWith("com.github.") || n.contains("jitpack")) {
            return "GitHub / JitPack";
        }
        if (n.startsWith("androidx") || n.startsWith("com.google.android.material")) {
            return "Google Maven";
        }
        if (n.contains("kotlin") || n.contains("jetbrains")) {
            return "JetBrains / Maven";
        }
        return "Maven Central";
    }

    private String buildMetaLine(LocalLibrary library) {
        String name = library.getName();
        String cat = detectCategory(name);
        String src = librarySources.containsKey(name) ? librarySources.get(name) : "Maven";
        long ts = libraryTimestamps.containsKey(name) ? libraryTimestamps.get(name) : 0L;
        String timeStr = ts > 0L
                ? DateUtils.getRelativeTimeSpanString(ts, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()
                : "Saved";
        return timeStr + " · " + cat + " · " + src + " · " + library.getSize();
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
            return new ViewHolder(ViewItemLocalLibBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false));
        }

        @Override
        public void onBindViewHolder(ViewHolder holder, int position) {
            var itemBinding = holder.binding;
            var library = localLibraries.get(position);
            boolean enabled = isUsedLibrary(library.getName());

            itemBinding.libraryName.setText(library.getName());
            itemBinding.libraryName.setTextColor(Color.parseColor("#0F172A"));
            itemBinding.librarySize.setText(buildMetaLine(library));
            itemBinding.librarySize.setTextColor(Color.parseColor("#64748B"));
            itemBinding.libraryName.setSelected(true);

            styleModernLightCard(itemBinding.card, library.isSelected(), enabled);

            itemBinding.card.setOnClickListener(v -> {
                if (isSelectionModeEnabled) {
                    toggleLocalLibrary(itemBinding.card, library, onLocalLibrarySelectedStateChangedListener);
                } else if (!notAssociatedWithProject) {
                    itemBinding.materialSwitch.performClick();
                }
            });

            itemBinding.card.setOnLongClickListener(v -> {
                if (isSelectionModeEnabled) {
                    return false;
                }

                isSelectionModeEnabled = true;
                toggleLocalLibrary(itemBinding.card, library, onLocalLibrarySelectedStateChangedListener);
                return true;
            });

            itemBinding.materialSwitch.setOnClickListener(null);
            itemBinding.materialSwitch.setChecked(enabled);
            if (!notAssociatedWithProject) {
                itemBinding.materialSwitch.setEnabled(true);
                itemBinding.materialSwitch.setOnClickListener(v -> {
                    onItemClicked(itemBinding, library.getName());
                    styleModernLightCard(itemBinding.card, library.isSelected(), itemBinding.materialSwitch.isChecked());
                    renderCategoryChips();
                });
            } else {
                itemBinding.materialSwitch.setEnabled(false);
            }
        }

        private void styleModernLightCard(MaterialCardView card, boolean selected, boolean enabled) {
            card.setChecked(selected);
            card.setRadius(dp(18));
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
                                        @Nullable OnLocalLibrarySelectedStateChangedListener onLocalLibrarySelectedStateChangedListener) {
            library.setSelected(!library.isSelected());
            styleModernLightCard(card, library.isSelected(), isUsedLibrary(library.getName()));
            if (onLocalLibrarySelectedStateChangedListener != null) {
                onLocalLibrarySelectedStateChangedListener.invoke(library);
            }
            if (library.isSelected() && isUsedLibrary(library.getName())) {
                new MaterialAlertDialogBuilder(ManageLocalLibraryActivity.this)
                        .setTitle(R.string.common_word_warning)
                        .setMessage(Helper.getResString(R.string.local_library_library_in_use_warning, library.getName()))
                        .setPositiveButton(R.string.common_word_yes, (dialog, which) -> dialog.dismiss())
                        .setNegativeButton(R.string.common_word_cancel, (dialog, which) -> {
                            toggleLocalLibrary(card, library, onLocalLibrarySelectedStateChangedListener);
                            dialog.dismiss();
                        })
                        .show();
            }
        }

        private void onItemClicked(ViewItemLocalLibBinding itemBinding, String name) {
            HashMap<String, Object> localLibrary;
            if (!itemBinding.materialSwitch.isChecked()) {
                int indexToRemove = -1;
                for (int i = 0; i < projectUsedLibs.size(); i++) {
                    Map<String, Object> libraryMap = projectUsedLibs.get(i);
                    if (name.equals(String.valueOf(libraryMap.get("name")))) {
                        indexToRemove = i;
                        break;
                    }
                }
                if (indexToRemove != -1) {
                    projectUsedLibs.remove(indexToRemove);
                }
            } else {
                String dependency = null;
                for (Map<String, Object> libraryMap : projectUsedLibs) {
                    if (name.equals(String.valueOf(libraryMap.get("name")))) {
                        dependency = (String) libraryMap.get("dependency");
                        break;
                    }
                }
                localLibrary = createLibraryMap(name, dependency);
                projectUsedLibs.add(localLibrary);
                AnalyticsHelper.logAddLibrary(ManageLocalLibraryActivity.this, name, "local_library");
            }
            rewriteLocalLibFile(scId, new Gson().toJson(projectUsedLibs));
        }

        public List<LocalLibrary> getLocalLibraries() {
            return localLibraries;
        }

        public void setLocalLibraries(List<LocalLibrary> localLibraries) {
            this.localLibraries.clear();
            this.localLibraries.addAll(localLibraries);
            notifyDataSetChanged();
        }

        public static class ViewHolder extends RecyclerView.ViewHolder {
            private final ViewItemLocalLibBinding binding;

            public ViewHolder(@NonNull ViewItemLocalLibBinding binding) {
                super(binding.getRoot());
                this.binding = binding;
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
            boolean enabled = isUsedLibrary(library.getName());

            itemBinding.libraryName.setText(library.getName());
            itemBinding.libraryName.setTextColor(Color.parseColor("#0F172A"));
            itemBinding.librarySize.setText(buildMetaLine(library));
            itemBinding.librarySize.setTextColor(Color.parseColor("#64748B"));
            itemBinding.libraryName.setSelected(true);

            itemBinding.materialSwitch.setOnClickListener(null);
            itemBinding.materialSwitch.setChecked(enabled);
            if (!notAssociatedWithProject) {
                itemBinding.materialSwitch.setEnabled(true);
                itemBinding.getRoot().setOnClickListener(v -> itemBinding.materialSwitch.performClick());

                itemBinding.materialSwitch.setOnClickListener(v -> {
                    onItemClicked(itemBinding, library.getName());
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

        private void onItemClicked(ViewItemLocalLibSearchBinding itemBinding, String name) {
            HashMap<String, Object> localLibrary;
            if (!itemBinding.materialSwitch.isChecked()) {
                int indexToRemove = -1;
                for (int i = 0; i < projectUsedLibs.size(); i++) {
                    Map<String, Object> libraryMap = projectUsedLibs.get(i);
                    if (name.equals(String.valueOf(libraryMap.get("name")))) {
                        indexToRemove = i;
                        break;
                    }
                }
                if (indexToRemove != -1) {
                    projectUsedLibs.remove(indexToRemove);
                }
            } else {
                String dependency = null;
                for (Map<String, Object> libraryMap : projectUsedLibs) {
                    if (name.equals(String.valueOf(libraryMap.get("name")))) {
                        dependency = (String) libraryMap.get("dependency");
                        break;
                    }
                }
                localLibrary = createLibraryMap(name, dependency);
                projectUsedLibs.add(localLibrary);
                AnalyticsHelper.logAddLibrary(ManageLocalLibraryActivity.this, name, "local_library");
            }
            rewriteLocalLibFile(scId, new Gson().toJson(projectUsedLibs));
        }

        public void filter(List<LocalLibrary> localLibraries, String query) {
            filteredLocalLibraries.clear();
            if (query.isEmpty()) {
                filteredLocalLibraries.addAll(localLibraries);
            } else {
                String q = query.toLowerCase(Locale.US);
                for (LocalLibrary library : localLibraries) {
                    String meta = buildMetaLine(library).toLowerCase(Locale.US);
                    if (library.getName().toLowerCase(Locale.US).contains(q) || meta.contains(q)) {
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