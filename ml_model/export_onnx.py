
import os
import json
import joblib

from skl2onnx import convert_sklearn
from skl2onnx.common.data_types import FloatTensorType

BASE_DIR = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))

MODEL_PATH = os.path.join(
    BASE_DIR, "ml_model", "outputs", "qos_random_forest.pkl"
)

ASSET_DIR = os.path.join(
    BASE_DIR, "app", "src", "main", "assets"
)

os.makedirs(ASSET_DIR, exist_ok=True)

ONNX_PATH = os.path.join(ASSET_DIR, "qos_random_forest.onnx")
META_PATH = os.path.join(ASSET_DIR, "qos_model_metadata.json")

print("Loading trained pipeline...")
pipeline = joblib.load(MODEL_PATH)

# Extract the fitted preprocessing components
preprocessor = pipeline.named_steps["preprocessor"]
classifier = pipeline.named_steps["classifier"]

numeric_pipeline = preprocessor.named_transformers_["numeric"]
numeric_imputer = numeric_pipeline.named_steps["imputer"]

categorical_pipeline = preprocessor.named_transformers_["categorical"]
categorical_imputer = categorical_pipeline.named_steps["imputer"]
encoder = categorical_pipeline.named_steps["encoder"]

# Values learned during original training
medians = [float(x) for x in numeric_imputer.statistics_]
network_categories = [
    str(x) for x in encoder.categories_[0]
]
network_default = str(categorical_imputer.statistics_[0])

classes = [str(x) for x in classifier.classes_]

# ColumnTransformer order: 5 numeric values, then one-hot network type
input_size = len(medians) + len(network_categories)

print("Numeric medians:", medians)
print("Network categories:", network_categories)
print("Network default:", network_default)
print("Class labels:", classes)
print("ONNX input features:", input_size)

# Export only the fitted Random Forest classifier
onnx_model = convert_sklearn(
    classifier,
    initial_types=[
        ("features", FloatTensorType([None, input_size]))
    ],
    target_opset=17,
    options={
        id(classifier): {"zipmap": False}
    }
)

with open(ONNX_PATH, "wb") as f:
    f.write(onnx_model.SerializeToString())

metadata = {
    "numeric_features": [
        "DownloadMbps",
        "UploadMbps",
        "LatencyMs",
        "JitterMs",
        "ProbeFailurePercent"
    ],
    "numeric_medians": medians,
    "network_categories": network_categories,
    "network_default": network_default,
    "classes": classes,
    "input_size": input_size
}

with open(META_PATH, "w", encoding="utf-8") as f:
    json.dump(metadata, f, indent=4)

print("\nONNX export successful!")
print("Model:", ONNX_PATH)
print("Metadata:", META_PATH)
print("ONNX inputs:", [x.name for x in onnx_model.graph.input])
print("ONNX outputs:", [x.name for x in onnx_model.graph.output])
