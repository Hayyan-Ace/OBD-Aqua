"""Wheels (rims) and tyres for the x-ray model (run inside Blender).

175/65R15 tyres on 15-inch rims (Aqua base size): tyre radius 0.304 m,
width 0.175 m. Track about 1.470 m front and 1.475 m rear (approximate).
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
SEGMENTS = 36

# Closed profile loops, (radius, axial offset; + is outboard)
TYRE_PROFILE = [
    (RIM_RADIUS + 0.002, -0.080), (0.255, -0.0875), (0.290, -0.083), (TYRE_RADIUS, -0.065),
    (TYRE_RADIUS, 0.065), (0.290, 0.083), (0.255, 0.0875), (RIM_RADIUS + 0.002, 0.080),
]
# Open profile from the axis back to the axis (solid of revolution)
RIM_PROFILE = [
    (0.0, 0.040), (0.045, 0.040), (0.070, 0.055), (0.165, 0.058), (0.190, 0.074),
    (0.198, 0.070), (0.198, -0.070), (0.190, -0.074), (0.165, -0.060), (0.060, -0.015), (0.0, -0.015),
]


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
        for kind, profile, closed, rgb, rough, metal in (
            ("tyre", TYRE_PROFILE, True, (0.04, 0.04, 0.045), 0.85, 0.0),
            ("wheel", RIM_PROFILE, False, (0.62, 0.64, 0.66), 0.30, 0.8),
        ):
            name = f"part_{kind}_{key}"
            bm = lathe(profile, center, side, closed)
            me = bpy.data.meshes.new(name)
            bm.to_mesh(me)
            bm.free()
            mat = xc.make_mat(f"mat_{kind}_{key}", rgb, rough=rough, metal=metal)
            display = f"{'Tyre' if kind == 'tyre' else 'Wheel'} ({label})"
            out.append(xc.new_part(name, me, "Chassis", display, "chassis", material=mat))
    return out


if __name__ == "__main__":
    for o in build():
        print(o.name, "tris:", xc.triangles(o), "loc:", tuple(round(c, 3) for c in o.location))
