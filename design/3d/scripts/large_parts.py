"""Stage 2: large parts for the x-ray model (run inside Blender).

Positions are APPROXIMATE (from general knowledge of the NHP10 layout, not yet
checked against photos of the car). Front is -Y, +X is the car's LEFT side,
front axle at y = -1.275, rear axle at y = +1.275, ground at z = 0.

Layout assumed:
- 1NZ-FXE mounted transversely on the right of the engine bay (-X), intake
  side to the front, exhaust manifold and close-coupled catalyst at the back
  (firewall side). P510 hybrid transaxle on the left (+X) with MG1 on the
  engine axis and MG2 on a parallel axis; inverter/converter on top of it.
- Radiator behind the front bumper. 12 V auxiliary battery in the engine bay,
  left front corner (LEAST SURE).
- NiMH HV battery under the rear seat cushion, cooling blower at its right end
  (side LEAST SURE); fuel tank under the floor beneath it.
- Exhaust: under-floor pipe along the centre tunnel, past the right side of
  the fuel tank, to a transverse muffler behind the rear axle.

Set ONLY = ["engine_bay"] (etc.) before exec to build one group.
"""
import importlib
import os
import sys

import bpy  # noqa: F401

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import xray_common as xc  # noqa: E402

importlib.reload(xc)
box, cyl, tube = xc.box, xc.cylinder, xc.tube

FA = xc.FRONT_AXLE_Y   # -1.275
RA = xc.REAR_AXLE_Y    # +1.275


# ------------------------------------------------------------------ engine bay
def engine(bm):
    # 1NZ-FXE: crank along X, right side of the bay (x -0.46 .. 0.02)
    box(bm, (-0.21, FA - 0.01, 0.24), (0.40, 0.26, 0.10), bevel=0.015)    # oil pan
    box(bm, (-0.21, FA - 0.01, 0.46), (0.44, 0.30, 0.34), bevel=0.02)     # block
    box(bm, (-0.21, FA + 0.01, 0.70), (0.44, 0.26, 0.14), bevel=0.02)     # head
    box(bm, (-0.21, FA + 0.01, 0.80), (0.40, 0.20, 0.07), bevel=0.025)    # valve cover
    box(bm, (-0.445, FA - 0.01, 0.52), (0.035, 0.28, 0.46), bevel=0.012)  # timing cover
    cyl(bm, (-0.475, FA - 0.06, 0.30), 0.07, 0.03, axis="X")              # crank pulley


def transaxle(bm):
    # P510 case on the left of the engine: input/MG1 axis, MG2 axis, differential
    cyl(bm, (0.225, FA - 0.06, 0.48), 0.19, 0.40, axis="X", segments=32)   # main case (engine/MG1 axis)
    cyl(bm, (0.19, FA + 0.10, 0.52), 0.15, 0.24, axis="X", segments=28)    # MG2 lobe
    cyl(bm, (0.16, FA, 0.30), 0.14, 0.32, axis="X", segments=28)           # differential lobe


def mg1(bm):
    cyl(bm, (0.36, FA - 0.06, 0.48), 0.12, 0.09, axis="X", segments=28)


def mg2(bm):
    cyl(bm, (0.19, FA + 0.10, 0.52), 0.115, 0.13, axis="X", segments=28)


def inverter(bm):
    # inverter with converter, on top of the transaxle
    box(bm, (0.24, FA - 0.08, 0.78), (0.40, 0.36, 0.15), bevel=0.02)
    box(bm, (0.24, FA - 0.08, 0.865), (0.34, 0.30, 0.02), bevel=0.008)     # cover


def radiator(bm):
    box(bm, (0.0, -1.86, 0.50), (0.62, 0.035, 0.36), bevel=0.006, rot=(-10, 0, 0))   # core
    for x in (-0.33, 0.33):
        box(bm, (x, -1.857, 0.50), (0.04, 0.05, 0.40), bevel=0.008, rot=(-10, 0, 0))  # tanks


def battery_12v(bm):
    box(bm, (0.56, -1.60, 0.60), (0.13, 0.19, 0.20), bevel=0.008)
    for dy in (-0.06, 0.06):
        cyl(bm, (0.56, -1.60 + dy, 0.71), 0.012, 0.02, axis="Z", segments=10)      # terminals


# ---------------------------------------------------------------------- rear
def hv_battery(bm):
    # NiMH pack under the rear seat cushion
    box(bm, (0.0, 0.80, 0.47), (0.78, 0.36, 0.20), bevel=0.015)


def hv_battery_fan(bm):
    # blower and short duct at the right (-X) end of the pack
    cyl(bm, (-0.49, 0.74, 0.47), 0.075, 0.07, axis="Z", segments=24)
    box(bm, (-0.43, 0.80, 0.47), (0.06, 0.12, 0.08), bevel=0.01)


def fuel_tank(bm):
    # 36 L tank under the floor beneath the rear seat
    box(bm, (0.0, 0.62, 0.275), (0.84, 0.46, 0.19), bevel=0.04, segments=3)
    cyl(bm, (0.36, 0.42, 0.33), 0.025, 0.10, axis="Z", rot=(25, 0, 0))   # filler neck stub


