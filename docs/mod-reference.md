# Writing a mod: the mod.json reference

A mod is a folder with a `mod.json`. Everything it does is declared there, shown to
the owner in the plan before it applies, and undone when the mod is turned off or
removed. HMG-API runs it next to every other mod and settles what two mods both
want (a button, the rear camera, a file).

## Already have a Gen5W project?

You can offer it as an HMG-API mod as well. HMG-API installs on its own (a USB stick,
or adb once it's there) and isn't installed alongside NEMESIS, so owners on HMG-API
get your project as a mod.

```
tools/mod-draft.py path/to/your/package --out my-mod
```

reads its `NEMESIS.data` and scripts, writes a first `my-mod/mod.json` and
`my-mod/DRAFT-NOTES.txt`, and copies your files over unchanged. The notes list the
lines where an HMG-API feature below may fit (a car reading, a button, a shared
setting). It never edits your code.

## What a mod can declare

| You want | In mod.json |
|---|---|
| your own APK | `"apps": [{"apk": "…", "package": "…"}]`: installed with the signature workaround, data kept on update, turned off with the mod, removed with it |
| a tile in the app menu | `"provides": {"launcher": [{"package": "pkg", "class": ".Main"}]}`, with optional day/night pictures (`icon`, `icon_night`) and greyed-out ones (`icon_disabled`, `icon_disabled_night`); `tools/mkicon.sh <picture> <dir>` makes all four in the stock style from any shape (PNG or SVG; add a size and the shape's colour for a logo on its own background, e.g. `66 '#41ae45'`) |
| to change how the car's own apps behave | `"hooks": {"jar": "hooks.jar", "entry": "my.Entry"}`: your code runs in their processes and hooks them by stable hook point names, mapped per car; the list, and which cars have each: [hook-points.md](hook-points.md) (example: `mods/examples/hello`) |
| a background process | `"services": [{"name": "…", "script": "…", "user": "root\|system\|app"}]`, or `{"jar": "x.jar", "class": "my.Main", "args": […]}` (`BOOTCLASSPATH` already set); `"restart": true` (default) or `false`; `"start": "android"` (default), `"boot"`, or `"manual"` (only when your app or `hmgapid service-start` asks); `"priority": "low"` (default: nice 10, lowest I/O priority) or `"normal"` |
| files and settings on the unit | `patches.json` changes (`add`, `lines`, `props`, `setting`, `codecs`, …): merged with other mods, put back on removal |
| a folder on a USB stick | `"usb": ["MyFolder"]`: your apps get `hmgapi.intent.action.USB_FOLDER`; services ask `hmgapid usb` |
| to read the car | `"vehicle": {"read": ["battery12v.soc", "gear.park", "hv.soc"]}`, then `hmgapid vehicle <name>…` or `api.vehicle(…)`: no root, one read shared by every mod (see Vehicle readings) |
| to send a car command | `"vehicle": {"commands": [...]}` and `hmgapid vehicle-do <command> <args>`: named, guarded, no root (see Vehicle commands) |
| to tidy up when the car is parked, or before the head unit shuts down | `"car_events": {"parked": {"script": "bin/park.sh"}, "shutdown": {}}`: a script, your apps and your hooks hear it (see Car events) |
| buttons | `"input": [{"key": "tune_enter", "press": "hold", "stock": "replace", "open": "<your app>/.Grid"}]`: one reader for every mod (see Buttons) |
| a page in the right-hand split-screen panel | `"provides": {"panel": [{"title": "Battery", "widget": "<your app>/.MyWidget"}]}`: a standard Android app widget from your app (example: `mods/examples/side-panel`) |
| Android Auto settings and events | `"projection"` (see Phone projection) |
| firewall rules, routes, network settings | `"network"` (see Network): HMG-API keeps them in place, the stock firewall can't take them away |
| Bluetooth Low Energy devices | `"ble": {"central": true}` and `hmgapi.client.Ble` (see Bluetooth Low Energy): scan and use BLE GATT peripherals alongside phone calls and audio, no root |
| your app closed while driving | `"not_while_driving": ["<your app's package>"]`: the car's own driving restriction and popup |
| feature flags, the Wi-Fi client, codecs, keyboard lists | see Files and settings that several mods share |
| your own audio effect (an EQ, say) on Android's sound | patches.json `"effects"` (see Audio effects): runs inside Android's audio server, so the install screen warns the owner |
| another mod, never to run next to one, or to take over from one | `"requires"`, `"conflicts"`, `"replaces"` (see Other mods) |

Scripts run in the head unit's own shell: **mksh with Android 4.4's toolbox**. There's
no `sed`, `tr`, `awk`, `head`, `tail`, `wc`, `cut`, `sort`, `find`, `xargs`, `expr`,
`basename`, `printf` or busybox. There is `grep`, `cat`, `cp`, `mv`, `rm`, `ls`, `md5`,
`date`, `sleep`, `getprop`/`setprop`, `am`/`pm`, `logcat`, `hmgapid`, and the shell's own
`test`, `[[ ]]`, `read`, `case`, `$((...))` and `${var#x}` / `${var%x}` / `${var/a/b}`.
The full list is `core/runtime/unit-commands.txt`; `tools/check-scripts.sh <your mod>`
checks a mod's scripts against it, and HMG-API warns at install about any command the
unit doesn't have. Anything more is easier in a Java service (`"jar"`).

A service's environment: `HMGAPI_MOD`, `HMGAPI_MOD_DIR` (the mod's folder),
`HMGAPI_DATA` (the service's own folder; its output goes to
`/data/hmgapi/logs/<id>/<name>.log`), `HMGAPI_SERVICE`, init's (`BOOTCLASSPATH`,
`ANDROID_ROOT` …), the stock `PATH`. Manage services with `hmgapid
service-start|stop|restart <name>` and read their output with `hmgapid service-log
<name>`.

hmgapid keeps a service's log at 256 KB, then `.1`, while it runs, and keeps at most
256 KB of its output a minute (a line in the log says how much it left out). A service
runs at a low priority (nice 10, the lowest best-effort I/O priority) unless it asks for
`"priority": "normal"`; ask only for work the driver waits on. In safe mode (the wiki's
Troubleshooting page) no mod's service runs, `"boot"` ones included.

### Optional hook points

Each point a mod hooks is declared in `hooks.points` with its mode: `"observe"` (reads
only), `"change"` (arguments or result) or `"replace"` (may skip the original). A declared
point that a car's map lacks keeps all of the mod's hooks from loading on that car, so the
mod never runs half-hooked.

