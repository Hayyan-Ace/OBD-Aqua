"""Wheels, tyres and brakes for the x-ray model (run inside Blender).

175/65R15 tyres on 15-inch rims (Aqua base size): tyre radius 0.304 m,
width 0.175 m. Track about 1.470 m front and 1.475 m rear (approximate).
Brakes: ventilated front discs with single-piston floating calipers, rear
drums (Aqua NHP10). The 10-spoke wheel design is generic until a photo of
the car's own wheels is available.
Front of the car is -Y, so +X is the car's left side.
"""
import importlib
import os
import sys
from math import cos, pi, sin

import bmesh
import bpy

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import xray_common as xc  # noqa: E402

importlib.reload(xc)

TYRE_RADIUS = 0.304
TYRE_WIDTH = 0.175
RIM_RADIUS = 0.1905
WHEEL_Z = 0.300                 # centre height, tyre slightly loaded
TRACK = {"f": 1.470, "r": 1.475}
SEGMENTS = 72

# Closed profile loops, (radius, axial offset; + is outboard)
TYRE_PROFILE = [
    (RIM_RADIUS + 0.002, -0.080), (0.230, -0.086), (0.262, -0.0875), (0.285, -0.084), (0.298, -0.076),
    (TYRE_RADIUS, -0.062),
    # tread with four circumferential grooves
    (TYRE_RADIUS, -0.048), (0.2955, -0.047), (0.2955, -0.039), (TYRE_RADIUS, -0.038),
    (TYRE_RADIUS, -0.017), (0.2955, -0.016), (0.2955, -0.008), (TYRE_RADIUS, -0.007),
    (TYRE_RADIUS, 0.007), (0.2955, 0.008), (0.2955, 0.016), (TYRE_RADIUS, 0.017),
    (TYRE_RADIUS, 0.038), (0.2955, 0.039), (0.2955, 0.047), (TYRE_RADIUS, 0.048),
    (TYRE_RADIUS, 0.062), (0.298, 0.076), (0.285, 0.084), (0.262, 0.0875), (0.230, 0.086),
    (RIM_RADIUS + 0.002, 0.080),
]
# Open profile from the axis back to the axis (solid of revolution)
# Barrel only (open in the middle); the centre is the hub disc plus spokes, built separately
RIM_PROFILE = [
    (0.172, 0.060), (0.188, 0.066), (0.193, 0.078), (0.199, 0.076), (0.199, 0.068), (0.192, 0.060),
    (0.186, 0.030), (0.186, -0.040), (0.192, -0.062), (0.199, -0.068), (0.199, -0.076),
    (0.193, -0.078), (0.183, -0.072), (0.180, -0.030), (0.177, 0.040), (0.172, 0.060),
]
HUB_PROFILE = [
    (0.0, 0.052), (0.028, 0.052), (0.034, 0.058), (0.062, 0.058), (0.070, 0.050),
    (0.070, 0.035), (0.060, 0.032), (0.0, 0.032),
]
SPOKES = 10


def lathe(profile, center, outboard, closed):
    """Revolve a (radius, axial) profile around the X axis through `center`."""
    cx, cy, cz = center
    bm = bmesh.new()
    rings = []
    for (r, a) in profile:
        x = cx + outboard * a
        if r == 0.0:
            rings.append([bm.verts.new((x, cy, cz))])
        else:
            rings.append([bm.verts.new((x, cy + r * cos(2 * pi * i / SEGMENTS),
                                        cz + r * sin(2 * pi * i / SEGMENTS)))
                          for i in range(SEGMENTS)])
    pairs = list(zip(rings, rings[1:]))
    if closed:
        pairs.append((rings[-1], rings[0]))
    for ra, rb in pairs:
        for i in range(SEGMENTS):
            j = (i + 1) % SEGMENTS
            if len(ra) == 1:
                bm.faces.new((ra[0], rb[i], rb[j]))
            elif len(rb) == 1:
                bm.faces.new((ra[i], ra[j], rb[0]))
            else:
                bm.faces.new((ra[i], ra[j], rb[j], rb[i]))
    bmesh.ops.recalc_face_normals(bm, faces=bm.faces)
    for f in bm.faces:
        f.smooth = True
    return bm


def spokes(bm, center, outboard):
    """Ten tapered spokes from the hub to the barrel lip, on the outboard face."""
    from mathutils import Matrix, Vector
    cx, cy, cz = center
    for k in range(SPOKES):
        a = 2 * pi * (k + 0.5) / SPOKES
        t = bmesh.new()
        # spoke in local coords: radial along +Y, thickness along X (axial)
        pts = [(-0.006, 0.062, -0.013), (-0.006, 0.062, 0.013), (-0.006, 0.176, 0.008), (-0.006, 0.176, -0.008)]
        back = [(x + 0.014, y, z) for x, y, z in pts]
        vf = [t.verts.new(p) for p in pts]
        vb = [t.verts.new(p) for p in back]
        t.faces.new(vf)
        t.faces.new(vb[::-1])
        for i in range(4):
            j = (i + 1) % 4
            t.faces.new((vf[i], vb[i], vb[j], vf[j]))
        m = Matrix.Translation((cx + outboard * 0.052, cy, cz)) @ Matrix.Rotation(a, 4, "X")
        if outboard < 0:
            m = m @ Matrix.Scale(-1, 4, Vector((1, 0, 0)))
        bmesh.ops.transform(t, matrix=m, verts=t.verts)
        bmesh.ops.recalc_face_normals(t, faces=t.faces)
        xc._append(bm, t)
    # lug nuts
    for k in range(4):
        a = 2 * pi * k / 4 + pi / 4
        xc.cylinder(bm, (cx + outboard * 0.060, cy + 0.05 * cos(a), cz + 0.05 * sin(a)), 0.009, 0.014,
                    axis="X", segments=6)


