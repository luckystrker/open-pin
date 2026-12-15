"""Dual-mic + Adafruit 4682 fit prototype. CadQuery 2.8, mm, USB at -Y."""
from itertools import combinations
from pathlib import Path
import argparse
import json
import cadquery as cq
import trimesh

OUT = Path(__file__).parent
L, W, Z = 76, 54, 23
POSTS = [(x, y) for x in (4.6, L-4.6) for y in (4.6, W-4.6)]
KEY, LED, SPK = (60, 14), (50, 20), (14.5, 20)
MICS = [(17, 39), (65, 39)]
SD = (23.3, 30.9, 12.4)


def box(x, y, z, l, w, h, radius=0):
    p = cq.Workplane("XY", origin=(x, y, z)).box(l, w, h, centered=False)
    return p.edges("|Z").fillet(radius) if radius else p


def disc(xy, z, d, h):
    return cq.Workplane("XY", origin=(*xy, z)).circle(d/2).extrude(h)


def shell():
    body = box(0, 0, 0, L, W, Z, 7).edges("<Z").fillet(1.5)
    body = body.cut(box(1.8, 1.8, 1.8, L-3.6, W-3.6, Z, 5.2))
    for pos in POSTS:
        body = body.union(disc(pos, 1.6, 6.4, Z-1.6)).cut(disc(pos, Z-4.4, 3.3, 5))
    for x in (1.5, L-4.2):
        body = body.union(box(x, 10, 1.6, 2.7, 34, 8.9))
    # USB, slide, coax exit and a recessed finger opening around the card.
    for cut in [box(28,-1,13.3,14,4,11), box(56,51,3.4,6.5,4,3.6),
                box(44.5,51,19.5,3.6,4,5), box(22.8,51,12,26.4,4,4.3),
                box(28,51,15,16,4,3.8)]:
        body = body.cut(cut)
    body = body.union(box(75, 21.5, 5, 6.5, 11, 11, 2))
    return body.cut(disc((78.7,27), 4, 2.6, 13))


def tray():
    p = box(8.5, 2.3, 10.5, 59, 49.2, 1.6)
    p = p.union(box(2.3, 9, 10.5, 71.4, 36, 1.6))
    # Open underside access to Plus pads, SD solder row and audio harness.
    for x,y,l,w in [(30.25,4,9.5,18), (24.6,29,22.8,6.5), (53,25,12,5),
                    (11,32,8,11), (54,34,10,9)]:
        p = p.cut(box(x,y,10,l,w,3,.9))
    for x in (28.6,40.0):
        p = p.union(box(x,4,12,1.4,17,2.1))
    # Card guide rails and stops behind the PCB to take insertion force.
    for x in (21.5,49.1):
        p = p.union(box(x,32,12,1.4,18,2.2))
    for x in (22,47):
        p = p.union(box(x,28.9,12,3,1.6,2.2))
    return p.union(box(57,12,12,6,4,5.2))


def lid():
    p = box(0,0,Z,L,W,2,7).edges(">Z").chamfer(.65)
    for xy in POSTS:
        p = p.cut(disc(xy,Z-1,2.4,4)).cut(disc(xy,Z+1.4,4.5,1))
    for xy,d in [(KEY,10.6),(LED,3.6),*( (m,2) for m in MICS )]:
        p = p.cut(disc(xy,Z-1,d,4))
    for n,length in enumerate((6,11,15,17,18,17,15,11,6)):
        slot = cq.Workplane("XY",origin=(SPK[0]+(n-4)*2,SPK[1],Z-1))
        p = p.cut(slot.slot2D(length,1,90).extrude(4))
    return p.cut(disc(KEY,Z+1.6,14,1).cut(disc(KEY,Z+1.5,12.4,2)))


def key():
    return disc(KEY,22.3,12.6,.7).union(disc(KEY,22.8,10,3.1)).edges(">Z").fillet(.9)


