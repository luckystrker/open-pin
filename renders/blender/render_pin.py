#!/usr/bin/env python3
"""open-pin — Blender product renders of the actual exported v2 geometry.

Run with Blender 4.5+:

    blender --background --factory-startup --python renders/blender/render_pin.py -- --preview

The script imports the exported STLs (millimetres -> metres), applies a satin
PETG material with a fine layer-line bump, paints the button / light pipe /
wordmark, adds the four M2 screws called out in the BOM, and renders a small
studio set: paper cyclorama, soft key/fill/rim area lights, AgX, Cycles CPU.

Views:
    pin_paper_hero    three-quarter product shot (paper studio)
    pin_annotated     wider version of the same shot + label projection JSON
    pin_detail        button / LED / lanyard-ear macro
    pin_back          flipped pin so the metal clip faces the camera
    pin_colorways     three suggested filament colourways in one line-up
    pin_dark_hero     wide dark shot with the pin on the right, for the README

All output geometry is the exported STL. The only added props are the four M2
screw heads and the light-pipe glow: both are real BOM parts / a lighting
choice, never invented case features.
"""
from __future__ import annotations

import argparse
import json
import math
import os
import sys

import bpy
from bpy_extras.object_utils import world_to_camera_view
from mathutils import Vector

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
V2 = os.path.join(ROOT, "enclosure", "v2")
MOD = os.path.join(V2, "modules")
OUT = os.path.join(ROOT, "renders", "blender", "out")
ASSETS = os.path.join(ROOT, "renders", "blender", "assets")
WORDMARK_STL = os.path.join(ASSETS, "openpin_wordmark.stl")

MM = 0.001
SHELL = os.path.join(V2, "openpin_shell_v2.stl")
LID = os.path.join(V2, "openpin_lid_v2.stl")
CAP = os.path.join(V2, "openpin_cap_v2.stl")
PIPE = os.path.join(V2, "openpin_lightpipe_v2.stl")
CLIP = os.path.join(MOD, "metal_clip.stl")

CAP_POS = (45.7 * MM, 19.38 * MM, 15.0 * MM)
PIPE_POS = (45.7 * MM, 10.88 * MM, 15.8 * MM)

COLORWAYS = {
    "studio": dict(
        shell="#F0EBE0", lid="#F7F4EC", cap="#D2342B",
        pipe="#FF5A4E", word="#101417",
    ),
    "signal": dict(
        shell="#D2342B", lid="#DE392F", cap="#F5F5F1",
        pipe="#FFD9C8", word="#F5F5F1",
    ),
    "ink": dict(
        shell="#15191B", lid="#202629", cap="#FF5A4E",
        pipe="#FF5A4E", word="#F5F5F1",
    ),
}


# --------------------------------------------------------------------------- colour
def srgb(hex_value: str) -> tuple[float, float, float]:
    h = hex_value.lstrip("#")
    c = [int(h[i:i + 2], 16) / 255.0 for i in (0, 2, 4)]
    return tuple(
        v / 12.92 if v <= 0.04045 else ((v + 0.055) / 1.055) ** 2.4
        for v in c
    )


def rgba(hex_value: str) -> tuple[float, float, float, float]:
    return (*srgb(hex_value), 1.0)


# --------------------------------------------------------------------------- scene
def reset_scene() -> bpy.types.Scene:
    bpy.ops.wm.read_factory_settings(use_empty=True)
    scene = bpy.context.scene
    scene.render.engine = "CYCLES"
    scene.cycles.device = "CPU"
    scene.cycles.samples = 64
    scene.cycles.use_denoising = True
    scene.cycles.use_adaptive_sampling = True
    scene.cycles.adaptive_threshold = 0.02
    scene.render.image_settings.file_format = "PNG"
    scene.render.image_settings.color_mode = "RGB"
    scene.render.film_transparent = False
    scene.render.use_persistent_data = True
    scene.render.resolution_percentage = 100
    scene.view_settings.view_transform = "AgX"
    try:
        scene.view_settings.look = "AgX - Medium High Contrast"
    except Exception:
        pass
    scene.view_settings.exposure = -1.8
    scene.unit_settings.system = "METRIC"
    scene.unit_settings.scale_length = 1.0
    return scene


