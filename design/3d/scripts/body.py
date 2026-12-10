"""Toyota Aqua (NHP10, 2011-2014 pre-facelift) body shell and glass.

Run inside Blender. Traced from Toyota's own line drawings in the Aqua rescue
manual ER20L0J (2011-12): the side elevation on p.5 (scaled from the wheel
centres = 2550 mm wheelbase, heights normalised to the official 1445 mm) and the
plan view on p.14 (widths). Official dimensions 3995 x 1695 x 1445 mm.

The shell is a loft of cross-sections every 25 mm along Y. Each section is
built from per-station values interpolated from the tables below:
    zb   underside / sill line          wb   maximum half width (plan view)
    zsh  shoulder: beltline / fender top wsh  half width at the shoulder
    zt   centreline top (side silhouette) wdt  half width at the window top
Front faces -Y, +X is the car's LEFT side, origin on the ground between axles.

Faces are tagged for the glass objects using the traced window outline (DLO),
the B-pillar, the rear door division bar, and the windshield and back glass
ranges. `body_details.py` adds lamps, grilles, mirrors, spoiler and badges.
"""
import importlib
import os
import sys
from math import pi, sin

import bmesh
import bpy

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import xray_common as xc  # noqa: E402

importlib.reload(xc)

Y_FRONT, Y_REAR = -2.078, 1.916
STEP = 0.025

# ---- centreline top: traced every 25 mm (antenna removed), plus nose and hatch
ZT = [(-2.078, 0.64), (-2.065, 0.68), (-2.05, 0.705), (-2.03, 0.727), (-2.015, 0.742)] + [
    (-2.0, 0.7513), (-1.975, 0.7722), (-1.95, 0.7892), (-1.925, 0.8062), (-1.9, 0.8224), (-1.875, 0.8364),
    (-1.85, 0.8493), (-1.825, 0.859), (-1.8, 0.8685), (-1.775, 0.8801), (-1.75, 0.8878), (-1.725, 0.8963),
    (-1.7, 0.9057), (-1.675, 0.9147), (-1.65, 0.9205), (-1.625, 0.9262), (-1.6, 0.9339), (-1.575, 0.9409),
    (-1.55, 0.9454), (-1.525, 0.95), (-1.5, 0.9531), (-1.475, 0.9569), (-1.45, 0.9607), (-1.425, 0.9625),
    (-1.4, 0.9646), (-1.375, 0.9723), (-1.35, 0.9761), (-1.325, 0.978), (-1.3, 0.98), (-1.275, 0.98),
    (-1.25, 0.981), (-1.225, 0.9838), (-1.2, 0.9877), (-1.175, 0.9954), (-1.15, 1.003), (-1.125, 1.0107),
    (-1.1, 1.0261), (-1.075, 1.0394), (-1.05, 1.0526), (-1.025, 1.0657), (-1.0, 1.0789), (-0.975, 1.0921),
    (-0.95, 1.1053), (-0.925, 1.1185), (-0.9, 1.1317), (-0.875, 1.1452), (-0.85, 1.158), (-0.825, 1.1721),
    (-0.8, 1.1844), (-0.775, 1.1976), (-0.75, 1.2106), (-0.725, 1.2221), (-0.7, 1.2336), (-0.675, 1.2465),
    (-0.65, 1.2567), (-0.625, 1.269), (-0.6, 1.2797), (-0.575, 1.2913), (-0.55, 1.3009), (-0.525, 1.3103),
    (-0.5, 1.3182), (-0.475, 1.329), (-0.45, 1.3374), (-0.425, 1.3451), (-0.4, 1.3531), (-0.375, 1.3625),
    (-0.35, 1.3681), (-0.325, 1.3758), (-0.3, 1.3828), (-0.275, 1.3874), (-0.25, 1.3912), (-0.225, 1.3955),
    (-0.2, 1.401), (-0.175, 1.4065), (-0.15, 1.4082), (-0.125, 1.4137), (-0.1, 1.4143), (-0.075, 1.4181),
    (-0.05, 1.4219), (-0.025, 1.4258), (0.0, 1.4258), (0.025, 1.4296), (0.05, 1.4335), (0.075, 1.4335),
    (0.1, 1.4373), (0.15, 1.4373), (0.175, 1.4412), (0.25, 1.4412), (0.275, 1.445), (0.475, 1.445),
    (0.5, 1.4412), (0.575, 1.4412), (0.6, 1.4373), (0.65, 1.4373), (0.675, 1.4335), (0.7, 1.4335),
    (0.725, 1.4296), (0.775, 1.4296), (0.8, 1.4258), (0.825, 1.4258), (0.85, 1.4219), (0.875, 1.4219),
    (0.9, 1.4181), (0.925, 1.4181), (0.95, 1.4143), (0.975, 1.4143), (1.0, 1.4104), (1.025, 1.4104),
    (1.05, 1.4066), (1.075, 1.4066), (1.1, 1.4015), (1.125, 1.3987), (1.15, 1.396), (1.175, 1.3932),
    (1.2, 1.3905), (1.225, 1.3877), (1.25, 1.385), (1.275, 1.3822), (1.3, 1.3797), (1.325, 1.3764),
    (1.35, 1.3747), (1.375, 1.372), (1.4, 1.3681), (1.425, 1.3643),
] + [
    # back glass under the roof spoiler, back door, rear combination lamps, bumper
    (1.45, 1.358), (1.50, 1.345), (1.55, 1.315), (1.60, 1.262), (1.65, 1.19), (1.70, 1.11),
    (1.74, 1.045), (1.761, 1.034), (1.78, 0.995), (1.80, 0.957), (1.82, 0.918), (1.843, 0.88),
    (1.854, 0.842), (1.862, 0.70), (1.872, 0.62), (1.885, 0.573), (1.90, 0.55), (1.91, 0.52), (1.916, 0.47),
]

