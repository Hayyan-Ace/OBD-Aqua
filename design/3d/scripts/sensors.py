"""Stage 3: sensors, actuators and intake/EGR/EVAP parts (run inside Blender).

Positions are APPROXIMATE, not yet checked against photos of the car. Front is
-Y, +X is the car's LEFT side. The engine (see large_parts.py) sits across the
car on the right: timing chain at the -X end (x ~ -0.45), transaxle at the +X
end (x ~ 0.01), intake face to the front (head y = -1.395, block y = -1.435),
exhaust face to the back (y = -1.135). Cylinder #1 is at the timing-chain end.

Where each position comes from:
- Toyota 1NZ-FXE repair manual, ES-7 "Parts location" (Prius NHW20, same
  engine family): throttle body and MAF at the timing-chain end of the intake
  side; VVT oil control valve at the timing end of the head; ignition coils
  on top; injectors in the intake side of the head; knock sensor on the intake
  side of the block; crankshaft position sensor low on the intake side of the
  block; coolant temperature sensor and camshaft position sensor at the
  transaxle end of the head; A/F sensor on the exhaust manifold before the
  converter; heated O2 sensor after the converter.
- Toyota 1NZ-FXE NCF EG-15/EG-16: the same order along the intake and exhaust paths.
- Toyota 1NZ-FXE repair manual ES-6: purge VSV at the front of the engine
  bay; charcoal canister next to the fuel tank.
- Aqua (NHP10) owner write-ups: air cleaner box at the front of the engine
  bay with the MAF meter on its lid and the intake hose on the right; EGR
  valve at the back of the engine near the cowl, with coolant hoses (EGR
  cooler) and an EGR pipe to the intake manifold.
- Aqua parts listings: separate front A/F sensor (89467-52080) and rear O2
  sensor (89465-52670).
- Wheel speed sensors: front on each steering knuckle, rear on each rear axle
  hub carrier (usual Toyota layout, not confirmed for NHP10).

LEAST SURE: the EVAP canister and its lines (no NHP10 source found), the
crankshaft position sensor (sources disagree: low on the block vs near the
crank pulley), the thermostat (water inlet; its side of the block is not confirmed),
the pedal positions (from a typical right-hand-drive footwell), and the exact runs of the EGR pipe and vacuum hoses.

Set ONLY = ["intake"] (etc.) before exec to build one group.
"""
import importlib
import os
import sys

import bpy  # noqa: F401

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import xray_common as xc  # noqa: E402

importlib.reload(xc)
box, cyl, tube = xc.box, xc.cylinder, xc.tube

FA = xc.FRONT_AXLE_Y
RA = xc.REAR_AXLE_Y
CYL_X = [-0.3345, -0.2515, -0.1685, -0.0855]   # cylinders #1..#4, #1 at the timing end
HEAD_FRONT_Y = -1.395
BLOCK_FRONT_Y = -1.435
HEAD_REAR_Y = -1.135


def _connector(bm, center, size=(0.025, 0.02, 0.018), rot=None):
    box(bm, center, size, bevel=0.003, rot=rot)


# --------------------------------------------------------------------- intake
def air_cleaner(bm):
    # resin case, lid with ribs held by four clips, inlet snorkel over the radiator support
    box(bm, (-0.28, -1.71, 0.665), (0.32, 0.20, 0.10), bevel=0.02, segments=3)
    box(bm, (-0.28, -1.71, 0.718), (0.326, 0.206, 0.008), bevel=0.003)
    box(bm, (-0.28, -1.71, 0.742), (0.30, 0.18, 0.04), bevel=0.015, segments=3)
    for x in (-0.37, -0.28, -0.19):
        box(bm, (x, -1.71, 0.764), (0.006, 0.16, 0.006), bevel=0.002)
    for x in (-0.40, -0.16):
        for y in (-1.812, -1.608):
            box(bm, (x, y, 0.72), (0.03, 0.008, 0.04), bevel=0.003)
    tube(bm, [(-0.16, -1.80, 0.70), (-0.16, -1.825, 0.715), (-0.16, -1.84, 0.725)], 0.025, segments=20)


def intake_air_duct(bm):
    # kept inboard of x -0.505 so it clears the right front wheel arch
    tube(bm, [(-0.40, -1.665, 0.72), (-0.45, -1.65, 0.69), (-0.472, -1.62, 0.65),
              (-0.475, -1.585, 0.57), (-0.472, -1.56, 0.51)], 0.03, segments=16)


