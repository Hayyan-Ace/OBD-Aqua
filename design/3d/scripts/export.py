"""Stage 4: export the x-ray model as GLB and write the parts manifest (run inside Blender).

Writes, relative to the repository root:
    app/src/main/assets/models/aqua_xray.glb
    app/src/main/assets/models/parts_manifest.json

Every object whose name starts with `part_` is exported, except those in Scene_Helpers. The
export is glTF +Y up (Blender's -Y front becomes glTF +Z), modifiers applied, custom properties
as glTF extras (part_id, display_name, system), no cameras, lights, animation or compression.
Draco and meshopt stay off until the app's SceneView/Filament version is chosen and confirmed to
decode them (there is no 3D dependency in the app yet).

Coordinates in the manifest are in the glTF frame: metres, +Y up, +Z towards the FRONT of the car,
+X towards the car's LEFT side. Left and right in the location texts are as seen from the
driver's seat (the Aqua is right-hand drive, so the driver sits on the right).
"""
import json
import os
import re

import bpy

REPO = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", ".."))
OUT_DIR = os.path.join(REPO, "app", "src", "main", "assets", "models")
GLB = os.path.join(OUT_DIR, "aqua_xray.glb")
MANIFEST = os.path.join(OUT_DIR, "parts_manifest.json")
EXCLUDE_COLLECTIONS = {"Scene_Helpers"}

SIDES = {"left": "left", "right": "right"}
CORNERS = {"fl": "front left", "fr": "front right", "rl": "rear left", "rr": "rear right"}

LOCATIONS = {
    # body
    "part_body_shell": "Outer body: the whole painted shell of the car.",
    "part_body_glass_windshield": "Windshield, between the A-pillars at the front of the cabin.",
    "part_body_glass_rear": "Back door glass, under the roof spoiler at the rear.",
    "part_body_glass_side_right": "Side windows on the right: front door, rear door and fixed quarter glass.",
    "part_body_glass_side_left": "Side windows on the left: front door, rear door and fixed quarter glass.",
    "part_body_grille_upper": "Slim upper grille across the nose, under the Toyota emblem.",
    "part_body_grille_lower": "Large lower grille in the front bumper.",
    "part_body_fuel_lid": "Fuel filler lid on the left rear quarter panel, above the rear wheel.",
    "part_body_spoiler": "Roof spoiler over the back door glass.",
    "part_body_antenna": "Roof antenna at the rear of the roof.",
    "part_body_door_handles": "Outside door handles on all four doors.",
    "part_body_emblem_front": "Toyota emblem on the nose, above the upper grille.",
    "part_body_emblem_rear": "Toyota emblem in the middle of the back door.",
    "part_body_badge_aqua": "AQUA lettering on the back door, left of the emblem.",
    "part_body_badge_hsd": "HYBRID SYNERGY DRIVE plate on the back door, right of the emblem.",
    # hybrid system
    "part_transaxle": "Hybrid transaxle (P510) on the left of the engine bay, bolted to the engine; MG1 and "
                      "MG2 are inside, on the engine's axis.",
    "part_hybrid_mg1": "Inside the hybrid transaxle, next to the engine (left of the engine bay).",
    "part_hybrid_mg2": "Inside the hybrid transaxle, at its outer (left) end.",
    "part_inverter": "Power control unit (inverter, boost converter, DC-DC converter) on top of the "
                     "transaxle, left of the engine bay; HYBRID SYNERGY DRIVE plate on top.",
    "part_inverter_water_pump": "Electric pump of the inverter cooling circuit, under the power control "
                                "unit on its mounting base, left front of the engine bay.",
    "part_ac_compressor": "Electric A/C compressor (high voltage, built-in inverter) low on the front of "
                          "the engine at its right-hand (timing chain) end.",
    "part_hv_battery": "Hybrid battery case under the rear seat cushion, slightly left of centre.",
    "part_hv_junction_block": "Inside the hybrid battery case at its left end, where the HV cable leaves: "
                              "system main relays and precharge resistor.",
    "part_hv_battery_ecu": "Battery ECU (battery voltage sensor) inside the hybrid battery case at its left "
                           "end, next to the cooling blower.",
    "part_hv_battery_fan": "Battery cooling blower at the left end of the hybrid battery, with its intake "
                           "beside the left rear seat.",
    "part_hv_service_plug": "Service plug grip in the front face of the hybrid battery, under the rear seat.",
    "part_hv_cable": "Orange high-voltage cable from the hybrid battery, under the floor left of centre, "
                     "up to the back of the power control unit.",
    "part_12v_battery": "12 V auxiliary battery under the right side of the rear seat.",
    # engine and cooling
    "part_engine": "1NZ-FXE engine on the right of the engine bay, crankshaft across the car.",
    "part_engine_water_pump": "Electric engine water pump on the timing chain cover (right-hand end of the "
                              "engine), beside the crank pulley on the front side; hose to the radiator.",
    "part_radiator": "Radiator behind the front bumper, across the front of the engine bay.",
    "part_radiator_fan": "Electric cooling fan and shroud behind the radiator.",
    "part_vvt_ocv": "VVT oil control valve on the front of the cylinder head at the timing chain end.",
    "part_fuel_tank": "Fuel tank under the front of the rear seat, over the exhaust pipe; filler pipe to "
                      "the left rear quarter.",
    # intake, exhaust, EGR, EVAP
    "part_air_cleaner": "Air cleaner box at the front right of the engine bay, above the engine water pump.",
    "part_intake_air_duct": "Intake duct from the air cleaner down to the throttle body, right front of the "
                            "engine bay.",
    "part_throttle_body": "Electronic throttle body at the right-hand (timing chain) end of the intake "
                          "manifold, front of the engine.",
    "part_intake_manifold": "Resin intake manifold on the front of the engine (radiator side).",
    "part_intake_vacuum_hoses": "PCV hose (head cover to intake) and purge hose, front of the engine.",
    "part_evap_purge_vsv": "EVAP purge valve on the right front of the intake manifold.",
    "part_evap_canister": "Charcoal canister under the floor beside the fuel tank, left of centre, with the "
                          "leak-check pump module (pump, vent valve and pressure sensor) built in.",
    "part_ecm": "Engine control module on the bulkhead at the centre rear of the engine bay, behind the "
                "engine.",
    "part_sensor_accel_pedal": "Accelerator pedal position sensor in the pedal's pivot housing, driver's "
                               "footwell (right-hand side).",
    "part_stop_light_switch": "Stop light switch on the pedal bracket above the brake pedal, driver's "
                              "footwell (right-hand side).",
    "part_thermostat": "Thermostat in the water inlet low on the front of the engine block, transaxle end; "
                       "the lower radiator hose connects to it.",
    "part_evap_lines": "EVAP purge line from the canister under the floor to the purge valve in the "
                       "engine bay.",
    "part_exhaust_manifold": "Exhaust manifold on the back of the engine (bulkhead side).",
    "part_catalytic_converter": "Close-coupled catalytic converter below the exhaust manifold, behind the "
                                "engine.",
    "part_exhaust_pipe": "Exhaust pipe along the centre tunnel under the car, then to the right rear.",
    "part_exhaust_muffler": "Muffler at the right rear under the car; tailpipe at the right rear.",
    "part_egr_valve": "EGR valve at the back of the engine, left end of the cylinder head.",
    "part_egr_cooler": "EGR cooler at the back of the engine block, by the transaxle.",
    "part_egr_pipe": "EGR pipe from the EGR valve over the engine to the intake manifold.",
    # sensors
    "part_sensor_maf": "Mass air flow meter (with intake air temperature sensor) on the air cleaner outlet.",
    "part_sensor_cam_position": "Camshaft position sensor on the cylinder head at the transaxle end.",
    "part_sensor_crank_position": "Crankshaft position sensor low on the front of the engine block.",
    "part_sensor_ect": "Engine coolant temperature sensor on the cylinder head at the transaxle end.",
    "part_sensor_knock": "Knock sensor on the front (intake side) of the engine block.",
    "part_sensor_af_b1s1": "Air-fuel ratio sensor (bank 1 sensor 1) in the exhaust manifold, before the "
                           "catalytic converter.",
    "part_sensor_o2_b1s2": "Heated oxygen sensor (bank 1 sensor 2) in the exhaust pipe after the catalytic "
                           "converter, under the floor.",
}


