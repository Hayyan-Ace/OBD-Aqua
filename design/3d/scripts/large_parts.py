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
# Crankshaft / transaxle input axis (the P510 is coaxial: engine, MG1, compound gear, MG2)
CRANK_Y, CRANK_Z = -1.285, 0.42
CYL_X = [-0.3345, -0.2515, -0.1685, -0.0855]      # 83 mm bore pitch, #1 at the timing end (-X)


def engine(bm):
    """1NZ-FXE: aluminium block and head, crank along X on the right of the bay (x -0.49 .. 0.01).
    Beltless: the water pump is electric (Toyota, Aqua launch release 2011-12-26), so the timing
    end carries only the crank damper; no alternator, the A/C compressor is electric."""
    # oil pan: aluminium upper pan with a flange, a deeper sump towards the transaxle end, drain plug
    box(bm, (-0.21, CRANK_Y, 0.282), (0.43, 0.29, 0.018), bevel=0.005)
    box(bm, (-0.21, CRANK_Y, 0.262), (0.42, 0.27, 0.03), bevel=0.012)
    box(bm, (-0.14, CRANK_Y - 0.01, 0.225), (0.28, 0.23, 0.07), bevel=0.025, segments=3)
    cyl(bm, (-0.06, CRANK_Y - 0.01, 0.188), 0.011, 0.01, axis="Z", segments=6)
    # block, with cylinder bore bulges on the intake (front) face and ribs on the skirt
    box(bm, (-0.21, CRANK_Y, 0.46), (0.44, 0.30, 0.34), bevel=0.012)
    for x in CYL_X:
        cyl(bm, (x, -1.407, 0.56), 0.04, 0.12, axis="Z", segments=20)
        cyl(bm, (x, -1.163, 0.56), 0.04, 0.12, axis="Z", segments=20)
    for x in [(CYL_X[i] + CYL_X[i + 1]) / 2 for i in range(3)] + [-0.415, 0.0]:
        box(bm, (x, -1.441, 0.38), (0.008, 0.012, 0.17), bevel=0.003)
        box(bm, (x, -1.129, 0.38), (0.008, 0.012, 0.17), bevel=0.003)
    # oil filter (spin-on) on the front of the block near the transaxle end
    cyl(bm, (-0.075, -1.47, 0.36), 0.034, 0.07, axis="Y", segments=24, rot=(-25, 0, 0))
    # head gasket line, cylinder head
    box(bm, (-0.21, CRANK_Y, 0.633), (0.446, 0.304, 0.006))
    box(bm, (-0.21, -1.265, 0.70), (0.44, 0.26, 0.14), bevel=0.015)
    # cylinder head cover: raised cover, ridges either side of the coil row, oil filler cap, bolts
    box(bm, (-0.205, -1.265, 0.79), (0.40, 0.21, 0.045), bevel=0.02, segments=3)
    for y in (-1.335, -1.195):
        box(bm, (-0.215, y, 0.817), (0.37, 0.028, 0.018), bevel=0.008)
    cyl(bm, (-0.38, -1.205, 0.826), 0.028, 0.028, axis="Z", segments=24)
    for k in range(6):
        box(bm, (-0.38, -1.205, 0.841), (0.05, 0.006, 0.004), rot=(0, 0, k * 30))
    for x in (-0.39, -0.30, -0.21, -0.12, -0.03):
        for y in (-1.36, -1.17):
            cyl(bm, (x, y, 0.812), 0.006, 0.01, axis="Z", segments=6)
    # timing chain cover: the side profile of block and head, crank boss, crank damper, engine mount
    xc.extrude(bm, xc.round_poly([(-1.425, 0.275), (-1.145, 0.275), (-1.13, 0.40), (-1.13, 0.765),
                                  (-1.20, 0.805), (-1.36, 0.805), (-1.405, 0.745), (-1.447, 0.55),
                                  (-1.447, 0.36)], radius=0.03), "X", -0.4625, -0.428, bevel=0.006)
    cyl(bm, (-0.468, CRANK_Y, CRANK_Z), 0.05, 0.014, axis="X", segments=28)
    cyl(bm, (-0.483, CRANK_Y, CRANK_Z), 0.066, 0.018, axis="X", segments=36)
    cyl(bm, (-0.494, CRANK_Y, CRANK_Z), 0.028, 0.008, axis="X", segments=20)
    cyl(bm, (-0.4985, CRANK_Y, CRANK_Z), 0.012, 0.004, axis="X", segments=6)
    box(bm, (-0.47, -1.22, 0.69), (0.03, 0.11, 0.09), bevel=0.01)


