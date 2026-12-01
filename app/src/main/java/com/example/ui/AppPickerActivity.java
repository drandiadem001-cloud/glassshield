package com.example.ui;

import android.app.Activity;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Typeface;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.LruCache;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import com.example.Ids;
import com.example.R;
import com.example.service.ControlService;
import com.example.settings.SettingsStore;
import com.example.ui.widgets.DrawnIconView;
import com.example.ui.widgets.GlassBackgroundView;
import com.example.ui.widgets.GlassLoadingView;
import com.example.util.Logger;
import com.example.util.Strings;
import com.example.util.UiUtils;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Full-page glass screen allowing selection of a single user-installed application for
 * per-app VPN tunnel routing.
 *
 * <p>Purpose: Loads user-installed apps asynchronously on a background thread, sorts them
 * alphabetically using locale-aware {@link Collator}, caches icons in {@link LruCache},
 * and displays them in a responsive full-width glass {@link ListView}.
 *
 * <p>How to modify: Adjust {@link #filterUserApps(PackageManager)} to customize package filters.
 */
public final class AppPickerActivity extends Activity {

    private static final String TAG = "AppPickerActivity";

    private static final class AppEntry {
        final String packageName;
        final String appName;
        final ApplicationInfo appInfo;

        AppEntry(String packageName, String appName, ApplicationInfo appInfo) {
            this.packageName = packageName;
            this.appName = appName;
            this.appInfo = appInfo;
        }
    }

    private final ExecutorService executor = Executors.newFixedThreadPool(2);
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final List<AppEntry> appList = new ArrayList<AppEntry>();

    private LruCache<String, Bitmap> iconCache;
    private AppListAdapter adapter;
    private ListView listView;
    private GlassLoadingView loadingView;
    private TextView emptyView;
    private String selectedPackage;
    private int iconSizePx;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        UiUtils.applyLocaleAndRtl(this);
        UiUtils.setupEdgeToEdgeAndBlur(this);

        selectedPackage = SettingsStore.getInstance(this).getSelectedAppPackage();
        iconSizePx = UiUtils.dp(this, 40);

        int maxKb = (int) (Runtime.getRuntime().maxMemory() / 1024L);
        int cacheKb = Math.max(2048, Math.min(8192, maxKb / 12));
        iconCache = new LruCache<String, Bitmap>(cacheKb) {
            @Override
            protected int sizeOf(String key, Bitmap value) {
                return Math.max(1, value.getByteCount() / 1024);
            }
        };

        buildUi();
        loadInstalledUserApps();
    }

    @Override
    protected void onDestroy() {
        executor.shutdownNow();
        super.onDestroy();
    }

    private void buildUi() {
        GlassBackgroundView root = new GlassBackgroundView(this);
        root.setId(Ids.PICKER_ROOT);
        UiUtils.applySafeAreaPadding(root, UiUtils.dp(this, UiUtils.SCREEN_PADDING_DP));

        FrameLayout container = UiUtils.createResponsiveContainer(this, 600);

        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setLayoutParams(new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams headerLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        headerLp.bottomMargin = UiUtils.dp(this, 14);

        DrawnIconView backBtn = new DrawnIconView(
                this, DrawnIconView.IconType.BACK, UiUtils.COLOR_TEXT_PRIMARY);
        backBtn.setId(Ids.PICKER_BACK_BTN);
        backBtn.setContentDescription(Strings.get(this, Strings.Key.PICKER_BACK_DESC));
        backBtn.setBackground(UiUtils.createGlassCardDrawable(this, 24, UiUtils.COLOR_GLASS_BORDER));
        UiUtils.applyRoundedOutline(backBtn, UiUtils.dpF(this, 24));
        backBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finishWithFade(RESULT_CANCELED);
            }
        });
        int btnSize = UiUtils.dp(this, UiUtils.MIN_TOUCH_DP);
        LinearLayout.LayoutParams backLp = new LinearLayout.LayoutParams(btnSize, btnSize);
        backLp.setMarginEnd(UiUtils.dp(this, 12));
        header.addView(backBtn, backLp);

        TextView title = new TextView(this);
        title.setId(Ids.PICKER_TITLE);
        title.setText(Strings.get(this, Strings.Key.PICKER_TITLE));
        title.setTextColor(UiUtils.COLOR_TEXT_PRIMARY);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        header.addView(title, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        column.addView(header, headerLp);

        FrameLayout contentBox = new FrameLayout(this);

        listView = new ListView(this);
        listView.setId(Ids.PICKER_LIST);
        listView.setDivider(null);
        listView.setDividerHeight(UiUtils.dp(this, 10));
        listView.setClipToPadding(false);
        listView.setPadding(0, UiUtils.dp(this, 4), 0, UiUtils.dp(this, 16));
        listView.setAlpha(0f);
        listView.setVisibility(View.GONE);
        adapter = new AppListAdapter();
        listView.setAdapter(adapter);
        listView.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                if (position >= 0 && position < appList.size()) {
                    onAppSelected(appList.get(position));
                }
            }
        });
        contentBox.addView(listView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        loadingView = new GlassLoadingView(this, Ids.PICKER_LOADING);
        int loaderSize = UiUtils.dp(this, 56);
        contentBox.addView(loadingView, new FrameLayout.LayoutParams(
                loaderSize, loaderSize, Gravity.CENTER));

        emptyView = new TextView(this);
        emptyView.setId(Ids.PICKER_EMPTY_TEXT);
        emptyView.setText(Strings.get(this, Strings.Key.PICKER_EMPTY));
        emptyView.setTextColor(UiUtils.COLOR_TEXT_SECONDARY);
        emptyView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        emptyView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        emptyView.setGravity(Gravity.CENTER);
        emptyView.setVisibility(View.GONE);
        contentBox.addView(emptyView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER));

        column.addView(contentBox, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        container.addView(column);
        root.addView(container);
        setContentView(root);
    }

    private void loadInstalledUserApps() {
        executor.execute(new Runnable() {
            @Override
            public void run() {
                final List<AppEntry> result = filterUserApps(getPackageManager());
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        loadingView.setVisibility(View.GONE);
                        appList.clear();
                        appList.addAll(result);
                        adapter.notifyDataSetChanged();

                        if (appList.isEmpty()) {
                            emptyView.setVisibility(View.VISIBLE);
                        } else {
                            listView.setVisibility(View.VISIBLE);
                            listView.animate()
                                    .alpha(1f)
                                    .setDuration(280L)
                                    .setInterpolator(new DecelerateInterpolator())
                                    .start();
                        }
                    }
                });
            }
        });
    }

    private List<AppEntry> filterUserApps(PackageManager pm) {
        List<AppEntry> entries = new ArrayList<AppEntry>();
        try {
            List<ApplicationInfo> installed = pm.getInstalledApplications(0);
            String selfPkg = getPackageName();
            for (int i = 0; i < installed.size(); i++) {
                ApplicationInfo info = installed.get(i);
                if (info == null || info.packageName == null) {
                    continue;
                }
                if (info.packageName.equals(selfPkg)) {
                    continue;
                }
                boolean isSystem = (info.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
                boolean isUpdatedSystem = (info.flags & ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0;
                if (isSystem || isUpdatedSystem) {
                    continue;
                }
                CharSequence cs = info.loadLabel(pm);
                String name = cs != null ? cs.toString().trim() : info.packageName;
                if (name.isEmpty()) {
                    name = info.packageName;
                }
                entries.add(new AppEntry(info.packageName, name, info));
            }
            Locale locale = new Locale(SettingsStore.getInstance(this).getLanguage());
            final Collator collator = Collator.getInstance(locale);
            collator.setStrength(Collator.PRIMARY);
            Collections.sort(entries, new Comparator<AppEntry>() {
                @Override
                public int compare(AppEntry a, AppEntry b) {
                    return collator.compare(a.appName, b.appName);
                }
            });
        } catch (Throwable tr) {
            Logger.e(TAG, "Error loading user apps", tr);
        }
        return entries;
    }

    private void onAppSelected(AppEntry entry) {
        UiUtils.triggerHaptic(this, 14L);
        SettingsStore.getInstance(this).setSelectedAppPackage(entry.packageName);
        if (ControlService.isRunning()) {
            ControlService.rebuildVpnForNewApp(this);
        }
        finishWithFade(RESULT_OK);
    }

    @SuppressWarnings("deprecation")
    private void finishWithFade(int resultCode) {
        setResult(resultCode);
        finish();
        if (Build.VERSION.SDK_INT >= 34) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, R.anim.fade_in, R.anim.fade_out);
        } else {
            overridePendingTransition(R.anim.fade_in, R.anim.fade_out);
        }
    }

    @Override
    public void onBackPressed() {
        finishWithFade(RESULT_CANCELED);
    }

    private static final class RowHolder {
        LinearLayout card;
        ImageView icon;
        TextView name;
        DrawnIconView check;
        String boundPackage;
    }

    private final class AppListAdapter extends BaseAdapter {

        @Override
        public int getCount() {
            return appList.size();
        }

        @Override
        public AppEntry getItem(int position) {
            return appList.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            RowHolder holder;
            if (convertView == null) {
                holder = createRowHolder();
                convertView = holder.card;
                convertView.setTag(holder);
            } else {
                holder = (RowHolder) convertView.getTag();
            }

            final AppEntry entry = getItem(position);
            holder.boundPackage = entry.packageName;
            holder.name.setText(entry.appName);

            boolean isSelected = entry.packageName.equals(selectedPackage);
            holder.card.setBackground(UiUtils.createGlassCardDrawable(
                    AppPickerActivity.this,
                    UiUtils.RADIUS_CARD_DP,
                    isSelected ? UiUtils.COLOR_ACCENT_FREEZE : UiUtils.COLOR_GLASS_BORDER));
            UiUtils.applyRoundedOutline(
                    holder.card, UiUtils.dpF(AppPickerActivity.this, UiUtils.RADIUS_CARD_DP));
            holder.check.setVisibility(isSelected ? View.VISIBLE : View.GONE);

            Bitmap cached = iconCache.get(entry.packageName);
            if (cached != null) {
                holder.icon.setImageBitmap(cached);
            } else {
                holder.icon.setImageDrawable(null);
                loadIconAsync(entry, holder);
            }
            return convertView;
        }

        private RowHolder createRowHolder() {
            RowHolder h = new RowHolder();
            h.card = new LinearLayout(AppPickerActivity.this);
            h.card.setId(Ids.PICKER_ROW_CARD);
            h.card.setOrientation(LinearLayout.HORIZONTAL);
            h.card.setGravity(Gravity.CENTER_VERTICAL);
            h.card.setMinimumHeight(UiUtils.dp(AppPickerActivity.this, 68));
            int padH = UiUtils.dp(AppPickerActivity.this, 16);
            int padV = UiUtils.dp(AppPickerActivity.this, 12);
            h.card.setPadding(padH, padV, padH, padV);

            h.icon = new ImageView(AppPickerActivity.this);
            h.icon.setId(Ids.PICKER_ROW_ICON);
            h.icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(iconSizePx, iconSizePx);
            iconLp.setMarginEnd(UiUtils.dp(AppPickerActivity.this, 14));
            h.card.addView(h.icon, iconLp);

            h.name = new TextView(AppPickerActivity.this);
            h.name.setId(Ids.PICKER_ROW_NAME);
            h.name.setTextColor(UiUtils.COLOR_TEXT_PRIMARY);
            h.name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
            h.name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            h.name.setSingleLine(true);
            h.name.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams nameLp = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            nameLp.setMarginEnd(UiUtils.dp(AppPickerActivity.this, 10));
            h.card.addView(h.name, nameLp);

            h.check = new DrawnIconView(
                    AppPickerActivity.this,
                    DrawnIconView.IconType.CHECK,
                    UiUtils.COLOR_ACCENT_FREEZE);
            h.check.setId(Ids.PICKER_ROW_CHECK);
            h.check.setContentDescription(
                    Strings.get(AppPickerActivity.this, Strings.Key.PICKER_SELECTED_DESC));
            int checkSize = UiUtils.dp(AppPickerActivity.this, 26);
            h.card.addView(h.check, new LinearLayout.LayoutParams(checkSize, checkSize));
            return h;
        }

        private void loadIconAsync(final AppEntry entry, final RowHolder holder) {
            executor.execute(new Runnable() {
                @Override
                public void run() {
                    try {
                        Drawable d = entry.appInfo.loadIcon(getPackageManager());
                        final Bitmap bmp = drawableToScaledBitmap(d, iconSizePx);
                        if (bmp != null) {
                            iconCache.put(entry.packageName, bmp);
                            mainHandler.post(new Runnable() {
                                @Override
                                public void run() {
                                    if (entry.packageName.equals(holder.boundPackage)) {
                                        holder.icon.setImageBitmap(bmp);
                                    }
                                }
                            });
                        }
                    } catch (Throwable ignored) {
                    }
                }
            });
        }

        private Bitmap drawableToScaledBitmap(Drawable drawable, int sizePx) {
            if (drawable == null) {
                return null;
            }
            if (drawable instanceof BitmapDrawable) {
                Bitmap b = ((BitmapDrawable) drawable).getBitmap();
                if (b != null && b.getWidth() == sizePx && b.getHeight() == sizePx) {
                    return b;
                }
            }
            Bitmap out = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(out);
            drawable.setBounds(0, 0, sizePx, sizePx);
            drawable.draw(c);
            return out;
        }
    }
}
