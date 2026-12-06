#!/usr/bin/env python3
"""open-pin enclosure — visual evidence renders (read-only inspection).

Method: numpy-stl loads the ACTUAL exported binary STL meshes from enclosure/.
A pure-numpy CPU software rasterizer (orthographic projection, per-pixel
z-buffer, back-face culling, Lambert shading, 2x supersampling) draws the
views — exact hidden-surface removal, no OpenGL/GPU, no painter's-algorithm
artifacts. Text/leaders drawn with PIL (DejaVu fonts shipped with matplotlib).
No source files outside renders/ are modified.

Assembled placement derived from enclosure/openpin_case.py (read-only) and
confirmed against mesh bounding boxes:
  * openpin_case_v.stl  = fused shell+lid, global coords (origin = outer corner,
    X = length, Y = width, Z = up). Used directly for assembled views.
  * openpin_cap_v.stl   = print orientation (flange z=0..1, plunger up, barb at
    top). Assembled it flips onto the lid: z' = (H + CAP_FLANGE_T) - z, axis at
    the global button center (wall + button_pos / button_ped).
  * openpin_clip_v.stl  = profile-down (C-profile in XY, extrusion +Z, 14 wide).
    Assembled: profile x -> X, profile y -> -Z, extrusion -> Y; base top glues
    at the recess ceiling: z' = recess_depth - y, centered on clip_center.
  * openpin_lid_v.stl / openpin_shell_v.stl = modeled in assembled position.

Exploded view: same orientations, vertical display gaps added (clip -22, lid
+18, cap +30 for variant A). Labels/captions state this explicitly.
"""

import json
import os
import struct

import numpy as np
import matplotlib
from stl import mesh as stlmesh
from PIL import Image, ImageDraw, ImageFont

ROOT = r"C:\projects\open-pin"
ENC = os.path.join(ROOT, "enclosure")
OUT = os.path.join(ROOT, "renders")
os.makedirs(OUT, exist_ok=True)

FW, FH, SS = 1800, 1350, 2          # final size, supersample factor
MPL_FONTS = os.path.join(matplotlib.get_data_path(), "fonts", "ttf")
F_TITLE = ImageFont.truetype(os.path.join(MPL_FONTS, "DejaVuSans-Bold.ttf"), 34)
F_SUB = ImageFont.truetype(os.path.join(MPL_FONTS, "DejaVuSans.ttf"), 22)
F_LBL = ImageFont.truetype(os.path.join(MPL_FONTS, "DejaVuSans.ttf"), 24)
F_CAP = ImageFont.truetype(os.path.join(MPL_FONTS, "DejaVuSans.ttf"), 20)

# Global feature coordinates = cavity-local (script DEFAULTS) + wall.
V = {
    "a": dict(L=85.0, W=40.0, H=22.0, wall=2.0,
              button=(52.0, 26.0), led=(52.0, 17.0), mic=(51.0, 7.0),
              spk=(73.0, 20.0), lanyard=(14.0, 4.6),
              clip_center=(42.5, 20.0), recess_depth=0.6,
              usb=(85.0, 13.5, 6.7), switch=(24.35, 0.0, 6.25)),
    "b": dict(L=55.0, W=32.0, H=16.0, wall=1.5,
              button=(50.5, 27.0), led=(49.5, 19.5), mic=(35.5, 6.5),
              spk=(40.0, 16.0), lanyard=(4.5, 16.0),
              clip_center=(27.5, 16.0), recess_depth=0.5,
              usb=(0.0, 14.25, 13.0), switch=(55.0, 12.1, 6.25)),
}

C_CASE = (0.70, 0.77, 0.83)   # fused shell+lid, blue-gray
C_SHELL = (0.62, 0.70, 0.78)
C_LID = (0.80, 0.85, 0.89)
C_CAP = (0.91, 0.56, 0.22)    # orange accent
C_CLIP = (0.45, 0.63, 0.45)   # PETG green-gray


def load_stl(stem):
    m = stlmesh.Mesh.from_file(os.path.join(ENC, stem + ".stl"))
    return np.asarray(m.vectors, dtype=float)


def affine(v, R, t):
    return v @ np.asarray(R, dtype=float).T + np.asarray(t, dtype=float)


