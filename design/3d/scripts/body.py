"""Generic small-hatchback body placeholder for the x-ray model.

Run inside Blender (MCP or the Text editor). Builds `body_cage`: a lofted cage of
cross-section rings along Y with a Subdivision Surface modifier. Faces carry
material indices that `body_finalize.py` later splits into the shell and glass
objects. Deliberately unbranded: proportions only (3995 x 1695 x 1445 mm,
wheelbase 2550 mm). Front faces -Y, origin on the ground between the axles.
"""
import os
import sys

import bpy
import bmesh
from mathutils import Vector

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import importlib
import xray_common as xc
importlib.reload(xc)


def belt(y):
    # Wedge belt line: lower at the cowl, higher at the tail.
    return 0.86 + (y + 1.0) * (0.10 / 2.6)


B = None  # use belt(y)

# (y, z bottom, z belt, z top, half width). Top values overshoot the target
# height because the subdivision surface pulls them in; body_finalize rescales.
RINGS = [
    (-2.060, 0.34, 0.58, 0.64, 0.70),   # nose face
    (-2.030, 0.24, 0.66, 0.72, 0.79),
    (-1.900, 0.20, 0.73, 0.79, 0.83),
    (-1.600, 0.18, 0.79, 0.87, 0.845),
    (-1.280, 0.17, 0.835, 0.93, 0.8475),  # front axle
    (-1.000, 0.16, 0.86, 0.985, 0.8475),  # cowl, windshield base
    (-0.800, 0.16, B, 1.10, 0.8475),
    (-0.550, 0.16, B, 1.24, 0.8475),
    (-0.300, 0.16, B, 1.36, 0.8475),
    (-0.100, 0.16, B, 1.43, 0.8475),      # windshield top
    (0.020, 0.16, B, 1.46, 0.8475),       # B pillar
    (0.120, 0.16, B, 1.47, 0.8475),
    (0.600, 0.16, B, 1.47, 0.8475),
    (0.920, 0.16, B, 1.465, 0.845),       # C pillar
    (1.000, 0.165, B, 1.46, 0.843),
    (1.200, 0.17, B, 1.43, 0.84),         # roof end, rear glass top
    (1.400, 0.18, B, 1.33, 0.835),
    (1.600, 0.20, B, 1.18, 0.828),
    (1.750, 0.22, 1.00, 1.10, 0.82),      # tailgate
    (1.880, 0.28, 0.96, 1.02, 0.79),
    (1.935, 0.40, 0.90, 0.95, 0.72),      # tail face
]

N = 18  # points per ring


def half_ring(zb, zbelt, zt, wb):
    h = zt - zbelt
    inset = 0.42 * h          # tumblehome
    p6x = wb - 0.015 - inset  # roof rail / window top
    p6bx = p6x - 0.08         # inner edge of pillar / rail
    return [
        (0.0, zb),
        (wb - 0.14, zb),
        (wb - 0.03, zb + 0.07),
        (wb, zb + 0.55 * (zbelt - zb)),
        (wb - 0.015, zbelt),
        (wb - 0.015 - 0.45 * inset, zbelt + 0.5 * h),
        (p6x, zbelt + 0.93 * h),
        (p6bx, zbelt + 0.985 * h),
        (p6bx * 0.5, zt),
        (0.0, zt),
    ]


def full_ring(y, zb, zbelt, zt, wb):
    hr = half_ring(zb, zbelt, zt, wb)
    right = [Vector((x, y, z)) for (x, z) in hr]             # R0..R9
    left = [Vector((-x, y, z)) for (x, z) in hr[1:9]][::-1]   # L8..L1
    return right + left


def seg_side(k):
    # The car faces -Y, so +X is the car's LEFT side and -X its RIGHT side.
    return ("left", k) if k <= 8 else ("right", 17 - k)


# Material slots: 0 shell, 1 windshield, 2 rear glass, 3 side glass right, 4 side glass left
def classify(yc, side, seg):
    if seg in (7, 8) and -1.0 < yc < -0.1:
        return 1
    if seg in (7, 8) and 1.2 < yc < 1.75:
        return 2
    if seg in (4, 5) and -0.8 < yc < 1.2 and not (0.02 <= yc <= 0.12) and not (0.92 <= yc <= 1.0):
        return 3 if side == "right" else 4
    return 0


GLASS_RGB = (0.25, 0.40, 0.50)
MATERIALS = [
    ("mat_body_shell", (0.72, 0.78, 0.85), 0.30, 0.35),
    ("mat_body_glass_windshield", GLASS_RGB, 0.15, 0.05),
    ("mat_body_glass_rear", GLASS_RGB, 0.15, 0.05),
    ("mat_body_glass_side_r", GLASS_RGB, 0.15, 0.05),
    ("mat_body_glass_side_l", GLASS_RGB, 0.15, 0.05),
]


