"""Body details for the Toyota Aqua (NHP10 pre-facelift) shell (run inside Blender
after body.py).

Outlines are traced from Toyota's side elevation (rescue manual ER20L0J p.5) in
the same metric frame as body.py. Lamps, grilles, the fog lamp pockets, the
black pillar garnish and the fuel lid are cut from a slightly offset copy of the
closed shell with exact booleans against prisms of smoothed outlines, so their
edges are crisp and they wrap round corners. Badges follow ER20L0J p.2: Toyota emblem front
and back, "AQUA" on the back door's left, "HYBRID SYNERGY DRIVE" plate on its
right, "HYBRID" on each front fender. Mirrors, roof spoiler, antenna and door
handles are placed from the side and plan drawings.

Front faces -Y, +X is the car's LEFT side.
"""
import importlib
import os
import sys
from math import cos, pi, sin

import bmesh
import bpy
from mathutils import Matrix, Vector
from mathutils.bvhtree import BVHTree

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import xray_common as xc  # noqa: E402
import body  # noqa: E402

importlib.reload(xc)
importlib.reload(body)

def shell_bvh():
    # the uncut closed shell from body.py: world coordinates, no windows
    bm = bmesh.new()
    bm.from_mesh(bpy.data.meshes[body.CLOSED_REF])
    bvh = BVHTree.FromBMesh(bm)
    bm.free()
    return bvh


def offset_closed_shell():
    """A copy of the uncut closed shell from body.py, the base for lamps and trim."""
    return bpy.data.meshes[body.CLOSED_REF].copy()


def skin(base, polys, axis, lo, hi, offset=0.003):
    """The patch of the shell inside a prism of smooth outlines (exact boolean, crisp edges), then
    pushed out along its normals. Offsetting after the cut avoids folds in the tiny nose faces."""
    me = xc.boolean(base.copy(), xc.prism(polys, axis, lo, hi), "INTERSECT")
    bm = bmesh.new()
    bm.from_mesh(me)
    bm.normal_update()
    for v in bm.verts:
        v.co += v.normal * offset
    bm.to_mesh(me)
    bm.free()
    return me


def sides(lo, hi):
    """Prism extents along X for each side: +X is the car's left."""
    return ((1, "left", lo, hi), (-1, "right", -hi, -lo))


def surface_frame(bvh, origin, direction):
    """Hit point and outward normal on the shell."""
    d = Vector(direction).normalized()
    hit = bvh.ray_cast(Vector(origin), d)
    if hit[0] is None:
        raise RuntimeError(f"no shell hit from {origin}")
    n = hit[1] if hit[1].dot(d) < 0 else -hit[1]
    return hit[0], n


def frame_matrix(point, normal, right):
    """4x4 matrix: local X -> right (projected), local Z -> normal, local Y -> up."""
    z = normal.normalized()
    x = (right - z * right.dot(z)).normalized()
    y = z.cross(x)
    m = Matrix((x, y, z)).transposed().to_4x4()
    m.translation = point
    return m


def closed_tube(bm, pts, r, seg=8):
    n = len(pts)
    rings = []
    normal = None
    for i in range(n):
        p = pts[i]
        t = (pts[(i + 1) % n] - pts[i - 1]).normalized()
        if normal is None:
            ref = Vector((0, 0, 1)) if abs(t.z) < 0.9 else Vector((1, 0, 0))
            normal = t.cross(ref).normalized()
        normal = (normal - t * normal.dot(t)).normalized()
        b = t.cross(normal)
        rings.append([bm.verts.new(p + r * (cos(2 * pi * k / seg) * normal + sin(2 * pi * k / seg) * b))
                      for k in range(seg)])
    for i in range(n):
        ra, rb = rings[i], rings[(i + 1) % n]
        for k in range(seg):
            bm.faces.new((ra[k], ra[(k + 1) % seg], rb[(k + 1) % seg], rb[k]))


def ellipse(cx, cy, a, b, n=40):
    return [Vector((cx + a * cos(2 * pi * k / n), cy + b * sin(2 * pi * k / n), 0.0)) for k in range(n)]