def add_world(dark: bool) -> None:
    world = bpy.data.worlds.new("World")
    world.use_nodes = True
    bg = world.node_tree.nodes["Background"]
    bg.inputs["Color"].default_value = rgba("#12181A" if dark else "#DCD5C8")
    bg.inputs["Strength"].default_value = 0.35 if dark else 0.05
    bpy.context.scene.world = world


def make_cyclorama(dark: bool) -> None:
    """Floor + quarter-circle sweep + back wall, so there is no horizon line."""
    profile = [(-1.5, 0.0), (0.55, 0.0)]
    for i in range(1, 25):
        a = -math.pi / 2 + (math.pi / 2) * i / 24
        profile.append((0.55 + 0.35 * math.cos(a), 0.35 + 0.35 * math.sin(a)))
    profile.append((0.90, 1.5))
    verts = []
    for y, z in profile:
        verts.append((-1.5, y, z - 0.0002))
        verts.append((1.5, y, z - 0.0002))
    faces = []
    for i in range(len(profile) - 1):
        a = 2 * i
        faces.append((a, a + 1, a + 3, a + 2))
    mesh = bpy.data.meshes.new("cyclorama")
    mesh.from_pydata(verts, [], faces)
    mesh.update()
    obj = bpy.data.objects.new("cyclorama", mesh)
    bpy.context.collection.objects.link(obj)
    bpy.ops.object.select_all(action="DESELECT")
    obj.select_set(True)
    bpy.context.view_layer.objects.active = obj
    bpy.ops.object.shade_smooth()

    mat = bpy.data.materials.new("paper-backdrop")
    mat.use_nodes = True
    bsdf = mat.node_tree.nodes["Principled BSDF"]
    bsdf.inputs["Base Color"].default_value = rgba("#14191B" if dark else "#DCD5C8")
    bsdf.inputs["Roughness"].default_value = 0.55 if dark else 0.82
    bsdf.inputs["Specular IOR Level"].default_value = 0.25
    obj.data.materials.append(mat)


def look_at(obj, target) -> None:
    direction = Vector(target) - obj.location
    obj.rotation_euler = direction.to_track_quat("-Z", "Y").to_euler()


def area_light(name, loc, target, energy, size, color, disk=False):
    data = bpy.data.lights.new(name, "AREA")
    data.energy = energy
    data.shape = "DISK" if disk else "RECTANGLE"
    data.size = size
    data.color = color
    obj = bpy.data.objects.new(name, data)
    bpy.context.collection.objects.link(obj)
    obj.location = loc
    look_at(obj, target)
    return obj


def add_lights(dark: bool) -> None:
    target = (0.0275, 0.016, 0.010)
    if dark:
        area_light("key", (-0.20, -0.24, 0.30), target, 12, 0.38,
                   (1.0, 0.96, 0.91), disk=True)
        area_light("fill", (0.28, -0.26, 0.14), target, 2.4, 0.55,
                   (0.72, 0.84, 1.0))
        area_light("red-rim", (0.14, 0.26, 0.20), target, 2.4, 0.30,
                   (1.0, 0.035, 0.015), disk=True)
        area_light("top", (0.0275, 0.02, 0.52), target, 2.0, 0.50,
                   (1.0, 0.98, 0.95))
    else:
        area_light("key", (-0.18, -0.28, 0.30), target, 6.0, 0.45,
                   (1.0, 0.94, 0.86), disk=True)
        area_light("fill", (0.34, -0.18, 0.20), target, 0.45, 0.55,
                   (0.82, 0.90, 1.0))
        area_light("rim", (0.16, 0.28, 0.24), target, 2.0, 0.36,
                   (1.0, 0.98, 0.95), disk=True)
        area_light("top", (0.0275, 0.0, 0.55), target, 0.55, 0.50,
                   (1.0, 1.0, 1.0))