def build():
    bm = bmesh.new()
    rings = []
    for (y, zb, zbl, zt, wb) in RINGS:
        zbl = belt(y) if zbl is None else zbl
        rings.append([bm.verts.new(v) for v in full_ring(y, zb, zbl, zt, wb)])

    for i in range(len(rings) - 1):
        yc = 0.5 * (RINGS[i][0] + RINGS[i + 1][0])
        for k in range(N):
            f = bm.faces.new((rings[i][k], rings[i][(k + 1) % N],
                              rings[i + 1][(k + 1) % N], rings[i + 1][k]))
            f.material_index = classify(yc, *seg_side(k))
    bm.faces.new(rings[0])
    bm.faces.new(rings[-1])
    bmesh.ops.recalc_face_normals(bm, faces=bm.faces)

    old = bpy.data.objects.get("body_cage")
    if old:
        old_me = old.data
        bpy.data.objects.remove(old, do_unlink=True)
        if old_me.users == 0:
            bpy.data.meshes.remove(old_me)

    me = bpy.data.meshes.new("body_cage")
    bm.to_mesh(me)
    bm.free()
    for p in me.polygons:
        p.use_smooth = True
    for spec in MATERIALS:
        me.materials.append(xc.make_mat(*spec))

    cage = bpy.data.objects.new("body_cage", me)
    bpy.data.collections["Body"].objects.link(cage)
    mod = cage.modifiers.new("Subsurf", "SUBSURF")
    mod.levels = 2
    mod.render_levels = 2
    return cage


# ---------------------------------------------------------------- finalize

TARGET_HALF_WIDTH = 1.695 / 2
TARGET_Y = (-2.060, 1.935)       # 785 mm front overhang, 660 mm rear (3995 mm overall)
TARGET_TOP = 1.445

ARCH_RADIUS = 0.37               # tyre radius 0.304 plus clearance
ARCH_CENTER_Z = 0.30
ARCH_INNER_X = 0.51              # wheelhouse inner wall

SPLIT = [
    # (material slot, object name, display name)
    (0, "part_body_shell", "Body shell"),
    (1, "part_body_glass_windshield", "Windshield"),
    (2, "part_body_glass_rear", "Rear window"),
    (3, "part_body_glass_side_right", "Side windows (right)"),
    (4, "part_body_glass_side_left", "Side windows (left)"),
]


def _rescale(me):
    lo = [min(v.co[i] for v in me.vertices) for i in range(3)]
    hi = [max(v.co[i] for v in me.vertices) for i in range(3)]
    sx = TARGET_HALF_WIDTH / max(abs(lo[0]), hi[0])
    sy = (TARGET_Y[1] - TARGET_Y[0]) / (hi[1] - lo[1])
    sz = (TARGET_TOP - lo[2]) / (hi[2] - lo[2])
    for v in me.vertices:
        x, y, z = v.co
        v.co = (x * sx, TARGET_Y[0] + (y - lo[1]) * sy, lo[2] + (z - lo[2]) * sz)


def _arch_cutters():
    from math import radians
    from mathutils import Matrix
    bm = bmesh.new()
    depth = 0.5
    for y in (xc.FRONT_AXLE_Y, xc.REAR_AXLE_Y):
        for s in (1, -1):
            cx = s * (ARCH_INNER_X + depth / 2)
            m = Matrix.Translation((cx, y, ARCH_CENTER_Z)) @ Matrix.Rotation(radians(90), 4, "Y")
            bmesh.ops.create_cone(bm, cap_ends=True, cap_tris=False, segments=40,
                                  radius1=ARCH_RADIUS, radius2=ARCH_RADIUS, depth=depth, matrix=m)
    me = bpy.data.meshes.new("arch_cutters")
    bm.to_mesh(me)
    bm.free()
    return me


def finalize(cage):
    dg = bpy.context.evaluated_depsgraph_get()
    me = bpy.data.meshes.new_from_object(cage.evaluated_get(dg))
    _rescale(me)

    tmp = bpy.data.objects.new("body_tmp", me)
    cutter = bpy.data.objects.new("arch_cutters", _arch_cutters())
    for o in (tmp, cutter):
        bpy.context.scene.collection.objects.link(o)
    cutter.hide_render = True
    mod = tmp.modifiers.new("Arches", "BOOLEAN")
    mod.operation = "DIFFERENCE"
    mod.solver = "EXACT"
    mod.object = cutter
    dg = bpy.context.evaluated_depsgraph_get()
    final = bpy.data.meshes.new_from_object(tmp.evaluated_get(dg))

    mats = list(cage.data.materials)
    for o in (tmp, cutter, cage):
        xc.remove_object(o.name)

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
    for o in finalize(build()):
        print(o.name, "tris:", xc.triangles(o), "loc:", tuple(round(c, 3) for c in o.location),
              "size:", tuple(round(d, 3) for d in o.dimensions))
