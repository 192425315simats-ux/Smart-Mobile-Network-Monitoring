package com.sravanthi.smartnetworkmonitor;
import android.content.Intent;
import android.os.Build;
import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.TrafficStats;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.TextView;

import com.github.mikephil.charting.charts.LineChart;
import com.github.mikephil.charting.charts.PieChart;
import com.github.mikephil.charting.components.XAxis;
import com.github.mikephil.charting.data.Entry;
import com.github.mikephil.charting.data.LineData;
import com.github.mikephil.charting.data.LineDataSet;
import com.github.mikephil.charting.data.PieData;
import com.github.mikephil.charting.data.PieDataSet;
import com.github.mikephil.charting.data.PieEntry;
import com.github.mikephil.charting.interfaces.datasets.ILineDataSet;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.Locale;
import java.util.Queue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {

    private TextView txtConnection, txtIp, txtDownload, txtUpload;
    private TextView txtLatency, txtJitter, txtPacketLoss;
    private TextView txtQos, txtTraffic;
    private TextView txtTcpLatency, txtTcpStatus;

    private LineChart chartSpeed, chartLatency, chartTcpLatency;
    private PieChart chartQos;

    private int speedSampleIndex = 0;
    private int latencySampleIndex = 0;
    private int tcpLatencySampleIndex = 0;

    private int goodCount = 0;
    private int fairCount = 0;
    private int poorCount = 0;

    private static final int MAX_GRAPH_POINTS = 30;

    private final Handler handler =
            new Handler(Looper.getMainLooper());

    private final ExecutorService probeExecutor =
            Executors.newSingleThreadExecutor();

    private final ExecutorService mlExecutor =
            Executors.newSingleThreadExecutor();

    private OnnxQosPredictor predictor;
    private volatile boolean modelReady = false;
    private String latestMlPrediction = "Waiting for prediction...";
private double latestMlConfidence = -1;

    private long previousRx = TrafficStats.getTotalRxBytes();
    private long previousTx = TrafficStats.getTotalTxBytes();
    private long previousSampleTime = System.currentTimeMillis();

    private double downloadMbps = 0;
    private double uploadMbps = 0;
    private double jitterMs = -1;
    private long lastLatency = -1;

    private boolean probeRunning = false;

    private static final int MAX_PROBES = 10;

    private static final String PROBE_URL =
            "https://connectivitycheck.gstatic.com/generate_204";

    private final Queue<Boolean> probeResults = new ArrayDeque<>();
    private final Queue<Long> latencyHistory = new ArrayDeque<>();

    private final Runnable monitorRunnable = new Runnable() {
        @Override
        public void run() {
            updateConnectionInfo();
            updateTrafficStats();
            runLatencyProbe();

            handler.postDelayed(this, 2000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
    requestPermissions(
            new String[]{android.Manifest.permission.POST_NOTIFICATIONS},
            101
    );
}

Intent serviceIntent = new Intent(this, NetworkMonitorService.class);

if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
    startForegroundService(serviceIntent);
} else {
    startService(serviceIntent);
}

        txtConnection = findViewById(R.id.txtConnection);
        txtIp = findViewById(R.id.txtIp);
        txtDownload = findViewById(R.id.txtDownload);
        txtUpload = findViewById(R.id.txtUpload);
        txtLatency = findViewById(R.id.txtLatency);
        txtJitter = findViewById(R.id.txtJitter);
        txtPacketLoss = findViewById(R.id.txtPacketLoss);
        txtQos = findViewById(R.id.txtQos);
        txtTraffic = findViewById(R.id.txtTraffic);

        chartSpeed = findViewById(R.id.chartSpeed);
        chartLatency = findViewById(R.id.chartLatency);
        chartQos = findViewById(R.id.chartQos);
        txtTcpLatency = findViewById(R.id.txtTcpLatency);
        txtTcpStatus = findViewById(R.id.txtTcpStatus);
        chartTcpLatency = findViewById(R.id.chartTcpLatency);

        setupCharts();

        txtQos.setText("ML QoS: Loading model...");

        loadMlModel();

        handler.post(monitorRunnable);
    }

    private void setupCharts() {

        setupLineChart(chartSpeed, "Download / Upload (Mbps)");
        chartSpeed.getAxisLeft().resetAxisMaximum();
        chartSpeed.getAxisLeft().setAxisMinimum(0f);
        chartSpeed.getAxisLeft().setSpaceTop(20f);
        chartSpeed.getAxisLeft().setLabelCount(6, false);
        setupLineChart(chartLatency, "HTTPS Latency / Jitter (ms)");
        chartLatency.getAxisLeft().setAxisMinimum(0f);
        chartLatency.getAxisLeft().resetAxisMaximum();
        chartLatency.getAxisRight().setEnabled(true);
        chartLatency.getAxisRight().setAxisMinimum(0f);
        chartLatency.getAxisRight().resetAxisMaximum();
        chartLatency.getAxisRight().setDrawGridLines(false);
        chartLatency.getAxisLeft().resetAxisMaximum();
        chartLatency.getAxisLeft().setSpaceTop(25f);
        chartLatency.getAxisLeft().setLabelCount(6, true);
        setupLineChart(chartTcpLatency, "TCP Connect Latency (ms)");

        chartQos.setUsePercentValues(true);
        chartQos.getDescription().setEnabled(false);
        chartQos.setDrawEntryLabels(true);
        chartQos.setEntryLabelColor(Color.BLACK);
        chartQos.setEntryLabelTextSize(12f);
        chartQos.setCenterText("ML QoS\nPredictions");
        chartQos.setCenterTextSize(15f);
        chartQos.setHoleRadius(45f);
        chartQos.getLegend().setEnabled(true);

        updateQosPieChart();
    }

    private void setupLineChart(
            LineChart chart, String descriptionText) {

        chart.getDescription().setText(descriptionText);
        chart.getDescription().setTextSize(10f);
        chart.setNoDataText("Collecting live measurements...");
        chart.setTouchEnabled(true);
        chart.setDragEnabled(true);
        chart.setScaleEnabled(true);
        chart.setPinchZoom(true);

        chart.getAxisRight().setEnabled(true);
        chart.getXAxis().setPosition(
                XAxis.XAxisPosition.BOTTOM);

        chart.getXAxis().setGranularity(1f);
        chart.getLegend().setEnabled(true);
        chart.getAxisLeft().setAxisMinimum(0f);
        chart.getAxisLeft().resetAxisMaximum();
        chart.getAxisLeft().setGranularity(50f);
        chart.getAxisLeft().setLabelCount(6, true);
    }

    private void addSpeedGraphPoint() {

        if (downloadMbps < 0 || uploadMbps < 0) return;

        LineData data = chartSpeed.getData();

        if (data == null) {
            data = new LineData();
        }

        LineDataSet downloadSet =
                findLineDataSet(data, "Download");

        if (downloadSet == null) {

            downloadSet = new LineDataSet(
                    new ArrayList<>(), "Download");

            downloadSet.setColor(Color.rgb(23, 107, 135));
            downloadSet.setCircleColor(Color.rgb(23, 107, 135));
            downloadSet.setLineWidth(2f);
            downloadSet.setCircleRadius(3f);
            downloadSet.setDrawValues(false);

            data.addDataSet(downloadSet);
        }

        LineDataSet uploadSet =
                findLineDataSet(data, "Upload");

        if (uploadSet == null) {

            uploadSet = new LineDataSet(
                    new ArrayList<>(), "Upload");

            uploadSet.setColor(Color.rgb(230, 126, 34));
            uploadSet.setCircleColor(Color.rgb(230, 126, 34));
            uploadSet.setLineWidth(2f);
            uploadSet.setCircleRadius(3f);
            uploadSet.setDrawValues(false);

            data.addDataSet(uploadSet);
        }

        data.addEntry(
                new Entry(speedSampleIndex, (float) downloadMbps),
                data.getDataSetCount() - 2);

        data.addEntry(
                new Entry(speedSampleIndex, (float) uploadMbps),
                data.getDataSetCount() - 1);

        trimLineData(downloadSet);
        trimLineData(uploadSet);

        speedSampleIndex++;

        chartSpeed.setData(data);
        chartSpeed.notifyDataSetChanged();
        chartSpeed.setVisibleXRangeMaximum(MAX_GRAPH_POINTS);
        chartSpeed.moveViewToX(speedSampleIndex);
        chartSpeed.invalidate();
    }

    private LineDataSet findLineDataSet(
            LineData data, String label) {

        for (ILineDataSet set : data.getDataSets()) {

            if (label.equals(set.getLabel())
                    && set instanceof LineDataSet) {

                return (LineDataSet) set;
            }
        }

        return null;
    }

    private void trimLineData(LineDataSet set) {

        while (set.getEntryCount() > MAX_GRAPH_POINTS) {
            set.removeFirst();
        }
    }

    private void addLatencyGraphPoint() {

        if (lastLatency < 0) return;

        LineData data = chartLatency.getData();

        if (data == null) {
            data = new LineData();
        }

        LineDataSet latencySet =
                findLineDataSet(data, "Latency");

        if (latencySet == null) {

            latencySet = new LineDataSet(
                    new ArrayList<>(), "Latency");

            latencySet.setColor(Color.rgb(192, 57, 43));
            latencySet.setCircleColor(Color.rgb(192, 57, 43));
            latencySet.setLineWidth(2f);
            latencySet.setDrawValues(false);

            data.addDataSet(latencySet);
        }

        android.util.Log.d("LATENCY_GRAPH", "Sample=" + latencySampleIndex + ", Latency=" + lastLatency + " ms");
        data.addEntry(
                new Entry(latencySampleIndex, (float) lastLatency),
                data.getDataSetCount() - 1);

        if (jitterMs >= 0) {

            LineDataSet jitterSet =
                    findLineDataSet(data, "Jitter");

            if (jitterSet == null) {

                jitterSet = new LineDataSet(
                        new ArrayList<>(), "Jitter");

                jitterSet.setColor(Color.rgb(39, 174, 96));
                jitterSet.setCircleColor(Color.rgb(39, 174, 96));
                jitterSet.setLineWidth(2f);
                jitterSet.setDrawValues(false);

                jitterSet.setAxisDependency(
                        com.github.mikephil.charting.components.YAxis.AxisDependency.RIGHT);
                data.addDataSet(jitterSet);
            }

            data.addEntry(
                    new Entry(latencySampleIndex, (float) jitterMs),
                    data.getDataSetCount() - 1);

            trimLineData(jitterSet);
        }

        trimLineData(latencySet);

        latencySampleIndex++;

        chartLatency.setData(data);
        chartLatency.notifyDataSetChanged();
        chartLatency.setVisibleXRangeMaximum(MAX_GRAPH_POINTS);
        chartLatency.moveViewToX(latencySampleIndex);
        chartLatency.invalidate();
    }

    private void addTcpLatencyGraphPoint(long tcpLatency) {

        if (tcpLatency < 0 || chartTcpLatency == null) return;

        LineData data = chartTcpLatency.getData();
        if (data == null) data = new LineData();

        LineDataSet tcpSet = findLineDataSet(data, "TCP Connect");

        if (tcpSet == null) {
            tcpSet = new LineDataSet(new ArrayList<>(), "TCP Connect");
            tcpSet.setColor(Color.rgb(52, 152, 219));
            tcpSet.setCircleColor(Color.rgb(52, 152, 219));
            tcpSet.setLineWidth(2f);
            tcpSet.setCircleRadius(3f);
            tcpSet.setDrawValues(false);
            data.addDataSet(tcpSet);
        }

        data.addEntry(
                new Entry(tcpLatencySampleIndex, (float) tcpLatency),
                data.getDataSetCount() - 1
        );

        trimLineData(tcpSet);
        tcpLatencySampleIndex++;

        chartTcpLatency.setData(data);
        chartTcpLatency.notifyDataSetChanged();
        chartTcpLatency.setVisibleXRangeMaximum(MAX_GRAPH_POINTS);
        chartTcpLatency.moveViewToX(tcpLatencySampleIndex);
        chartTcpLatency.invalidate();
    }

    private String getTcpLatencyStatus(long tcpLatency) {

        if (tcpLatency < 0) return "Unavailable";
        if (tcpLatency < 50) return "Excellent";
        if (tcpLatency <= 100) return "Good";
        if (tcpLatency <= 200) return "Fair";
        return "Poor";
    }

    private void recordMlPrediction(String label) {

        if (label == null) return;

        String value = label.trim().toLowerCase(Locale.US);

        if (value.contains("good")) {
            goodCount++;
        } else if (value.contains("fair")) {
            fairCount++;
        } else if (value.contains("poor")) {
            poorCount++;
        } else {
            return;
        }

        updateQosPieChart();
    }

    private void updateQosPieChart() {

        ArrayList<PieEntry> entries = new ArrayList<>();

        if (goodCount > 0) {
            entries.add(new PieEntry(goodCount, "Good"));
        }

        if (fairCount > 0) {
            entries.add(new PieEntry(fairCount, "Fair"));
        }

        if (poorCount > 0) {
            entries.add(new PieEntry(poorCount, "Poor"));
        }

        if (entries.isEmpty()) {

            chartQos.clear();
            chartQos.setNoDataText(
                    "Waiting for actual ML predictions...");
            chartQos.invalidate();

            return;
        }

        PieDataSet dataSet =
                new PieDataSet(entries, "Predicted QoS");

        ArrayList<Integer> colors = new ArrayList<>();

        for (PieEntry entry : entries) {

            if ("Good".equals(entry.getLabel())) {
                colors.add(Color.rgb(39, 174, 96));
            } else if ("Fair".equals(entry.getLabel())) {
                colors.add(Color.rgb(241, 196, 15));
            } else {
                colors.add(Color.rgb(231, 76, 60));
            }
        }

        dataSet.setColors(colors);
        dataSet.setSliceSpace(3f);
        dataSet.setValueTextSize(12f);
        dataSet.setValueTextColor(Color.BLACK);

        chartQos.setData(new PieData(dataSet));
        chartQos.setCenterText("ML QoS\nPredictions");
        chartQos.getDescription().setEnabled(false);
        chartQos.invalidate();
    }

    private void loadMlModel() {

        mlExecutor.execute(() -> {

            try {

                OnnxQosPredictor loadedPredictor =
                        new OnnxQosPredictor(this);

                runOnUiThread(() -> {

                    if (isFinishing() || isDestroyed()) {
                        try {
                            loadedPredictor.close();
                        } catch (Exception e) {
                            android.util.Log.e(
                                    "ML_MODEL", "Model closing failed", e);
                        }
                        return;
                    }

                    predictor = loadedPredictor;
                    modelReady = true;

                    txtQos.setText(
                            "ML QoS: Model ready. Collecting data...");
                });

            } catch (Exception e) {

                android.util.Log.e(
                        "ML_MODEL", "Model loading failed", e);

                runOnUiThread(() ->
                        txtQos.setText("ML QoS: Model loading failed"));
            }
        });
    }

    private void updateConnectionInfo() {

        ConnectivityManager cm =
                (ConnectivityManager)
                        getSystemService(Context.CONNECTIVITY_SERVICE);

        if (cm == null) return;

        Network activeNetwork = cm.getActiveNetwork();

        NetworkCapabilities caps = activeNetwork == null
                ? null : cm.getNetworkCapabilities(activeNetwork);

        if (caps == null) {
            txtConnection.setText("Offline");

        } else if (caps.hasTransport(
                NetworkCapabilities.TRANSPORT_WIFI)) {
            txtConnection.setText("Connected via Wi-Fi");

        } else if (caps.hasTransport(
                NetworkCapabilities.TRANSPORT_CELLULAR)) {
            txtConnection.setText("Connected via Mobile Data");

        } else if (caps.hasTransport(
                NetworkCapabilities.TRANSPORT_ETHERNET)) {
            txtConnection.setText("Connected via Ethernet");

        } else {
            txtConnection.setText("Connected - other network");
        }

        txtIp.setText("Local IPv4: " + getLocalIpv4());
    }

    private String getNetworkType() {

        ConnectivityManager cm =
                (ConnectivityManager)
                        getSystemService(Context.CONNECTIVITY_SERVICE);

        if (cm == null) return "Unknown";

        Network network = cm.getActiveNetwork();

        NetworkCapabilities caps = network == null
                ? null : cm.getNetworkCapabilities(network);

        if (caps == null) return "Offline";

        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
            return "Wi-Fi";
        }

        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
            return "Mobile Data";
        }

        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) {
            return "Ethernet";
        }

        return "Other";
    }

    private String getLocalIpv4() {

        try {

            for (NetworkInterface ni :
                    Collections.list(NetworkInterface.getNetworkInterfaces())) {

                if (!ni.isUp() || ni.isLoopback()) continue;

                for (InetAddress address :
                        Collections.list(ni.getInetAddresses())) {

                    if (address instanceof Inet4Address
                            && !address.isLoopbackAddress()) {
                        return address.getHostAddress();
                    }
                }
            }

        } catch (Exception e) {
            android.util.Log.e("NETWORK", "IP detection failed", e);
        }

        return "Unavailable";
    }

    private void updateTrafficStats() {

        long rx = TrafficStats.getTotalRxBytes();
        long tx = TrafficStats.getTotalTxBytes();

        long now = System.currentTimeMillis();

        if (rx == TrafficStats.UNSUPPORTED
                || tx == TrafficStats.UNSUPPORTED) {

            txtDownload.setText("N/A");
            txtUpload.setText("N/A");
            txtTraffic.setText("Traffic counters unavailable");

            downloadMbps = -1;
            uploadMbps = -1;
            return;
        }

        long elapsedMs = Math.max(1, now - previousSampleTime);

        long rxDelta = Math.max(0, rx - previousRx);
        long txDelta = Math.max(0, tx - previousTx);

        downloadMbps =
                (rxDelta * 8.0) / (elapsedMs * 1000.0);

        uploadMbps =
                (txDelta * 8.0) / (elapsedMs * 1000.0);

        txtDownload.setText(String.format(
                Locale.US, "%.2f Mbps", downloadMbps));

        txtUpload.setText(String.format(
                Locale.US, "%.2f Mbps", uploadMbps));

        txtTraffic.setText(String.format(
                Locale.US,
                "Device traffic totals\nReceived: %s\nTransmitted: %s",
                formatBytes(rx), formatBytes(tx)));

        previousRx = rx;
        previousTx = tx;
        previousSampleTime = now;

        addSpeedGraphPoint();
    }

    /*
     * Measures TCP connection time to the HTTPS host. DNS resolution is
     * performed before timing. Five connection samples are taken and the
     * median is returned. This is TCP connect latency, not ICMP ping.
     */
    private long measureTcpLatency() {

        final int sampleCount = 5;
        final int connectTimeoutMs = 1500;
        ArrayList<Long> samples = new ArrayList<>();

        try {
            String host = new URL(PROBE_URL).getHost();
            InetAddress address = InetAddress.getByName(host);

            for (int i = 0; i < sampleCount; i++) {
                Socket socket = new Socket();
                try {
                    long start = System.nanoTime();
                    socket.connect(new InetSocketAddress(address, 443), connectTimeoutMs);
                    long elapsed = (System.nanoTime() - start) / 1_000_000;
                    samples.add(elapsed);
                } catch (Exception sampleError) {
                    android.util.Log.w("TCP_LATENCY", "TCP sample " + (i + 1) + " failed", sampleError);
                } finally {
                    try { socket.close(); } catch (Exception ignored) { }
                }
            }
        } catch (Exception e) {
            android.util.Log.e("TCP_LATENCY", "Unable to resolve latency host", e);
        }

        if (samples.isEmpty()) return -1;
        Collections.sort(samples);
        int middle = samples.size() / 2;
        if (samples.size() % 2 == 1) return samples.get(middle);
        return (samples.get(middle - 1) + samples.get(middle)) / 2;
    }

    private void runLatencyProbe() {

        if (probeRunning) return;
        probeRunning = true;

        probeExecutor.execute(() -> {

            // TCP connection latency is measured separately from HTTPS timing.
            final long tcpLatency = measureTcpLatency();

            long start = System.nanoTime();
            long httpsLatency = -1;
            boolean success = false;
            HttpURLConnection connection = null;

            try {
                URL url = new URL(PROBE_URL);
                connection = (HttpURLConnection) url.openConnection();
                connection.setRequestMethod("GET");
                connection.setConnectTimeout(3000);
                connection.setReadTimeout(3000);
                connection.setUseCaches(false);
                connection.setInstanceFollowRedirects(false);

                int responseCode = connection.getResponseCode();
                if (responseCode >= 200 && responseCode < 400) {
                    httpsLatency = (System.nanoTime() - start) / 1_000_000;
                    success = true;
                }
            } catch (Exception e) {
                success = false;
                android.util.Log.w("HTTPS_PROBE", "HTTPS health check failed", e);
            } finally {
                if (connection != null) connection.disconnect();
            }

            final long result = httpsLatency;
            final boolean probeSuccess = success;

            runOnUiThread(() -> {
                probeResults.add(probeSuccess);
                if (probeResults.size() > MAX_PROBES) probeResults.poll();

                if (tcpLatency >= 0) {
                    txtTcpLatency.setText(
                            "TCP connect latency: " + tcpLatency + " ms");
                    txtTcpStatus.setText(
                            "Connection quality: " + getTcpLatencyStatus(tcpLatency));
                    addTcpLatencyGraphPoint(tcpLatency);
                } else {
                    txtTcpLatency.setText("TCP connect latency: Unavailable");
                    txtTcpStatus.setText(
                            "Connection quality: Could not establish TCP connection");
                }

                String httpsText = probeSuccess
                        ? "HTTPS health check: Success (" + result + " ms)"
                        : "HTTPS health check: Failed";
                txtLatency.setText(httpsText);

                /* Keep HTTPS latency as the input to existing QoS, ML, jitter,
                   graph and CSV logic because the model was trained on it. */
                if (probeSuccess) {
                    lastLatency = result;
                    latencyHistory.add(result);
                    if (latencyHistory.size() > MAX_PROBES) latencyHistory.poll();
                }

                updateJitter();
                updatePacketLoss();
                updateQos();
                addLatencyGraphPoint();
                predictMlQos();
                saveMeasurement();
                probeRunning = false;
            });
        });
    }

    private void updateJitter() {

        if (latencyHistory.size() < 2) {

            jitterMs = -1;

            txtJitter.setText(
                    "Jitter: Collecting samples...");

            return;
        }

        Long previous = null;

        long totalDifference = 0;
        int count = 0;

        for (Long current : latencyHistory) {

            if (previous != null) {

                totalDifference += Math.abs(current - previous);
                count++;
            }

            previous = current;
        }

        jitterMs = (double) totalDifference / count;

        txtJitter.setText(String.format(
                Locale.US, "Jitter: %.2f ms", jitterMs));
    }

    private double getProbeFailureRate() {

        if (probeResults.isEmpty()) return -1;

        int failed = 0;

        for (Boolean result : probeResults) {
            if (!result) failed++;
        }

        return failed * 100.0 / probeResults.size();
    }

    private void updatePacketLoss() {

        double failureRate = getProbeFailureRate();

        if (failureRate < 0) {

            txtPacketLoss.setText(
                    "Probe failure rate: Collecting...");

            return;
        }

        txtPacketLoss.setText(String.format(
                Locale.US,
                "Probe failure rate: %.1f%%",
                failureRate));
    }

    private String getQosLabel() {

        double failureRate = getProbeFailureRate();

        if (lastLatency < 0 || failureRate < 0) {
            return "Insufficient Data";
        }

        if (failureRate >= 20 || lastLatency > 180) {
            return "Poor";
        }

        if (failureRate >= 10 || lastLatency > 80) {
            return "Fair";
        }

        return "Good";
    }

    
