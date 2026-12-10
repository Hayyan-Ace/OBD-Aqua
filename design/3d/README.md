# X-ray car model

Source for the 3D "x-ray" view of the developer's own 2013 Toyota Aqua (NHP10): a see-through copy of its body with the main parts inside, exported as `app/src/main/assets/models/aqua_xray.glb`. The app finds parts by node name.

- `aqua_xray.blend`: the working file.
- `scripts/`: the generators. Run each one inside Blender, through the MCP or Blender's Text editor. Each script replaces its parts in place, keeping the same names.
  - `xray_common.py`: conventions and shape helpers.
  - `body.py`: the body shell and glass (collection Body), lofted from Toyota's side and plan drawings.
  - `body_details.py`: lamps, grilles, mirrors, roof spoiler, antenna, door handles, fuel lid, Toyota emblems and the AQUA, HYBRID and HYBRID SYNERGY DRIVE badges. Run it after `body.py`, because it projects onto the shell.
  - `wheels.py`: tyres, wheels and brakes (Chassis). The 10-spoke wheel design is generic until there is a photo of the car's wheels.
  - `large_parts.py`: engine, hybrid parts, radiator, batteries, fuel tank and exhaust. Set `ONLY = ["engine_bay" | "rear" | "exhaust"]` to build one group.
  - `sensors.py`: sensors, actuators, and the intake, EGR and EVAP parts. Groups: `intake`, `engine`, `exhaust`, `evap`, `wheels`.

```python
p = "/abs/path/design/3d/scripts/large_parts.py"
exec(compile(open(p).read(), p, "exec"), {"__name__": "__main__", "__file__": p})
```

## Conventions

- Units are metres. The origin is on the ground, midway between the axles. The front of the car faces −Y, so **+X is the car's left side**.
- Every part is one object named `part_<snake_case>` and has its own material, `mat_<id>`. Never rename a part: the app depends on the names.
- Every part has the custom properties `part_id` (equal to the object name), `display_name` and `system`. They export as glTF extras.
- Rotation and scale are applied. Each origin sits at the centre of the part's bounding box, so the node's translation is the part's position.
- The body and glass are semi-transparent (blended) so the app can fade them. The body copies the real car, Toyota badges included. The model is for this one car and is not distributed; if that ever changes, the body and badges need replacing.
- `Scene_Helpers` (camera, sun, ground) is not exported.
- All positions are approximate until they are checked against photos of the car.
- Shading is smooth, with edges sharper than 35° kept crisp. Outlines on the body (glass, lamps, grilles) are cut with booleans against rounded outlines (`xray_common.boolean`, Manifold solver).
- Budget: up to about 500k triangles in total. The model is about 139k now (106 parts).

## Export (stage 4)

