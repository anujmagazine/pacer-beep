package com.pacerbeep.app;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.CheckBox;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/** The controls. The run itself lives in RunService, so this screen can be off or closed. */
public class MainActivity extends Activity {
    /** The web version's colours. In SAVER the panel stays black and only the words are coloured. */
    private enum Look {
        LIGHT(0xFFF3F5F2, 0xFFFFFFFF, 0xFF16201A, 0xFF5D6B62, 0xFFD6DDD7, 0xFF0F8A4A, 0xFF1F4FB8, 0xFFB86A0C),
        DARK(0xFF0E1310, 0xFF171E1A, 0xFFE8EEE9, 0xFF95A39A, 0xFF2A342E, 0xFF17A35B, 0xFF3A6EE0, 0xFFD1841E),
        SAVER(0xFF000000, 0xFF000000, 0xFFC9D3CC, 0xFF7A877F, 0xFF1C211E, 0xFF3DDC84, 0xFF6EA8FF, 0xFFFFB347);

        final int back, card, text, dim, line, run, walk, ready;
        Look(int back, int card, int text, int dim, int line, int run, int walk, int ready) {
            this.back = back; this.card = card; this.text = text; this.dim = dim;
            this.line = line; this.run = run; this.walk = walk; this.ready = ready;
        }
    }