ZB = [(-2.078, 0.44), (-2.068, 0.30), (-2.056, 0.235), (-2.03, 0.22), (-1.9, 0.218), (1.55, 0.218),
      (1.60, 0.255), (1.65, 0.28), (1.75, 0.30), (1.85, 0.32), (1.90, 0.35), (1.916, 0.40)]

WB = [(-2.078, 0.14), (-2.06, 0.28), (-2.04, 0.40), (-2.02, 0.47), (-1.98, 0.57), (-1.94, 0.65),
      (-1.88, 0.72), (-1.82, 0.77), (-1.72, 0.80), (-1.62, 0.825), (-1.43, 0.84), (-1.25, 0.8475),
      (1.25, 0.8475), (1.45, 0.842), (1.55, 0.83), (1.644, 0.815), (1.74, 0.77), (1.80, 0.72),
      (1.842, 0.645), (1.88, 0.52), (1.901, 0.40), (1.916, 0.22)]

ZSH = [(-2.078, 0.58), (-2.04, 0.66), (-2.0, 0.69), (-1.9, 0.77), (-1.75, 0.84), (-1.55, 0.885),
       (-1.3, 0.925), (-1.15, 0.945), (-1.0, 0.935), (-0.88, 0.92), (-0.5, 0.915), (0.0, 0.94),
       (0.5, 0.96), (0.92, 0.985), (1.2, 1.0), (1.45, 1.0), (1.6, 0.985), (1.70, 0.955), (1.76, 0.925),
       (1.80, 0.88), (1.854, 0.80), (1.88, 0.52), (1.916, 0.43)]

WSH = [(-2.078, 0.10), (-2.04, 0.32), (-2.0, 0.42), (-1.9, 0.56), (-1.8, 0.64), (-1.6, 0.69),
       (-1.3, 0.705), (-1.12, 0.72), (-1.0, 0.76), (-0.83, 0.778), (-0.24, 0.771), (0.35, 0.757),
       (0.65, 0.745), (1.0, 0.74), (1.25, 0.735), (1.45, 0.725), (1.644, 0.70), (1.74, 0.66),
       (1.80, 0.62), (1.842, 0.56), (1.88, 0.45), (1.916, 0.18)]

WDT = [(-2.078, 0.08), (-2.0, 0.36), (-1.9, 0.48), (-1.7, 0.56), (-1.4, 0.59), (-1.16, 0.62),
       (-1.10, 0.73), (-1.0, 0.735), (-0.83, 0.71), (-0.535, 0.635), (-0.24, 0.575), (0.35, 0.565),
       (0.65, 0.555), (1.0, 0.54), (1.25, 0.53), (1.45, 0.51), (1.6, 0.52), (1.74, 0.55), (1.80, 0.53),
       (1.854, 0.48), (1.916, 0.15)]

