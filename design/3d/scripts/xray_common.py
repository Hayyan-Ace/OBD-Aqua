"""Shared helpers for the x-ray model scripts (run inside Blender).

Conventions (see the Phase 2 plan): metres, origin on the ground between the
axles, front of the car towards -Y (so +X is the car's LEFT side). Every part
is one object named `part_<snake_case>` with its own material and the custom
properties part_id, display_name and system (exported as glTF extras).
Rotation and scale are applied; each object's origin sits at the centre of its
bounding box, so its glTF node translation is the part's position.
"""
import bpy
from mathutils import Vector

WHEELBASE = 2.550
FRONT_AXLE_Y = -WHEELBASE / 2
REAR_AXLE_Y = WHEELBASE / 2


def make_mat(name, rgb, alpha=1.0, rough=0.5, metal=0.0):
    m = bpy.data.materials.get(name) or bpy.data.materials.new(name)
    m.use_nodes = True
    bsdf = next(n for n in m.node_tree.nodes if n.type == "BSDF_PRINCIPLED")
    bsdf.inputs["Base Color"].default_value = (*rgb, 1.0)
    bsdf.inputs["Alpha"].default_value = alpha
    bsdf.inputs["Roughness"].default_value = rough
    bsdf.inputs["Metallic"].default_value = metal
    m.diffuse_color = (*rgb, alpha)
    m.use_backface_culling = False
    m.surface_render_method = "BLENDED" if alpha < 1.0 else "DITHERED"
    return m


def remove_object(name):
    o = bpy.data.objects.get(name)
    if o is None:
        return
    me = o.data
    bpy.data.objects.remove(o, do_unlink=True)
    if me is not None and getattr(me, "users", 1) == 0:
        bpy.data.meshes.remove(me)


def center_origin(obj):
    """Move the origin to the bounding-box centre without moving the geometry."""
    me = obj.data
    if not me.vertices:
        return
    lo = Vector((min(v.co[i] for v in me.vertices) for i in range(3)))
    hi = Vector((max(v.co[i] for v in me.vertices) for i in range(3)))
    c = (lo + hi) / 2
    for v in me.vertices:
        v.co -= c
    obj.location = obj.location + c


def new_part(name, mesh, collection, display_name, system, material=None):
    """Create (or replace) a part object from a mesh in world coordinates."""
    remove_object(name)
    mesh.name = name
    if material is not None:
        mesh.materials.clear()
        mesh.materials.append(material)
    obj = bpy.data.objects.new(name, mesh)
    bpy.data.collections[collection].objects.link(obj)
    center_origin(obj)
    obj["part_id"] = name
    obj["display_name"] = display_name
    obj["system"] = system
    return obj


def triangles(obj):
    return sum(len(p.vertices) - 2 for p in obj.data.polygons)


# ------------------------------------------------------------ shape helpers
# All helpers add geometry to a bmesh in world coordinates.
import bmesh  # noqa: E402
from math import radians  # noqa: E402
from mathutils import Euler, Matrix  # noqa: E402


def _matrix(center, rot_deg=None):
    m = Matrix.Translation(Vector(center))
    if rot_deg:
        m = m @ Euler([radians(a) for a in rot_deg], "XYZ").to_matrix().to_4x4()
    return m


def _append(bm, tmp):
    """Append the geometry of bmesh `tmp` to `bm` and free `tmp`."""
    me = bpy.data.meshes.new("_xray_tmp")
    tmp.to_mesh(me)
    tmp.free()
    bm.from_mesh(me)
    bpy.data.meshes.remove(me)


def box(bm, center, size, bevel=0.0, rot=None, segments=2):
    """Box of `size` (x, y, z) at `center`, optional bevelled edges and XYZ rotation in degrees."""
    t = bmesh.new()
    bmesh.ops.create_cube(t, size=1.0)
    bmesh.ops.scale(t, vec=Vector(size), verts=t.verts)
    if bevel > 0:
        bmesh.ops.bevel(t, geom=list(t.edges), offset=bevel, segments=segments,
                        affect="EDGES", profile=0.5)
    bmesh.ops.transform(t, matrix=_matrix(center, rot), verts=t.verts)
    _append(bm, t)


_AXIS_ROT = {"X": (0, 90, 0), "Y": (90, 0, 0), "Z": None}


def cylinder(bm, center, radius, length, axis="Z", segments=24, rot=None, radius2=None):
    """Capped cylinder (or cone with radius2) along a world axis, then optional extra rotation."""
    res = bmesh.ops.create_cone(bm, cap_ends=True, cap_tris=False, segments=segments,
                                radius1=radius, radius2=radius if radius2 is None else radius2,
                                depth=length)
    verts = res["verts"]
    if _AXIS_ROT[axis]:
        bmesh.ops.transform(bm, matrix=_matrix((0, 0, 0), _AXIS_ROT[axis]), verts=verts)
    bmesh.ops.transform(bm, matrix=_matrix(center, rot), verts=verts)
    return verts


