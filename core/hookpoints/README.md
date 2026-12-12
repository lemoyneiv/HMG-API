# Hook points

Every app class, method or field that HMG-API or a mod hooks has a **stable name**
(named by [docs/hook-naming.md](../../docs/hook-naming.md): `app.Class.member`; ids from
before that still work, with a warning) here (`launcher.MenuList.load`). Mods and HMG-API call it through `hmgapi.hook.Points`,
never by the app's own (obfuscated, per-build) name. Each build's map
(`maps/<make>/<model>/<region>/<firmware>/`) says what every name is on the cars that
run that build.

The repo keeps the maps compact (`tools/maplib.py`): `maps/base/<app>.json` holds the
entry each point has on most builds, and a build's `car.json` lists only its
differences: `"names"` (entries that differ from base), `"unconfirmed"` (smali-only
methods this build has no code signature for) and `"missing"`. `build.sh` expands
every build into the full per-app files the unit reads (`maplib.py expand`); the tools
read and write the compact form through `maplib`. After adding or remapping points,
`tools/maplib.py compact` re-chooses base so the per-build lists stay short.

One file per app: `<app>.json`:

    {
      "app": "launcher",
      "package": "com.android.launcher3",          (null for the framework)
      "files": ["/system/app/Launcher_WP3.odex"],  the stock files the names come from
      "needs": ["<feature>", ...]?,                 every point of the app (see below)
      "points": [ { "id", "kind", "of", "find", "about", "allow"?, "safety"?, "needs"? }, ... ]
    }

`kind`: `class`, `method`, `ctor` or `field`. `of`: the class point a member belongs to.
`find` describes the thing by its **shape**, so `tools/map-car.py` can find it in any
build (it must match exactly once, or the car isn't mapped):

- class: `package` (prefix), `name` (exact, when it isn't obfuscated), `super`,
  `ctors` (lists of parameter types), `fields` (`{name?, type, static?}`),
  `methods` (`{name?, params, ret?, static?}`), `strings` (string constants in its code)
- method: `name?`, `params`, `ret?`, `static?`, `strings?`; ctor: `params`; field: `name?`, `type`, `static?`

`allow` (method and constructor points): the highest mode a mod may declare for the
point in its mod.json, `"observe"` or `"change"`; left out, all three. Set it on a point
whose answer other parts of the car act on (gear, speed, the driving restriction, camera
state, power state, a call in progress): a mod that changed it would make them believe
something else. A mod that declares more doesn't hook that point (the plan, the Car Report
and the mod's log say why) and its other hooks load as usual. It limits mods only: HMG-API's
own hooks and calls through `Points` aren't affected. `build.sh` writes the list to
`maps/point-allow.txt`, which the unit reads (`CarMap.allow`); without it, the unit reads
the same limits from the catalogue beside the maps, and with neither, the plan says no point
is limited.

A point that hands out such an object (a service stub's `asInterface`, a `getInstance`) gets
the same `allow` and tag: a mod that replaced the object could answer for every method on it.

The limit covers the hooks a mod declares in its mod.json. It keeps a mod from changing these
answers by mistake; it isn't a sandbox: a mod's code runs in the app's process and can reach
the hook calls (`Points.method`, `Bridge.hookMethod`) directly.

`safety`: what the point touches that the car relies on, from a fixed list: `camera`,
`call_audio`, `driving`, `power`, `telematics` (`tools/check-maps.py` checks it). HMG-API's
safety rules and `docs/hook-points.md` read it. A new point that touches one of these gets
the tag, and usually `"allow": "observe"` for a getter.

`needs` (an app's, for all its points, or a point's): system features (the `<feature name>`
entries in `/system/etc/permissions`) without which the app never reaches that code (say, a
page the app shows only when `com.hkmc.hardware.ev` is on). One
system build serves many cars, and each car's onebin `featurexml.cfg` turns features off, so
a point can be mapped on a build and still never run on a given car. That's a switch, not
proof the car lacks the hardware (the Korean units' Wi-Fi hotspot), so it never refuses a
mod: HMG-API's install check (`HookCheck`) notes it, and a mod can turn the feature on with
`feature_flags`. Add it only where the code shows the app checks the feature first.
An app a car doesn't install at all (its `pkg.cfg`) needs no `needs`: the unit sees its files
are missing, and a hook on it never runs there (`HookPlan.idle`), without stopping the mod.

Types are Java names (`int`, `java.lang.String`, `android.content.Context`);
`@<point id>` is another class point's class.

When a shape isn't enough (an obfuscated member reached only through another
method's code), a catalogue's `patterns` match a regex once in one class's smali
(`"in"`: a class name or `@<class point>`), and a point takes a named group:
`{"pattern", "class_group", "package"}` for a class, `{"pattern", "group", ...}` for
a method or field (the group is its name; the rest of `find` must still fit).

The on-car mapper (`engine map-car`) can't run those regexes: it reads the dex, where
odex quickening has turned instance-field reads and virtual calls into offsets. For a
pattern method it takes the one method of the shape whose code matches another map's
code signature (`"sig"`, which `map-car.py` writes on each map entry). Code with a
quickened operand (a field offset, a vtable slot) means what the class's layout makes it
mean, and an obfuscated build lays its class out by its own names (Button Settings'
`isCheck` and `isCheckOne` getters swap code between builds), so such code is taken only
where another map has it under the same name; otherwise the point is missing. For a
pattern field it reads the code that uses it (`"access"`: `<sig>@<n>`, a method of the
field's class by its code signature and its n-th field instruction, which names the field
even in an odex): every such method here must name one field, of the point's shape, or the
point is missing. Never another build's name alone. When several methods share that
code, a `"site"` in `find` says how the pattern's code calls it, in terms the dex still
shows. `map-car.py` ignores it.

- `"virtual": true`: the pattern calls it with `invoke-virtual`, so a private or static
  method can't be it.
- `"in"` (class or `@<class point>`) and `"next"` (instruction families: `move-result`,
  `if-eqz`, `iget-object`, `goto`, `invoke-virtual`...; a quickened, `/16` or `/range`
  form counts as its plain one): a method of that class calls it with `invoke-static`,
  followed by those instructions.
- `"then_calls": "@<method point>"`: the first `invoke-static` among those calls that
  point.

With a `"site"`, a point whose code several methods share is still found on a car with
no map. Without one, the point is left for that car's Car Report.

`files` are the stock files the names come from: the app's odex, plus any library
it declares (`uses-library`) whose classes have points, an odex or a jar holding a
plain classes.dex (`/system/framework/com.broadcom.bt.jar`). Library points are
reached with the app's class loader.

Adding a hook point means mapping it for every **name set** of its app
([maps/names](../../maps/names/README.md)): builds that share an app's name set share its
names, so each name set is mapped once. Builds not yet in the name set form are mapped one by
one as before. The tests fail if any build is left without it. Then run `tools/mkhookdoc.py`: it remakes [docs/hook-points.md](../../docs/hook-points.md),
the list of every point and the cars that have it (the tests fail if it's out of date).