    private static final int[][] PRESETS = {{30, 30}, {60, 30}, {90, 30}, {240, 60}};
    private static final String[][] CHECKLIST = {
            {"allow", "Allow running with the screen off, using the button above. It goes away once this is done."},
            {"charge", "Phone fully charged. Carry a power bank for a run of 6+ hours."},
            {"volume", "Turn the media volume up. Chimes use media volume, not ringer volume."},
            {"saver", "Keep \"Battery saver\" ticked and \"Keep the screen on\" unticked above."},
            {"airplane", "Switch on airplane mode if you don't need calls. The app works offline."},
            {"test", "Do a one-hour test run and note how much battery it used."},
    };

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable tick = this::tick;
    private SharedPreferences prefs;
    private Look look;
    private boolean builtIdle;
    // Start screen
    private LinearLayout presets;
    private TextView runName, walkName, runVal, walkVal, note, allow;
    // Both screens
    private FrameLayout panel;
    private View bar;
    private TextView phase, count, next, interval, total, running, main;
    private int panelColour;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        prefs = getSharedPreferences("run", MODE_PRIVATE);
    }

    @Override protected void onStart() { super.onStart(); RunService.onChange = this::refresh; }
    @Override protected void onResume() { super.onResume(); refresh(); }
    /** Screen off or another app in front: stop drawing completely. */
    @Override protected void onStop() { super.onStop(); RunService.onChange = null; handler.removeCallbacks(tick); }

    private void press() {
        if (RunService.state == RunService.RUNNING) { RunService.send(this, RunService.PAUSE); return; }
        if (RunService.state == RunService.PAUSED) { RunService.send(this, RunService.RESUME); return; }
        if (Build.VERSION.SDK_INT >= 33 && !prefs.getBoolean("asked", false)
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            prefs.edit().putBoolean("asked", true).apply();
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
            return;   // starts once answered, whatever the answer
        }
        RunService.send(this, RunService.START);
    }

    @Override public void onRequestPermissionsResult(int code, String[] names, int[] results) {
        if (RunService.state == RunService.IDLE) RunService.send(this, RunService.START);
    }

    /** Shows the right screen in the right colours. Rebuilt only when one of those changes. */
    private void refresh() {
        boolean idle = RunService.state == RunService.IDLE, active = RunService.state == RunService.RUNNING;
        boolean night = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        Look want = !idle && prefs.getBoolean("saver", true) ? Look.SAVER : night ? Look.DARK : Look.LIGHT;
        if (want != look || idle != builtIdle || main == null) { look = want; builtIdle = idle; build(idle); }

        int flag = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON;
        getWindow().setFlags(active && prefs.getBoolean("awake", false) ? flag : 0, flag);
        if (idle) {
            allow.setVisibility(getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(getPackageName()) ? View.GONE : View.VISIBLE);
        } else {
            main.setText(active ? "PAUSE" : "RESUME");
            boolean dark = look == Look.SAVER;
            main.setTextColor(dark ? look.text : active ? look.back : Color.WHITE);
            main.setBackground(box(dark ? 0xFF151A17 : active ? look.text : look.run, 18));
        }
        tick();
    }

    /** Draws once, then again when the next second starts. */
    private void tick() {
        handler.removeCallbacks(tick);
        if (RunService.state == RunService.IDLE || builtIdle) return;
        Schedule s = RunService.schedule;
        long t = RunService.elapsed();
        boolean paused = RunService.state == RunService.PAUSED, run = s.isRun(t), walking = RunService.walking;
        if (t < 0) {
            paint(look.ready);
            show(phase, "READY"); show(count, "" + (-t + 999) / 1000);
            show(next, (walking ? "Fast walking" : "Run") + " starts on the chime");
            fill(0); show(total, "0:00"); show(running, "0:00"); show(interval, "1");
        } else if (s.end > 0 && t >= s.end) {
            paint(look.run);
            show(phase, "DONE"); show(count, ""); show(next, "Well walked");
            fill(1); show(total, RunService.clock(s.end / 1000)); show(running, RunService.clock(s.running(s.end) / 1000));
        } else {
            paint(run ? look.run : look.walk);
            long left = (s.left(t) + 999) / 1000;
            show(phase, paused ? "PAUSED" : walking ? (run ? "FAST" : "SLOW") : run ? "RUN" : "WALK");
            show(count, left >= 60 ? RunService.clock(left) : "" + left);
            show(next, "Next: " + (!run && s.end > 0 && t >= s.end - s.walk ? "finish"
                    : run ? (walking ? "slow " : "walk ") + RunService.clock(s.walk / 1000)
                    : (walking ? "fast " : "run ") + RunService.clock(s.run / 1000)));
            fill(1 - s.left(t) / (float) (run ? s.run : s.walk));
            show(total, RunService.clock(t / 1000));
            show(running, RunService.clock(s.running(t) / 1000));
            show(interval, (t / s.cycle + 1) + (s.end > 0 ? " of " + s.end / s.cycle : ""));
        }
        if (!paused) handler.postDelayed(tick, 1010 - Math.floorMod(t, 1000L));
    }

    private static void show(TextView v, String s) { if (!s.contentEquals(v.getText())) v.setText(s); }

    private void fill(float part) { bar.setPivotX(0); bar.setScaleX(part); }

    /** Fills the panel with the colour, or with battery saver on, colours only the words. */
    private void paint(int colour) {
        if (colour == panelColour) return;
        panelColour = colour;
        boolean dark = look == Look.SAVER;
        int words = dark ? colour : Color.WHITE;
        panel.setBackground(dark ? outlined(look.card, 22) : box(colour, 22));
        phase.setTextColor(words); count.setTextColor(words);
        next.setTextColor(dark ? look.dim : 0xE0FFFFFF);
        bar.setBackgroundColor(words & 0x00FFFFFF | (dark ? 0xB3000000 : 0x59000000));
    }

    @SuppressLint("BatteryLife")
    private void askBattery() {
        startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName())));
    }

    // ---- building the two screens ----
    private void build(boolean idle) {
        LinearLayout root = column(12);
        root.setBackgroundColor(look.back);
        root.setPadding(dp(16), dp(12), dp(16), dp(16));
        LinearLayout head = row(0);
        head.setGravity(Gravity.BOTTOM);
        head.addView(text("PACER BEEP", 26, look.text, true), new LinearLayout.LayoutParams(0, -2, 1));
        TextView hint = text("Run / walk interval timer", 13, look.dim, false);
        hint.setPadding(0, 0, 0, dp(5));
        head.addView(hint);
        root.addView(head, wide());
        if (idle) buildStart(root); else buildRunning(root);
        root.setOnApplyWindowInsetsListener((v, in) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets i = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                v.setPadding(dp(16) + i.left, dp(12) + i.top, dp(16) + i.right, dp(16) + i.bottom);
            }
            return in;
        });
        setContentView(root);
        getWindow().setStatusBarColor(look.back);   // Android 15 and later draw the app behind the bars instead
        getWindow().setNavigationBarColor(look.back);
        if (Build.VERSION.SDK_INT >= 30) {
            int bars = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            getWindow().getInsetsController().setSystemBarsAppearance(look == Look.LIGHT ? bars : 0, bars);
        }
    }

    /** The start screen scrolls as one page: intervals, panel, controls, options, then the checklist. */
    private void buildStart(LinearLayout root) {
        LinearLayout page = column(14);
        presets = column(8);
        page.addView(presets, wide());
        LinearLayout steppers = row(10);
        runName = text("", 12, look.dim, false);
        walkName = text("", 12, look.dim, false);
        runVal = stepper(steppers, runName, look.run, "first interval", "run");
        walkVal = stepper(steppers, walkName, look.walk, "second interval", "walk");
        page.addView(steppers, wide());
        page.addView(panel(), new LinearLayout.LayoutParams(-1, dp(220)));
        page.addView(stats(prefs.getBoolean("walking", false)), wide());
        page.addView(controls(true), wide());
        allow = button("Allow running with the screen off", 16);
        allow.setTextColor(look.ready);
        allow.setBackground(outlined(look.card, 14));
        allow.setOnClickListener(v -> askBattery());
        page.addView(allow, wide());
        LinearLayout options = column(0);
        options.addView(check("3-2-1 ticks before each switch", "ticks", false));
        options.addView(check("Vibrate", "vibe", true));
        options.addView(check("Battery saver: dark screen while running", "saver", true));
        options.addView(check("Keep the screen on (uses more battery)", "awake", false));
        page.addView(options, wide());
        note = text("", 13, look.dim, false);
        page.addView(note, wide());
        page.addView(guide(), wide());
        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(page);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        showIntervals();
    }

    private void buildRunning(LinearLayout root) {
        root.addView(panel(), new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(stats(RunService.walking), wide());
        root.addView(controls(false), wide());
    }

    private View panel() {
        panel = new FrameLayout(this);
        panel.setClipToOutline(true);
        panel.setBackground(outlined(look.card, 22));
        panelColour = 0;
        LinearLayout words = column(2);
        words.setGravity(Gravity.CENTER);
        phase = text("READY", builtIdle ? 76 : 88, look.text, true);
        count = text("", builtIdle ? 64 : 80, look.text, true);
        next = text("", 15, look.dim, false);
        for (TextView t : new TextView[]{phase, count, next}) { t.setGravity(Gravity.CENTER); t.setIncludeFontPadding(false); words.addView(t, wide()); }
        panel.addView(words, new FrameLayout.LayoutParams(-1, -1));
        bar = new View(this);
        panel.addView(bar, new FrameLayout.LayoutParams(-1, dp(10), Gravity.BOTTOM));
        return panel;
    }

    private View stats(boolean walking) {
        LinearLayout stats = row(8);
        interval = stat(stats, walking ? "Round" : "Interval", "0");
        total = stat(stats, "Total time", "0:00");
        running = stat(stats, walking ? "Time fast" : "Time running", "0:00");
        return stats;
    }

    private View controls(boolean idle) {
        LinearLayout controls = row(10);
        TextView stop = button(idle ? "STOP" : "HOLD TO STOP", idle ? 26 : 17);
        stop.setBackground(outlined(look.card, 18));
        if (idle) { stop.setEnabled(false); stop.setAlpha(0.4f); }
        stop.setOnClickListener(v -> Toast.makeText(this, "Hold the button to stop", Toast.LENGTH_SHORT).show());
        stop.setOnLongClickListener(v -> { RunService.send(this, RunService.STOP); return true; });
        main = button("START", 26);
        main.setTextColor(Color.WHITE);
        main.setBackground(box(look.run, 18));
        main.setOnClickListener(v -> press());
        controls.addView(stop, new LinearLayout.LayoutParams(0, dp(68), 1));
        controls.addView(main, new LinearLayout.LayoutParams(0, dp(68), 2));
        return controls;
    }

    /** The tick-off list. Ticks are remembered until cleared. */
    private View guide() {
        LinearLayout card = column(0), list = column(10);
        card.setBackground(outlined(look.card, 14));
        card.setPadding(dp(14), dp(12), dp(14), dp(14));
        TextView title = text("▾  BEFORE YOUR RUN", 20, look.text, true);
        title.setOnClickListener(v -> {
            boolean open = list.getVisibility() != View.VISIBLE;
            list.setVisibility(open ? View.VISIBLE : View.GONE);
            title.setText((open ? "▾" : "▸") + "  BEFORE YOUR RUN");
        });
        card.addView(title, wide());
        list.setPadding(0, dp(12), 0, 0);
        CheckBox[] boxes = new CheckBox[CHECKLIST.length];
        for (int i = 0; i < boxes.length; i++) {
            CheckBox c = boxes[i] = check(CHECKLIST[i][1], "done_" + CHECKLIST[i][0], false);
            c.setTextSize(15);
            c.setPadding(dp(6), 0, 0, 0);
            Runnable strike = () -> {
                c.setPaintFlags(c.isChecked() ? c.getPaintFlags() | Paint.STRIKE_THRU_TEXT_FLAG : c.getPaintFlags() & ~Paint.STRIKE_THRU_TEXT_FLAG);
                c.setTextColor(c.isChecked() ? look.dim : look.text);
            };
            strike.run();
            String key = "done_" + CHECKLIST[i][0];
            c.setOnCheckedChangeListener((v, on) -> { prefs.edit().putBoolean(key, on).apply(); strike.run(); });
            list.addView(c, wide());
        }
        list.addView(text("DURING THE RUN", 15, look.dim, true));
        list.addView(text("Tap Start, then press the power button to turn the screen off. The chimes carry on. Music works too: it dips for each chime.", 14, look.dim, false));
        TextView clear = chip("Clear ticks", false);
        clear.setOnClickListener(v -> { for (CheckBox c : boxes) c.setChecked(false); });
        list.addView(clear, new LinearLayout.LayoutParams(-2, -2));
        String version = "";
        try { version = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (android.content.pm.PackageManager.NameNotFoundException e) { /* our own package is always there */ }
        list.addView(text("Version " + version, 14, look.dim, false));
        card.addView(list, wide());
        return card;
    }

    private void showIntervals() {
        int run = prefs.getInt("run", 30), walk = prefs.getInt("walk", 30);
        boolean walking = prefs.getBoolean("walking", false), matched = walking;
        runName.setText(walking ? "FAST" : "RUN");
        walkName.setText(walking ? "SLOW" : "WALK");
        runVal.setText(RunService.clock(run));
        walkVal.setText(RunService.clock(walk));
        count.setText(RunService.clock(run));
        next.setText((walking ? "Fast " : "Run ") + RunService.clock(run) + (walking ? ", slow " : ", walk ") + RunService.clock(walk)
                + (walking ? ", 5 rounds. Tap Start." : ", repeat. Tap Start."));
        note.setText(walking ? "Rising chime = walk fast: talking is hard. Falling chime = walk slowly: easy. It stops by itself after 5 rounds."
                : "Rising chime (three notes up) = run. Falling chime (two notes down) = walk.");

        java.util.List<TextView> chips = new java.util.ArrayList<>();
        for (int[] p : PRESETS) {
            boolean on = !walking && p[0] == run && p[1] == walk;
            matched |= on;
            TextView b = chip(brief(p[0]) + " / " + brief(p[1]), on);
            b.setContentDescription("Run " + RunService.clock(p[0]) + ", walk " + RunService.clock(p[1]));
            b.setOnClickListener(v -> choose(p[0], p[1], false));
            chips.add(b);
        }
        TextView japanese = chip("Japanese walking 3:00 / 3:00", walking);
        japanese.setContentDescription("Japanese walking: 3 minutes fast, 3 minutes slow");
        japanese.setOnClickListener(v -> choose(180, 180, true));
        chips.add(japanese);
        if (!matched) chips.add(chip("Custom " + brief(run) + " / " + brief(walk), true));
        layOut(chips);
    }

    /** Puts the chips in rows, starting a new row when one is full. */
    private void layOut(java.util.List<TextView> chips) {
        presets.removeAllViews();
        int room = getResources().getDisplayMetrics().widthPixels - dp(32), used = 0;
        LinearLayout line = null;
        for (TextView c : chips) {
            c.measure(0, 0);
            int w = c.getMeasuredWidth();
            if (line == null || used + dp(8) + w > room) { line = row(8); presets.addView(line, wide()); used = -dp(8); }
            line.addView(c, new LinearLayout.LayoutParams(-2, -2));
            used += dp(8) + w;
        }
    }

    private static String brief(int s) { return s < 60 ? "" + s : RunService.clock(s); }

    private TextView chip(String s, boolean on) {
        TextView b = text(s, 15, on ? look.back : look.text, false);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(14), dp(11), dp(14), dp(11));
        b.setBackground(on ? box(look.text, 24) : outlined(look.card, 24));
        b.setSelected(on); b.setClickable(true); b.setFocusable(true);
        return b;
    }

    private void choose(int run, int walk, boolean walking) {
        boolean relabel = walking != prefs.getBoolean("walking", false);
        prefs.edit().putInt("run", run).putInt("walk", walk).putBoolean("walking", walking).apply();
        if (relabel) { build(true); refresh(); } else showIntervals();
    }

    private void change(String key, int way) {
        int v = prefs.getInt(key, 30), step = (way > 0 ? v : v - 1) < 60 ? 5 : 15;
        prefs.edit().putInt(key, Math.max(5, Math.min(600, v + way * step))).apply();
        showIntervals();
    }

    // ---- small view helpers ----
    private TextView stepper(LinearLayout parent, TextView label, int colour, String name, String key) {
        LinearLayout c = column(2), r = row(0);
        c.setPadding(dp(8), dp(8), dp(8), dp(8));
        c.setBackground(outlined(look.card, 14));
        GradientDrawable dot = box(colour, 5);
        dot.setBounds(0, 0, dp(9), dp(9));
        label.setCompoundDrawables(dot, null, null, null);
        label.setCompoundDrawablePadding(dp(6));
        label.setLetterSpacing(0.1f);
        label.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        c.addView(label, wide());
        r.setGravity(Gravity.CENTER_VERTICAL);
        TextView value = text("", 30, look.text, true);
        value.setGravity(Gravity.CENTER);
        value.setIncludeFontPadding(false);
        value.setMaxLines(1);
        value.setPadding(dp(4), 0, dp(4), 0);
        value.setAutoSizeTextTypeUniformWithConfiguration(16, 30, 1, android.util.TypedValue.COMPLEX_UNIT_SP);   // so 10:00 fits on a narrow phone
        TextView less = button("−", 22), more = button("+", 22);
        less.setPadding(0, 0, 0, 0); more.setPadding(0, 0, 0, 0);
        less.setBackground(outlined(look.card, 24)); more.setBackground(outlined(look.card, 24));
        less.setContentDescription("Shorter " + name); more.setContentDescription("Longer " + name);
        less.setOnClickListener(v -> change(key, -1)); more.setOnClickListener(v -> change(key, 1));
        r.addView(less, new LinearLayout.LayoutParams(dp(44), dp(44)));
        r.addView(value, new LinearLayout.LayoutParams(0, dp(44), 1));
        r.addView(more, new LinearLayout.LayoutParams(dp(44), dp(44)));
        c.addView(r, wide());
        parent.addView(c, new LinearLayout.LayoutParams(0, -2, 1));
        return value;
    }

    private TextView stat(LinearLayout stats, String name, String start) {
        LinearLayout c = column(0);
        TextView value = text(start, 26, look.text, true), label = text(name.toUpperCase(java.util.Locale.ROOT), 11, look.dim, false);
        value.setGravity(Gravity.CENTER); label.setGravity(Gravity.CENTER);
        label.setLetterSpacing(0.08f);
        c.addView(value, wide()); c.addView(label, wide());
        stats.addView(c, new LinearLayout.LayoutParams(0, -2, 1));
        return value;
    }

    private CheckBox check(String label, String key, boolean start) {
        CheckBox c = new CheckBox(this);
        c.setText(label); c.setTextSize(16); c.setTextColor(look.text);
        c.setButtonTintList(new ColorStateList(new int[][]{{android.R.attr.state_checked}, {}}, new int[]{look.run, look.dim}));
        c.setChecked(prefs.getBoolean(key, start));
        c.setOnCheckedChangeListener((v, on) -> prefs.edit().putBoolean(key, on).apply());
        return c;
    }

    private TextView text(String s, int size, int colour, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s); t.setTextSize(size); t.setTextColor(colour);
        if (bold) t.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        t.setFontFeatureSettings("tnum");
        return t;
    }

    private TextView button(String s, int size) {
        TextView t = text(s, size, look.text, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(8), dp(8), dp(8), dp(8)); t.setMinHeight(dp(52));
        t.setClickable(true); t.setFocusable(true);
        return t;
    }

    private GradientDrawable box(int colour, int radius) { GradientDrawable d = new GradientDrawable(); d.setColor(colour); d.setCornerRadius(dp(radius)); return d; }
    private GradientDrawable outlined(int colour, int radius) { GradientDrawable d = box(colour, radius); d.setStroke(dp(1), look.line); return d; }
    private LinearLayout column(int gap) { return line(LinearLayout.VERTICAL, gap); }
    private LinearLayout row(int gap) { return line(LinearLayout.HORIZONTAL, gap); }
    private LinearLayout line(int way, int gap) {
        LinearLayout l = new LinearLayout(this);
        l.setBaselineAligned(false);
        l.setOrientation(way); l.setShowDividers(LinearLayout.SHOW_DIVIDER_MIDDLE);
        GradientDrawable d = new GradientDrawable(); d.setSize(dp(gap), dp(gap)); l.setDividerDrawable(d);
        return l;
    }
    private static LinearLayout.LayoutParams wide() { return new LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT); }
    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