# ------------------------------------------------------------------- exhaust
def exhaust_manifold(bm):
    # four runners from the back of the head into a collector
    for i in range(4):
        x = -0.36 + i * 0.10
        tube(bm, [(x, FA + 0.14, 0.70), (x, FA + 0.19, 0.67), (x * 0.4 - 0.08, FA + 0.22, 0.60)],
             0.018, segments=10)
    box(bm, (-0.15, FA + 0.22, 0.585), (0.12, 0.06, 0.06), bevel=0.015)


def catalytic_converter(bm):
    cyl(bm, (-0.15, FA + 0.24, 0.45), 0.065, 0.22, axis="Z", segments=24)
    cyl(bm, (-0.15, FA + 0.24, 0.32), 0.035, 0.05, axis="Z", radius2=0.065, segments=24)


def exhaust_pipe(bm):
    tube(bm, [(-0.15, FA + 0.24, 0.30), (-0.14, FA + 0.30, 0.22), (-0.08, -0.80, 0.20),
              (0.0, -0.50, 0.20), (0.0, 0.10, 0.20), (-0.30, 0.30, 0.20),
              (-0.50, 0.45, 0.21), (-0.50, 1.00, 0.22), (-0.40, 1.30, 0.26), (-0.30, 1.48, 0.29)],
         0.024, segments=12)


def exhaust_muffler(bm):
    cyl(bm, (-0.20, 1.62, 0.30), 0.10, 0.52, axis="X", segments=24, rot=(0, 0, 0))
    tube(bm, [(-0.40, 1.68, 0.28), (-0.48, 1.85, 0.25), (-0.48, 1.96, 0.25)], 0.022, segments=12)  # tailpipe


ENGINE_GREY = (0.55, 0.57, 0.60)
HV_SILVER = (0.58, 0.60, 0.64)
COPPER = (0.72, 0.45, 0.20)
EXHAUST = (0.48, 0.42, 0.38)

# (group, name, display name, system, collection, colour, builder, roughness, metallic)
PARTS = [
    ("engine_bay", "part_engine", "Engine (1NZ-FXE)", "engine", "Powertrain", ENGINE_GREY, engine, 0.45, 0.6),
    ("engine_bay", "part_transaxle", "Hybrid transaxle (P510)", "hybrid", "Hybrid", (0.66, 0.67, 0.66), transaxle, 0.4, 0.5),
    ("engine_bay", "part_hybrid_mg1", "Motor-generator 1 (MG1)", "hybrid", "Hybrid", COPPER, mg1, 0.35, 0.8),
    ("engine_bay", "part_hybrid_mg2", "Motor-generator 2 (MG2)", "hybrid", "Hybrid", (0.78, 0.50, 0.24), mg2, 0.35, 0.8),
    ("engine_bay", "part_inverter", "Inverter with converter", "hybrid", "Hybrid", HV_SILVER, inverter, 0.4, 0.5),
    ("engine_bay", "part_radiator", "Radiator", "cooling", "Powertrain", (0.33, 0.35, 0.38), radiator, 0.5, 0.6),
    ("engine_bay", "part_12v_battery", "12 V auxiliary battery", "electrical", "Electrical", (0.10, 0.10, 0.11), battery_12v, 0.6, 0.0),
    ("rear", "part_hv_battery", "Hybrid battery (NiMH)", "hybrid", "Hybrid", (0.28, 0.32, 0.38), hv_battery, 0.5, 0.3),
    ("rear", "part_hv_battery_fan", "Hybrid battery cooling fan", "hybrid", "Hybrid", (0.16, 0.16, 0.17), hv_battery_fan, 0.6, 0.0),
    ("rear", "part_fuel_tank", "Fuel tank", "fuel", "Powertrain", (0.13, 0.13, 0.14), fuel_tank, 0.6, 0.0),
    ("exhaust", "part_exhaust_manifold", "Exhaust manifold", "exhaust", "Intake_Exhaust", EXHAUST, exhaust_manifold, 0.5, 0.7),
    ("exhaust", "part_catalytic_converter", "Catalytic converter", "exhaust", "Intake_Exhaust", (0.62, 0.60, 0.57), catalytic_converter, 0.4, 0.7),
    ("exhaust", "part_exhaust_pipe", "Exhaust pipe", "exhaust", "Intake_Exhaust", EXHAUST, exhaust_pipe, 0.5, 0.7),
    ("exhaust", "part_exhaust_muffler", "Muffler and tailpipe", "exhaust", "Intake_Exhaust", (0.42, 0.40, 0.39), exhaust_muffler, 0.5, 0.7),
]


def build(only=None):
    out = []
    for group, name, display, system, coll, rgb, fn, rough, metal in PARTS:
        if only and group not in only and name not in only:
            continue
        out.append(xc.part(name, display, system, coll, rgb, fn, rough=rough, metal=metal))
    return out


if __name__ == "__main__":
    for o in build(globals().get("ONLY")):
        print(f"{o.name:28s} tris {xc.triangles(o):5d}  at {tuple(round(c, 3) for c in o.location)}"
              f"  size {tuple(round(d, 3) for d in o.dimensions)}")