def cap_assembled(vk):
    v = V[vk]
    return affine(load_stl(f"openpin_cap_{vk}"),
                  [[1, 0, 0], [0, 1, 0], [0, 0, -1]],
                  [v["button"][0], v["button"][1], v["H"] + 1.0])


def clip_assembled(vk):
    v = V[vk]
    cx, cy = v["clip_center"]
    return affine(load_stl(f"openpin_clip_{vk}"),
                  [[1, 0, 0], [0, 0, 1], [0, -1, 0]],
                  [cx - 13.0, cy - 7.0, v["recess_depth"]])


def face_normals(v):
    n = np.cross(v[:, 1] - v[:, 0], v[:, 2] - v[:, 0])
    ln = np.linalg.norm(n, axis=1)
    ln[ln == 0] = 1.0
    n = n / ln[:, None]
    vol6 = np.einsum("ij,ij->i", v[:, 0], np.cross(v[:, 1], v[:, 2])).sum()
    if vol6 < 0:          # reflection (cap flip) reverses winding
        n = -n
    return n


def cam_dir(elev, azim):
    e, a = np.radians(elev), np.radians(azim)
    return np.array([np.cos(e) * np.cos(a), np.cos(e) * np.sin(a), np.sin(e)])


def render_view(parts, elev, azim, path, title, subtitle, caption,
                labels=(), fit=(0.94, 0.76)):
    cd = cam_dir(elev, azim)
    hint = (np.array([0.0, 0.0, 1.0]) if abs(cd[2]) < 0.99
            else np.array([0.0, 1.0 if cd[2] > 0 else -1.0, 0.0]))
    right = np.cross(hint, cd)
    right /= np.linalg.norm(right)
    up = np.cross(cd, right)
    light = cd + np.array([0.35, 0.25, 0.45])
    light /= np.linalg.norm(light)

    tris, cols = [], []
    for v, base in parts:
        n = face_normals(v)
        keep = n @ cd > 1e-9            # back-face culling (closed meshes)
        vv, nn = v[keep], n[keep]
        inten = 0.38 + 0.62 * np.clip(nn @ light, 0.0, 1.0)
        tris.append(vv)
        cols.append(np.clip(np.asarray(base)[None, :] * inten[:, None], 0, 1))
    tris = np.concatenate(tris)
    cols8 = (np.concatenate(cols) * 255).astype(np.uint8)

    # orthographic projection
    vert = tris.reshape(-1, 3)
    sx, sy, dz = vert @ right, vert @ up, vert @ cd
    cx, cy = (sx.min() + sx.max()) / 2, (sy.min() + sy.max()) / 2
    dx, dy = sx.max() - sx.min(), sy.max() - sy.min()
    W, H = FW * SS, FH * SS
    scale = min(fit[0] * W / dx, fit[1] * H / dy)
    ox, oy = W / 2 - cx * scale, H * 0.515 + cy * scale
    P = np.stack([sx * scale + ox, oy - sy * scale], 1).reshape(-1, 3, 2)
    D = dz.reshape(-1, 3)

    zbuf = np.full((H, W), -1e9)
    img = np.full((H, W, 3), 255, np.uint8)
    for i in range(len(P)):
        (x0, y0), (x1, y1), (x2, y2) = P[i]
        bx0, bx1 = int(max(0, np.floor(min(x0, x1, x2)))), int(min(W - 1, np.ceil(max(x0, x1, x2))))
        by0, by1 = int(max(0, np.floor(min(y0, y1, y2)))), int(min(H - 1, np.ceil(max(y0, y1, y2))))
        if bx1 < bx0 or by1 < by0:
            continue
        den = (y1 - y2) * (x0 - x2) + (x2 - x1) * (y0 - y2)
        if abs(den) < 1e-12:
            continue
        X, Y = np.meshgrid(np.arange(bx0, bx1 + 1) + 0.5,
                           np.arange(by0, by1 + 1) + 0.5)
        w0 = ((y1 - y2) * (X - x2) + (x2 - x1) * (Y - y2)) / den
        w1 = ((y2 - y0) * (X - x2) + (x0 - x2) * (Y - y2)) / den
        w2 = 1.0 - w0 - w1
        m = (w0 >= -1e-6) & (w1 >= -1e-6) & (w2 >= -1e-6)
        if not m.any():
            continue
        depth = w0 * D[i, 0] + w1 * D[i, 1] + w2 * D[i, 2]
        sub = zbuf[by0:by1 + 1, bx0:bx1 + 1]
        upd = m & (depth > sub)
        sub[upd] = depth[upd]
        img[by0:by1 + 1, bx0:bx1 + 1][upd] = cols8[i]

    # crisp edges: darken depth discontinuities (silhouettes, hole rims)
    finite = zbuf[zbuf > -1e8]
    zb = np.where(zbuf > -1e8, zbuf, finite.min() - 50.0)
    gy, gx = np.gradient(zb)
    edge = (np.abs(gx) + np.abs(gy)) > 1.0
    img[edge] = (img[edge] * 0.72).astype(np.uint8)

    im = Image.fromarray(img).resize((FW, FH), Image.LANCZOS)
    draw = ImageDraw.Draw(im)

    def proj(p):
        p = np.asarray(p, float)
        return ((p @ right) * scale + ox) / SS, (oy - (p @ up) * scale) / SS

    for p, s, (ddx, ddy), align in labels:
        x, y = proj(p)
        tx, ty = x + ddx, y + ddy
        draw.line([(x, y), (tx, ty)], fill=(110, 110, 110), width=2)
        draw.ellipse([x - 3, y - 3, x + 3, y + 3], fill=(110, 110, 110))
        if align == "left":
            draw.text((tx + 6, ty), s, font=F_LBL, fill=(20, 20, 20), anchor="lm")
        else:
            draw.text((tx - 6, ty), s, font=F_LBL, fill=(20, 20, 20), anchor="rm")

    draw.text((FW / 2, 38), title, font=F_TITLE, fill=(10, 10, 10), anchor="mm")
    draw.text((FW / 2, 80), subtitle, font=F_SUB, fill=(70, 70, 70), anchor="mm")
    words, lines, cur = caption.split(), [], ""
    for w in words:
        t = (cur + " " + w).strip()
        if draw.textlength(t, font=F_CAP) <= FW - 140:
            cur = t
        else:
            lines.append(cur)
            cur = w
    lines.append(cur)
    y = FH - 34 - (len(lines) - 1) * 26
    for ln in lines:
        draw.text((FW / 2, y), ln, font=F_CAP, fill=(50, 50, 50), anchor="mm")
        y += 26
    im.save(path)
    print("wrote", path)


