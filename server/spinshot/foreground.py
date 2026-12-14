"""Trim reconstructed geometry using product silhouettes from registered COLMAP views."""
from __future__ import annotations

from dataclasses import dataclass
from pathlib import Path

import numpy as np
from PIL import Image
import trimesh

from .background import foreground_mask


@dataclass
class CameraFrame:
    name: str
    rotation: np.ndarray
    translation: np.ndarray
    intrinsics: tuple[float, float, float, float]

    @property
    def center(self) -> np.ndarray:
        return -self.rotation.T @ self.translation

    @property
    def up(self) -> np.ndarray:
        return -self.rotation[1]

    def project(self, points: np.ndarray, width: int, height: int) -> tuple[np.ndarray, np.ndarray]:
        # Match the SIMPLE_RADIAL camera used on the EXIF-corrected, resized input JPEGs.
        focal, cx, cy, radial = self.intrinsics
        local = points @ self.rotation.T + self.translation
        indices = np.flatnonzero(local[:, 2] > 1e-6)
        xy = local[indices, :2] / local[indices, 2:3]
        radius_sq = np.sum(xy * xy, axis=1)
        scale = 1 + radial * radius_sq
        pixels = xy * (focal * scale[:, None]) + [cx, cy]
        inside = ((pixels[:, 0] >= 0) & (pixels[:, 0] < width)
                  & (pixels[:, 1] >= 0) & (pixels[:, 1] < height) & (scale > 0))
        return indices[inside], pixels[inside].astype(np.int32)


def camera_frames(poses: Path) -> list[CameraFrame]:
    cameras = {}
    for line in (poses / "cameras.txt").read_text().splitlines():
        if line.startswith("#") or not line:
            continue
        camera_id, model, _, _, f, cx, cy, radial = line.split()
        if model != "SIMPLE_RADIAL":
            raise RuntimeError("지원하지 않는 카메라 보정 방식입니다.")
        cameras[camera_id] = (float(f), float(cx), float(cy), float(radial))

    frames = []
    with (poses / "images.txt").open() as lines:
        for line in lines:
            if line.startswith("#") or not line.strip():
                continue
            _, qw, qx, qy, qz, tx, ty, tz, camera_id, name = line.split(maxsplit=9)
            next(lines, None)  # Each pose is followed by a line of 2D observations, possibly empty.
            rotation = trimesh.transformations.quaternion_matrix(
                [float(qw), float(qx), float(qy), float(qz)]
            )[:3, :3]
            translation = np.array([float(tx), float(ty), float(tz)])
            frames.append(CameraFrame(name.strip(), rotation, translation, cameras[camera_id]))
    return sorted(frames, key=lambda frame: frame.name)


def supported_faces(mesh: trimesh.Trimesh, frames: list[CameraFrame], images: Path) -> np.ndarray | None:
    # A floor triangle can touch the product at one edge. Check its center and all three vertices.
    points = np.vstack((mesh.vertices, mesh.triangles_center))
    seen = np.zeros(len(points), dtype=np.int32)
    votes = np.zeros_like(seen)
    usable = 0
    for frame in frames:
        with Image.open(images / frame.name) as image:
            mask = foreground_mask(image.convert("RGB"))
        if mask is None:
            continue
        indices, pixels = frame.project(points, mask.width, mask.height)
        if not indices.size:
            continue
        usable += 1
        seen[indices] += 1
        votes[indices] += np.asarray(mask)[pixels[:, 1], pixels[:, 0]] >= 96
    if usable < max(4, (len(frames) + 1) // 2):
        return None
    # Out-of-frame projections abstain. A single poor silhouette must not cut holes in the product.
    support = votes / np.maximum(seen, 1)
    enough_views = seen >= max(3, (usable + 3) // 4)
    vertex_ok = (support[:len(mesh.vertices)] >= 0.60) & enough_views[:len(mesh.vertices)]
    center_ok = (support[len(mesh.vertices):] >= 0.70) & enough_views[len(mesh.vertices):]
    return center_ok & vertex_ok[mesh.faces].all(axis=1)


def exclude_floor(mesh: trimesh.Trimesh, keep: np.ndarray, frames: list[CameraFrame]) -> np.ndarray:
    """Find a support plane in the rejected background, including floor hidden behind the product."""
    up = np.mean([frame.up for frame in frames], axis=0)
    if np.linalg.norm(up) < 0.5:
        return keep
    up /= np.linalg.norm(up)
    centers = mesh.triangles_center
    height = centers @ up
    low, high = np.percentile(height[keep], [2, 98])
    # Only use upward-facing background below the subject to estimate a table.
    samples = centers[~keep & (height < low + (high - low) * 0.15) & (mesh.face_normals @ up > 0.9)]
    if len(samples) < 50 or high <= low:
        return keep
    tolerance = (high - low) * 0.008
    rng = np.random.default_rng(0)
    best = np.zeros(len(samples), dtype=bool)
    for a, b, c in samples[rng.integers(len(samples), size=(48, 3))]:
        normal = np.cross(b - a, c - a)
        length = np.linalg.norm(normal)
        if length == 0 or abs(normal @ up) < 0.94 * length:
            continue
        inliers = np.abs((samples - a) @ normal) < tolerance * length
        if inliers.sum() > best.sum():
            best = inliers
    if best.mean() < 0.65:
        return keep
    floor = samples[best]
    origin = floor.mean(axis=0)
    _, _, axes = np.linalg.svd(floor - origin, full_matrices=False)
    normal = axes[-1]
    if normal @ up < 0:
        normal = -normal
    # A long thin strip or a shelf passing through the product is not a reliable floor.
    if normal @ up < 0.94 or np.ptp((floor - origin) @ axes[1]) < 10 * tolerance:
        return keep
    distances = (mesh.vertices - origin) @ normal
    near_floor = distances[mesh.faces].max(axis=1) <= tolerance
    # OpenMVS uses more triangles on highly textured patches. Limit the cut by
    # physical surface area so a finely tessellated bit of table cannot veto it.
    area = mesh.area_faces
    if area[keep & near_floor].sum() > 0.25 * area[keep].sum():
        return keep
    return keep & ~near_floor


def isolate_surface(surface: Path, frames: list[CameraFrame], images: Path) -> Path:
    mesh = trimesh.load_mesh(surface, process=False)
    keep = supported_faces(mesh, frames, images)
    # Keep the original reconstruction if the vote collapses the subject.
    if keep is not None and keep.all():
        return surface
    # Reject small fragments even when they have a nonzero extent on all axes.
    minimum_faces = max(100, len(mesh.faces) * 0.15)
    if keep is not None and keep.sum() >= minimum_faces:
        keep = exclude_floor(mesh, keep, frames)
    if keep is not None and keep.sum() >= minimum_faces:
        mesh.update_faces(keep)
        mesh.remove_unreferenced_vertices()
        extents = mesh.extents
        if np.isfinite(extents).all() and extents.min() > 0.001 * extents.max():
            product = surface.with_name("product.ply")
            mesh.export(product, include_attributes=False)
            return product
    print("SPINSHOT_FOREGROUND_UNCERTAIN", flush=True)
    return surface