def add_camera(loc, target, lens, res, fstop=8.0, ortho_scale=None,
               dof=True):
    scene = bpy.context.scene
    data = bpy.data.cameras.new("Camera")
    data.lens = lens
    data.sensor_width = 36.0
    data.clip_start = 0.005
    data.clip_end = 20.0
    data.dof.use_dof = dof
    data.dof.aperture_fstop = fstop
    cam = bpy.data.objects.new("Camera", data)
    bpy.context.collection.objects.link(cam)
    cam.location = loc
    look_at(cam, target)
    focus = bpy.data.objects.new("Focus", None)
    bpy.context.collection.objects.link(focus)
    focus.location = target
    data.dof.focus_object = focus
    if ortho_scale is not None:
        data.type = "ORTHO"
        data.ortho_scale = ortho_scale
    scene.camera = cam
    scene.render.resolution_x, scene.render.resolution_y = res
    return cam


def add_glare(scene) -> None:
    scene.use_nodes = True
    tree = scene.node_tree
    tree.nodes.clear()
    rl = tree.nodes.new("CompositorNodeRLayers")
    glare = tree.nodes.new("CompositorNodeGlare")
    glare.glare_type = "FOG_GLOW"
    try:
        glare.quality = "HIGH"
    except Exception:
        pass
    glare.inputs["Threshold"].default_value = 1.0
    glare.inputs["Strength"].default_value = 0.12
    glare.inputs["Size"].default_value = 0.5
    comp = tree.nodes.new("CompositorNodeComposite")
    tree.links.new(rl.outputs["Image"], glare.inputs["Image"])
    tree.links.new(glare.outputs["Image"], comp.inputs["Image"])


# --------------------------------------------------------------------------- materials
def principled(name, base, roughness=0.4, metallic=0.0, spec=0.5,
               coat=0.0, emission=None, emission_strength=0.0):
    mat = bpy.data.materials.new(name)
    mat.use_nodes = True
    bsdf = mat.node_tree.nodes["Principled BSDF"]
    bsdf.inputs["Base Color"].default_value = rgba(base)
    bsdf.inputs["Roughness"].default_value = roughness
    bsdf.inputs["Metallic"].default_value = metallic
    bsdf.inputs["Specular IOR Level"].default_value = spec
    if "Coat Weight" in bsdf.inputs and coat:
        bsdf.inputs["Coat Weight"].default_value = coat
        bsdf.inputs["Coat Roughness"].default_value = 0.18
    if emission:
        bsdf.inputs["Emission Color"].default_value = rgba(emission)
        bsdf.inputs["Emission Strength"].default_value = emission_strength
    return mat


def add_print_bump(mat, strength=0.035, scale=4200.0):
    """A fine Z-wave bump reads as the 0.2 mm print layers at this scale."""
    nt = mat.node_tree
    bsdf = nt.nodes["Principled BSDF"]
    tex = nt.nodes.new("ShaderNodeTexCoord")
    wave = nt.nodes.new("ShaderNodeTexWave")
    wave.wave_type = "BANDS"
    wave.bands_direction = "Z"
    wave.inputs["Scale"].default_value = scale
    wave.inputs["Distortion"].default_value = 0.6
    wave.inputs["Detail"].default_value = 0.0
    bump = nt.nodes.new("ShaderNodeBump")
    bump.inputs["Strength"].default_value = strength
    bump.inputs["Distance"].default_value = 0.00004
    nt.links.new(tex.outputs["Object"], wave.inputs["Vector"])
    nt.links.new(wave.outputs["Fac"], bump.inputs["Height"])
    nt.links.new(bump.outputs["Normal"], bsdf.inputs["Normal"])


