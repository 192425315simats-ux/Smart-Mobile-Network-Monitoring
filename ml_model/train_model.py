
import os
import pandas as pd
import joblib

from sklearn.model_selection import train_test_split
from sklearn.compose import ColumnTransformer
from sklearn.pipeline import Pipeline
from sklearn.preprocessing import OneHotEncoder
from sklearn.impute import SimpleImputer
from sklearn.ensemble import RandomForestClassifier
from sklearn.metrics import (
    accuracy_score,
    classification_report,
    confusion_matrix
)

# ==========================================
# 1. PROJECT PATHS
# ==========================================

BASE_DIR = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))

DATA_PATH = os.path.join(BASE_DIR, "qos_dataset.csv")
OUTPUT_DIR = os.path.join(BASE_DIR, "ml_model", "outputs")

os.makedirs(OUTPUT_DIR, exist_ok=True)

MODEL_PATH = os.path.join(OUTPUT_DIR, "qos_random_forest.pkl")
METRICS_PATH = os.path.join(OUTPUT_DIR, "model_metrics.txt")

# ==========================================
# 2. LOAD DATASET
# ==========================================

print("\nLoading QoS dataset...")

if not os.path.exists(DATA_PATH):
    raise FileNotFoundError(f"Dataset not found: {DATA_PATH}")

df = pd.read_csv(DATA_PATH, encoding="utf-16")

print("Dataset loaded successfully!")
print("Total records:", len(df))

# ==========================================
# 3. CHECK REQUIRED COLUMNS
# ==========================================

features = [
    "NetworkType",
    "DownloadMbps",
    "UploadMbps",
    "LatencyMs",
    "JitterMs",
    "ProbeFailurePercent"
]

target = "QoSLabel"

required_columns = features + [target]

missing_columns = [
    col for col in required_columns if col not in df.columns
]

if missing_columns:
    raise ValueError(f"Missing columns: {missing_columns}")

# ==========================================
# 4. DATA CLEANING
# ==========================================

df = df.dropna(subset=[target]).copy()

# Remove invalid target labels
df[target] = df[target].astype(str).str.strip()
df = df[df[target].isin(["Good", "Fair", "Poor"])]

if df.empty:
    raise ValueError("No valid QoS records found.")

X = df[features].copy()
y = df[target].copy()

# Convert numerical features into numbers
numeric_features = [
    "DownloadMbps",
    "UploadMbps",
    "LatencyMs",
    "JitterMs",
    "ProbeFailurePercent"
]

for col in numeric_features:
    X[col] = pd.to_numeric(X[col], errors="coerce")

X["NetworkType"] = X["NetworkType"].fillna("Unknown").astype(str)

# Remove rows with no usable feature values
X[numeric_features] = X[numeric_features].replace(
    [float("inf"), float("-inf")], float("nan")
)

valid_rows = X[numeric_features].notna().any(axis=1)

X = X.loc[valid_rows].copy()
y = y.loc[valid_rows].copy()

print("\nCleaned records:", len(X))
print("\nQoS class distribution:")
print(y.value_counts())

# ==========================================
# 5. PREPROCESSING
# ==========================================

numeric_transformer = Pipeline([
    ("imputer", SimpleImputer(strategy="median"))
])

categorical_transformer = Pipeline([
    ("imputer", SimpleImputer(strategy="most_frequent")),
    ("encoder", OneHotEncoder(handle_unknown="ignore"))
])

preprocessor = ColumnTransformer([
    ("numeric", numeric_transformer, numeric_features),
    ("categorical", categorical_transformer, ["NetworkType"])
])

# ==========================================
# 6. RANDOM FOREST CLASSIFIER
# ==========================================

classifier = RandomForestClassifier(
    n_estimators=200,
    max_depth=8,
    min_samples_leaf=2,
    class_weight="balanced",
    random_state=42
)

model = Pipeline([
    ("preprocessor", preprocessor),
    ("classifier", classifier)
])

# ==========================================
# 7. TRAIN AND TEST SPLIT
# ==========================================

class_counts = y.value_counts()

if len(class_counts) < 2:
    raise ValueError("At least two QoS classes are required.")

if class_counts.min() < 2:
    raise ValueError(
        "Each QoS class needs at least 2 records for stratified splitting."
    )

X_train, X_test, y_train, y_test = train_test_split(
    X,
    y,
    test_size=0.20,
    random_state=42,
    stratify=y
)

print("\nTraining records:", len(X_train))
print("Testing records:", len(X_test))

# ==========================================
# 8. TRAIN MODEL
# ==========================================

print("\nTraining Random Forest model...")

model.fit(X_train, y_train)

print("Training completed!")

# ==========================================
# 9. MODEL EVALUATION
# ==========================================

predictions = model.predict(X_test)

accuracy = accuracy_score(y_test, predictions)

report = classification_report(
    y_test,
    predictions,
    zero_division=0
)

matrix = confusion_matrix(
    y_test,
    predictions,
    labels=["Good", "Fair", "Poor"]
)

print("\n================================")
print("       MODEL PERFORMANCE")
print("================================")

print(f"\nAccuracy: {accuracy * 100:.2f}%")

print("\nClassification Report:")
print(report)

print("\nConfusion Matrix (Good, Fair, Poor):")
print(matrix)

# ==========================================
# 10. SAVE TRAINED MODEL
# ==========================================

joblib.dump(model, MODEL_PATH)

print("\nModel saved successfully!")
print("Model location:", MODEL_PATH)

# ==========================================
# 11. SAVE PERFORMANCE METRICS
# ==========================================

with open(METRICS_PATH, "w", encoding="utf-8") as file:

    file.write("SMART MOBILE NETWORK MONITORING SYSTEM\n")
    file.write("RANDOM FOREST QoS CLASSIFICATION REPORT\n\n")

    file.write(f"Total records: {len(X)}\n")
    file.write(f"Training records: {len(X_train)}\n")
    file.write(f"Testing records: {len(X_test)}\n")

    file.write(f"\nAccuracy: {accuracy * 100:.2f}%\n")

    file.write("\nClassification Report:\n")
    file.write(report)

    file.write("\nConfusion Matrix:\n")
    file.write(str(matrix))

print("Metrics saved successfully!")
print("Metrics location:", METRICS_PATH)

# ==========================================
# 12. FINAL RESULT
# ==========================================

print("\n================================")
print("       TRAINING SUCCESSFUL")
print("================================")
