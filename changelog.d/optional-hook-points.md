- **A mod can declare a hook point optional** (#566). Until now, a mod that declared a point a car's
  map lacks didn't load any of its hooks on that car. A point written as
  `{"mode": "observe", "optional": true}` in `hooks.points` is now hooked where the car's map
  has it and skipped where it doesn't: not mapped on that car yet, not in the HMG-API the
  owner runs, or mapped on the car itself for a change or replace hook. The mod's other hooks
  load as usual, and `ctx.hook(...)` returns null for the skipped point so the mod can do
  without it. The install screen, `engine plan`, the mod's log and the Car Report
  (`hooks_skipped`) say which points were skipped and why. Safety points, unknown modes and
  a second `"replace"` on a point still keep a mod from loading, optional or not. The object
  form needs `"hmgapi": ">=2.0.0"`; the SDK's `check-points.py` fails a mod that uses it with
  an older floor, and warns (instead of failing) about an optional point that the floor
  release doesn't have but the SDK does. Tested off-car only.