def stl_check(path):
    """Independent manifold + bbox check of the binary STL (edge pairing)."""
    with open(path, "rb") as f:
        data = f.read()
    n = struct.unpack("<I", data[80:84])[0]
    if len(data) != 84 + 50 * n:
        return {"ok": False, "error": "truncated / not binary STL"}
    dt = np.dtype([("n", "<3f4"), ("v", "<9f4"), ("attr", "<u2")])
    arr = np.frombuffer(data, dtype=dt, count=n, offset=84)
    v = arr["v"].reshape(n, 3, 3).astype(float)
    edges = {}
    for t in np.round(v, 4):
        k = [tuple(p) for p in t]
        for a, b in ((0, 1), (1, 2), (2, 0)):
            e = (k[a], k[b]) if k[a] <= k[b] else (k[b], k[a])
            edges[e] = edges.get(e, 0) + 1
    bad = sum(1 for c in edges.values() if c != 2)
    vol = np.einsum("ij,ij->i", v[:, 0], np.cross(v[:, 1], v[:, 2])).sum() / 6.0
    lo = v.reshape(-1, 3).min(0)
    hi = v.reshape(-1, 3).max(0)
    return {"ok": bool(bad == 0 and vol > 0), "triangles": int(n),
            "non_manifold_edges": bad, "volume_mm3": round(float(vol), 1),
            "bbox_mm": [round(float(x), 3) for x in hi - lo],
            "bbox_min": [round(float(x), 3) for x in lo]}