private void updateQos() {

    String actualQos = getQosLabel();

    String mlText = latestMlPrediction;

    if (latestMlConfidence >= 0) {
        mlText += String.format(
                Locale.US,
                " (Confidence: %.1f%%)",
                latestMlConfidence
        );
    }

    txtQos.setText(
            "ACTUAL NETWORK QoS: " + actualQos
                    + "\nAI PREDICTED QoS: " + mlText
    );
}

private void predictMlQos() {

    if (!modelReady || predictor == null || lastLatency < 0) {
        return;
    }

    final String network = getNetworkType();
    final double download = downloadMbps;
    final double upload = uploadMbps;
    final double latency = lastLatency;
    final double jitter = jitterMs;
    final double failureRate = getProbeFailureRate();

    mlExecutor.execute(() -> {

        try {

            OnnxQosPredictor.Prediction prediction =
                    predictor.predict(
                            network,
                            download,
                            upload,
                            latency,
                            jitter,
                            failureRate
                    );

            runOnUiThread(() -> {

                if (isFinishing() || isDestroyed()) return;

                latestMlPrediction = prediction.label;
                latestMlConfidence = prediction.confidence;

                updateQos();

                recordMlPrediction(prediction.label);
            });

        } catch (Exception e) {

            android.util.Log.e(
                    "ML_PREDICTION",
                    "Prediction failed", e);

            runOnUiThread(() -> {
                latestMlPrediction = "Prediction failed";
                latestMlConfidence = -1;
                updateQos();
            });
        }
    });
}