def engine_water_pump(bm):
    """Electric engine coolant pump bolted to the timing chain cover with 5 bolts, right beside
    the crank pulley on its intake (front) side, at about crank height (Toyota Prius c / Aqua repair
    manual, water pump removal: illustration from the timing end). Square motor housing with the
    connector on top; the coolant hose runs down and forward to the radiator lower tank."""
    y, z = CRANK_Y - 0.11, CRANK_Z + 0.01
    box(bm, (-0.465, y, z), (0.006, 0.105, 0.105), bevel=0.012)                   # flange / gasket face
    box(bm, (-0.488, y, z), (0.04, 0.085, 0.085), bevel=0.012, segments=3)        # motor housing
    for dz in (-0.024, -0.008, 0.008, 0.024):
        box(bm, (-0.5085, y + 0.01, z + dz), (0.002, 0.05, 0.006))                # cooling ribs
    box(bm, (-0.48, y - 0.03, z + 0.052), (0.025, 0.02, 0.022), bevel=0.004)     # connector
    tube(bm, [(-0.47, y, z - 0.04), (-0.47, y - 0.02, z - 0.07), (-0.46, -1.50, 0.31),
              (-0.43, -1.65, 0.30), (-0.38, -1.76, 0.33), (-0.33, -1.81, 0.36)], 0.016, segments=16)


def ac_compressor(bm):
    """Electric scroll A/C compressor with its built-in inverter (ER20L0J p.13), on the front
    of the block at the timing end."""
    cyl(bm, (-0.32, -1.515, 0.33), 0.058, 0.16, axis="X", segments=32)
    cyl(bm, (-0.405, -1.515, 0.33), 0.05, 0.012, axis="X", segments=28)
    box(bm, (-0.32, -1.53, 0.398), (0.12, 0.07, 0.04), bevel=0.01)              # inverter
    for x in (-0.36, -0.28):
        cyl(bm, (x, -1.50, 0.395), 0.013, 0.03, axis="Z", segments=12)        # suction / discharge
    for x in (-0.39, -0.25):
        box(bm, (x, -1.46, 0.30), (0.02, 0.03, 0.05), bevel=0.004)             # mounting ears


def transaxle(bm):
    """P510 hybrid transaxle: coaxial motor case on the engine axis (damper, MG1, compound
    gear unit, MG2), counter gear and differential lobes behind and below it."""
    ax = (CRANK_Y, CRANK_Z)
    cyl(bm, (0.0225, ax[0], ax[1]), 0.19, 0.025, axis="X", segments=48)        # bell housing flange
    xc.bolt_ring(bm, (0.038, ax[0], ax[1]), "X", 0.181, 12)
    cyl(bm, (0.2175, ax[0], ax[1]), 0.17, 0.365, axis="X", segments=48)       # motor case
    for x in (0.10, 0.215, 0.33):
        cyl(bm, (x, ax[0], ax[1]), 0.177, 0.012, axis="X", segments=48)       # ribs
    cyl(bm, (0.4125, ax[0], ax[1]), 0.155, 0.025, axis="X", segments=48)      # end cover
    xc.bolt_ring(bm, (0.427, ax[0], ax[1]), "X", 0.14, 10)
    cyl(bm, (0.432, ax[0], ax[1]), 0.05, 0.018, axis="X", segments=24)
    cyl(bm, (0.21, -1.20, 0.33), 0.10, 0.30, axis="X", segments=36)           # counter gear
    cyl(bm, (0.165, -1.165, 0.30), 0.115, 0.27, axis="X", segments=36)       # differential
    for x in (0.03, 0.31):
        cyl(bm, (x, -1.165, 0.30), 0.045, 0.03, axis="X", segments=24)       # drive shaft seals
    for x in (0.15, 0.32):
        box(bm, (x, -1.30, 0.60), (0.06, 0.08, 0.04), bevel=0.006)          # MG power terminals
    box(bm, (0.40, -1.22, 0.56), (0.05, 0.10, 0.07), bevel=0.01)             # mount bracket
    cyl(bm, (0.26, -1.18, 0.55), 0.008, 0.04, axis="Z", segments=8)          # breather