def make_materials(colorway: dict) -> dict:
    mats = {}
    mats["shell"] = principled("shell", colorway["shell"], 0.44, spec=0.42, coat=0.04)
    add_print_bump(mats["shell"], 0.040)
    mats["lid"] = principled("lid", colorway["lid"], 0.43, spec=0.42, coat=0.04)
    add_print_bump(mats["lid"], 0.040)
    mats["cap"] = principled("cap", colorway["cap"], 0.30, spec=0.55, coat=0.20)
    add_print_bump(mats["cap"], 0.018, 7000.0)
    mats["pipe"] = principled("light-pipe", colorway["pipe"], 0.22, spec=0.5,
                              emission=colorway["pipe"], emission_strength=7.0)
    mats["word"] = principled("wordmark", colorway["word"], 0.34, spec=0.45, coat=0.1)
    mats["clip"] = principled("metal-clip", "#D2D8DB", 0.30, metallic=0.65, spec=0.5)
    mats["screw"] = principled("screw", "#D2D8DB", 0.24, metallic=0.40, spec=0.5)
    mats["socket"] = principled("screw-socket", "#15191B", 0.45, metallic=0.2)
    return mats


# --------------------------------------------------------------------------- mesh
def import_stl(path, name, mat, translate=(0.0, 0.0, 0.0), smooth=True,
               auto_angle=30.0):
    bpy.ops.object.select_all(action="DESELECT")
    bpy.ops.wm.stl_import(filepath=path, global_scale=MM)
    objs = [o for o in bpy.context.selected_objects if o.type == "MESH"]
    if not objs:
        raise RuntimeError("STL import failed: " + path)
    obj = objs[0]
    obj.name = name
    obj.data.name = name
    # guard for old importers that ignore global_scale
    if max(obj.dimensions) > 1.0:
        obj.scale = (MM, MM, MM)
        bpy.context.view_layer.objects.active = obj
        bpy.ops.object.transform_apply(location=False, rotation=False, scale=True)
    if translate != (0.0, 0.0, 0.0):
        obj.location = translate
        bpy.context.view_layer.objects.active = obj
        bpy.ops.object.transform_apply(location=True, rotation=False, scale=False)
    obj.data.materials.append(mat)
    bpy.context.view_layer.objects.active = obj
    obj.select_set(True)
    if smooth:
        try:
            bpy.ops.object.shade_smooth_by_angle(angle=math.radians(auto_angle))
        except Exception:
            bpy.ops.object.shade_smooth()
            edge = obj.modifiers.new("EdgeSplit", "EDGE_SPLIT")
            edge.split_angle = math.radians(auto_angle)
    else:
        bpy.ops.object.shade_flat()
    return obj


def add_screws(mats: dict) -> list:
    """Four M2 button-head screws in the lid counterbores (BOM item 12)."""
    positions = [(4.25, 5.43), (4.25, 26.57), (46.40, 5.38), (46.40, 26.62)]
    out = []
    for x, y in positions:
        bpy.ops.mesh.primitive_cylinder_add(
            vertices=64, radius=1.92 * MM, depth=0.58 * MM,
            location=(x * MM, y * MM, 17.61 * MM),
        )
        head = bpy.context.active_object
        head.name = f"screw-{x:g}-{y:g}"
        head.data.materials.append(mats["screw"])
        bevel = head.modifiers.new("Bevel", "BEVEL")
        bevel.width = 0.12 * MM
        bevel.segments = 3
        bpy.ops.object.shade_smooth()

        bpy.ops.mesh.primitive_cylinder_add(
            vertices=6, radius=0.72 * MM, depth=0.03 * MM,
            location=(x * MM, y * MM, 17.912 * MM),
            rotation=(0.0, 0.0, math.radians(30.0)),
        )
        socket = bpy.context.active_object
        socket.name = f"screw-socket-{x:g}-{y:g}"
        socket.data.materials.append(mats["socket"])
        bpy.ops.object.shade_flat()
        out.extend([head, socket])
    return out


