"""Write app/src/main/assets/models/dtc_map.json: which model parts each trouble code points to.

Plain Python (no Blender): python3 design/3d/scripts/dtc_map.py

For every code in obd/src/main/resources/dtc/descriptions.json this lists the parts of the x-ray
model (part IDs from parts_manifest.json) that most often cause it, ranked, with weights. The
script checks every part ID against the manifest and every code against the descriptions, scales
each list's weights to sum to 1, sorts them, and fails if a described code has no entry.

Where the rankings come from: the "trouble areas" in Toyota's repair manuals for the 1NZ-FXE
(Prius NHW20 ES section) and the third-generation hybrid system (Prius / Prius c), plus the usual
field failures reported by Toyota hybrid shops. Weights are judgement, not statistics: they say
"check this first", not "this is X % likely". Wiring and connectors are a common cause of every
circuit code; they are not modelled, so they show up as the ECU entry or under not_modelled.

INF codes: Toyota's hybrid ECUs add a 3-digit information code (INF) to many hybrid DTCs. A generic
mode 03 read does not return it (it needs Toyota's tool or, later, mode 21/22 reads). An "inf"
entry, when present, replaces the code's own list once the INF is known. Only INF codes whose
meaning was found in a Toyota repair manual or a hybrid specialist's write-up are filled in.
"""
import json
import os
import sys

REPO = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", ".."))
MANIFEST = os.path.join(REPO, "app", "src", "main", "assets", "models", "parts_manifest.json")
DESCRIPTIONS = os.path.join(REPO, "obd", "src", "main", "resources", "dtc", "descriptions.json")
OUT = os.path.join(REPO, "app", "src", "main", "assets", "models", "dtc_map.json")

# ------------------------------------------------------------------ part IDs
MAF, AF, O2 = "part_sensor_maf", "part_sensor_af_b1s1", "part_sensor_o2_b1s2"
ECT, CKP, CMP, KNOCK = "part_sensor_ect", "part_sensor_crank_position", "part_sensor_cam_position", "part_sensor_knock"
TB, IM, VAC, AIR, DUCT = ("part_throttle_body", "part_intake_manifold", "part_intake_vacuum_hoses",
                          "part_air_cleaner", "part_intake_air_duct")
ENG, OCV, ECM, THERM, WP = "part_engine", "part_vvt_ocv", "part_ecm", "part_thermostat", "part_engine_water_pump"
RAD, FAN = "part_radiator", "part_radiator_fan"
EXM, CAT, EXP = "part_exhaust_manifold", "part_catalytic_converter", "part_exhaust_pipe"
EGRV, EGRC, EGRP = "part_egr_valve", "part_egr_cooler", "part_egr_pipe"
CAN, EVL, VSV, FUEL = "part_evap_canister", "part_evap_lines", "part_evap_purge_vsv", "part_fuel_tank"
APP, STOP = "part_sensor_accel_pedal", "part_stop_light_switch"
B12 = "part_12v_battery"
INV, INVP, MG1, MG2, TAX = ("part_inverter", "part_inverter_water_pump", "part_hybrid_mg1", "part_hybrid_mg2",
                            "part_transaxle")
HVB, HVJ, HVECU, HVFAN, HVC, ACC = ("part_hv_battery", "part_hv_junction_block", "part_hv_battery_ecu",
                                    "part_hv_battery_fan", "part_hv_cable", "part_ac_compressor")
WSS = [f"part_sensor_wheel_speed_{c}" for c in ("fl", "fr", "rl", "rr")]


def coil(n):
    return f"part_ignition_coil_{n}"


def inj(n):
    return f"part_injector_{n}"


def block(n):
    return f"part_hv_battery_block_{n:02d}"


def share(ids, weight, why, group=None):
    """Split one weight evenly over a family of parts (all injectors, all blocks...). The parts share a
    group name, and the list is ranked by the group's total, so four injectors at 0.05 each still rank as
    one 0.20 cause."""
    group = group or GROUPS.get(ids[0], ids[0])
    return [(i, weight / len(ids), why, group) for i in ids]


GROUPS = {coil(1): "ignition_coils", inj(1): "injectors", block(1): "hv_battery_blocks",
          "part_sensor_wheel_speed_fl": "wheel_speed_sensors", "part_brake_fl": "brakes"}
COILS = [coil(n) for n in range(1, 5)]
INJS = [inj(n) for n in range(1, 5)]
BLOCKS = [block(n) for n in range(1, 11)]

# ------------------------------------------------------------------ helpers for code families
NM_WIRING = {"name": "Wiring and connectors of this circuit"}
NM_PLUG = lambda n: {"name": f"Spark plug, cylinder {n} (under the coil)", "near": coil(n)}  # noqa: E731


def circuit(part, why, ecm_weight=0.2, extra=()):
    """A sensor or actuator circuit code: the part itself, then the ECU (and the wiring between)."""
    return {
        "parts": [(part, 1.0 - ecm_weight, why), *extra,
                  (ECM, ecm_weight, "Engine ECU input or driver; check the wiring and connector first")],
        "not_modelled": [NM_WIRING],
    }


def entry(parts, not_modelled=(), note=None, inf=None):
    e = {"parts": parts, "not_modelled": list(not_modelled)}
    if note:
        e["note"] = note
    if inf:
        e["inf"] = inf
    return e


