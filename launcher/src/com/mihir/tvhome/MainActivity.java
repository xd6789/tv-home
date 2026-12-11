package com.mihir.tvhome;

import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.AlertDialog;
import android.net.Uri;
import android.widget.EditText;
import org.videolan.libvlc.LibVLC;
import org.videolan.libvlc.Media;
import org.videolan.libvlc.MediaPlayer;
import org.videolan.libvlc.util.VLCVideoLayout;
import java.net.InetSocketAddress;
import java.net.Socket;
import android.widget.Toast;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.media.tv.TvContract;
import android.media.tv.TvInputInfo;
import android.media.tv.TvInputManager;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.net.wifi.WifiManager;
import android.os.Bundle;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Apple TV style home screen: clock top-left, pills top-right, the focused dock app's name over an
 * ambient glow, a dock of pinned apps, and every other app in a grid that scrolls up on Down.
 * Plain framework views only (no AndroidX), no network, no background work.
 */
public class MainActivity extends Activity {

    // Dock, hidden apps, Live TV and grid width come from res/values/config.xml.
    private String[] dockApps;
    private final Set<String> hidden = new HashSet<>();
    private String liveTvPkg, inputPickerPkg;
    private int cols;

    static final class App {
        String pkg, label;
        ComponentName component;
        Drawable art;
        boolean isBanner;
        int color;
        Runnable action;
    }

    private final Map<String, Integer> colorCache = new HashMap<>();
    private final List<View> dockCards = new ArrayList<>();
    private final List<View> gridCards = new ArrayList<>();
    private final List<View> pills = new ArrayList<>();

    private HomeScrollView scroll;
    private LinearLayout content, dockRow;
    private FrameLayout hero;
    private LinearLayout grid;
    private View glow;
    private ImageView wallBack, wallFront;
    private View gridShade;
    private String[] wallpapers = new String[0];
    private int wallIndex = -1;
    private long wallChangedAt;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable rotateWallpaper = this::nextWallpaper;
    static final long WALLPAPER_INTERVAL_MS = 10 * 60 * 1000;
    private TextView greeting, clock, ampm, date, title, wifiPill, appsLabel;
    private int glowColor = 0xFF3A3A3A;
    private ValueAnimator glowAnim;
    private int lastFocusedId = View.NO_ID;
    private boolean firstShow = true;
    private int packageSeq;
    private PopupWindow inputsPopup;
    private LinearLayout homeDock, christmasBar;
    private TextView christmasAnchor;
    private final List<TextView> christmasButtons = new ArrayList<>();
    private FrameLayout cameraPanel;
    private LibVLC cameraEngine;
    private MediaPlayer cameraPlayer;
    private VLCVideoLayout cameraLayout;
    private TextView cameraMessage, cameraStatus, cameraActionStatus, cameraSizeControl;
    private LinearLayout cameraStack;
    private FrameLayout cameraPicture;
    private int cameraSize;
    private final List<View> cameraChrome=new ArrayList<>();
    private boolean cameraChromeHidden;
    private int cameraRevealKey=KeyEvent.KEYCODE_UNKNOWN, cameraLastControl=View.NO_ID;
    private final Runnable cameraHideChrome=this::hideCameraChromeIfIdle;
    private boolean cameraCommandBusy;
    private final java.util.concurrent.ExecutorService cameraCommands=java.util.concurrent.Executors.newSingleThreadExecutor();
    private ImouLocalControls localControl;
    private String localAuthority;
    private int cameraGeneration;
    private boolean cameraVideoOutput, cameraSoftware, cameraSound;
    private View cameraAnchor;
    private WinterView winterView;
    private boolean winterEnabled, snowEnabled, nightEnabled, santaEnabled, lightsEnabled, treeEnabled, extraChristmas;
    private boolean resumed;
    private static final String STOCK_PACKAGE = "com.google.android.apps.tv.launcherx";
    private static final String STOCK_ACTIVITY = STOCK_PACKAGE + ".home.HomeActivity";