def tube(bm, points, radius, segments=12):
    """Pipe swept along a polyline (parallel-transported frames, capped ends)."""
    pts = [Vector(p) for p in points]
    n = len(pts)
    tangents = []
    for i in range(n):
        a = pts[max(i - 1, 0)]
        b = pts[min(i + 1, n - 1)]
        tangents.append((b - a).normalized())
    ref = Vector((0, 0, 1)) if abs(tangents[0].z) < 0.9 else Vector((1, 0, 0))
    normal = tangents[0].cross(ref).normalized()
    rings = []
    from math import cos, pi, sin
    for i, (p, t) in enumerate(zip(pts, tangents)):
        normal = (normal - t * normal.dot(t)).normalized()
        binormal = t.cross(normal)
        rings.append([bm.verts.new(p + radius * (cos(2 * pi * k / segments) * normal +
                                                 sin(2 * pi * k / segments) * binormal))
                      for k in range(segments)])
    for ra, rb in zip(rings, rings[1:]):
        for k in range(segments):
            j = (k + 1) % segments
            bm.faces.new((ra[k], ra[j], rb[j], rb[k]))
    bm.faces.new(rings[0][::-1])
    bm.faces.new(rings[-1])
    return [v for r in rings for v in r]


SMOOTH_ANGLE = 35.0   # degrees: "auto" shading keeps edges sharper than this crisp


def mesh_from_bm(bm, name, smooth=False):
    """smooth: False (flat), True (all smooth) or "auto" (smooth, with edges over SMOOTH_ANGLE sharp)."""
    from math import radians
    bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
    me = bpy.data.meshes.new(name)
    bm.to_mesh(me)
    bm.free()
    for p in me.polygons:
        p.use_smooth = bool(smooth)
    if smooth == "auto":
        me.set_sharp_from_angle(angle=radians(SMOOTH_ANGLE))
    return me


def part(name, display_name, system, collection, rgb, builder, rough=0.5, metal=0.0, alpha=1.0, smooth="auto"):
    """Build one part: `builder(bm)` adds its geometry; one material named mat_<id>."""
    bm = bmesh.new()
    builder(bm)
    me = mesh_from_bm(bm, name, smooth=smooth)
    mat = make_mat("mat_" + name[len("part_"):], rgb, alpha=alpha, rough=rough, metal=metal)
    return new_part(name, me, collection, display_name, system, material=mat)


# ------------------------------------------------------------------ outlines and cutters
def resample(poly, spacing):
    """Closed 2D polygon -> points every `spacing` metres along its edge."""
    out = []
    n = len(poly)
    for i in range(n):
        (a0, b0), (a1, b1) = poly[i], poly[(i + 1) % n]
        d = ((a1 - a0) ** 2 + (b1 - b0) ** 2) ** 0.5
        k = max(1, int(d / spacing))
        out += [(a0 + (a1 - a0) * j / k, b0 + (b1 - b0) * j / k) for j in range(k)]
    return out


def round_poly(poly, radius=0.02, spacing=0.004, iters=3):
    """Round every corner of a closed 2D polygon by repeated moving averages (about `radius`)."""
    pts = resample(poly, spacing)
    w = max(1, int(radius / spacing / 2))
    n = len(pts)
    for _ in range(iters):
        pts = [(sum(pts[(i + j) % n][0] for j in range(-w, w + 1)) / (2 * w + 1),
                sum(pts[(i + j) % n][1] for j in range(-w, w + 1)) / (2 * w + 1)) for i in range(n)]
    return pts


def clip_poly(poly, keep):
    """Sutherland-Hodgman clip of a closed 2D polygon by the half plane keep(a, b) >= 0 (keep is linear)."""
    out = []
    n = len(poly)
    for i in range(n):
        p, q = poly[i], poly[(i + 1) % n]
        fp, fq = keep(*p), keep(*q)
        if fp >= 0:
            out.append(p)
        if (fp >= 0) != (fq >= 0):
            t = fp / (fp - fq)
            out.append((p[0] + (q[0] - p[0]) * t, p[1] + (q[1] - p[1]) * t))
    return out


def prism(polys, axis, lo, hi):
    """Closed mesh: each 2D outline extruded along `axis` ("X": (y, z) outlines, "Y": (x, z), "Z": (x, y))."""
    def place(a, b, c):
        return {"X": (c, a, b), "Y": (a, c, b), "Z": (a, b, c)}[axis]
    bm = bmesh.new()
    for poly in polys:
        bot = [bm.verts.new(place(a, b, lo)) for a, b in poly]
        top = [bm.verts.new(place(a, b, hi)) for a, b in poly]
        n = len(poly)
        for i in range(n):
            bm.faces.new((bot[i], bot[(i + 1) % n], top[(i + 1) % n], top[i]))
        bm.faces.new(bot[::-1])
        bm.faces.new(top)
    bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
    me = bpy.data.meshes.new("_cutter")
    bm.to_mesh(me)
    bm.free()
    return me


CUTTER_MAT = "_xray_cutter"