def _mg(bm, x0, x1, r):
    # stator with copper end windings and the rotor shaft
    xm, ln = (x0 + x1) / 2, x1 - x0
    cyl(bm, (xm, CRANK_Y, CRANK_Z), r, ln * 0.7, axis="X", segments=40)
    cyl(bm, (xm, CRANK_Y, CRANK_Z), r * 0.86, ln, axis="X", segments=40)
    cyl(bm, (xm, CRANK_Y, CRANK_Z), r * 0.25, ln + 0.03, axis="X", segments=20)


def mg1(bm):
    _mg(bm, 0.07, 0.15, 0.12)


def mg2(bm):
    _mg(bm, 0.25, 0.385, 0.15)


def inverter(bm):
    """Power control unit (inverter, boost converter, DC-DC) on top of the transaxle: cast lower
    case, flanged upper cover, HYBRID SYNERGY DRIVE plate on top (ER20L0J p.4), coolant pipes at
    the front, HV connectors at the back (battery cable, A/C compressor)."""
    from mathutils import Matrix
    X = 0.27    # centre; clear of the cam position sensor at the transaxle end of the head
    box(bm, (X, -1.355, 0.725), (0.38, 0.34, 0.10), bevel=0.015)
    box(bm, (X, -1.355, 0.778), (0.40, 0.36, 0.008), bevel=0.003)
    box(bm, (X, -1.355, 0.808), (0.36, 0.32, 0.055), bevel=0.022, segments=3)
    for i in range(6):
        x = X - 0.18 + i * 0.072
        for y in (-1.528, -1.182):
            cyl(bm, (x, y, 0.786), 0.006, 0.008, axis="Z", segments=6)
    for y in (-1.43, -1.355, -1.28):
        for x in (X - 0.193, X + 0.193):
            cyl(bm, (x, y, 0.786), 0.006, 0.008, axis="Z", segments=6)
    # logo plate
    box(bm, (X, -1.37, 0.8365), (0.105, 0.135, 0.003), bevel=0.001)
    # reads correctly from in front of the car (looking towards +Y, +X is to the right)
    xc.append_mesh(bm, xc.text_mesh("HYBRID\nSYNERGY\nDRIVE", 0.016, extrude=0.0006),
                   Matrix.Translation((X, -1.37, 0.8385)))
    # coolant pipes (to the inverter radiator and pump), HV connectors and the 12 V output terminal
    for x in (X - 0.15, X - 0.09):
        tube(bm, [(x, -1.52, 0.72), (x, -1.575, 0.72), (x, -1.60, 0.69)], 0.011, segments=12)
    box(bm, (X, -1.165, 0.72), (0.09, 0.025, 0.055), bevel=0.006)
    box(bm, (X + 0.12, -1.165, 0.72), (0.06, 0.025, 0.045), bevel=0.006)
    cyl(bm, (X + 0.18, -1.25, 0.79), 0.012, 0.03, axis="Z", segments=12)


def inverter_water_pump(bm):
    """Electric pump of the separate inverter cooling circuit. On the Aqua it sits under the power
    control unit on its mounting base (owner and shop repair records: the inverter has to come off
    its base to reach the 3 screws). Hoses to the inverter and to the radiator's inverter section."""
    c = (0.40, -1.49, 0.61)
    cyl(bm, c, 0.034, 0.08, axis="X", segments=28)                               # pump and motor
    cyl(bm, (c[0] + 0.045, c[1], c[2]), 0.04, 0.012, axis="X", segments=28)      # volute flange
    box(bm, (c[0], c[1], c[2] + 0.045), (0.10, 0.05, 0.006))                     # bracket on the base
    box(bm, (c[0] - 0.03, c[1] - 0.03, c[2] + 0.02), (0.02, 0.03, 0.025), bevel=0.004)  # connector
    tube(bm, [(c[0] - 0.04, c[1], c[2]), (0.30, -1.52, 0.62), (0.20, -1.57, 0.65), (0.18, -1.60, 0.69)],
         0.011, segments=12)                                                       # to the inverter
    tube(bm, [(c[0] + 0.05, c[1] - 0.02, c[2] - 0.01), (0.45, -1.62, 0.56), (0.40, -1.74, 0.52),
              (0.36, -1.81, 0.50)], 0.011, segments=12)                            # from the radiator