def sensor_maf(bm):
    # hot-wire MAF meter (with intake air temperature sensor) on the air cleaner lid outlet
    box(bm, (-0.40, -1.67, 0.76), (0.05, 0.035, 0.05), bevel=0.006)
    _connector(bm, (-0.40, -1.645, 0.77))


def throttle_body(bm):
    # electronic throttle at the timing-chain (-X) end of the intake plenum
    cyl(bm, (-0.462, -1.56, 0.50), 0.042, 0.055, axis="X", segments=20)
    box(bm, (-0.462, -1.555, 0.435), (0.05, 0.06, 0.06), bevel=0.008)     # motor housing
    _connector(bm, (-0.462, -1.60, 0.43))


def intake_manifold(bm):
    # resin manifold: plenum along the front of the block with the throttle flange at the
    # timing (-X) end, four runners curving up and back into the head, head flange
    cyl(bm, (-0.21, -1.565, 0.50), 0.055, 0.44, axis="X", segments=32)          # plenum
    cyl(bm, (-0.43, -1.565, 0.50), 0.06, 0.012, axis="X", segments=32)          # throttle flange
    for x in CYL_X:
        # kept under the air cleaner (its floor is at z 0.615)
        tube(bm, [(x, -1.565, 0.53), (x, -1.60, 0.56), (x, -1.606, 0.59), (x, -1.585, 0.625),
                  (x, -1.55, 0.66), (x, -1.49, 0.685), (x, -1.42, 0.69), (x, HEAD_FRONT_Y - 0.005, 0.68)],
             0.023, segments=16)
    box(bm, (-0.21, HEAD_FRONT_Y - 0.008, 0.6775), (0.40, 0.014, 0.045), bevel=0.004)  # head flange
    for x in (-0.39, -0.21, -0.03):
        box(bm, (x, -1.53, 0.46), (0.03, 0.05, 0.03), bevel=0.005)              # mounting bosses


def intake_vacuum_hoses(bm):
    # PCV hose (valve cover -> plenum) and purge hose (purge VSV -> plenum)
    tube(bm, [(-0.06, -1.33, 0.83), (-0.04, -1.42, 0.80), (-0.03, -1.52, 0.66),
              (-0.03, -1.565, 0.56)], 0.008, segments=8)
    tube(bm, [(-0.36, -1.625, 0.565), (-0.33, -1.62, 0.555), (-0.30, -1.61, 0.545)],
         0.006, segments=8)


def evap_purge_vsv(bm):
    cyl(bm, (-0.385, -1.625, 0.565), 0.018, 0.05, axis="X", segments=14)
    _connector(bm, (-0.385, -1.65, 0.585))


# --------------------------------------------------------------------- engine
def ignition_coil(i):
    def build(bm):
        x = CYL_X[i]
        cyl(bm, (x, -1.265, 0.79), 0.016, 0.11, axis="Z", segments=12)     # boot into the plug well
        box(bm, (x, -1.265, 0.86), (0.045, 0.07, 0.035), bevel=0.006)      # coil head
        _connector(bm, (x, -1.31, 0.865))
    return build


def injector(i):
    def build(bm):
        x = CYL_X[i]
        cyl(bm, (x, -1.425, 0.70), 0.009, 0.07, axis="Z", rot=(-40, 0, 0), segments=10)
        _connector(bm, (x, -1.45, 0.735), size=(0.022, 0.02, 0.016))
    return build


def vvt_ocv(bm):
    # camshaft timing oil control valve, timing end of the head, intake side
    cyl(bm, (-0.39, HEAD_FRONT_Y - 0.02, 0.72), 0.014, 0.05, axis="Y", segments=12)
    _connector(bm, (-0.39, HEAD_FRONT_Y - 0.05, 0.72))


def sensor_cam_position(bm):
    # transaxle end of the head, at the intake camshaft
    cyl(bm, (0.025, -1.355, 0.725), 0.011, 0.035, axis="X", segments=12)
    _connector(bm, (0.05, -1.355, 0.725), rot=(0, 0, 90))


def sensor_ect(bm):
    # engine coolant temperature sensor in the water outlet, transaxle end of the head
    cyl(bm, (0.025, -1.29, 0.665), 0.009, 0.035, axis="X", segments=12)
    cyl(bm, (0.04, -1.29, 0.665), 0.013, 0.01, axis="X", segments=6)    # hex
    _connector(bm, (0.058, -1.29, 0.665), rot=(0, 0, 90))