# window opening (DLO) in the side view, (y, z)
DLO = [(-0.875, 0.925), (-0.5, 0.915), (0.0, 0.94), (0.5, 0.96), (0.93, 0.985), (1.00, 0.99),
       (1.12, 1.085), (1.20, 1.185), (1.215, 1.25), (1.19, 1.29), (1.0, 1.33), (0.7, 1.37),
       (0.4, 1.385), (0.1, 1.38), (-0.1, 1.365), (-0.3, 1.32), (-0.5, 1.25), (-0.7, 1.155),
       (-0.82, 1.05), (-0.87, 0.97)]


def b_pillar(z):
    t = max(0.0, min(1.0, (z - 0.94) / 0.44))
    return 0.12 + 0.07 * t, 0.235 + 0.035 * t


DIVISION_BAR = (0.875, 0.93)   # rear door glass / fixed quarter glass


def interp(table, y):
    if y <= table[0][0]:
        return table[0][1]
    for (y0, v0), (y1, v1) in zip(table, table[1:]):
        if y0 <= y <= y1:
            return v0 + (v1 - v0) * (y - y0) / (y1 - y0) if y1 > y0 else v1
    return table[-1][1]


def smoothed(table, ys, window):
    raw = [interp(table, y) for y in ys]
    out = []
    for i in range(len(raw)):
        a, b = max(0, i - window), min(len(raw), i + window + 1)
        # keep the end stations exact so the nose and tail stay where they are
        out.append(raw[i] if i in (0, len(raw) - 1) else sum(raw[a:b]) / (b - a))
    return out


def inside(poly, y, z):
    c = False
    for (y0, z0), (y1, z1) in zip(poly, poly[1:] + poly[:1]):
        if (z0 > z) != (z1 > z) and y < (y1 - y0) * (z - z0) / (z1 - z0) + y0:
            c = not c
    return c


def stations():
    n = int(round((Y_REAR - Y_FRONT) / STEP))
    return [Y_FRONT + (Y_REAR - Y_FRONT) * i / n for i in range(n + 1)]


def half_section(zb, wb, zsh, wsh, zt, wdt):
    wsh = min(wsh, wb - 0.015)
    wdt = min(wdt, wsh - 0.01)
    h = max(zt - zsh, 0.004)
    zdt = zt - min(0.065, 0.70 * h)
    zre = zt - min(0.022, 0.25 * h)
    wre = max(wdt - 0.05, 0.03)
    pts = [
        (0.0, zb),
        (max(wb - 0.10, 0.02), zb),
        (wb - 0.025, zb + 0.05),
        (wb, zb + 0.40 * (zsh - zb)),
        (wb - 0.006, zb + 0.72 * (zsh - zb)),
        (wsh + 0.55 * (wb - wsh), zsh - 0.025),
        (wsh, zsh),
    ]
    for t in (0.2, 0.4, 0.6, 0.8):            # side glass band, slightly bowed
        pts.append((wsh + (wdt - wsh) * t + 0.012 * sin(pi * t), zsh + (zdt - zsh) * t))
    pts += [
        (wdt, zdt),
        (wre, zre),
        (0.66 * wre, zt - 0.006),
        (0.33 * wre, zt - 0.0015),
        (0.0, zt),
    ]
    return pts                                  # 16 points, segments 0..14


SIDE_GLASS_SEGS = range(6, 11)
TOP_SEGS = (12, 13, 14)


# material slots: 0 shell, 1 windshield, 2 back glass, 3 side glass right, 4 side glass left
def classify(seg, side, yc, xc_, zc):
    if seg in TOP_SEGS:
        ax = abs(xc_)
        ws_base = -1.125 + 0.06 * (ax / 0.7) ** 2
        ws_top = -0.30 - 0.04 * (ax / 0.55) ** 2
        if ws_base < yc < ws_top:
            return 1
        if 1.47 < yc < 1.745 and zc > 1.0:
            return 2
    if seg in SIDE_GLASS_SEGS and inside(DLO, yc, zc):
        b0, b1 = b_pillar(zc)
        if not (b0 <= yc <= b1) and not (DIVISION_BAR[0] <= yc <= DIVISION_BAR[1]):
            return 4 if side == "left" else 3
    return 0


GLASS_RGB = (0.20, 0.30, 0.36)
MATERIALS = [
    ("mat_body_shell", (0.78, 0.80, 0.83), 0.30, 0.30),
    ("mat_body_glass_windshield", GLASS_RGB, 0.18, 0.05),
    ("mat_body_glass_rear", GLASS_RGB, 0.18, 0.05),
    ("mat_body_glass_side_right", GLASS_RGB, 0.18, 0.05),
    ("mat_body_glass_side_left", GLASS_RGB, 0.18, 0.05),
]