Run `scripts/export.py` inside Blender (through the MCP or Blender's text editor). It writes:

- `app/src/main/assets/models/aqua_xray.glb`: every `part_*` object outside `Scene_Helpers`. glTF +Y up, so the car's front is **+Z** and its left side +X. Modifiers applied, custom properties as extras, no cameras, lights or animation. One node, one mesh and one material per part, named as in Blender. About 3.6 MB.
- `app/src/main/assets/models/parts_manifest.json`: one entry per part with `part_id`, `display_name`, `system`, `group` (the Blender collection), a `location` text, `position_confidence: "approximate"`, and the bounding box `center` and `size` in the glTF frame. Location texts live in `export.py`; a new part without one makes the export fail.

No mesh compression. The app has no SceneView/Filament dependency yet, so whether it can decode Draco (`KHR_draco_mesh_compression`) or meshopt (`EXT_meshopt_compression`) can't be checked. Revisit when the 3D screen picks its library version: Filament's gltfio decodes Draco, and meshopt support depends on the version.

## Trouble code map

`scripts/dtc_map.py` (plain Python, run from the repo root: `python3 design/3d/scripts/dtc_map.py`) writes `app/src/main/assets/models/dtc_map.json`. Run it after `export.py`, because it checks every part ID against the manifest. It also checks that every code in `obd/src/main/resources/dtc/descriptions.json` has an entry, and fails if not.

- `codes.<DTC>.parts`: model parts ranked most likely first, each with a `weight` (relative, sums to 1 per list), a one-line `why`, and a `group` when several parts share one cause (all injectors, all battery blocks). Lists are ranked by group total.
- `not_modelled`: causes with no part in the model (wiring, spark plugs, fuel cap, PCV valve), with an optional `near` part for the camera.
- `inf`: Toyota hybrid information codes. When the INF is known, its list replaces the code's list. Filled in only where the meaning was found: P0A93 INF 346/347 (Toyota repair manual) and P3000 INF 123/388/389 (hybrid specialists quoting it).
- `fallbacks`: longest matching prefix for codes without an entry.

Weights are judgement from Toyota's repair-manual trouble areas plus common field failures, not statistics. P0400/P0401/P0403 (EGR) have entries but no text in the app's description list yet.

Parts added for the map: `part_ecm` (bulkhead, centre rear of the engine bay), `part_sensor_accel_pedal` and `part_stop_light_switch` (right-hand footwell), `part_thermostat` (water inlet). Locations from the 2013 Prius c wiring diagram index ([portal-diagnostov](https://portal-diagnostov.com/en/2020/07/22/all-wiring-diagrams-for-toyota-prius-c-2013/)) and the 1NZ-FXE repair manual (thermostat in the water inlet, removed from below).

## Where the positions come from

Each script's docstring says which source supports which part.

- Toyota, *Aqua hybrid rescue manual* ER20L0J (2011-12): [PDF](https://global.toyota/pages/global_toyota/your-vehicle/er20l0_aqua.pdf). The body is traced from its side elevation (p.5, scaled from the 2550 mm wheelbase, heights normalised to the official 1445 mm) and plan view (p.14, widths), checked by overlaying the drawings on orthographic renders. Official size 3995 × 1695 × 1445 mm. It also covers the 12 V battery (under the rear seat, right side), the HV battery and service plug (under the rear seat), the HV cable route, the power control unit and the transaxle. Plan view p.14; underside view p.12 (fuel tank and exhaust).
- Toyota 1NZ-FXE repair manual, *Engine control system*, ES-6/ES-7 parts location (Prius NHW20, same engine family): [PDF](http://stuff.jaygroh.com/prius/Prius%20Info/Official%20Toyota%20Info/Repair%20Information/Repair%20Manual/ES%20-%201NZ-FXE%20Engine%20Control%20System%20.pdf). Covers the sensor and actuator positions on the engine, the purge VSV and the canister.
- Toyota global newsroom, Aqua launch release (2011-12-26): [page](https://global.toyota/en/detail/159747). The 1NZ-FXE in the Aqua has an electric water pump and no accessory belt, so the model has no belt or alternator.
- The P510 transaxle is the third-generation coaxial layout: engine, MG1, power split and MG2 reduction gears, and MG2 on one axis, with counter gear and differential on parallel shafts ([Wikipedia](https://en.wikipedia.org/wiki/Toyota_Prius_c), [MarkLines teardown](https://www.marklines.com/en/report_all/rep1124_201211)). The order of MG1 and MG2 along the axis is not confirmed.
- The rescue manual's component table (p.13): the HV battery is 20 NiMH modules in series, 144 V; the power control unit boosts it to 520 V; the A/C compressor is electric with a built-in inverter. The "HYBRID SYNERGY DRIVE" plate on top of the power control unit is on p.4, the service plug in the pack's front face on p.8.
- Toyota, *Prius c (NHP10) hybrid dismantling manual*: [PDF](https://techinfo.toyota.com/techInfoPortal/staticcontent/en/techinfo/html/prelogin/docs/priuscdisman.pdf). The component drawing on p.7 puts the electric A/C compressor at the front of the engine, low, at the timing chain (right) end, and shows the HV cable leaving the battery pack at its left end.
- Toyota Prius c / Aqua repair manual, engine water pump removal: [PDF](https://attachments.priuschat.com/attachment-files/2024/12/260606_Prius_C_Water_Pump.pdf). The electric pump bolts to the timing chain cover with 5 bolts, beside the crank pulley on the intake side, at about crank height.
- Aqua owner and shop repair records ([search summary](https://minkara.carview.co.jp/userid/2852188/car/2461778/7937813/note.aspx), [shop](https://www.goo-net.com/pit/shop/0207225/blog/562862)): the inverter coolant pump sits under the power control unit on its mounting base.
- Hybrid battery block numbering: modules count from the one where the negative HV cable attaches, and the last module is where the HV cable leaves the pack ([PriusChat](https://priuschat.com/threads/hybrid-battery-block-numbering-left-to-right.199392/)). With the cable leaving at the left end, block 1 is at the right (−X) end.
- Toyota 1NZ-FXE New Car Features, EG-15/EG-16: [PDF](https://toyotamanuals.gitlab.io/PZ471-Z01S0-CA/htmlweb/ncf/ncf256e/m_eg_0011.pdf).
- Aqua (NHP10) owner and shop write-ups: the HV battery cooling intake under the left rear seat ([example](https://aqualetty.com/battery-filter/970/)), the 12 V battery under the right rear seat ([example](https://kuruma-bt.com/toyota_aqua-nhp10/)), the EGR valve near the cowl ([example](https://minkara.carview.co.jp/userid/389993/car/2474524/7841586/note.aspx)), and the air cleaner and MAF meter ([example](https://www.ti-web.net/blog/2023/02/nhp10.html)).

Least sure: the EVAP canister and its lines (no NHP10 source found), the crankshaft position sensor, the runs of the EGR pipe and vacuum hoses, the exact spot of the inverter coolant pump under the power control unit, the thermostat (its side of the block is not confirmed), the pedal positions (a typical right-hand-drive footwell), and the battery block numbering, which follows the rebuilders' rule but is not confirmed on this car.

The HV battery is modelled as 10 blocks of two modules (`part_hv_battery_block_01` … `_10`) inside a see-through case, so a weak-block code can point at one block. The transaxle case is see-through too, to show MG1 and MG2.