MISFIRE_ALL = entry(
    share(COILS, 0.28, "Weak ignition coil or worn spark plug under it")
    + share(INJS, 0.2, "Clogged or leaking injector")
    + [(ENG, 0.24, "Low compression: piston, rings or valves (check this engine's piston repair history)"),
       (VAC, 0.12, "Vacuum leak makes the mixture lean"),
       (MAF, 0.08, "Dirty air flow meter under-reads the air"),
       (FUEL, 0.05, "Low fuel pressure: pump and filter in the tank"),
       (ECT, 0.03, "Wrong coolant temperature reading upsets fuelling")],
    [{"name": "Spark plugs (under the coils)", "near": coil(1)}],
)


def misfire(n):
    return entry(
        [(coil(n), 0.4, f"Ignition coil #{n} or the spark plug under it (swap the coil to another cylinder to test)"),
         (inj(n), 0.25, f"Injector #{n} clogged or not opening"),
         (ENG, 0.25, f"Low compression in cylinder {n}: piston, rings or valves"),
         (VAC, 0.1, "Vacuum leak near this cylinder's intake runner")],
        [NM_PLUG(n)],
    )


EVAP_LEAK = entry(
    [(FUEL, 0.35, "Fuel cap or filler neck seal (the commonest leak)"),
     (EVL, 0.3, "Cracked or loose EVAP hose"),
     (CAN, 0.2, "Canister or its pump module leaking"),
     (VSV, 0.15, "Purge valve not sealing")],
    [{"name": "Fuel cap", "near": FUEL}],
)

ISOLATION = entry(
    [(ACC, 0.25, "Electric A/C compressor: the commonest insulation fault on Toyota hybrids"),
     (HVC, 0.2, "Damaged or wet high-voltage cable under the floor"),
     (INV, 0.2, "Power control unit (inverter) insulation"),
     (MG1, 0.1, "Motor-generator 1 winding insulation"),
     (MG2, 0.1, "Motor-generator 2 winding insulation"),
     (HVB, 0.1, "Hybrid battery leaking electrolyte or wet inside"),
     (HVJ, 0.05, "Junction block and relays inside the battery case")],
    note="High voltage. Isolation faults need Toyota's INF code and a megohmmeter to locate; leave them to a "
         "hybrid-trained technician.",
)

NO_START = entry(
    [(ENG, 0.25, "Engine mechanical: compression, timing chain"),
     (FUEL, 0.2, "Empty tank or failed fuel pump"),
     (CKP, 0.12, "No crankshaft position signal"),
     (CMP, 0.08, "No camshaft position signal")]
    + share(INJS, 0.12, "Injectors not firing")
    + share(COILS, 0.12, "No spark")
    + [(MG1, 0.06, "MG1 spins the engine to start it"),
       (ECM, 0.05, "Engine ECU or immobiliser")],
    [{"name": "Immobiliser and smart key system"}],
)

TPS = lambda letter: circuit(TB, f"Throttle position sensor {letter} is inside the throttle body", 0.2)  # noqa: E731
PEDAL = lambda letter: circuit(APP, f"Pedal position sensor {letter} is inside the accelerator pedal assembly", 0.15)  # noqa: E731