def location(name):
    if name in LOCATIONS:
        return LOCATIONS[name]
    m = re.fullmatch(r"part_ignition_coil_(\d)", name)
    if m:
        return (f"Ignition coil on top of the engine, in the cylinder head cover; cylinder {m[1]} "
                "(cylinders count from the timing chain end, the right of the car).")
    m = re.fullmatch(r"part_injector_(\d)", name)
    if m:
        return (f"Fuel injector in the intake port at the front of the cylinder head; cylinder {m[1]} "
                "(cylinders count from the timing chain end, the right of the car).")
    m = re.fullmatch(r"part_hv_battery_block_(\d\d)", name)
    if m:
        n = int(m[1])
        return (f"Inside the hybrid battery under the rear seat: block {n} of 10 (modules {2 * n - 1} and "
                f"{2 * n}), counted from the right-hand end of the pack.")
    m = re.fullmatch(r"part_(tyre|wheel|brake|sensor_wheel_speed)_(fl|fr|rl|rr)", name)
    if m:
        kind, c = m[1], CORNERS[m[2]]
        return {
            "tyre": f"Tyre, {c} corner.",
            "wheel": f"Wheel rim, {c} corner.",
            "brake": f"Brake at the {c} wheel ({'ventilated disc and caliper' if m[2][0] == 'f' else 'drum'}).",
            "sensor_wheel_speed": f"Wheel speed sensor at the {c} wheel hub, inboard of the brake.",
        }[kind]
    m = re.fullmatch(r"part_body_(headlamp|taillamp|fog_bezel|mirror|pillar_garnish|badge_hybrid)_(left|right)",
                     name)
    if m:
        kind, s = m[1], m[2]
        return {
            "headlamp": f"Headlamp at the front {s} corner, sweeping back along the fender.",
            "taillamp": f"Rear combination lamp at the rear {s} corner, running up beside the back glass.",
            "fog_bezel": f"Fog lamp pocket in the front bumper, {s} corner.",
            "mirror": f"Door mirror on the {s} front door.",
            "pillar_garnish": f"Black B-pillar and rear door division bar garnish, {s} side.",
            "badge_hybrid": f"HYBRID lettering on the {s} front fender, behind the wheel arch.",
        }[kind]
    raise KeyError(f"no location text for {name}")


