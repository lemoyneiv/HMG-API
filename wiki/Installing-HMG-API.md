# Installing HMG-API

Takes about 10 minutes. Park the car and keep it on (the head unit restarts once).

**Which download?** Get it from the [Releases](https://github.com/Open-HMG/HMG-API/releases) page:

| You have | Use | Steps |
|---|---|---|
| Nothing installed, no computer | `hmgapi-<version>-usb.zip` | [USB stick](#usb-stick) |
| NEMESIS | uninstall it first | [Moving from NEMESIS](#moving-from-nemesis) |
| HMG-API already, and a computer with adb | `hmgapi-<version>-adb.zip` | [adb](#adb) |

Both install the same thing, and [uninstalling](Uninstalling) puts every file back
exactly as it was.

**Put the car in P first, and keep it there until the install is done and the head unit
has restarted.** Shifting into reverse while an install runs can cut it off half done.
Once HMG-API is installed it checks the gear itself: restarts, applying changes and
updates only start in P (on a car that gives no gear reading, the app asks you first).
Uninstalling always runs, so you can always get back to stock.

## USB stick

1. Unzip `hmgapi-<version>-usb.zip` onto an empty USB stick (FAT32), at the top level.
2. Plug the stick into the car's USB port.
3. Open **Engineering Mode → USB Copy → DSP → Update OTA**.
   The screen shows "HMG-API … installing", then "HMG-API installed, restarting".
   Error 684 on the OTA screen afterwards is expected: nothing is undone.
4. Take the stick out once the head unit has restarted.

What happened is written to `HMGAPI/install.log` on the stick.

## Moving from NEMESIS

HMG-API isn't installed alongside NEMESIS: the two take different approaches to the
same core files. On a unit with NEMESIS, the USB stick stops before changing anything
and says so.

**NEMESIS only (no HMG-API yet):**

1. In **NEMESIS Manager**, uninstall NEMESIS (**Wipe NEMESIS**).
2. Restart the head unit.
3. Install HMG-API with the [USB stick](#usb-stick).

**HMG-API 1.x and NEMESIS together:** update HMG-API first (the USB stick or the app's
**Check USB updates**, as before; units that already have HMG-API still get updates).
Then uninstall NEMESIS in NEMESIS Manager (**Wipe NEMESIS**) and restart. HMG-API and
its mods stay installed, including mods you installed through NEMESIS: they were
HMG-API mods all along, and only their NEMESIS listings go. Update HMG-API before the
wipe: an older HMG-API is uninstalled along with NEMESIS.

**A mod you only have as a NEMESIS package download:** see
[Installing and removing mods](Installing-and-removing-mods#a-mod-you-have-as-a-nemesis-package).

## adb

```
unzip hmgapi-<version>-adb.zip
```
```
cd hmgapi-<version>-adb
```
```
./hmgapi-adb.sh install
```

Then restart the head unit. This updates or uninstalls an HMG-API that's already
installed (it uses HMG-API's own root); a first install is the [USB stick](#usb-stick)'s.

## After installing

After the first restart, the HMG-API app opens once by itself (with the car in P), so
you can see its status.

**No HMG-API tile in the app menu?** The tile and the ★ choice are added by HMG-API's
hooks, so a car without a hook map yet doesn't get them. Over adb, open the app with
`adb shell "hmgapid sh 'sh /data/hmgapi/open.sh'"` (it installs the app first if it's
missing).

Open **HMG-API** from the app menu (or put it on a ★ key). The bar at the top says
whether HMG-API's hooks are on for your car:

- **Hooks on**: everything works. Add mods ([Installing and removing mods](Installing-and-removing-mods)).
- **Hooks off for this car**: HMG-API still works (mods' files, settings, apps and
  services), but mods that change the car's own apps wait for your car's hook map.
  Make a [Car Report](Car-Report) and send it: that's what's needed to add your car.

**Wi-Fi is turned on for mods.** On every head unit with Wi-Fi, HMG-API turns on the car's
Wi-Fi hotspot feature (some cars ship with it off, so the Wi-Fi chip never powers up) and
makes the car's own Wi-Fi client available. Nothing connects until you or a mod use it.
Uninstalling puts both back as they were. To keep Wi-Fi as the car had it, turn off
**HMG-API → Settings → Wi-Fi → Turn on the car's Wi-Fi** (then apply and restart); mods that
need Wi-Fi may then not work.

A USB stick left in the port can start wired Android Auto and keep wireless from
connecting, so take it out after installing.
