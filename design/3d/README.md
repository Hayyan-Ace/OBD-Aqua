# X-ray car model

Source for the 3D "x-ray" view: a see-through placeholder body with simplified parts inside, exported as `app/src/main/assets/models/aqua_xray.glb`. The app finds parts by node name.

- `aqua_xray.blend`: the working file.
- `scripts/`: the generators. Run each one inside Blender, through the MCP or Blender's Text editor. Each script replaces its parts in place, keeping the same names.
  - `xray_common.py`: conventions and shape helpers.
  - `body.py`: the body shell and glass (collection Body).
  - `wheels.py`: tyres and wheels (Chassis).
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
- The body and glass are semi-transparent (blended) so the app can fade them. The body is a generic, unbranded placeholder that can be swapped for another model.
- `Scene_Helpers` (camera, sun, ground) is not exported.
- All positions are approximate until they are checked against photos of the car.

## Where the positions come from

Each script's docstring says which source supports which part.

- Toyota, *Aqua hybrid rescue manual* ER20L0J (2011-12): [PDF](https://global.toyota/pages/global_toyota/your-vehicle/er20l0_aqua.pdf). Covers the 12 V battery (under the rear seat, right side), the HV battery and service plug (under the rear seat), the HV cable route, the power control unit and the transaxle. Plan view p.14; underside view p.12 (fuel tank and exhaust).
- Toyota 1NZ-FXE repair manual, *Engine control system*, ES-6/ES-7 parts location (Prius NHW20, same engine family): [PDF](http://stuff.jaygroh.com/prius/Prius%20Info/Official%20Toyota%20Info/Repair%20Information/Repair%20Manual/ES%20-%201NZ-FXE%20Engine%20Control%20System%20.pdf). Covers the sensor and actuator positions on the engine, the purge VSV and the canister.
- Toyota 1NZ-FXE New Car Features, EG-15/EG-16: [PDF](https://toyotamanuals.gitlab.io/PZ471-Z01S0-CA/htmlweb/ncf/ncf256e/m_eg_0011.pdf).
- Aqua (NHP10) owner and shop write-ups: the HV battery cooling intake under the left rear seat ([example](https://aqualetty.com/battery-filter/970/)), the 12 V battery under the right rear seat ([example](https://kuruma-bt.com/toyota_aqua-nhp10/)), the EGR valve near the cowl ([example](https://minkara.carview.co.jp/userid/389993/car/2474524/7841586/note.aspx)), and the air cleaner and MAF meter ([example](https://www.ti-web.net/blog/2023/02/nhp10.html)).

Least sure: the EVAP canister and its lines (no NHP10 source found), the crankshaft position sensor, and the runs of the EGR pipe and vacuum hoses.