def sensor_knock(bm):
    # flat (non-resonant) knock sensor on the intake side of the block, below the runners
    cyl(bm, (-0.27, BLOCK_FRONT_Y - 0.006, 0.47), 0.022, 0.012, axis="Y", segments=16)
    _connector(bm, (-0.24, BLOCK_FRONT_Y - 0.012, 0.47), rot=(0, 0, 0))


def sensor_crank_position(bm):
    # low on the intake side of the block (ES-7)
    cyl(bm, (-0.19, BLOCK_FRONT_Y - 0.015, 0.33), 0.011, 0.04, axis="Y", segments=12)
    _connector(bm, (-0.19, BLOCK_FRONT_Y - 0.045, 0.33))


# -------------------------------------------------------------------- exhaust
def sensor_af_b1s1(bm):
    # air-fuel ratio sensor in the exhaust manifold collector, before the converter
    cyl(bm, (-0.13, -1.04, 0.635), 0.012, 0.07, axis="Z", rot=(30, 0, 0), segments=12)
    _connector(bm, (-0.13, -1.015, 0.68))


def sensor_o2_b1s2(bm):
    # heated oxygen sensor in the front pipe after the converter, under the floor
    cyl(bm, (-0.12, -0.89, 0.25), 0.011, 0.06, axis="Z", segments=12)
    cyl(bm, (-0.12, -0.89, 0.232), 0.014, 0.01, axis="Z", segments=6)     # hex
    _connector(bm, (-0.12, -0.87, 0.29))


def egr_cooler(bm):
    # small water-cooled EGR cooler behind the block, fed from the exhaust side
    # ends at x 0.0, short of the transaxle's bell flange
    cyl(bm, (-0.06, -1.095, 0.52), 0.028, 0.12, axis="X", segments=20)
    tube(bm, [(-0.008, -1.095, 0.54), (-0.004, -1.10, 0.64), (0.0, -1.10, 0.70)], 0.012, segments=12)


def egr_valve(bm):
    # step-motor EGR valve at the back of the engine near the cowl
    box(bm, (0.0, -1.10, 0.73), (0.07, 0.06, 0.06), bevel=0.008)
    cyl(bm, (0.0, -1.10, 0.785), 0.03, 0.05, axis="Z", segments=16)        # motor
    _connector(bm, (0.035, -1.10, 0.79), rot=(0, 0, 90))


def egr_pipe(bm):
    # EGR valve -> over the transaxle end of the head -> intake plenum
    tube(bm, [(0.02, -1.13, 0.75), (0.02, -1.25, 0.80), (0.02, -1.40, 0.77),
              (0.01, -1.50, 0.63), (0.0, -1.565, 0.55)], 0.011, segments=10)


# ----------------------------------------------------------------------- evap
def evap_canister(bm):
    # charcoal canister beside the fuel tank (left side), under the floor
    box(bm, (0.225, 0.18, 0.28), (0.10, 0.22, 0.11), bevel=0.015)   # clear of the tank (x <= 0.17)


def evap_lines(bm):
    # purge line: canister -> under the floor -> up the right of the engine -> purge VSV
    tube(bm, [(0.18, 0.06, 0.26), (0.10, -0.05, 0.21), (0.10, -0.85, 0.21), (0.05, -0.92, 0.27),
              (-0.30, -0.92, 0.27), (-0.47, -0.98, 0.32), (-0.48, -1.10, 0.60),
              (-0.48, -1.40, 0.68), (-0.42, -1.56, 0.60), (-0.41, -1.625, 0.565)],
         0.006, segments=8)


# ------------------------------------------------------------------ control
# Locations from the 2013 Prius c (NHP10) wiring diagram index (portal-diagnostov.com): engine ECU
# "center rear of engine compartment"; stop light switch "above brake pedal, on bracket";
# accelerator pedal sensor "on accelerator pedal assembly". The Aqua is right-hand drive, so the
# pedals are in the right-hand (-X) footwell. Thermostat: 1NZ-FXE repair manual, in the water inlet
# with the jiggle valve up, reached from below (engine under cover).
DRIVER_X = -0.37


