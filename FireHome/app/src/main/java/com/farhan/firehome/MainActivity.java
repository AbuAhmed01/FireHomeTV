package com.farhan.firehome;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextClock;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class MainActivity extends Activity {

    private static final String[] DEFAULT_DOCK = {
            "com.amazon.firetv.youtube",
            "com.netflix.ninja",
            "com.amazon.avod",
            "com.valvesoftware.steamlink",
            "dev.dworks.apps.anexplorer"
    };
    private static final String AMAZON_LAUNCHER = "com.amazon.tv.launcher";

    private PackageManager pm;
    private SharedPreferences prefs;
    private final List<String> dock = new ArrayList<String>();

    private LinearLayout dockRow;
    private FrameLayout allLayer;
    private GridView grid;
    private AppAdapter adapter;
    private List<ResolveInfo> allApps = new ArrayList<ResolveInfo>();

    // ---------- lifecycle ----------

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
        pm = getPackageManager();
        prefs = getSharedPreferences("firehome", MODE_PRIVATE);
        loadDock();
        buildUi();
        startService(new Intent(this, LogWatcherService.class));
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        hideAll();
        focusFirstDock();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshDock();
        if (allLayer.getVisibility() != View.VISIBLE) focusFirstDock();
    }

    @Override
    public void onBackPressed() {
        if (allLayer.getVisibility() == View.VISIBLE) hideAll();
        // on the dock, Back does nothing, so you never fall out into Amazon's home by accident
    }

    // ---------- dock storage ----------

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

    // ---------- UI ----------

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void buildUi() {
        FrameLayout root = new FrameLayout(this);
        root.setBackground(new ColorDrawable(0xFF0E1116));

        Bitmap wp = loadWallpaper();
        if (wp != null) {
            ImageView iv = new ImageView(this);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setImageBitmap(wp);
            root.addView(iv, new FrameLayout.LayoutParams(-1, -1));
            View dim = new View(this);
            dim.setBackground(new ColorDrawable(0x88000000));
            root.addView(dim, new FrameLayout.LayoutParams(-1, -1));
        }

        // clock + date, top left
        LinearLayout clockBox = new LinearLayout(this);
        clockBox.setOrientation(LinearLayout.VERTICAL);
        TextClock time = new TextClock(this);
        time.setFormat24Hour("HH:mm");
        time.setFormat12Hour("HH:mm");
        time.setTextColor(Color.WHITE);
        time.setTextSize(56);
        TextClock date = new TextClock(this);
        date.setFormat24Hour("EEEE d MMMM");
        date.setFormat12Hour("EEEE d MMMM");
        date.setTextColor(0xFFB0B8C4);
        date.setTextSize(18);
        clockBox.addView(time);
        clockBox.addView(date);
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.LEFT);
        clp.leftMargin = dp(48);
        clp.topMargin = dp(32);
        root.addView(clockBox, clp);

        // small buttons, top right
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.addView(pill("Fire TV home", new View.OnClickListener() {
            @Override public void onClick(View v) { openAmazonHome(); }
        }));
        top.addView(pill("Settings", new View.OnClickListener() {
            @Override public void onClick(View v) { openSettings(); }
        }));
        FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.RIGHT);
        tlp.rightMargin = dp(40);
        tlp.topMargin = dp(32);
        root.addView(top, tlp);

        // dock, bottom centre
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        GradientDrawable dockBg = new GradientDrawable();
        dockBg.setColor(0xAA161B22);
        dockBg.setCornerRadius(dp(28));
        scroll.setBackground(dockBg);
        dockRow = new LinearLayout(this);
        dockRow.setOrientation(LinearLayout.HORIZONTAL);
        dockRow.setPadding(dp(12), dp(10), dp(12), dp(6));
        scroll.addView(dockRow, new FrameLayout.LayoutParams(-2, -2));
        FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        dlp.bottomMargin = dp(48);
        dlp.leftMargin = dp(32);
        dlp.rightMargin = dp(32);
        root.addView(scroll, dlp);

        // watcher status, bottom left
        TextView status = new TextView(this);
        boolean ok = checkCallingOrSelfPermission("android.permission.READ_LOGS") == PackageManager.PERMISSION_GRANTED;
        status.setText(ok ? "Home watcher: on" : "Home watcher: needs READ_LOGS (see adb pm grant)");
        status.setTextColor(ok ? 0x66FFFFFF : 0xFFFFAA55);
        status.setTextSize(11);
        FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.LEFT);
        slp.leftMargin = dp(24);
        slp.bottomMargin = dp(10);
        root.addView(status, slp);

        // all apps layer
        allLayer = new FrameLayout(this);
        allLayer.setBackground(new ColorDrawable(0xF2101419));
        allLayer.setVisibility(View.GONE);
        TextView title = new TextView(this);
        title.setText("All apps   (hold OK on an app to add or remove it from the dock)");
        title.setTextColor(Color.WHITE);
        title.setTextSize(18);
        FrameLayout.LayoutParams tp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.LEFT);
        tp.leftMargin = dp(48);
        tp.topMargin = dp(28);
        allLayer.addView(title, tp);

        grid = new GridView(this);
        grid.setNumColumns(6);
        grid.setVerticalSpacing(dp(8));
        grid.setHorizontalSpacing(dp(8));
        grid.setSelector(focusDrawable(dp(16), 0x44FFFFFF));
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
                toggleDock(allApps.get(pos));
                return true;
            }
        });
        FrameLayout.LayoutParams glp = new FrameLayout.LayoutParams(-1, -1);
        glp.topMargin = dp(80);
        allLayer.addView(grid, glp);
        root.addView(allLayer, new FrameLayout.LayoutParams(-1, -1));

        setContentView(root);
    }

    private Drawable focusDrawable(int radius, int fill) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(radius);
        g.setStroke(dp(2), 0xCCFFFFFF);
        return g;
    }

    private Drawable focusStates() {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_focused}, focusDrawable(dp(16), 0x44FFFFFF));
        s.addState(new int[]{}, new ColorDrawable(Color.TRANSPARENT));
        return s;
    }

    private TextView pill(String text, View.OnClickListener click) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(Color.WHITE);
        t.setTextSize(14);
        t.setPadding(dp(18), dp(10), dp(18), dp(10));
        t.setFocusable(true);
        t.setClickable(true);
        t.setBackground(focusStates());
        t.setOnClickListener(click);
        return t;
    }

    private View dockItem(Drawable icon, String label) {
        LinearLayout item = new LinearLayout(this);
        item.setOrientation(LinearLayout.VERTICAL);
        item.setGravity(Gravity.CENTER_HORIZONTAL);
        item.setPadding(dp(14), dp(10), dp(14), dp(8));
        item.setFocusable(true);
        item.setClickable(true);
        item.setBackground(focusStates());
        ImageView iv = new ImageView(this);
        iv.setImageDrawable(icon);
        item.addView(iv, new LinearLayout.LayoutParams(dp(64), dp(64)));
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextColor(Color.WHITE);
        tv.setTextSize(12);
        tv.setSingleLine(true);
        tv.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(88), -2);
        lp.topMargin = dp(4);
        item.addView(tv, lp);
        return item;
    }

    private void refreshDock() {
        dockRow.removeAllViews();
        for (final String pkg : new ArrayList<String>(dock)) {
            try {
                ApplicationInfo ai = pm.getApplicationInfo(pkg, 0);
                final String label = pm.getApplicationLabel(ai).toString();
                View item = dockItem(pm.getApplicationIcon(ai), label);
                item.setTag(pkg);
                item.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) { launch(pkg); }
                });
                item.setOnLongClickListener(new View.OnLongClickListener() {
                    @Override public boolean onLongClick(View v) { dockMenu(pkg, label); return true; }
                });
                dockRow.addView(item);
            } catch (PackageManager.NameNotFoundException e) {
                // app not installed on this device: skipped, stays in the saved list
            }
        }
        View all = dockItem(getResources().getDrawable(android.R.drawable.ic_menu_more), "All apps");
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

    // ---------- dock editing ----------

    private void dockMenu(final String pkg, String label) {
        final String[] opts = {"Move left", "Move right", "Remove from dock", "Cancel"};
        new AlertDialog.Builder(this).setTitle(label).setItems(opts, new DialogInterface.OnClickListener() {
            @Override public void onClick(DialogInterface d, int which) {
                int i = dock.indexOf(pkg);
                if (which == 0 && i > 0) Collections.swap(dock, i, i - 1);
                else if (which == 1 && i >= 0 && i < dock.size() - 1) Collections.swap(dock, i, i + 1);
                else if (which == 2) dock.remove(pkg);
                else return;
                saveDock();
                refreshDock();
                if (which == 2) focusFirstDock(); else focusDock(pkg);
            }
        }).show();
    }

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
    }

    // ---------- launching ----------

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

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    // ---------- all apps ----------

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
        grid.requestFocus();
    }

    private void hideAll() {
        allLayer.setVisibility(View.GONE);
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
                item.setLayoutParams(new AbsListViewLP(dp(120)));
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

    private static class AbsListViewLP extends android.widget.AbsListView.LayoutParams {
        AbsListViewLP(int h) {
            super(android.widget.AbsListView.LayoutParams.MATCH_PARENT, h);
        }
    }

    // ---------- wallpaper ----------

    private Bitmap loadWallpaper() {
        try {
            File f = new File(Environment.getExternalStorageDirectory(), "firehome.jpg");
            if (!f.exists()) return null;
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getPath(), o);
            int s = 1;
            while (o.outWidth / (s * 2) >= 1280) s *= 2;
            o.inJustDecodeBounds = false;
            o.inSampleSize = s;
            o.inPreferredConfig = Bitmap.Config.RGB_565;
            return BitmapFactory.decodeFile(f.getPath(), o);
        } catch (Throwable t) {
            return null;
        }
    }
}
