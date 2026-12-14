"""Regression coverage for camera projection, background removal and conservative fallback."""
import numpy as np
import pytest
from PIL import Image
import trimesh

from spinshot import foreground
from spinshot.foreground import CameraFrame, camera_frames, exclude_floor, isolate_surface


def test_project_uses_registered_camera_and_excludes_points_outside_view(tmp_path):
    (tmp_path / "cameras.txt").write_text(
        "# models\n1 SIMPLE_RADIAL 100 80 50 50 40 0.4\n2 SIMPLE_RADIAL 120 80 80 60 40 0\n"
    )
    (tmp_path / "images.txt").write_text(
        "# poses\n4 1 0 0 0 0 0 1 2 b.jpg\n\n2 1 0 0 0 0 0 1 1 a.jpg\n50 40 1\n"
    )
    first, second = camera_frames(tmp_path)
    assert first.name == "a.jpg" and second.name == "b.jpg"
    points = np.array([[0, 0, 0], [1, 0, 1], [0, 0, -2], [3, 0, 1]])
    indices, pixels = first.project(points, 100, 80)
    assert indices.tolist() == [0, 1]
    assert pixels.tolist() == [[50, 40], [77, 40]]
    assert second.project(points, 120, 80)[1].tolist() == [[60, 40], [100, 40]]
    np.testing.assert_allclose(first.center, [0, 0, -1])


def test_separate_distractor_and_keep_subject_despite_one_bad_mask(tmp_path, monkeypatch):
    subject = trimesh.creation.icosphere(subdivisions=2, radius=0.3)
    distractor = subject.copy().apply_translation([1.2, 0, 0])
    surface = tmp_path / "surface.ply"
    trimesh.util.concatenate([subject, distractor]).export(surface)
    original = surface.read_bytes()
    views = []
    for index in range(6):
        name = f"{index}.jpg"
        Image.new("RGB", (100, 100)).save(tmp_path / name)
        views.append(CameraFrame(name, np.eye(3), np.array([0, 0, 2]), (50, 50, 50, 0)))
    mask = Image.new("L", (100, 100))
    mask.paste(255, (35, 35, 65, 65))
    predictions = iter([Image.new("L", (100, 100)), None] + [mask] * 4)
    monkeypatch.setattr(foreground, "foreground_mask", lambda _: next(predictions))
    output = isolate_surface(surface, views, tmp_path)
    assert surface.read_bytes() == original and output != surface
    retained = trimesh.load_mesh(output, process=False)
    assert len(retained.faces) == len(subject.faces)
    np.testing.assert_allclose(retained.bounds, subject.bounds, atol=1e-6)


def test_uncertain_segmentation_keeps_original_geometry(tmp_path, monkeypatch, capsys):
    surface = tmp_path / "surface.ply"
    trimesh.creation.icosphere(subdivisions=2).export(surface)
    original = surface.read_bytes()
    Image.new("RGB", (100, 100)).save(tmp_path / "a.jpg")
    view = CameraFrame("a.jpg", np.eye(3), np.array([0, 0, 3]), (50, 50, 50, 0))
    for prediction in (None, Image.new("L", (100, 100), 0)):
        monkeypatch.setattr(foreground, "foreground_mask", lambda _: prediction)
        assert isolate_surface(surface, [view] * 6, tmp_path) == surface
        assert surface.read_bytes() == original
        assert "SPINSHOT_FOREGROUND_UNCERTAIN" in capsys.readouterr().out


def test_floor_plane_removes_contact_patch_without_cutting_subject():
    frame = CameraFrame("view.jpg", np.eye(3), np.zeros(3), (50, 50, 50, 0))
    subject = trimesh.creation.icosphere(subdivisions=2, radius=0.5)
    table = trimesh.creation.box(extents=[3, 0.1, 3]).apply_translation([0, 0.6, 0])
    for _ in range(3):
        table = table.subdivide()
    mesh = trimesh.util.concatenate([subject, table])
    # One small patch of the table is hidden behind the product in most photos.
    keep = np.zeros(len(mesh.faces), dtype=bool)
    keep[:len(subject.faces)] = True
    top = np.flatnonzero((mesh.face_normals @ frame.up > 0.99) & ~keep)
    keep[top[:8]] = True
    result = exclude_floor(mesh, keep, [frame] * 6)
    assert result[:len(subject.faces)].all()
    assert not result[len(subject.faces):].any()


def test_too_few_masks_cannot_decide_which_geometry_to_remove(tmp_path, monkeypatch):
    mesh = trimesh.creation.icosphere(subdivisions=2, radius=0.3)
    Image.new("RGB", (100, 100)).save(tmp_path / "a.jpg")
    view = CameraFrame("a.jpg", np.eye(3), np.array([0, 0, 2]), (50, 50, 50, 0))
    mask = Image.new("L", (100, 100), 255)
    for valid, total in ((3, 6), (4, 9)):
        predictions = iter([mask] * valid + [None] * (total - valid))
        monkeypatch.setattr(foreground, "foreground_mask", lambda _: next(predictions))
        assert foreground.supported_faces(mesh, [view] * total, tmp_path) is None


@pytest.mark.parametrize("subdivisions, preserve", [(4, True), (5, False)])
def test_floor_filter_uses_area_for_the_same_triangle_count(subdivisions, preserve):
    # The same number of triangles covers a wide flat base or a small dense patch.
    frame = CameraFrame("view.jpg", np.eye(3), np.zeros(3), (50, 50, 50, 0))
    table = trimesh.creation.box(extents=[3, 0.1, 3]).apply_translation([0, 0.6, 0])
    for _ in range(subdivisions):
        table = table.subdivide()
    subject = trimesh.creation.icosphere(subdivisions=1, radius=0.5)
    mesh = trimesh.util.concatenate([subject, table])
    keep = np.zeros(len(mesh.faces), dtype=bool)
    keep[:len(subject.faces)] = True
    top = np.flatnonzero((mesh.face_normals @ frame.up > 0.99) & ~keep)
    keep[top[:60]] = True
    result = exclude_floor(mesh, keep, [frame] * 6)
    if preserve:
        np.testing.assert_array_equal(result, keep)
    else:
        assert result[:len(subject.faces)].all()
        assert not result[len(subject.faces):].any()


def test_small_surviving_fragment_is_not_a_complete_product(tmp_path, monkeypatch, capsys):
    mesh = trimesh.creation.icosphere(subdivisions=4)
    path = tmp_path / "surface.ply"
    mesh.export(path)
    # Regression for a close-up where only a protruding piece was segmented.
    fragment = np.arange(len(mesh.faces)) % 14 == 0
    assert fragment.sum() > 100
    monkeypatch.setattr(foreground, "supported_faces", lambda *_: fragment)
    assert isolate_surface(path, [], tmp_path) == path
    assert "SPINSHOT_FOREGROUND_UNCERTAIN" in capsys.readouterr().out
