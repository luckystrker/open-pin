import os
from pathlib import Path
import bpy
from mathutils import Vector
import math
here=Path(__file__).resolve().parent
preview='LOW' in os.environ
bpy.ops.wm.read_factory_settings(use_empty=True)
s=bpy.context.scene
s.render.engine='CYCLES'
s.cycles.samples=6 if preview else 16
s.cycles.use_denoising=True
s.cycles.max_bounces=5
s.render.resolution_x,s.render.resolution_y=(1600,820)
s.render.resolution_percentage=45 if preview else 100
s.world=bpy.data.worlds.new("Softbox")
s.world.color=(.18,.18,.18)
s.view_settings.view_transform="AgX"
s.view_settings.look="AgX - Medium High Contrast"
def finish(rgb,rough=.45,metal=0,bevel=0,grain=False):
    m=bpy.data.materials.new("finish")
    m.use_nodes=True
    n=m.node_tree.nodes
    p=n.get("Principled BSDF")
    p.inputs["Base Color"].default_value=(*rgb,1)
    p.inputs["Roughness"].default_value=rough
    p.inputs["Metallic"].default_value=metal
    if grain:
        co=n.new("ShaderNodeTexCoord")
        tex=n.new("ShaderNodeTexNoise")
        tex.inputs["Scale"].default_value=7
        tex.inputs["Detail"].default_value=2
        bump=n.new("ShaderNodeBump")
        bump.inputs["Strength"].default_value=.28
        bump.inputs["Distance"].default_value=.025
        link=m.node_tree.links.new
        link(co.outputs['Object'],tex.inputs['Vector'])
        link(tex.outputs['Fac'],bump.inputs['Height'])
        link(bump.outputs[0],p.inputs['Normal'])
    o=bpy.context.object
    o.data.materials.append(m)
    if bevel:
        mod=o.modifiers.new('bevel','BEVEL')
        mod.width,mod.segments=bevel,4
        mod.use_clamp_overlap=False
        mod.harden_normals=True
        o.modifiers.new('wn','WEIGHTED_NORMAL')
    return p
def disc(pos,r,h,col,rough=.45,metal=0,bev=0,verts=96):
    bpy.ops.mesh.primitive_cylinder_add(vertices=verts,radius=r,depth=h,location=pos)
    finish(col,rough,metal,bev)
    return bpy.context.object
def cube(pos,d,col,bev=.1,metal=0):
    bpy.ops.mesh.primitive_cube_add(size=1,location=pos)
    o=bpy.context.object
    o.dimensions=d
    bpy.ops.object.transform_apply(location=False,rotation=False,scale=True)
    finish(col,.3,metal,bev)
    return o
for item,col in [('shell',(.45,.405,.345)),('lid',(.89,.82,.685)),('tray',(.045,.048,.052)),('key',(.72,.006,.003))]:
    bpy.ops.wm.stl_import(filepath=str(here/(item+'.stl')))
    o=bpy.context.object
    finish(col, .34 if item=='key' else .5,bevel=0,grain=True)
for x in [4.6,71.4]:
    for y in [4.6,49.4]:
        head=disc((x,y,25),2,1.2,(.47,.45,.42),.29,.92,.19)
        bpy.ops.mesh.primitive_cylinder_add(vertices=6,radius=.93,depth=1.2,location=(x,y,25.53))
        tool=bpy.context.object
        tool.rotation_euler.z=x*y*.01
        mod=head.modifiers.new("hex","BOOLEAN")
        mod.object=tool
        mod.operation='DIFFERENCE'
        tool.hide_render=True
        disc((x,y,24.95),.89,.02,(.03,.026,.02),verts=6).rotation_euler.z=x*y*.01
disc((14.5,20,19.75),10.5,5.5,(.009,.008,.007))
for x in (17,65):
    cube((x,39,21),(6,7,2),(.005,.007,.006))
bpy.ops.mesh.primitive_uv_sphere_add(radius=1.5,location=(50,20,23.2))
p=finish((.68,.005,.001),.18)
p.inputs["Emission Color"].default_value=(1,.006,.001,1)
p.inputs["Emission Strength"].default_value=1.2
cube((35,4.52,17.25),(8.94,7.3,3.2),(.56,.56,.54),1.4,.86)
cube((35,1.43,17.25),(8.32,1.25,2.65),(.005,.005,.006),.58)
cube((35,1.2,17.25),(6.8,.88,.66),(.066,.06,.05),.28)
cube((35,12.9,14.92),(17.8,21,1),(.021,.017,.015))

cube((59,53,5.2),(3,4,2.4),(.05,.05,.05))
cube((36,42.33,13.2),(25.4,22.86,1.57),(.012,.06,.12))
cube((35.92,45.18,14.91),(14,15,1.75),(.43,.4,.36),.2,.8)
cube((35.92,52,14.9),(11,6.6,1),(.025,.025,.025))
# Duplicate the product for the rear view.
rear=bpy.data.objects.new("rear",None)
s.collection.objects.link(rear)
original=[obj for obj in s.objects if obj.type=='MESH']
copies={}
for ob in original:
    clone=ob.copy()
    s.collection.objects.link(clone)
    clone.parent=rear
    copies[ob]=clone
for clone in copies.values():
    for m in clone.modifiers:
        if m.type=='BOOLEAN': m.object=copies[m.object]
rear.rotation_euler.z=math.radians(143)
rear.location=Vector((137,29,0))-rear.rotation_euler.to_matrix()@Vector((38,27,0))
bpy.ops.mesh.primitive_plane_add(size=3000,location=(0,0,-.01))
finish((.68,.67,.63),.75)
def light(pos,power,size,aim=(35,20,0)):
    bpy.ops.object.light_add(type='AREA',location=pos)
    ob=bpy.context.object
    ob.data.energy,ob.data.size=power,size
    ob.rotation_euler=(Vector(aim)-ob.location).to_track_quat('-Z','Y').to_euler()

light((-38,75,147),410000,65)
light((197,51,116),260000,75)
light((63,-95,87),78000,88)
target=Vector((87,27,11))
offset=Vector((-35,-115,122))
span=203
bpy.ops.object.camera_add(location=target+offset)
cam=bpy.context.object
cam.data.type,cam.data.ortho_scale='ORTHO',span
cam.rotation_euler=(-offset).to_track_quat('-Z','Y').to_euler()
s.camera=cam
s.render.filepath=str(here/'studio.png')
bpy.ops.render.render(write_still=True)
