"""Stage 2: large parts for the x-ray model (run inside Blender).

Positions are APPROXIMATE, not yet checked against photos of the car.
Front is -Y, +X is the car's LEFT side, front axle at y = -1.275, rear axle
at y = +1.275, ground at z = 0. The Aqua is right-hand drive.

Sources (see design/3d/README.md for links):
- Toyota "Aqua rescue manual" ER20L0J (2011-12): 12 V battery under the
  rear seat on the driver's (right) side; HV battery and service plug under
  the rear seat; orange HV cable under the floor on the left of centre to the
  power control unit (inverter/converter) in the engine room; motor and
  generator inside the transaxle. Plan view p.14, underside view p.12: fuel
  tank ahead of the HV battery straddling the exhaust tunnel, exhaust along
  the tunnel then to the right rear.
- Aqua owner/maintenance write-ups: HV battery cooling intake and fan under
  the LEFT rear seat.
- Toyota 1NZ-FXE repair manual (Prius NHW20, ES-6/ES-7) and NCF (EG-15/16):
  intake to the front, exhaust manifold, A/F sensor and close-coupled
  converter at the back (firewall side).

Layout:
- 1NZ-FXE transverse on the right of the engine bay (-X), P510 hybrid
  transaxle on the left (+X) with MG1 on the engine axis and MG2 on a parallel
  axis; inverter/converter on top of it. Radiator behind the front bumper.
- Under the rear seat: fuel tank (front), HV battery (behind it, a little left
  of centre), 12 V battery (right), cooling fan (left), service plug (front
  right corner of the HV battery).
- Exhaust: under-floor pipe along the centre tunnel beneath the fuel tank,
  then to a muffler at the right rear, tailpipe out at the right rear.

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
    box(bm, (0.24, FA - 0.08, 0.75), (0.40, 0.36, 0.15), bevel=0.02)
    box(bm, (0.24, FA - 0.08, 0.835), (0.34, 0.30, 0.02), bevel=0.008)     # cover


def radiator(bm):
    box(bm, (0.0, -1.86, 0.50), (0.62, 0.035, 0.36), bevel=0.006, rot=(-10, 0, 0))   # core
    for x in (-0.33, 0.33):
        box(bm, (x, -1.857, 0.50), (0.04, 0.05, 0.40), bevel=0.008, rot=(-10, 0, 0))  # tanks


def battery_12v(bm):
    # Under the rear seat, driver's (right) side (Toyota ER20L0J p.6, p.13-14).
    # Size of an S34B20R-class battery: 187 x 127 x 203 mm.
    box(bm, (-0.47, 0.50, 0.475), (0.127, 0.187, 0.203), bevel=0.008)
    for dy in (-0.06, 0.06):
        cyl(bm, (-0.47, 0.50 + dy, 0.585), 0.012, 0.02, axis="Z", segments=10)  # terminals


# ---------------------------------------------------------------------- rear
def hv_battery(bm):
    # NiMH pack under the rear seat cushion, a little left of centre (ER20L0J p.12-14)
    box(bm, (0.12, 0.72, 0.46), (0.70, 0.40, 0.20), bevel=0.015)


def hv_battery_fan(bm):
    # blower and duct at the LEFT (+X) end of the pack, intake under the left rear seat
    cyl(bm, (0.545, 0.64, 0.46), 0.075, 0.07, axis="Z", segments=24)
    box(bm, (0.49, 0.70, 0.46), (0.06, 0.12, 0.08), bevel=0.01)


def hv_service_plug(bm):
    # service plug grip at the front right corner of the pack (ER20L0J p.8, p.13)
    box(bm, (-0.17, 0.505, 0.52), (0.07, 0.05, 0.09), bevel=0.008)
    box(bm, (-0.17, 0.48, 0.555), (0.06, 0.03, 0.02), bevel=0.005)    # lever


def hv_cable(bm):
    # orange HV cable: pack front left -> under the floor left of centre -> inverter
    tube(bm, [(0.34, 0.52, 0.40), (0.34, 0.46, 0.30), (0.30, 0.40, 0.205), (0.28, 0.0, 0.20),
              (0.28, -0.70, 0.20), (0.26, -0.98, 0.24), (0.24, -1.08, 0.45),
              (0.24, -1.13, 0.68), (0.24, -1.17, 0.74)], 0.014, segments=10)


def fuel_tank(bm):
    # 36 L tank ahead of the HV battery under the front of the rear seat,
    # straddling the exhaust tunnel (ER20L0J underside view p.12)
    box(bm, (-0.22, 0.24, 0.32), (0.74, 0.46, 0.17), bevel=0.035, segments=3)
    # filler pipe to the fuel lid on the LEFT rear quarter (+X, ER20L0J p.5): under the HV battery
    # fan, then up over the rear wheelhouse
    tube(bm, [(0.12, 0.30, 0.43), (0.35, 0.40, 0.42), (0.52, 0.50, 0.38), (0.66, 0.70, 0.36),
              (0.70, 0.95, 0.62), (0.74, 1.20, 0.76), (0.80, 1.385, 0.84)], 0.02, segments=12)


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
    # from the converter down the centre tunnel, under the fuel tank, then to the right rear
    tube(bm, [(-0.15, FA + 0.24, 0.30), (-0.14, FA + 0.30, 0.22), (-0.10, -0.80, 0.20),
              (-0.03, -0.50, 0.20), (-0.03, 0.40, 0.20), (-0.20, 0.60, 0.20),
              (-0.40, 0.80, 0.21), (-0.42, 1.05, 0.23), (-0.40, 1.25, 0.27), (-0.40, 1.34, 0.29)],
         0.024, segments=12)


def exhaust_muffler(bm):
    # muffler at the right rear, around/behind the rear axle (ER20L0J p.12), tailpipe out at the right rear
    cyl(bm, (-0.40, 1.53, 0.29), 0.095, 0.40, axis="Y", segments=24)
    tube(bm, [(-0.40, 1.72, 0.27), (-0.42, 1.88, 0.24), (-0.42, 1.97, 0.24)], 0.022, segments=12)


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
    ("rear", "part_hv_battery", "Hybrid battery (NiMH)", "hybrid", "Hybrid", (0.28, 0.32, 0.38), hv_battery, 0.5, 0.3),
    ("rear", "part_hv_battery_fan", "Hybrid battery cooling fan", "hybrid", "Hybrid", (0.16, 0.16, 0.17), hv_battery_fan, 0.6, 0.0),
    ("rear", "part_hv_service_plug", "HV service plug", "hybrid", "Hybrid", (0.85, 0.35, 0.05), hv_service_plug, 0.5, 0.0),
    ("rear", "part_hv_cable", "HV power cable", "hybrid", "Hybrid", (0.95, 0.42, 0.05), hv_cable, 0.5, 0.0),
    ("rear", "part_12v_battery", "12 V auxiliary battery", "electrical", "Electrical", (0.10, 0.10, 0.11), battery_12v, 0.6, 0.0),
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
