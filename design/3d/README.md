# X-ray car model

Source for the 3D "x-ray" view: a see-through placeholder body with simplified parts inside, exported as `app/src/main/assets/models/aqua_xray.glb`. The app finds parts by node name.

- `aqua_xray.blend`: the working file.
- `scripts/`: the generators. Run each one inside Blender, through the MCP or Blender's Text editor. Each script replaces its parts in place, keeping the same names.
  - `xray_common.py`: conventions and shape helpers.
  - `body.py`: the body shell and glass (collection Body).
  - `wheels.py`: tyres and wheels (Chassis).
  - `large_parts.py`: engine, hybrid parts, radiator, batteries, fuel tank and exhaust. Set `ONLY = ["engine_bay" | "rear" | "exhaust"]` to build one group.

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