A point your mod can do without goes in the object form, with `"optional": true`
(HMG-API 2.0.0 and later: `"hmgapi": ">=2.0.0"`; an older one doesn't load the mod):

    "hooks": {"jar": "hooks.jar", "entry": "my.Entry", "points": {
        "androidauto.SensorSource.init": "observe",
        "androidauto.SensorSource.shutdown": {"mode": "observe", "optional": true}
    }}

Where the car's map has it, it works as any other point. Where it doesn't (not mapped on
that car yet, not in the HMG-API the owner runs, or mapped on the car itself and your hook
isn't `"observe"`), the mod loads without that hook. `ctx.hook(...)` returns null for it and
logs why, so test for null and do without, or find the member another way. The install
screen, `engine plan` and the Car Report (`hooks_skipped`) say which points were skipped.
A safety point, an unknown mode or a second `"replace"` keep the mod from loading as before,
optional or not.

The SDK's checks (`check-points.py`) let an optional point be one the `"hmgapi"` floor
release doesn't have yet, with a warning, if the SDK has it; the per-car plan tests don't
count an optional point a car's map lacks.

### Points mapped on the car itself

A point newer than HMG-API's map for a car is listed as missing there until a maintainer
adds it. Until then the unit maps it itself, after each HMG-API install or update, or
from Settings ("Map the points HMG-API's map lacks"). The engine command is `hmgapid
engine map-car --local`. It does this only for:
- points found **by name** (not by shape or smali pattern);
- apps whose stock files are the ones HMG-API's map was made from;
- each point resolving in the car's own apps (the `verify-map` check) before it's kept.

They're in `/data/hmgapi/state/local-map.json` and go in the Car Report (`mapped_here`).

For a mod:
- `Points.has()` and `Points.complete()` count these points.
- Field reads and **observe** hooks use them.
- A **change** or **replace** hook on one, and any call or constructor through it, needs the
  point in HMG-API's map, or the owner's "Try unchecked maps". Until then the plan says
  why and the mod's hooks don't load.

The owner can turn local points off ("Use points mapped on this car"), and
`map-car --forget` deletes them.

### Safety functions: no mod, ever

The rear camera, the 360 view (AVM/SVM), the parking guide lines (PGS) and the
telematics emergency calls (SOS, eCall) are off limits to every mod. This is built in.
No setting, override (`overrides.ignore_system` included), stick file or mod.json turns
it off (`hmgapi.engine.Protected`; `hmgapid engine plan` lists every rule under `safety`):

- **Processes no mod loads in:** `com.hkmc.system.app.rearcamera` (rear camera, 360
  view, guide lines' screen), `com.hkmc.telematics.ECall` (eCall, where installed) and
  `com.hkmc.telematics.service` (telematics), with every other process of those
  packages. So does any stock process (`com.hkmc.`, `com.mobis.`, `com.daudio.` …, never
  a mod's own app) whose name looks like a camera or emergency-call app (`rearcamera`,
  `.avm`, `.svm`, `.pgs`, `ecall`, `.sos` …), for builds not checked yet.
  There, at boot or live, no mod's `zygoteInit`/`appLoaded` runs. The hooks mods put on
  in the zygote pass straight through, and HMG-API adds nothing of its own. The log
  says `protected: <process> runs …` once per start.
- **Classes no mod hooks, in any process:** the camera and telematics services run
  inside `system_server`, so they're protected by class instead: `com.hkmc.pgs.*`,
  `com.hkmc.micom.PgsService` (and `PgsServiceV2`), `com.hkmc.micom.TMUService`,
  `com.hkmc.micom.protocol.AVM`/`Camera`/`PGS`/`TMU` and `…protocol.camera.*`,
  `com.hkmc.tmu.*`. A hook there, declared or not, throws `IllegalStateException`
  and is logged as `protected: refused …`.
- **Hook points no mod declares:** `framework.pgs_service*`, `framework.CarServices.pgs`
  and `framework.tmu*`. A mod that declares one isn't loaded (the plan says why). Use
  the vehicle commands `guide_lines` and `rear_camera` instead.

**Direct hooks.** `Hooks.findAndHookMethod` and `Bridge.hookMethod` are public, but a mod
should hook through `ModContext.hook` and the points it declares. A direct call works
outside the protected processes and classes. Each one is logged once per process:
`undeclared hook: <mod> hooked <class>.<method> in <process> directly …`. The Car Report
lists them (`protection.undeclared_hooks`) next to the refused hooks and the protected
processes it saw start. If you need a method HMG-API has no point for, ask for a new
hook point instead.

## Talking to HMG-API from your app or service

Compile against `hmgapi-client.jar` (`./build.sh client`) and bundle it:

```java
HmgApi api = HmgApi.connect();
if (api.available() && api.mod() != null) {
    JSONObject s = api.settings();          // your settings.json defaults + the owner's values
    List<String> sticks = api.usbFolders(); // "/storage/usb0/MyFolder"
    api.restartService("recorder");
}
HmgApi.toast(context, "Saved");             // the car's own notice
```

From a script: `hmgapid whoami`, `hmgapid setting-get`, `hmgapid usb`. `hmgapid`
knows your app by its uid and your service by its session, and only answers for
your own mod. Your settings page comes from `settings.json`; the owner changes it in
the HMG-API app, and hooks see new values at once.

## Other mods

```json
"requires": ["hello-api ^1.0", {"id": "wireless-carplay-aa", "version": ">=2.2"}],
"conflicts": ["egmp-aa-ev-standalone"],
"replaces": ["egmp-carplay-ev-routing <1.0.0"]
```

Each entry is `"<id>"`, `"<id> <range>"` or `{"id": …, "version": <range>}`; ranges as for
`"hmgapi"` (`>=2.0`, `^1.2`, `~1.2.3`, `>=2.1 <3`, nothing for any version).

- **`requires`**: your mod loads after those mods, may use their API
  (`ModContext.use`, their `"api"` packages), and is off while one of them isn't
  installed and turned on, isn't in your range, or isn't loaded itself. The HMG-API app
  shows it in red with the reason; `engine plan` says `hooks <id> won't load: requires …`.
- **`conflicts`**: your mod and that one never run together. Of two mods that can't
  run together (either one lists the other, with the other's version in its range), the
  first in load order loads: mods they require come first, then by id. Which of the two
  lists the other doesn't matter, so two builds of one mod that list each other always
  settle the same way. The other is shown in yellow ("Conflict"), with which mod to turn
  off to use it instead. A mod turned on while apps run (`"live"`) doesn't load next to one
  it conflicts with that those apps loaded, even one turned off since; the next restart
  settles it by the order.
- **Optional** (`requires` object form, `"optional": true`): a mod yours does more with,
  but runs without:
  `{"id": "wireless-carplay-aa", "version": ">=2.2", "optional": true, "adds": "battery preconditioning on the way to a charger"}`.
  When it's there, on and in range, yours loads after it and may use its API as for a
  plain `requires`. When it isn't (or it's out of range, or not loaded), yours loads
  anyway; `engine plan` says `optional <id> runs without <other> (adds: …): <why>`, and
  the HMG-API app lists it on your mod's page as "Works with <name> (on | off | not
  installed): <adds>". It never turns your mod off or stops an apply. HMG-API
  before 2.0 reads it as a plain `requires` (and turns your mod off without it): set your
  `"hmgapi"` floor to the first 2.0 release if your mod must run without it.
- **`replaces`**: your mod takes over from another under a new id (a key handover can't
  change an id): `"replaces": ["egmp-carplay-ev-routing <1.0.0"]`, ids or ranges as above.
  The old mod's author has to agree. An old mod signed with your own key needs nothing more.
  Otherwise its author signs a step for the old id into your mod's `key-handover.json`
  (`java -cp <engine classes> hmgapi.engine.Signing handover <your mod folder> <their key>
  <your key>.pub <old id>`; your `mod.json` must already list the old id), and you keep the
  file in every release. `catalog.py add` checks each such step and records its key in the
  entry's `"replaces_keys"`. Such a step reads the same as the old mod's own key rotation
  ("<old id>: key A → key B"): both say key B may act for that id. So an author who moves
  their own mod to a new key also lets anything that key signs replace it. HMG-API's catalogue then offers your mod in the owner's Updates
  list in place of the installed one ("Replaces <name> <version>") only where that copy is
  signed with your key or one of those. Before anything is installed it checks the step
  itself, and that your signed `mod.json` names the old mod with the installed version in
  range: the catalogue's copy of `"replaces"` only decides what's offered. Where neither holds, yours is an ordinary mod next to the old one. `update <old
  id>` installs yours instead once the old mod is out of the catalogue (until then it updates
  the old mod). Installing yours removes the one it replaces in the same plan, after yours is
  in, and the next apply puts both into effect together. If that removal fails, yours stays
  off, so no apply runs both: remove the old one, then turn yours on. Each setting the owner
  changed in the old mod is carried over where yours has the same key with the same kind of
  default (true/false, a number, text), a choice only when its value is one of your options;
  the old mod's settings file stays. A mod that requires the replaced one stops the plan until
  that's settled. The automatic update check never stages a replacement: the owner chooses
  it. Also list it in `"conflicts"` if the two must never run together (installed by hand from
  a stick, for example): `replaces` only acts through the catalogue.
- **Is another mod on?** In hook code, `mod.modOn("<id>")` (`ModContext`): installed,
  turned on and loaded in this process. It follows the owner's switches while apps run,
  so ask when you need it rather than once. In `zygoteInit` only the mods loaded before
  yours count (those you require, optional ones too): ask from `appLoaded` on for any
  other. Use it with an optional requirement to do the extra part only when it's there.
  Two limits. It follows the owner's switches only in apps that load mods' hooks; in other
  processes it says whether the mod loaded there at start. And an optional mod loaded live
  after yours (turned on while apps run) reads as on, but its API isn't visible to your code
  until the next restart. Keep code that names an optional mod's API types in a class of its
  own, reached only after `modOn` says true, and expect that API only from optional mods
  loaded before yours: Dalvik checks a class's references when it loads it, so a class that
  names types it can't find can fail as a whole.
- These hold for every mod, with or without `patches.json`. A mod HMG-API's engine
  applies (`patches.json`, `feature_flags`, `probe`, `wifi`) that is missing a
  requirement or conflicts with another such mod also stops the apply until it's settled.
  A mod's apps and services (`"apps"`, `"services"`) stop while a mod it requires is off,
  but don't follow `conflicts` yet.

## Vehicle readings

| Name | Unit | From the car's |
|---|---|---|
| `gear.park` | 0/1 | system service, gear P |
| `speed` | km/h | telematics CAN service (`getCarSpeed`) |
| `moving` | 0/1 | telematics CAN service |
| `driving.restricted` | 0/1 | driving restriction (what stock video apps follow) |
| `steering.angle` | degrees, left negative | telematics CAN service (`getSasAngleVal`) |
| `pedal.accel`, `brake.pressure` | raw | telematics CAN service |
| `battery12v.soc` | % | telematics CAN service (`getBatSoc`) |
| `battery12v.sensor_state`, `battery12v.sensor_invalid`, `battery12v.sensor_error` | raw | the 12V battery sensor's flags, telematics CAN service (`getBATSNSRState`, `getBATSNSRInvalid`, `getBATSNSRError`); meanings not worked out yet |
| `battery12v.saver` | raw | the Auxiliary Battery Saver option, telematics CAN service (`get_BAT_AuxBattOpt`) |
| `hv.soc` | %, 0.5 steps | HEV service, `DISPLAY_SOC` |
| `hv.health`, `hv.ready`, `hv.conditioning`, `charging` | raw | telematics CAN / HEV service |
| `hv.conditioning_active` | 0/1 | the car's battery conditioning indicator (body control `getBattCondIndSta`): conditioning now |
| `hv.battery_temp_min` | °C, whole | the pack's minimum temperature (cluster battery info, asked for on each read; `-` outside -40..60 °C) |
| `hv.conditioning_failure` | raw | the BMS's conditioning failure popup flag (HEV `BMS_BATTCONDFAILPOPUP`); meaning of the values not known yet |
| `conditioning.state` | text | HMG-API's conditioning request: `off`, `requested` (the indicator can't be read), `waiting`, `active`, `stopping`, `ended` (by the car), `timed_out` |
| `odometer` | km | HEV service, `ODOMETER` |
| `hv.energy` | Wh | usable energy left in the battery (HEV `ENERGYMAP_1000MS`, 2 Wh steps; the BMS's own figure, so it follows wear) |
| `hv.capacity_nominal` | Wh | the battery's nominal energy (HEV `BMS_EVENERGYCAPA`, 77400 on a 77.4 kWh Ioniq 5); doesn't follow wear |
| `range` | km | range as the cluster shows it (cluster battery info `VCU_DTE_BASE`, asked for at most every 2 s) |
| `charge.target_ac`, `charge.target_dc` | %, 0.5 steps | the AC and DC charge limits in the EV settings (HEV `TARGET_SOC_SLOW`, `TARGET_SOC_QUICK`) |
| `charge.minutes_dc` | min | the car's estimate of a DC fast charge to the DC limit, as on the EV screen (HEV `NOT_CHAR_QUICK_REM_TIME_EV`) |
| `aux.climate_power`, `aux.other_ecu_power`, `aux.battery_conditioning_power` | W | power drawn now by climate control (20 W steps), the electronics and accessories (10 W steps), and the compressor for the battery (20 W steps): HEV `DATC_CLMTPWRCNSMPTN_W`, `PWR_OTHER_ECU`, `DATC_BATTERYCOMPPWRCON_W` |
| `drive_mode` | raw | body control's drive mode, pushed by the car (0 default, 1 normal, 2 sport, 3 eco, 4 snow); `-` until it has said, again after a wake from QuickBoot, and while the car doesn't know (its `-1`, outside READY). HMG-API never asks for it: asking can show the drive mode pop-up |
| `seat_heat.<seat>` (driver, passenger, rear_left, rear_right), `seat_vent.<seat>` (driver, passenger: the rear seats have none) | level 0-3 | body control's seat climate step (one value per seat: off, ventilation 1-3 or heat 1-3) |
| `wheel_heat`, `defogger` | raw | body control's heating status: steering wheel heat (0 off), rear defogger (1 on, 0 off); pushed by the car, `-` until it has said |
| `seat_state.<seat>` | raw | that step: 2 off, 3-5 ventilation, 6-8 heat |
| `outside_temp`, `outside_temp_f` | °C, °F | climate control's outside temperature (pushed by the car; converted on a car that shows the other unit) |
| `parking_brake` | 0/1 | the electronic parking brake engaged |
| `power` | text | the power service's status: `on`, `logic_on` (the car is off, the head unit still up), `adm`, `system_ready`, `delay_mode`, `preparing_off`, `off` |
| `doors.closed` | 0/1 | all four doors closed (body control, pushed; the trunk and hood don't count); `-` until the car has said |
| `parked` | 0/1 | HMG-API's parked state, by the owner's rule (the `parked` / `unparked` car events) |
| `volume` | steps | the volume the knob controls now, as the volume strip shows it: the call, ring or Bluetooth stream while one is active, else the stream playing (car audio service `getVolume(stream, 0)`); `-` while no source plays |
| `volume.stream` | raw | that stream's number (the audio service's `MicomAudioManagerConstant.StreamType`: 22 Android Auto music, 14 CarPlay music, ...); `-` while no source plays |
| `volume.muted` | 0/1 | the owner muted the audio |
| `option.trim` | raw | the trim byte the MICOM reports for this car (system service `getVehicleTrimInfo`) |
| `option.doors`, `option.rear_camera`, `option.right_hand_drive` | raw | the head unit's variant options (`VehicleOptionManager` `CPU_VAR_OPT2_DOOR`, `OPT3_RRCAM`, `OPT4_RHD`, through the vehicle option service) |

The `volume*` readings are the car's volume, which its audio service sends to the
amplifier; Android's own stream volumes stay fixed on these cars. How to read it follows
[EQ Engine](https://github.com/alexkozler/Gen5W-EQ-Engine) by alexkozler (its Loudness).

The `option.*` readings say what this car was built with. One system build serves many
cars and trims, and its files can't tell them apart (HUD, cameras, seat options), so the
head unit's own option data is the only source. Their values are raw until Car Reports
from different trims show what each means; every Car Report lists them under "What this
car was built with".

Mods that need an auxiliary power total can sum the individual power readings
their consumption model uses.

Each value is read through the car's own interface, by method name from the car's
hook map, and kept for a short time (100 ms for steering and pedals, up to 60 s
for battery health), so many mods asking cost the car one read. Per-car identity (VIN, serials) is never a
reading.

## Audio effects

A mod can put its own audio effect (an EQ, a loudness filter) into Android's effects list,
`/system/etc/audio_effects.conf`. HMG-API makes the change and takes it back; the effect
itself is the mod's own code (a native library, `effect_handle_t` as Android 4.4 defines it).

    {"changes": [
      {"type": "add", "path": "/system/lib/soundfx/libmyeq.so", "src": "lib/libmyeq.so",
       "mode": "644", "stock": "absent"},
      {"type": "effects", "path": "/system/etc/audio_effects.conf", "stock": "any",
       "libraries": {"myeq": "/system/lib/soundfx/libmyeq.so"},
       "effects": {"myeq_eq": {"library": "myeq", "uuid": "<your effect's implementation uuid>"}}}]}

- The library file is an ordinary `add` change in `/system/lib/soundfx` (stock check, put
  back exactly on removal). `"effects"` takes libraries there only.
- HMG-API writes the entries last inside the file's `libraries {}` and `effects {}` blocks,
  together with other mods' (the same name from two mods only if both say the same). A mod
  adds its own entries and never replaces or removes a stock one: a name or uuid the stock
  list has is refused. Removing the mod puts the stock file back byte for byte.
- Android's audio server reads the list when it starts: a change takes effect at the head
  unit's next start. HMG-API never restarts the audio server. If your mod offers that
  (to apply at once), do it only parked, never in reverse, and only when the owner asks.
- Your app attaches the effect as Android allows (`android.media.audiofx.AudioEffect`, on
  the output mix or a player's session) and sets its parameters.

**What an effect reaches.** Android Auto's music, Bluetooth audio and apps' sound: what
Android mixes. CarPlay, as far as we've seen, not: the CarPlay app's library can write to the
sound hardware directly (tinyalsa) or through Android (`AudioTrack`), and in the EV6 logs we
have, its music and Siri streams all opened the hardware directly, past Android's mixer. That's
not checked on other cars or for every kind of CarPlay audio yet. To process CarPlay audio, a
mod works in the CarPlay app instead: a native patch on `libCarPlayAudio.so` (`hooks.native`
or `hooks.native_sites`; overlapping regions with another mod's patch are a conflict), or its
own library loaded through the `framework.Runtime.loadLibrary` hook point. Navigation prompts
and calls take other paths too.

**Reverse stays stock.** In reverse the car lowers the volume and plays its parking beeps
through the amplifier (the car's audio service sends both to the MICOM), after any Android
effect, and the reverse camera app plays nothing through Android. So an effect can't take
them away. An effect that boosts the level still makes the lowered music louder than stock,
so keep boosts modest, or go flat in reverse (the `gear.park` reading says when the car is
out of P; a reverse reading isn't there yet).

**Test-loaded first.** Before your library goes in the list, HMG-API runs it once in a
throwaway process, the way the audio server would: it loads the library, checks its `AELI`
(tag, API 3), asks `get_descriptor` for each of your effects' uuids, then `create_effect`,
`EFFECT_CMD_INIT` and `release_effect`. If it crashes or doesn't answer within 10 seconds,
your mod's effects stay out of the list and are turned off, with the reason
(`/data/hmgapi/state/audio-effects-off.json`); the rest of the apply goes on. That matters:
a library that crashes the audio server while Android is still starting can restart the
whole head unit (the stock audio service fails on the server's restart), at every start. A
library that won't load or lacks an effect is only a warning, since the audio server skips
it the same way. A library that passed isn't run again until its bytes change. Installing
the mod again (an update) tries again. `hmgapid engine plan` runs the test-load too and says
what the apply would turn off, but keeps nothing. If HMG-API's own test-load can't start
(its library missing, say), that's a note, not your library's fault: nothing is kept, and the
guard still watches.

**The guard.** While an enabled mod has effects on, HMG-API runs its audio effects guard
(service `hmgapi audioguard`) from the head unit's start, before Android. A new audio server
process with a crash dump of `/system/bin/mediaserver` is a crash (a restart someone asked
for leaves no crash dump). If the dump's backtrace runs through your library, your mod's
effects go off at that first crash. Otherwise two crashes in one start, or two in the first
5 minutes of starts in a row (a crash then can restart the head unit, which would start a
count per start over), turn every mod's effects off. A crash that restarts the head unit
before the guard looks again (every 2 seconds) is counted at the next start, from its crash
dump. Either way the list is built again without them and the owner is told on screen; from
the next start the audio is stock. That step changes the effects list only, and keeps only
the effects of mods whose libraries are on the unit. If an apply is waiting (a trial, or one
a power cut stopped), it's recovered first, as at a start.
`hmgapid engine audio-effects` shows which mods have effects and whether they're on;
`hmgapid engine audio-effects on`, then Apply changes, turns them back on.

**The owner is told.** Installing a mod with `"effects"` shows a warning on the install
screen: its code runs inside Android's audio server.

The effects list's entries come from your mod; nothing of the car maker's goes in it.

## Buttons

```json
"input": [
  {"key": "custom", "press": "hold", "open": "dev.example.app/.Grid"},
  {"key": "ptt", "press": "short", "stock": "replace", "broadcast": "dev.example.app.ASSISTANT"},
  {"key": "mute", "press": "short", "broadcast": "dev.example.app.MUTED"},
  {"key": "tune_up", "press": "down", "broadcast": "dev.example.app.KNOB"}
]
```

- `press`:
  - `hold` (0.8 s): the way to give a button a shortcut. It always takes the car's
    own hold for that button; a shorter press still reaches the car, when it's
    released. On a star key (`custom`, `wheel_custom`), the short press stays what
    the owner picks in the car's star-key menu (mods can offer entries there), and
    the hold is a mod's.
  - `short`: one press, seen when it's released; the car still gets it unless
    `"stock": "replace"`. A replaced short press leaves the button's long press to
    the car: held 0.8 s, it goes on to the car (the voice button's long press is
    Android Auto's and CarPlay's assistant).
  - `down`: every press and repeat at once, watching only (knobs).
  - No double or triple presses: telling them apart from single presses would delay
    every press of the button, or the car would act on each one.
- `stock` (`short` only): `keep` (default: the car still does what the button
  does) or `replace` (the car doesn't, for that press).
- `send` (optional): `"<key> short|hold"`, a press HMG-API makes the car see instead
  (a remap; the binding takes its own press from the car). `release` (hold bindings
  only): a press sent when the hold ends. Car Check's voice choices use them: a short
  press sends the voice button's long press (the phone's assistant, which stays open);
  a hold that sends it and then a short press on release (push-to-talk: a short press
  ends the phone's assistant). Sent presses come from the pressed button's device.
- `when` (optional): the binding counts only while the mod's setting holds, the same
  rule as parts: `settings.<key>`, `!settings.<key>`, or `settings.<key>=<value>` for
  a choice. Let the owner pick which press you take, e.g. the voice button's short
  press or its hold (Car Check's `voice` setting); a change counts at the next Apply.
- What happens: `broadcast` (an action sent to your apps, extras `hmgapi.key`,
  `hmgapi.press`) and/or `open` (one of your activities).
- Two mods keeping the same press both get it. Two mods replacing the same press:
  one wins, the plan says which, and the owner can pick
  (`hmgapi.json` `overrides.input` `{"tune_enter hold": "<mod>"}`).
- `sos` and `power` can be watched, never replaced.

| Key | Where |
|---|---|
| `power` | head unit |
| `home` | head unit |
| `map` | head unit |
| `navi` | head unit |
| `radio` | head unit |
| `media` | head unit |
| `custom` | head unit (star) |
| `setup` | head unit |
| `phone` | head unit |
| `seek_up` | head unit |
| `seek_down` | head unit |
| `volume_up` | head unit and steering wheel |
| `volume_down` | head unit and steering wheel |
| `volume_knob_up`, `volume_knob_down` | head unit volume knob turned (EV6: its own codes; the wheel's are `volume_up`/`volume_down`) |
| `tune_up` | head unit (TUNE knob turned right) |
| `tune_down` | head unit (TUNE knob turned left) |
| `tune_enter` | head unit (TUNE knob pressed) |
| `apps` | head unit |
| `mymenu` | head unit |
| `info` | head unit |
| `dest` | head unit |
| `fmam` | head unit |
| `fm` | head unit |
| `am` | head unit |
| `xm` | head unit |
| `dmb` | head unit |
| `ev` | head unit |
| `nmode` | steering wheel (N models) |
| `mood_lamp` | head unit |
| `performance_gauge` | head unit |
| `channel_up` | steering wheel (seek up) |
| `channel_down` | steering wheel (seek down) |
| `mode` | steering wheel |
| `mute` | steering wheel |
| `ptt` | steering wheel (voice) |
| `ptt_rear` | rear seat |
| `wheel_custom` | steering wheel (star) |
| `call` | steering wheel |
| `connect` | overhead console (Kia Connect / Bluelink) |
| `poi` | overhead console |
| `sos` | overhead console (emergency call: watched only) |

A car without a button ignores bindings to it. The key names are the car's own
(`KeyEvent.KEYCODE_SHORTCUT_MAP` …), looked up on each car.

## Phone projection

```json
"projection": {
  "aa_density": 200,
  "aa_sensors": {"remove": ["speed"], "add": [23]},
  "aa_fuel_types": [10], "aa_ev_connectors": [4, 1],
  "aa_raw": true,
  "events": true
}
```

- `aa_density`: the DPI Android Auto lays out at (60-480; stock 240 on the wide
  screens), for every video setting, as AA DPI and aa-proxy-rs set it. One value
  for the unit: two mods asking differently is a conflict the owner settles
  (`overrides.projection {"aa_density": "<mod>"}`).
- `aa_sensors`: `remove: ["speed"]` doesn't offer the phone the speed sensor (no
  tap/scroll limit while moving; for every mod, the plan says so); `add` offers more
  sensor types (1-64). The stock library reads types up to 21. A type above 21 (23: EV
  energy model) needs your own recipe for Android Auto's library (below), and is
  offered only where it is in place.
- `aa_fuel_types`, `aa_ev_connectors`: instead of GPM's "unknown".
- `aa_raw`: your hook code sends raw sensor batches (`ProjectionHooks.sendRaw`,
  below). Needs your own recipe for Android Auto's library. The plan and the HMG-API
  app show it.
- `events`: your apps hear `hmgapi.intent.action.PROJECTION` with `event`
  `aa_connected`, `aa_disconnected`, `aa_navigation_focus` (value: who navigates),
  `aa_guidance` (1 active, 2 inactive, 3 rerouting) and `aa_navigation_message`
  (`type` 0x8006 destinations and charging stops, 0x8007 next turn distance and
  time; `data`: the message). Navigation messages come from the turn-by-turn
  library patch (the Wireless CarPlay/AA mod): require it to get them.

Settings apply through hooks when GPM starts, and every mod's asks are combined.

## Native patches

A mod patches a native library in an app's memory, never its file:

```json
"hooks": {
  "native": {"libautoreceiver_infobank.so": ["recipes/ev-sensor-48ee793a.recipe"]},
  "native_sites": {"libautoreceiver_infobank.so": ["recipes/ev-sensor.sites"]}
}
```

and calls `mod.nativePatch(app, "libautoreceiver_infobank.so")` in `appLoaded`. The
recipes are the mod's: HMG-API ships the mechanism, never a patch.

- **`native`**: fixed recipes (`tools/mkrecipe.py`, `tools/mkmemrecipe.py`), one per build
  of the library. The first whose stock bytes are in memory is applied.
- **`native_sites`** (HMG-API 2.0 and later): relocatable recipes, tried after every fixed
  one. Their offsets are found on the unit by what the code looks like. One recipe then
  works on every build whose code around the patch is the same, without a new release of the
  mod. Older HMG-API versions ignore the key, so keep a fixed recipe for them in `native`,
  or set the mod's `"hmgapi"` floor.

A relocatable recipe is a fixed one with sites (`hmgapi.engine.SiteFind`):

```
site v0 36 <md5> in AirPlayReceiverSessionStart   # a window found by its md5, in that function
verify v0 36                                      # its md5s are taken from the library
jump v0+0x10                                      # the beq.w there made a b.w, same target
```

- `site <name> <len> <md5> [mask <hex>] [in <function> | at sym:<function>+<off>]`: a
  window of the library found where exactly one window has that md5. A `mask` bit 0 is a
  wildcard byte (counted as 0). `in` searches only an exported function, `at` only that
  place (a symbol plus an offset, still checked by its md5). It compares 16 bytes at least.
- `verify <ref> <len>`, `patch <ref> <hex>`, `branch`, `rel32`, `segment`: as in a fixed
  recipe, with `<ref>` a `<site>+<off>` or `sym:<function>+<off>`.
- `jump <ref>` (a conditional `b<c>.w` made a `b.w`, same target), `bw <ref> <target>` and
  `bl <ref> <target>`: branches whose bytes are computed for each build.
- `built-for <md5>`: a plain offset is allowed only on that build.

Nothing is written unless all of this holds:
- every site matches exactly once;
- a plain patch writes no wildcard byte;
- a plain patch has no instruction whose target leaves its site (a branch, a literal load:
  those are `jump`/`bw`/`bl`, or the recipe is pinned with `built-for`);
- no site is in an exported function whose symbol says ARM code: the checks read Thumb-2,
  as these libraries are. Code no exported symbol covers is taken as Thumb, so a site
  outside every function must be in Thumb code;
- the bytes the resolver saw are the bytes in memory (`MemRecipe`'s verify, as for every recipe).

The engine finds the sites when a mod is installed, applied or turned on, and at every
start for a library that changed. It keeps the result by the recipe's and the library's md5
in `/data/hmgapi/public/sites/`. Sites with `in` or `at` are found right away; a whole-library
search runs in the background (`engine sites`), so an install or a switch never waits on it,
and its result is used from the apps' next start. A slow search never runs in the app.
When every site has `in` or `at`, an app that has no result yet finds the sites itself (it's
quick). Otherwise the patch waits for the engine, at the next start.

Making one: `tools/sitefind.py relocate <recipe> --lib <the stock library it was made from>`
turns a fixed recipe into a relocatable one. It:
- makes each site unique, inside its function where it can;
- writes branches as `jump`/`bw`/`bl`;
- names call targets by symbol or by a site of their own;
- pins (`built-for`) whatever still depends on where it is.

`tools/sitefind.py make <lib> <off> <len> --also <other builds>` makes a site with
wildcards where builds differ. `java -cp <sdk>/lib/hmgapi-engine.jar:<sdk>/test/hmgapi-engine-test.jar
hmgapi.engine.SiteFindTest --same <relocatable> <stock lib> <fixed recipe>` checks it comes
out as the fixed recipe on its own build. `--fuzz <n> <lib>...` checks random sites in your
libraries are found only where they are.

Added code written into a library's free space (a code cave) uses PC-relative calls and
can't move; put such code in a `segment` (`tools/mkmemrecipe.py`), with calls into the library
as `rel32 … sym:<function>`.
**Your own recipe for Android Auto's library.** HMG-API ships no native patch: they stay
in the mods. A type above 21 and raw sends need changes to
`libautoreceiver_infobank.so` that only your mod's recipes make: `hooks.native`, one per
build of the library, or `hooks.native_sites`, which find their own sites (#230); either
counts:

```json
"hooks": {"native": {"libautoreceiver_infobank.so": ["recipes/ev-sensor-48ee793a.recipe", "recipes/ev-sensor-dbfe7bd2.recipe"]}}
```

Call `mod.nativePatch(app, "libautoreceiver_infobank.so")` in `appLoaded` for GPM.
egmp-aa-ev's `ev-sensor-<build>.recipe` files are the example: they let the library read
sensor types up to 26, answer SUCCESS to the phone for a registered type above 21, and
turn `SensorSource.nativeReportDiagnosticsData` into a send of the whole message.
HMG-API checks only that one of your recipes for the library is in place, not what it
changes: without the `reportDiagnosticsData` change, `sendRaw` hands your bytes to the
library as a diagnostics report. Without
`hooks.native` or `hooks.native_sites` recipes for that library, `aa_raw` and types above 21 are left out, and
the plan says why. On a build none of your recipes fits, nothing is patched:
your types above 21 aren't offered, `rawReady(mod)` stays false, and the log says
`native patch libautoreceiver_infobank.so not applied`.

Two mods' recipes on the same bytes don't both go on: the one asked for first applies,
and the other's log says `not applied; <recipe>: conflict with <mod>'s <recipe>`. For
that other mod, `nativePatched` and `rawReady` stay false, and its types above 21 aren't
offered, even though the library is patched. Mods that patch the same sites should say
so in `"conflicts"`.

**From hook code** (GPM's process, `hmgapi.hook.ProjectionHooks`):

- `rawReady(mod)`: true while your mod is on and declares `aa_raw`, one of your recipes
  for `libautoreceiver_infobank.so` is in place, an Android Auto session is up, and this
  car's map has `androidauto.SensorSource.reportDiagnostics`.
- `sendRaw(mod, byte[] message)`: one sensor batch, the whole message with its type
  first (`80 03`, then the SensorBatch). True when handed to the library; false, and
  nothing sent, when not ready (the first time for a reason other than the session, your
  log says why). Other message types throw `IllegalArgumentException`. Safe from any
  thread: a send never overlaps the session's end. A session starts when
  `androidauto.SensorSource.init` returns true: `rawReady(mod)` is already true in your own
  after hook on it. It can end at any moment, so check the result of each send.
- `addNavigationListener(mod, listener)`: the navigation messages apps get as
  `aa_navigation_message` (`onNavigationMessage(type, data)`: 0x8006 or 0x8007),
  while your mod is on. Called on Android Auto's thread: return quickly. They come from
  the Wireless CarPlay/AA mod's library patch: require it.
- `mod.nativePatched(lib)` (`ModContext`): whether one of your own `hooks.native`
  recipes for `lib` is in place in this process (applied, already there, or built into
  that build of the library). False until the library is loaded, and false when another
  mod's recipe on the same bytes went on first.

## Network

```json
"network": {
  "rules": [
    {"chain": "input", "in": "hotspot", "proto": "tcp+udp",
     "ports": ["5000-5001", 5020, "6000-6003", 6011, 6020, 6030, 7000], "both_ways": true, "action": "accept"},
    {"chain": "input", "in": "hotspot", "proto": "icmpv6", "action": "accept"}
  ],
  "routes": [{"to": "10.8.0.0/24", "dev": "tun0", "table": 100}],
  "route_rules": [{"priority": 1000, "fwmark": 16, "table": 100}],
  "sysctl": {"net.ipv4.ip_forward": "1"}
}
```

Some cars run a whitelist firewall (the Ioniq 6: wireless CarPlay finds the car on the
hotspot, then every CarPlay connection is dropped, because the CarPlay ports are only
allowed on the wired link). A mod never runs `iptables` itself: it says what it needs,
and HMG-API's network keeper (`hmgapi net`, run by hmgapid as root) puts it in, checks
it every 10 s, puts back what the stock firewall or a Wi-Fi restart took away, and
takes it all out when the mod is turned off or removed (the stock value of every
sysctl comes back).

- **rules**: `table` filter (default), nat (IPv4 only) or mangle; `chain` input,
  output, forward (filter), prerouting, postrouting, output (nat and mangle); `in` /
  `out` an interface (`rmnet+` for all of them) or `hotspot` (wlan0, from/to the
  hotspot's own addresses only: 192.168.0.0/24 and link-local fe80::/10; iPhones use
  IPv6 link-local for CarPlay); `from` / `to` `hotspot` or an address/prefix; `ip` 4, 6
  or both (default); `proto` tcp, udp, tcp+udp, icmp, icmpv6 or all; `ports`
  (destination) and `source_ports`, numbers or `"a-b"`; `both_ways` (the ports as
  source too, as the stock wired CarPlay rules do); `icmp_type`; `state` (new,
  established, related, invalid); `action` accept, drop, reject, return,
  `log:<prefix>`, `mark:<n>` (mangle), masquerade, `snat:<address>` (nat postrouting),
  `dnat:<address[:port]>`, `redirect:<port>` (nat prerouting or output); `when`
  (`settings.<key>`, as for parts). Every field is checked: there is no free-form
  iptables text.
- Each rule goes in HMG-API's own chain (`HMGAPI_IN`, `HMGAPI_OUT`, `HMGAPI_FWD`,
  `HMGAPI_PRE`, `HMGAPI_POST`, ...), which the stock chain jumps to **first**, so a mod's
  rule is checked before the car's own.
- **routes**: `to` (or `default`), `dev` (or `hotspot`), `via`, `metric`, `table` (main
  or 1-252). **route_rules**: `priority` (100-32765, one per rule), `fwmark`, `from`,
  `to`, `iif`, `table`. **sysctl**: `net.*` keys, whole numbers.
- **What needs the owner's yes:** accept/drop rules on the hotspot (input from it,
  output to it) go in as they are. Anything else (another interface, forward, nat,
  mangle, routes, sysctls) can reach the car's own network (the modem, the internal
  link), so the plan shows it as left out with a warning until the owner adds the mod
  to `overrides.allow_network` in `hmgapi.json`.
- Mods' rules go in mod order; `overrides.network_order: ["<mod>", ...]` puts some
  first. Where two mods match the same traffic differently, the plan says whose rule
  comes first.
- The Car Report includes the unit's firewall (the stock service and script, every
  rule and counter), routes and the packets the firewall logged as dropped, so a car
  that blocks something can be fixed from its report.
- By hand: `hmgapid sh 'sh /data/hmgapi/state/net.sh once'` checks once;
  `.../net.sh down` takes everything out. The keeper's log:
  `/data/hmgapi/logs/hmgapi/net.log`.

## Internet: home Wi-Fi, never the car's mobile data

A mod never uses the car's cellular link (`rmnet`), DNS lookups included. Its apps (by
uid) and its services (hmgapid runs them with HMG-API's group 2950 or 2951 as their
effective group) are refused there by the network keeper, and their lookups can't reach
the car's DNS servers: an app's go through `wlan0` in netd (no servers there unless home Wi-Fi is up), a service's run in its own
process (`ANDROID_DNS_MODE=local`). The owner can let one mod use mobile data anyway, at
their own risk: `"overrides": {"allow_cellular": ["<mod>"]}` in `hmgapi.json` (the plan
warns).

For internet, a mod asks for **home Wi-Fi**:

```json
"wifi": {"home": true}
```

With the owner's switch on (HMG-API app, Settings > Wi-Fi; it turns the car's own Wi-Fi
client feature on: one file, a restart), the head unit joins the owner's home network **while
the car is off**: switched off for 30 s (its screen goes dark with it, and the stock apps end
projection then), or `parked` (car events), whichever comes first. Then the hotspot wireless
CarPlay and Android Auto use goes off and the car's own Wi-Fi client joins; the moment the car
is switched on again, the client goes off and the hotspot comes back as it was. (A client
next to the hotspot, on a second interface, didn't hold up on these units' Wi-Fi driver.)
While joined, the traffic of the mods that ask (their apps, and their services) goes through
home Wi-Fi; the car's own stays on mobile data. A mod that asks while the switch is off has no
internet (the plan says so). IPv4 only for now. HMG-API itself checks its catalogue and
updates this way (`Catalog`), each time home Wi-Fi comes up.

How it's routed, for a mod that wants to know: its packets are marked (`0x2951`) and go out by
table 95 (home Wi-Fi's default; an unreachable default while home Wi-Fi is down), masqueraded
to `wlan0`'s address; anything marked never leaves on `rmnet` (checked after the reroute,
`mangle POSTROUTING`). A service's own lookups (its resolver asks 127.0.0.1:53) are redirected
to home Wi-Fi's DNS server. A root service may also mark its own sockets (`SO_MARK` 0x2951) so
their route is table 95's from the start; it should bind them to `wlan0` too (`SO_BINDTODEVICE`)
and give up if either is refused, as HMG-API's own downloads do: with the mark alone, a socket
uses the main table (mobile data) until the network keeper's fwmark rule is in.

- Check before a download: `HmgApi.homeWifiUp()`, or `HmgApi.homeWifi()`
  (`{"state": "up", "rssi": -61, "freq": 2437}`; `state` up, waiting (the car is on),
  searching, nonetworks, stock (the car's own Wi-Fi settings have the Wi-Fi), off). It never
  gives the network's name. Car events' `parked` is a good moment to start one; switching the
  car on ends it (the client goes off).
- On request: the HMG-API app's "Connect now" (`hmgapid wifi now [minutes]`, `wifi back`)
  switches the same way with the car on, in P only (wireless CarPlay and Android Auto are off
  meanwhile); it ends on "back", out of P, a restart, or after the minutes (30 by default, at
  most 240; `0`: no time limit, until out of P).
  It's how HMG-API's updater is meant to get online later.
- The networks: in Android's own Wi-Fi config, added and forgotten in the HMG-API app (typing
  a key needs P; the page lists what home Wi-Fi saw while parked). Keys are never in a log or
  Car Report.
- The keeper: `hmgapi wifi` (`/data/hmgapi/state/wifi.sh`), its log
  `/data/hmgapi/logs/hmgapi/wifi.log`; routing table 95, rule priority 900, mark 0x2951.

## Bluetooth Low Energy

```json
"ble": {"central": true}
```

Gen5W's Bluetooth app ships with Android's `BluetoothGattService` turned off in its
resources, so `BluetoothAdapter.startLeScan` and `BluetoothDevice.connectGatt` do
nothing even though the Broadcom controller supports BLE alongside Classic Bluetooth.
With the owner's **Bluetooth LE (testing)** switch turned on (HMG-API app, Settings >
Vehicle > Bluetooth LE (testing), `hmgapid allow ble on`, or `"ble": true` in
`hmgapi.json`, plus a restart; **off by default** in 2.0), HMG-API opens `@hmgapi-ble`
inside `com.android.bluetooth` even before a BLE mod is enabled (so Car Reports can query
`CONTROLLER` to record the Bluetooth chip, while the native Bluedroid HCI hook attaches
only when the first session opens). While the switch is off, HMG-API runs no BLE code in
`com.android.bluetooth` (ordinary mod hooks and live state still run normally): a mod
declaring `"ble"` still installs and runs, the plan and Car Report show a warning,
`Ble.available()` returns `false`, and `Ble.connect(...)` throws an `IOException` saying
BLE is off by owner setting:

```java
Ble ble = Ble.connect(new Ble.SimpleListener() {
    @Override public void onAdvertisement(Ble.AdvRecord adv) {
        if ("BVM02".equals(adv.localName)) {
            ble.stopScan();
            ble.connectDevice(adv.mac, adv.addrType, "fff0");
        }
    }
    @Override public void onGattReady(String mac, int mtu) {
        ble.enableNotifications(mac, "fff1");
    }
    @Override public void onCharacteristicChanged(String mac, String uuid, byte[] value) {
        // notification or indication payload
    }
});
ble.startScan();
```

- **Coexistence:** only LE events and tracked LE connection handles are handled by
  HMG-API; Classic Bluetooth handles, L2CAP packet credits and command credits pass
  through to stock Bluedroid, so HFP calls, A2DP music and CarPlay/Android Auto
  pairing aren't disturbed. Controller `LE_Host_Support` is enabled only while an
  open BLE session is active and restored to its prior setting when the last session
  closes, and the native filter returns to a pass-through. Turning Bluetooth off closes
  open `Ble` clients with `closeReason() == "BT_OFF"` and re-attaches cleanly on the
  next session once Bluetooth is back on.
- **Shared across mods:** several mods can scan and hold connections at the same time
  (up to four peripherals at once on controllers with dedicated LE ACL buffers;
  active scan uses a 33% duty cycle for audio coexistence and pauses briefly while a
  connection is opening).
- **GATT operations** (`hmgapi.client.Ble`, bundled from `hmgapi-client.jar`):
  16-bit and 128-bit service/characteristic/CCCD discovery (`connectDevice`, optional
  service UUID filter), `requestMtu` (23–517 bytes, fragmented over 27-byte LE ACL
  frames), `readCharacteristic`, `readCharacteristicBlob`, `readLongCharacteristic`,
  `writeCharacteristic` (with or without response), `protectCharacteristic` (refuses
  writes to a read-only attribute on that link), `enableNotifications`,
  `enableIndications` and `disableNotifications`.
- **Who may connect:** your mod's own apps (`"apps"`, matched by UID) and
  `"services"` (matched by `hmgapid` session ID), while the mod is enabled. Turning
  the mod off closes its BLE sessions (`closeReason() == "MOD_DISABLED"`) and
  disconnects its peripherals at once without touching other mods. Anyone else's
  connection is closed straight away (so `Ble.available()` is false for them).
- **Limits:** each connection runs in the Bluetooth process, so a mod gets at most 3 at
  once (8 across all mods): its session plus a short `available()` or status check. The
  first line must come within 5 s. A session runs at most 4 commands at once with 16
  waiting; past that a command is answered `ERR BUSY`, so wait for results before
  sending more.

## Files and settings that several mods share

- **Feature flags:** `"feature_flags": ["com.hkmc.software.connectivity.carplay_wireless"]`.
  HMG-API writes the same permissions file for every mod that asks and comments out
  its `featurexml.cfg` line; it stays while any mod wants it.
- **Base state (HMG-API's own, no mod needed):** on every unit with Wi-Fi (the Broadcom
  driver, its firmware and `hostapd` in `/system`), HMG-API itself turns on the Wi-Fi
  hotspot feature and the Wi-Fi client feature below, the same changes a mod would ask for.
  So a mod no longer needs `"wifi": {"hotspot": true}` or `{"client": true}` just to have
  Wi-Fi, and `"features": ["hmgapi.wifi"]` in `"system"` is met on a unit where the chip
  hasn't been seen yet. Asking anyway is fine (shared, nothing changes), and keeps the mod
  working for an owner who has turned the base state off (HMG-API app, Settings > Wi-Fi, or
  `hmgapi.json` `"base": false`).
  The wireless CarPlay and Android Auto features are not part of it: those stay with the
  mod (`feature_flags`).
- **Wi-Fi client:** `"wifi": {"client": true}` (the `android.hardware.wifi` feature
  and `persist.wifi.state=3`, as Tilepad's toggle does); any number of mods can ask. The
  stock client and the hotspot don't run together (the stock Wi-Fi stack ignores the
  client switch while the hotspot is up); for internet, ask for home Wi-Fi instead (above),
  which switches between them while parked.
- **Wi-Fi hotspot:** `"wifi": {"hotspot": true}`: the stock hotspot feature
  (`com.hkmc.software.wifihotspot`), without which the unit never powers its Wi-Fi chip.
  Korean units and some US trims ship without it, or delete it at boot from
  `featurexml.cfg`. Where the stock file is there, HMG-API only comments out its
  `featurexml.cfg` line; where it isn't, HMG-API's own file goes in. Shared by every mod
  that asks (and the base state), and back to stock when nothing does. Both asks can go together.
  A mod that asks for the hotspot and lists `"features": ["hmgapi.wifi"]` in `"system"`
  also runs on a unit where the chip hasn't been seen yet but its driver, firmware and
  `com.hkmc.software.wifi.module` feature are there (`hmgapi.wifi.unpowered`): the mod
  turns it on. Once the chip has shown on SDIO, it's `hmgapi.wifi` for every mod. The
  Car Report's `unit.wifi` says which: `seen`, `stock hotspot`, `unpowered` or `none`.
- **Projection AP:** `"wifi": {"projection": true}`: HMG-API brings up the access point
  wireless CarPlay and Android Auto join (HKMC's connectivity AP, apMode 2) as soon as
  Android's Wi-Fi service is there, once each boot, so it's up before the phone's Bluetooth
  reconnects. Some builds' stock apps never start it for Android Auto (the US Sorento PHEV
  on 260507, #314), and they don't look again when it comes up later. It comes with
  `"hotspot": true`. It's left alone when it's already up (in either mode), while a Wi-Fi
  client is on (the car's own, or home Wi-Fi's while parked, which brings it back itself),
  and once it's been up this boot: if the car turns it off later, that's the car's choice.
  The keeper checks Android's Wi-Fi state, waits out transitions, and lets a saved Wi-Fi
  client restore at boot.
  The name and key are the ones the phone is told (HMG-API's projection AP hook, rc.5).
  A QuickBoot resume is the same boot, so the keeper checks again after a suspend too.
  A mod never starts the AP itself. HMG-API does it in two places: the Wi-Fi keeper
  (`hmgapi wifi`, from boot; its log `/data/hmgapi/logs/hmgapi/wifi.log`), and, for a mod
  attaching a phone right now, `hmgapi.hook.Wifi.projectionAp(context, "<mod>")` in the
  mod's app process (from 1.1.0-rc.8). That one starts the AP in mode 2 as the stock apps
  do, even over a plain hotspot or the car's own Wi-Fi client, since a phone is connecting;
  only home Wi-Fi keeps the radio while parked. It returns false when it left the radio
  alone or failed, and logs either way.
- **`media_codecs.xml` by codec name** (patches.json):
  `{"type": "codecs", "path": "/system/etc/media_codecs.xml", "stock": "any",
  "remove": ["OMX.google.h264.decoder"], "add": [{"name": "OMX.google.vp9.decoder",
  "type": "video/x-vnd.on2.vp9", "kind": "decoder"}]}`. Added codecs go last
  (lowest priority); comments are never touched; one mod adding what another
  removes is a conflict, with the reason.
- **Audio effects** (patches.json): see Audio effects below.
- **File modes** (patches.json): a change's `"mode"` (`"644"`, `"755"`; no setuid,
  setgid or sticky bits) is the mode the file is written with. Without one, a file
  keeps the mode, owner and SELinux label it had before HMG-API first wrote it; a
  new file gets 644 root:root (root:shell under `/system/bin` and `/system/xbin`).
  A **new** file under `/system/bin` or `/system/xbin` must give a `"mode"` (`"755"`
  for a program), or it's refused. Restore and rollback put back each file's own
  mode, owner and label.
- **List settings** (enabled keyboards): `{"type": "setting", "namespace": "secure",
  "key": "enabled_input_methods", "add": ["org.pocketworkstation.pckeyboard/.LatinIME"]}`
  (separator `:` by default). Every mod's entries on top of the stock list; the stock
  list comes back when none wants any.
- **Decided on the unit:** `"probe": {"script": "probe.sh"}` (or a jar and class)
  prints `{"changes": [...]}` (`codecs` changes, `add`s of the mod's own files). It
  runs once per mod version and firmware, against the unit as it was, and its
  answer is kept; `engine probe <mod>` runs it again. This is Codec Patch's
  "probe, then decide".
- **Rear camera turns:** `"vehicle": {"commands": ["rear_camera"]}`, then
  `vehicle-do rear_camera take|release` before and after opening the camera; one mod
  at a time, freed when it's turned off. The car's reverse view always comes first
  (`com.hkmc.intent.action.CAMERA_APP_START`, the gear). It's coordination only: no
  mod hooks the camera app or its service (see Safety functions).

## Vehicle commands

`"vehicle": {"commands": ["charge_door", "seat_heat"]}`, then `hmgapid vehicle-do
charge_door open` or `api.command("seat_heat", "driver", "low")`, without root. Each command keeps the guard its
review gave it (park only, one holder of the ambient light, conditioning stopped
when its mod is turned off ...): the list, arguments and guards are in
`vehicle-commands.md`.

`guide_lines on|off` keeps the lines' stock state on disk (`state/guide-lines.stock`)
before the first change. So they go back to stock on `restore`, when the mod is turned
off, and also after a restart of the vehicle service or the head unit while the mod
held them, or after the mod's removal. The vehicle service keeps running until they're
back, retrying until the car's camera service answers. HMG-API's uninstall puts them
back too.

## Car events

A mod that keeps something running (a phone session, a recording, a connection) can put
it away when the driver parks and leaves, and before the head unit shuts down, instead of
being cut off mid-way:

```json
"car_events": {
  "parked":   {"script": "bin/park.sh"},
  "unparked": {},
  "shutdown": {"script": "bin/off.sh", "user": "system"},
  "wake":     {}
}
```

| Event | When |
|---|---|
| `parked` | the car is off, in P, and by the owner's rule: a door opened and then all four closed (the default: the driver got out), all four are closed, or they've been closed for a minute or five (Settings > Vehicle > "When the car is parked"; `hmgapid park-rule door\|closed\|<10-1800 s>`). Once per stop. No door status from the car: no `parked` |
| `unparked` | the car is switched on again after `parked`, before the head unit shut down: bring back what you put away |
| `shutdown` | the head unit is about to shut down (the car's own system off). Scripts get 6 s; the car goes on after 10 s whatever happens |
| `wake` | the head unit came back from a QuickBoot suspend: apps and services kept running through the off, so bring back what `parked` or `shutdown` put away |

Each event reaches the mod three ways, all at once:

- **its script**, with the event as `$1`: a service of the mod's named `on-<event>` (start
  `manual`, no restart), so it runs as its `"user"` (root by default; `system`, `app`),
  with the services' environment, and its output is in `hmgapid service-log on-<event>`.
  It gets 60 s (6 s for `shutdown`), then it's stopped. The mod can't have a service of
  its own by that name.
- **its apps**: an ordered broadcast `hmgapi.intent.action.CAR_EVENT`, extra `event`
  (`HmgApi.ACTION_CAR_EVENT`, `EXTRA_EVENT`, `EVENT_*` in the client). Declare the receiver
  with `android:permission="android.permission.DEVICE_POWER"` so only HMG-API can send it,
  and use `goAsync()` for anything longer than a moment.
- **its hooks**, in each app process they run in: `mod.onCarEvent(app, listener)` in
  `appLoaded`. The listener runs off the app's main thread (post to the app's own thread
  for its objects), only for the events the mod asked for and only while it's on; HMG-API
  waits up to 5 s per process.

HMG-API waits for all three to finish (or their time to run out) before it sends the
next event (`shutdown` doesn't wait for a `parked` still running), and at `shutdown`
before it tells the car it's done. It only holds a shutdown up while an
enabled mod asks for `shutdown`. The vehicle service always runs (HMG-API's own gear check
before a restart or an install reads `gear.park` through it). `hmgapid service-log hmgapi vehicle` says what it saw (power, doors) and what
each event did.

## Packaging

```
tools/mkmodpkg.sh my-mod <your key>
```

A mod that needs another lists it in `"requires"` (`"wireless-carplay-aa >=2.1.0"`, or
`{"id": "wireless-carplay-aa", "version": ">=2.1.0"}`).

`"nemesis_conflicts"` (a list of NEMESIS package ids) was for the NEMESIS package HMG-API
1.x made of a mod. 2.0 makes none, so the field is ignored; a mod that still has it
installs as before.

Your key (`java -cp out/engine-host hmgapi.engine.Signing keygen <file>`) signs every
version. The mod's id comes with a UUID made from it, and only packages signed
with the same key update it. Owners install from a USB stick (`HMGAPI/updates/`)
or adb.

HMG-API ships a trusted author list (`maps/authors.json`, by author key UUID). A
mod from a key that isn't listed still installs, with a warning to the owner. To
be listed, add your mod to the community catalogue (`catalog/`, `tools/catalog.py
add`; see the wiki's Making mods page): the same pull request lists your key. An
optional `"repo": "https://…"` in `mod.json` is the link the catalogue shows for
your source. Keep your key private and backed up: a lost key
means a new UUID, and owners would have to remove the old mod before installing
yours again.

### Moving to a new key

A mod can move to a new author key without owners removing it, as long as you still
have the old key (a lost key can't be handed over). The old key signs a short
statement, `key-handover.json` at the top of your mod folder, naming the mod and the
key that comes next:

```
java -cp <sdk>/lib/hmgapi-engine.jar hmgapi.engine.Signing keygen new.key
java -cp <sdk>/lib/hmgapi-engine.jar hmgapi.engine.Signing handover <mod folder> old.key new.key.pub
```

Commit `key-handover.json`, sign the next release with the new key, and set
`"hmgapi"` to the HMG-API release that first reads handovers or newer (an older head
unit refuses an update by another key, whatever the file says). Then:

- An installed copy signed by the old key takes the update: the install checks that
  each step of `key-handover.json` is signed by the key it leaves, and that the steps
  lead from the installed key to the one the release is signed with. It says the key
  moved. From then on only the new key updates the mod; the old key no longer does.
- Keep `key-handover.json` in every later release, so a car that skipped the first
  one still follows. A second move adds a step (`handover <mod folder> new.key
  newer.key.pub`); the file chains them.
- In the catalogue, `tools/catalog.py add` takes the new key when the zip hands the
  old one over, lists it in `maps/authors.json`, and records the old one in the
  entry's `"key_from"`. CI checks the handover in the download. A key change is never
  a plain version bump, so a maintainer merges it.
- A new key isn't on older HMG-API releases' trusted author list, but that only
  matters for a first install: updates follow the handover.
- Nobody else can move your mod: a handover only counts when the installed key signed
  it, and it names one mod id.

### Updates from your own releases

A mod the catalogue doesn't list (installed from USB or adb, private, or waiting for
its catalogue PR) still gets updates over home Wi-Fi when its `mod.json` has
`"repo": "https://github.com/<owner>/<repo>"`. The head unit checks that repo's GitHub
releases (one API call per repo, at most every 6 hours) and offers the newest one
that is newer than what's installed, in the Updates tab, saying where it came from:

- Tag releases `vX.Y.Z` (or `vX.Y.Z-beta.N`, marked as a pre-release). An owner on a
  final version gets finals; an owner on a pre-release gets that mod's pre-releases too.
- Attach the signed zip as `<id>-<version>.zip` or `<id>-v<version>.zip`, or name your
  own pattern in `mod.json`: `"release_asset": "my-mod-v{version}.zip"` (needed when one
  release carries several mods).
- A `SHA256SUMS` asset is optional. Without it, GitHub's digest of the asset is checked,
  if it has one.
- Only your key updates your mod: a release signed with another key, a zip whose
  `mod.json` isn't the tag's id and version, or one over 64 MB is never taken.

For a listed mod the catalogue stays the source. It follows your releases by itself:
HMG-API's Catalogue updates workflow opens the version bump for each new final release
within the hour, and it merges itself once CI passes. The owner can choose its releases
instead (a test build from a fork), or turn updates off, on the mod's page
(`hmgapid engine update-source <id> catalogue | releases | off | default`).
HMG-API's maintainers can stop a version for both sources in `catalog/withdrawn.json`.

## Building a mod outside this repo

A mod in its own repository builds with the HMG-API mod SDK, `hmgapi-mod-sdk-<version>.zip`
on each HMG-API release from 1.1.0, its betas and release candidates included (or `./build.sh sdk` here, into `out/dist`). Put the
mod in its own folder (`my-mod/mod.json`), with `README.md`, `LICENSE` and
`.github/` at the repository root: everything in the mod folder but `build.sh`,
`test.sh`, `src`, `tools` and `native` goes into the package. The folder is usually
named by the mod's id, but needn't be: the id is always `mod.json`'s `"id"`.

Pin the SDK in `hmgapi-sdk.json` at the root, and call HMG-API's mod workflow from
`.github/workflows/ci.yml` (`jobs: mod: uses: Open-HMG/HMG-API/.github/workflows/mod.yml@<same pin>`):

| Pin | `hmgapi-sdk.json` | Workflow at |
|---|---|---|
| a commit (between releases) | `{"ref": "<HMG-API commit SHA>"}`: built from that commit | `@<that SHA>` |
| a release (from 1.1.0-beta.1) | `{"version": "1.1.0", "sha256": "<the zip's, from SHA256SUMS>"}` | `@v1.1.0` |

The workflow checks the mod's `"hmgapi"` floor (at or below the SDK; every
`hooks.points` entry in that release's points), builds it (into `out/build/<id>`), runs its
`test.sh` and `tools/*/test.sh` (with that build in `HMGAPI_MOD_BUILD`), checks its scripts,
and packages that build with a throwaway key. Your
release workflow signs with your own key. A new hook point is a HMG-API pull request
first (`docs/mod-repos.md`, section 4).

`build-mod.sh` builds `hooks.jar` from `src/` and the app from `app/`. Anything else the
package needs (a service's jar, a native binary, files made from others) comes from the
mod's own build step: an executable `build.sh` in the mod folder (`chmod +x`, and
`git update-index --chmod=+x`; one that isn't executable is skipped, with a warning).
`build-mod.sh` runs it last, as `sh <mod>/build.sh <out dir>` (SDKs after 1.1.0-rc.2; older
ones run it only in `mkmodpkg.sh`, on the package's folder):

- `<out dir>` is an absolute path, and already holds the mod's `*.json`, `hooks.jar` and
  the APK, nothing else from the folder. Whatever the script writes there goes into the
  package, over the folder's own file at the same path: a `hooks.jar` built its own way,
  a script edited at build time. It can't take one of the folder's files out.
- It runs from the directory `build-mod.sh` was run in (the repository root in the
  workflow), so it finds its own folder with `$(dirname "$0")`.
- It gets `HMGAPI_SDK`, `HMGAPI_CP` (HMG-API's runtime, compile only), `HMGAPI_CLIENT`
  (`hmgapi-client.jar`, for a service or app to bundle), `HMGAPI_MOD_CP`, `ANDROID_JAR`,
  `D8` and `BT` (the build-tools folder).
- Its sources stay out of the package: in `tools/` or outside the mod folder. Not in
  `src/` if `build.sh` builds `hooks.jar` itself: `build-mod.sh` compiles `src/` alone
  first, with nothing but HMG-API and `stubs/` on the class path.

`mkmodpkg.sh` packages the mod folder with the build on top: from `HMGAPI_MOD_BUILD`
(as the workflow does, so the package is what the tests saw), or it runs `build-mod.sh`
itself.

A `build.sh` written for older SDKs: their `mkmodpkg.sh` ran it on the package's folder, a
copy of the whole mod folder (`scripts/` and all), and `build-mod.sh` didn't run it. Now it
gets `build-mod.sh`'s out dir, which has no copy of the folder's other files. One that only
adds files (hmgapi-adbd's `files/hmgapi-adbd`) works as it is. One that changed a file of
the folder in place (a script, an asset) now finds nothing there to change: have it read
the folder's file and write the changed one to the same path in `<out dir>` instead, for
example `mkdir -p "$1/scripts" && sed 's/x/y/' "$(dirname "$0")/scripts/a.sh" > "$1/scripts/a.sh"`. For example, a service jar with `hmgapi-client.jar` inside, from `tools/relay/src`:

```
#!/bin/sh
set -e
W=$(mktemp -d); trap 'rm -rf "$W"' EXIT
(cd "$W" && jar xf "$HMGAPI_CLIENT" hmgapi)
javac --release 8 -cp "$ANDROID_JAR:$HMGAPI_CLIENT" -d "$W" $(find "$(dirname "$0")/tools/relay/src" -name '*.java')
"$D8" --release --min-api 19 --lib "$ANDROID_JAR" --output "$1/relay.jar" $(find "$W" -name '*.class')
```

A mod whose `build.sh` compiles native code can ask for an Android NDK with
`with: ndk: "<version>"`, as `sdkmanager` names it (hmgapi-adbd: `21.4.7075529`, r21e).
The workflow installs it before the build, with `NDK` and `ANDROID_NDK_HOME` pointing at it.

On your machine, with the SDK unpacked in `$HMGAPI_SDK` and the Android SDK in
`ANDROID_HOME`, `hmgapi-mod` runs the whole loop from the repository's root:

```
$HMGAPI_SDK/bin/hmgapi-mod new my-mod --name "My mod"   # my-mod/, hmgapi-sdk.json, CI
$HMGAPI_SDK/bin/hmgapi-mod build                        # out/build/my-mod
$HMGAPI_SDK/bin/hmgapi-mod check                        # the "hmgapi" floor, points, scripts
$HMGAPI_SDK/bin/hmgapi-mod test                         # build, deps, my-mod/test.sh
$HMGAPI_SDK/bin/hmgapi-mod package --key ~/keys/me.key  # out/packages, out/dist (NEMESIS)
$HMGAPI_SDK/bin/hmgapi-mod install --adb                # on the head unit, then it restarts
$HMGAPI_SDK/bin/hmgapi-mod logs my-mod
$HMGAPI_SDK/bin/hmgapi-mod settings set my-mod my-settings.json
```

Your author key: `java -cp $HMGAPI_SDK/lib/hmgapi-engine.jar hmgapi.engine.Signing keygen <file>`,
kept out of the repository. `deps` gets each mod your `"requires"` names from HMG-API's
catalogue (`catalog/`): the download, checked against the entry's SHA-256 and signed by its
author key, which must be on HMG-API's author list; cached in `.hmgapi/deps`. A required
mod's pre-release isn't in the catalogue: pin it in `hmgapi-deps.txt` at the root,
`<id> <version> <url> <sha256>`, from a release of that mod's own repository. `test` passes
the folders to your `test.sh` in `HMGAPI_MOD_DEPS`, for `plan_test` (below).

`install --adb` pushes `out/packages/<id>-<version>.zip`, runs `hmgapid engine install` and
`engine apply`, waits for adb to come back (an apply can restart adbd: then it asks
`engine status` how the apply went), and restarts the head unit (`--no-reboot` to skip).
`logs` reads HMG-API's log file, as logcat holds only seconds on these units. `settings set`
pushes the file and reads it on the unit: JSON written through a shell command line loses
its quotes. Each takes `--dry-run`, which prints the adb commands and runs none.

The same steps by hand, which is what `hmgapi-mod` runs (`my-mod` is the folder, `<id>` its
`mod.json` id):

```
$HMGAPI_SDK/bin/build-mod.sh my-mod out/build/<id>
HMGAPI_SDK=$HMGAPI_SDK HMGAPI_MOD_BUILD=$PWD/out/build/<id> sh my-mod/test.sh
$HMGAPI_SDK/bin/check-scripts.sh my-mod
HMGAPI_MOD_BUILD=$PWD/out/build/<id> $HMGAPI_SDK/bin/mkmodpkg.sh my-mod <your key>
```

A `test.sh` sources `$HMGAPI_SDK/test/lib.sh` for `check`, `has`, `eng` (the engine on
your machine, on a fake head unit in `$R`) and `tree`. `mods/examples/hello/test.sh` is
the template. The README in the SDK lists the rest.

`plan_test` (in the same `lib.sh`) runs your mod through `engine plan` on a fake head unit
for each car its `"system"` names that HMG-API has a hook map for (the SDK carries the
maps): no problems in the plan, the `"system"` takes the unit, HMG-API uses the car's
map, every point in `hooks.points` is mapped there, your hooks load, which points you
share with other mods, and your native recipes (`hooks.native`) stay clear of the
recipes of the mods you require for the same library build. Give it your mod's folder
and the folder of each mod in `"requires"` (each with its `mod.json` and the files it
names, such as recipes; no build needed):

```
. "$HMGAPI_SDK/test/lib.sh"
plan_test "$(dirname "$0")" ../other-mod/other-mod
exit $fail
```

The `test.sh` that `hmgapi-mod new` writes takes them from `HMGAPI_MOD_DEPS` (set by
`hmgapi-mod test`), or runs `hmgapi-mod deps` itself (HMG-API's mod workflow, in CI).

A unit there has stand-ins, not the car's files, so file changes (`patches.json`) are
left to the stock-file tests below. `PLAN_POINTS` adds points your code reads by name
(through `Points`) to the mapped check; `HMGAPI_MAPS` uses another HMG-API's `maps/`.

A test that needs a car's stock files gets them from `car_tree` (and `car_prop`), and
skips without them; never a path of your own. `tools/cars.py test --mods <your repo>`
in an HMG-API checkout then runs your tests on every stock tree you have
([car-trees.md](car-trees.md)), one car at a time, with that car in `HMGAPI_CAR`:

```
S=$(car_tree) || { echo "no stock tree (skipped)"; exit 0; }
PRODUCT=$(car_prop ro.build.product)
```