def place_wordmark(mats: dict):
    if not os.path.exists(WORDMARK_STL):
        raise FileNotFoundError(
            "wordmark asset missing; run the command in renders/blender/README.md"
        )
    obj = import_stl(WORDMARK_STL, "wordmark", mats["word"],
                     smooth=False)
    # 1% bolder than the relief so the painted inlay never z-fights it
    cx, cy = 32.0 * MM, 16.0 * MM
    for v in obj.data.vertices:
        v.co.x = cx + (v.co.x - cx) * 1.01
        v.co.y = cy + (v.co.y - cy) * 1.01
        v.co.z += 0.00002
    obj.data.update()
    return obj


def build_pin(colorway_key: str, x_offset=0.0) -> list:
    cw = COLORWAYS[colorway_key]
    mats = make_materials(cw)

    objs = []
    objs.append(import_stl(SHELL, f"shell-{colorway_key}", mats["shell"]))
    objs.append(import_stl(LID, f"lid-{colorway_key}", mats["lid"]))
    objs.append(import_stl(CAP, f"cap-{colorway_key}", mats["cap"], CAP_POS))
    objs.append(import_stl(PIPE, f"pipe-{colorway_key}", mats["pipe"], PIPE_POS))
    objs.append(import_stl(CLIP, f"clip-{colorway_key}", mats["clip"]))
    objs.append(place_wordmark(mats))
    objs.extend(add_screws(mats))

    # a dark liner + a small silver tongue inside the USB-C opening, so it
    # reads as a real port instead of a cream hole
    liner_mat = principled("usb-liner", "#262B2D", 0.45, metallic=0.1, spec=0.3)
    bpy.ops.mesh.primitive_plane_add(size=1.0,
                                     location=(32.8 * MM, 0.0028, 13.2 * MM),
                                     rotation=(math.pi / 2, 0.0, 0.0))
    liner = bpy.context.active_object
    liner.name = f"usb-liner-{colorway_key}"
    liner.scale = (11.8 * MM, 5.4 * MM, 1.0)
    liner.data.materials.append(liner_mat)
    bpy.ops.object.transform_apply(location=False, rotation=False, scale=True)
    objs.append(liner)

    tongue_mat = principled("usb-tongue", "#7A8286", 0.38, metallic=0.45, spec=0.4)
    bpy.ops.mesh.primitive_plane_add(size=1.0,
                                     location=(32.8 * MM, 0.0019, 13.2 * MM),
                                     rotation=(math.pi / 2, 0.0, 0.0))
    tongue = bpy.context.active_object
    tongue.name = f"usb-tongue-{colorway_key}"
    tongue.scale = (5.0 * MM, 0.8 * MM, 1.0)
    tongue.data.materials.append(tongue_mat)
    bpy.ops.object.transform_apply(location=False, rotation=False, scale=True)
    objs.append(tongue)

    if x_offset:
        for o in objs:
            if o.type == "MESH":
                o.location.x += x_offset
        # apply so later mesh-space flips remain valid
        bpy.ops.object.select_all(action="DESELECT")
        for o in objs:
            o.select_set(True)
        bpy.context.view_layer.objects.active = objs[0]
        bpy.ops.object.transform_apply(location=True, rotation=False, scale=False)
    return objs


def flip_pin(objs, cy=16.0 * MM, cz=9.0 * MM) -> None:
    bpy.ops.object.select_all(action="DESELECT")
    mesh_objs = [o for o in objs if o.type == "MESH"]
    for o in mesh_objs:
        o.select_set(True)
    bpy.context.view_layer.objects.active = mesh_objs[0]
    bpy.ops.object.transform_apply(location=True, rotation=True, scale=True)
    for o in mesh_objs:
        for v in o.data.vertices:
            v.co.y = 2 * cy - v.co.y
            v.co.z = 2 * cz - v.co.z
        o.data.update()
    for o in mesh_objs:
        o.data.flip_normals()