def ecm(bm):
    # flat cast case on the bulkhead behind the engine, between the EGR valve and the inverter
    box(bm, (0.16, -0.965, 0.82), (0.17, 0.035, 0.13), bevel=0.006)
    for dz in (-0.04, -0.02, 0.0, 0.02, 0.04):
        box(bm, (0.16, -0.986, 0.82 + dz), (0.15, 0.006, 0.006))            # cooling fins
    box(bm, (0.105, -0.99, 0.80), (0.045, 0.02, 0.06), bevel=0.004)          # connectors
    box(bm, (0.20, -0.99, 0.80), (0.045, 0.02, 0.06), bevel=0.004)
    box(bm, (0.16, -0.96, 0.895), (0.12, 0.02, 0.02))                         # bracket


def accelerator_pedal(bm):
    # hanging pedal; the pedal position sensor (two Hall sensors) is in the housing at the pivot
    x = DRIVER_X - 0.14
    box(bm, (x, -0.925, 0.66), (0.07, 0.03, 0.09), bevel=0.008)             # sensor housing
    cyl(bm, (x, -0.905, 0.66), 0.024, 0.08, axis="X", segments=20)          # pivot
    tube(bm, [(x, -0.91, 0.645), (x, -0.88, 0.54), (x, -0.83, 0.42)], 0.008, segments=10)   # arm
    box(bm, (x, -0.825, 0.39), (0.06, 0.012, 0.11), bevel=0.004, rot=(-20, 0, 0))          # pad
    _connector(bm, (x + 0.045, -0.935, 0.68), rot=(0, 0, 90))


def stop_light_switch(bm):
    # switch on the pedal bracket, pressed by the brake pedal arm; the pedal is drawn with it
    x = DRIVER_X + 0.02
    box(bm, (x, -0.915, 0.70), (0.05, 0.06, 0.10), bevel=0.005)             # bracket
    cyl(bm, (x, -0.89, 0.67), 0.012, 0.07, axis="X", segments=12)           # pivot
    tube(bm, [(x, -0.89, 0.67), (x, -0.85, 0.55), (x, -0.80, 0.44), (x, -0.78, 0.42)], 0.009, segments=10)
    box(bm, (x, -0.775, 0.405), (0.08, 0.014, 0.07), bevel=0.005, rot=(-15, 0, 0))         # pad
    cyl(bm, (x, -0.865, 0.715), 0.011, 0.045, axis="Y", rot=(-30, 0, 0), segments=14)       # switch
    _connector(bm, (x, -0.895, 0.735), size=(0.022, 0.02, 0.016))


def thermostat(bm):
    # water inlet housing with the thermostat, low on the front of the block at the transaxle end
    cyl(bm, (-0.02, -1.465, 0.27), 0.034, 0.04, axis="Y", segments=24)       # housing
    cyl(bm, (-0.02, -1.44, 0.27), 0.042, 0.008, axis="Y", segments=24)       # flange
    tube(bm, [(-0.02, -1.485, 0.27), (-0.01, -1.53, 0.255), (0.05, -1.68, 0.25),
              (0.10, -1.775, 0.262), (0.12, -1.83, 0.29), (0.125, -1.855, 0.315)], 0.017, segments=16)   # lower radiator hose


# ------------------------------------------------------------------ chassis
def wheel_speed_sensor(side, front):
    def build(bm):
        x = side * (0.62 if front else 0.63)
        y = (FA + 0.06) if front else (RA + 0.06)
        cyl(bm, (x, y, 0.355), 0.012, 0.05, axis="X", segments=12)
        _connector(bm, (x - side * 0.035, y, 0.37), rot=(0, 0, 90))
    return build


SENSOR = (0.95, 0.75, 0.10)       # sensors: amber
ACTUATOR = (0.20, 0.55, 0.85)     # actuators: blue
INTAKE = (0.30, 0.31, 0.33)
EGR = (0.55, 0.45, 0.40)
EVAP = (0.18, 0.40, 0.22)

