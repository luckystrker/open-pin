"""Blender 4.5: blender -b -t 3 -P enclosure/v3/render.py"""
from pathlib import Path
import bpy
from mathutils import Vector

here = Path(__file__).resolve().parent
bpy.ops.wm.read_factory_settings(use_empty=True)
scene = bpy.context.scene
scene.render.engine = "CYCLES"
scene.cycles.samples = 20
scene.cycles.use_denoising = True
scene.render.resolution_x, scene.render.resolution_y = 1080, 780
scene.render.resolution_percentage = 100
scene.render.film_transparent = True
scene.world = bpy.data.worlds.new("Studio")
scene.world.color = (.55, .55, .55)


def finish(rgb, rough=.42, metal=0, bevel=.12):
    mat = bpy.data.materials.new("finish")
    mat.use_nodes = True
    node = mat.node_tree.nodes.get("Principled BSDF")
    node.inputs["Base Color"].default_value = (*rgb, 1)
    node.inputs["Metallic"].default_value = metal
    node.inputs["Roughness"].default_value = rough
    obj = bpy.context.object
    obj.data.materials.append(mat)
    if bevel:
        edge = obj.modifiers.new("edge", "BEVEL")
        edge.width, edge.segments = bevel, 3
        obj.modifiers.new("normals", "WEIGHTED_NORMAL")


for name, color in (("shell", (.52, .47, .39)), ("lid", (.94, .855, .72)),
                    ("key", (.81, .018, .008)), ("tray", (.14, .12, .1))):
    bpy.ops.wm.stl_import(filepath=str(here / (name + ".stl")))
    finish(color, bevel=0)

for x in (4.6, 65.4):
    for y in (4.6, 38.4):
        bpy.ops.mesh.primitive_cylinder_add(vertices=64, radius=2, depth=1.2, location=(x,y,22))
        head = bpy.context.object
        finish((.36, .34, .32), .27, .88, .22)
        bpy.ops.mesh.primitive_cylinder_add(vertices=6, radius=.95, depth=1, location=(x,y,22.55))
        socket = bpy.context.object
        cut = head.modifiers.new("hex", "BOOLEAN")
        cut.object = socket
        cut.operation = "DIFFERENCE"
        socket.hide_render = True

bpy.ops.mesh.primitive_cylinder_add(vertices=64, radius=10, depth=5, location=(14.5,21.5,17))
finish((.017,.014,.012))
bpy.ops.mesh.primitive_uv_sphere_add(radius=1.5, location=(47,19.5,20.2))
finish((.49,.008,.003), .23, .1, 0)
bpy.ops.mesh.primitive_cube_add(size=1, location=(35,4.52,16.25))
bpy.context.object.dimensions = (8.94,7.3,3.2)
bpy.ops.object.transform_apply(location=False,rotation=False,scale=True)
finish((.35,.35,.34), .23, .85, .85)
bpy.ops.mesh.primitive_cube_add(size=1, location=(35,.87,16.25))
bpy.context.object.dimensions = (7,.2,2)
bpy.ops.object.transform_apply(location=False,rotation=False,scale=True)
finish((.01,.01,.01))

target = Vector((37,21.5,11))
for pos, power, size in [((-20,-35,105), 95000, 70), ((80,80,54), 64000, 45),
                         ((118,-50,20), 24000, 60)]:
    bpy.ops.object.light_add(type="AREA", location=pos)
    light = bpy.context.object
    light.data.energy, light.data.size = power, size
    light.rotation_euler = (target - light.location).to_track_quat("-Z","Y").to_euler()
bpy.ops.object.camera_add(location=(4,-62,142))
cam = bpy.context.object
cam.data.type, cam.data.ortho_scale = "ORTHO", 99
cam.rotation_euler = (target - cam.location).to_track_quat("-Z","Y").to_euler()
scene.camera = cam
scene.render.filepath = str(here.parents[1] / "app-v2/ui/src/main/res/drawable-nodpi/pin_v3.png")
bpy.ops.render.render(write_still=True)