def main():
    # ---------------- evidence: mesh integrity + envelope ----------------
    report = {}
    for vk in ("a", "b"):
        for part in ("case", "shell", "lid", "cap", "clip"):
            stem = f"openpin_{part}_{vk}"
            rep = stl_check(os.path.join(ENC, stem + ".stl"))
            if part == "case":
                tgt = [V[vk]["L"], V[vk]["W"], V[vk]["H"]]
                rep["dims_target"] = tgt
                rep["dims_ok"] = all(abs(rep["bbox_mm"][i] - tgt[i]) <= 0.15
                                     for i in range(3))
            report[stem] = rep
    with open(os.path.join(OUT, "verification.json"), "w") as f:
        json.dump(report, f, indent=2)
    for k, r in report.items():
        print(k, "OK" if r["ok"] else "FAIL", r.get("dims_ok", ""),
              r["bbox_mm"], "tris", r["triangles"])

    a, b = V["a"], V["b"]
    src_a = "rendered from exported STL: openpin_case_a.stl (fused shell+lid)"
    src_b = "rendered from exported STL: openpin_case_b.stl (fused shell+lid)"

    # ---------------- 1. Variant A assembled iso ----------------
    labels = [
        (a["button"] + (a["H"] + 1.2,), "button cap", (60, -70), "left"),
        (a["spk"] + (a["H"] + 0.2,), "speaker grille Ø20", (95, -25), "left"),
        (a["led"] + (a["H"] + 0.2,), "LED hole Ø3", (105, 35), "left"),
        (a["mic"] + (a["H"] + 0.2,), "mic port Ø1.5", (-35, 85), "right"),
    ]
    render_view(
        [(load_stl("openpin_case_a"), C_CASE), (cap_assembled("a"), C_CAP)],
        27, -62, os.path.join(OUT, "case_a_iso.png"),
        "open-pin Variant A — assembled, isometric (front-top)",
        f"85 × 40 × 22 mm (L×W×H) · {src_a} + openpin_cap_a.stl",
        "Top: Ø20 speaker grille, snap-in button cap, Ø3 LED hole, Ø1.5 mic port. "
        "+X end wall: USB-C cutout; front (Y0) wall: slide-switch slot. "
        "CPU z-buffered orthographic render of the actual exported mesh — not an illustration.",
        labels)

    # ---------------- 2. Variant A back (floor) with clip ----------------
    labels = [
        ((a["clip_center"][0], a["clip_center"][1], -6.3),
         "PETG spring clip (base glued into 26×14×0.6 floor recess)",
         (120, -110), "left"),
        (a["lanyard"] + (0.0,), "lanyard cord hole Ø3.2 (tube through floor+lid)",
         (95, 85), "left"),
    ]
    render_view(
        [(load_stl("openpin_case_a"), C_CASE), (clip_assembled("a"), C_CLIP)],
        -90, -90, os.path.join(OUT, "case_a_back.png"),
        "open-pin Variant A — back (floor face), printed clip mounted",
        "85 × 40 × 22 mm · view from below · openpin_case_a.stl + openpin_clip_a.stl",
        "The printed PETG clip is the zero-cost fallback (metal badge clip is the durable "
        "default); its base glues into the floor recess — no through-holes near the battery. "
        "Lanyard 'loop' = reinforced Ø3.2 cord tube through floor + lid (cord ≤2 mm).",
        labels)

    # ---------------- 3. Variant A top ----------------
    labels = [
        (a["spk"] + (a["H"] + 0.2,), "speaker grille Ø20", (65, -65), "left"),
        (a["button"] + (a["H"] + 1.2,), "button cap", (75, -55), "left"),
        (a["led"] + (a["H"] + 0.2,), "LED Ø3", (85, 25), "left"),
        (a["mic"] + (a["H"] + 0.2,), "mic port Ø1.5", (75, 65), "left"),
        (a["lanyard"] + (a["H"] + 0.2,), "lanyard Ø3.2", (65, 65), "left"),
    ]
    render_view(
        [(load_stl("openpin_case_a"), C_CASE), (cap_assembled("a"), C_CAP)],
        90, -90, os.path.join(OUT, "case_a_top.png"),
        "open-pin Variant A — top (lid outer face)",
        f"85 × 40 × 22 mm · {src_a} + openpin_cap_a.stl",
        "Ø20 hex grille (Ø1.5 holes, 3 mm pitch), button cap Ø12 flange, LED Ø3, "
        "mic port Ø1.5, lanyard Ø3.2, 4× M2 screw counterbores Ø4.2. "
        "Rounded corners R4; the shell/lid parting line is at z=20.",
        labels)

    # ---------------- 4. Variant A side (USB + switch) ----------------
    labels = [
        (a["usb"], "USB-C cutout 12×7", (35, -50), "left"),
        (a["switch"], "slide-switch slot 5.4×2.9", (-65, 75), "right"),
    ]
    render_view(
        [(load_stl("openpin_case_a"), C_CASE), (cap_assembled("a"), C_CAP)],
        12, -55, os.path.join(OUT, "case_a_side.png"),
        "open-pin Variant A — front-right side",
        f"85 × 40 × 22 mm · {src_a} + openpin_cap_a.stl",
        "USB-C cutout 12×7 mm in the +X end wall (TP4056 charger port, z 3.2..10.2); "
        "slide-switch knob slot 5.4×2.9 mm in the front (Y0) wall. "
        "Cap flange stands 1 mm proud of the lid; overall height incl. cap 23 mm.",
        labels)

    # ---------------- 5. Variant A exploded ----------------
    shell = load_stl("openpin_shell_a")
    lid = load_stl("openpin_lid_a") + np.array([0, 0, 18.0])
    cap = cap_assembled("a") + np.array([0, 0, 30.0])
    clip = clip_assembled("a") + np.array([0, 0, -22.0])
    labels = [
        ((58, 26, 52.5), "button cap", (250, -30), "left"),
        ((85, 20, 36.5), "lid (grille + hanging shelves)", (55, 0), "left"),
        ((85, 20, 11.0), "shell", (55, 0), "left"),
        ((55.5, 20, -25.0), "PETG spring clip", (250, 30), "left"),
    ]
    render_view(
        [(clip, C_CLIP), (shell, C_SHELL), (lid, C_LID), (cap, C_CAP)],
        22, -62, os.path.join(OUT, "case_a_exploded.png"),
        "open-pin Variant A — exploded (vertical separation for display)",
        "85 × 40 × 22 mm envelope · openpin_shell_a.stl / openpin_lid_a.stl / "
        "openpin_cap_a.stl / openpin_clip_a.stl",
        "Parts in assembled orientation per openpin_case.py; display gaps added "
        "(clip −22, lid +18, cap +30 mm). Lid inner face carries the amp/mic shelf and "
        "speaker platform on posts; cap shown flipped from its print orientation "
        "(flange on lid, snap barb below); clip base glues into the floor recess.",
        labels, fit=(0.66, 0.76))

    # ---------------- 6. Variant B assembled iso ----------------
    labels = [
        (b["button"] + (b["H"] + 1.2,), "button cap", (60, -65), "left"),
        (b["spk"] + (b["H"] + 0.2,), "speaker grille Ø20", (-85, -45), "right"),
        (b["usb"], "USB-C notch (open top)", (10, -95), "left"),
    ]
    render_view(
        [(load_stl("openpin_case_b"), C_CASE), (cap_assembled("b"), C_CAP)],
        27, -118, os.path.join(OUT, "case_b_iso.png"),
        "open-pin Variant B — assembled, isometric (compact)",
        f"55 × 32 × 16 mm (L×W×H) · {src_b} + openpin_cap_b.stl",
        "XIAO ESP32-S3 variant: open-top USB-C notch in the −X wall (slim cable, "
        "overmold ≤6 mm), slide-switch slot on the +X end, Ø20 grille, button cap, "
        "Ø3 LED hole and Ø1.5 mic port on top. Wall 1.5 mm, corners R3.",
        labels)

    # ---------------- 7. contact sheet ----------------
    files = ["case_a_iso.png", "case_a_top.png", "case_a_side.png",
             "case_a_back.png", "case_a_exploded.png", "case_b_iso.png"]
    tw, th = 900, 675
    sheet = Image.new("RGB", (3 * tw + 40, 2 * th + 30), "white")
    for i, f in enumerate(files):
        im = Image.open(os.path.join(OUT, f)).resize((tw, th), Image.LANCZOS)
        sheet.paste(im, (10 + (i % 3) * (tw + 10), 10 + (i // 3) * (th + 10)))
    sheet.save(os.path.join(OUT, "contact_sheet.png"))
    print("wrote", os.path.join(OUT, "contact_sheet.png"))

    ok = all(r["ok"] for r in report.values()) and \
        all(report[f"openpin_case_{v}"]["dims_ok"] for v in ("a", "b"))
    print("MESH+EVIDENCE RESULT:", "PASS" if ok else "FAIL")


if __name__ == "__main__":
    main()