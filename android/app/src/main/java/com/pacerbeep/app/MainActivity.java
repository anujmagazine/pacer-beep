package com.pacerbeep.app;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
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
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/** The controls. The run itself lives in RunService, so this screen can be off or closed. */
public class MainActivity extends Activity {
    private static final int GREEN = 0xFF3DDC84, BLUE = 0xFF6EA8FF, AMBER = 0xFFFFB347, TEXT = 0xFFE3EAE5, DIM = 0xFF93A098, CARD = 0xFF151A17;
    private static final int[][] PRESETS = {{30, 30}, {60, 30}, {90, 30}, {240, 60}};

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable tick = this::tick;
    private SharedPreferences prefs;
    private LinearLayout setup, live, presets;
    private TextView runName, walkName, guide, japanese, runVal, walkVal, phase, count, next, total, interval, main, stop, allow;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        prefs = getSharedPreferences("run", MODE_PRIVATE);
        LinearLayout root = column(12);
        root.setPadding(dp(18), dp(12), dp(18), dp(16));
        root.addView(text("Pacer Beep", 26, TEXT, true));

        setup = column(12);
        presets = row(8);
        setup.addView(presets);
        japanese = button("Japanese walking   3:00 / 3:00", CARD, TEXT);
        japanese.setTextSize(17);
        japanese.setContentDescription("Japanese walking: 3 minutes fast, 3 minutes slow");
        japanese.setOnClickListener(v -> choose(180, 180, true));
        setup.addView(japanese, wide());
        runName = text("", 20, GREEN, true);
        walkName = text("", 20, BLUE, true);
        runVal = stepper(runName, "first interval", "run");
        walkVal = stepper(walkName, "second interval", "walk");
        setup.addView(check("Vibrate at each switch", "vibe", true));
        setup.addView(check("3-2-1 ticks before each switch", "ticks", false));
        allow = button("Allow running with the screen off", CARD, AMBER);
        allow.setTextSize(16);
        allow.setOnClickListener(v -> askBattery());
        setup.addView(allow);
        setup.addView(text("Before your run", 18, TEXT, true));
        guide = text("", 15, DIM, false);
        setup.addView(guide);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(setup);

