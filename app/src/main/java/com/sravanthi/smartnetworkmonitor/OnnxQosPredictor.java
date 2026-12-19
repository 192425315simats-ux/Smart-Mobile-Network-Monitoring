
package com.sravanthi.smartnetworkmonitor;

import android.content.Context;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.FloatBuffer;
import java.util.Collections;

public class OnnxQosPredictor {

    private final OrtEnvironment environment;
    private final OrtSession session;

    private final double[] medians;
    private final String[] networkCategories;
    private final String[] classes;

    public static class Prediction {
        public final String label;
        public final double confidence;

        public Prediction(String label, double confidence) {
            this.label = label;
            this.confidence = confidence;
        }
    }

    public OnnxQosPredictor(Context context) throws Exception {

        environment = OrtEnvironment.getEnvironment();

        byte[] modelBytes = readAsset(
                context, "qos_random_forest.onnx"
        );

        session = environment.createSession(
                modelBytes,
                new OrtSession.SessionOptions()
        );

        JSONObject metadata = new JSONObject(
                readAssetText(context, "qos_model_metadata.json")
        );

        medians = readDoubleArray(
                metadata.getJSONArray("numeric_medians")
        );

        networkCategories = readStringArray(
                metadata.getJSONArray("network_categories")
        );

        classes = readStringArray(
                metadata.getJSONArray("classes")
        );

        if (medians.length != 5) {
            throw new IllegalStateException(
                    "Expected five numeric features."
            );
        }

        if (!session.getInputNames().contains("features")) {
            throw new IllegalStateException(
                    "ONNX input 'features' not found."
            );
        }

        if (!session.getOutputNames().contains("probabilities")) {
            throw new IllegalStateException(
                    "ONNX probabilities output not found."
            );
        }
    }

    public Prediction predict(
            String networkType,
            double downloadMbps,
            double uploadMbps,
            double latencyMs,
            double jitterMs,
            double probeFailurePercent
    ) throws Exception {

        double[] values = {
                downloadMbps,
                uploadMbps,
                latencyMs,
                jitterMs,
                probeFailurePercent
        };

        float[] input = new float[
                medians.length + networkCategories.length
        ];

        // Apply the same numeric imputation as training.
        for (int i = 0; i < medians.length; i++) {

            double value = values[i];

            if (!Double.isFinite(value)) {
                value = medians[i];
            }

            input[i] = (float) value;
        }

        // Apply the fitted OneHotEncoder categories.
        for (int i = 0; i < networkCategories.length; i++) {

            input[medians.length + i] =
                    networkCategories[i].equals(networkType)
                            ? 1.0f : 0.0f;
        }

        try (OnnxTensor tensor = OnnxTensor.createTensor(
                    environment,
                    FloatBuffer.wrap(input),
                    new long[]{1, input.length}
             );
             OrtSession.Result result = session.run(
                    Collections.singletonMap("features", tensor)
             )) {

            Object output = result.get("probabilities").get().getValue();

            float[][] probabilities = (float[][]) output;

            int bestIndex = 0;

            for (int i = 1; i < probabilities[0].length; i++) {
                if (probabilities[0][i] >
                        probabilities[0][bestIndex]) {
                    bestIndex = i;
                }
            }

            if (bestIndex >= classes.length) {
                throw new IllegalStateException(
                        "Model class and probability counts differ."
                );
            }

            return new Prediction(
                    classes[bestIndex],
                    probabilities[0][bestIndex] * 100.0
            );
        }
    }

    private static byte[] readAsset(
            Context context, String filename
    ) throws Exception {

        try (InputStream input =
                     context.getAssets().open(filename);
             ByteArrayOutputStream output =
                     new ByteArrayOutputStream()) {

            byte[] buffer = new byte[8192];
            int count;

            while ((count = input.read(buffer)) != -1) {
                output.write(buffer, 0, count);
            }

            return output.toByteArray();
        }
    }

    private static String readAssetText(
            Context context, String filename
    ) throws Exception {

        return new String(
                readAsset(context, filename),
                java.nio.charset.StandardCharsets.UTF_8
        );
    }

    private static double[] readDoubleArray(
            JSONArray array
    ) throws Exception {

        double[] values = new double[array.length()];

        for (int i = 0; i < array.length(); i++) {
            values[i] = array.getDouble(i);
        }

        return values;
    }

    private static String[] readStringArray(
            JSONArray array
    ) throws Exception {

        String[] values = new String[array.length()];

        for (int i = 0; i < array.length(); i++) {
            values[i] = array.getString(i);
        }

        return values;
    }

    public void close() throws Exception {
        session.close();
    }
}