# (group, name, display name, system, collection, colour, builder, roughness, metallic)
PARTS = [
    ("intake", "part_air_cleaner", "Air cleaner box", "intake", "Intake_Exhaust", INTAKE, air_cleaner, 0.7, 0.0),
    ("intake", "part_intake_air_duct", "Intake air duct", "intake", "Intake_Exhaust", (0.12, 0.12, 0.13), intake_air_duct, 0.8, 0.0),
    ("intake", "part_sensor_maf", "Mass air flow meter (with intake air temp sensor)", "intake", "Sensors", SENSOR, sensor_maf, 0.5, 0.0),
    ("intake", "part_throttle_body", "Electronic throttle body", "intake", "Intake_Exhaust", ACTUATOR, throttle_body, 0.4, 0.5),
    ("intake", "part_intake_manifold", "Intake manifold", "intake", "Intake_Exhaust", (0.22, 0.22, 0.24), intake_manifold, 0.6, 0.0),
    ("intake", "part_intake_vacuum_hoses", "Intake vacuum hoses (PCV and purge)", "intake", "Intake_Exhaust", (0.08, 0.08, 0.08), intake_vacuum_hoses, 0.8, 0.0),
    ("intake", "part_evap_purge_vsv", "EVAP purge valve (VSV)", "evap", "Intake_Exhaust", ACTUATOR, evap_purge_vsv, 0.5, 0.0),
]
for i in range(4):
    PARTS.append(("engine", f"part_ignition_coil_{i + 1}", f"Ignition coil #{i + 1}", "ignition", "Electrical",
                  ACTUATOR, ignition_coil(i), 0.5, 0.0))
for i in range(4):
    PARTS.append(("engine", f"part_injector_{i + 1}", f"Fuel injector #{i + 1}", "fuel", "Powertrain",
                  ACTUATOR, injector(i), 0.5, 0.2))
PARTS += [
    ("engine", "part_vvt_ocv", "VVT oil control valve", "engine", "Powertrain", ACTUATOR, vvt_ocv, 0.5, 0.2),
    ("engine", "part_sensor_cam_position", "Camshaft position sensor", "engine", "Sensors", SENSOR, sensor_cam_position, 0.5, 0.0),
    ("engine", "part_sensor_crank_position", "Crankshaft position sensor", "engine", "Sensors", SENSOR, sensor_crank_position, 0.5, 0.0),
    ("engine", "part_sensor_ect", "Engine coolant temperature sensor", "cooling", "Sensors", SENSOR, sensor_ect, 0.5, 0.0),
    ("engine", "part_sensor_knock", "Knock sensor", "engine", "Sensors", SENSOR, sensor_knock, 0.5, 0.0),
    ("exhaust", "part_sensor_af_b1s1", "Air-fuel ratio sensor (bank 1 sensor 1)", "exhaust", "Sensors", SENSOR, sensor_af_b1s1, 0.5, 0.0),
    ("exhaust", "part_sensor_o2_b1s2", "Heated oxygen sensor (bank 1 sensor 2)", "exhaust", "Sensors", SENSOR, sensor_o2_b1s2, 0.5, 0.0),
    ("exhaust", "part_egr_valve", "EGR valve", "egr", "Intake_Exhaust", ACTUATOR, egr_valve, 0.5, 0.3),
    ("exhaust", "part_egr_cooler", "EGR cooler", "egr", "Intake_Exhaust", EGR, egr_cooler, 0.5, 0.6),
    ("exhaust", "part_egr_pipe", "EGR pipe", "egr", "Intake_Exhaust", EGR, egr_pipe, 0.5, 0.6),
    ("evap", "part_evap_canister", "EVAP canister (with leak-check pump module)", "evap", "Intake_Exhaust", EVAP, evap_canister, 0.7, 0.0),
    ("evap", "part_evap_lines", "EVAP purge line", "evap", "Intake_Exhaust", EVAP, evap_lines, 0.7, 0.0),
]
for key, label, side, front in (("fl", "front left", 1, True), ("fr", "front right", -1, True),
                                ("rl", "rear left", 1, False), ("rr", "rear right", -1, False)):
    PARTS.append(("wheels", f"part_sensor_wheel_speed_{key}", f"Wheel speed sensor ({label})", "brakes", "Sensors",
                  SENSOR, wheel_speed_sensor(side, front), 0.5, 0.0))

PARTS += [
    ("control", "part_ecm", "Engine control module (ECM)", "engine", "Electrical", (0.40, 0.42, 0.45), ecm, 0.5, 0.6),
    ("control", "part_sensor_accel_pedal", "Accelerator pedal position sensor", "engine", "Sensors", SENSOR, accelerator_pedal, 0.5, 0.0),
    ("control", "part_stop_light_switch", "Stop light switch (on the brake pedal)", "brakes", "Sensors", SENSOR, stop_light_switch, 0.5, 0.0),
    ("control", "part_thermostat", "Thermostat (water inlet)", "cooling", "Powertrain", (0.62, 0.62, 0.60), thermostat, 0.5, 0.4),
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
        print(f"{o.name:30s} tris {xc.triangles(o):5d}  at {tuple(round(c, 3) for c in o.location)}")
