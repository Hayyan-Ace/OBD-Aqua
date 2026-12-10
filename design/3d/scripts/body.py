"""Toyota Aqua (NHP10, 2011-2014 pre-facelift) body shell and glass.

Run inside Blender. Traced from Toyota's own line drawings in the Aqua rescue
manual ER20L0J (2011-12): the side elevation on p.5 (scaled from the wheel
centres = 2550 mm wheelbase, heights normalised to the official 1445 mm) and the
plan view on p.14 (widths). Official dimensions 3995 x 1695 x 1445 mm.

The shell is a loft of cross-sections every 20 mm along Y. Each section is
built from per-station values interpolated from the tables below:
    zb   underside / sill line          wb   maximum half width (plan view)
    zsh  shoulder: beltline / fender top wsh  half width at the shoulder
    zt   centreline top (side silhouette) wdt  half width at the window top
Front faces -Y, +X is the car's LEFT side, origin on the ground between axles.

Each section is a Catmull-Rom curve through its control points. The glass is
cut out with exact booleans against prisms of smoothed outlines: the traced
window opening (DLO) split at the B-pillar and the rear door division bar, the
windshield in plan view and the back glass in rear view. The uncut closed shell
is kept as the mesh `_body_closed` (fake user, not exported) for body_details.py. `body_details.py` adds lamps, grilles, mirrors, spoiler and badges.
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
STEP = 0.02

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


# B-pillar edges and the rear door division bar (side view, linear in z)
def b_pillar_front(z):
    return 0.12 + 0.07 * (z - 0.94) / 0.44


def b_pillar_rear(z):
    return 0.235 + 0.035 * (z - 0.94) / 0.44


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


def stations():
    n = int(round((Y_REAR - Y_FRONT) / STEP))
    return [Y_FRONT + (Y_REAR - Y_FRONT) * i / n for i in range(n + 1)]


def half_section(zb, wb, zsh, wsh, zt, wdt):
    """Control points of one half cross-section, bottom centre -> top centre."""
    zsh = max(zsh, zb + 0.07)       # keep the tiny end sections from folding over
    zt = max(zt, zsh + 0.012)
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
    return pts


def catmull(pts, sub):
    """Catmull-Rom through the control points (open curve, ends mirrored so x stays 0 at the centre)."""
    ext = [(-pts[1][0], pts[1][1])] + pts + [(-pts[-2][0], pts[-2][1])]
    out = []
    for i in range(1, len(ext) - 2):
        p0, p1, p2, p3 = ext[i - 1], ext[i], ext[i + 1], ext[i + 2]
        for k in range(sub):
            t = k / sub
            t2, t3 = t * t, t * t * t
            out.append(tuple(0.5 * (2 * p1[j] + (-p0[j] + p2[j]) * t + (2 * p0[j] - 5 * p1[j] + 4 * p2[j] - p3[j]) * t2
                                    + (-p0[j] + 3 * p1[j] - 3 * p2[j] + p3[j]) * t3) for j in (0, 1)))
    out.append(pts[-1])
    out[0] = (0.0, out[0][1])
    return out


SECTION_SUB = 3

GLASS_RGB = (0.20, 0.30, 0.36)
SHELL_MAT = ("mat_body_shell", (0.78, 0.80, 0.83), 0.30, 0.30)
GLASS_MATS = {
    "part_body_glass_windshield": ("mat_body_glass_windshield", GLASS_RGB, 0.18, 0.05),
    "part_body_glass_rear": ("mat_body_glass_rear", GLASS_RGB, 0.18, 0.05),
    "part_body_glass_side_right": ("mat_body_glass_side_right", GLASS_RGB, 0.18, 0.05),
    "part_body_glass_side_left": ("mat_body_glass_side_left", GLASS_RGB, 0.18, 0.05),
}


def build_loft():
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
        half = catmull(half_section(zb[i], wb[i], zsh[i], wsh[i], zt[i], wdt[i]), SECTION_SUB)
        ring = half + [(-x, z) for x, z in half[1:-1]][::-1]      # +X (car's left) first, then -X
        rings.append([bm.verts.new((x, y, z)) for x, z in ring])
    n = len(rings[0])
    for i in range(len(rings) - 1):
        for k in range(n):
            bm.faces.new((rings[i][k], rings[i][(k + 1) % n], rings[i + 1][(k + 1) % n], rings[i + 1][k]))
    caps = [bm.faces.new(rings[0]), bm.faces.new(rings[-1])]
    # triangulate the end caps: an offset copy of a big n-gon is no longer planar, which upsets booleans
    bmesh.ops.triangulate(bm, faces=caps, quad_method="BEAUTY", ngon_method="BEAUTY")
    bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
    me = bpy.data.meshes.new("_body_loft")
    bm.to_mesh(me)
    bm.free()
    return me


# wheel arches: centred on the axle at wheel-centre height, radius to the arch top in the drawing
ARCHES = [(xc.FRONT_AXLE_Y, 0.357), (xc.REAR_AXLE_Y, 0.338)]
ARCH_Z = 0.30
ARCH_INNER_X = 0.51


def arch_cutters():
    from math import radians
    from mathutils import Matrix
    bm = bmesh.new()
    depth = 0.5
    for y, r in ARCHES:
        for s in (1, -1):
            m = Matrix.Translation((s * (ARCH_INNER_X + depth / 2), y, ARCH_Z)) @ Matrix.Rotation(radians(90), 4, "Y")
            bmesh.ops.create_cone(bm, cap_ends=True, cap_tris=False, segments=72,
                                  radius1=r, radius2=r, depth=depth, matrix=m)
    me = bpy.data.meshes.new("_arch_cutters")
    bm.to_mesh(me)
    bm.free()
    return me


# ------------------------------------------------------------------ glass outlines
# side windows (y, z): the traced window opening, rounded, split at the B-pillar and division bar
DLO_ROUND = xc.round_poly(DLO, radius=0.03)


def side_windows():
    front = xc.clip_poly(DLO_ROUND, lambda y, z: b_pillar_front(z) - y)
    rear = xc.clip_poly(xc.clip_poly(DLO_ROUND, lambda y, z: y - b_pillar_rear(z)),
                        lambda y, z: DIVISION_BAR[0] - y)
    quarter = xc.clip_poly(DLO_ROUND, lambda y, z: y - DIVISION_BAR[1])
    return [xc.round_poly(p, radius=0.012) for p in (front, rear, quarter)]


def windshield_outline():
    """Plan view (x, y): cowl edge, A-pillar edges (window top width less the pillar), roof header."""
    def y_base(x):
        return -1.115 + 0.075 * (x / 0.70) ** 2

    def y_top(x):
        return -0.29 - 0.05 * (x / 0.56) ** 2

    def side_x(y):
        return interp(WDT, y) - 0.045

    xb = side_x(-1.08)
    yt = -0.33
    xt = side_x(yt)
    pts = [(-xb + 2 * xb * i / 30, y_base(-xb + 2 * xb * i / 30)) for i in range(31)]
    y0 = y_base(xb)
    pts += [(side_x(y0 + (yt - y0) * i / 30), y0 + (yt - y0) * i / 30) for i in range(1, 31)]
    pts += [(xt - 2 * xt * i / 30, y_top(xt - 2 * xt * i / 30)) for i in range(1, 30)]
    pts += [(-side_x(yt + (y0 - yt) * i / 30), yt + (y0 - yt) * i / 30) for i in range(0, 30)]
    return xc.round_poly(pts, radius=0.05)


# back glass, rear view (x, z)
BACK_GLASS = xc.round_poly([(-0.47, 1.0), (0.47, 1.0), (0.43, 1.295), (-0.43, 1.295)], radius=0.06)

CLOSED_REF = "_body_closed"   # the uncut closed shell, kept (fake user, not exported) for body_details.py


def build():
    me = build_loft()
    me.materials.append(xc.make_mat(*SHELL_MAT))
    me = xc.boolean(me, arch_cutters(), "DIFFERENCE", keep_cutter_faces=True)
    # keep the cutter faces (the arch tunnels) as shell
    for i in range(len(me.materials) - 1, 0, -1):
        me.materials.pop(index=i)
    for poly in me.polygons:
        poly.material_index = 0

    old = bpy.data.meshes.get(CLOSED_REF)
    if old:
        bpy.data.meshes.remove(old)
    ref = me.copy()
    ref.name = CLOSED_REF
    ref.use_fake_user = True

    cutters = [
        ("side", lambda: xc.prism(side_windows(), "X", -1.3, 1.3)),
        ("part_body_glass_windshield", lambda: xc.prism([windshield_outline()], "Z", 0.98, 2.0)),
        ("part_body_glass_rear", lambda: xc.prism([BACK_GLASS], "Y", 1.35, 2.4)),
    ]
    pieces = {}
    shell = me
    for key, make in cutters:
        pieces[key] = xc.boolean(shell.copy(), make(), "INTERSECT")
        cut = xc.boolean(shell, make(), "DIFFERENCE")
        shell = cut

    # split the side glass by side (+X is the car's left)
    side = pieces.pop("side")
    for name, sign in (("part_body_glass_side_left", 1), ("part_body_glass_side_right", -1)):
        bm = bmesh.new()
        bm.from_mesh(side)
        bmesh.ops.delete(bm, geom=[f for f in bm.faces if f.calc_center_median().x * sign < 0], context="FACES")
        bmesh.ops.delete(bm, geom=[v for v in bm.verts if not v.link_faces], context="VERTS")
        pm = bpy.data.meshes.new(name)
        bm.to_mesh(pm)
        bm.free()
        pieces[name] = pm
    bpy.data.meshes.remove(side)

    displays = {
        "part_body_shell": "Body shell",
        "part_body_glass_windshield": "Windshield",
        "part_body_glass_rear": "Back door glass",
        "part_body_glass_side_right": "Side windows (right)",
        "part_body_glass_side_left": "Side windows (left)",
    }
    pieces["part_body_shell"] = shell
    xc.remove_object("body_cage")
    parts = []
    for name, display in displays.items():
        pm = pieces[name]
        pm.materials.clear()
        for poly in pm.polygons:
            poly.use_smooth = True
        mat = xc.make_mat(*(SHELL_MAT if name == "part_body_shell" else GLASS_MATS[name]))
        parts.append(xc.new_part(name, pm, "Body", display, "body", material=mat))
    return parts


if __name__ == "__main__":
    for o in build():
        print(o.name, "tris:", xc.triangles(o), "loc:", tuple(round(c, 3) for c in o.location),
              "size:", tuple(round(d, 3) for d in o.dimensions))