def gltf_vec(v):
    """Blender (x, y, z) -> glTF (+Y up): (x, z, -y)."""
    return [round(v[0], 4), round(v[2], 4), round(-v[1], 4)]


def parts():
    out = []
    for o in bpy.data.objects:
        if o.type != "MESH" or not o.name.startswith("part_"):
            continue
        if {c.name for c in o.users_collection} & EXCLUDE_COLLECTIONS:
            continue
        out.append(o)
    return sorted(out, key=lambda o: o.name)


def export():
    bpy.context.view_layer.update()
    objs = parts()
    for o in objs:
        assert o.get("part_id") == o.name, o.name
        assert all(abs(s - 1.0) < 1e-6 for s in o.scale) and all(abs(r) < 1e-6 for r in o.rotation_euler), o.name
    os.makedirs(OUT_DIR, exist_ok=True)

    # select exactly the parts (visible in the view layer), export, restore the selection
    prev_sel = [o for o in bpy.context.view_layer.objects if o.select_get()]
    prev_active = bpy.context.view_layer.objects.active
    hidden = []
    for lc in bpy.context.view_layer.layer_collection.children:
        if lc.hide_viewport or lc.exclude:
            hidden.append((lc, lc.hide_viewport))
            lc.hide_viewport = False
    try:
        for o in bpy.context.view_layer.objects:
            o.select_set(False)
        for o in objs:
            o.select_set(True)
        bpy.ops.export_scene.gltf(
            filepath=GLB, export_format="GLB", use_selection=True, export_yup=True, export_apply=True,
            export_extras=True, export_cameras=False, export_lights=False, export_animations=False,
            export_materials="EXPORT", export_normals=True, export_texcoords=False, export_tangents=False,
            export_draco_mesh_compression_enable=False, export_meshopt_compression_enable=False,
        )
    finally:
        for o in bpy.context.view_layer.objects:
            o.select_set(False)
        for o in prev_sel:
            o.select_set(True)
        bpy.context.view_layer.objects.active = prev_active
        for lc, h in hidden:
            lc.hide_viewport = h

    entries = []
    for o in objs:
        vs = [o.matrix_world @ v.co for v in o.data.vertices]
        lo = [min(p[i] for p in vs) for i in range(3)]
        hi = [max(p[i] for p in vs) for i in range(3)]
        centre = [(a + b) / 2 for a, b in zip(lo, hi)]
        size = [b - a for a, b in zip(lo, hi)]
        bsdf = next(n for n in o.active_material.node_tree.nodes if n.type == "BSDF_PRINCIPLED")
        base = next(i for i in bsdf.inputs if i.identifier == "Base Color").default_value
        alpha = next(i for i in bsdf.inputs if i.identifier == "Alpha").default_value
        entries.append({
            "part_id": o.name,
            "display_name": o["display_name"],
            "system": o["system"],
            "group": o.users_collection[0].name,
            "location": location(o.name),
            "position_confidence": "approximate",
            "center": gltf_vec(centre),
            "size": [round(size[0], 4), round(size[2], 4), round(size[1], 4)],
            "color": [round(base[0], 4), round(base[1], 4), round(base[2], 4), round(alpha, 4)],
        })
    manifest = {
        "model": "aqua_xray.glb",
        "vehicle": "Toyota Aqua NHP10 (2013, pre-facelift), 1NZ-FXE hybrid, right-hand drive",
        "format_version": 1,
        "coordinates": "glTF frame, metres: +Y up, +Z towards the front of the car, +X towards the car's "
                       "left side; origin on the ground midway between the axles. 'center' and 'size' "
                       "are each part's bounding box; 'color' is its material's linear base colour and alpha "
                       "(the glTF baseColorFactor), to restore after a highlight. Left and right in 'location' are as seen from the "
                       "driver's seat.",
        "position_confidence_values": {
            "approximate": "Placed from Toyota drawings, repair manuals and owner records; not yet checked "
                           "against photos of this car.",
        },
        "parts": entries,
    }
    with open(MANIFEST, "w", encoding="utf-8") as f:
        json.dump(manifest, f, indent=2, ensure_ascii=False)
        f.write("\n")
    return objs


if __name__ == "__main__":
    objs = export()
    print(f"exported {len(objs)} parts -> {GLB} ({os.path.getsize(GLB) / 1e6:.2f} MB)")
    print(f"manifest -> {MANIFEST} ({os.path.getsize(MANIFEST) / 1e3:.1f} kB)")