def radiator(bm):
    # core with side tanks, filler neck and hose outlets
    box(bm, (0.0, -1.875, 0.50), (0.62, 0.032, 0.36), bevel=0.004, rot=(-10, 0, 0))
    for x in (-0.33, 0.33):
        box(bm, (x, -1.872, 0.50), (0.04, 0.05, 0.40), bevel=0.01, rot=(-10, 0, 0))
    cyl(bm, (0.33, -1.855, 0.715), 0.018, 0.03, axis="Z", segments=16)
    tube(bm, [(0.33, -1.845, 0.64), (0.33, -1.79, 0.64)], 0.016, segments=12)
    tube(bm, [(-0.33, -1.865, 0.36), (-0.33, -1.81, 0.36)], 0.016, segments=12)


def radiator_fan(bm):
    """Electric cooling fan and shroud behind the radiator."""
    from math import cos, sin, pi
    box(bm, (0.01, -1.775, 0.45), (0.62, 0.012, 0.28), bevel=0.004)
    cyl(bm, (0.12, -1.775, 0.45), 0.138, 0.03, axis="Y", segments=48)
    cyl(bm, (0.12, -1.752, 0.45), 0.04, 0.03, axis="Y", segments=28)          # hub
    cyl(bm, (0.12, -1.73, 0.45), 0.047, 0.05, axis="Y", segments=28)          # motor
    for k in range(7):
        a = 2 * pi * k / 7
        box(bm, (0.12 + 0.085 * cos(a), -1.755, 0.45 + 0.085 * sin(a)), (0.09, 0.004, 0.045),
            rot=(0, -k * 360 / 7, 0))
    for z in (0.33, 0.57):
        box(bm, (0.12, -1.77, z), (0.30, 0.008, 0.01))                         # motor stays


def battery_12v(bm):
    # Under the rear seat, driver's (right) side (Toyota ER20L0J p.8, p.13-14).
    # Size of an S34B20R-class battery: 187 x 127 x 203 mm. Behind the fuel tank.
    box(bm, (-0.47, 0.57, 0.465), (0.127, 0.187, 0.183), bevel=0.006)
    box(bm, (-0.47, 0.57, 0.566), (0.123, 0.183, 0.02), bevel=0.005)         # lid
    cyl(bm, (-0.47, 0.51, 0.582), 0.013, 0.02, axis="Z", segments=16)        # + terminal
    box(bm, (-0.47, 0.51, 0.59), (0.035, 0.035, 0.02), bevel=0.006)         # red cover
    cyl(bm, (-0.47, 0.63, 0.582), 0.013, 0.02, axis="Z", segments=16)        # - terminal
    box(bm, (-0.47, 0.57, 0.583), (0.14, 0.02, 0.008))                       # hold-down bar
    tube(bm, [(-0.535, 0.59, 0.55), (-0.55, 0.59, 0.50), (-0.55, 0.59, 0.40)], 0.004, segments=8)


# ---------------------------------------------------------------------- rear
# HV battery: 20 NiMH modules (6 cells, 7.2 V each) in series = 144 V (ER20L0J p.13). The pack
# sits under the rear seat, a little left of centre. Modules stand across X in one row; Toyota
# monitors them in pairs (10 voltage blocks), so each block is its own part for the DTC map.
HV_PACK = dict(cx=0.12, cy=0.72, x0=-0.23, x1=0.47, y0=0.52, y1=0.92, z0=0.36, z1=0.56)
MODULE_T, MODULE_L, MODULE_H = 0.0196, 0.275, 0.106
MODULES_X0 = -0.205                      # first module face; 20 modules end at x = 0.187
MODULE_Z = 0.428


def hv_battery(bm):
    """The pack case: steel lower tray with flange, ribbed upper cover, mounting tabs."""
    p = HV_PACK
    box(bm, (p["cx"], p["cy"], 0.39), (0.70, 0.40, 0.06), bevel=0.01)
    box(bm, (p["cx"], p["cy"], 0.421), (0.72, 0.42, 0.006), bevel=0.002)
    box(bm, (p["cx"], p["cy"], 0.49), (0.68, 0.38, 0.14), bevel=0.02, segments=3)
    for y in (0.62, 0.72, 0.82):
        box(bm, (p["cx"] - 0.03, y, 0.562), (0.56, 0.022, 0.006), bevel=0.002)
    for x in (-0.255, 0.495):
        for y in (0.58, 0.86):
            box(bm, (x, y, 0.40), (0.05, 0.05, 0.006))
            cyl(bm, (x, y, 0.406), 0.008, 0.008, axis="Z", segments=6)


