package com.farhan.firehome;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.WindowManager;
import android.widget.AbsListView;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class MainActivity extends Activity {

    private static final String[] DEFAULT_DOCK = {
            "com.amazon.firetv.youtube",
            "com.netflix.ninja",
            "com.amazon.avod",
            "com.valvesoftware.steamlink",
            "dev.dworks.apps.anexplorer"
    };
    private static final String AMAZON_LAUNCHER = "com.amazon.tv.launcher";
    private static final int PRESETS = 5;

    private PackageManager pm;
    private SharedPreferences prefs;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<String> dock = new ArrayList<String>();

    // views
    private FrameLayout root, content, allLayer, wpLayer, menuLayer;
    private ImageView wpView;
    private Bitmap wpBitmap;
    private TextView greeting, weekdayTv, dateTv, timeTv, appTitle, wallpaperPill;
    private LinearLayout dockRow;
    private GridView grid, wpGrid;
    private AppAdapter adapter;
    private WpAdapter wpAdapter;
    private List<ResolveInfo> allApps = new ArrayList<ResolveInfo>();
    private final List<WpItem> wpItems = new ArrayList<WpItem>();

    // long-press handling
    private boolean swallowCenter = false;
    private long menuOpenedAt = 0;
    private String menuPkg = null;
    private volatile int wpScanId = 0;

    // ======================= lifecycle =======================

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
        pm = getPackageManager();
        prefs = getSharedPreferences("firehome", MODE_PRIVATE);
        loadDock();
        buildUi();
        applyWallpaper();
        startService(new Intent(this, LogWatcherService.class));
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        hideAllLayers();
        focusFirstDock();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshDock();
        handler.removeCallbacks(tick);
        handler.post(tick);
        if (!anyLayerVisible()) focusFirstDock();
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(tick);
    }

    @Override
    public void onBackPressed() {
        if (menuLayer.getVisibility() == View.VISIBLE) hideMenu();
        else if (wpLayer.getVisibility() == View.VISIBLE) hideWallpaperPicker();
        else if (allLayer.getVisibility() == View.VISIBLE) hideAll();
        // on the dock Back does nothing, so you never fall out into Amazon's home by accident
    }

    /**
     * Long press fix: when the long press opens the menu, the OK button is still held down.
     * Its repeat and release events are swallowed here until a brand new press arrives,
     * so the release can't auto-pick a menu item. The Menu (three lines) button also opens the menu.
     */
    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        int k = e.getKeyCode();
        if (swallowCenter && (k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER)) {
            if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0
                    && e.getEventTime() - menuOpenedAt > 300) {
                swallowCenter = false;
            } else {
                return true;
            }
        }
        if (k == KeyEvent.KEYCODE_MENU) {
            if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) {
                if (menuLayer.getVisibility() == View.VISIBLE) {
                    hideMenu();
                } else if (allLayer.getVisibility() == View.VISIBLE) {
                    int pos = grid.getSelectedItemPosition();
                    if (pos >= 0 && pos < allApps.size()) toggleDock(allApps.get(pos));
                } else if (!anyLayerVisible()) {
                    View f = getCurrentFocus();
                    if (f != null && f.getTag() instanceof String) {
                        String pkg = (String) f.getTag();
                        openDockMenu(pkg, labelOf(pkg));
                    }
                }
            }
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    // ======================= clock =======================

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            updateClock();
            handler.postDelayed(this, 60000 - (System.currentTimeMillis() % 60000) + 50);
        }
    };

    private void updateClock() {
        Date d = new Date();
        int h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        greeting.setText(h < 12 ? "GOOD MORNING" : (h < 18 ? "GOOD AFTERNOON" : "GOOD EVENING"));
        weekdayTv.setText(new SimpleDateFormat("EEEE", Locale.UK).format(d).toUpperCase(Locale.UK));
        dateTv.setText(new SimpleDateFormat("d  MMMM, yyyy.", Locale.UK).format(d).toUpperCase(Locale.UK));
        timeTv.setText("-  " + new SimpleDateFormat("h:mm a", Locale.US).format(d) + "  -");
    }

    // ======================= dock storage =======================

    private void loadDock() {
        dock.clear();
        String s = prefs.getString("dock", null);
        if (s == null) {
            for (String p : DEFAULT_DOCK) dock.add(p);
        } else if (s.length() > 0) {
            for (String p : s.split(",")) dock.add(p);
        }
    }

    private void saveDock() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < dock.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(dock.get(i));
        }
        prefs.edit().putString("dock", sb.toString()).apply();
    }

    private boolean isInstalled(String pkg) {
        try {
            pm.getApplicationInfo(pkg, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private String labelOf(String pkg) {
        try {
            return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
        } catch (PackageManager.NameNotFoundException e) {
            return pkg;
        }
    }

    // ======================= UI building =======================

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private TextView styled(float sp, int color, float spacing, String family) {
        TextView t = new TextView(this);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setLetterSpacing(spacing);
        t.setTypeface(Typeface.create(family, Typeface.NORMAL));
        t.setGravity(Gravity.CENTER);
        t.setShadowLayer(dp(6), 0, dp(1), 0x66000000);
        return t;
    }

    private void buildUi() {
        root = new FrameLayout(this);

        wpView = new ImageView(this);
        wpView.setScaleType(ImageView.ScaleType.CENTER_CROP);
        root.addView(wpView, new FrameLayout.LayoutParams(-1, -1));

        View dim = new View(this);
        dim.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x33000000, 0x00000000, 0xCC000000}));
        root.addView(dim, new FrameLayout.LayoutParams(-1, -1));

        content = new FrameLayout(this);
        root.addView(content, new FrameLayout.LayoutParams(-1, -1));

        // greeting, top left
        greeting = styled(13, 0xCCFFFFFF, 0.2f, "sans-serif");
        FrameLayout.LayoutParams glp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.LEFT);
        glp.leftMargin = dp(48);
        glp.topMargin = dp(40);
        content.addView(greeting, glp);

        // centre clock
        LinearLayout clock = new LinearLayout(this);
        clock.setOrientation(LinearLayout.VERTICAL);
        clock.setGravity(Gravity.CENTER_HORIZONTAL);
        weekdayTv = styled(60, Color.WHITE, 0.35f, "sans-serif-light");
        dateTv = styled(20, Color.WHITE, 0.12f, "sans-serif");
        timeTv = styled(17, Color.WHITE, 0.1f, "sans-serif");
        clock.addView(weekdayTv);
        LinearLayout.LayoutParams dlp1 = new LinearLayout.LayoutParams(-2, -2);
        dlp1.topMargin = dp(12);
        clock.addView(dateTv, dlp1);
        LinearLayout.LayoutParams dlp2 = new LinearLayout.LayoutParams(-2, -2);
        dlp2.topMargin = dp(22);
        clock.addView(timeTv, dlp2);
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER);
        clp.bottomMargin = dp(90);
        content.addView(clock, clp);

        // pills, top right
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        addPill(top, "Fire TV home", new View.OnClickListener() {
            @Override public void onClick(View v) { openAmazonHome(); }
        });
        wallpaperPill = addPill(top, "Wallpaper", new View.OnClickListener() {
            @Override public void onClick(View v) { showWallpaperPicker(); }
        });
        addPill(top, "Wi-Fi", new View.OnClickListener() {
            @Override public void onClick(View v) { openWifi(); }
        });
        addPill(top, "Settings", new View.OnClickListener() {
            @Override public void onClick(View v) { openSettings(); }
        });
        FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.RIGHT);
        tlp.rightMargin = dp(48);
        tlp.topMargin = dp(28);
        content.addView(top, tlp);

        // focused app name above the dock
        appTitle = styled(34, Color.WHITE, 0.02f, "sans-serif-light");
        appTitle.setGravity(Gravity.LEFT);
        FrameLayout.LayoutParams atp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.LEFT);
        atp.leftMargin = dp(64);
        atp.bottomMargin = dp(203);
        content.addView(appTitle, atp);

        // dock band
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        scroll.setClipChildren(false);
        scroll.setPadding(dp(16), dp(18), dp(16), dp(18));
        GradientDrawable dbg = new GradientDrawable();
        dbg.setColor(0xCC15171C);
        dbg.setCornerRadius(dp(28));
        dbg.setStroke(dp(1), 0x22FFFFFF);
        scroll.setBackground(dbg);
        dockRow = new LinearLayout(this);
        dockRow.setOrientation(LinearLayout.HORIZONTAL);
        dockRow.setClipChildren(false);
        scroll.addView(dockRow, new FrameLayout.LayoutParams(-2, -2));
        FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        dlp.leftMargin = dp(48);
        dlp.rightMargin = dp(48);
        dlp.bottomMargin = dp(40);
        content.addView(scroll, dlp);

        // small status and hint text
        TextView status = new TextView(this);
        boolean ok = checkCallingOrSelfPermission("android.permission.READ_LOGS") == PackageManager.PERMISSION_GRANTED;
        status.setText(ok ? "Home watcher: on" : "Home watcher: needs READ_LOGS (adb pm grant)");
        status.setTextColor(ok ? 0x55FFFFFF : 0xFFFFAA55);
        status.setTextSize(10);
        FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.LEFT);
        slp.leftMargin = dp(48);
        slp.bottomMargin = dp(12);
        content.addView(status, slp);

        TextView hint = new TextView(this);
        hint.setText("Hold OK or press \u2261 on an app to edit the dock");
        hint.setTextColor(0x55FFFFFF);
        hint.setTextSize(10);
        FrameLayout.LayoutParams hlp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.RIGHT);
        hlp.rightMargin = dp(48);
        hlp.bottomMargin = dp(12);
        content.addView(hint, hlp);

        buildAllAppsLayer();
        buildWallpaperLayer();

        menuLayer = new FrameLayout(this);
        menuLayer.setBackground(new ColorDrawable(0xCC000000));
        menuLayer.setClickable(true);
        menuLayer.setVisibility(View.GONE);
        root.addView(menuLayer, new FrameLayout.LayoutParams(-1, -1));

        setContentView(root);
    }

    private void buildAllAppsLayer() {
        allLayer = new FrameLayout(this);
        allLayer.setBackground(new ColorDrawable(0xF2101419));
        allLayer.setClickable(true);
        allLayer.setVisibility(View.GONE);
        TextView title = new TextView(this);
        title.setText("All apps   (hold OK or press \u2261 on an app to add or remove it from the dock)");
        title.setTextColor(Color.WHITE);
        title.setTextSize(16);
        FrameLayout.LayoutParams tp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.LEFT);
        tp.leftMargin = dp(48);
        tp.topMargin = dp(28);
        allLayer.addView(title, tp);

        grid = new GridView(this);
        grid.setNumColumns(6);
        grid.setVerticalSpacing(dp(8));
        grid.setHorizontalSpacing(dp(8));
        grid.setSelector(ringFill(dp(16), 0x44FFFFFF));
        grid.setDrawSelectorOnTop(true);
        grid.setClipToPadding(false);
        grid.setPadding(dp(40), dp(8), dp(40), dp(24));
        adapter = new AppAdapter();
        grid.setAdapter(adapter);
        grid.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override public void onItemClick(AdapterView<?> p, View v, int pos, long id) {
                launch(allApps.get(pos).activityInfo.packageName);
            }
        });
        grid.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            @Override public boolean onItemLongClick(AdapterView<?> p, View v, int pos, long id) {
                swallowCenter = true;
                menuOpenedAt = SystemClock.uptimeMillis();
                toggleDock(allApps.get(pos));
                return true;
            }
        });
        FrameLayout.LayoutParams glp = new FrameLayout.LayoutParams(-1, -1);
        glp.topMargin = dp(80);
        allLayer.addView(grid, glp);
        root.addView(allLayer, new FrameLayout.LayoutParams(-1, -1));
    }

    private void buildWallpaperLayer() {
        wpLayer = new FrameLayout(this);
        wpLayer.setBackground(new ColorDrawable(0xF2101419));
        wpLayer.setClickable(true);
        wpLayer.setVisibility(View.GONE);
        TextView title = new TextView(this);
        title.setText("Choose a wallpaper   (photos from Download, Pictures, DCIM and firehome folders appear after the colours)");
        title.setTextColor(Color.WHITE);
        title.setTextSize(16);
        FrameLayout.LayoutParams tp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.LEFT);
        tp.leftMargin = dp(48);
        tp.topMargin = dp(28);
        wpLayer.addView(title, tp);

        wpGrid = new GridView(this);
        wpGrid.setNumColumns(4);
        wpGrid.setVerticalSpacing(dp(14));
        wpGrid.setHorizontalSpacing(dp(14));
        wpGrid.setSelector(ringFill(dp(6), 0x00000000));
        wpGrid.setDrawSelectorOnTop(true);
        wpGrid.setClipToPadding(false);
        wpGrid.setPadding(dp(48), dp(8), dp(48), dp(24));
        wpAdapter = new WpAdapter();
        wpGrid.setAdapter(wpAdapter);
        wpGrid.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override public void onItemClick(AdapterView<?> p, View v, int pos, long id) {
                WpItem it = wpItems.get(pos);
                if (it.preset >= 0) {
                    prefs.edit().putString("wp", "preset:" + it.preset).apply();
                    applyWallpaper();
                } else {
                    setWallpaperFile(it.path);
                }
                hideWallpaperPicker();
            }
        });
        FrameLayout.LayoutParams glp = new FrameLayout.LayoutParams(-1, -1);
        glp.topMargin = dp(80);
        wpLayer.addView(wpGrid, glp);
        root.addView(wpLayer, new FrameLayout.LayoutParams(-1, -1));
    }

    // ---------- shared drawables and widgets ----------

    private Drawable ringFill(int radius, int fill) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(radius);
        g.setStroke(dp(3), 0xEEFFFFFF);
        return g;
    }

    private Drawable focusRing() {
        StateListDrawable s = new StateListDrawable();
        GradientDrawable g = new GradientDrawable();
        g.setColor(Color.TRANSPARENT);
        g.setCornerRadius(dp(18));
        g.setStroke(dp(4), 0xFFFFFFFF);
        s.addState(new int[]{android.R.attr.state_focused}, g);
        s.addState(new int[]{}, new ColorDrawable(Color.TRANSPARENT));
        return s;
    }

    private Drawable pillBg(boolean focused) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(40));
        if (focused) {
            g.setColor(0xFFFFFFFF);
        } else {
            g.setColor(0x66000000);
            g.setStroke(dp(1), 0x33FFFFFF);
        }
        return g;
    }

    private TextView makePill(String text, View.OnClickListener click) {
        final TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(14);
        t.setTextColor(Color.WHITE);
        t.setPadding(dp(22), dp(12), dp(22), dp(12));
        t.setFocusable(true);
        t.setClickable(true);
        t.setBackground(pillBg(false));
        t.setOnClickListener(click);
        t.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View v, boolean f) {
                t.setBackground(pillBg(f));
                t.setTextColor(f ? 0xFF111111 : Color.WHITE);
                if (f && appTitle != null) appTitle.setText("");
            }
        });
        return t;
    }

    private TextView addPill(LinearLayout row, String text, View.OnClickListener click) {
        TextView t = makePill(text, click);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.leftMargin = dp(10);
        row.addView(t, lp);
        return t;
    }

    private View makeTile(final String label, Drawable banner, Drawable icon, String centerText) {
        FrameLayout t = new FrameLayout(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(200), dp(113));
        lp.setMargins(dp(8), 0, dp(8), 0);
        t.setLayoutParams(lp);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF2A2D34);
        bg.setCornerRadius(dp(18));
        t.setBackground(bg);
        t.setClipToOutline(true);
        t.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(18));
            }
        });
        if (banner != null) {
            ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setImageDrawable(banner);
            t.addView(iv, new FrameLayout.LayoutParams(-1, -1));
        } else if (icon != null) {
            ImageView iv = new ImageView(this);
            iv.setImageDrawable(icon);
            t.addView(iv, new FrameLayout.LayoutParams(dp(64), dp(64), Gravity.CENTER));
        } else {
            TextView tv = new TextView(this);
            tv.setText(centerText);
            tv.setTextColor(Color.WHITE);
            tv.setTextSize(16);
            tv.setGravity(Gravity.CENTER);
            t.addView(tv, new FrameLayout.LayoutParams(-1, -1));
        }
        t.setForeground(focusRing());
        t.setFocusable(true);
        t.setClickable(true);
        t.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override public void onFocusChange(View v, boolean f) {
                v.animate().scaleX(f ? 1.06f : 1f).scaleY(f ? 1.06f : 1f).setDuration(100).start();
                if (f) appTitle.setText(label);
            }
        });
        return t;
    }

    // ======================= dock =======================

    private void refreshDock() {
        dockRow.removeAllViews();
        for (final String pkg : new ArrayList<String>(dock)) {
            try {
                ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
                final String label = pm.getApplicationLabel(ai).toString();
                Drawable banner = null;
                try {
                    Intent li = pm.getLeanbackLaunchIntentForPackage(pkg);
                    if (li != null) banner = pm.getActivityBanner(li);
                } catch (Exception ignored) {
                }
                if (banner == null) banner = ai.loadBanner(pm);
                View t = makeTile(label, banner, banner == null ? pm.getApplicationIcon(ai) : null, null);
                t.setTag(pkg);
                t.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { launch(pkg); }
                });
                t.setOnLongClickListener(new View.OnLongClickListener() {
                    @Override public boolean onLongClick(View v) {
                        v.setPressed(false);
                        openDockMenu(pkg, label);
                        return true;
                    }
                });
                dockRow.addView(t);
            } catch (PackageManager.NameNotFoundException e) {
                // not installed on this device: skipped, stays in the saved list
            }
        }
        View all = makeTile("All apps", null, null, "All apps");
        all.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showAll(); }
        });
        dockRow.addView(all);
    }

    private void focusFirstDock() {
        dockRow.post(new Runnable() {
            @Override public void run() {
                if (dockRow.getChildCount() > 0) dockRow.getChildAt(0).requestFocus();
            }
        });
    }

    private void focusDock(final String pkg) {
        dockRow.post(new Runnable() {
            @Override public void run() {
                View v = dockRow.findViewWithTag(pkg);
                if (v != null) v.requestFocus();
            }
        });
    }

    // ======================= menu overlay =======================

    private int neighbour(int i, int dir) {
        int j = i + dir;
        while (j >= 0 && j < dock.size() && !isInstalled(dock.get(j))) j += dir;
        return (j >= 0 && j < dock.size()) ? j : -1;
    }

    private void openDockMenu(final String pkg, String label) {
        final int i = dock.indexOf(pkg);
        List<String> labels = new ArrayList<String>();
        List<Runnable> acts = new ArrayList<Runnable>();
        final int left = neighbour(i, -1);
        final int right = neighbour(i, 1);
        if (left >= 0) {
            labels.add("Move left");
            acts.add(new Runnable() {
                @Override public void run() {
                    Collections.swap(dock, i, left);
                    saveDock(); refreshDock(); focusDock(pkg);
                }
            });
        }
        if (right >= 0) {
            labels.add("Move right");
            acts.add(new Runnable() {
                @Override public void run() {
                    Collections.swap(dock, i, right);
                    saveDock(); refreshDock(); focusDock(pkg);
                }
            });
        }
        labels.add("Remove from dock");
        acts.add(new Runnable() {
            @Override public void run() {
                dock.remove(pkg);
                saveDock(); refreshDock(); focusFirstDock();
            }
        });
        labels.add("Cancel");
        acts.add(new Runnable() {
            @Override public void run() { }
        });
        showMenu(label, labels, acts, pkg);
    }

    private void showMenu(String title, List<String> labels, final List<Runnable> acts, String pkg) {
        menuPkg = pkg;
        menuLayer.removeAllViews();
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(24), dp(20), dp(24), dp(20));
        GradientDrawable pbg = new GradientDrawable();
        pbg.setColor(0xF2181B21);
        pbg.setCornerRadius(dp(24));
        pbg.setStroke(dp(1), 0x33FFFFFF);
        panel.setBackground(pbg);

        TextView t = new TextView(this);
        t.setText(title);
        t.setTextColor(Color.WHITE);
        t.setTextSize(20);
        panel.addView(t);

        View first = null;
        for (int k = 0; k < labels.size(); k++) {
            final int idx = k;
            TextView item = makePill(labels.get(k), new View.OnClickListener() {
                @Override public void onClick(View v) {
                    hideMenu();
                    acts.get(idx).run();
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.topMargin = dp(10);
            panel.addView(item, lp);
            if (first == null) first = item;
        }
        menuLayer.addView(panel, new FrameLayout.LayoutParams(dp(340), -2, Gravity.CENTER));
        menuLayer.setVisibility(View.VISIBLE);
        updateFocusBlock();

        swallowCenter = true;
        menuOpenedAt = SystemClock.uptimeMillis();
        if (first != null) first.requestFocus();
    }

    private void hideMenu() {
        menuLayer.setVisibility(View.GONE);
        menuLayer.removeAllViews();
        updateFocusBlock();
        if (menuPkg != null) focusDock(menuPkg); else focusFirstDock();
    }

    private boolean anyLayerVisible() {
        return menuLayer.getVisibility() == View.VISIBLE
                || allLayer.getVisibility() == View.VISIBLE
                || wpLayer.getVisibility() == View.VISIBLE;
    }

    /** While a layer is open, the dock and buttons behind it can't steal D-pad focus. */
    private void updateFocusBlock() {
        content.setDescendantFocusability(anyLayerVisible()
                ? ViewGroup.FOCUS_BLOCK_DESCENDANTS : ViewGroup.FOCUS_AFTER_DESCENDANTS);
    }

    private void hideAllLayers() {
        menuLayer.setVisibility(View.GONE);
        menuLayer.removeAllViews();
        allLayer.setVisibility(View.GONE);
        wpScanId++;
        wpLayer.setVisibility(View.GONE);
        wpItems.clear();
        updateFocusBlock();
    }

    // ======================= launching =======================

    private void toggleDock(ResolveInfo ri) {
        String pkg = ri.activityInfo.packageName;
        String name = String.valueOf(ri.loadLabel(pm));
        if (dock.contains(pkg)) {
            dock.remove(pkg);
            toast(name + " removed from dock");
        } else {
            dock.add(pkg);
            toast(name + " added to dock");
        }
        saveDock();
        refreshDock();
        adapter.notifyDataSetChanged();
    }

    private void launch(String pkg) {
        Intent i = pm.getLeanbackLaunchIntentForPackage(pkg);
        if (i == null) i = pm.getLaunchIntentForPackage(pkg);
        if (i == null) {
            toast("Can't open " + pkg);
            return;
        }
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(i);
        } catch (Exception e) {
            toast("Can't open " + pkg);
        }
    }

    private void openAmazonHome() {
        LogWatcherService.suppressUntil = System.currentTimeMillis() + 6000;
        Intent h = new Intent(Intent.ACTION_MAIN);
        h.addCategory(Intent.CATEGORY_HOME);
        h.setPackage(AMAZON_LAUNCHER);
        h.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(h);
        } catch (Exception e) {
            toast("Couldn't open Fire TV home");
        }
    }

    private void openSettings() {
        LogWatcherService.suppressUntil = System.currentTimeMillis() + 6000;
        Intent s = new Intent(Settings.ACTION_SETTINGS);
        s.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(s);
        } catch (Exception e) {
            toast("Couldn't open Settings");
        }
    }

    private void openWifi() {
        LogWatcherService.suppressUntil = System.currentTimeMillis() + 6000;
        Intent s = new Intent(Settings.ACTION_WIFI_SETTINGS);
        s.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(s);
        } catch (Exception e) {
            toast("Couldn't open Wi-Fi settings");
        }
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    // ======================= all apps =======================

    private void showAll() {
        Map<String, ResolveInfo> map = new LinkedHashMap<String, ResolveInfo>();
        String[] cats = {Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER};
        for (String c : cats) {
            Intent q = new Intent(Intent.ACTION_MAIN);
            q.addCategory(c);
            for (ResolveInfo ri : pm.queryIntentActivities(q, 0)) {
                String p = ri.activityInfo.packageName;
                if (p.equals(getPackageName()) || map.containsKey(p)) continue;
                map.put(p, ri);
            }
        }
        allApps = new ArrayList<ResolveInfo>(map.values());
        Collections.sort(allApps, new Comparator<ResolveInfo>() {
            @Override public int compare(ResolveInfo a, ResolveInfo b) {
                return String.valueOf(a.loadLabel(pm)).compareToIgnoreCase(String.valueOf(b.loadLabel(pm)));
            }
        });
        adapter.notifyDataSetChanged();
        allLayer.setVisibility(View.VISIBLE);
        updateFocusBlock();
        grid.requestFocus();
    }

    private void hideAll() {
        allLayer.setVisibility(View.GONE);
        updateFocusBlock();
        dockRow.post(new Runnable() {
            @Override public void run() {
                int n = dockRow.getChildCount();
                if (n > 0) dockRow.getChildAt(n - 1).requestFocus();
            }
        });
    }

    private class AppAdapter extends BaseAdapter {
        @Override public int getCount() { return allApps.size(); }
        @Override public Object getItem(int i) { return allApps.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override
        public View getView(int pos, View convert, ViewGroup parent) {
            LinearLayout item;
            ImageView iv;
            TextView tv;
            if (convert == null) {
                item = new LinearLayout(MainActivity.this);
                item.setOrientation(LinearLayout.VERTICAL);
                item.setGravity(Gravity.CENTER);
                item.setLayoutParams(new AbsListView.LayoutParams(-1, dp(120)));
                iv = new ImageView(MainActivity.this);
                item.addView(iv, new LinearLayout.LayoutParams(dp(56), dp(56)));
                tv = new TextView(MainActivity.this);
                tv.setTextColor(Color.WHITE);
                tv.setTextSize(12);
                tv.setSingleLine(true);
                tv.setGravity(Gravity.CENTER);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(130), -2);
                lp.topMargin = dp(6);
                item.addView(tv, lp);
                item.setTag(new Object[]{iv, tv});
            } else {
                item = (LinearLayout) convert;
                Object[] h = (Object[]) item.getTag();
                iv = (ImageView) h[0];
                tv = (TextView) h[1];
            }
            ResolveInfo ri = allApps.get(pos);
            iv.setImageDrawable(ri.loadIcon(pm));
            String label = String.valueOf(ri.loadLabel(pm));
            tv.setText(dock.contains(ri.activityInfo.packageName) ? label + " \u2022" : label);
            return item;
        }
    }

    // ======================= wallpaper =======================

    private static class WpItem {
        String path;
        int preset = -1;
        Bitmap thumb;
    }

    private Drawable preset(int i, int radius) {
        switch (i) {
            case 0: {
                GradientDrawable g = new GradientDrawable();
                g.setGradientType(GradientDrawable.RADIAL_GRADIENT);
                g.setGradientRadius(radius);
                g.setGradientCenter(0.3f, 0.4f);
                g.setColors(new int[]{0xFF5E0707, 0xFF120505});
                return g;
            }
            case 1:
                return new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xFF2B2150, 0xFFD86A7A});
            case 2:
                return new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xFF081A33, 0xFF1F7A8C});
            case 3:
                return new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xFF08140E, 0xFF2E6A4C});
            default:
                return new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xFF050608, 0xFF1B2030});
        }
    }

    private Bitmap decode(File f, int targetW) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getPath(), o);
            if (o.outWidth <= 0) return null;
            int s = 1;
            while (o.outWidth / (s * 2) >= targetW) s *= 2;
            o.inJustDecodeBounds = false;
            o.inSampleSize = s;
            o.inPreferredConfig = Bitmap.Config.RGB_565;
            return BitmapFactory.decodeFile(f.getPath(), o);
        } catch (Throwable t) {
            return null;
        }
    }

    private void applyWallpaper() {
        String type = prefs.getString("wp", "preset:0");
        wpView.setImageDrawable(null);
        if (wpBitmap != null) {
            wpBitmap.recycle();
            wpBitmap = null;
        }
        if (type.equals("file")) {
            Bitmap b = decode(new File(getFilesDir(), "wallpaper.jpg"), 1280);
            if (b != null) {
                wpBitmap = b;
                wpView.setImageBitmap(b);
                wpView.setVisibility(View.VISIBLE);
                root.setBackground(new ColorDrawable(Color.BLACK));
                return;
            }
        }
        int idx = 0;
        if (type.startsWith("preset:")) {
            try {
                idx = Integer.parseInt(type.substring(7));
            } catch (NumberFormatException ignored) {
            }
        }
        wpView.setVisibility(View.GONE);
        root.setBackground(preset(idx, (int) (getResources().getDisplayMetrics().widthPixels * 0.7f)));
    }

    /** Scales the chosen photo to 1280 wide and keeps a private copy, so the original can be deleted. */
    private void setWallpaperFile(final String path) {
        toast("Setting wallpaper...");
        new Thread(new Runnable() {
            @Override public void run() {
                Bitmap b = decode(new File(path), 1280);
                if (b == null) {
                    runOnUiThread(new Runnable() {
                        @Override public void run() { toast("Couldn't read that image"); }
                    });
                    return;
                }
                if (b.getWidth() > 1280) {
                    Bitmap s = Bitmap.createScaledBitmap(b, 1280, b.getHeight() * 1280 / b.getWidth(), true);
                    b.recycle();
                    b = s;
                }
                try {
                    FileOutputStream out = new FileOutputStream(new File(getFilesDir(), "wallpaper.jpg"));
                    b.compress(Bitmap.CompressFormat.JPEG, 90, out);
                    out.close();
                } catch (Exception e) {
                    runOnUiThread(new Runnable() {
                        @Override public void run() { toast("Couldn't save wallpaper"); }
                    });
                    return;
                } finally {
                    b.recycle();
                }
                prefs.edit().putString("wp", "file").apply();
                runOnUiThread(new Runnable() {
                    @Override public void run() { applyWallpaper(); }
                });
            }
        }).start();
    }

    private void showWallpaperPicker() {
        wpItems.clear();
        for (int i = 0; i < PRESETS; i++) {
            WpItem it = new WpItem();
            it.preset = i;
            wpItems.add(it);
        }
        wpAdapter.notifyDataSetChanged();
        wpLayer.setVisibility(View.VISIBLE);
        updateFocusBlock();
        wpGrid.requestFocus();
        scanImages(++wpScanId);
    }

    private void hideWallpaperPicker() {
        wpScanId++;
        wpLayer.setVisibility(View.GONE);
        wpItems.clear();
        wpAdapter.notifyDataSetChanged();
        updateFocusBlock();
        wallpaperPill.post(new Runnable() {
            @Override public void run() { wallpaperPill.requestFocus(); }
        });
    }

    private void scanImages(final int scanId) {
        new Thread(new Runnable() {
            @Override public void run() {
                File ext = Environment.getExternalStorageDirectory();
                File[] dirs = {new File(ext, "Download"), new File(ext, "Pictures"),
                        new File(ext, "DCIM"), new File(ext, "firehome"), ext};
                Set<String> seen = new HashSet<String>();
                int count = 0;
                for (File d : dirs) {
                    File[] files = d.listFiles();
                    if (files == null) continue;
                    for (File f : files) {
                        if (scanId != wpScanId) return;
                        if (!f.isFile()) continue;
                        String n = f.getName().toLowerCase(Locale.US);
                        if (!(n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png") || n.endsWith(".webp"))) continue;
                        if (!seen.add(f.getPath())) continue;
                        if (count >= 40) return;
                        Bitmap th = decode(f, 256);
                        if (th == null) continue;
                        count++;
                        final WpItem it = new WpItem();
                        it.path = f.getPath();
                        it.thumb = th;
                        runOnUiThread(new Runnable() {
                            @Override public void run() {
                                if (scanId != wpScanId) return;
                                wpItems.add(it);
                                wpAdapter.notifyDataSetChanged();
                            }
                        });
                    }
                }
            }
        }).start();
    }

    private class WpAdapter extends BaseAdapter {
        @Override public int getCount() { return wpItems.size(); }
        @Override public Object getItem(int i) { return wpItems.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override
        public View getView(int pos, View convert, ViewGroup parent) {
            ImageView iv;
            if (convert == null) {
                iv = new ImageView(MainActivity.this);
                iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                iv.setLayoutParams(new AbsListView.LayoutParams(-1, dp(110)));
            } else {
                iv = (ImageView) convert;
            }
            WpItem it = wpItems.get(pos);
            if (it.preset >= 0) iv.setImageDrawable(preset(it.preset, dp(150)));
            else iv.setImageBitmap(it.thumb);
            return iv;
        }
    }
}
