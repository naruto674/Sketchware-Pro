package com.besome.sketch.design;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;

import java.io.File;

import pro.sketchware.R;

/**
 * Foreground service that keeps Sketchware Pro's compiler (AAPT2, kotlinc, javac, D8)
 * alive at full CPU speed even when the user minimizes or switches apps.
 */
public class BackgroundBuildService extends Service {

    public static final String ACTION_START = "com.besome.sketch.design.BG_BUILD_START";
    public static final String ACTION_UPDATE = "com.besome.sketch.design.BG_BUILD_UPDATE";
    public static final String ACTION_STOP = "com.besome.sketch.design.BG_BUILD_STOP";
    public static final String ACTION_COMPLETE = "com.besome.sketch.design.BG_BUILD_COMPLETE";

    public static final String EXTRA_TITLE = "extra_title";
    public static final String EXTRA_TEXT = "extra_text";
    public static final String EXTRA_PROGRESS = "extra_progress";
    public static final String EXTRA_APK_PATH = "extra_apk_path";

    private static final String CHANNEL_ONGOING = "sw_bg_build_ongoing";
    private static final String CHANNEL_DONE = "sw_bg_build_done";
    private static final int NOTIFICATION_ID_ONGOING = 4101;
    private static final int NOTIFICATION_ID_DONE = 4102;

    private PowerManager.WakeLock wakeLock;
    private NotificationManager notificationManager;

    public static void start(Context context, String projectName) {
        try {
            Intent intent = new Intent(context, BackgroundBuildService.class);
            intent.setAction(ACTION_START);
            intent.putExtra(EXTRA_TITLE, "Compiling " + (projectName == null ? "Project" : projectName));
            intent.putExtra(EXTRA_TEXT, "Starting background build...");
            intent.putExtra(EXTRA_PROGRESS, 0);
            ContextCompat.startForegroundService(context.getApplicationContext(), intent);
        } catch (Throwable ignored) {
        }
    }

    public static void update(Context context, String projectName, String statusText, int progressPercent) {
        try {
            Intent intent = new Intent(context, BackgroundBuildService.class);
            intent.setAction(ACTION_UPDATE);
            intent.putExtra(EXTRA_TITLE, "Compiling " + (projectName == null ? "Project" : projectName));
            intent.putExtra(EXTRA_TEXT, statusText);
            intent.putExtra(EXTRA_PROGRESS, progressPercent);
            context.getApplicationContext().startService(intent);
        } catch (Throwable ignored) {
        }
    }

    public static void notifyApkReady(Context context, String projectName, String apkPath) {
        try {
            Intent intent = new Intent(context, BackgroundBuildService.class);
            intent.setAction(ACTION_COMPLETE);
            intent.putExtra(EXTRA_TITLE, (projectName == null ? "App" : projectName) + " Compiled");
            intent.putExtra(EXTRA_APK_PATH, apkPath);
            context.getApplicationContext().startService(intent);
        } catch (Throwable ignored) {
        }
    }

    public static void stop(Context context) {
        try {
            Intent intent = new Intent(context, BackgroundBuildService.class);
            intent.setAction(ACTION_STOP);
            context.getApplicationContext().startService(intent);
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        notificationManager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        ensureChannels();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) {
            stopSelfCleanly();
            return START_NOT_STICKY;
        }
        String action = intent.getAction();
        if (ACTION_START.equals(action)) {
            acquireWakeLock();
            String title = intent.getStringExtra(EXTRA_TITLE);
            String text = intent.getStringExtra(EXTRA_TEXT);
            int progress = intent.getIntExtra(EXTRA_PROGRESS, 0);
            startForeground(NOTIFICATION_ID_ONGOING, buildOngoingNotification(title, text, progress));
        } else if (ACTION_UPDATE.equals(action)) {
            String title = intent.getStringExtra(EXTRA_TITLE);
            String text = intent.getStringExtra(EXTRA_TEXT);
            int progress = intent.getIntExtra(EXTRA_PROGRESS, 0);
            if (notificationManager != null) {
                notificationManager.notify(NOTIFICATION_ID_ONGOING, buildOngoingNotification(title, text, progress));
            }
        } else if (ACTION_COMPLETE.equals(action)) {
            String title = intent.getStringExtra(EXTRA_TITLE);
            String apkPath = intent.getStringExtra(EXTRA_APK_PATH);
            showApkReadyNotification(title, apkPath);
            stopSelfCleanly();
        } else if (ACTION_STOP.equals(action)) {
            stopSelfCleanly();
        }
        return START_NOT_STICKY;
    }