        live = column(4);
        live.setGravity(Gravity.CENTER);
        phase = text("", 84, GREEN, true);
        count = text("", 72, GREEN, true);
        next = text("", 17, DIM, false);
        total = text("", 30, TEXT, true);
        interval = text("", 15, DIM, false);
        for (TextView t : new TextView[]{phase, count, next, total, interval}) { t.setGravity(Gravity.CENTER); live.addView(t, wide()); }
        total.setPadding(0, dp(36), 0, 0);

        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(live, new LinearLayout.LayoutParams(-1, 0, 1));
        stop = button("Hold to stop", CARD, TEXT);
        stop.setOnClickListener(v -> Toast.makeText(this, "Hold the button to stop", Toast.LENGTH_SHORT).show());
        stop.setOnLongClickListener(v -> { RunService.send(this, RunService.STOP); return true; });
        main = button("Start", GREEN, Color.BLACK);
        main.setOnClickListener(v -> press());
        root.addView(stop, wide());
        root.addView(main, wide());
        root.setOnApplyWindowInsetsListener((v, in) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets i = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                v.setPadding(dp(18) + i.left, dp(12) + i.top, dp(18) + i.right, dp(16) + i.bottom);
            }
            return in;
        });
        setContentView(root);
        showIntervals();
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

    private void refresh() {
        boolean idle = RunService.state == RunService.IDLE;
        ((View) setup.getParent()).setVisibility(idle ? View.VISIBLE : View.GONE);
        live.setVisibility(idle ? View.GONE : View.VISIBLE);
        stop.setVisibility(idle ? View.GONE : View.VISIBLE);
        allow.setVisibility(getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(getPackageName()) ? View.GONE : View.VISIBLE);
        boolean running = RunService.state == RunService.RUNNING;
        main.setText(idle ? "Start" : running ? "Pause" : "Resume");
        main.setTextColor(running ? TEXT : Color.BLACK);
        main.setBackground(box(running ? CARD : GREEN));   // no large bright area while running
        tick();
    }

    /** Draws once, then again when the next second starts. */
    private void tick() {
        handler.removeCallbacks(tick);
        if (RunService.state == RunService.IDLE) return;
        Schedule s = RunService.schedule;
        long t = RunService.elapsed();
        boolean paused = RunService.state == RunService.PAUSED, run = s.isRun(t);
        if (t < 0) {
            show(phase, "Ready", AMBER); show(count, "" + (-t + 999) / 1000, AMBER);
            show(next, (RunService.walking ? "Fast walking" : "Run") + " starts on the chime", DIM); show(total, "0:00", TEXT); show(interval, "", DIM);
        } else if (s.end > 0 && t >= s.end) {
            show(phase, "Done", GREEN); show(count, "", GREEN); show(next, "Well walked", DIM); show(total, RunService.clock(s.end / 1000), TEXT);
        } else {
            int colour = run ? GREEN : BLUE;
            long left = (s.left(t) + 999) / 1000;
            show(phase, paused ? "Paused" : RunService.walking ? (run ? "Fast" : "Slow") : run ? "Run" : "Walk", colour);
            show(count, left >= 60 ? RunService.clock(left) : "" + left, colour);
            show(next, "Next: " + (!run && s.end > 0 && t >= s.end - s.walk ? "finish" : run ? (RunService.walking ? "slow " : "walk ") + RunService.clock(s.walk / 1000)
                    : (RunService.walking ? "fast " : "run ") + RunService.clock(s.run / 1000)), DIM);
            show(total, RunService.clock(t / 1000), TEXT);
            show(interval, s.end > 0 ? "Round " + (t / s.cycle + 1) + " of " + s.end / s.cycle : "Interval " + (t / s.cycle + 1), DIM);
        }
        if (!paused) handler.postDelayed(tick, 1010 - Math.floorMod(t, 1000L));
    }

    private static void show(TextView v, String s, int colour) {
        if (!s.contentEquals(v.getText())) v.setText(s);
        if (v.getCurrentTextColor() != colour) v.setTextColor(colour);
    }

    @SuppressLint("BatteryLife")
    private void askBattery() {
        startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName())));
    }

    private void showIntervals() {
        int run = prefs.getInt("run", 30), walk = prefs.getInt("walk", 30);
        boolean walking = prefs.getBoolean("walking", false);
        runName.setText(walking ? "Fast" : "Run");
        walkName.setText(walking ? "Slow" : "Walk");
        japanese.setTextColor(walking ? Color.BLACK : TEXT);
        japanese.setBackground(box(walking ? TEXT : CARD));
        guide.setText("1. Turn the media volume up.\n2. Tap Start.\n3. Press the power button. The chimes carry on with the screen off.\n\n"
                + (walking ? "Rising chime = walk fast. Falling chime = walk slowly.\nFast means talking is hard. Slow means easy. It stops by itself after 5 rounds."
                : "Rising chime = run. Falling chime = walk.") + "\nEarphones and music work too: the music dips for each chime.");
        runVal.setText(RunService.clock(run));
        walkVal.setText(RunService.clock(walk));
        presets.removeAllViews();
        for (int[] p : PRESETS) {
            boolean on = !walking && p[0] == run && p[1] == walk;
            TextView b = button(RunService.clock(p[0]) + "\n" + RunService.clock(p[1]), on ? TEXT : CARD, on ? Color.BLACK : TEXT);
            b.setTextSize(15);
            b.setContentDescription("Run " + RunService.clock(p[0]) + ", walk " + RunService.clock(p[1]));
            b.setOnClickListener(v -> choose(p[0], p[1], false));
            presets.addView(b, new LinearLayout.LayoutParams(0, -2, 1));
        }
    }

    private void choose(int run, int walk, boolean walking) {
        prefs.edit().putInt("run", run).putInt("walk", walk).putBoolean("walking", walking).apply();
        showIntervals();
    }

    // ---- small view helpers ----
    private TextView stepper(TextView label, String name, String key) {
        LinearLayout r = row(10);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(14), dp(8), dp(8), dp(8));
        r.setBackground(box(CARD));
        TextView value = text("", 30, TEXT, true);
        value.setGravity(Gravity.CENTER);
        TextView less = button("−", 0xFF26302A, TEXT), more = button("+", 0xFF26302A, TEXT);
        less.setContentDescription("Shorter " + name); more.setContentDescription("Longer " + name);
        less.setOnClickListener(v -> change(key, -1)); more.setOnClickListener(v -> change(key, 1));
        r.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
        r.addView(less, new LinearLayout.LayoutParams(dp(52), dp(52)));
        r.addView(value, new LinearLayout.LayoutParams(dp(92), -2));
        r.addView(more, new LinearLayout.LayoutParams(dp(52), dp(52)));
        setup.addView(r, wide());
        return value;
    }

    private void change(String key, int way) {
        int v = prefs.getInt(key, 30), step = (way > 0 ? v : v - 1) < 60 ? 5 : 15;
        prefs.edit().putInt(key, Math.max(5, Math.min(600, v + way * step))).apply();
        showIntervals();
    }

    private CheckBox check(String label, String key, boolean start) {
        CheckBox c = new CheckBox(this);
        c.setText(label); c.setTextSize(16); c.setTextColor(TEXT);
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

    private TextView button(String s, int back, int colour) {
        TextView t = text(s, 22, colour, true);
        t.setGravity(Gravity.CENTER); t.setBackground(box(back));
        t.setPadding(dp(8), dp(12), dp(8), dp(12)); t.setMinHeight(dp(52));
        t.setClickable(true); t.setFocusable(true);
        return t;
    }

    private GradientDrawable box(int colour) { GradientDrawable d = new GradientDrawable(); d.setColor(colour); d.setCornerRadius(dp(16)); return d; }
    private LinearLayout column(int gap) { return line(LinearLayout.VERTICAL, gap); }
    private LinearLayout row(int gap) { return line(LinearLayout.HORIZONTAL, gap); }
    private LinearLayout line(int way, int gap) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(way); l.setShowDividers(LinearLayout.SHOW_DIVIDER_MIDDLE);
        GradientDrawable d = new GradientDrawable(); d.setSize(dp(gap), dp(gap)); l.setDividerDrawable(d);
        return l;
    }
    private static LinearLayout.LayoutParams wide() { return new LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT); }
    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
