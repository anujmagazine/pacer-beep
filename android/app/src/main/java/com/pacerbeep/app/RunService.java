package com.pacerbeep.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.media.AudioManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.os.VibrationAttributes;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.util.Log;

/**
 * Keeps the chimes going with the screen off. Between chimes it does nothing at all: one timer is set for the
 * next sound, the audio hardware is released, and the notification's clock is drawn by Android, not by us.
 * The wake lock keeps the processor from deep sleep (so chimes are never late) but leaves it idle.
 */
public class RunService extends Service {
    static final String START = "start", PAUSE = "pause", RESUME = "resume", STOP = "stop";
    static final int IDLE = 0, RUNNING = 1, PAUSED = 2;
    /** Safety net: a session left running by mistake ends by itself. */
    private static final long MAX_SESSION = 12 * 3600_000L;
    private static final String TAG = "PacerBeep";

    // Read by the screen, which lives in the same process and on the same thread.
    static int state = IDLE;
    static Schedule schedule;
    /** Japanese walking: the two halves are fast and slow walking, not running and walking. */
    static boolean walking;
    private static long zeroAt, pausedAt;
    static Runnable onChange;

    static long elapsed() { return state == PAUSED ? pausedAt : SystemClock.elapsedRealtime() - zeroAt; }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private Chimes chimes;
    private PowerManager.WakeLock lock;
    private SharedPreferences prefs;
    private boolean vibrate;
    private static final int WALKING_ROUNDS = 5;
    private long due;
    private final Runnable sound = this::sound;
    private final Runnable done = () -> { finish(); if (onChange != null) onChange.run(); };

    @Override public void onCreate() {
        prefs = getSharedPreferences("run", MODE_PRIVATE);
        chimes = new Chimes(getSystemService(AudioManager.class), handler);
        lock = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PacerBeep:run");
        lock.setReferenceCounted(false);
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel("run", "Timer running", NotificationManager.IMPORTANCE_LOW));
    }

    @Override public int onStartCommand(Intent intent, int flags, int id) {
        String action = intent == null ? null : intent.getAction();
        if (START.equals(action)) {
            load();
            zeroAt = SystemClock.elapsedRealtime() + Schedule.LEAD_IN + 300;
            state = RUNNING;
            due = -Schedule.LEAD_IN;
            begin();
        } else if (action == null && prefs.getLong("zeroAt", -1) >= 0 && prefs.getLong("zeroAt", -1) < SystemClock.elapsedRealtime()) {
            // Android closed and restarted us mid-run: carry on from the same clock.
            load();
            zeroAt = prefs.getLong("zeroAt", 0);
            state = RUNNING;
            due = schedule.next(elapsed());
            begin();
        } else if (PAUSE.equals(action) && state == RUNNING) {
            pausedAt = elapsed();
            state = PAUSED;
            rest();
            foreground();
        } else if (RESUME.equals(action) && state == PAUSED) {
            zeroAt = SystemClock.elapsedRealtime() - pausedAt;
            state = RUNNING;
            due = schedule.next(pausedAt);
            begin();
        } else if (STOP.equals(action) || state == IDLE) {
            finish();
        }
        if (onChange != null) onChange.run();
        return state == RUNNING ? START_STICKY : START_NOT_STICKY;
    }

    private void load() {
        walking = prefs.getBoolean("walking", false);
        schedule = new Schedule(prefs.getInt("run", 30), prefs.getInt("walk", 30), prefs.getBoolean("ticks", false), walking ? WALKING_ROUNDS : 0);
        vibrate = prefs.getBoolean("vibe", true);
    }

    private void begin() {
        prefs.edit().putLong("zeroAt", zeroAt).apply();
        foreground();
        lock.acquire(MAX_SESSION);
        setTimer();
    }

    private void setTimer() {
        handler.removeCallbacks(sound);
        handler.postDelayed(sound, Math.max(0, due - elapsed()));
    }

    private void sound() {
        long now = elapsed(), late = now - due;
        if (now > MAX_SESSION) { done.run(); return; }
        int kind = schedule.kind(due);
        if (Log.isLoggable(TAG, Log.DEBUG)) Log.d(TAG, "sound " + kind + " at " + due + " late " + late);
        if (kind == Schedule.DONE) {
            chimes.play(kind);
            if (vibrate) buzz(kind);
            handler.postDelayed(done, 3300);   // once the finishing chime has played
            return;
        }
        if (late < 1500) {
            chimes.play(kind);
            if (vibrate && kind != Schedule.TICK) buzz(kind);
        }
        due = schedule.next(late < 1500 ? due : now);
        setTimer();
    }

    private void buzz(int kind) {
        VibrationEffect effect = kind == Schedule.RUN
                ? VibrationEffect.createWaveform(new long[]{0, 120, 80, 120}, -1)
                : kind == Schedule.DONE ? VibrationEffect.createWaveform(new long[]{0, 400, 200, 400, 200, 400}, -1)
                : VibrationEffect.createOneShot(350, 255);
        Vibrator v = getSystemService(Vibrator.class);
        // The alarm type is the one Android still allows with the screen off.
        if (android.os.Build.VERSION.SDK_INT >= 33) v.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM));
        else v.vibrate(effect, new android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_ALARM).build());
    }

    /** Lets go of everything that uses power. */
    private void rest() {
        handler.removeCallbacks(sound);
        handler.removeCallbacks(done);
        chimes.stop();
        prefs.edit().remove("zeroAt").apply();
        if (lock.isHeld()) lock.release();
    }

    private void finish() {
        state = IDLE;
        rest();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override public void onDestroy() {
        handler.removeCallbacks(sound);
        handler.removeCallbacks(done);
        chimes.stop();
        if (lock.isHeld()) lock.release();
        state = IDLE;
    }

    private void foreground() {
        boolean running = state == RUNNING;
        Notification.Builder b = new Notification.Builder(this, "run")
                .setSmallIcon(R.drawable.ic_note)
                .setContentTitle(running ? "Pacer Beep is running" : "Pacer Beep is paused")
                .setContentText((walking ? "Fast " : "Run ") + clock(schedule.run / 1000) + (walking ? ", slow " : ", walk ") + clock(schedule.walk / 1000))
                .setOngoing(true).setCategory(Notification.CATEGORY_STOPWATCH).setVisibility(Notification.VISIBILITY_PUBLIC)
                .setShowWhen(running).setUsesChronometer(running)
                .setWhen(System.currentTimeMillis() - elapsed())
                .setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE))
                .addAction(running ? action("Pause", PAUSE) : action("Resume", RESUME));
        if (!running) b.addAction(action("Stop", STOP));   // only when paused, so one stray tap can't end a run
        if (android.os.Build.VERSION.SDK_INT >= 31) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        startForeground(1, b.build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
    }

    private Notification.Action action(String label, String what) {
        PendingIntent p = PendingIntent.getService(this, 0, new Intent(this, RunService.class).setAction(what), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Action.Builder((Icon) null, label, p).build();
    }

    static void send(Context c, String action) {
        Intent i = new Intent(c, RunService.class).setAction(action);
        if (START.equals(action)) c.startForegroundService(i); else c.startService(i);
    }

    static String clock(long s) {
        return s >= 3600 ? String.format(java.util.Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
                : String.format(java.util.Locale.ROOT, "%d:%02d", s / 60, s % 60);
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