# ------------------------------------------------------------------ the map
CODES = {
    # VVT
    "P0010": circuit(OCV, "VVT oil control valve coil open or shorted", 0.3),
    "P0011": entry([(OCV, 0.5, "Oil control valve sticking (debris, old oil)"),
                    (ENG, 0.35, "VVT-i controller on the camshaft, timing chain, or oil level and condition"),
                    (ECM, 0.15, "Engine ECU")], [{"name": "Engine oil level and condition", "near": ENG}]),
    "P0012": entry([(OCV, 0.5, "Oil control valve sticking (debris, old oil)"),
                    (ENG, 0.35, "VVT-i controller on the camshaft, timing chain, or oil level and condition"),
                    (ECM, 0.15, "Engine ECU")], [{"name": "Engine oil level and condition", "near": ENG}]),
    "P0016": entry([(ENG, 0.5, "Timing chain stretched or jumped a tooth"),
                    (CKP, 0.2, "Crankshaft position sensor"),
                    (CMP, 0.2, "Camshaft position sensor"),
                    (OCV, 0.1, "VVT oil control valve stuck")]),
    # sensor heaters
    "P0031": circuit(AF, "Heater inside the air-fuel ratio sensor", 0.2),
    "P0032": circuit(AF, "Heater inside the air-fuel ratio sensor", 0.2),
    "P0037": circuit(O2, "Heater inside the rear oxygen sensor", 0.2),
    "P0038": circuit(O2, "Heater inside the rear oxygen sensor", 0.2),
    # air flow and intake air temperature (the IAT sensor is built into the MAF meter)
    "P0100": circuit(MAF, "Air flow meter", 0.3),
    "P0101": entry([(MAF, 0.55, "Dirty or failing air flow meter"),
                    (VAC, 0.2, "Air leaking in after the meter"),
                    (DUCT, 0.15, "Cracked or loose intake duct after the meter"),
                    (AIR, 0.1, "Clogged air filter")]),
    "P0102": circuit(MAF, "Air flow meter", 0.3),
    "P0103": circuit(MAF, "Air flow meter", 0.3),
    "P0110": circuit(MAF, "Intake air temperature sensor is built into the air flow meter", 0.2),
    "P0111": circuit(MAF, "Intake air temperature sensor is built into the air flow meter", 0.1),
    "P0112": circuit(MAF, "Intake air temperature sensor is built into the air flow meter", 0.2),
    "P0113": circuit(MAF, "Intake air temperature sensor is built into the air flow meter", 0.2),
    # coolant temperature
    "P0115": circuit(ECT, "Coolant temperature sensor", 0.25),
    "P0116": entry([(ECT, 0.6, "Coolant temperature sensor reading wrong"),
                    (THERM, 0.4, "Thermostat stuck open")]),
    "P0117": circuit(ECT, "Coolant temperature sensor shorted", 0.25),
    "P0118": circuit(ECT, "Coolant temperature sensor open", 0.25),
    # throttle position sensor A
    "P0120": TPS("A"), "P0121": TPS("A"), "P0122": TPS("A"), "P0123": TPS("A"),
    "P0125": entry([(THERM, 0.55, "Thermostat stuck open: the engine warms too slowly"),
                    (ECT, 0.35, "Coolant temperature sensor reading low"),
                    (ECM, 0.1, "Engine ECU")], [{"name": "Coolant level", "near": RAD}]),
    "P0128": entry([(THERM, 0.7, "Thermostat stuck open (the usual cause)"),
                    (ECT, 0.2, "Coolant temperature sensor reading low"),
                    (FAN, 0.1, "Cooling fan running all the time")]),
    # front sensor (on this car an air-fuel ratio sensor)
    "P0130": entry([(AF, 0.7, "Air-fuel ratio sensor"), (EXM, 0.15, "Exhaust leak before the sensor"),
                    (ECM, 0.15, "Engine ECU and wiring")], [NM_WIRING]),
    "P0133": entry([(AF, 0.75, "Air-fuel ratio sensor ageing (slow response)"),
                    (EXM, 0.15, "Exhaust leak before the sensor"), (VAC, 0.1, "Vacuum leak")]),
    "P0134": entry([(AF, 0.75, "Air-fuel ratio sensor not responding"), (ECM, 0.25, "Engine ECU and wiring")],
                   [NM_WIRING]),
    # rear oxygen sensor
    "P0136": entry([(O2, 0.7, "Rear oxygen sensor"), (EXP, 0.15, "Exhaust leak near the sensor"),
                    (ECM, 0.15, "Engine ECU and wiring")], [NM_WIRING]),
    "P0137": entry([(O2, 0.5, "Rear oxygen sensor reading low"),
                    (EXP, 0.2, "Exhaust leak lets air in near the sensor"),
                    (AF, 0.2, "Front air-fuel sensor driving the mixture lean"),
                    (ECM, 0.1, "Engine ECU and wiring")]),
    "P0138": entry([(O2, 0.7, "Rear oxygen sensor reading high"),
                    (AF, 0.2, "Front air-fuel sensor driving the mixture rich"),
                    (ECM, 0.1, "Engine ECU and wiring")]),
    "P0139": entry([(O2, 0.8, "Rear oxygen sensor ageing (slow response)"), (ECM, 0.2, "Engine ECU and wiring")]),
    # fuel trim
    "P0171": entry(
        [(VAC, 0.24, "Vacuum or PCV hose leak (unmetered air)"),
         (MAF, 0.24, "Dirty air flow meter under-reads the air"),
         *share(INJS, 0.2, "Clogged injector"),
         (AF, 0.12, "Air-fuel ratio sensor reading wrong"),
         (IM, 0.08, "Intake manifold gasket leak"),
         (FUEL, 0.05, "Low fuel pressure: pump and filter in the tank"),
         (ECT, 0.04, "Coolant temperature sensor reading wrong"),
         (EXM, 0.03, "Exhaust leak before the air-fuel sensor")],
        [{"name": "PCV valve", "near": VAC}]),
    "P0172": entry(
        [*share(INJS, 0.3, "Leaking injector"),
         (AF, 0.2, "Air-fuel ratio sensor reading wrong"),
         (MAF, 0.18, "Air flow meter over-reads the air"),
         (ECT, 0.1, "Coolant temperature sensor reading cold"),
         (FUEL, 0.08, "Fuel pressure regulator in the tank pump module"),
         (VSV, 0.07, "Purge valve stuck open (fuel vapour into the intake)"),
         (AIR, 0.07, "Clogged air filter")]),
    # throttle position sensor B
    "P0220": TPS("B"), "P0222": TPS("B"), "P0223": TPS("B"),
    # misfire
    "P0300": MISFIRE_ALL,
    "P0301": misfire(1), "P0302": misfire(2), "P0303": misfire(3), "P0304": misfire(4),
    # knock, crank, cam
    "P0325": circuit(KNOCK, "Knock sensor", 0.25),
    "P0327": circuit(KNOCK, "Knock sensor", 0.25),
    "P0328": circuit(KNOCK, "Knock sensor", 0.25),
    "P0335": circuit(CKP, "Crankshaft position sensor", 0.15,
                     extra=[(ENG, 0.15, "Signal plate on the crankshaft")]),
    "P0339": circuit(CKP, "Crankshaft position sensor or its connector (intermittent)", 0.15,
                     extra=[(ENG, 0.15, "Signal plate on the crankshaft")]),
    "P0340": circuit(CMP, "Camshaft position sensor", 0.15,
                     extra=[(ENG, 0.15, "Timing rotor on the camshaft")]),
    # ignition coils A-D = cylinders 1-4
    "P0351": circuit(coil(1), "Ignition coil #1 (with igniter)", 0.2),
    "P0352": circuit(coil(2), "Ignition coil #2 (with igniter)", 0.2),
    "P0353": circuit(coil(3), "Ignition coil #3 (with igniter)", 0.2),
    "P0354": circuit(coil(4), "Ignition coil #4 (with igniter)", 0.2),
    # EGR (not in the app's description list yet; the app shows their SAE category)
    "P0400": entry([(EGRV, 0.5, "EGR valve (step motor) sticking with carbon"),
                    (EGRP, 0.2, "EGR pipe or intake port clogged with carbon"),
                    (EGRC, 0.15, "EGR cooler clogged"),
                    (ECM, 0.15, "Engine ECU and wiring")]),
    "P0401": entry([(EGRP, 0.35, "EGR pipe or intake port clogged with carbon (common on the 1NZ-FXE)"),
                    (EGRV, 0.35, "EGR valve stuck closed"),
                    (EGRC, 0.2, "EGR cooler clogged"),
                    (IM, 0.1, "Carbon in the intake manifold EGR port")]),
    "P0403": circuit(EGRV, "EGR valve step motor circuit", 0.2),
    # catalyst
    "P0420": entry([(CAT, 0.6, "Catalytic converter worn out"),
                    (AF, 0.15, "Air-fuel ratio sensor ageing"),
                    (O2, 0.15, "Rear oxygen sensor ageing"),
                    (EXM, 0.1, "Exhaust leak before the converter")],
                   note="Oil burning or misfires kill the converter; fix those first."),
    # EVAP (the leak-check pump, vent valve and pressure sensor are one module on the canister)
    "P043E": entry([(CAN, 0.9, "Reference orifice in the canister pump module blocked"),
                    (EVL, 0.1, "Blocked vent hose")]),
    "P043F": entry([(CAN, 0.9, "Reference orifice in the canister pump module"),
                    (EVL, 0.1, "EVAP hose off or split")]),
    "P0440": entry([(CAN, 0.4, "Canister or its pump module"),
                    (EVL, 0.25, "EVAP hose leak"),
                    (VSV, 0.2, "Purge valve"),
                    (FUEL, 0.15, "Fuel cap or filler neck")], [{"name": "Fuel cap", "near": FUEL}]),
    "P0441": entry([(VSV, 0.5, "Purge valve stuck or blocked"),
                    (EVL, 0.3, "Purge hose blocked, kinked or off"),
                    (CAN, 0.2, "Canister")]),
    "P0442": EVAP_LEAK,
    "P0443": circuit(VSV, "Purge valve (VSV) coil open or shorted", 0.2),
    "P0444": circuit(VSV, "Purge valve (VSV) coil open", 0.2),
    "P0445": circuit(VSV, "Purge valve (VSV) coil shorted", 0.2),
    "P0446": entry([(CAN, 0.85, "Vent valve in the canister pump module"), (EVL, 0.15, "Vent hose blocked")]),
    "P0450": circuit(CAN, "Pressure sensor in the canister pump module", 0.15),
    "P0451": circuit(CAN, "Pressure sensor in the canister pump module", 0.15),
    "P0452": circuit(CAN, "Pressure sensor in the canister pump module", 0.15),
    "P0453": circuit(CAN, "Pressure sensor in the canister pump module", 0.15),
    "P0454": circuit(CAN, "Pressure sensor in the canister pump module (intermittent)", 0.15),
    "P0455": EVAP_LEAK,
    "P0456": EVAP_LEAK,
    # speed, brake switch, idle
    "P0500": entry([*share(WSS, 0.8, "Wheel speed sensor (the vehicle speed comes from these)"),
                    (ECM, 0.2, "Engine ECU and the speed signal wiring")],
                   [{"name": "Skid control (ABS) ECU and combination meter"}]),
    "P0504": circuit(STOP, "Stop light switch out of adjustment or failing", 0.15),
    "P0505": entry([(TB, 0.7, "Carbon in the electronic throttle body (it controls idle air)"),
                    (VAC, 0.2, "Vacuum leak"),
                    (ECM, 0.1, "Engine ECU")]),
    "P0571": circuit(STOP, "Stop light switch", 0.15),
    # 12 V system voltage (the DC/DC converter in the power control unit charges the 12 V battery)
    "P0560": entry([(B12, 0.5, "12 V battery weak or its terminals loose"),
                    (INV, 0.35, "DC/DC converter in the power control unit"),
                    (ECM, 0.15, "Engine ECU power supply")]),
    "P0562": entry([(B12, 0.5, "12 V battery weak or discharged"),
                    (INV, 0.35, "DC/DC converter not charging"),
                    (ECM, 0.15, "Engine ECU power supply")]),
    "P0563": entry([(INV, 0.6, "DC/DC converter over-charging"),
                    (B12, 0.25, "12 V battery"),
                    (ECM, 0.15, "Engine ECU power supply")]),
    # ECU
    "P0604": entry([(ECM, 1.0, "Engine ECU internal fault")]),
    "P0606": entry([(ECM, 1.0, "Engine ECU internal fault")]),
    "P0607": entry([(ECM, 1.0, "Engine ECU internal fault")]),
    "P0630": entry([(ECM, 1.0, "VIN not written to the engine ECU (after a replacement)")]),
    "P0657": entry([(ECM, 0.7, "Engine ECU actuator power supply (ETCS)"),
                    (TB, 0.3, "Throttle motor on that supply")], [{"name": "ETCS fuse"}]),
    # hybrid: DC/DC converter, control, resolvers, phase currents
    "P0A08": entry([(INV, 0.8, "DC/DC converter in the power control unit"), (B12, 0.2, "12 V battery")]),
    "P0A09": entry([(INV, 0.8, "DC/DC converter in the power control unit"), (B12, 0.2, "12 V battery")]),
    "P0A0F": NO_START,
    "P0A1A": entry([(INV, 1.0, "MG1 control (MG ECU) inside the power control unit")]),
    "P0A1B": entry([(INV, 1.0, "MG2 control (MG ECU) inside the power control unit")]),
    "P0A3F": entry([(MG2, 0.7, "MG2 resolver (position sensor) inside the transaxle"),
                    (TAX, 0.15, "Resolver connector on the transaxle"),
                    (INV, 0.15, "Power control unit")]),
    "P0A4B": entry([(MG1, 0.7, "MG1 resolver (position sensor) inside the transaxle"),
                    (TAX, 0.15, "Resolver connector on the transaxle"),
                    (INV, 0.15, "Power control unit")]),
    "P0A51": entry([(INV, 0.85, "MG2 current sensor in the power control unit"), (MG2, 0.15, "MG2")]),
    "P0A60": entry([(INV, 0.6, "Inverter phase output"), (MG2, 0.25, "MG2 winding"),
                    (TAX, 0.15, "Three-phase cable and terminals on the transaxle")]),
    "P0A63": entry([(INV, 0.6, "Inverter phase output"), (MG2, 0.25, "MG2 winding"),
                    (TAX, 0.15, "Three-phase cable and terminals on the transaxle")]),
    "P0A72": entry([(INV, 0.6, "Inverter phase output"), (MG1, 0.25, "MG1 winding"),
                    (TAX, 0.15, "Three-phase cable and terminals on the transaxle")]),
    "P0A75": entry([(INV, 0.6, "Inverter phase output"), (MG1, 0.25, "MG1 winding"),
                    (TAX, 0.15, "Three-phase cable and terminals on the transaxle")]),
    "P0A78": entry([(INV, 0.55, "MG2 inverter in the power control unit"),
                    (INVP, 0.2, "Inverter coolant pump (overheating inverter)"),
                    (MG2, 0.15, "MG2"),
                    (RAD, 0.1, "Inverter coolant low or radiator blocked")],
                   [{"name": "Inverter coolant reservoir", "near": RAD}],
                   note="Toyota adds INF codes to this DTC; check the inverter cooling first."),
    "P0A7A": entry([(INV, 0.6, "MG1 inverter in the power control unit"),
                    (INVP, 0.2, "Inverter coolant pump (overheating inverter)"),
                    (MG1, 0.1, "MG1"),
                    (RAD, 0.1, "Inverter coolant low or radiator blocked")]),
    # hybrid battery
    "P0A7F": entry([*share(BLOCKS, 0.7, "Weak battery block"),
                    (HVB, 0.2, "Hybrid battery pack"),
                    (HVFAN, 0.1, "Cooling blower or its intake blocked (heat ages the pack)")]),
    "P0A80": entry([*share(BLOCKS, 0.75, "Weak battery block (the battery ECU compares block voltages)"),
                    (HVB, 0.1, "Hybrid battery pack"),
                    (HVFAN, 0.1, "Cooling blower or its intake blocked"),
                    (HVECU, 0.05, "Battery ECU voltage sensing")],
                   note="Toyota repair manuals pair this with INF 123 and name the weak block in Techstream data."),
    "P0A90": entry([(MG2, 0.45, "MG2"), (TAX, 0.3, "Hybrid transaxle"), (INV, 0.25, "Power control unit")]),
    "P0A92": entry([(MG1, 0.45, "MG1"), (TAX, 0.3, "Hybrid transaxle"), (INV, 0.25, "Power control unit")]),
    "P0A93": entry(
        [(INVP, 0.55, "Inverter coolant pump failed or slow"),
         (RAD, 0.2, "Inverter coolant low, air in the circuit, or radiator blocked"),
         (FAN, 0.15, "Radiator cooling fan"),
         (INV, 0.1, "Power control unit temperature sensing")],
        [{"name": "Inverter coolant reservoir", "near": RAD}],
        inf={
            "346": {"text": "Inverter cooling: water pump system malfunction",
                    "source": "Toyota repair manual, DTC P0A93/346",
                    "parts": [(INVP, 0.75, "Inverter coolant pump or its wiring"),
                              (RAD, 0.15, "Coolant low or air in the inverter circuit"),
                              (INV, 0.1, "Power control unit")],
                    "not_modelled": [{"name": "Inverter coolant reservoir", "near": RAD}]},
            "347": {"text": "Inverter cooling: electric cooling fan system malfunction",
                    "source": "Toyota repair manual, DTC P0A93/347",
                    "parts": [(FAN, 0.75, "Radiator cooling fan or its relay"),
                              (RAD, 0.25, "Radiator blocked (air flow)")],
                    "not_modelled": [{"name": "Cooling fan relay"}]},
        }),
    "P0A94": entry([(INV, 0.85, "DC/DC converter in the power control unit"), (B12, 0.15, "12 V battery")]),
    "P0A9B": entry([(HVB, 0.55, "Temperature sensors on the battery blocks"),
                    (HVECU, 0.45, "Battery ECU")]),
    "P0AA1": entry([(HVJ, 0.85, "Positive system main relay welded"), (INV, 0.15, "Precharge and capacitor")]),
    "P0AA4": entry([(HVJ, 0.85, "Negative system main relay welded"), (INV, 0.15, "Precharge and capacitor")]),
    "P0AA6": ISOLATION,
    "P0ABF": entry([(HVJ, 0.7, "Battery current sensor in the junction block"), (HVECU, 0.3, "Battery ECU")]),
    "P0AC0": entry([(HVJ, 0.7, "Battery current sensor in the junction block"), (HVECU, 0.3, "Battery ECU")]),
    "P0AFA": entry([*share(BLOCKS, 0.6, "Weak or discharged battery block"),
                    (HVJ, 0.15, "Relay or connection in the junction block"),
                    (HVECU, 0.15, "Battery ECU voltage sensing"),
                    (HVB, 0.1, "Hybrid battery pack")]),
    # electronic throttle
    "P2102": circuit(TB, "Throttle motor in the throttle body", 0.15),
    "P2103": circuit(TB, "Throttle motor in the throttle body", 0.15),
    "P2111": entry([(TB, 0.9, "Throttle valve sticking (carbon or ice)"), (ECM, 0.1, "Engine ECU")]),
    "P2112": entry([(TB, 0.9, "Throttle valve sticking (carbon or ice)"), (ECM, 0.1, "Engine ECU")]),
    "P2118": circuit(TB, "Throttle motor in the throttle body", 0.15),
    "P2119": entry([(TB, 0.9, "Throttle body (valve or return spring)"), (ECM, 0.1, "Engine ECU")]),
    # accelerator pedal sensors D and E
    "P2120": PEDAL("D"), "P2122": PEDAL("D"), "P2123": PEDAL("D"),
    "P2125": PEDAL("E"), "P2127": PEDAL("E"), "P2128": PEDAL("E"),
    "P2135": circuit(TB, "The two throttle position sensors in the throttle body disagree", 0.15),
    "P2138": circuit(APP, "The two pedal position sensors in the pedal assembly disagree", 0.15),
    # air-fuel ratio sensor
    "P2195": entry([(AF, 0.45, "Air-fuel ratio sensor stuck"),
                    (VAC, 0.2, "Vacuum leak (real lean condition)"),
                    (MAF, 0.15, "Air flow meter under-reads"),
                    *share(INJS, 0.1, "Clogged injector"),
                    (EXM, 0.1, "Exhaust leak before the sensor")]),
    "P2196": entry([(AF, 0.45, "Air-fuel ratio sensor stuck"),
                    *share(INJS, 0.2, "Leaking injector (real rich condition)"),
                    (MAF, 0.15, "Air flow meter over-reads"),
                    (VSV, 0.1, "Purge valve stuck open"),
                    (ECT, 0.1, "Coolant temperature sensor reading cold")]),
    "P2237": circuit(AF, "Air-fuel ratio sensor", 0.2),
    "P2238": circuit(AF, "Air-fuel ratio sensor", 0.2),
    "P2239": circuit(AF, "Air-fuel ratio sensor", 0.2),
    "P2252": circuit(AF, "Air-fuel ratio sensor", 0.2),
    "P2253": circuit(AF, "Air-fuel ratio sensor", 0.2),
    # leak-check module
    "P2401": circuit(CAN, "Leak detection pump in the canister pump module", 0.1),
    "P2402": circuit(CAN, "Leak detection pump in the canister pump module", 0.1),
    "P2419": circuit(CAN, "Vent (switching) valve in the canister pump module", 0.1),
    "P2420": circuit(CAN, "Vent (switching) valve in the canister pump module", 0.1),
    # electric engine water pump
    "P2601": entry([(WP, 0.85, "Electric engine water pump (motor or its controller)"),
                    (ECM, 0.15, "Engine ECU and the pump wiring")],
                   [{"name": "Coolant level", "near": RAD}]),
    # Toyota hybrid P3xxx
    "P3000": entry(
        [*share(BLOCKS, 0.5, "Weak battery block"),
         (HVECU, 0.2, "Battery ECU"),
         (HVB, 0.1, "Hybrid battery pack"),
         (HVJ, 0.1, "Junction block and relays"),
         (HVFAN, 0.1, "Cooling blower")],
        note="Read the INF code with Toyota's tool; it decides which branch applies.",
        inf={
            "123": {"text": "Battery ECU reports an HV battery malfunction (block voltage deviation)",
                    "source": "Toyota repair manual via hybrid specialists (go-parts, hybridbatteryservice)",
                    "parts": [*share(BLOCKS, 0.7, "Weak battery block"),
                              (HVECU, 0.2, "Battery ECU"),
                              (HVB, 0.1, "Hybrid battery pack")]},
            "388": {"text": "State of charge fell too low (discharge inhibition): ran out of fuel, left in N, "
                            "or another hybrid fault",
                    "source": "Toyota repair manual via hybrid specialists (go-parts, hybridbatteryservice)",
                    "parts": [(FUEL, 0.3, "Ran out of fuel"),
                              *share(BLOCKS, 0.3, "Weak battery block"),
                              (INV, 0.2, "Another hybrid fault stopped charging"),
                              (ENG, 0.1, "Engine not running to charge"),
                              (HVB, 0.1, "Hybrid battery pack")],
                    "note": "Fix the other stored codes first."},
            "389": {"text": "HV battery voltage dropped (excessive discharge)",
                    "source": "Toyota repair manual via hybrid specialists (go-parts, hybridbatteryservice)",
                    "parts": [*share(BLOCKS, 0.5, "Weak battery block"),
                              (INV, 0.2, "Another hybrid fault stopped charging"),
                              (HVJ, 0.1, "Junction block and relays"),
                              (HVECU, 0.1, "Battery ECU"),
                              (HVB, 0.1, "Hybrid battery pack")],
                    "note": "Fix the other stored codes first."},
        }),
    "P3004": entry([(HVC, 0.6, "High-voltage cable or its connectors"),
                    (HVJ, 0.2, "Junction block"),
                    (INV, 0.2, "Power control unit connector")]),
    "P3006": entry([*share(BLOCKS, 0.7, "Blocks out of balance (state of charge uneven)"),
                    (HVECU, 0.15, "Battery ECU"),
                    (HVFAN, 0.15, "Cooling blower (uneven temperatures)")]),
    "P3009": ISOLATION,
    "P3030": entry([(HVECU, 0.6, "Battery ECU voltage sensing wires"),
                    (HVB, 0.25, "Voltage sensing harness on the blocks"),
                    (HVJ, 0.15, "Junction block")]),
    "P3120": entry([(TAX, 0.5, "Hybrid transaxle"), (MG1, 0.2, "MG1"), (MG2, 0.2, "MG2"),
                    (INV, 0.1, "Power control unit")]),
    "P3125": entry([(INV, 0.85, "Converter and inverter assembly"),
                    (INVP, 0.15, "Inverter coolant pump (overheating)")]),
    "P3190": entry([(ENG, 0.2, "Engine mechanical: compression, valve timing"),
                    (AIR, 0.15, "Clogged air filter"),
                    (MAF, 0.15, "Air flow meter under-reads"),
                    (TB, 0.15, "Dirty throttle body"),
                    *share(INJS, 0.15, "Clogged injector"),
                    (FUEL, 0.1, "Low fuel pressure or poor fuel"),
                    (CAT, 0.1, "Blocked catalytic converter")]),
    "P3191": NO_START,
    "P3193": entry([(FUEL, 1.0, "Ran out of fuel, or the fuel pump or gauge sender failed")],
                   note="Refuel at least a few litres before clearing."),
}

