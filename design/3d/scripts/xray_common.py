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


def mesh_from_bm(bm, name, smooth=False):
    bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
    me = bpy.data.meshes.new(name)
    bm.to_mesh(me)
    bm.free()
    for p in me.polygons:
        p.use_smooth = smooth
    return me


def part(name, display_name, system, collection, rgb, builder, rough=0.5, metal=0.0, alpha=1.0, smooth=False):
    """Build one part: `builder(bm)` adds its geometry; one material named mat_<id>."""
    bm = bmesh.new()
    builder(bm)
    me = mesh_from_bm(bm, name, smooth=smooth)
    mat = make_mat("mat_" + name[len("part_"):], rgb, alpha=alpha, rough=rough, metal=metal)
    return new_part(name, me, collection, display_name, system, material=mat)