    private final BroadcastReceiver tick = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { updateClock(); updateWifi(); }
    };
    private final BroadcastReceiver packages = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { buildApps(); }
    };

    // ---------------------------------------------------------------- lifecycle

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        dockApps = getResources().getStringArray(R.array.dock_apps);
        hidden.addAll(Arrays.asList(getResources().getStringArray(R.array.hidden_apps)));
        hidden.add(getPackageName());
        liveTvPkg = getString(R.string.live_tv_package);
        inputPickerPkg = getString(R.string.input_picker_package);
        cols = getResources().getInteger(R.integer.columns);
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        android.content.SharedPreferences prefs = getPreferences(MODE_PRIVATE);
        winterEnabled = prefs.getBoolean("winter_theme", Calendar.getInstance().get(Calendar.MONTH) == Calendar.DECEMBER);
        snowEnabled = prefs.getBoolean("christmas_snow", true);
        nightEnabled = prefs.getBoolean("christmas_night", true);
        santaEnabled = prefs.getBoolean("christmas_santa", true);
        lightsEnabled = prefs.getBoolean("christmas_lights", true);
        treeEnabled = prefs.getBoolean("christmas_tree", true);
        extraChristmas = prefs.getBoolean("christmas_extra", true);
        setContentView(buildUi());
        buildApps();

        IntentFilter pf = new IntentFilter();
        pf.addAction(Intent.ACTION_PACKAGE_ADDED);
        pf.addAction(Intent.ACTION_PACKAGE_REMOVED);
        pf.addAction(Intent.ACTION_PACKAGE_CHANGED);
        pf.addDataScheme("package");
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(packages, pf, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(packages, pf);
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        IntentFilter tf = new IntentFilter(Intent.ACTION_TIME_TICK);
        tf.addAction(Intent.ACTION_TIME_CHANGED);
        tf.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        tf.addAction(WifiManager.NETWORK_STATE_CHANGED_ACTION);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(tick, tf, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(tick, tf);
        updateClock();
        updateWifi();
        View last = lastFocusedId == View.NO_ID ? null : findViewById(lastFocusedId);
        if (last == null && !dockCards.isEmpty()) last = dockCards.get(0);
        if (last != null) last.requestFocus();
        // Catch installs/removals that happened while another app was in front.
        if (getPackageManager().getChangedPackages(packageSeq) != null) buildApps();
        if (firstShow) { firstShow = false; playEntrance(); }
        applyChristmas();
    }

    @Override
    protected void onPause() {
        super.onPause();
        resumed = false;
        hideChristmasBar(false);
        winterView.setRunning(false);
        closeCamera();
        handler.removeCallbacks(rotateWallpaper);
        unregisterReceiver(tick);
        if (inputsPopup != null) inputsPopup.dismiss();
    }

    @Override
    protected void onDestroy() {
        cameraCommands.shutdown();
        unregisterReceiver(packages);
        super.onDestroy();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        // Home pressed while already home: jump back to the first dock app.
        hideChristmasBar(false);
        closeCamera();
        if (inputsPopup != null) inputsPopup.dismiss();
        if (!dockCards.isEmpty()) dockCards.get(0).requestFocus();
        scroll.smoothScrollTo(0, 0);
    }

    @Override
    public void onBackPressed() {
        if (christmasBar != null) { hideChristmasBar(true); return; }
        if (cameraPanel != null) {
            if(cameraSize>0){ cameraSize=0; getPreferences(MODE_PRIVATE).edit().putInt("camera_size",0).apply(); resizeCamera(); }
            else closeCamera();
            return;
        }
        if (scroll.getScrollY() > 0 && !dockCards.isEmpty()) dockCards.get(0).requestFocus();
    }

    // ---------------------------------------------------------------- layout

    private View buildUi() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        // Wallpaper: two stacked layers so a new photo can crossfade in over the old one.
        wallBack = wallpaperLayer();
        wallFront = wallpaperLayer();
        root.addView(wallBack, new FrameLayout.LayoutParams(-1, -1));
        root.addView(wallFront, new FrameLayout.LayoutParams(-1, -1));
        winterView = new WinterView(this);
        winterView.configure(snowEnabled, nightEnabled, santaEnabled, lightsEnabled, treeEnabled, extraChristmas);
        winterView.setVisibility(winterEnabled ? View.VISIBLE : View.GONE);
        root.addView(winterView, new FrameLayout.LayoutParams(-1, -1));
        // Scrim: darker at the top (clock, pills) and bottom (dock) so text stays readable.
        View scrim = new View(this);
        scrim.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xB3000000, 0x40000000, 0x26000000, 0x8C000000, 0xE6000000}));
        root.addView(scrim, new FrameLayout.LayoutParams(-1, -1));
        gridShade = new View(this);
        gridShade.setBackgroundColor(0xB3000000);
        gridShade.setAlpha(0f);
        root.addView(gridShade, new FrameLayout.LayoutParams(-1, -1));
        try {
            wallpapers = getAssets().list("wallpapers");
        } catch (java.io.IOException ignored) { }

        glow = new View(this);
        root.addView(glow, new FrameLayout.LayoutParams(-1, -1));
        setGlow(glowColor);

        scroll = new HomeScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.setFillViewport(true);
        root.addView(scroll, new FrameLayout.LayoutParams(-1, -1));

        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setClipChildren(false);
        content.setClipToPadding(false);
        scroll.addView(content, new FrameLayout.LayoutParams(-1, -2));

        // Hero: exactly one screen tall, header on top, title + dock at the bottom.
        hero = new FrameLayout(this);
        hero.setClipChildren(false);
        int screenH = getResources().getDisplayMetrics().heightPixels;
        content.addView(hero, new LinearLayout.LayoutParams(-1, screenH));

        hero.addView(buildHeader(), lp(-1, -2, Gravity.TOP, dp(48), dp(36), dp(48), 0));

        LinearLayout bottom = new LinearLayout(this);
        homeDock = bottom;
        bottom.setOrientation(LinearLayout.VERTICAL);
        bottom.setClipChildren(false);
        bottom.setClipToPadding(false);
        hero.addView(bottom, lp(-1, -2, Gravity.BOTTOM, dp(48), 0, dp(48), dp(30)));

        title = text(34, "sans-serif-light", Color.WHITE);
        title.setShadowLayer(dp(18), 0, 0, 0x66000000);
        title.setSingleLine(true);
        bottom.addView(title, new LinearLayout.LayoutParams(-2, -2));
        ((LinearLayout.LayoutParams) title.getLayoutParams()).setMargins(dp(8), 0, 0, dp(14));

        dockRow = new LinearLayout(this);
        dockRow.setOrientation(LinearLayout.HORIZONTAL);
        dockRow.setGravity(Gravity.CENTER);
        dockRow.setClipChildren(false);
        dockRow.setClipToPadding(false);
        dockRow.setPadding(dp(20), dp(22), dp(20), dp(22));
        GradientDrawable band = new GradientDrawable();
        band.setCornerRadius(dp(26));
        band.setColor(0x1FFFFFFF);
        band.setStroke(dp(1), 0x14FFFFFF);
        dockRow.setBackground(band);
        bottom.addView(dockRow, new LinearLayout.LayoutParams(-1, -2));

        appsLabel = text(11, "sans-serif-medium", 0x99FFFFFF);
        appsLabel.setText("WSZYSTKIE APLIKACJE");
        appsLabel.setLetterSpacing(0.22f);
        content.addView(appsLabel, llp(-2, -2, dp(68), dp(8), 0, dp(18)));

        grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        grid.setClipChildren(false);
        grid.setClipToPadding(false);
        content.addView(grid, llp(-1, -2, dp(68), 0, dp(68), dp(160)));
        return root;
    }

    private View buildHeader() {
        FrameLayout header = new FrameLayout(this);
        header.setClipChildren(false);

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        greeting = text(10, "sans-serif-medium", 0xB3FFFFFF);
        greeting.setLetterSpacing(0.25f);
        greeting.setSingleLine(true);
        greeting.setPadding(0, 0, dp(16), 0);
        left.addView(greeting);

        LinearLayout clockRow = new LinearLayout(this);
        clockRow.setGravity(Gravity.BOTTOM);
        clock = text(54, "sans-serif-thin", Color.WHITE);
        clock.setIncludeFontPadding(false);
        clockRow.addView(clock);
        ampm = text(12, "sans-serif-light", 0xCCFFFFFF);
        clockRow.addView(ampm, llp(-2, -2, dp(6), 0, 0, dp(8)));
        left.addView(clockRow, llp(-2, -2, 0, dp(2), 0, dp(2)));

        date = text(10, "sans-serif-medium", 0x99FFFFFF);
        date.setSingleLine(true);
        date.setPadding(0, 0, dp(16), 0); // letterSpacing is not counted in the measured width
        date.setLetterSpacing(0.22f);
        left.addView(date);
        for (TextView t : new TextView[]{greeting, clock, ampm, date}) t.setShadowLayer(dp(10), 0, dp(1), 0xB3000000);
        header.addView(left, new FrameLayout.LayoutParams(dp(420), -2, Gravity.START | Gravity.TOP));

        LinearLayout right = new LinearLayout(this);
        right.setGravity(Gravity.CENTER_VERTICAL);
        right.setClipChildren(false);
        TextView inputs = pill("Źródła", "⇥");
        inputs.setOnClickListener(v -> showInputs(v));
        wifiPill = pill("Wi-Fi", "◉");
        wifiPill.setOnClickListener(v -> launch(new Intent(Settings.ACTION_WIFI_SETTINGS)));
        TextView settings = pill("Ustawienia", "⚙");
        settings.setOnClickListener(v -> launch(new Intent(Settings.ACTION_SETTINGS)));
        TextView theme = pill("Święta", "❄");
        christmasAnchor = theme;
        theme.setOnClickListener(v -> showChristmasSettings());
        for (TextView p : new TextView[]{inputs, wifiPill, settings, theme}) {
            right.addView(p, llp(-2, dp(30), dp(10), 0, 0, 0));
            pills.add(p);
        }
        header.addView(right, new FrameLayout.LayoutParams(-2, -2, Gravity.END | Gravity.TOP));
        return header;
    }

    private TextView pill(String label, String glyph) {
        TextView p = text(11, "sans-serif-medium", 0xE6FFFFFF);
        p.setText(glyph + "  " + label);
        p.setGravity(Gravity.CENTER);
        p.setPadding(dp(14), 0, dp(14), 0);
        p.setFocusable(true);
        p.setId(View.generateViewId());
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(15));
        bg.setColor(0x66000000);
        bg.setStroke(dp(1), 0x33FFFFFF);
        p.setBackground(bg);
        p.setOnFocusChangeListener((v, has) -> {
            bg.setColor(has ? 0xF2FFFFFF : 0x66000000);
            ((TextView) v).setTextColor(has ? 0xFF111111 : 0xE6FFFFFF);
            v.animate().scaleX(has ? 1.08f : 1f).scaleY(has ? 1.08f : 1f)
                    .setInterpolator(new OvershootInterpolator(2f)).setDuration(220).start();
            if (has) { lastFocusedId = v.getId(); scroll.smoothScrollTo(0, 0); fadeGlow(1f); }
        });
        return p;
    }

    // ---------------------------------------------------------------- apps

    private void buildApps() {
        PackageManager pm = getPackageManager();
        android.content.pm.ChangedPackages changed = pm.getChangedPackages(packageSeq);
        if (changed != null) packageSeq = changed.getSequenceNumber();
        Intent q = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER);
        Map<String, App> byPkg = new HashMap<>();
        for (ResolveInfo ri : pm.queryIntentActivities(q, 0)) {
            ActivityInfo ai = ri.activityInfo;
            if (hidden.contains(ai.packageName) || byPkg.containsKey(ai.packageName)) continue;
            App a = new App();
            a.pkg = ai.packageName;
            a.label = String.valueOf(ri.loadLabel(pm));
            a.component = new ComponentName(ai.packageName, ai.name);
            Drawable banner = ai.loadBanner(pm);
            if (banner == null) banner = ai.applicationInfo.loadBanner(pm);
            a.isBanner = banner != null;
            a.art = banner != null ? banner : ri.loadIcon(pm);
            a.color = sampleColor(a.pkg, a.art);
            byPkg.put(a.pkg, a);
        }

        List<App> dock = new ArrayList<>();
        for (String p : dockApps) if (byPkg.containsKey(p)) dock.add(byPkg.remove(p));
        byPkg.remove(STOCK_PACKAGE);
        byPkg.remove("com.limelight");
        dock.add(actionApp("PC", 0xFF2766A8, this::openMoonlight));
        dock.add(actionApp("Kamery", 0xFF176D73, this::toggleCamera));
        dock.add(actionApp("Fabryczny Home", 0xFF334B85, this::openStockHome));
        List<App> rest = new ArrayList<>(byPkg.values());
        Collections.sort(rest, (x, y) -> x.label.compareToIgnoreCase(y.label));

        dockRow.removeAllViews();
        grid.removeAllViews();
        dockCards.clear();
        gridCards.clear();

        for (int i = 0; i < dock.size(); i++) {
            View tile = tile(dock.get(i), true);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1f);
            p.setMargins(i == 0 ? 0 : dp(10), 0, i == dock.size() - 1 ? 0 : dp(10), 0);
            dockRow.addView(tile, p);
        }

        LinearLayout row = null;
        for (int i = 0; i < rest.size(); i++) {
            if (i % cols == 0) {
                row = new LinearLayout(this);
                row.setClipChildren(false);
                row.setClipToPadding(false);
                grid.addView(row, llp(-1, -2, 0, 0, 0, dp(26)));
            }
            View tile = tile(rest.get(i), false);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1f);
            p.setMargins(i % cols == 0 ? 0 : dp(10), 0, i % cols == cols - 1 ? 0 : dp(10), 0);
            row.addView(tile, p);
        }
        // Pad the last row so tiles keep their width.
        if (row != null) for (int i = rest.size() % cols; i != 0 && i < cols; i++) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, 1, 1f);
            p.setMargins(dp(10), 0, i == cols - 1 ? 0 : dp(10), 0);
            row.addView(new View(this), p);
        }
        appsLabel.setVisibility(rest.isEmpty() ? View.GONE : View.VISIBLE);
        wireFocus();

        if (!dock.isEmpty()) { title.setText(dock.get(0).label); setGlow(dock.get(0).color); }
        if (christmasBar != null) return;
        View last = lastFocusedId == View.NO_ID ? null : findViewById(lastFocusedId);
        if (last != null) last.requestFocus();
        else if (!dockCards.isEmpty()) dockCards.get(0).requestFocus();
    }

    /** A 16:9 card with the app's banner; the name shows under it while focused. */
    private View tile(App app, boolean inDock) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setClipChildren(false);
        box.setClipToPadding(false);

        FrameLayout card = new AspectFrame(this);
        card.setId(View.generateViewId());
        card.setFocusable(true);
        card.setClickable(true);
        card.setTag(app);
        card.setClipToOutline(true);
        card.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(10));
            }
        });
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(app.isBanner ? 0xFF1C1C1E : darken(app.color, 0.45f));
        card.setBackground(bg);

        ImageView img = new ImageView(this);
        img.setImageDrawable(app.art);
        if (app.action != null) {
            LinearLayout words = new LinearLayout(this);
            words.setOrientation(LinearLayout.VERTICAL);
            words.setGravity(Gravity.CENTER);
            TextView glyph = text(25, "sans-serif", Color.WHITE);
            glyph.setText(app.label.equals("Kamery") ? "◉" : app.label.equals("PC") ? "▣" : "⌂");
            glyph.setGravity(Gravity.CENTER);
            TextView name = text(12, "sans-serif-medium", Color.WHITE);
            name.setText(app.label);
            name.setGravity(Gravity.CENTER);
            name.setMaxLines(2);
            words.addView(glyph);
            words.addView(name, llp(-1, -2, dp(4), dp(3), dp(4), 0));
            card.addView(words, new FrameLayout.LayoutParams(-1, -1));
            if (app.label.equals("Kamery")) {
                cameraAnchor = card;
                card.setOnLongClickListener(v -> { configureCamera(); return true; });
            }
        } else if (app.isBanner) {
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            card.addView(img, new FrameLayout.LayoutParams(-1, -1));
        } else {
            img.setScaleType(ImageView.ScaleType.FIT_CENTER);
            card.addView(img, new FrameLayout.LayoutParams(-1, -1));
            img.setPadding(dp(22), dp(14), dp(22), dp(14));
        }

        // Focus ring and sheen, drawn above the art.
        GradientDrawable ring = new GradientDrawable();
        ring.setCornerRadius(dp(10));
        ring.setStroke(dp(2), 0xE6FFFFFF);
        ring.setOrientation(GradientDrawable.Orientation.TL_BR);
        ring.setColors(new int[]{0x26FFFFFF, 0x00FFFFFF, 0x00FFFFFF});
        View shine = new View(this);
        shine.setBackground(ring);
        shine.setAlpha(0f);
        card.addView(shine, new FrameLayout.LayoutParams(-1, -1));

        box.addView(card, new LinearLayout.LayoutParams(-1, -2));

        TextView label = text(11, "sans-serif-medium", Color.WHITE);
        label.setText(app.label);
        label.setSingleLine(true);
        label.setGravity(Gravity.CENTER);
        label.setAlpha(0f);
        if (!inDock) box.addView(label, llp(-1, -2, 0, dp(10), 0, 0));

        card.setOnClickListener(v -> {
            if (app.action != null) app.action.run();
            else launch(new Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
                    .setComponent(app.component)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED));
        });
        card.setOnFocusChangeListener((v, has) -> {
            float s = has ? (inDock ? 1.12f : 1.1f) : 1f;
            v.animate().scaleX(s).scaleY(s).translationZ(has ? dp(14) : 0)
                    .setInterpolator(has ? new OvershootInterpolator(1.8f) : new DecelerateInterpolator())
                    .setDuration(has ? 320 : 200).start();
            shine.animate().alpha(has ? 1f : 0f).setDuration(160).start();
            label.animate().alpha(has ? 1f : 0f).translationY(has ? dp(4) : 0).setDuration(200).start();
            if (!has) return;
            lastFocusedId = v.getId();
            if (inDock) {
                title.setText(app.label);
                title.animate().alpha(1f).setDuration(200).start();
                animateGlow(app.color);
                fadeGlow(1f);
                scroll.smoothScrollTo(0, 0);
            } else {
                fadeGlow(0.35f);
                title.animate().alpha(0f).setDuration(200).start();
                scrollToRow(box);
            }
        });

        (inDock ? dockCards : gridCards).add(card);
        return box;
    }

    /** Explicit D-pad targets: one row per press, ends of rows and of the top bar don't wrap. */
    private void wireFocus() {
        int d = dockCards.size(), g = gridCards.size();
        for (int i = 0; i < pills.size(); i++) {
            View p = pills.get(i);
            p.setNextFocusLeftId(i == 0 ? p.getId() : pills.get(i - 1).getId());
            p.setNextFocusRightId(i == pills.size() - 1 ? p.getId() : pills.get(i + 1).getId());
            p.setNextFocusUpId(p.getId());
            p.setNextFocusDownId(d > 0 ? dockCards.get(Math.min(d - 1, d / 2)).getId() : p.getId());
        }
        int topId = pills.get(0).getId();
        for (int i = 0; i < d; i++) {
            View c = dockCards.get(i);
            c.setNextFocusUpId(topId);
            c.setNextFocusLeftId(i == 0 ? c.getId() : dockCards.get(i - 1).getId());
            c.setNextFocusRightId(i == d - 1 ? c.getId() : dockCards.get(i + 1).getId());
            c.setNextFocusDownId(g > 0 ? gridCards.get(Math.min(i, g - 1)).getId() : c.getId());
        }
        int lastRow = (g - 1) / cols;
        for (int j = 0; j < g; j++) {
            View c = gridCards.get(j);
            int r = j / cols, col = j % cols;
            c.setNextFocusUpId(r == 0
                    ? (d > 0 ? dockCards.get(Math.min(col, d - 1)).getId() : topId)
                    : gridCards.get(j - cols).getId());
            c.setNextFocusDownId(j + cols < g ? gridCards.get(j + cols).getId()
                    : r < lastRow ? gridCards.get(g - 1).getId() : c.getId());
            c.setNextFocusLeftId(col == 0 ? c.getId() : gridCards.get(j - 1).getId());
            c.setNextFocusRightId(col == cols - 1 || j == g - 1 ? c.getId() : gridCards.get(j + 1).getId());
        }
    }

    private void scrollToRow(View tileBox) {
        View row = (View) tileBox.getParent();
        int y = grid.getTop() + row.getTop();
        int screenH = getResources().getDisplayMetrics().heightPixels;
        // First grid row: slide the dock band up to the top edge; later rows centre on screen.
        View band = (View) dockRow.getParent();
        int target = grid.indexOfChild(row) == 0
                ? hero.getTop() + band.getTop() + dockRow.getTop() - dp(22)
                : y - (int) (screenH * 0.42f);
        int max = Math.max(0, content.getHeight() - scroll.getHeight());
        scroll.smoothScrollTo(0, Math.max(0, Math.min(target, max)));
    }

    // ---------------------------------------------------------------- Christmas settings
    private void showChristmasSettings() {
        if (christmasBar != null) { hideChristmasBar(true); return; }
        if (inputsPopup != null) inputsPopup.dismiss();
        closeCamera();
        scroll.scrollTo(0, 0);
        homeDock.setVisibility(View.INVISIBLE);
        christmasBar = new LinearLayout(this);
        christmasBar.setOrientation(LinearLayout.VERTICAL);
        christmasBar.setPadding(dp(9), dp(6), dp(9), dp(8));
        christmasBar.setClipChildren(false);
        christmasBar.setClipToPadding(false);
        GradientDrawable panelBg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xEE203B31, 0xF5101C19});
        panelBg.setCornerRadius(dp(15));
        panelBg.setStroke(dp(1), 0xB8E5C47E);
        christmasBar.setBackground(panelBg);
        TextView hint = text(11, "sans-serif-medium", 0xFFF2D698);
        hint.setText("ŚWIĘTA   •   Lewo / prawo: wybierz    OK: zmień    Wstecz: zamknij");
        hint.setSingleLine(true);
        hint.setEllipsize(android.text.TextUtils.TruncateAt.END);
        christmasBar.addView(hint, llp(-1, -2, dp(5), 0, dp(5), dp(5)));
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setClipChildren(false);
        row.setClipToPadding(false);
        christmasBar.addView(row, new LinearLayout.LayoutParams(-1, -2));
        christmasButtons.clear();
        for (int i = 0; i < 8; i++) {
            final int index = i;
            TextView control = text(11.5f, "sans-serif-medium", Color.WHITE);
            control.setId(View.generateViewId());
            control.setGravity(Gravity.CENTER);
            control.setPadding(dp(2), dp(3), dp(2), dp(3));
            control.setMaxLines(3);
            control.setFocusable(true);
            control.setClickable(true);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(51), 1f);
            lp.setMargins(dp(2),0,dp(2),0);
            row.addView(control,lp);
            christmasButtons.add(control);
            control.setOnFocusChangeListener((v, focused) -> refreshChristmasBar());
            control.setOnClickListener(v -> {
                if (index == 7) { hideChristmasBar(true); return; }
                switch (index) {
                    case 0: winterEnabled = !winterEnabled; break;
                    case 1: snowEnabled = !snowEnabled; break;
                    case 2: nightEnabled = !nightEnabled; break;
                    case 3: santaEnabled = !santaEnabled; break;
                    case 4: lightsEnabled = !lightsEnabled; break;
                    case 5: treeEnabled = !treeEnabled; break;
                    case 6: extraChristmas = !extraChristmas; break;
                }
                // Selecting an effect while the theme is off enables its live preview.
                if (index != 0 && !winterEnabled) winterEnabled = true;
                saveChristmasSettings();
                applyChristmas();
                updateClock();
                refreshChristmasBar();
            });
        }
        for (int i=0;i<christmasButtons.size();i++) {
            View button=christmasButtons.get(i);
            button.setNextFocusLeftId(christmasButtons.get(Math.max(0,i-1)).getId());
            button.setNextFocusRightId(christmasButtons.get(Math.min(christmasButtons.size()-1,i+1)).getId());
            button.setNextFocusUpId(button.getId());
            button.setNextFocusDownId(button.getId());
            button.setNextFocusForwardId(christmasButtons.get((i+1)%christmasButtons.size()).getId());
        }
        hero.addView(christmasBar,lp(-1,-2,Gravity.BOTTOM,dp(35),0,dp(35),dp(18)));
        refreshChristmasBar();
        christmasButtons.get(0).requestFocus();
    }

    private void refreshChristmasBar() {
        if (christmasBar == null || christmasButtons.size() != 8) return;
        String[] names={"Święta","Śnieg","Pora","Mikołaj","Lampki","Choinka","Magia świąt","Gotowe"};
        boolean[] active={winterEnabled,snowEnabled,nightEnabled,santaEnabled,lightsEnabled,treeEnabled,extraChristmas,true};
        for(int i=0;i<8;i++){
            TextView v=christmasButtons.get(i);
            String state=i==2?(nightEnabled?"NOC":"DZIEŃ"):i==7?"ZAMKNIJ":active[i]?"WŁ.":"WYŁ.";
            v.setText(names[i]+"\n"+state);
            v.setContentDescription(names[i]+": "+state);
            GradientDrawable bg=new GradientDrawable();
            bg.setCornerRadius(dp(9));
            bg.setColor(v.hasFocus()?0xFFF2D590:active[i]?0xD42F5C45:0xD4353E3A);
            bg.setStroke(dp(v.hasFocus()?2:1),v.hasFocus()?0xFFFFF3CE:0x548FA896);
            v.setBackground(bg);
            v.setTextColor(v.hasFocus()?0xFF182620:active[i]?0xFFFFF4D6:0xFFC5CCC8);
        }
    }

    private void hideChristmasBar(boolean restoreFocus) {
        if (christmasBar == null) return;
        LinearLayout old=christmasBar;
        christmasBar=null;
        christmasButtons.clear();
        hero.removeView(old);
        homeDock.setVisibility(View.VISIBLE);
        if(restoreFocus && christmasAnchor!=null) christmasAnchor.requestFocus();
    }

    private void saveChristmasSettings() {
        getPreferences(MODE_PRIVATE).edit()
            .putBoolean("winter_theme", winterEnabled)
            .putBoolean("christmas_snow", snowEnabled)
            .putBoolean("christmas_night", nightEnabled)
            .putBoolean("christmas_santa", santaEnabled)
            .putBoolean("christmas_lights", lightsEnabled)
            .putBoolean("christmas_tree", treeEnabled)
            .putBoolean("christmas_extra", extraChristmas).apply();
    }

    private void applyChristmas() {
        if (winterView == null) return;
        winterView.configure(snowEnabled, nightEnabled, santaEnabled, lightsEnabled, treeEnabled, extraChristmas);
        winterView.setVisibility(winterEnabled ? View.VISIBLE : View.GONE);
        winterView.setRunning(resumed && winterEnabled);
        if (winterEnabled) {
            handler.removeCallbacks(rotateWallpaper);
            wallBack.animate().cancel();
            wallFront.animate().cancel();
            wallBack.setImageDrawable(null);
            wallFront.setImageDrawable(null);
            wallIndex = -1;
        } else if (resumed) {
            if (wallIndex < 0 || SystemClock.elapsedRealtime() - wallChangedAt >= WALLPAPER_INTERVAL_MS) nextWallpaper();
            else scheduleWallpaper(WALLPAPER_INTERVAL_MS - (SystemClock.elapsedRealtime() - wallChangedAt));
        }
    }

    // ---------------------------------------------------------------- local shortcuts and camera
    private App actionApp(String label, int color, Runnable action) {
        App a = new App();
        a.pkg = "local:" + label;
        a.label = label;
        a.color = color;
        a.action = action;
        return a;
    }

    private void openMoonlight() {
        closeCamera();
        final String pkg = "com.limelight";
        PackageManager pm = getPackageManager();
        Intent app = pm.getLeanbackLaunchIntentForPackage(pkg);
        if (app == null) app = pm.getLaunchIntentForPackage(pkg);
        if (app != null && launch(app)) return;
        new AlertDialog.Builder(this)
            .setTitle("PC • Moonlight")
            .setMessage("Nie udało się otworzyć Moonlight. Sprawdź, czy aplikacja jest zainstalowana na telewizorze.")
            .setNegativeButton("Zamknij", null)
            .setPositiveButton("Sklep Play", (d,w) -> {
                if (!launch(new Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id="+pkg))))
                    Toast.makeText(this, "Otwórz Sklep Play i wyszukaj Moonlight.", Toast.LENGTH_LONG).show();
            }).show();
    }

    private void openStockHome() {
        closeCamera();
        Intent stock = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                .setComponent(new ComponentName(STOCK_PACKAGE, STOCK_ACTIVITY))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        if (!launch(stock)) {
            Toast.makeText(this, "Nie można otworzyć Google TV.", Toast.LENGTH_LONG).show();
            launch(new Intent(Settings.ACTION_HOME_SETTINGS));
        }
    }

    private EditText cameraField(String hint, String initial, int inputType) {
        EditText field=new EditText(this);
        field.setSingleLine(true);
        field.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        field.setInputType(inputType);
        field.setHint(hint);
        field.setText(initial);
        field.setSelectAllOnFocus(true);
        return field;
    }

    private void addCameraPair(LinearLayout form, EditText left, float lw, EditText right, float rw) {
        LinearLayout row=new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.addView(left,new LinearLayout.LayoutParams(0,-2,lw));
        row.addView(right,new LinearLayout.LayoutParams(0,-2,rw));
        form.addView(row,new LinearLayout.LayoutParams(-1,-2));
    }

    private void configureCamera() {
        closeCamera();
        String saved=getPreferences(MODE_PRIVATE).getString("camera_rtsp","");
        Uri previous=Uri.parse(saved);
        String user="admin", password="", host="", port="554", channel="1";
        boolean hd=false;
        if ("rtsp".equalsIgnoreCase(previous.getScheme()) && "/cam/realmonitor".equals(previous.getPath())) {
            host=previous.getHost()==null?"":previous.getHost();
            if(previous.getPort()>0) port=String.valueOf(previous.getPort());
            String credentials=previous.getUserInfo();
            if(credentials!=null){
                int separator=credentials.indexOf(':');
                if(separator>=0){user=credentials.substring(0,separator);password=credentials.substring(separator+1);}
                else user=credentials;
            }
            String savedChannel=previous.getQueryParameter("channel");
            if(savedChannel!=null)channel=savedChannel;
            hd="0".equals(previous.getQueryParameter("subtype"));
        }
        final int textType=android.text.InputType.TYPE_CLASS_TEXT;
        final int numberType=android.text.InputType.TYPE_CLASS_NUMBER;
        EditText ip=cameraField("IP kamery, np. 192.168.0.120",host,textType|android.text.InputType.TYPE_TEXT_VARIATION_URI);
        EditText portField=cameraField("Port",port,numberType);
        EditText login=cameraField("Użytkownik",user,textType);
        EditText pass=cameraField("Hasło urządzenia / Safety Code",password,textType|android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        EditText channelField=cameraField("Kanał (1 lub 2)",channel,numberType);
        android.widget.CheckBox quality=new android.widget.CheckBox(this);
        quality.setText("HD (większe obciążenie)");
        quality.setTextSize(12);
        quality.setChecked(hd);
        LinearLayout form=new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(18),0,dp(18),dp(4));
        TextView guide=text(12,"sans-serif",0xFFDCE4E7);
        guide.setText("IP sprawdź w Imou Life lub routerze. Wpisz lokalne hasło kamery, nie hasło do konta. Możesz użyć klawiatury pilota Google TV na telefonie.");
        form.addView(guide,llp(-1,-2,0,0,0,dp(4)));
        addCameraPair(form,ip,3f,portField,1f);
        addCameraPair(form,login,1f,pass,2.4f);
        LinearLayout third=new LinearLayout(this);
        third.setGravity(Gravity.CENTER_VERTICAL);
        third.addView(channelField,new LinearLayout.LayoutParams(0,-2,1f));
        third.addView(quality,new LinearLayout.LayoutParams(0,-2,2f));
        form.addView(third,new LinearLayout.LayoutParams(-1,-2));
        android.widget.ScrollView scroller=new android.widget.ScrollView(this);
        scroller.addView(form);
        AlertDialog dialog=new AlertDialog.Builder(this)
            .setTitle("Kamera Imou • szybka konfiguracja")
            .setView(scroller)
            .setNegativeButton("Anuluj",null)
            .setNeutralButton("Pełny RTSP",(d,w)->configureCameraUrl())
            .setPositiveButton("Połącz",null).create();
        dialog.setOnShowListener(d->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            String address=ip.getText().toString().trim();
            if(!address.matches("[a-zA-Z0-9.-]+") || address.startsWith(".") || address.endsWith(".")){
                ip.setError("Podaj IP lub nazwę kamery w sieci lokalnej");return;
            }
            int portNum, channelNum;
            try{portNum=Integer.parseInt(portField.getText().toString());if(portNum<1||portNum>65535)throw new NumberFormatException();}
            catch(NumberFormatException e){portField.setError("Port od 1 do 65535");return;}
            try{channelNum=Integer.parseInt(channelField.getText().toString());if(channelNum<1||channelNum>64)throw new NumberFormatException();}
            catch(NumberFormatException e){channelField.setError("Podaj poprawny numer kanału");return;}
            String u=login.getText().toString().trim(), pw=pass.getText().toString();
            if(u.isEmpty()){login.setError("Podaj użytkownika");return;}
            if(pw.isEmpty()){pass.setError("Podaj hasło urządzenia");return;}
            String rtsp="rtsp://"+Uri.encode(u)+":"+Uri.encode(pw)+"@"+address+":"+portNum+
                    "/cam/realmonitor?channel="+channelNum+"&subtype="+(quality.isChecked()?0:1);
            getPreferences(MODE_PRIVATE).edit().putString("camera_rtsp",rtsp).apply();
            dialog.dismiss();
            showCamera(rtsp);
        }));
        dialog.show();
        if(dialog.getWindow()!=null)dialog.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE|android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        ip.requestFocus();
    }

    private void configureCameraUrl() {
        closeCamera();
        EditText url = new EditText(this);
        url.setSingleLine(true);
        url.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        url.setHint("rtsp://...");
        url.setText(getPreferences(MODE_PRIVATE).getString("camera_rtsp", ""));
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Kamera Imou")
                .setMessage("Wpisz lokalny adres RTSP (H.264 lub H.265). Adres jest zapisywany tylko na tym telewizorze. Przytrzymaj OK na kafelku Kamery, aby go zmienić.")
                .setView(url)
                .setNegativeButton("Anuluj", null)
                .setNeutralButton("Usuń adres", (d, w) -> getPreferences(MODE_PRIVATE).edit().remove("camera_rtsp").apply())
                .setPositiveButton("Zapisz i pokaż", null)
                .create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String address = url.getText().toString().trim();
            Uri uri = Uri.parse(address);
            if (!"rtsp".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null) {
                url.setError("Wprowadź poprawny adres RTSP");
                return;
            }
            getPreferences(MODE_PRIVATE).edit().putString("camera_rtsp", address).apply();
            dialog.dismiss();
            showCamera(address);
        }));
        dialog.show();
    }

    private void toggleCamera() {
        if (cameraPanel != null) { closeCamera(); return; }
        String address = getPreferences(MODE_PRIVATE).getString("camera_rtsp", "");
        if (address.isEmpty()) configureCamera();
        else showCamera(address);
    }

    private TextView cameraControl(String label, Runnable action) {
        TextView v=text(10.5f,"sans-serif-medium",Color.WHITE);
        v.setText(label);
        v.setGravity(Gravity.CENTER);
        v.setId(View.generateViewId());
        v.setFocusable(true);
        v.setClickable(true);
        v.setMaxLines(2);
        v.setOnClickListener(w->action.run());
        v.setOnFocusChangeListener((w,focused)->{styleCameraControl(v,focused);if(focused){cameraLastControl=v.getId();scheduleCameraChrome();}});
        styleCameraControl(v,false);
        return v;
    }

    private void styleCameraControl(TextView v,boolean focused) {
        GradientDrawable bg=new GradientDrawable();
        bg.setColor(focused?0xFFF2D590:0xFF263B49);
        bg.setCornerRadius(dp(6));
        bg.setStroke(dp(1),focused?0xFFFFF3CE:0xFF415464);
        v.setBackground(bg);
        v.setTextColor(focused?0xFF182620:Color.WHITE);
    }

    private void switchCameraVariant(String address,String parameter,String value,int focusIndex) {
        Uri old=Uri.parse(address);
        if(!"/cam/realmonitor".equals(old.getPath())) {
            Toast.makeText(this,"Zmiana kanału lub jakości jest dostępna dla standardowego adresu Imou.",Toast.LENGTH_SHORT).show();
            return;
        }
        Uri.Builder builder=old.buildUpon().clearQuery();
        for(String key:old.getQueryParameterNames()) {
            if(!key.equals(parameter)) for(String item:old.getQueryParameters(key)) builder.appendQueryParameter(key,item);
        }
        builder.appendQueryParameter(parameter,value);
        String updated=builder.build().toString();
        getPreferences(MODE_PRIVATE).edit().putString("camera_rtsp",updated).apply();
        showCamera(updated,focusIndex);
    }

    private void showCamera(String address) { showCamera(address,0); }

    private void showCamera(String address,int focusIndex) {
        closeCamera();
        final int generation=++cameraGeneration;
        final Uri uri=Uri.parse(address);
        cameraSoftware=getPreferences(MODE_PRIVATE).getBoolean("camera_software",false);
        cameraSound=getPreferences(MODE_PRIVATE).getBoolean("camera_sound",false);
        cameraVideoOutput=false;
        cameraSize=Math.max(0,Math.min(2,getPreferences(MODE_PRIVATE).getInt("camera_size",0)));
        cameraChrome.clear();cameraChromeHidden=false;cameraRevealKey=KeyEvent.KEYCODE_UNKNOWN;cameraLastControl=View.NO_ID;
        int width=cameraWindowWidth();
        cameraPanel=new FrameLayout(this);
        cameraPanel.setFocusable(false);
        cameraPanel.setPadding(dp(6),dp(6),dp(6),dp(6));
        GradientDrawable panel=new GradientDrawable();
        panel.setColor(0xF5111720);panel.setCornerRadius(dp(9));panel.setStroke(dp(1),0x99758691);
        cameraPanel.setBackground(panel);
        LinearLayout stack=new LinearLayout(this);
        cameraStack=stack;
        stack.setOrientation(LinearLayout.VERTICAL);
        cameraPanel.addView(stack,new FrameLayout.LayoutParams(-1,-2));
        String channel=uri.getQueryParameter("channel");
        if(channel==null)channel="1";
        final String selectedChannel=channel;
        final boolean hd="0".equals(uri.getQueryParameter("subtype"));
        TextView heading=text(11.5f,"sans-serif-medium",0xFFFFE6A8);
        heading.setText("IMOU   •   Obiektyw "+selectedChannel+"   •   "+(hd?"HD":"SD"));
        heading.setGravity(Gravity.CENTER_VERTICAL);
        stack.addView(heading,new LinearLayout.LayoutParams(-1,dp(22)));
        cameraChrome.add(heading);

        FrameLayout picture=new FrameLayout(this);
        cameraPicture=picture;
        picture.setBackgroundColor(Color.BLACK);
        stack.addView(picture,new LinearLayout.LayoutParams(-1,(width-dp(12))*9/16));
        VLCVideoLayout video=new VLCVideoLayout(this);
        video.setFocusable(false);
        video.setFocusableInTouchMode(false);
        cameraLayout=video;
        picture.addView(video,new FrameLayout.LayoutParams(-1,-1,Gravity.CENTER));
        cameraMessage=text(12,"sans-serif-medium",Color.WHITE);
        cameraMessage.setGravity(Gravity.CENTER);
        cameraMessage.setPadding(dp(8),dp(4),dp(8),dp(4));
        cameraMessage.setBackgroundColor(0xE0111720);
        cameraMessage.setText("Sprawdzam połączenie z kamerą…");
        picture.addView(cameraMessage,new FrameLayout.LayoutParams(-1,-1));
        cameraStatus=text(10,"sans-serif",0xFFDCE4E7);
        cameraStatus.setGravity(Gravity.CENTER_VERTICAL);
        cameraStatus.setMaxLines(2);
        cameraStatus.setText("TCP: sprawdzanie • RTSP/TCP");
        stack.addView(cameraStatus,new LinearLayout.LayoutParams(-1,dp(29)));
        cameraActionStatus=text(10,"sans-serif",0xFFF2D698);
        cameraActionStatus.setText("Sterowanie lokalne • obiektyw ruchomy 1");
        cameraActionStatus.setGravity(Gravity.CENTER_VERTICAL);
        cameraActionStatus.setMaxLines(2);
        stack.addView(cameraActionStatus,new LinearLayout.LayoutParams(-1,dp(24)));
        cameraChrome.add(cameraStatus);cameraChrome.add(cameraActionStatus);
        LinearLayout controls=new LinearLayout(this);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        stack.addView(controls,new LinearLayout.LayoutParams(-1,-2));

        TextView lens=cameraControl("Obiektyw\n"+selectedChannel,
            ()->switchCameraVariant(address,"channel","2".equals(selectedChannel)?"1":"2",0));
        TextView quality=cameraControl(hd?"Jakość\nHD":"Jakość\nSD",
            ()->switchCameraVariant(address,"subtype",hd?"1":"0",1));
        TextView decoder=cameraControl(cameraSoftware?"Dekoder\nSW":"Dekoder\nHW",()->{
            getPreferences(MODE_PRIVATE).edit().putBoolean("camera_software",!cameraSoftware).apply();
            showCamera(address,2);
        });
        TextView sound=cameraControl(cameraSound?"Dźwięk\nWŁ.":"Dźwięk\nWYŁ.",()->{
            cameraSound=!cameraSound;
            getPreferences(MODE_PRIVATE).edit().putBoolean("camera_sound",cameraSound).apply();
            if(cameraPlayer!=null)cameraPlayer.setVolume(cameraSound?100:0);
            View focused=getCurrentFocus();
            if(focused instanceof TextView)((TextView)focused).setText(cameraSound?"Dźwięk\nWŁ.":"Dźwięk\nWYŁ.");
        });
        cameraSizeControl=cameraControl("Powiększ",()->{
            cameraSize=(cameraSize+1)%3;
            getPreferences(MODE_PRIVATE).edit().putInt("camera_size",cameraSize).apply();
            resizeCamera();
        });
        TextView exit=cameraControl("Zamknij\n×",()->closeCamera());
        TextView[] buttons={lens,quality,decoder,sound,cameraSizeControl,exit};
        LinearLayout second=new LinearLayout(this);
        second.setOrientation(LinearLayout.HORIZONTAL);
        stack.addView(second,new LinearLayout.LayoutParams(-1,-2));
        cameraChrome.add(controls);cameraChrome.add(second);
        TextView[] ptzButtons={
            cameraControl("◀\nLewo",()->cameraMove(address,-.45f,0)),
            cameraControl("▶\nPrawo",()->cameraMove(address,.45f,0)),
            cameraControl("▲\nGóra",()->cameraMove(address,0,.4f)),
            cameraControl("▼\nDół",()->cameraMove(address,0,-.4f)),
            cameraControl("Syrena",()->sirenDialog(address)),
            cameraControl("Reflektor",()->lightDialog(address))
        };
        addCameraControlRow(controls,buttons);
        addCameraControlRow(second,ptzButtons);
        for(int i=0;i<buttons.length;i++){
            buttons[i].setNextFocusUpId(buttons[i].getId());
            buttons[i].setNextFocusDownId(ptzButtons[i].getId());
            ptzButtons[i].setNextFocusUpId(buttons[i].getId());
            ptzButtons[i].setNextFocusDownId(ptzButtons[i].getId());
        }
        hero.addView(cameraPanel,lp(width,-2,Gravity.TOP|Gravity.END,0,dp(76),dp(48),0));
        cameraPanel.bringToFront();
        resizeCamera();
        buttons[Math.max(0,Math.min(focusIndex,buttons.length-1))].requestFocus();

        final String host=uri.getHost();
        final int port=uri.getPort()>0?uri.getPort():554;
        if(host==null) { cameraMessage.setText("Niepoprawny adres kamery."); return; }
        // Check the configured camera only, without credentials or network scanning.
        new Thread(()->{
            boolean connected=false;
            try(Socket socket=new Socket()){
                socket.connect(new InetSocketAddress(host,port),3500);connected=true;
            }catch(java.io.IOException | RuntimeException ignored){}
            final boolean ok=connected;
            runOnUiThread(()->{
                if(generation!=cameraGeneration||cameraPanel==null||!resumed)return;
                cameraStatus.setText(ok?"TCP: OK • RTSP/TCP":"TCP: brak połączenia");
                if(!ok){
                    cameraMessage.setText("TV nie łączy się z portem kamery. Sprawdź Wi-Fi, podsieci i port 554.");
                    return;
                }
                startVlc(address,generation);
            });
        },"camera-port-test").start();
    }

    private void addCameraControlRow(LinearLayout row,TextView[] buttons){
        for(int i=0;i<buttons.length;i++){
            TextView v=buttons[i];
            LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(0,dp(35),1f);
            params.setMargins(dp(1),dp(2),dp(1),0);
            row.addView(v,params);
            v.setNextFocusLeftId(buttons[Math.max(0,i-1)].getId());
            v.setNextFocusRightId(buttons[Math.min(buttons.length-1,i+1)].getId());
        }
    }

    private int cameraWindowWidth(){
        int width=getResources().getDisplayMetrics().widthPixels;
        int height=getResources().getDisplayMetrics().heightPixels;
        if(cameraSize==2)return width;
        if(cameraSize==1)return Math.max(width*36/100,Math.min(width*61/100,(height-dp(214))*16/9));
        return Math.min(dp(370),width*36/100);
    }

    private void resizeCamera(){
        if(cameraPanel==null||cameraPicture==null)return;
        boolean full=cameraSize==2;
        int width=cameraWindowWidth();
        cameraPanel.setLayoutParams(lp(full?-1:width,full?-1:-2,
            full?Gravity.FILL:Gravity.TOP|Gravity.END,0,full?0:dp(cameraSize==1?57:76),full?0:dp(32),0));
        cameraStack.setLayoutParams(new FrameLayout.LayoutParams(-1,full?-1:-2));
        cameraPicture.setLayoutParams(new LinearLayout.LayoutParams(-1,full?0:Math.max(dp(90),(width-dp(12))*9/16),full?1f:0f));
        cameraSizeControl.setText(cameraSize==0?"Powiększ":cameraSize==1?"Pełny\nekran":"Zmniejsz");
        // Preserve the attached video surface/player while resizing. Do not reconnect.
        cameraPanel.setPadding(full?0:dp(6),full?0:dp(6),full?0:dp(6),full?0:dp(6));
        GradientDrawable bg=new GradientDrawable();
        bg.setColor(full?Color.BLACK:0xF5111720);
        bg.setCornerRadius(full?0:dp(9));
        if(!full)bg.setStroke(dp(1),0x99758691);
        cameraPanel.setBackground(bg);
        setCameraChrome(true);
        cameraPanel.requestLayout();
        winterView.setRunning(resumed&&winterEnabled&&!full);
    }

    private void hideCameraChromeIfIdle(){
        if(cameraSize==2&&cameraVideoOutput&&!cameraCommandBusy&&cameraPanel!=null&&hasWindowFocus())setCameraChrome(false);
    }

    private void scheduleCameraChrome(){
        handler.removeCallbacks(cameraHideChrome);
        if(cameraPanel!=null&&cameraSize==2&&cameraVideoOutput&&!cameraCommandBusy&&!cameraChromeHidden)
            handler.postDelayed(cameraHideChrome,5500);
    }

    private void setCameraChrome(boolean show){
        if(cameraPanel==null)return;
        handler.removeCallbacks(cameraHideChrome);
        if(!show&&cameraSize!=2)return;
        cameraChromeHidden=!show;
        if(!show){
            View current=getCurrentFocus();
            if(current!=null&&cameraPanel.hasFocus())cameraLastControl=current.getId();
            cameraPanel.setFocusableInTouchMode(true);
            cameraPanel.requestFocus();
            for(View view:cameraChrome)view.setVisibility(View.GONE);
        }else{
            for(View view:cameraChrome)view.setVisibility(View.VISIBLE);
            if(cameraPanel.isFocused()){
                View target=cameraPanel.findViewById(cameraLastControl);
                if(target==null)target=cameraSizeControl;
                if(target!=null)target.requestFocus();
            }
            cameraPanel.setFocusable(false);
            cameraPanel.setFocusableInTouchMode(false);
            scheduleCameraChrome();
        }
        cameraPanel.requestLayout();
    }

    private interface CameraOperation { String execute(ImouLocalControls control)throws Exception; }
    private void cameraCommand(String address,CameraOperation action){
        if(cameraCommandBusy){
            Toast.makeText(this,"Trwa poprzednie polecenie kamery.",Toast.LENGTH_SHORT).show();return;
        }
        if(cameraPanel==null||cameraCommands.isShutdown())return;
        cameraCommandBusy=true;
        handler.removeCallbacks(cameraHideChrome);
        final int generation=cameraGeneration;
        cameraActionStatus.setText("Wysyłam polecenie ONVIF…");
        cameraCommands.execute(()->{
            String result;
            try{
                String authority=Uri.parse(address).getEncodedAuthority();
                if(localControl==null||!java.util.Objects.equals(localAuthority,authority)){
                    localControl=new ImouLocalControls(address);localAuthority=authority;
                }
                result=action.execute(localControl);
            }catch(java.net.SocketTimeoutException e){
                result="ONVIF: brak odpowiedzi kamery.";
            }catch(Exception e){
                result="ONVIF: polecenie niedostępne lub odrzucone. Sprawdź obsługę i logowanie.";
            }
            final String feedback=result;
            runOnUiThread(()->{
                cameraCommandBusy=false;
                if(generation!=cameraGeneration||cameraPanel==null)return;
                cameraActionStatus.setText(feedback);
                Toast.makeText(this,feedback,Toast.LENGTH_LONG).show();
                scheduleCameraChrome();
            });
        });
    }

    private void cameraMove(String address,float x,float y){
        cameraCommand(address,c->{c.move(x,y);return "Wysłano krótki ruch obiektywu 1 (ONVIF).";});
    }
    private void sirenDialog(String address){
        new AlertDialog.Builder(this).setTitle("Syrena Imou")
          .setMessage("Głośny alarm. Sterowanie zadziała tylko, jeśli kamera udostępnia lokalne komendy syreny. Test trwa około 3 sekund, po czym aplikacja wyśle STOP.")
          .setNegativeButton("Anuluj",null)
          .setNeutralButton("Wyłącz",(d,w)->cameraCommand(address,c->c.siren(false)?
              "Syrena: wysłano WYŁ.":"Syrena: brak lokalnej obsługi. Użyj Imou Life."))
          .setPositiveButton("Włącz na 3 s",(d,w)->cameraCommand(address,c->{
              if(!c.siren(true))return "Syrena: brak lokalnej obsługi. Użyj Imou Life.";
              boolean stopped=false;
              try{Thread.sleep(3000);}finally{try{stopped=c.siren(false);}catch(Exception ignored){}}
              return stopped?"Syrena: wysłano test i STOP.":"Nie potwierdzono STOP — wyłącz syrenę w Imou Life.";
          })).show();
    }
    private void lightDialog(String address){
        new AlertDialog.Builder(this).setTitle("Biały reflektor Imou")
          .setMessage("Aplikacja sprawdzi, czy kamera udostępnia lokalne komendy reflektora. Nie zmienia ustawień noktowizji ani innych alarmów.")
          .setNegativeButton("Anuluj",null)
          .setNeutralButton("Wyłącz",(d,w)->cameraCommand(address,c->c.switchLight(false)?
            "Reflektor: wysłano WYŁ.":"Reflektor: brak lokalnej obsługi. Użyj Imou Life."))
          .setPositiveButton("Włącz",(d,w)->cameraCommand(address,c->c.switchLight(true)?
            "Reflektor: wysłano WŁ.":"Reflektor: brak lokalnej obsługi. Użyj Imou Life.")).show();
    }

    private void startVlc(String address,int generation) {
        try {
            ArrayList<String> options=new ArrayList<>(Arrays.asList("--rtsp-tcp","--network-caching=900","--no-video-title-show","--quiet"));
            cameraEngine=new LibVLC(this,options);
            MediaPlayer player=new MediaPlayer(cameraEngine);
            cameraPlayer=player;
            player.attachViews(cameraLayout,null,false,true);
            Media media=new Media(cameraEngine,Uri.parse(address));
            try {
                media.setHWDecoderEnabled(!cameraSoftware,false);
                media.addOption(":rtsp-tcp");
                media.addOption(":network-caching=900");
                player.setMedia(media);
            } finally { media.release(); }
            player.setEventListener(event->{
                final int type=event.type;
                final int voutCount=type==MediaPlayer.Event.Vout?event.getVoutCount():0;
                runOnUiThread(()->{
                    if(generation!=cameraGeneration||cameraPlayer!=player||cameraPanel==null)return;
                    switch(type){
                        case MediaPlayer.Event.Opening:
                            cameraMessage.setVisibility(View.VISIBLE);
                            cameraMessage.setText("TCP działa. Otwieram RTSP…");
                            break;
                        case MediaPlayer.Event.Playing:
                            player.setVolume(cameraSound?100:0);
                            updateCameraDiagnostics(player);
                            if(!cameraVideoOutput){cameraMessage.setVisibility(View.VISIBLE);cameraMessage.setText("Strumień odtwarzany. Czekam na wideo…");}
                            break;
                        case MediaPlayer.Event.Vout:
                            cameraVideoOutput=voutCount>0;
                            updateCameraDiagnostics(player);
                            if(cameraVideoOutput){cameraMessage.setVisibility(View.GONE);scheduleCameraChrome();}
                            else setCameraChrome(true);
                            break;
                        case MediaPlayer.Event.ESAdded:
                        case MediaPlayer.Event.ESSelected:
                            updateCameraDiagnostics(player);
                            break;
                        case MediaPlayer.Event.EncounteredError:
                            cameraVideoOutput=false;
                            cameraMessage.setVisibility(View.VISIBLE);
                            cameraMessage.setText("TCP działa, ale odtwarzacz zgłosił błąd RTSP. Sprawdź kanał, hasło lub dekoder.");
                            cameraStatus.setText("TCP: OK • RTSP/VLC: błąd");
                            setCameraChrome(true);
                            break;
                        case MediaPlayer.Event.EndReached:
                            cameraMessage.setVisibility(View.VISIBLE);
                            cameraMessage.setText("Strumień zakończony. Zamknij i ponownie otwórz Kamery.");
                            cameraVideoOutput=false;setCameraChrome(true);
                            break;
                    }
                });
            });
            cameraMessage.setText("TCP działa. Łączenie przez LibVLC…");
            player.play();
            player.setVolume(cameraSound?100:0);
            handler.postDelayed(()->{
                if(generation!=cameraGeneration||cameraPlayer!=player||cameraVideoOutput||cameraPanel==null)return;
                updateCameraDiagnostics(player);
                cameraMessage.setVisibility(View.VISIBLE);
                if(player.getVideoTracksCount()>0)cameraMessage.setText("Wykryto wideo, lecz brak wyjścia obrazu. Spróbuj zmienić HW/SW lub HD/SD.");
                else cameraMessage.setText("Brak wykrytej ścieżki wideo. Spróbuj drugiego obiektywu lub SD.");
            },14000);
        } catch(RuntimeException | LinkageError failure) {
            cameraMessage.setVisibility(View.VISIBLE);
            cameraMessage.setText("Nie udało się uruchomić LibVLC na tym urządzeniu.");
            cameraStatus.setText("TCP: OK • silnik VLC: błąd");
            releaseCameraPlayer();
        }
    }

    private void updateCameraDiagnostics(MediaPlayer player) {
        int videos=player.getVideoTracksCount(), audios=player.getAudioTracksCount();
        cameraStatus.setText("TCP: OK • Wideo: "+Math.max(0,videos)+" • Audio: "+Math.max(0,audios)
            +"\n"+(cameraVideoOutput?"Wyjście obrazu aktywne":"Brak wyjścia wideo")+" • "+(cameraSoftware?"SW":"HW"));
    }

    private void releaseCameraPlayer() {
        MediaPlayer player=cameraPlayer;
        LibVLC engine=cameraEngine;
        cameraPlayer=null;cameraEngine=null;cameraLayout=null;
        if(player!=null){
            try{player.setEventListener(null);player.detachViews();}catch(RuntimeException ignored){}
        }
        if(player!=null||engine!=null)new Thread(()->{
            if(player!=null){try{player.stop();}catch(RuntimeException ignored){}try{player.release();}catch(RuntimeException ignored){}}
            if(engine!=null)try{engine.release();}catch(RuntimeException ignored){}
        },"camera-release").start();
    }

    private void closeCamera() {
        ++cameraGeneration;
        handler.removeCallbacks(cameraHideChrome);
        cameraChromeHidden=false;cameraRevealKey=KeyEvent.KEYCODE_UNKNOWN;
        releaseCameraPlayer();
        if(cameraPanel!=null){
            boolean hadFocus=cameraPanel.hasFocus();
            hero.removeView(cameraPanel);
            cameraPanel=null;
            if(hadFocus&&cameraAnchor!=null&&resumed)cameraAnchor.requestFocus();
        }
        cameraMessage=null;cameraStatus=null;cameraActionStatus=null;
        cameraStack=null;cameraPicture=null;cameraSizeControl=null;cameraChrome.clear();
        cameraVideoOutput=false;
        if(winterView!=null)winterView.setRunning(resumed&&winterEnabled);
    }

    // ---------------------------------------------------------------- inputs

    private void showInputs(View anchor) {
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(8), dp(8), dp(8), dp(8));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(16));
        bg.setColor(0xF02A2A2E);
        bg.setStroke(dp(1), 0x26FFFFFF);
        list.setBackground(bg);

        PopupWindow pw = new PopupWindow(list, dp(200), -2, true);
        List<TextView> rows = new ArrayList<>();

        TvInputManager tim = (TvInputManager) getSystemService(TV_INPUT_SERVICE);
        List<TvInputInfo> inputs = new ArrayList<>();
        if (tim != null) for (TvInputInfo t : tim.getTvInputList()) {
            if (t.isPassthroughInput() && !t.isHidden(this)) inputs.add(t);
        }
        Collections.sort(inputs, (x, y) -> inputLabel(x).compareToIgnoreCase(inputLabel(y)));
        for (TvInputInfo t : inputs) {
            rows.add(inputRow(inputLabel(t), () -> {
                Intent i = new Intent(Intent.ACTION_VIEW, TvContract.buildChannelUriForPassthroughInput(t.getId()));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                if (!launch(i)) openPackage(inputPickerPkg);
            }));
        }
        if (isInstalled(liveTvPkg)) rows.add(inputRow("Live TV", () -> openPackage(liveTvPkg)));
        if (inputs.isEmpty() && isInstalled(inputPickerPkg)) rows.add(inputRow("All sources…", () -> openPackage(inputPickerPkg)));

        if (rows.isEmpty()) rows.add(inputRow("Settings", () -> launch(new Intent(Settings.ACTION_SETTINGS))));
        for (TextView r : rows) {
            r.setOnClickListener(v -> { pw.dismiss(); ((Runnable) v.getTag()).run(); });
            list.addView(r, new LinearLayout.LayoutParams(-1, dp(36)));
        }
        for (int i = 0; i < rows.size(); i++) {
            TextView r = rows.get(i);
            r.setNextFocusUpId(rows.get(Math.max(0, i - 1)).getId());
            r.setNextFocusDownId(rows.get(Math.min(rows.size() - 1, i + 1)).getId());
            r.setNextFocusLeftId(r.getId());
            r.setNextFocusRightId(r.getId());
        }
        pw.setOutsideTouchable(true);
        pw.setElevation(dp(16));
        pw.setOnDismissListener(() -> { inputsPopup = null; anchor.requestFocus(); });
        inputsPopup = pw;
        pw.showAsDropDown(anchor, 0, dp(8), Gravity.START);
        rows.get(0).requestFocus();
    }

    private String inputLabel(TvInputInfo t) {
        CharSequence c = t.loadCustomLabel(this);
        if (c == null || c.length() == 0) c = t.loadLabel(this);
        return String.valueOf(c);
    }

    private TextView inputRow(String label, Runnable action) {
        TextView r = text(13, "sans-serif", Color.WHITE);
        r.setText(label);
        r.setTag(action);
        r.setId(View.generateViewId());
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(14), 0, dp(14), 0);
        r.setFocusable(true);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(10));
        bg.setColor(Color.TRANSPARENT);
        r.setBackground(bg);
        r.setOnFocusChangeListener((v, has) -> {
            bg.setColor(has ? 0xF2FFFFFF : Color.TRANSPARENT);
            r.setTextColor(has ? 0xFF111111 : Color.WHITE);
        });
        return r;
    }

    // ---------------------------------------------------------------- status

    private void updateClock() {
        Calendar now = Calendar.getInstance();
        int h = now.get(Calendar.HOUR_OF_DAY);
        greeting.setText(winterEnabled ? "WESOŁYCH ŚWIĄT!" : h < 5 ? "DOBREJ NOCY" : h < 17 ? "DZIEŃ DOBRY" : "DOBRY WIECZÓR");
        boolean is24 = android.text.format.DateFormat.is24HourFormat(this);
        clock.setText(new SimpleDateFormat(is24 ? "H:mm" : "h:mm", Locale.getDefault()).format(now.getTime()));
        ampm.setText(is24 ? "" : (h < 12 ? "AM" : "PM"));
        date.setText(new SimpleDateFormat("EEEE  d MMMM", Locale.getDefault()).format(now.getTime()).toUpperCase(Locale.getDefault()));
    }

    private void updateWifi() {
        String name = "Offline";
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            NetworkCapabilities caps = cm == null ? null : cm.getNetworkCapabilities(cm.getActiveNetwork());
            if (caps != null) {
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) name = "Wi-Fi";
                else if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) name = "LAN";
                else name = "Sieć";
            }
        } catch (SecurityException ignored) { }
        wifiPill.setText("◉  " + name);
    }

    // ---------------------------------------------------------------- glow

    private void setGlow(int color) {
        glowColor = color;
        GradientDrawable g = new GradientDrawable();
        g.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        g.setGradientCenter(0.5f, 0.78f);
        g.setGradientRadius(getResources().getDisplayMetrics().widthPixels * 0.62f);
        g.setColors(new int[]{withAlpha(color, 0.5f), withAlpha(color, 0.14f), Color.TRANSPARENT});
        glow.setBackground(g);
    }

    private void animateGlow(int to) {
        if (glowAnim != null) glowAnim.cancel();
        glowAnim = ValueAnimator.ofObject(new ArgbEvaluator(), glowColor, to);
        glowAnim.setDuration(450);
        glowAnim.addUpdateListener(a -> setGlow((int) a.getAnimatedValue()));
        glowAnim.start();
    }

    private void fadeGlow(float alpha) {
        glow.animate().alpha(alpha).setDuration(300).start();
        // The grid sits over the photo's busiest middle part, so dim it while browsing apps.
        gridShade.animate().alpha(alpha < 1f ? 1f : 0f).setDuration(300).start();
    }

    // ---------------------------------------------------------------- wallpaper

    private ImageView wallpaperLayer() {
        ImageView v = new ImageView(this);
        v.setScaleType(ImageView.ScaleType.CENTER_CROP);
        return v;
    }

    /** Decode the next photo off the main thread, then crossfade it in over the current one. */
    private void nextWallpaper() {
        handler.removeCallbacks(rotateWallpaper);
        if (!resumed || winterEnabled || wallpapers.length == 0) return;
        if (wallIndex < 0) wallIndex = getPreferences(MODE_PRIVATE).getInt("wallpaper", -1);
        wallIndex = (wallIndex + 1) % wallpapers.length;
        getPreferences(MODE_PRIVATE).edit().putInt("wallpaper", wallIndex).apply();
        wallChangedAt = SystemClock.elapsedRealtime();
        String name = "wallpapers/" + wallpapers[wallIndex];
        new Thread(() -> {
            Bitmap bm = null;
            try (java.io.InputStream in = getAssets().open(name)) {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inPreferredConfig = Bitmap.Config.RGB_565;
                bm = BitmapFactory.decodeStream(in, null, o);
            } catch (java.io.IOException ignored) { }
            Bitmap result = bm;
            runOnUiThread(() -> showWallpaper(result));
        }).start();
        scheduleWallpaper(WALLPAPER_INTERVAL_MS);
    }

    private void showWallpaper(Bitmap bm) {
        if (bm == null || isDestroyed() || winterEnabled) return;
        // Swap roles: the old front becomes the back, the new photo fades in on top.
        ImageView old = wallFront;
        wallFront = wallBack;
        wallBack = old;
        ViewGroup root = (ViewGroup) wallFront.getParent();
        root.removeView(wallFront);
        root.addView(wallFront, 1, new FrameLayout.LayoutParams(-1, -1));
        wallFront.setImageBitmap(bm);
        wallFront.setAlpha(0f);
        wallFront.animate().alpha(1f).setDuration(firstWallpaper ? 600 : 2000).withEndAction(() -> {
            wallBack.setImageDrawable(null); // release the previous photo
        }).start();
        firstWallpaper = false;
    }

    private boolean firstWallpaper = true;

    private void scheduleWallpaper(long delay) {
        handler.removeCallbacks(rotateWallpaper);
        handler.postDelayed(rotateWallpaper, Math.max(1000, delay));
    }

    /** Average the banner's vivid pixels, then push saturation so the glow reads as a colour. */
    private int sampleColor(String pkg, Drawable d) {
        Integer cached = colorCache.get(pkg);
        if (cached != null) return cached;
        int color = 0xFF3A3A3A;
        try {
            Bitmap bm = Bitmap.createBitmap(24, 14, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(bm);
            d.setBounds(0, 0, 24, 14);
            d.draw(c);
            float[] hsv = new float[3];
            double r = 0, g = 0, b = 0, w = 0;
            for (int y = 0; y < 14; y++) for (int x = 0; x < 24; x++) {
                int p = bm.getPixel(x, y);
                if (Color.alpha(p) < 128) continue;
                Color.colorToHSV(p, hsv);
                double weight = 0.05 + hsv[1] * hsv[2];
                r += Color.red(p) * weight; g += Color.green(p) * weight; b += Color.blue(p) * weight; w += weight;
            }
            bm.recycle();
            if (w > 0) {
                Color.colorToHSV(Color.rgb((int) (r / w), (int) (g / w), (int) (b / w)), hsv);
                if (hsv[1] > 0.12f) { hsv[1] = Math.max(hsv[1], 0.75f); hsv[2] = 0.85f; }
                else { hsv[1] = 0f; hsv[2] = 0.45f; }
                color = Color.HSVToColor(hsv);
            }
        } catch (RuntimeException ignored) { }
        colorCache.put(pkg, color);
        return color;
    }

    // ---------------------------------------------------------------- entrance

    private void playEntrance() {
        View header = hero.getChildAt(0);
        header.setAlpha(0f);
        header.setTranslationY(-dp(12));
        header.animate().alpha(1f).translationY(0).setDuration(500).setStartDelay(80).start();
        title.setAlpha(0f);
        title.animate().alpha(1f).setDuration(500).setStartDelay(200).start();
        for (int i = 0; i < dockRow.getChildCount(); i++) {
            View t = dockRow.getChildAt(i);
            t.setAlpha(0f);
            t.setTranslationY(dp(24));
            t.animate().alpha(1f).translationY(0).setInterpolator(new DecelerateInterpolator(2f))
                    .setDuration(450).setStartDelay(160 + i * 60L).start();
        }
    }

    // ---------------------------------------------------------------- helpers

    private boolean launch(Intent i) {
        try {
            if (!i.hasCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private boolean isInstalled(String pkg) {
        if (pkg == null || pkg.isEmpty()) return false;
        try {
            getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private void openPackage(String pkg) {
        Intent i = getPackageManager().getLeanbackLaunchIntentForPackage(pkg);
        if (i == null) i = getPackageManager().getLaunchIntentForPackage(pkg);
        if (i != null) launch(i);
    }

    private TextView text(float sp, String family, int color) {
        TextView t = new TextView(this);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTypeface(Typeface.create(family, Typeface.NORMAL));
        t.setTextColor(color);
        return t;
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private static FrameLayout.LayoutParams lp(int w, int h, int gravity, int l, int t, int r, int b) {
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(w, h, gravity);
        p.setMargins(l, t, r, b);
        return p;
    }

    private static LinearLayout.LayoutParams llp(int w, int h, int l, int t, int r, int b) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.setMargins(l, t, r, b);
        return p;
    }

    private static int withAlpha(int c, float a) {
        return Color.argb(Math.round(a * 255), Color.red(c), Color.green(c), Color.blue(c));
    }

    private static int darken(int c, float f) {
        return Color.rgb((int) (Color.red(c) * f), (int) (Color.green(c) * f), (int) (Color.blue(c) * f));
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if(cameraRevealKey!=KeyEvent.KEYCODE_UNKNOWN&&e.getKeyCode()==cameraRevealKey){
            if(e.getAction()==KeyEvent.ACTION_UP)cameraRevealKey=KeyEvent.KEYCODE_UNKNOWN;
            return true;
        }
        if(cameraPanel!=null&&cameraSize==2&&e.getKeyCode()!=KeyEvent.KEYCODE_BACK&&e.getKeyCode()!=KeyEvent.KEYCODE_MENU){
            if(cameraChromeHidden&&e.getAction()==KeyEvent.ACTION_DOWN){
                cameraRevealKey=e.getKeyCode();setCameraChrome(true);return true;
            }
            scheduleCameraChrome();
        }
        if(cameraPanel != null && e.getKeyCode()==KeyEvent.KEYCODE_MENU) {
            if(e.getAction()==KeyEvent.ACTION_UP && cameraSizeControl!=null)cameraSizeControl.performClick();
            return true;
        }
        // Do not open the inputs popup over the live holiday controls.
        if (christmasBar != null && e.getKeyCode() == KeyEvent.KEYCODE_MENU) return true;
        // Menu key on the remote opens the Inputs dropdown.
        if (e.getKeyCode() == KeyEvent.KEYCODE_MENU && e.getAction() == KeyEvent.ACTION_UP && !pills.isEmpty()) {
            showInputs(pills.get(0));
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    /** Cached festive landscape and a low-frame-rate, foreground-only animation. */
    static final class WinterView extends View {
        private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG | android.graphics.Paint.FILTER_BITMAP_FLAG);
        private final android.graphics.Path path = new android.graphics.Path();
        private final int[] bulbs = {0xFFFFCF57, 0xFFFA5A54, 0xFF6DE8D0, 0xFF9FB5FF};
        private final float[] sx = new float[156], sy = new float[156], speed = new float[156], radius = new float[156];
        private final android.graphics.RectF sceneRect = new android.graphics.RectF(0, 0, 960, 540);
        private Bitmap scene, sleigh;
        private boolean snow = true, night = true, santa = true, lights = true, tree = true, extra = true, running;
        private long elapsed, lastFrame;
        WinterView(Context c) {
            super(c);
            setFocusable(false);
            setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            java.util.Random random = new java.util.Random(1225);
            for (int i = 0; i < sx.length; i++) {
                sx[i] = random.nextFloat() * 960f;
                sy[i] = random.nextFloat() * 540f;
                radius[i] = 0.8f + random.nextFloat() * 3.8f;
                speed[i] = 12f + radius[i] * 7f + random.nextFloat() * 14f;
            }
        }
        void configure(boolean snow, boolean night, boolean santa, boolean lights, boolean tree, boolean extra) {
            boolean rebuild = this.night != night || this.lights != lights || this.tree != tree || this.extra != extra;
            if (santa && !this.santa) elapsed = 0;
            this.snow = snow; this.night = night; this.santa = santa; this.lights = lights; this.tree = tree; this.extra = extra;
            if (rebuild) scene = null;
            invalidate();
        }
        void setRunning(boolean value) {
            running = value;
            lastFrame = 0;
            if (value) invalidate();
        }
        private void color(int c) { p.setShader(null); p.setStyle(android.graphics.Paint.Style.FILL); p.setColor(c); }
        private void polygon(Canvas c, int color, float... xy) {
            color(color); path.reset(); path.moveTo(xy[0], xy[1]);
            for (int i = 2; i < xy.length; i += 2) path.lineTo(xy[i], xy[i + 1]);
            path.close(); c.drawPath(path, p);
        }
        private void rect(Canvas c, int col, float l, float t, float r, float b) {
            color(col); c.drawRect(l,t,r,b,p);
        }
        private void circle(Canvas c, int col, float x, float y, float r) {
            color(col); c.drawCircle(x,y,r,p);
        }
        private void oval(Canvas c, int col, float l, float t, float r, float b) {
            color(col); c.drawOval(l,t,r,b,p);
        }
        private void round(Canvas c, int col, float l, float t, float r, float b, float rad) {
            color(col); c.drawRoundRect(l,t,r,b,rad,rad,p);
        }
        private void line(Canvas c, int col, float w, float... xy) {
            color(col); p.setStrokeWidth(w); p.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            for (int i = 2; i < xy.length; i += 2) c.drawLine(xy[i-2],xy[i-1],xy[i],xy[i+1],p);
        }
        private void star(Canvas c, float x, float y, float r, int col) {
            color(col); path.reset();
            for(int i=0;i<10;i++) {
                double a = -Math.PI/2 + i*Math.PI/5;
                float rr = (i%2==0?r:r*.44f);
                float px=x+(float)Math.cos(a)*rr, py=y+(float)Math.sin(a)*rr;
                if(i==0) path.moveTo(px,py); else path.lineTo(px,py);
            }
            path.close(); c.drawPath(path,p);
        }
        private void pine(Canvas c, float x, float y, float scale, boolean decorated) {
            c.save(); c.translate(x,y); c.scale(scale,scale);
            rect(c,0xFF6E4738,-6,82,6,118);
            polygon(c,night?0xFF16443E:0xFF1F6652,0,0,-29,46,-18,46,-41,80,-25,80,-49,110,49,110,25,80,41,80,18,46,29,46);
            polygon(c,0xFFC9DFE5,0,0,-29,46,-3,34,17,43,29,46);
            polygon(c,0xFFA8CED5,-18,48,-41,80,-9,67,14,76,41,80,20,50);
            if(decorated) {
                for(int i=0;i<20;i++) {
                    int yy=27+i*4; float xx=((i*19)%(yy*3/4))-yy*.375f;
                    circle(c, i%3==0?0xFFD52940:i%3==1?0xFFF9C75B:0xFFB7DCEB,xx,yy,2.6f);
                    if(lights) { circle(c,0x36FFE2A0,xx,yy,6.2f); circle(c,bulbs[i%4],xx,yy,1.8f); }
                }
                star(c,0,-2,9,0xFFFFCF58);
            }
            c.restore();
        }
        private void house(Canvas c, float x, float y, float k, int body) {
            c.save(); c.translate(x,y); c.scale(k,k);
            rect(c,body,-33,0,33,50);
            polygon(c,0xFF74343E,-43,3,0,-38,43,3);
            polygon(c,0xFFF0F6F4,-44,0,0,-41,44,0,30,0,0,-27,-30,0);
            rect(c,0xFF8A5150,19,-37,27,-15);
            rect(c,0xFFE9F2F1,18,-39,28,-34);
            int window=lights?0xFFFFD88B:(night?0xFF36546C:0xFF95B8CA);
            round(c,window,-25,12,-9,31,2);
            round(c,window,9,12,25,31,2);
            for(int a=-17;a<=17;a+=34) { line(c,0xFF754B41,1.2f,a,13,a,30); line(c,0xFF754B41,1.2f,a-7,22,a+7,22); }
            round(c,0xFF56352D,-7,26,7,50,2);
            if(lights) {
                for(int i=0;i<9;i++) {circle(c,0x3BFFD08A,-31+i*7.7f,4,4);circle(c,bulbs[i%4],-31+i*7.7f,4,1.6f);}
                goldenGlow(c,-17,23,21,0x39FFBD61); goldenGlow(c,17,23,21,0x39FFBD61);
            }
            if(extra) wreath(c,0,12,6);
            c.restore();
        }
        private void gift(Canvas c,float x,float y,float w,float h,int body,int ribbon) {
            round(c,body,x,y,x+w,y+h,2);
            rect(c,ribbon,x+w*.42f,y,x+w*.58f,y+h);
            rect(c,ribbon,x,y+h*.32f,x+w,y+h*.49f);
            oval(c,ribbon,x+w*.5f-9,y-7,x+w*.5f,y+2);
            oval(c,ribbon,x+w*.5f,y-7,x+w*.5f+9,y+2);
        }
        // Hand-painted-style layered decorations; rendered only when settings change.
        private void goldenGlow(Canvas c, float x, float y, float radius, int center) {
            color(Color.WHITE);
            p.setShader(new android.graphics.RadialGradient(x,y,radius,center,0x00FFCB68,android.graphics.Shader.TileMode.CLAMP));
            c.drawCircle(x,y,radius,p); p.setShader(null);
        }
        private void bauble(Canvas c,float x,float y,float r,int col) {
            circle(c,0x44081316,x+1,y+2,r+1);
            color(Color.WHITE);
            p.setShader(new android.graphics.RadialGradient(x-r*.35f,y-r*.4f,r*1.6f,new int[]{0xFFF9E6B4,col,0xFF49202B},null,android.graphics.Shader.TileMode.CLAMP));
            c.drawCircle(x,y,r,p);p.setShader(null);
            round(c,0xFFDAB363,x-r*.28f,y-r-2,x+r*.28f,y-r+.4f,1);
            oval(c,0x9FFFFFFF,x-r*.55f,y-r*.58f,x-r*.08f,y-r*.14f);
        }
        private void ribbon(Canvas c,float x,float y,float size) {
            c.save(); c.translate(x,y); c.scale(size,size);
            polygon(c,0xFF881D2E,-4,3,-15,28,-6,25,-1,29,5,5);
            polygon(c,0xFFA8283B,3,3,15,28,6,25,1,29,-5,5);
            color(0xFFCD3447); path.reset(); path.moveTo(0,0);path.cubicTo(-24,-20,-34,5,-18,8);path.cubicTo(-10,10,-4,5,0,2);path.close();c.drawPath(path,p);
            color(0xFFE44855); path.reset(); path.moveTo(0,0);path.cubicTo(24,-20,34,5,18,8);path.cubicTo(10,10,4,5,0,2);path.close();c.drawPath(path,p);
            round(c,0xFFF4AE57,-5,-5,5,5,3);
            c.restore();
        }
        private void wreath(Canvas c,float x,float y,float r) {
            c.save(); c.translate(x,y);
            for(int i=0;i<36;i++) {
                double a=i*Math.PI/18;float xx=(float)Math.cos(a)*r,yy=(float)Math.sin(a)*r;
                circle(c,0xFF103C2C,xx,yy,r*.31f);
                circle(c,i%2==0?0xFF28694B:0xFF1E543B,xx-1,yy-1,r*.24f);
                if(i%5==0) {circle(c,0xFFD53A42,xx,yy,r*.09f);circle(c,0xFFF9A8A0,xx-.8f,yy-.8f,r*.034f);}
            }
            ribbon(c,0,r*.8f,r/27f);
            c.restore();
        }
        private void firSprig(Canvas c,float x,float y,float angle,float length) {
            c.save(); c.translate(x,y); c.rotate(angle);
            line(c,0xFF31563B,1.8f,0,0,length,0);
            for(int i=1;i<=8;i++) {
                float xx=i*length/9f, dy=(9-i)*length/22f+3;
                line(c,0xFF184C36,2.4f,xx,0,xx-9,dy);
                line(c,0xFF306B49,1.8f,xx,0,xx-10,-dy);
                line(c,0xFF72956C,.65f,xx-1,0,xx-8,-dy*.8f);
            }
            c.restore();
        }
        private void decoratedFir(Canvas c,float x,float y,float k) {
            c.save(); c.translate(x,y); c.scale(k,k);
            if(lights) goldenGlow(c,0,97,111,0x48F3BD58);
            rect(c,0xFF694030,-7,122,7,153);
            // Many overlapping fir boughs rather than a single triangular silhouette.
            for(int tier=6;tier>=0;tier--) {
                float top=tier*14f, w=19+tier*8.6f;
                polygon(c,0xFF103A2B,0,top,-w,top+49,-w*.58f,top+43,-w*.76f,top+54,0,top+47,w*.76f,top+54,w*.58f,top+43,w,top+49);
                polygon(c,tier%2==0?0xFF216342:0xFF1B553B,0,top,-w*.88f,top+44,-w*.22f,top+37,0,top+43,w*.80f,top+45);
                for(int j=0;j<7;j++) {float xx=(j-3)*w*.22f;line(c,0xFF33764B,1.2f,xx,top+28,xx-4,top+40);}
            }
            for(int row=0;row<5;row++) {
                float yy=30+row*23,w=20+row*10;
                color(0xFFDDB66A);p.setStyle(android.graphics.Paint.Style.STROKE);p.setStrokeWidth(1.7f);
                path.reset();path.moveTo(-w,yy);path.quadTo(0,yy+22,w,yy+1);c.drawPath(path,p);p.setStyle(android.graphics.Paint.Style.FILL);
                for(int j=0;j<7;j++){float xx=-w+j*w/3f;float yb=yy+12*(1-(xx*xx)/(w*w));circle(c,0xFFFFDB7F,xx,yb,1.25f);}
            }
            int[] colors={0xFFD33145,0xFFDEAC46,0xFFAD1D30,0xFF448B73,0xFFD8B67A};
            for(int i=0;i<39;i++) {
                float yy=22+(i*19)%120,w=yy*.43f;
                float xx=((i*43)%101/100f*2-1)*w;
                bauble(c,xx,yy,2.8f+(i%3)*.65f,colors[i%colors.length]);
            }
            for(int i=0;i<4;i++){float yy=53+i*23; ribbon(c,(i%2==0?-1:1)*yy*.24f,yy,.46f);}
            if(lights) for(int i=0;i<55;i++){
                float yy=17+(i*17)%125,w=yy*.41f, xx=((i*29)%101/100f*2-1)*w;
                circle(c,0x39FFDD79,xx,yy,4);circle(c,bulbs[i%4],xx,yy,1.55f);
            }
            if(lights) goldenGlow(c,0,-1,25,0x74FFD36C);
            star(c,0,-2,12,0xFFFFD36C);star(c,0,-2,6,0xFFFFF1C0);
            c.restore();
        }
        private void candyCane(Canvas c,float x,float y,float scale) {
            c.save();c.translate(x,y);c.scale(scale,scale);
            color(0xFFFDF3E6);p.setStyle(android.graphics.Paint.Style.STROKE);p.setStrokeWidth(7);p.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            path.reset();path.moveTo(8,43);path.lineTo(8,10);path.cubicTo(8,-6,-12,-6,-12,9);c.drawPath(path,p);
            p.setStyle(android.graphics.Paint.Style.FILL);
            for(int i=0;i<4;i++)polygon(c,0xFFC52A3C,4,13+i*8,12,17+i*8,12,21+i*8,4,17+i*8);
            line(c,0xFFC52A3C,4,-10,1,-4,-1);line(c,0xFFC52A3C,4,3,0,6,4);
            c.restore();
        }
        private void lantern(Canvas c,float x,float y) {
            if(lights)goldenGlow(c,x,y-10,32,0x65FFC36C);
            line(c,0xFF343E39,3,x,y+34,x,y-20);
            round(c,0xFF263B38,x-9,y-21,x+9,y,2);
            rect(c,lights?0xFFFFD68A:0xFF8AABB1,x-5,y-17,x+5,y-4);
            polygon(c,0xFF31493E,x-11,y-21,x,y-31,x+11,y-21);
            rect(c,0xFF283D39,x-7,y,x+7,y+3);
        }
        private Bitmap makeScene() {
            Bitmap bm=Bitmap.createBitmap(960,540,Bitmap.Config.ARGB_8888);
            Canvas c=new Canvas(bm);
            color(Color.WHITE);
            p.setShader(new android.graphics.LinearGradient(0,0,0,540,
                night?new int[]{0xFF081C2A,0xFF174745,0xFF739696}:new int[]{0xFF5BA9D4,0xFFC1E3E9,0xFFF4D8B1},
                null,android.graphics.Shader.TileMode.CLAMP));
            c.drawRect(0,0,960,540,p); p.setShader(null);
            if(night) {
                for(int i=0;i<42;i++) star(c,40+(i*137)%875,25+(i*61)%235,i%7==0?2.8f:1.2f,0xC9FFF1CF);
                goldenGlow(c,720,128,112,0x4AFBE1A3);
                circle(c,0xFFF8EBC4,720,128,38);
                circle(c,0x15B8A999,709,117,9); circle(c,0x15B8A999,733,139,7);
            } else {
                circle(c,0x30FFF2BC,720,128,64);
                circle(c,0xFFFFF1BE,720,128,43);
                for(int i=0;i<3;i++) {
                    float x=210+i*220,y=96+(i%2)*37;
                    oval(c,0xA9FFFFFF,x-60,y,x+59,y+18);
                    oval(c,0xA9FFFFFF,x-32,y-15,x+31,y+16);
                }
            }
            polygon(c,night?0xFF3B5D7C:0xFF83A7C0,0,333,151,154,290,300,430,132,610,320,786,159,960,317,960,540,0,540);
            polygon(c,0xFFD3E5ED,151,154,90,226,147,204,192,229,211,217);
            polygon(c,0xFFD3E5ED,430,132,366,217,431,191,475,222,499,209);
            polygon(c,0xFFD3E5ED,786,159,730,223,787,204,826,227,847,219);
            polygon(c,night?0xFF7998AD:0xFFC1DCE7,0,373,153,314,285,367,482,304,700,360,845,307,960,350,960,540,0,540);
            for(int i=0;i<14;i++) pine(c,12+i*74,270+(i*17%61),.65f+(i%3)*.17f,false);
            color(night?0xFFC0D6E4:0xFFF5FAFB);
            path.reset(); path.moveTo(0,404); path.cubicTo(240,352,360,455,545,397); path.cubicTo(730,349,845,442,960,390); path.lineTo(960,540); path.lineTo(0,540); path.close(); c.drawPath(path,p);
            house(c,311,316,.93f,0xFFAA4540);
            house(c,391,340,.78f,0xFF517864);
            house(c,474,312,1.13f,0xFFB36B4D);
            house(c,574,334,.84f,0xFFAC4841);
            house(c,669,315,1.05f,0xFF416B57);
            pine(c,859,259,1.4f,false);
            if(extra) {
                // A decorated village square, warm lanterns and a snow-covered path.
                lantern(c,259,376); lantern(c,630,381); lantern(c,763,392);
                if(lights) {
                    for(int i=0;i<11;i++){float x=296+i*37,y=298+15*(float)Math.sin(i*.62);circle(c,0x38FFD77A,x,y,6);circle(c,bulbs[i%4],x,y,1.8f);}
                }
                // Evergreen garlands frame the screen, keeping the center clear.
                for(int i=0;i<20;i++) {float x=22+i*49;firSprig(c,x,17,20,45);firSprig(c,x,15,158,43);}
                for(int i=0;i<8;i++){float y=40+i*28;firSprig(c,12,y,63,38);firSprig(c,948,y,117,38);}
                for(int i=0;i<6;i++) {float x=38+i*177;line(c,0xFFD7B461,1.3f,x,7,x,48+i%2*13);bauble(c,x,54+i%2*13,8,i%2==0?0xFFBA2638:0xFFCE9A43);}
                ribbon(c,48,20,.85f);ribbon(c,912,20,.85f);
                wreath(c,861,192,27);
            }
            if(tree) {
                decoratedFir(c,148,114,2.07f);
                gift(c,25,389,48,40,0xFFAD1B31,0xFFF4D27D);
                gift(c,74,411,39,29,0xFF276D4E,0xFFEBCC80);
                gift(c,112,401,53,43,0xFFD02C3B,0xFFFFDA82);
                gift(c,166,408,48,35,0xFF2D664E,0xFFF2D68A);
                gift(c,215,390,37,44,0xFFB9263A,0xFFE5C26D);
                if(extra) {
                    gift(c,51,433,61,24,0xFFBE384A,0xFFFFD775);
                    gift(c,180,437,56,25,0xFFB28A43,0xFFF6E5B1);
                    candyCane(c,31,365,.9f);candyCane(c,250,366,.9f);
                }
            }
            if(lights) {
                for(int i=0;i<32;i++) {
                    float x=14+i*30f, y=19+9*(float)Math.sin(i*.48);
                    if(i>0) line(c,0xFF284C35,1.4f,x-30,19+9*(float)Math.sin((i-1)*.48),x,y);
                    circle(c,0x24FFE4A0,x,y+4,7);
                    oval(c,bulbs[i%4],x-2.7f,y,x+2.7f,y+8);
                }
            }
            return bm;
        }
        private void deer(Canvas c,float x,float y) {
            c.save(); c.translate(x,y);
            oval(c,0xFFA46A3F,-31,-10,28,12);
            polygon(c,0xFFB5794A,12,-7,20,-28,36,-27,31,0,18,7);
            oval(c,0xFFB5794A,24,-33,49,-18);
            oval(c,0xFFE5B88A,40,-26,52,-18);
            circle(c,0xFF241E24,41,-29,1.7f); circle(c,0xFFE74A48,51,-24,3.3f);
            polygon(c,0xFFC08850,25,-30,17,-43,31,-36);
            line(c,0xFF563B31,2.8f,27,-33,26,-48,18,-55);
            line(c,0xFF563B31,2.2f,26,-45,35,-52,36,-59);
            line(c,0xFF563B31,2.2f,34,-35,39,-47,48,-51);
            line(c,0xFF845032,4.0f,-21,6,-34,24,-22,27);
            line(c,0xFF845032,4.0f,-10,7,0,22,12,20);
            line(c,0xFF845032,4.0f,18,5,32,19,45,17);
            line(c,0xFF845032,3.6f,12,5,17,22,28,25);
            line(c,0xFFEAC98D,2.5f,-28,-1,-39,-9);
            line(c,0xFFD82B39,4,23,-12,32,-8);
            circle(c,0xFFFFCF59,28,-9,3);
            c.restore();
        }
        private Bitmap makeSleigh() {
            Bitmap bm=Bitmap.createBitmap(345,124,Bitmap.Config.ARGB_8888);
            Canvas c=new Canvas(bm);
            c.translate(5,5);
            // Presents, Santa in a red suit, white beard and pointed cap.
            round(c,0xFFB88247,4,25,47,78,15);
            gift(c,8,33,25,28,0xFF24786C,0xFFF3CC68);
            gift(c,23,23,26,31,0xFF9A2844,0xFFF3CC68);
            round(c,0xFFD3293B,47,42,99,90,15);
            rect(c,0xFFFAF5EE,47,70,98,77);
            rect(c,0xFF382D35,50,66,95,71);
            rect(c,0xFFFBD571,70,64,78,73);
            circle(c,0xFFF0B68A,73,30,15);
            oval(c,0xFFFEFCF3,58,32,89,51);
            circle(c,0xFF2C2430,80,28,1.6f);
            polygon(c,0xFFE33D49,54,25,62,7,84,5,94,22,82,20);
            round(c,0xFFFEFCF3,54,22,87,29,4);
            circle(c,0xFFFEFCF3,95,22,5.6f);
            line(c,0xFFD3293B,13,91,48,113,60); circle(c,0xFFFFEEE4,116,61,6);
            // Curved body and runners.
            polygon(c,0xFFAD1D35,0,68,110,68,136,51,144,63,131,89,113,101,17,101,0,87);
            line(c,0xFFFFD36C,3,3,68,111,68,135,53);
            line(c,0xFFF2C769,4,19,101,17,110,117,110,145,98,151,88);
            line(c,0xFFF2C769,3,36,99,36,110);
            line(c,0xFFF2C769,3,112,96,111,110);
            star(c,61,85,10,0xFFFFD36C);
            line(c,0xFFE5C18A,1.6f,114,61,194,41,282,37);
            line(c,0xFFE5C18A,1.6f,139,82,174,61,271,59);
            deer(c,190,57); deer(c,278,45);
            return bm;
        }
        @Override protected void onDraw(Canvas c) {
            super.onDraw(c);
            if (scene == null) scene=makeScene();
            long now=SystemClock.uptimeMillis();
            if(running) {
                if(lastFrame!=0) elapsed+=Math.min(120,Math.max(0,now-lastFrame));
                lastFrame=now;
            }
            c.save();
            c.scale(getWidth()/960f,getHeight()/540f);
            color(Color.WHITE); c.drawBitmap(scene,null,sceneRect,p);
            float sec=elapsed/1000f;
            if(santa) {
                if(sleigh==null) sleigh=makeSleigh();
                // More visible, frequent flights with a golden trail; keep clear of the dock.
                float flight=extra?9.5f:12f, cycle=extra?13f:17f, k=extra?1.27f:1.04f;
                float phase=(sec+3.3f)%cycle;
                if(phase<flight) {
                    float x=-345*k+phase/flight*(960+345*k+35);
                    float y=104+13*(float)Math.sin(sec*.93);
                    for(int i=0;i<(extra?17:8);i++) {
                        float a=1f-i/(extra?18f:9f);
                        star(c,x-9-i*11,y+77+(float)Math.sin(i*.71+sec)*15,1.4f+(i%3)*a,((int)(175*a)<<24)|0xFFE1A0);
                    }
                    c.save(); c.translate(x,y);c.scale(k,k);
                    color(Color.WHITE); c.drawBitmap(sleigh,0,0,p); c.restore();
                }
            }
            if(lights) {
                // Gentle individual twinkles; never flash the entire background.
                for(int i=0;i<32;i++){
                    float x=14+i*30f,y=23+9*(float)Math.sin(i*.48);
                    float pulse=(float)(.5+.5*Math.sin(sec*1.4+i*1.27));
                    int alpha=24+(int)(70*pulse);
                    circle(c,(alpha<<24)|0xFFD18A,x,y,6+pulse*3);
                    circle(c,((110+(int)(125*pulse))<<24)|(bulbs[i%4]&0xFFFFFF),x,y,2.0f+pulse*.9f);
                }
                if(tree) for(int i=0;i<24;i++){
                    float yy=17+(i*17)%125,w=yy*.41f,xx=((i*29)%101/100f*2-1)*w;
                    float pulse=(float)(.5+.5*Math.sin(sec*1.1+i*.87));
                    circle(c,((int)(24+66*pulse)<<24)|0xFFD36A,148+xx*2.07f,114+yy*2.07f,4+3*pulse);
                    circle(c,((int)(125+115*pulse)<<24)|(bulbs[i%4]&0xFFFFFF),148+xx*2.07f,114+yy*2.07f,2.1f+pulse);
                }
            }
            if(snow) {
                for(int i=0;i<(extra?sx.length:76);i++) {
                    float y=(sy[i]+speed[i]*sec)%560-10;
                    float x=(sx[i]+14*(float)Math.sin(sec*.67+i)+sec*(3+i%3))%980-10;
                    if(x< -10) x+=980;
                    int col=night?(radius[i]>2.5f?0xF5FFFFFF:0xB9FFFFFF):(radius[i]>2.5f?0xF5FFFFFF:0xC4E8F7FF);
                    circle(c,col,x,y,radius[i]);
                    if(i%9==0) {
                        float r=radius[i]+2;
                        for(int arm=0;arm<3;arm++){double angle=arm*Math.PI/3;float dx=(float)Math.cos(angle)*r,dy=(float)Math.sin(angle)*r;line(c,col,.75f,x-dx,y-dy,x+dx,y+dy);}
                    }
                }
            }
            c.restore();
            if(running && (snow||santa||lights) && isShown() && getWindowVisibility()==View.VISIBLE) postInvalidateDelayed(snow||santa?40:100);
        }
        @Override protected void onWindowVisibilityChanged(int visibility) {
            super.onWindowVisibilityChanged(visibility);
            lastFrame=0;
            if(visibility==View.VISIBLE && running) invalidate();
        }
    }

    /** 16:9 container. */
    static final class AspectFrame extends FrameLayout {
        AspectFrame(Context c) { super(c); }
        @Override protected void onMeasure(int w, int h) {
            int width = MeasureSpec.getSize(w);
            super.onMeasure(w, MeasureSpec.makeMeasureSpec(width * 9 / 16, MeasureSpec.EXACTLY));
        }
    }

    /** ScrollView that never auto-scrolls to the focused child; the activity scrolls it by row. */
    static final class HomeScrollView extends android.widget.ScrollView {
        HomeScrollView(Context c) { super(c); }
        @Override protected int computeScrollDeltaToGetChildRectOnScreen(android.graphics.Rect r) { return 0; }
    }
}
