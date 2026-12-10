"""Body details for the Toyota Aqua (NHP10 pre-facelift) shell (run inside Blender
after body.py).

Outlines are traced from Toyota's side elevation (rescue manual ER20L0J p.5) in
the same metric frame as body.py. The headlamps and rear combination lamps wrap
round the corners, so they are cut from a subdivided copy of the shell
(region_decal); fog lamp bezels and the fuel lid are projected from the side,
the grilles from the front. Badges follow ER20L0J p.2: Toyota emblem front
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

importlib.reload(xc)

SHELL = "part_body_shell"


def shell_bvh():
    o = bpy.data.objects[SHELL]
    bm = bmesh.new()
    bm.from_mesh(o.data)
    bmesh.ops.transform(bm, matrix=o.matrix_world, verts=bm.verts)
    bvh = BVHTree.FromBMesh(bm)
    bm.free()
    return bvh


def inside(poly, a, b):
    c = False
    for (a0, b0), (a1, b1) in zip(poly, poly[1:] + poly[:1]):
        if (b0 > b) != (b1 > b) and a < (a1 - a0) * (b - b0) / (b1 - b0) + a0:
            c = not c
    return c


def decal(bvh, poly, origin_of, direction, cell=0.01, offset=0.004):
    """Project a 2D outline onto the shell. poly is in (a, b) coords; origin_of(a, b) gives the ray start."""
    a_min = min(p[0] for p in poly); a_max = max(p[0] for p in poly)
    b_min = min(p[1] for p in poly); b_max = max(p[1] for p in poly)
    na = int((a_max - a_min) / cell) + 2
    nb = int((b_max - b_min) / cell) + 2
    d = Vector(direction).normalized()
    bm = bmesh.new()
    grid = {}
    for i in range(na + 1):
        for j in range(nb + 1):
            a = a_min + i * cell; b = b_min + j * cell
            hit = bvh.ray_cast(Vector(origin_of(a, b)), d)
            if hit[0] is not None:
                n = hit[1] if hit[1].dot(d) < 0 else -hit[1]
                grid[i, j] = (hit[0] + n * offset, a, b)
    verts = {}
    for i in range(na):
        for j in range(nb):
            corners = [(i, j), (i + 1, j), (i + 1, j + 1), (i, j + 1)]
            if not all(c in grid for c in corners):
                continue
            ca = a_min + (i + 0.5) * cell; cb = b_min + (j + 0.5) * cell
            if not inside(poly, ca, cb):
                continue
            vs = []
            for c in corners:
                if c not in verts:
                    verts[c] = bm.verts.new(grid[c][0])
                vs.append(verts[c])
            bm.faces.new(vs)
    return bm


def region_decal(predicate, bbox, offset=0.004, cuts=4):
    """Copy the shell faces whose centre passes predicate(x, y, z), pushed out along their normals.

    Used for lamps that wrap round a corner, where one projection direction would miss part of them."""
    o = bpy.data.objects[SHELL]
    src = bmesh.new()
    src.from_mesh(o.data)
    bmesh.ops.transform(src, matrix=o.matrix_world, verts=src.verts)
    (x0, x1), (y0, y1), (z0, z1) = bbox   # ranges per axis
    rough = [f for f in src.faces
             if any(x0 <= v.co.x <= x1 and y0 <= v.co.y <= y1 and z0 <= v.co.z <= z1 for v in f.verts)]
    rough_set = set(rough)
    bmesh.ops.delete(src, geom=[f for f in src.faces if f not in rough_set], context="FACES")
    bmesh.ops.subdivide_edges(src, edges=list(src.edges), cuts=cuts, use_grid_fill=True)
    src.normal_update()
    keep = [f for f in src.faces if predicate(*f.calc_center_median())]
    keep_set = set(keep)
    bmesh.ops.delete(src, geom=[f for f in src.faces if f not in keep_set], context="FACES")
    bmesh.ops.delete(src, geom=[v for v in src.verts if not v.link_faces], context="VERTS")
    src.normal_update()
    for v in src.verts:
        v.co += v.normal * offset
    return src


def _interp_rev(zs, ys, z):
    for (z0, y0), (z1, y1) in zip(zip(zs, ys), zip(zs[1:], ys[1:])):
        if z0 <= z <= z1:
            return y0 + (y1 - y0) * (z - z0) / (z1 - z0)
    return ys[0] if z < zs[0] else ys[-1]


def side_decal(bvh, poly_yz, side, **kw):
    return decal(bvh, poly_yz, lambda y, z: (side * 1.5, y, z), (-side, 0, 0), **kw)


def front_decal(bvh, poly_xz, **kw):
    return decal(bvh, poly_xz, lambda x, z: (x, -3.0, z), (0, 1, 0), **kw)


def rear_decal(bvh, poly_xz, **kw):
    return decal(bvh, poly_xz, lambda x, z: (x, 3.0, z), (0, -1, 0), **kw)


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


# ------------------------------------------------------------------ outlines (side view, y-z)
# headlamp: traced at 4x with a 0.1 m grid (rescue manual p.5); wraps onto the nose, inner end at |x| 0.30
HEADLAMP = [(-2.10, 0.705), (-2.00, 0.718), (-1.90, 0.73), (-1.85, 0.775), (-1.80, 0.80), (-1.70, 0.83),
            (-1.60, 0.855), (-1.535, 0.876), (-1.53, 0.84), (-1.555, 0.77), (-1.60, 0.725), (-1.70, 0.69),
            (-1.80, 0.675), (-1.90, 0.675), (-1.97, 0.70), (-2.10, 0.69)]
HEADLAMP_INNER_X = 0.30
# rear combination lamp: the tall slim unit beside the back glass, from under the spoiler to the
# bumper line; inner edge in the side view, wrapping round the corner to |x| 0.50 in the rear view
TAILLAMP_INNER = [(1.28, 1.60), (1.18, 1.63), (1.07, 1.66), (0.98, 1.685), (0.85, 1.70), (0.72, 1.705)]
TAILLAMP_Z = (0.72, 1.28)
TAILLAMP_INNER_X = 0.50
FOG_BEZEL = [(-1.955, 0.603), (-1.905, 0.603), (-1.86, 0.356), (-1.87, 0.297), (-1.92, 0.287), (-1.95, 0.326)]
FUEL_LID = [(1.39 + 0.072 * cos(2 * pi * k / 24), 0.84 + 0.072 * sin(2 * pi * k / 24)) for k in range(24)]
# front grilles (x-z, seen from the front)
GRILLE_UPPER = [(-0.26, 0.64), (0.26, 0.64), (0.22, 0.595), (-0.22, 0.595)]
GRILLE_LOWER = [(-0.50, 0.48), (0.50, 0.48), (0.58, 0.33), (0.52, 0.27), (-0.52, 0.27), (-0.58, 0.33)]
SPOILER_PROFILE = [(1.36, 1.374), (1.46, 1.372), (1.56, 1.352), (1.64, 1.329), (1.668, 1.320), (1.662, 1.303),
                   (1.60, 1.306), (1.52, 1.322), (1.44, 1.340), (1.38, 1.356)]

LAMP_CLEAR = (0.86, 0.89, 0.93)
LAMP_RED = (0.72, 0.04, 0.05)
DARK = (0.05, 0.05, 0.055)
CHROME = (0.86, 0.87, 0.89)
BODY_RGB = (0.78, 0.80, 0.83)


def build():
    bvh = shell_bvh()
    out = []

    def add(name, display, rgb, bm, alpha=0.6, rough=0.3, metal=0.0, smooth=True):
        me = xc.mesh_from_bm(bm, name, smooth=smooth)
        mat = xc.make_mat("mat_" + name[len("part_"):], rgb, alpha=alpha, rough=rough, metal=metal)
        out.append(xc.new_part(name, me, "Body", display, "body", material=mat))

    for side, label in ((1, "left"), (-1, "right")):
        add(f"part_body_headlamp_{label}", f"Headlamp ({label})", LAMP_CLEAR,
            region_decal(lambda x, y, z, s=side: x * s > HEADLAMP_INNER_X and y < -1.5 and inside(HEADLAMP, y, z),
                         ((0.25, 0.9) if side == 1 else (-0.9, -0.25), (-2.1, -1.5), (0.6, 0.9))),
            alpha=0.55, rough=0.08)

        def tail(x, y, z, s=side):
            if x * s < TAILLAMP_INNER_X or not (TAILLAMP_Z[0] <= z <= TAILLAMP_Z[1]):
                return False
            zs = [p[0] for p in TAILLAMP_INNER][::-1]
            ys = [p[1] for p in TAILLAMP_INNER][::-1]
            return y > _interp_rev(zs, ys, z)
        add(f"part_body_taillamp_{label}", f"Rear combination lamp ({label})", LAMP_RED,
            region_decal(tail, ((0.45, 0.9) if side == 1 else (-0.9, -0.45), (1.55, 1.95), (0.7, 1.3))),
            alpha=0.7, rough=0.15)
        add(f"part_body_fog_bezel_{label}", f"Front fog lamp bezel ({label})", DARK,
            side_decal(bvh, FOG_BEZEL, side, cell=0.008), alpha=0.75, rough=0.4)

    add("part_body_grille_upper", "Upper front grille", DARK, front_decal(bvh, GRILLE_UPPER, cell=0.008),
        alpha=0.8, rough=0.4)
    add("part_body_grille_lower", "Lower front grille", DARK, front_decal(bvh, GRILLE_LOWER), alpha=0.8, rough=0.4)
    add("part_body_fuel_lid", "Fuel filler lid", BODY_RGB, side_decal(bvh, FUEL_LID, 1, cell=0.008),
        alpha=0.4, rough=0.3)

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
