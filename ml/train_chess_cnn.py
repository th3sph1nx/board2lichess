"""
Lightweight spatial-preserving 13-class chess square CNN trainer & INT8 TFLite exporter.

Preserves a 4x4 spatial feature grid before classification (via Flatten -> Dense(96))
so top-of-piece geometry (King cross vs. Queen coronet vs. Knight snout) is retained.

Usage:
    python3 ml/generate_dataset.py --out ml/dataset
    python3 ml/train_chess_cnn.py --data ml/dataset \
        --out app/src/main/assets/chess_piece_classifier.tflite
"""

import argparse
from pathlib import Path
import numpy as np
import tensorflow as tf

CLASS_NAMES = [
    "00_empty",
    "01_wP", "02_wN", "03_wB", "04_wR", "05_wQ", "06_wK",
    "07_bP", "08_bN", "09_bB", "10_bR", "11_bQ", "12_bK",
]


def build_spatial_chess_cnn(
    input_size: int = 64,
    num_classes: int = 13,
    export_batch_size: int | None = None,
) -> tf.keras.Model:
    inputs = tf.keras.Input(
        shape=(input_size, input_size, 3),
        batch_size=export_batch_size,
    )
    x = tf.keras.layers.Rescaling(1.0 / 255.0)(inputs)

    # First standard 3x3 conv captures fine edge/silhouette primitives
    x = tf.keras.layers.Conv2D(24, 3, padding="same", use_bias=False)(x)
    x = tf.keras.layers.BatchNormalization()(x)
    x = tf.keras.layers.ReLU()(x)
    x = tf.keras.layers.MaxPooling2D(2)(x)  # 32x32

    for filters in (48, 64, 96):
        x = tf.keras.layers.SeparableConv2D(filters, 3, padding="same", use_bias=False)(x)
        x = tf.keras.layers.BatchNormalization()(x)
        x = tf.keras.layers.ReLU()(x)
        x = tf.keras.layers.MaxPooling2D(2)(x)  # 16 -> 8 -> 4x4x96

    x = tf.keras.layers.Flatten()(x)  # 1536 dims preserving 4x4 spatial layout
    x = tf.keras.layers.Dropout(0.25)(x)
    x = tf.keras.layers.Dense(96, activation="relu")(x)
    x = tf.keras.layers.Dropout(0.20)(x)
    outputs = tf.keras.layers.Dense(num_classes, activation="softmax")(x)
    return tf.keras.Model(inputs, outputs)


def evaluate_tflite_accuracy(
    tflite_bytes: bytes,
    val_ds: tf.data.Dataset,
    batch_size: int = 64,
) -> float:
    interpreter = tf.lite.Interpreter(model_content=tflite_bytes)
    interpreter.allocate_tensors()
    in_det = interpreter.get_input_details()[0]
    out_det = interpreter.get_output_details()[0]

    correct = 0
    total = 0
    for images, labels in val_ds:
        imgs_np = images.numpy().astype(np.uint8)
        lbls_np = labels.numpy()
        n = imgs_np.shape[0]
        if n < batch_size:
            pad = np.zeros((batch_size - n,) + imgs_np.shape[1:], dtype=np.uint8)
            batch_in = np.concatenate([imgs_np, pad], axis=0)
        else:
            batch_in = imgs_np[:batch_size]

        interpreter.set_tensor(in_det["index"], batch_in)
        interpreter.invoke()
        preds = np.argmax(interpreter.get_tensor(out_det["index"])[:n], axis=1)
        correct += int(np.sum(preds == lbls_np[:n]))
        total += n

    return correct / max(1, total)


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--data", type=Path, required=True)
    parser.add_argument(
        "--out",
        type=Path,
        default=Path("app/src/main/assets/chess_piece_classifier.tflite"),
    )
    parser.add_argument("--epochs", type=int, default=28)
    parser.add_argument("--img-size", type=int, default=64)
    args = parser.parse_args()

    train_ds = tf.keras.utils.image_dataset_from_directory(
        args.data,
        class_names=CLASS_NAMES,
        image_size=(args.img_size, args.img_size),
        batch_size=64,
        validation_split=0.15,
        subset="training",
        seed=42,
    ).prefetch(tf.data.AUTOTUNE)

    val_ds = tf.keras.utils.image_dataset_from_directory(
        args.data,
        class_names=CLASS_NAMES,
        image_size=(args.img_size, args.img_size),
        batch_size=64,
        validation_split=0.15,
        subset="validation",
        seed=42,
    ).prefetch(tf.data.AUTOTUNE)

    model = build_spatial_chess_cnn(args.img_size, len(CLASS_NAMES), export_batch_size=None)
    model.compile(
        optimizer=tf.keras.optimizers.Adam(1.5e-3),
        loss="sparse_categorical_crossentropy",
        metrics=["accuracy"],
    )
    callbacks = [
        tf.keras.callbacks.ReduceLROnPlateau(
            monitor="val_loss", factor=0.5, patience=3, min_lr=1e-4
        ),
        tf.keras.callbacks.EarlyStopping(
            monitor="val_accuracy", patience=6, restore_best_weights=True
        ),
    ]
    model.fit(train_ds, validation_data=val_ds, epochs=args.epochs, callbacks=callbacks)

    # Copy trained weights into fixed batch_size=64 export model for single-pass Android inference
    export_model = build_spatial_chess_cnn(args.img_size, len(CLASS_NAMES), export_batch_size=64)
    export_model.set_weights(model.get_weights())

    def representative_data_gen():
        for images, _ in train_ds.take(10):
            imgs = images.numpy().astype(np.float32)
            if imgs.shape[0] == 64:
                yield [imgs]

    converter = tf.lite.TFLiteConverter.from_keras_model(export_model)
    converter.optimizations = [tf.lite.Optimize.DEFAULT]
    converter.representative_dataset = representative_data_gen
    converter.target_spec.supported_ops = [tf.lite.OpsSet.TFLITE_BUILTINS_INT8]
    converter.inference_input_type = tf.uint8
    converter.inference_output_type = tf.uint8

    tflite_model = converter.convert()
    args.out.parent.mkdir(parents=True, exist_ok=True)
    args.out.write_bytes(tflite_model)

    quant_acc = evaluate_tflite_accuracy(tflite_model, val_ds, batch_size=64)
    print(
        f"Exported quantized model ({len(tflite_model) / 1024:.1f} KB) to {args.out} "
        f"| INT8 val accuracy: {quant_acc * 100:.2f}%"
    )


if __name__ == "__main__":
    main()