    private Notification buildOngoingNotification(String title, String text, int progress) {
        Intent cancelIntent = new Intent("com.besome.sketch.design.ACTION_CANCEL_BUILD");
        PendingIntent cancelPi = PendingIntent.getBroadcast(
                this,
                0,
                cancelIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        boolean indeterminate = progress <= 0;
        return new NotificationCompat.Builder(this, CHANNEL_ONGOING)
                .setSmallIcon(R.drawable.ic_mtrl_code)
                .setContentTitle(title == null ? "Compiling in Background" : title)
                .setContentText(text == null ? "Building APK..." : text)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setProgress(100, Math.max(0, Math.min(100, progress)), indeterminate)
                .addAction(R.drawable.ic_cancel_white_96dp, "Cancel", cancelPi)
                .build();
    }

    private void showApkReadyNotification(String title, String apkPath) {
        if (notificationManager == null || apkPath == null) return;
        File apkFile = new File(apkPath);
        if (!apkFile.exists()) return;

        Intent installIntent = new Intent(Intent.ACTION_VIEW);
        Uri apkUri = FileProvider.getUriForFile(
                getApplicationContext(),
                getApplicationContext().getPackageName() + ".provider",
                apkFile
        );
        installIntent.setDataAndType(apkUri, "application/vnd.android.package-archive");
        installIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);

        PendingIntent installPi = PendingIntent.getActivity(
                this,
                1,
                installIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        Notification done = new NotificationCompat.Builder(this, CHANNEL_DONE)
                .setSmallIcon(R.drawable.ic_mtrl_run)
                .setContentTitle(title == null ? "Build Complete" : title)
                .setContentText("Tap to install APK")
                .setAutoCancel(true)
                .setContentIntent(installPi)
                .build();

        notificationManager.notify(NOTIFICATION_ID_DONE, done);
    }

    private void ensureChannels() {
        if (notificationManager == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;

        NotificationChannel ongoing = new NotificationChannel(
                CHANNEL_ONGOING,
                "Background App Compile",
                NotificationManager.IMPORTANCE_LOW
        );
        ongoing.setDescription("Keeps APK compilation running smoothly in the background");
        notificationManager.createNotificationChannel(ongoing);

        NotificationChannel done = new NotificationChannel(
                CHANNEL_DONE,
                "Build Complete",
                NotificationManager.IMPORTANCE_HIGH
        );
        done.setDescription("Notifies when background APK build is ready to install");
        notificationManager.createNotificationChannel(done);
    }

    private void acquireWakeLock() {
        try {
            if (wakeLock == null) {
                PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
                if (pm != null) {
                    wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SketchwarePro:BgCompileLock");
                }
            }
            if (wakeLock != null && !wakeLock.isHeld()) {
                wakeLock.acquire(15 * 60 * 1000L);
            }
        } catch (Throwable ignored) {
        }
    }

    private void releaseWakeLock() {
        try {
            if (wakeLock != null && wakeLock.isHeld()) {
                wakeLock.release();
            }
        } catch (Throwable ignored) {
        }
    }

    private void stopSelfCleanly() {
        releaseWakeLock();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override
    public void onDestroy() {
        releaseWakeLock();
        super.onDestroy();
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