def hv_battery_block(i):
    """Block i (0-based): modules 2i+1 and 2i+2. Toyota counts modules from the one where the
    negative HV cable attaches; the last module is where the HV cable leaves the pack (hybrid
    battery rebuilders, PriusChat). The cable leaves at the pack's left end (Prius c dismantling
    manual p.7, plan view), so module 1 is at the right (-X) end. Not confirmed on the car."""
    def build(bm):
        for m in (2 * i, 2 * i + 1):
            x = MODULES_X0 + MODULE_T * (m + 0.5)
            box(bm, (x, HV_PACK["cy"], MODULE_Z), (MODULE_T - 0.0012, MODULE_L, MODULE_H), bevel=0.002)
            for dy in (-0.11, 0.11):
                cyl(bm, (x, HV_PACK["cy"] + dy, MODULE_Z + 0.058), 0.004, 0.01, axis="Z", segments=8)
        xb = MODULES_X0 + MODULE_T * (2 * i + 1)
        box(bm, (xb, HV_PACK["cy"] + 0.11, MODULE_Z + 0.063), (0.03, 0.012, 0.003))   # bus bar
    return build


def hv_junction_block(bm):
    """System main relays (SMRB, SMRG, SMRP) and the precharge resistor, left of the modules,
    where the HV cable leaves the pack."""
    box(bm, (0.265, 0.72, 0.425), (0.12, 0.20, 0.09), bevel=0.008)
    for y in (0.66, 0.72, 0.78):
        cyl(bm, (0.265, y, 0.48), 0.018, 0.03, axis="Z", segments=16)
    box(bm, (0.30, 0.60, 0.44), (0.04, 0.04, 0.03), bevel=0.004)


def hv_battery_ecu(bm):
    """Battery voltage sensor / battery ECU at the left end of the pack, by the blower."""
    box(bm, (0.39, 0.72, 0.42), (0.09, 0.16, 0.06), bevel=0.006)
    box(bm, (0.39, 0.635, 0.43), (0.04, 0.012, 0.025), bevel=0.003)


def hv_battery_fan(bm):
    """Sirocco blower at the LEFT (+X) end of the pack with its outlet into the case and the intake
    duct up to the grille beside the left rear seat."""
    cyl(bm, (0.545, 0.64, 0.46), 0.075, 0.07, axis="Z", segments=40)
    cyl(bm, (0.545, 0.64, 0.50), 0.035, 0.02, axis="Z", segments=24)          # motor cap
    box(bm, (0.50, 0.71, 0.46), (0.07, 0.10, 0.07), bevel=0.01)              # outlet into the case
    tube(bm, [(0.545, 0.60, 0.49), (0.56, 0.54, 0.54), (0.58, 0.48, 0.60)], 0.03, segments=20)
    box(bm, (0.58, 0.465, 0.62), (0.10, 0.03, 0.06), bevel=0.008)            # intake grille


def hv_service_plug(bm):
    """Service plug grip in the pack's front face (ER20L0J p.8): socket, grip with the lever."""
    box(bm, (-0.17, 0.515, 0.50), (0.07, 0.03, 0.08), bevel=0.006)
    box(bm, (-0.17, 0.49, 0.52), (0.05, 0.04, 0.065), bevel=0.006)
    tube(bm, [(-0.195, 0.47, 0.49), (-0.195, 0.455, 0.53), (-0.145, 0.455, 0.53), (-0.145, 0.47, 0.49)],
         0.005, segments=8)


def hv_cable(bm):
    # orange HV cable: junction block at the pack front left -> under the floor left of centre ->
    # inverter rear connector
    tube(bm, [(0.30, 0.52, 0.42), (0.32, 0.47, 0.32), (0.30, 0.40, 0.205), (0.28, 0.0, 0.20),
              (0.28, -0.70, 0.20), (0.26, -0.98, 0.24), (0.27, -1.08, 0.45),
              (0.27, -1.13, 0.68), (0.27, -1.15, 0.72)], 0.014, segments=12)


