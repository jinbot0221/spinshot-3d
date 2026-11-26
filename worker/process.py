"""Process immutable photos into a new, unpublished result directory."""
import argparse
import json
import os
import shutil
import subprocess
from pathlib import Path
from zipfile import ZipFile, ZIP_DEFLATED

import cv2
import numpy as np
from PIL import Image, ImageOps


def renditions(path, rect=None):
    with Image.open(path) as source:
        image = ImageOps.exif_transpose(source).convert("RGB")
    pixels = np.asarray(image).copy()
    if rect is not None:
        x, y, w, h = rect
        height, width = pixels.shape[:2]
        if min(x, y) < 0 or min(w, h) < 1 or x + w > width or y + h > height:
            raise ValueError("Price tag rectangle is outside the oriented image")
        mask = np.zeros((height, width), dtype=np.uint8)
        mask[y:y+h, x:x+w] = 255
        filled = cv2.inpaint(pixels, mask, 3, cv2.INPAINT_TELEA)
        pixels[mask != 0] = filled[mask != 0]

    # Only remove light, neutral regions connected to the image border.
    light = (pixels.min(2) >= 175) & (np.ptp(pixels, axis=2) <= 24)
    _, labels = cv2.connectedComponents(light.astype(np.uint8), connectivity=4)
    edge = np.unique(np.concatenate((labels[0], labels[-1], labels[:, 0], labels[:, -1])))
    background = np.isin(labels, edge[edge != 0])
    white = pixels.copy()
    white[background] = 255
    transparent = np.dstack((pixels, (~background).astype(np.uint8) * 255))
    return Image.fromarray(white), Image.fromarray(transparent)


def run(*args):
    subprocess.run([str(arg) for arg in args], check=True)


def reconstruct(source, work, output):
    work.mkdir()
    database = work / "colmap.db"
    sparse = work / "sparse"
    dense = work / "dense"
    sparse.mkdir()
    colmap = os.environ.get("SPINSHOT_COLMAP", "colmap")
    run(colmap, "feature_extractor", "--database_path", database, "--image_path", source)
    print("PROGRESS 69", flush=True)
    run(colmap, "exhaustive_matcher", "--database_path", database)
    print("PROGRESS 72", flush=True)
    run(colmap, "mapper", "--database_path", database, "--image_path", source, "--output_path", sparse)
    models = [p for p in sparse.iterdir() if (p / "images.bin").is_file()]
    if not models:
        raise RuntimeError("COLMAP found no camera solution")
    model = max(models, key=lambda p: int.from_bytes((p / "images.bin").read_bytes()[:8], "little"))
    run(colmap, "image_undistorter", "--image_path", source, "--input_path", model, "--output_path", dense)
    print("PROGRESS 76", flush=True)
    run(colmap, "patch_match_stereo", "--workspace_path", dense)
    run(colmap, "stereo_fusion", "--workspace_path", dense, "--input_type", "geometric", "--output_path", dense / "fused.ply")
    print("PROGRESS 84", flush=True)
    run(colmap, "poisson_mesher", "--input_path", dense / "fused.ply", "--output_path", dense / "mesh.ply")
    run("blender", "-b", "-t", "2", "--python-exit-code", "1", "--python", Path(__file__).with_name("export_glb.py"),
        "--", dense / "mesh.ply", output / "model.glb")


def process(spec, output):
    output.mkdir()
    mode = spec["mode"]
    photos = sorted(spec["photos"], key=lambda photo: photo["slot"])
    required = {"spin24": 24, "spin36": 36, "mesh": 72}.get(mode)
    if not photos or (required and [p["slot"] for p in photos] != list(range(required))):
        raise ValueError("Capture sequence is incomplete")
    frames = []
    for index, photo in enumerate(photos):
        white, transparent = renditions(photo["path"], photo.get("priceTag"))
        stem = f"{index:03}"
        white.save(output / f"{stem}.jpg", quality=95, subsampling=0)
        white.save(output / f"{stem}.webp", lossless=True)
        transparent.save(output / f"{stem}.png")
        frames.append(f"{stem}.jpg")
        print(f"PROGRESS {int((index+1) / len(photos) * 65)}", flush=True)
    if mode in ("spin24", "spin36"):
        run("ffmpeg", "-v", "error", "-framerate", "12", "-i", output / "%03d.jpg",
            "-vf", "scale=800:800:force_original_aspect_ratio=decrease:force_divisible_by=2,pad=800:800:(ow-iw)/2:(oh-ih)/2:white,setsar=1",
            "-pix_fmt", "yuv420p", output / "rotation.mp4")
        run("ffmpeg", "-v", "error", "-i", output / "rotation.mp4", "-vf",
            "fps=12,scale=480:-1,split[a][b];[a]palettegen[p];[b][p]paletteuse", "-loop", "0", output / "rotation.gif")
    if mode == "mesh":
        inputs = output.parent / "reconstruction-inputs"
        inputs.mkdir()
        for index, photo in enumerate(photos):
            shutil.copyfile(photo["path"], inputs / f"{index:03}.jpg")
        reconstruct(inputs, output.parent / "reconstruction", output)
    print("PROGRESS 90", flush=True)
    repository = Path(__file__).resolve().parents[1]
    viewer = repository / "viewer" / "index.html"
    if mode == "mesh":
        module = repository / "admin" / "node_modules" / "@google" / "model-viewer"
        shutil.copyfile(module / "dist" / "model-viewer.min.js", output / "model-viewer.min.js")
        shutil.copyfile(module / "LICENSE", output / "model-viewer.LICENSE")
    (output / "viewer.html").write_text(
        viewer.read_text(encoding="utf-8").replace("/* MANIFEST */ null", json.dumps({
            "mode": mode, "frames": frames, "model": "model.glb" if mode == "mesh" else None,
        })), encoding="utf-8")
    with ZipFile(output / "product.zip", "w", ZIP_DEFLATED) as archive:
        for item in sorted(output.iterdir()):
            if item.name != "product.zip":
                archive.write(item, item.name)
    print("PROGRESS 100", flush=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("manifest", type=Path)
    parser.add_argument("output", type=Path)
    args = parser.parse_args()
    process(json.loads(args.manifest.read_text(encoding="utf-8-sig")), args.output)