def envelopes():
    p = {
        "cell": box(8.5,8.5,2.3,37,26,6),
        "amp": box(49,10,2.3,19,20,4),
        "connector": box(11,2.4,2.3,15,5.5,6),
        "switch": box(54.75,48.2,3.2,8.5,3.8,4),
        "actuator_sweep": box(56.5,52,3.9,5.5,2.8,2.6),
        "plus": box(26.1,2.4,14.4,17.8,21.2,5.2),
        "usb": box(30.5,.85,14.65,9,1.55,4.3),
        "speaker": disc(SPK,17,21,5.5),
        "mic_L": box(13.5,32,20.3,16,14,2.2),
        "mic_R": box(52.5,32,20.3,16,14,2.2),
        "reader": box(*SD,25.4,22.86,3.5),
        "button": box(57,11,17.2,6,6,4.3),
        "plunger": disc(KEY,21.5,3.5,.7),
        "led": disc(LED,19.7,4.5,1).union(disc(LED,20.7,3,4)),
    }
    for i,xy in enumerate(POSTS):
        p[f"screw{i}"] = disc(xy,20.4,2,4).union(disc(xy,24.4,4,1.2))
    return p


def check(parts, reader=None):
    shapes = {k:v.val() for k,v in parts.items()}
    for k,s in shapes.items():
        assert s.isValid() and len(s.Solids())==1, k
    pairs = list(combinations(shapes,2))
    for a,b in pairs:
        assert shapes[a].intersect(shapes[b]).Volume()<1e-5, (a,b)
    # Card travel past the socket, cable corridor, USB overmould and key press.
    gauges = {
        "card": (box(29.5,52.8,14,13,20,2.1), {"reader"}),
        "coax": (box(45.4,22,20.2,1.8,34,1.8), set()),
        "plug": (box(29,-8,14.05,12,8.85,6.4), set()),
        "pressed": (parts["key"].translate((0,0,-.5)), {"key","plunger"}),
    }
    for name,(test,skip) in gauges.items():
        for key,s in shapes.items():
            if key not in skip:
                assert s.intersect(test.val()).Volume()<1e-5, (name,key)
    # Plus v1.1 B.Cu contacts and pin rows, transformed from Seeed KiCad.
    # Do not let the adhesive rails block either set of solder joints.
    for x in (27.38, 42.62):
        strip = box(x-.99,4,12.2,1.98,17,2.2)
        assert shapes["tray"].intersect(strip.val()).Volume()<1e-5
    for x,y in [(36,18.1),(34.1,18.1)]:
        pad = box(x-1,y-1.6,10,2,3.2,4.4)
        assert shapes["tray"].intersect(pad.val()).Volume()<1e-5
    if reader:
        solids = cq.importers.importStep(reader).solids().vals()
        exact = cq.Compound.makeCompound(solids).translate(SD)
        assert exact.cut(shapes["reader"]).Volume()<1e-5, "4682 outside allowance"
    return {"pairs":len(pairs), "reader_step_checked":bool(reader), "gauges":list(gauges), "mic_spacing_mm":MICS[1][0]-MICS[0][0],
            "gaps_mm":{a+"/"+b:round(shapes[a].distance(shapes[b]),3) for a,b in [
                ("cell","tray"),("reader","tray"),("reader","speaker"),("reader","mic_L"),
                ("plus","speaker"),("plus","lid"),("key","plunger"),("mic_R","shell")]}}


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--reader",help="Optional unmodified Adafruit 4682 STEP")
    args = parser.parse_args()
    printed = dict(shell=shell(), tray=tray(), lid=lid(), key=key())
    parts = {**printed, **envelopes()}
    report = check(parts,args.reader)
    report["print_mm"] = {}
    assembly = cq.Assembly(name="open-pin-v4")
    for name,p in parts.items():
        assembly.add(p,name=name)
        if name in printed:
            cq.exporters.export(p,str(OUT/(name+".step")))
            mesh = OUT/(name+".stl")
            cq.exporters.export(p,str(mesh),tolerance=.025,angularTolerance=.1)
            obj = trimesh.load_mesh(mesh)
            assert obj.is_volume and obj.body_count==1, name
            report["print_mm"][name] = obj.extents.round(3).tolist()
            obj.apply_translation(-obj.bounds[0])
            obj.export(OUT/(name+".3mf"))
    assembly.export(str(OUT/"assembly.step"))
    (OUT/"checks.json").write_text(json.dumps(report,indent=2)+"\n")
    print(report)


if __name__=="__main__":
    main()
