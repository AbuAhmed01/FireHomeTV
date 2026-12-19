package com.farhan.firehome;

import android.app.Notification;
import android.app.Service;
import android.content.Intent;
import android.os.IBinder;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Locale;

/**
 * Fire OS 5 will not let another app be the default Home. So this service watches the
 * system log, and when Amazon's launcher is started by a HOME press, it brings
 * MainActivity back to the front. Needs: adb shell pm grant com.farhan.firehome android.permission.READ_LOGS
 */
public class LogWatcherService extends Service {

    /** Set by MainActivity so that opening Amazon's home on purpose is not grabbed back. */
    public static volatile long suppressUntil = 0;

    private Thread worker;
    private long since;

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Notification n = new Notification.Builder(this)
                .setSmallIcon(android.R.drawable.ic_menu_info_details)
                .setContentTitle("FireHome")
                .setContentText("Home watcher running")
                .build();
        startForeground(1, n);

        if (worker == null || !worker.isAlive()) {
            worker = new Thread(new Runnable() {
                @Override
                public void run() {
                    watch();
                }
            }, "firehome-log");
            worker.setDaemon(true);
            worker.start();
        }
        return START_STICKY;
    }

    private void watch() {
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy MM-dd HH:mm:ss.SSS", Locale.US);
        while (true) {
            Process p = null;
            try {
                since = System.currentTimeMillis();
                int year = Calendar.getInstance().get(Calendar.YEAR);
                p = Runtime.getRuntime().exec(
                        new String[]{"logcat", "-v", "time", "ActivityManager:I", "*:S"});
                BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()), 8192);
                String line;
                while ((line = r.readLine()) != null) {
                    if (!line.contains("START") || !line.contains("category.HOME")) continue;
                    if (line.length() < 18) continue;
                    long t;
                    try {
                        t = fmt.parse(year + " " + line.substring(0, 18)).getTime();
                    } catch (Exception e) {
                        continue;
                    }
                    if (t < since - 1000) continue;                 // old line replayed from the log buffer
                    if (System.currentTimeMillis() < suppressUntil) continue;
                    since = Math.max(since, t + 1);
                    grabHome();
                }
            } catch (Exception ignored) {
            } finally {
                if (p != null) p.destroy();
            }
            try {
                Thread.sleep(3000);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    private void grabHome() {
        Intent i = new Intent(this, MainActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
        startActivity(i);
    }
}
