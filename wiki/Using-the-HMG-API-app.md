# Using the HMG-API app

Open **HMG-API** from the app menu (or put it on a ★ key).

**No HMG-API tile in the app menu?** The tile and the ★ choice are added by HMG-API's
hooks, so a car without a hook map yet doesn't get them. After an install or update the
app opens once by itself at the first restart (with the car in P); otherwise, over adb:
`adb shell "hmgapid sh 'sh /data/hmgapi/open.sh'"` (it installs the app first if it's
missing).

## The top bar

- **Status**: whether HMG-API's hooks are on for your car, **Safe mode: mods off**, **Changes not applied**
  (switches or settings saved but not applied yet) and **Restart needed** (a mod with
  code was turned on or off, or a setting that takes effect at the next start).
- **Apply changes**: shows a plan of everything that will change, then applies it.
- **Check USB updates**: HMG-API releases and mod packages in `HMGAPI/updates/` on a USB stick.
- **Restart unit**.

## Mods

![Mods](images/mods.png)

Every installed mod, with its state:

| Colour | Meaning |
|---|---|
| 🟢 green | on and running |
| 🟡 yellow | a conflict: two mods replace the same thing, or one says it can't run with the other; turn one off |
| 🔴 red | not running on this car (it needs a hook point your car's map doesn't have yet), a mod it needs is missing or off, or an error. It says why; a [Car Report](Car-Report) helps get a missing hook point added |
| ⚪ grey | off |

Pick a mod for its switch, its settings, its log (HMG-API's lines for it and its
services' output) and **Remove**. A mod that does more alongside another one lists it
there ("Works with …"), with what it adds and whether that one is on.

## Settings

![Settings](images/settings.png)

- **Vehicle**: HMG-API asks you before a mod's first use of a car command (seat
  heat, charge door, ambient light…), once per mod and command. Giving back what a
  mod took never asks. Also the startup notice and ambient light switches.
- **Updates**: over-the-air updates (blocked by default, so an update can't replace
  what HMG-API and your mods depend on; USB and dealer updates still work).
- **Phone projection**: what mods change in Android Auto and CarPlay.
- **Hook map**: your car's map, a check of it, mapping your car from its own software,
  and trying maps that haven't been checked on a car yet.
- **Safe mode**: every mod off at once without removing anything (no mod's hooks,
  services, apps or network rules), to see whether a mod is behind a problem. HMG-API and
  the app stay on; the top bar says "Safe mode: mods off" while it's on. HMG-API turns it
  on by itself if Android keeps failing to start with mods. See
  [Troubleshooting](Troubleshooting#stuck-on-the-boot-animation-no-home-screen-or-an-app-keeps-crashing).
- **About**.

## Car Report

![Car Report](images/report.png)

See [Car Report](Car-Report).

## Logs

![Logs](images/logs.png)

HMG-API's log since the head unit started: everything, HMG-API itself, mods, or only
warnings and errors.

## Apply changes: the plan

Switching a mod on or off and changing its settings are saved at once, and many mods
pick the change up right away. Anything that changes files waits for **Apply
changes**, which first shows the plan, for example:

```
app      dev.example.player (app/Player.apk) [player]
service  dashcam/recorder as root, at boot, restarted if it stops [dashcam]
vehicle  reads gear.park, speed [dashcam]
vehicle  may charge_door (gear in P; once every 5 s) [chargeport]
button   map hold (instead of the car's) -> tells its app dev.example.OPEN_DOOR [chargeport]
panel    "Battery" (dev.example/.BatteryWidget) in the side panel [battery]
projection Android Auto density 200 [aadpi]
```

`problem` lines are things HMG-API won't do, with the reason. Nothing else is
affected. If the plan says a restart is needed, the app offers it.
