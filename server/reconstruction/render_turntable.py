"""Blender background entry point: render the generated GLB on a white turntable."""
import math
from pathlib import Path
import sys

import bpy
from mathutils import Vector


def use_atlas_as_surface(material):
    if not material.use_nodes:
        return
    nodes = material.node_tree.nodes
    links = material.node_tree.links
    surface = next((node for node in nodes if node.type == "BSDF_PRINCIPLED"), None)
    output = next((node for node in nodes if node.type == "OUTPUT_MATERIAL"), None)
    if surface is None or output is None:
        return
    base = surface.inputs["Base Color"]
    emission = nodes.new("ShaderNodeEmission")
    emission.inputs["Color"].default_value = base.default_value
    if base.is_linked:
        links.new(base.links[0].from_socket, emission.inputs["Color"])
    links.new(emission.outputs["Emission"], output.inputs["Surface"])


def render(model: Path, frames: Path) -> None:
    bpy.ops.wm.read_factory_settings(use_empty=True)
    bpy.ops.import_scene.gltf(filepath=str(model))
    scene = bpy.context.scene
    objects = [obj for obj in scene.objects if obj.type == "MESH"]
    points = [obj.matrix_world @ Vector(point) for obj in objects for point in obj.bound_box]
    center = Vector([(min(v[i] for v in points) + max(v[i] for v in points)) / 2 for i in range(3)])
    radius = max((point - center).length for point in points)
    for material in {material for obj in objects for material in obj.data.materials if material}:
        use_atlas_as_surface(material)

    camera = bpy.data.objects.new("Turntable", bpy.data.cameras.new("Turntable"))
    scene.collection.objects.link(camera)
    scene.camera = camera
    camera.data.type = "ORTHO"
    camera.data.ortho_scale = 2.18 * radius
    camera.data.clip_end = 20 * radius
    camera.data.clip_start = 0.001 * radius
    scene.render.engine = "CYCLES"
    scene.cycles.device = "CPU"
    scene.cycles.samples = 4
    scene.cycles.use_denoising = False
    scene.cycles.max_bounces = 1
    scene.render.resolution_x = 500
    scene.render.resolution_y = 500
    scene.render.resolution_percentage = 100
    scene.render.image_settings.file_format = "PNG"
    scene.render.image_settings.color_mode = "RGBA"
    scene.render.film_transparent = True
    scene.view_settings.view_transform = "Standard"

    for i in range(18):
        angle = math.tau * i / 18
        direction = Vector((math.sin(angle), -math.cos(angle), 0.25)).normalized()
        camera.location = center + direction * (3 * radius)
        camera.rotation_euler = (center - camera.location).to_track_quat("-Z", "Y").to_euler()
        scene.render.filepath = str(frames / f"{i:02d}.png")
        bpy.ops.render.render(write_still=True)


if __name__ == "__main__":
    model, frames = map(Path, sys.argv[sys.argv.index("--") + 1:])
    render(model, frames)