# weak block codes: P3011-P3020 = blocks 1-10. The Aqua pack has 10 blocks, so P3021-P3024 should not appear.
for n in range(1, 11):
    CODES[f"P30{10 + n}"] = entry(
        [(block(n), 0.8, f"Block {n} weak (high internal resistance or low capacity)"),
         (HVECU, 0.1, "Battery ECU voltage sensing for this block"),
         (HVB, 0.1, "Bus bar or sensing wire on this block")],
        note=f"Block {n} counts from the module where the negative cable attaches; in the model that is the "
             "right-hand end of the pack (not confirmed on this car).")
for n in range(11, 15):
    CODES[f"P30{10 + n}"] = entry(
        [(HVECU, 0.6, "Battery ECU (the Aqua pack has only 10 blocks)"), (HVB, 0.4, "Hybrid battery pack")],
        note=f"Block {n} does not exist on the Aqua's 10-block pack. Suspect the battery ECU or a wrong code read.")

# For codes without an entry, the app can fall back to the longest matching prefix.
FALLBACKS = {
    "P030": MISFIRE_ALL["parts"],
    "P01": [(MAF, 0.25, "Air metering"), (AF, 0.2, "Mixture sensing"), (O2, 0.1, "Mixture sensing"),
            (ECT, 0.15, "Coolant temperature"), (TB, 0.15, "Throttle position"), (ECM, 0.15, "Engine ECU")],
    "P02": [*share(INJS, 0.6, "Injector circuit"), (TB, 0.2, "Throttle position"), (ECM, 0.2, "Engine ECU")],
    "P03": [*share(COILS, 0.5, "Ignition"), (CKP, 0.15, "Crankshaft position"), (CMP, 0.15, "Camshaft position"),
            (KNOCK, 0.1, "Knock sensing"), (ECM, 0.1, "Engine ECU")],
    "P04": [(CAN, 0.25, "EVAP"), (VSV, 0.15, "EVAP purge"), (EVL, 0.1, "EVAP lines"), (EGRV, 0.2, "EGR"),
            (EGRC, 0.05, "EGR cooler"), (EGRP, 0.05, "EGR pipe"), (CAT, 0.2, "Catalyst")],
    "P05": [(ECM, 0.4, "Engine ECU"), (B12, 0.3, "12 V supply"), (TB, 0.3, "Idle control")],
    "P06": [(ECM, 1.0, "Engine ECU")],
    "P0A": [(INV, 0.3, "Power control unit"), (HVB, 0.25, "Hybrid battery"), (MG1, 0.1, "MG1"),
            (MG2, 0.1, "MG2"), (TAX, 0.1, "Transaxle"), (HVJ, 0.1, "Junction block"), (HVECU, 0.05, "Battery ECU")],
    "P0B": [(HVB, 0.4, "Hybrid battery"), (HVECU, 0.3, "Battery ECU"), (HVJ, 0.3, "Junction block")],
    "P07": [(TAX, 0.7, "Transaxle"), (INV, 0.3, "Power control unit")],
    "P08": [(TAX, 0.7, "Transaxle"), (INV, 0.3, "Power control unit")],
    "P09": [(TAX, 0.7, "Transaxle"), (INV, 0.3, "Power control unit")],
    "P20": [(ECM, 0.4, "Engine ECU"), (AF, 0.2, "Mixture sensing"), (EGRV, 0.2, "EGR"), (TB, 0.2, "Throttle")],
    "P21": [(TB, 0.6, "Electronic throttle"), (APP, 0.3, "Accelerator pedal sensor"), (ECM, 0.1, "Engine ECU")],
    "P22": [(AF, 0.5, "Air-fuel ratio sensor"), (MAF, 0.2, "Air metering"), (ECM, 0.3, "Engine ECU")],
    "P24": [(CAN, 0.6, "EVAP canister pump module"), (EGRV, 0.3, "EGR"), (ECM, 0.1, "Engine ECU")],
    "P26": [(ECM, 0.6, "Engine ECU"), (WP, 0.4, "Electric water pump")],
    "P3": [(INV, 0.3, "Power control unit"), (HVB, 0.25, "Hybrid battery"), (TAX, 0.15, "Transaxle"),
           (HVJ, 0.1, "Junction block"), (HVECU, 0.1, "Battery ECU"), (ENG, 0.1, "Engine")],
    "C": [*share(WSS, 0.6, "Wheel speed sensor"), (STOP, 0.2, "Stop light switch"),
          *share([f"part_brake_{c}" for c in ("fl", "fr", "rl", "rr")], 0.2, "Brake")],
    "U": [(ECM, 1.0, "Lost communication: check the ECU, its connectors and the CAN wiring")],
}