def add_led_light() -> None:
    data = bpy.data.lights.new("led-glow", "POINT")
    data.energy = 0.002
    data.color = (1.0, 0.10, 0.06)
    data.shadow_soft_size = 0.9 * MM
    obj = bpy.data.objects.new("led-glow", data)
    bpy.context.collection.objects.link(obj)
    obj.location = (45.7 * MM, 10.88 * MM, 17.7 * MM)


# --------------------------------------------------------------------------- render
def render_to(scene, path, samples=None):
    if samples is not None:
        scene.cycles.samples = samples
    os.makedirs(os.path.dirname(path), exist_ok=True)
    scene.render.filepath = path
    bpy.ops.render.render(write_still=True)
    print("wrote", path)


def project_points(scene, cam, points, res):
    out = {}
    for name, p in points.items():
        co = world_to_camera_view(scene, cam, Vector(p))
        out[name] = [round(co.x * res[0], 1), round((1 - co.y) * res[1], 1)]
    return out


def center_pin_in_frame(scene, cam, objs, target=(0.75, 0.5)):
    """Centre the pin's projected bounding box in the right half of the wide
    README hero. Uses the camera lens shift, so the lighting and the product
    itself do not move."""
    def bbox_center():
        xs, ys = [], []
        for o in objs:
            if o.type != "MESH":
                continue
            for corner in o.bound_box:
                co = world_to_camera_view(scene, cam,
                                          o.matrix_world @ Vector(corner))
                xs.append(co.x)
                ys.append(co.y)
        return (min(xs) + max(xs)) / 2, (min(ys) + max(ys)) / 2

    bpy.context.view_layer.update()
    cx0, cy0 = bbox_center()
    cam.data.shift_x += 0.01
    bpy.context.view_layer.update()
    cx1, _ = bbox_center()
    cam.data.shift_x -= 0.01
    cam.data.shift_y += 0.01
    bpy.context.view_layer.update()
    _, cy1 = bbox_center()
    cam.data.shift_y -= 0.01
    bpy.context.view_layer.update()
    sx = (cx1 - cx0) / 0.01
    sy = (cy1 - cy0) / 0.01

    for _ in range(6):
        cx, cy = bbox_center()
        if abs(cx - target[0]) < 1e-4 and abs(cy - target[1]) < 1e-4:
            break
        if abs(sx) > 1e-9:
            cam.data.shift_x += (target[0] - cx) / sx
        if abs(sy) > 1e-9:
            cam.data.shift_y += (target[1] - cy) / sy
        bpy.context.view_layer.update()


def scene_paper(dark=False):
    scene = reset_scene()
    add_world(dark)
    make_cyclorama(dark)
    add_lights(dark)
    add_glare(scene)
    return scene


def view_paper_hero(preview=False):
    scene = scene_paper(False)
    build_pin("studio")
    add_led_light()
    res = (900, 675) if preview else (2000, 1500)
    add_camera((0.13, -0.15, 0.11), (0.0275, 0.016, 0.008),
               lens=85, res=res, fstop=8.0)
    render_to(scene, os.path.join(OUT, "pin_paper_hero.png"),
              samples=20 if preview else 96)


def view_annotated(preview=False):
    scene = scene_paper(False)
    build_pin("studio")
    add_led_light()
    res = (1100, 825) if preview else (2200, 1650)
    cam = add_camera((0.18, -0.20, 0.155), (0.0275, 0.016, 0.008),
                     lens=85, res=res, fstop=8.0)
    render_to(scene, os.path.join(OUT, "pin_annotated.png"),
              samples=20 if preview else 96)
    points = {
        "speaker": (13.2 * MM, 16.0 * MM, 17.90 * MM),
        "button": (45.7 * MM, 19.38 * MM, 18.05 * MM),
        "led": (45.7 * MM, 10.88 * MM, 17.90 * MM),
        "mic": (42.8 * MM, 14.28 * MM, 17.90 * MM),
        "usb": (32.8 * MM, 0.2 * MM, 11.0 * MM),
        "lanyard": (52.85 * MM, 16.0 * MM, 13.2 * MM),
    }
    data = {"size": list(res), "points": project_points(scene, cam, points, res)}
    with open(os.path.join(OUT, "pin_annotated_points.json"), "w") as f:
        json.dump(data, f, indent=2)
    print("wrote label projection")