def _boolean_once(mesh, cutter_mesh, operation, solver):
    a = bpy.data.objects.new("_bool_a", mesh)
    b = bpy.data.objects.new("_bool_b", cutter_mesh)
    for o in (a, b):
        bpy.context.scene.collection.objects.link(o)
    mod = a.modifiers.new("bool", "BOOLEAN")
    mod.operation = operation
    mod.solver = solver
    mod.material_mode = "TRANSFER"
    mod.object = b
    dg = bpy.context.evaluated_depsgraph_get()
    out = bpy.data.meshes.new_from_object(a.evaluated_get(dg))
    bpy.data.objects.remove(a, do_unlink=True)
    bpy.data.objects.remove(b, do_unlink=True)
    return out


def boolean(mesh, cutter_mesh, operation, keep_cutter_faces=False):
    """Boolean of two closed meshes, returning a new mesh. Unless keep_cutter_faces, the faces that
    come from the cutter are removed, so INTERSECT gives just the patch of `mesh` inside the cutter
    and DIFFERENCE gives `mesh` with a clean hole. `mesh`'s own materials are kept by index.

    Uses the Manifold solver (the Exact solver returned nothing for some cuts across the nose)
    and falls back to Exact if Manifold leaves nothing of `mesh`."""
    cm = bpy.data.materials.get(CUTTER_MAT) or bpy.data.materials.new(CUTTER_MAT)
    cutter_mesh.materials.clear()
    cutter_mesh.materials.append(cm)
    for solver in ("MANIFOLD", "EXACT"):
        out = _boolean_once(mesh, cutter_mesh, operation, solver)
        idx = [i for i, m in enumerate(out.materials) if m and m.name == CUTTER_MAT]
        own = sum(1 for p in out.polygons if p.material_index not in idx)
        if own:
            break
        bpy.data.meshes.remove(out)
    else:
        bpy.data.meshes.remove(cutter_mesh)
        raise RuntimeError(f"boolean {operation} left nothing of {mesh.name}")
    bpy.data.meshes.remove(cutter_mesh)
    if not keep_cutter_faces:
        bm = bmesh.new()
        bm.from_mesh(out)
        bmesh.ops.delete(bm, geom=[f for f in bm.faces if f.material_index in idx], context="FACES")
        bmesh.ops.delete(bm, geom=[v for v in bm.verts if not v.link_faces], context="VERTS")
        bm.to_mesh(out)
        bm.free()
        for i in sorted(idx, reverse=True):
            out.materials.pop(index=i)
    return out


# ------------------------------------------------------------------ detail helpers
def extrude(bm, poly, axis, lo, hi, bevel=0.0):
    """A 2D outline extruded along an axis (see prism), with the cap edges optionally bevelled."""
    me = prism([poly], axis, lo, hi)
    t = bmesh.new()
    t.from_mesh(me)
    bpy.data.meshes.remove(me)
    if bevel:
        ax = {"X": 0, "Y": 1, "Z": 2}[axis]
        t.normal_update()
        caps = {f for f in t.faces if abs(f.normal[ax]) > 0.99}
        edges = [e for e in t.edges if any(f in caps for f in e.link_faces)]
        bmesh.ops.bevel(t, geom=edges, offset=bevel, segments=2, affect="EDGES", profile=0.5,
                        clamp_overlap=True)
    _append(bm, t)


def bolt_ring(bm, center, axis, radius, count, bolt_r=0.006, length=0.008, phase=0.0):
    """Bolt heads on a circle around `axis` through `center` (hex heads, 6 sides)."""
    from math import cos, sin, pi
    cx, cy, cz = center
    for k in range(count):
        a = phase + 2 * pi * k / count
        u, v = radius * cos(a), radius * sin(a)
        c = {"X": (cx, cy + u, cz + v), "Y": (cx + u, cy, cz + v), "Z": (cx + u, cy + v, cz)}[axis]
        cylinder(bm, c, bolt_r, length, axis=axis, segments=6)


def text_mesh(body, size, extrude=0.0015, font=None):
    """Mesh of a text string, centred on the origin in the XY plane (reading along +X)."""
    cu = bpy.data.curves.new("_xray_text", "FONT")
    cu.body = body
    cu.size = size
    cu.extrude = extrude
    cu.align_x = "CENTER"
    cu.align_y = "CENTER"
    if font:
        cu.font = font
    ob = bpy.data.objects.new("_xray_text", cu)
    bpy.context.scene.collection.objects.link(ob)
    dg = bpy.context.evaluated_depsgraph_get()
    me = bpy.data.meshes.new_from_object(ob.evaluated_get(dg))
    bpy.data.objects.remove(ob, do_unlink=True)
    bpy.data.curves.remove(cu)
    return me


def append_mesh(bm, me, matrix):
    """Append a mesh to `bm` through a 4x4 matrix and delete the mesh."""
    t = bmesh.new()
    t.from_mesh(me)
    bmesh.ops.transform(t, matrix=matrix, verts=t.verts)
    _append(bm, t)
    bpy.data.meshes.remove(me)
