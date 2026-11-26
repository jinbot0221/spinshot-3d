import sys

import bpy

source, target = sys.argv[sys.argv.index("--") + 1:]
bpy.ops.object.select_all(action="SELECT")
bpy.ops.object.delete()
bpy.ops.wm.ply_import(filepath=source)
mesh = bpy.context.object
if mesh is None or mesh.type != "MESH" or len(mesh.data.polygons) == 0:
    raise RuntimeError("The reconstruction produced no surface")
if len(mesh.data.polygons) > 150_000:
    decimate = mesh.modifiers.new("Decimate", "DECIMATE")
    decimate.ratio = 150_000 / len(mesh.data.polygons)
    bpy.ops.object.modifier_apply(modifier=decimate.name)
if mesh.data.color_attributes.active_color:
    material = bpy.data.materials.new("Reconstructed vertex colors")
    material.use_nodes = True
    color = material.node_tree.nodes.new("ShaderNodeVertexColor")
    color.layer_name = mesh.data.color_attributes.active_color.name
    material.node_tree.links.new(color.outputs["Color"], material.node_tree.nodes["Principled BSDF"].inputs["Base Color"])
    mesh.data.materials.clear()
    mesh.data.materials.append(material)
bpy.ops.export_scene.gltf(filepath=target, export_format="GLB", export_materials="EXPORT")