def toyota_emblem(bm, m, width):
    """Toyota emblem: outer ellipse, vertical stem ellipse, horizontal top ellipse (flat rings)."""
    s = width / 0.12
    r = 0.0032 * s
    for cx, cy, a, b in ((0.0, 0.0, 0.060, 0.040), (0.0, -0.004, 0.017, 0.036), (0.0, 0.018, 0.043, 0.0185)):
        pts = [m @ (Vector((cx * s + a * s * cos(2 * pi * k / 40), cy * s + b * s * sin(2 * pi * k / 40), 0.003)))
               for k in range(40)]
        closed_tube(bm, pts, r)


def text_mesh(body, size, extrude=0.0015):
    cu = bpy.data.curves.new("_badge_text", "FONT")
    cu.body = body
    cu.size = size
    cu.extrude = extrude
    cu.align_x = "CENTER"
    cu.align_y = "CENTER"
    ob = bpy.data.objects.new("_badge_text", cu)
    bpy.context.scene.collection.objects.link(ob)
    dg = bpy.context.evaluated_depsgraph_get()
    me = bpy.data.meshes.new_from_object(ob.evaluated_get(dg))
    bpy.data.objects.remove(ob, do_unlink=True)
    bpy.data.curves.remove(cu)
    return me


def append_mesh(bm, me, m):
    tmp = bmesh.new()
    tmp.from_mesh(me)
    bmesh.ops.transform(tmp, matrix=m, verts=tmp.verts)
    xc._append(bm, tmp)
    bpy.data.meshes.remove(me)


# ------------------------------------------------------------------ outlines
# headlamp, side view (y, z): traced at 4x with a 0.1 m grid (rescue manual p.5); it wraps onto the
# nose, so the outline runs past the bumper face and the inner end is the plane |x| = 0.30
HEADLAMP = xc.round_poly([(-2.12, 0.705), (-2.00, 0.718), (-1.90, 0.73), (-1.85, 0.775), (-1.80, 0.80),
                          (-1.70, 0.83), (-1.60, 0.855), (-1.535, 0.876), (-1.53, 0.84), (-1.555, 0.77),
                          (-1.60, 0.725), (-1.70, 0.69), (-1.80, 0.675), (-1.90, 0.675), (-1.97, 0.70),
                          (-2.12, 0.69)], radius=0.015)
# rear combination lamp, side view: the tall slim unit beside the back glass, from under the spoiler
# to the bumper line; it wraps round the corner to |x| 0.50
TAILLAMP = xc.round_poly([(1.595, 1.29), (1.635, 1.18), (1.665, 1.07), (1.685, 0.98), (1.695, 0.90),
                          (1.70, 0.845), (2.10, 0.845), (2.10, 1.29)], radius=0.015)
# fog lamp pocket in the front bumper corner, side view
FOG_BEZEL = xc.round_poly([(-2.15, 0.60), (-1.87, 0.60), (-1.82, 0.55), (-1.79, 0.47), (-1.775, 0.39),
                           (-1.785, 0.33), (-1.82, 0.31), (-2.15, 0.31)], radius=0.02)
FUEL_LID = [(1.39 + 0.072 * cos(2 * pi * k / 64), 0.84 + 0.072 * sin(2 * pi * k / 64)) for k in range(64)]
# front grilles, front view (x, z)
GRILLE_UPPER = xc.round_poly([(-0.26, 0.64), (0.26, 0.64), (0.22, 0.595), (-0.22, 0.595)], radius=0.015)
GRILLE_LOWER = xc.round_poly([(-0.50, 0.48), (0.50, 0.48), (0.555, 0.36), (0.52, 0.27), (-0.52, 0.27),
                              (-0.555, 0.36)], radius=0.03)


def pillar_garnish():
    """Black B-pillar and rear door division bar, side view (y, z)."""
    b = xc.clip_poly(xc.clip_poly(body.DLO_ROUND, lambda y, z: y - body.b_pillar_front(z)),
                     lambda y, z: body.b_pillar_rear(z) - y)
    d = xc.clip_poly(xc.clip_poly(body.DLO_ROUND, lambda y, z: y - body.DIVISION_BAR[0]),
                     lambda y, z: body.DIVISION_BAR[1] - y)
    return [b, d]


SPOILER_PROFILE = [(1.36, 1.374), (1.46, 1.372), (1.56, 1.352), (1.64, 1.329), (1.668, 1.320), (1.662, 1.303),
                   (1.60, 1.306), (1.52, 1.322), (1.44, 1.340), (1.38, 1.356)]