def fuel_tank(bm):
    # 36 L tank ahead of the HV battery under the front of the rear seat,
    # straddling the exhaust tunnel (ER20L0J underside view p.12)
    # saddle tank: a raised tunnel in the underside over the exhaust pipe (x about -0.03)
    xc.extrude(bm, xc.round_poly([(-0.59, 0.24), (-0.11, 0.24), (-0.09, 0.285), (0.03, 0.285),
                                  (0.05, 0.24), (0.15, 0.24), (0.15, 0.40), (-0.59, 0.40)], radius=0.04),
               "Y", 0.015, 0.465, bevel=0.02)
    cyl(bm, (-0.30, 0.25, 0.408), 0.065, 0.012, axis="Z", segments=32)       # pump / sender flange
    box(bm, (-0.30, 0.25, 0.42), (0.05, 0.03, 0.02), bevel=0.004)           # connector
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
    ("engine_bay", "part_engine_water_pump", "Electric engine water pump", "cooling", "Powertrain", (0.20, 0.55, 0.85), engine_water_pump, 0.4, 0.3),
    ("engine_bay", "part_ac_compressor", "Electric A/C compressor (high voltage)", "hybrid", "Hybrid", (0.60, 0.62, 0.64), ac_compressor, 0.4, 0.6),
    ("engine_bay", "part_transaxle", "Hybrid transaxle (P510)", "hybrid", "Hybrid", (0.66, 0.67, 0.66), transaxle, 0.4, 0.5, 0.55),
    ("engine_bay", "part_hybrid_mg1", "Motor-generator 1 (MG1)", "hybrid", "Hybrid", COPPER, mg1, 0.35, 0.8),
    ("engine_bay", "part_hybrid_mg2", "Motor-generator 2 (MG2)", "hybrid", "Hybrid", (0.78, 0.50, 0.24), mg2, 0.35, 0.8),
    ("engine_bay", "part_inverter", "Power control unit (inverter with converter)", "hybrid", "Hybrid", HV_SILVER, inverter, 0.4, 0.5),
    ("engine_bay", "part_inverter_water_pump", "Inverter coolant pump", "hybrid", "Hybrid", (0.20, 0.55, 0.85), inverter_water_pump, 0.4, 0.3),
    ("engine_bay", "part_radiator", "Radiator", "cooling", "Powertrain", (0.33, 0.35, 0.38), radiator, 0.5, 0.6),
    ("engine_bay", "part_radiator_fan", "Radiator cooling fan", "cooling", "Powertrain", (0.12, 0.12, 0.13), radiator_fan, 0.6, 0.0),
    ("rear", "part_hv_battery", "Hybrid battery (NiMH, 144 V) case", "hybrid", "Hybrid", (0.30, 0.34, 0.40), hv_battery, 0.5, 0.4, 0.4),
] + [
    ("rear", f"part_hv_battery_block_{i + 1:02d}", f"Hybrid battery block {i + 1} (modules {2 * i + 1}-{2 * i + 2})",
     "hybrid", "Hybrid", (0.25, 0.45, 0.70), hv_battery_block(i), 0.4, 0.3) for i in range(10)
] + [
    ("rear", "part_hv_junction_block", "HV junction block (system main relays)", "hybrid", "Hybrid", (0.20, 0.20, 0.22), hv_junction_block, 0.5, 0.2),
    ("rear", "part_hv_battery_ecu", "Battery ECU (voltage sensor)", "hybrid", "Hybrid", (0.15, 0.40, 0.25), hv_battery_ecu, 0.5, 0.1),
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
    for group, name, display, system, coll, rgb, fn, rough, metal, *rest in PARTS:
        if only and group not in only and name not in only:
            continue
        alpha = rest[0] if rest else 1.0
        out.append(xc.part(name, display, system, coll, rgb, fn, rough=rough, metal=metal, alpha=alpha,
                           smooth="auto"))
    return out


if __name__ == "__main__":
    for o in build(globals().get("ONLY")):
        print(f"{o.name:28s} tris {xc.triangles(o):5d}  at {tuple(round(c, 3) for c in o.location)}"
              f"  size {tuple(round(d, 3) for d in o.dimensions)}")
