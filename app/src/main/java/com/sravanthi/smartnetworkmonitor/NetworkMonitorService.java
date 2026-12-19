
package com.sravanthi.smartnetworkmonitor;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import androidx.core.app.NotificationCompat;

import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class NetworkMonitorService extends Service {

    private static final String CHANNEL_ID = "network_monitor_channel";
    private static final int NOTIFICATION_ID = 1001;
    private static final int ALERT_ID = 1002;

    private static final String PROBE_URL =
            "https://connectivitycheck.gstatic.com/generate_204";

    private final Handler handler = new Handler(Looper.getMainLooper());

    private final ExecutorService executor =
            Executors.newSingleThreadExecutor();

    private boolean probeRunning = false;
    private boolean poorAlertSent = false;

    private long lastLatency = -1;

    private final Runnable monitorRunnable = new Runnable() {
        @Override
        public void run() {
            checkNetworkQuality();
            handler.postDelayed(this, 10000);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();

        createNotificationChannel();

        startForeground(
                NOTIFICATION_ID,
                createServiceNotification()
        );

        handler.post(monitorRunnable);
    }

    private void checkNetworkQuality() {

        if (probeRunning) return;

        probeRunning = true;

        executor.execute(() -> {

            long start = System.nanoTime();
            long latency = -1;
            boolean success = false;

            HttpURLConnection connection = null;

            try {
                URL url = new URL(PROBE_URL);

                connection = (HttpURLConnection) url.openConnection();
                connection.setRequestMethod("GET");
                connection.setConnectTimeout(4000);
                connection.setReadTimeout(4000);
                connection.setUseCaches(false);

                int response = connection.getResponseCode();

                if (response >= 200 && response < 400) {
                    latency = (System.nanoTime() - start) / 1000000;
                    success = true;
                }

            } catch (Exception e) {
                android.util.Log.e("NETWORK_SERVICE",
                        "Network probe failed", e);

            } finally {
                if (connection != null) {
                    connection.disconnect();
                }
            }

            final long measuredLatency = latency;
            final boolean probeSuccess = success;

            handler.post(() -> {
                probeRunning = false;
                evaluateNetwork(measuredLatency, probeSuccess);
            });
        });
    }

    private void evaluateNetwork(long latency, boolean success) {

        if (success) {
            lastLatency = latency;
        }

        boolean poor = !success || lastLatency > 180;

        if (poor && !poorAlertSent) {
            poorAlertSent = true;
            showPoorNetworkNotification(success);
        }

        if (!poor && poorAlertSent) {
            poorAlertSent = false;
            showRecoveredNotification();
        }
    }

    private Notification createServiceNotification() {

        Intent intent = new Intent(this, MainActivity.class);

        PendingIntent pendingIntent = PendingIntent.getActivity(
                this,
                0,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT |
                        (Build.VERSION.SDK_INT >= 23
                                ? PendingIntent.FLAG_IMMUTABLE : 0)
        );

        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle("Smart Network Monitor")
                .setContentText("Monitoring network quality...")
                .setContentIntent(pendingIntent)
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .build();
    }

    private void showPoorNetworkNotification(boolean success) {

        String details = success
                ? "High latency detected: " + lastLatency + " ms"
                : "Network connection probe failed.";

        showAlert(
                "Poor Network Detected!",
                details + " Your network performance is degraded."
        );
    }

    private void showRecoveredNotification() {

        showAlert(
                "Network Recovered",
                "Your network connection quality has improved."
        );
    }

    private void showAlert(String title, String message) {

        Notification notification =
                new NotificationCompat.Builder(this, CHANNEL_ID)
                        .setSmallIcon(android.R.drawable.stat_notify_error)
                        .setContentTitle(title)
                        .setContentText(message)
                        .setStyle(new NotificationCompat.BigTextStyle()
                                .bigText(message))
                        .setPriority(NotificationCompat.PRIORITY_HIGH)
                        .setAutoCancel(true)
                        .build();

        NotificationManager manager =
                (NotificationManager)
                        getSystemService(Context.NOTIFICATION_SERVICE);

        if (manager != null) {
            manager.notify(ALERT_ID, notification);
        }
    }

    private void createNotificationChannel() {

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {

            NotificationChannel channel =
                    new NotificationChannel(
                            CHANNEL_ID,
                            "Network Monitoring Alerts",
                            NotificationManager.IMPORTANCE_HIGH
                    );

            channel.setDescription(
                    "Alerts for poor network quality and recovery");

            NotificationManager manager =
                    getSystemService(NotificationManager.class);

            if (manager != null) {
                manager.createNotificationChannel(channel);
            }
        }
    }

    @Override
    public int onStartCommand(
            Intent intent, int flags, int startId) {

        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {

        handler.removeCallbacks(monitorRunnable);
        executor.shutdownNow();

        super.onDestroy();
    }
}