# ------------------------------------------------------------------ build and check
def normalise(parts, valid, where):
    merged = {}
    for item in parts:
        pid, w, why = item[:3]
        group = item[3] if len(item) > 3 else None
        if pid not in valid:
            raise SystemExit(f"{where}: unknown part {pid}")
        if w <= 0:
            raise SystemExit(f"{where}: weight {w} for {pid}")
        if pid in merged:
            raise SystemExit(f"{where}: {pid} listed twice")
        merged[pid] = (w, why, group)
    total = sum(w for w, _, _ in merged.values())
    group_w = {}
    for pid, (w, _, g) in merged.items():
        group_w[g or pid] = group_w.get(g or pid, 0) + w
    out = []
    for pid, (w, why, g) in merged.items():
        e = {"part_id": pid, "weight": round(w / total, 4), "why": why}
        if g:
            e["group"] = g
        out.append(e)
    out.sort(key=lambda e: (-group_w[e.get("group") or e["part_id"]], e.get("group") or "", e["part_id"]))
    return out


def check_near(items, valid, where):
    for nm in items:
        if "near" in nm and nm["near"] not in valid:
            raise SystemExit(f"{where}: not_modelled near unknown part {nm['near']}")
    return items


def main():
    manifest = json.load(open(MANIFEST, encoding="utf-8"))
    valid = {p["part_id"] for p in manifest["parts"]}
    described = [c["code"] for c in json.load(open(DESCRIPTIONS, encoding="utf-8"))["codes"]]

    missing = [c for c in described if c not in CODES]
    extra = [c for c in CODES if c not in described]
    if missing:
        raise SystemExit(f"described codes without an entry: {missing}")
    if extra:
        print(f"note: entries for codes with no description: {extra}", file=sys.stderr)

    codes = {}
    for code in sorted(CODES):
        e = CODES[code]
        out = {"parts": normalise(e["parts"], valid, code),
               "not_modelled": check_near(e["not_modelled"], valid, code)}
        if "note" in e:
            out["note"] = e["note"]
        if "inf" in e:
            out["inf"] = {}
            for k, v in sorted(e["inf"].items()):
                assert len(k) == 3 and k.isdigit(), (code, k)
                iv = {"text": v["text"], "source": v["source"],
                      "parts": normalise(v["parts"], valid, f"{code}/{k}"),
                      "not_modelled": check_near(v.get("not_modelled", []), valid, f"{code}/{k}")}
                if "note" in v:
                    iv["note"] = v["note"]
                out["inf"][k] = iv
        codes[code] = out

    fallbacks = [{"prefix": p, "parts": normalise(parts, valid, f"fallback {p}")}
                 for p, parts in sorted(FALLBACKS.items(), key=lambda kv: (-len(kv[0]), kv[0]))]

    doc = {
        "format_version": 1,
        "vehicle": manifest["vehicle"],
        "model": "aqua_xray.glb",
        "manifest": "parts_manifest.json",
        "about": {
            "group": "Parts that share one cause (all injectors, all battery blocks) carry the same group name; "
                     "the list is ranked by the group's total weight. Highlight the group as one.",
            "parts": "Ranked most likely first. 'weight' is relative within one list and sums to 1; it is a "
                     "judgement of where to look first (Toyota repair manual trouble areas plus common field "
                     "failures), not a measured probability.",
            "why": "One line on how this part causes the code, for the part's label.",
            "not_modelled": "Causes with no part in the model. 'near' names a part to point the camera at.",
            "inf": "Toyota hybrid information codes (3 digits) that a generic mode 03 read does not return. When "
                   "the INF is known, its list replaces the code's own list. Only INF codes with a found meaning "
                   "are filled in; others fall back to the code's list.",
            "fallbacks": "For a code with no entry, use the longest matching prefix. No match: highlight nothing.",
            "position_confidence": "All part positions are approximate (see parts_manifest.json).",
        },
        "codes": codes,
        "fallbacks": fallbacks,
    }
    with open(OUT, "w", encoding="utf-8") as f:
        json.dump(doc, f, indent=1, ensure_ascii=False)
        f.write("\n")
    used = {p["part_id"] for c in codes.values() for p in c["parts"]}
    print(f"{len(codes)} codes ({len(described)} described), "
          f"{sum(len(c.get('inf', {})) for c in codes.values())} INF entries, {len(fallbacks)} fallbacks")
    print(f"parts used: {len(used)} of {len(valid)}; never used: {sorted(valid - used)}")
    print(f"-> {OUT} ({os.path.getsize(OUT) / 1e3:.1f} kB)")


if __name__ == "__main__":
    main()
