"""Isolate the foreground of listing images with the bundled U²-Net small model."""
import logging
from functools import lru_cache
from pathlib import Path

from PIL import Image

MODEL = Path("/opt/spinshot/u2netp.onnx")
MODEL_SIZE = (320, 320)
log = logging.getLogger(__name__)


@lru_cache(maxsize=1)
def model_session():
    if not MODEL.is_file():
        return None
    import onnxruntime as ort

    options = ort.SessionOptions()
    options.intra_op_num_threads = 2
    options.inter_op_num_threads = 1
    return ort.InferenceSession(str(MODEL), sess_options=options, providers=["CPUExecutionProvider"])


def white_background(image: Image.Image) -> Image.Image:
    try:
        session = model_session()
        if session is None:
            return image
        import numpy as np

        rgb = np.asarray(image.resize(MODEL_SIZE, Image.Resampling.BILINEAR), dtype=np.float32)
        rgb /= max(1, float(rgb.max()))
        normalized = (rgb - np.array([0.485, 0.456, 0.406], dtype=np.float32)) / np.array(
            [0.229, 0.224, 0.225], dtype=np.float32
        )
        (prediction,) = session.run(
            [session.get_outputs()[0].name], {session.get_inputs()[0].name: normalized.transpose(2, 0, 1)[None]}
        )
        foreground = prediction.squeeze()
        low, high = float(foreground.min()), float(foreground.max())
        if not np.isfinite(foreground).all() or high < 0.25 or high - low < 0.15:
            return image
        foreground = (foreground - low) / (high - low)
        coverage = float((foreground >= 0.5).mean())
        if not 0.01 <= coverage <= 0.94:
            return image
        opacity = np.clip((foreground - 0.18) / 0.64, 0, 1)
        mask = Image.fromarray(np.asarray(opacity * 255 + 0.5, dtype=np.uint8)).resize(
            image.size, Image.Resampling.BILINEAR
        )
        return Image.composite(image, Image.new("RGB", image.size, "white"), mask)
    except Exception as exc:
        log.warning("White background unavailable for output JPG: %s", exc)
        return image