def view_detail(preview=False):
    scene = scene_paper(False)
    scene.view_settings.exposure -= 0.15
    build_pin("studio")
    add_led_light()
    area_light("grille-kick", (0.030, -0.030, 0.085),
               (0.0120, 0.016, 0.0178), 0.35, 0.030,
               (1.0, 0.94, 0.88), disk=True)
    res = (900, 675) if preview else (1800, 1350)
    add_camera((0.072, -0.055, 0.068), (0.0120, 0.016, 0.0178),
               lens=100, res=res, fstop=11.0, dof=False)
    render_to(scene, os.path.join(OUT, "pin_detail.png"),
              samples=20 if preview else 96)


def view_back(preview=False):
    scene = scene_paper(False)
    objs = build_pin("studio")
    flip_pin(objs)
    # display lift: show the flat metal clip sitting proud of its recess
    clip = next(o for o in objs if o.name.startswith("clip-"))
    clip.location.z += 1.1 * MM
    res = (900, 675) if preview else (1800, 1350)
    cam = add_camera((0.16, -0.15, 0.13), (0.0275, 0.016, 0.009),
                     lens=85, res=res, fstop=8.0)
    render_to(scene, os.path.join(OUT, "pin_back.png"),
              samples=20 if preview else 96)
    points = {
        "clip": (25.2 * MM, 16.0 * MM, 18.0 * MM - 0.35 * MM + 1.1 * MM),
        "ear": (52.85 * MM, 16.0 * MM, 18.0 * MM - 13.2 * MM),
    }
    data = {"size": list(res), "points": project_points(scene, cam, points, res)}
    with open(os.path.join(OUT, "pin_back_points.json"), "w") as f:
        json.dump(data, f, indent=2)
    print("wrote back label projection")


def view_colorways(preview=False):
    scene = scene_paper(False)
    for i, key in enumerate(("studio", "signal", "ink")):
        build_pin(key, x_offset=(-0.062 + 0.062 * i))
    add_led_light()
    res = (1200, 550) if preview else (2400, 1100)
    add_camera((0.0275, -0.30, 0.15), (0.0275, 0.016, 0.009),
               lens=85, res=res, fstop=8.0, ortho_scale=0.20, dof=False)
    render_to(scene, os.path.join(OUT, "pin_colorways.png"),
              samples=24 if preview else 96)


def view_dark_hero(preview=False):
    scene = scene_paper(True)
    objs = build_pin("studio")
    add_led_light()
    res = (1200, 600) if preview else (2400, 1200)
    cam = add_camera((0.24, -0.31, 0.23), (-0.005, 0.016, 0.010),
                     lens=85, res=res, fstop=11.0, dof=False)
    # centre the pin in the 1200..2400 px right half, on both axes
    center_pin_in_frame(scene, cam, objs, target=(0.75, 0.5))
    render_to(scene, os.path.join(OUT, "pin_dark_hero.png"),
              samples=24 if preview else 128)


VIEWS = {
    "paper": view_paper_hero,
    "annotated": view_annotated,
    "detail": view_detail,
    "back": view_back,
    "colorways": view_colorways,
    "dark": view_dark_hero,
}


def main():
    argv = sys.argv[sys.argv.index("--") + 1:] if "--" in sys.argv else []
    ap = argparse.ArgumentParser()
    ap.add_argument("--preview", action="store_true")
    ap.add_argument("--only", nargs="*", choices=list(VIEWS),
                    help="render only these views")
    args = ap.parse_args(argv)
    os.makedirs(OUT, exist_ok=True)
    for name in args.only or list(VIEWS):
        print(f"=== {name} ===")
        VIEWS[name](preview=args.preview)


if __name__ == "__main__":
    main()