def build_shell_mesh():
    ys = stations()
    zt = smoothed(ZT, ys, 1)
    zb = smoothed(ZB, ys, 1)
    wb = smoothed(WB, ys, 2)
    zsh = smoothed(ZSH, ys, 2)
    wsh = smoothed(WSH, ys, 2)
    wdt = smoothed(WDT, ys, 1)

    bm = bmesh.new()
    rings = []
    for i, y in enumerate(ys):
        half = half_section(zb[i], wb[i], zsh[i], wsh[i], zt[i], wdt[i])
        right = [(x, z) for x, z in half]                     # +X: car's left
        left = [(-x, z) for x, z in half[1:15]][::-1]          # -X: car's right
        rings.append([bm.verts.new((x, y, z)) for x, z in right + left])
    n = len(rings[0])                                          # 30
    for i in range(len(rings) - 1):
        for k in range(n):
            a, b = rings[i][k], rings[i][(k + 1) % n]
            c, d = rings[i + 1][(k + 1) % n], rings[i + 1][k]
            f = bm.faces.new((a, b, c, d))
            seg, side = (k, "left") if k <= 14 else (29 - k, "right")
            cen = f.calc_center_median()
            f.material_index = classify(seg, side, cen.y, cen.x, cen.z)
    bm.faces.new(rings[0])
    bm.faces.new(rings[-1])
    bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
    me = bpy.data.meshes.new("body_tmp")
    bm.to_mesh(me)
    bm.free()
    for spec in MATERIALS:
        me.materials.append(xc.make_mat(*spec))
    return me


# wheel arches: centred on the axle at wheel-centre height, radius to the arch top in the drawing
ARCHES = [(xc.FRONT_AXLE_Y, 0.357), (xc.REAR_AXLE_Y, 0.338)]
ARCH_Z = 0.30
ARCH_INNER_X = 0.51

SPLIT = [
    (0, "part_body_shell", "Body shell"),
    (1, "part_body_glass_windshield", "Windshield"),
    (2, "part_body_glass_rear", "Back door glass"),
    (3, "part_body_glass_side_right", "Side windows (right)"),
    (4, "part_body_glass_side_left", "Side windows (left)"),
]


def _arch_cutters():
    from math import radians
    from mathutils import Matrix
    bm = bmesh.new()
    depth = 0.5
    for y, r in ARCHES:
        for s in (1, -1):
            m = Matrix.Translation((s * (ARCH_INNER_X + depth / 2), y, ARCH_Z)) @ Matrix.Rotation(radians(90), 4, "Y")
            bmesh.ops.create_cone(bm, cap_ends=True, cap_tris=False, segments=48,
                                  radius1=r, radius2=r, depth=depth, matrix=m)
    me = bpy.data.meshes.new("arch_cutters")
    bm.to_mesh(me)
    bm.free()
    return me


def build():
    me = build_shell_mesh()
    mats = list(me.materials)
    tmp = bpy.data.objects.new("body_tmp", me)
    cutter = bpy.data.objects.new("arch_cutters", _arch_cutters())
    for o in (tmp, cutter):
        bpy.context.scene.collection.objects.link(o)
    mod = tmp.modifiers.new("Arches", "BOOLEAN")
    mod.operation = "DIFFERENCE"
    mod.solver = "EXACT"
    mod.object = cutter
    dg = bpy.context.evaluated_depsgraph_get()
    final = bpy.data.meshes.new_from_object(tmp.evaluated_get(dg))
    for o in (tmp, cutter):
        xc.remove_object(o.name)
    xc.remove_object("body_cage")

    parts = []
    for slot, name, display in SPLIT:
        bm = bmesh.new()
        bm.from_mesh(final)
        bmesh.ops.delete(bm, geom=[f for f in bm.faces if f.material_index != slot], context="FACES")
        bmesh.ops.delete(bm, geom=[v for v in bm.verts if not v.link_faces], context="VERTS")
        for f in bm.faces:
            f.material_index = 0
            f.smooth = True
        pm = bpy.data.meshes.new(name)
        bm.to_mesh(pm)
        bm.free()
        parts.append(xc.new_part(name, pm, "Body", display, "body", material=mats[slot]))
    bpy.data.meshes.remove(final)
    return parts


if __name__ == "__main__":
    for o in build():
        print(o.name, "tris:", xc.triangles(o), "loc:", tuple(round(c, 3) for c in o.location),
              "size:", tuple(round(d, 3) for d in o.dimensions))