LAMP_CLEAR = (0.55, 0.62, 0.70)   # clear lens over the chrome and black housing, tinted so it reads
LAMP_RED = (0.72, 0.04, 0.05)
DARK = (0.05, 0.05, 0.055)
CHROME = (0.86, 0.87, 0.89)
BODY_RGB = (0.78, 0.80, 0.83)


def build():
    bvh = shell_bvh()
    out = []

    def add(name, display, rgb, geo, alpha=0.6, rough=0.3, metal=0.0, smooth=True):
        if isinstance(geo, bpy.types.Mesh):
            me = geo
            me.name = name
            for poly in me.polygons:
                poly.use_smooth = smooth
        else:
            me = xc.mesh_from_bm(geo, name, smooth=smooth)
        mat = xc.make_mat("mat_" + name[len("part_"):], rgb, alpha=alpha, rough=rough, metal=metal)
        out.append(xc.new_part(name, me, "Body", display, "body", material=mat))

    base = offset_closed_shell()
    for sign, label, lo, hi in sides(0.30, 1.3):
        add(f"part_body_headlamp_{label}", f"Headlamp ({label})", LAMP_CLEAR,
            skin(base, [HEADLAMP], "X", lo, hi), alpha=0.55, rough=0.08)
    for sign, label, lo, hi in sides(0.50, 1.3):
        add(f"part_body_taillamp_{label}", f"Rear combination lamp ({label})", LAMP_RED,
            skin(base, [TAILLAMP], "X", lo, hi), alpha=0.7, rough=0.15)
    for sign, label, lo, hi in sides(0.56, 1.3):
        add(f"part_body_fog_bezel_{label}", f"Front fog lamp bezel ({label})", DARK,
            skin(base, [FOG_BEZEL], "X", lo, hi), alpha=0.75, rough=0.4)
    for sign, label, lo, hi in sides(0.45, 1.3):
        add(f"part_body_pillar_garnish_{label}", f"B-pillar and division bar garnish ({label})", DARK,
            skin(base, pillar_garnish(), "X", lo, hi), alpha=0.6, rough=0.3)
    add("part_body_grille_upper", "Upper front grille", DARK, skin(base, [GRILLE_UPPER], "Y", -2.4, -1.9),
        alpha=0.8, rough=0.4)
    add("part_body_grille_lower", "Lower front grille", DARK, skin(base, [GRILLE_LOWER], "Y", -2.4, -1.75),
        alpha=0.8, rough=0.4)
    add("part_body_fuel_lid", "Fuel filler lid", BODY_RGB, skin(base, [FUEL_LID], "X", 0.6, 1.3),
        alpha=0.4, rough=0.3)
    bpy.data.meshes.remove(base)

    # mirrors: housing on the front door corner, reaching ~1.0 m from the centreline (plan view)
    for side, label in ((1, "left"), (-1, "right")):
        bm = bmesh.new()
        res = bmesh.ops.create_uvsphere(bm, u_segments=20, v_segments=12, radius=1.0)
        bmesh.ops.scale(bm, vec=(0.105, 0.055, 0.062), verts=res["verts"])
        bmesh.ops.translate(bm, vec=(side * 0.895, -0.785, 1.0), verts=res["verts"])
        xc.box(bm, (side * 0.80, -0.80, 0.955), (0.09, 0.07, 0.05), bevel=0.012)
        add(f"part_body_mirror_{label}", f"Door mirror ({label})", BODY_RGB, bm, alpha=0.45, rough=0.3)

    # roof spoiler: profile extruded across the car, tapered at the ends
    bm = bmesh.new()
    xs = [-0.53, -0.50, -0.30, 0.0, 0.30, 0.50, 0.53]
    rings = []
    for x in xs:
        k = 1.0 if abs(x) < 0.5 else 0.6
        cy = sum(p[0] for p in SPOILER_PROFILE) / len(SPOILER_PROFILE)
        cz = sum(p[1] for p in SPOILER_PROFILE) / len(SPOILER_PROFILE)
        rings.append([bm.verts.new((x, cy + (y - cy) * k, cz + (z - cz) * k - (0.006 if abs(x) >= 0.5 else 0)))
                      for y, z in SPOILER_PROFILE])
    n = len(SPOILER_PROFILE)
    for ra, rb in zip(rings, rings[1:]):
        for i in range(n):
            bm.faces.new((ra[i], ra[(i + 1) % n], rb[(i + 1) % n], rb[i]))
    bm.faces.new(rings[0][::-1])
    bm.faces.new(rings[-1])
    add("part_body_spoiler", "Roof spoiler", BODY_RGB, bm, alpha=0.4, rough=0.3)

    # antenna (roof rear, from the side view)
    bm = bmesh.new()
    xc.tube(bm, [(0, 1.18, 1.392), (0, 1.24, 1.47), (0, 1.30, 1.555)], 0.004, segments=8)
    xc.box(bm, (0, 1.18, 1.398), (0.03, 0.06, 0.016), bevel=0.006)
    add("part_body_antenna", "Roof antenna", DARK, bm, alpha=0.8, rough=0.4)

    # door handles, both sides (front door, rear door)
    bm = bmesh.new()
    for side in (1, -1):
        for yc, zc in ((0.04, 0.83), (0.99, 0.875)):
            p, n = surface_frame(bvh, (side * 1.5, yc, zc), (-side, 0, 0))
            xc.box(bm, (p.x + side * 0.009, yc, zc), (0.018, 0.115, 0.026), bevel=0.008)
    add("part_body_door_handles", "Door handles", BODY_RGB, bm, alpha=0.5, rough=0.3)

    # Toyota emblems
    bm = bmesh.new()
    p, n = surface_frame(bvh, (0.0, -3.0, 0.622), (0, 1, 0))
    toyota_emblem(bm, frame_matrix(p, n, Vector((1, 0, 0))), 0.12)
    add("part_body_emblem_front", "Toyota emblem (front)", CHROME, bm, alpha=0.85, rough=0.15, metal=1.0)
    bm = bmesh.new()
    p, n = surface_frame(bvh, (0.0, 3.0, 0.985), (0, -1, 0))
    toyota_emblem(bm, frame_matrix(p, n, Vector((-1, 0, 0))), 0.11)
    add("part_body_emblem_rear", "Toyota emblem (back door)", CHROME, bm, alpha=0.85, rough=0.15, metal=1.0)

    # back door lettering: AQUA on the left (+X), HYBRID SYNERGY DRIVE plate on the right (-X)
    bm = bmesh.new()
    p, n = surface_frame(bvh, (0.30, 3.0, 0.905), (0, -1, 0))
    append_mesh(bm, text_mesh("AQUA", 0.045), frame_matrix(p + n * 0.002, n, Vector((-1, 0, 0))))
    add("part_body_badge_aqua", "AQUA badge", CHROME, bm, alpha=0.85, rough=0.15, metal=1.0, smooth=False)
    bm = bmesh.new()
    p, n = surface_frame(bvh, (-0.30, 3.0, 0.905), (0, -1, 0))
    m = frame_matrix(p + n * 0.002, n, Vector((-1, 0, 0)))
    plate = bmesh.new()
    bmesh.ops.create_cube(plate, size=1.0)
    bmesh.ops.scale(plate, vec=(0.075, 0.032, 0.003), verts=plate.verts)
    bmesh.ops.transform(plate, matrix=m, verts=plate.verts)
    xc._append(bm, plate)
    append_mesh(bm, text_mesh("HYBRID\nSYNERGY DRIVE", 0.009), m @ Matrix.Translation((0, 0, 0.002)))
    add("part_body_badge_hsd", "HYBRID SYNERGY DRIVE badge", (0.20, 0.42, 0.80), bm, alpha=0.85, rough=0.2,
        metal=0.6, smooth=False)

    # HYBRID lettering on each front fender, behind the wheel arch
    for side, label in ((1, "left"), (-1, "right")):
        bm = bmesh.new()
        p, n = surface_frame(bvh, (side * 1.5, -0.975, 0.72), (-side, 0, 0))
        right = Vector((0, 1, 0)) if side == 1 else Vector((0, -1, 0))
        append_mesh(bm, text_mesh("HYBRID", 0.026), frame_matrix(p + n * 0.002, n, right))
        add(f"part_body_badge_hybrid_{label}", f"HYBRID badge ({label} fender)", CHROME, bm, alpha=0.85,
            rough=0.15, metal=1.0, smooth=False)
    return out


if __name__ == "__main__":
    for o in build():
        print(f"{o.name:34s} tris {xc.triangles(o):5d}  at {tuple(round(c, 3) for c in o.location)}")