def brake(bm, center, outboard, front):
    """Front: ventilated disc (255 mm), hat, single-piston floating caliper behind the axle.
    Rear: drum (200 mm) with backing plate and wheel cylinder."""
    cx, cy, cz = center
    if front:
        disc = [(0.075, 0.011), (0.1275, 0.011), (0.1275, -0.011), (0.075, -0.011)]
        _lathe_into(bm, disc, (cx - outboard * 0.004, cy, cz), outboard, True)
        _lathe_into(bm, [(0.0, 0.030), (0.075, 0.030), (0.075, 0.0), (0.0, 0.0)], (cx, cy, cz), outboard, False)
        # caliper at about 2 o'clock seen from outside, behind the axle (+Y), over the disc edge
        from math import radians
        a = radians(25)
        py, pz = cy + 0.118 * cos(a), cz + 0.118 * sin(a)
        xc.box(bm, (cx - outboard * 0.004, py, pz), (0.05, 0.035, 0.085), bevel=0.008, rot=(-65, 0, 0))
        xc.box(bm, (cx - outboard * 0.036, py, pz), (0.03, 0.05, 0.10), bevel=0.012, rot=(-65, 0, 0))
    else:
        _lathe_into(bm, [(0.0, 0.032), (0.07, 0.032), (0.098, 0.026), (0.104, 0.018), (0.104, -0.022),
                         (0.11, -0.024), (0.11, -0.030), (0.0, -0.030)], (cx, cy, cz), outboard, False)
        _lathe_into(bm, [(0.0, -0.030), (0.118, -0.030), (0.118, -0.036), (0.0, -0.036)], (cx, cy, cz), outboard, False)
        xc.box(bm, (cx - outboard * 0.04, cy, cz + 0.085), (0.02, 0.05, 0.02), bevel=0.004)


def _lathe_into(bm, profile, center, outboard, closed):
    t = lathe(profile, center, outboard, closed)
    xc._append(bm, t)


def build():
    corners = {
        "fl": ("front left", xc.FRONT_AXLE_Y, +1, "f"),
        "fr": ("front right", xc.FRONT_AXLE_Y, -1, "f"),
        "rl": ("rear left", xc.REAR_AXLE_Y, +1, "r"),
        "rr": ("rear right", xc.REAR_AXLE_Y, -1, "r"),
    }
    out = []
    for key, (label, y, side, axle) in corners.items():
        center = (side * TRACK[axle] / 2, y, WHEEL_Z)
        # tyre
        bm = lathe(TYRE_PROFILE, center, side, True)
        me = xc.mesh_from_bm(bm, f"part_tyre_{key}", smooth="auto")
        mat = xc.make_mat(f"mat_tyre_{key}", (0.04, 0.04, 0.045), rough=0.85, metal=0.0)
        out.append(xc.new_part(f"part_tyre_{key}", me, "Chassis", f"Tyre ({label})", "chassis", material=mat))
        # wheel: barrel, hub disc, spokes, lug nuts
        bm = lathe(RIM_PROFILE, center, side, True)
        xc._append(bm, lathe(HUB_PROFILE, center, side, False))
        spokes(bm, center, side)
        me = xc.mesh_from_bm(bm, f"part_wheel_{key}", smooth="auto")
        mat = xc.make_mat(f"mat_wheel_{key}", (0.62, 0.64, 0.66), rough=0.30, metal=0.8)
        out.append(xc.new_part(f"part_wheel_{key}", me, "Chassis", f"Wheel ({label})", "chassis", material=mat))
        # brake
        front = axle == "f"
        bm = bmesh.new()
        brake(bm, center, side, front)
        me = xc.mesh_from_bm(bm, f"part_brake_{key}", smooth="auto")
        mat = xc.make_mat(f"mat_brake_{key}", (0.45, 0.43, 0.42), rough=0.5, metal=0.7)
        kind = "disc brake and caliper" if front else "drum brake"
        out.append(xc.new_part(f"part_brake_{key}", me, "Chassis", f"Brake, {label} ({kind})", "brakes", material=mat))
    return out


if __name__ == "__main__":
    for o in build():
        print(o.name, "tris:", xc.triangles(o), "loc:", tuple(round(c, 3) for c in o.location))