private void saveMeasurement() {

    File file = new File(getFilesDir(), "qos_dataset.csv");

    boolean writeHeader = !file.exists() || file.length() == 0;

    String timestamp = new SimpleDateFormat(
            "yyyy-MM-dd HH:mm:ss", Locale.US
    ).format(new Date());

    double failureRate = getProbeFailureRate();

    String latencyValue = lastLatency >= 0
            ? String.valueOf(lastLatency) : "";

    String jitterValue = jitterMs >= 0
            ? String.format(Locale.US, "%.2f", jitterMs) : "";

    String failureValue = failureRate >= 0
            ? String.format(Locale.US, "%.2f", failureRate) : "";

    String downloadValue = downloadMbps >= 0
            ? String.format(Locale.US, "%.4f", downloadMbps) : "";

    String uploadValue = uploadMbps >= 0
            ? String.format(Locale.US, "%.4f", uploadMbps) : "";

    String row = String.join(",",
            timestamp,
            getNetworkType(),
            downloadValue,
            uploadValue,
            latencyValue,
            jitterValue,
            failureValue,
            getQosLabel());

    try (BufferedWriter writer =
                 new BufferedWriter(new FileWriter(file, true))) {

        if (writeHeader) {
            writer.write(
                    "Timestamp,NetworkType,DownloadMbps,UploadMbps,"
                    + "LatencyMs,JitterMs,ProbeFailurePercent,QoSLabel");
            writer.newLine();
        }

        writer.write(row);
        writer.newLine();

    } catch (Exception e) {
        android.util.Log.e(
                "QoS_DATASET",
                "Failed to save measurement", e);
    }
}

private String formatBytes(long bytes) {

    if (bytes < 1024) return bytes + " B";

    double kb = bytes / 1024.0;

    if (kb < 1024) {
        return String.format(Locale.US, "%.1f KB", kb);
    }

    double mb = kb / 1024.0;

    if (mb < 1024) {
        return String.format(Locale.US, "%.1f MB", mb);
    }

    return String.format(Locale.US, "%.2f GB", mb / 1024.0);
}

@Override
protected void onDestroy() {

    handler.removeCallbacks(monitorRunnable);

    probeExecutor.shutdownNow();
    mlExecutor.shutdownNow();

    if (predictor != null) {
        try {
            predictor.close();
        } catch (Exception e) {
            android.util.Log.e(
                    "ML_MODEL",
                    "Error closing ML model", e);
        }
    }

    super.onDestroy();
}
}
