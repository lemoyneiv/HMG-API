# Changelog

## Unreleased

- **A base state for every car (#528).** On every head unit with Wi-Fi, HMG-API now turns on
  the Wi-Fi hotspot feature (without it the unit never powers its Wi-Fi chip: Korean builds and
  the older generic Kia and Hyundai builds) and the Wi-Fi client feature itself, at install,
  whether or not a mod asks. They are the same changes mods ask for (`"wifi": {"hotspot"}`,
  `{"client"}`), shared with any mod that does, and undone at uninstall. The client feature
  only makes the client available; it stays off until the owner turns it on. Wireless CarPlay
  and Android Auto stay with the wireless mod. On by default; the HMG-API app's Settings > Wi-Fi
  ("Turn on the car's Wi-Fi") or `hmgapi.json` `"base": false` turns it off, with a warning in the plan. Tested off-car only.
- **Creta Electric India 260902** (`SU2IEV.IND`): a map from stock files, 380 of 408 hook
  points. The 28 not found are this build's obfuscated button settings (27 ★-key points) and
  split-screen check (`isSupportViewId` is now `M`); the recipes find them by name. HMG-API
  1.1.0's on-car mapper agrees on all 364 points it found, with the same 18 file md5s. The
  367 points the map had before release/2.0's EV and sensor points passed `verify-map` on the
  car. The 13 newer ones come out the same from the stock files but haven't been checked on
  the car yet, so the map is `mapped` (the car checks it before hooking) until a new Car
  Report.

- **The stock copy is on storage before the wrapper goes in.** The installer makes
  `app_process.hmgapi-stock` under a new name, and the kernel can keep a new file's data in
  memory for up to ~30 s; the wrapper then goes over `app_process` (or `.real`), which reaches
  storage at once. A hard reset (Reset pinhole, power loss) in the seconds before the
  install's final `sync` could leave the wrapper running an empty stock copy: no zygote, and
  no stock `app_process` left on `/system`. The install now runs `sync` as soon as the stock
  copy is made. The uninstall was already safe (stock goes back over existing files, then
  `sync`). The same gap in NEMESIS 1.17's `app_process.real` was reported to NEMESIS.
  Tested off-car only.
- **The Car Report no longer carries the unit's mobile-data address.** Its iptables dump only had
  MAC addresses taken out, and Android's own chains (`st_mangle_EXEMPT`) hold the unit's
  current mobile-data address and its carrier's servers. The rules are now scrubbed like the
  routes: public and carrier-NAT addresses become `a.b.x.x`, private ones and everything else in
  the rules stay.
- **A fresh install's Settings → Phone projection no longer shows an error.** The page read
  `/data/hmgapi/public/state.json`, which HMG-API writes at the first mod change or Apply, so
  before then it said "Can't read HMG-API's state: … ENOENT". With no file it now says no mod
  changes phone projection, as it does with mods that don't. The USB folder announcer skips
  a missing file the same way instead of logging a warning. Seen on a 2022 Ioniq 5 (NEEV.USA,
  260903) right after a USB install; the fix is tested off-car only (not compiled here).
- **Every catalogue mod is checked against the engine before a release** (`tools/mod-compat.sh`,
  the Mod compatibility workflow): each mod's listed release is downloaded (checked against the
  catalogue's sha256), installed, planned and removed on a made-up head unit, and its hook points
  must be ones this HMG-API has. On PRs and pushes that change the engine, the hook points or the
  catalogue, weekly, and on demand.
- **Mods made for 1.x install on 2.x.** 2.x keeps 1.x's mod API, so a mod whose `"hmgapi"`
  range stops before 2.0 (`"^1.0.0"`, `"<2.0.0"`) installs and loads as on 1.x's newest; the
  plan notes it. A range that leaves out newer 1.x releases too (`"~1.1.0"`) still doesn't.
- **Mods' native recipes can find their own sites** (`hooks.native_sites`, next to
  `hooks.native`). A site is a window of the library found by its md5, optionally with
  wildcard bytes, inside an exported function or at a symbol plus an offset. It is used
  only on a unique match. The engine resolves it into an ordinary recipe for the library
  the unit has, keeps the result by the recipe's and the library's md5, and the usual
  check of the bytes in memory runs before anything is written. A mod's recipe then keeps
  working on a new build of the library, with no new release, as long as the code around
  the patch is the same. Branches whose bytes depend on the build are `jump`, `bw` and `bl`.
  A plain patch holding such an instruction is refused unless the recipe is pinned to its
  build, and so is a site in ARM code (the checks read Thumb-2). A whole-library search
  runs in the background, never holding up an install or a switch. The recipes stay the
  mods': HMG-API ships the mechanism. `tools/sitefind.py`
  (also in the mod SDK) turns a fixed recipe into a relocatable one and makes sites. Tested
  off the car only, on stock CarPlay libraries and NEMESIS's `libautoreceiver_infobank.so`
  build: the Wireless CarPlay/AA and EGMP Android Auto EV recipes come out the same, and the
  matcher never matched once in a wrong place under fuzzing.
- **The gear reading works on cars without a map.** HMG-API read "in P" through the hook map,
  so a car with no map had no gear reading. The reading now falls back to the car's own system
  service (`com.hkmc.micom.system`, `getGearPStatus`), which needs no map, hook or patched file.
  The vehicle service (`hmgapid vehicle gear.park`) takes the transaction number from the car's
  own framework (`ISystemService.Stub.TRANSACTION_getGearPStatus`), so on a build without it
  there is no reading and no other call is made. `lib.sh`'s `stock_gear_park` gives the reading
  to the installer and boot scripts even when the vehicle service isn't running, only on builds
  whose `automotive.odex` md5 is on its list: the 25 builds whose maps come from stock files,
  each checked to have 36 there. No reading counts as "not in P" everywhere.
- **HMG-API isn't installed alongside NEMESIS.** On a unit with NEMESIS (its binary, its app
  or its LivePatch script at `app_process`), a new install stops before anything changes, on
  every route, and the USB stick's toast says why. A unit that already has HMG-API on it (from
  an older release, or left by an older uninstall under NEMESIS 1.17) is still updated and
  repaired, so the #397 rescue keeps working. The head unit's factory `nemesis` service slot
  isn't NEMESIS.
- **A Car Report is enough to mark a car's map verified.** Its `verify_map` now carries the
  map's stock-file md5s and the product, as `map-check.json` does, and
  `tools/mark-verified.py` takes the report itself. A report from before this carries no record
  of which map files its check ran against, so it isn't accepted: the car runs the map check
  again and sends a new report (the product alone may still come from the report's `unit`).
- **A root service can read its own settings** (`HmgApi.settings()`, `saveSettings()`): the
  daemon sees such a service as root, so the client names its mod (`HMGAPI_MOD`).
- **New hook point `dipo.service.reset_usb`** (with its class, `dipo.service`): DipoService's
  `resetUSB()`, which power-cycles the USB port through the micom (`requestVBusOffOn`) about
  6 s after a CarPlay session starts. It is part of the wired handshake. A mod that runs a
  wireless session over a USB Wi-Fi adapter on that port can skip it while its own session is
  attached (#372).
- **Catalogue:** Battery Watchdog 0.8.0 (zpoon), with its author key.
- The Creta Electric in India (`SU2IEV.IND` 260430) is checked on a car, with all 393 hook
  points (#325). Its map is now made from the car's stock files: the 354 points of the Car
  Report map come out the same, and the 39 newer ones are found. `hmgapid engine verify-map`
  passed on the car for all of them.
- **A failed apply is rolled back at once.** When a rename, a dexopt, a remount or a copy
  failed part-way, /system stayed half-applied (one library new, the next stock, an app's
  odex deleted) until the next start, and every other engine command was refused. Now the
  same run puts every file and setting back, last changed first, deletes its temp files
  (`*.hmgapi-new`, `stage/`), and starts the apps it stopped. Only a power cut, a killed
  engine or a rollback that fails too leaves the journal for the next start (`engine recover`).
- **Apps stopped during an apply always come back.** The apps whose files change (GPM,
  DiPO, iAP2, navigation, BtSettings) are `pm disable`d for the swap, and Android keeps them
  off across restarts. The list lived only in memory, so a power cut (the driver's door, the
  battery saver) or a killed engine left them off for good. It's now written to the journal
  and `state/held.txt` before any is stopped; `engine recover` starts them again, and at boot,
  once Android is up, `engine release-held` does (only with no unfinished apply left, so they
  never run on half-changed files). Android itself (`framework-res.apk`), persistent apps
  (`packages.xml`), OTAClient and apps that were off already are never stopped; an app
  `pm` won't stop keeps running, as before.
- **File modes, owners and SELinux labels are kept.** Every file was written, restored and
  rolled back as 644 root:root, whatever it was: uninstalling a mod that patched a binary in
  `/system/bin` put the stock one back unable to run. Each file's own mode, owner and label
  are now read before HMG-API first writes it and put back on restore and rollback; a change
  with no `"mode"` keeps them. A new file under `/system/bin` or `/system/xbin` with no `"mode"`
  is refused. Files recorded by an earlier HMG-API get Android's defaults on restore (755
  root:shell in `/system/bin` and `/system/xbin`, 644 root:root elsewhere).
  Tested off-car only.
- **Home Wi-Fi joins on cars whose Wi-Fi library checks a checksum** (Ioniq 5 US 260507). The
  stock library starts the car's Wi-Fi client only if `wpa_supplicant_crc32.conf` holds the
  CRC-32 of `wpa_supplicant.conf`; HMG-API's saved networks didn't update it, so the client
  never started ("Wi-Fi will not be enabled") and home Wi-Fi stayed "searching". Adding or
  forgetting a network now updates it, and it's checked before each switch to home Wi-Fi.
  A first network no longer needs `printf` (not on the unit): the config starts from the car's
  own template, and the whole text is built before the one write that sets Android's owner and
  mode. A checksum that can't be written (its `chown` or `chmod` failing) is said in the
  keeper's log and in the answer to adding or forgetting a network, instead of home Wi-Fi only
  staying "searching".
- **Mods' connections over home Wi-Fi are no longer refused** (Ioniq 5 US 260507). The block
  that keeps mods off mobile data was in `filter OUTPUT`, where `-o` is the route a packet had
  before HMG-API's mark moved it to home Wi-Fi: every connection that started on the main
  table (mobile data) was refused. With home Wi-Fi on, the block now runs after the move
  (`mangle POSTROUTING`, `HMGAPI_HOMECELL`: nothing marked for home Wi-Fi leaves on `rmnet`, nor
  the home group's or the home apps' traffic by owner, so the block holds if the mark rule is lost),
  and table 95 holds an unreachable default while home Wi-Fi is down, so marked traffic never
  falls through to mobile data. IPv6, and everything with home Wi-Fi off, stays refused as before.
  The keeper builds the home Wi-Fi rules (the post-reroute block, the mark, masquerade, table 95
  and the fwmark rule) before the IPv4 home REJECTs leave, and fills the cellular chain before
  OUTPUT jumps to it; its check also looks for the DROPs inside `HMGAPI_HOMECELL`. (Repairing
  the rules still takes them out for a moment, as before.) Home Wi-Fi off
  and the uninstaller take table 95's unreachable default out.
- **Mods' services can look names up on home Wi-Fi** (Ioniq 5 US 260507). Their resolver
  (`ANDROID_DNS_MODE=local`) has no servers in the service's process and asks 127.0.0.1;
  HMG-API's redirect to home Wi-Fi's DNS server kept that source address, so no query left the
  unit. While home Wi-Fi is up, `route_localnet` is on for `wlan0` (the queries are
  masqueraded) and, for 127.x on `wlan0`, only the DNS server's answers (its address, port 53)
  get in (`HMGAPI_HOMELO`). The guard is checked on every pass, not only when the lease changes,
  and put back first in INPUT after the stock firewall reloads; `route_localnet` is on only
  while it's there.
- **HMG-API's own HTTPS** (`/data/hmgapi/lib/libhmgapi_fetch.so`, `core/fetch`): Android 4.4's
  Java TLS can't reach GitHub, so the engine uses the unit's own `libssl.so` (TLS 1.2), on a
  socket marked for home Wi-Fi only, with its own DNS lookup on home Wi-Fi's server. Tested
  first as a mod on an Ioniq 5 US 260507 (HMG-API rc.10): the catalogue and three packages
  over home Wi-Fi, each with its SHA-256. Each socket has home Wi-Fi's mark and is bound to
  `wlan0`, or the call fails (never an unmarked socket on the main table's mobile data, even
  before the fwmark rule is in), with 20 s send and receive timeouts (connect, the handshake,
  each read). The DNS server comes from home Wi-Fi's lease (there only while its route is up,
  not a leftover `dhcp.wlan0.dns1`), asked on the same kind of socket. An answer the server
  didn't end with a TLS close counts only when its Content-Length or last chunk says it is
  whole; chunk sizes are hex digits only (a negative one passed the cap), and a broken body
  leaves no `.part`. Each call has its own answer file, opened `O_EXCL` and `O_NOFOLLOW`.
- Fix installation on NEMESIS 1.17.1/1.17.2 when LivePatch keeps a destination
  directory read-only (#477): bypass the farm during install and uninstall, with
  an ordinary-remount fallback for older NEMESIS. Check all destination directories
  before installing runtime files. Reinstalling the fixed package completes an
  incomplete install; package and USB uninstall can remove its leftovers too.
  Older media retain a newer on-unit uninstaller, and failed remounts restore
  the LivePatch farms before reporting failure.
- **A hook map for the US Kia EV6 on 260903** (`maps/kia/ev6/usa/260903`): all 393 hook points,
  from the stock files of the official 260903 update. An owner's 2022 EV6 on 260903 has the same
  files (18 of 18) and its own mapper found the same 393 points, identical. Before it, that car
  had no map, so hooks stayed off and the HMG-API tile didn't appear.
- **Optional requirements.** A `"requires"` entry in object form can say
  `"optional": true` (and `"adds"`: what it brings): the mod loads after that one when
  it's there, may use its API, and runs without it otherwise, never turned off for it.
  `engine plan` says what a mod runs without, and the HMG-API app lists the mods it
  works with on its page, with what each adds and whether it's on. HMG-API before 2.0
  reads such an entry as a plain requirement.
- **`ModContext.modOn(id)`**: whether another mod is installed, turned on and loaded in
  this process, following the owner's switches, so hook code no longer reads
  `/data/hmgapi/public/state.json` itself.
- **EV readings for routing and charging** (#45):
  - `hv.energy`, the usable energy left (Wh), and `hv.capacity_nominal`;
  - `range` as the cluster shows it (km);
  - the AC and DC charge limits (`charge.target_ac`, `charge.target_dc`) and the car's DC charge time estimate (`charge.minutes_dc`);
  - live power drawn by climate control, the electronics and the battery's compressor (`aux.*`, W);
  - `drive_mode`, pushed by body control and never asked for (asking can show the drive mode pop-up).

  Nine new framework hook points, mapped on the US Ioniq 5 260507. On other cars they're listed missing until mapped, and their readings answer `-`. Range and `hv.battery_temp_min` now share one cluster battery info request every 2 s at most. (docs/mod-reference.md, "Vehicle readings")

- **Hook points for EV mods** (#46):
  - `gpm.sensor_source.shutdown`, Android Auto's sensor service ending (before its native object is freed);
  - `gpm.sensor_source.report_diagnostics`, the native send a library recipe can repoint for raw sensor data;
  - `framework.datc_service.vr_climate_status` and `framework.datc_service.is_unit_celsius`, climate control's state.

  Mapped on the US Ioniq 5 260507 and listed missing elsewhere. HMG-API's own Android Auto
  settings and events (density, sensors, fuel and connector types, projection events) now
  need only the seven points they hook, so a car missing these new ones keeps them.
  (docs/hook-points.md)
- **Raw Android Auto sensor data from hook code** (#44). An EV mod no longer calls
  `SensorSource` by name. Its library recipes stay its own: HMG-API ships no native patch.
  - `"projection": {"aa_raw": true}` declares that the mod's hook code sends raw sensor
    batches. It needs the mod's own `hooks.native` (or `hooks.native_sites`) recipe for
    `libautoreceiver_infobank.so` (egmp-aa-ev's `ev-sensor-<build>.recipe` are the
    example), and the plan and the HMG-API app show it;
  - `ProjectionHooks.sendRaw(mod, message)` sends one sensor batch (`80 03`, then the
    SensorBatch), and `ProjectionHooks.rawReady(mod)` says whether it can: the mod
    declares `aa_raw`, one of its recipes for that library is in place, and a session is
    up. A send never overlaps the session's end;
  - a sensor type above 21 in `aa_sensors` `add` (the stock library reads up to 21) needs
    the mod's own recipe for that library, and is offered only where it is in place;
  - `ModContext.nativePatched(lib)` says whether one of the mod's own `hooks.native`
    recipes is in place. A second mod's recipe on the same bytes isn't applied, so it's
    false for that mod;
  - `ProjectionHooks.addNavigationListener` gives hook code the 0x8006/0x8007 navigation
    messages apps get as `aa_navigation_message`.
  (docs/mod-reference.md, Phone projection)
- **An already patched library reads "already patched".** A memory recipe region that is
  only checked (the same before and after) counted as stock only, so a library that
  already had the patches, such as a file patched by another package, read as "not this
  library's stock bytes". It now counts as both.
- **Mod SDK: a plan test for mods, with HMG-API's hook maps in the SDK.** The SDK now carries
  `maps/`, and `test/lib.sh` has `plan_test <mod> [<required mod>...]`: for each car the
  mod's `"system"` names that has a map, it makes a fake head unit (stand-ins for the stock
  files, no car files) with the mod and the mods it requires, and runs `engine plan` as
  that car. It checks that the plan has no problems, the `"system"` takes the unit, every
  hook point the mod declares is mapped, its hooks load, which points it shares with other
  mods, and that its native recipes stay clear of a required mod's recipes for the same
  library build. Mod repos no longer need HMG-API's source for its maps.
- **Mod SDK: `hmgapi-mod`, a mod's whole loop in one command.** The SDK's `bin/hmgapi-mod` wraps its
  tools: `new` (a mod folder, its test, the SDK pin and CI), `build`, `check`, `test`
  (with the plan test), `package` (the signed and the NEMESIS package), and `deps`, which
  gets the mods `"requires"` names from HMG-API's catalogue, checks each download's SHA-256
  and author key, and caches it. On a head unit over adb: `install --adb` (install, apply,
  wait for adb after adbd's restart, restart the unit), `logs` (HMG-API's log file, not
  logcat's few seconds) and `settings get|set` (pushed as a file, so the JSON keeps its
  quotes); each with `--dry-run`.

## 1.1.0 (2026-11-28)

1.1.0-rc.10's code: only the version, this heading and the release notes changed. It is the
last release checked with NEMESIS (1.17.1, on a car with rc.10); HMG-API is separating from
NEMESIS (Discussion #444), and later releases aren't checked against it. Everything new since
1.0.2 is in the entries below, from 1.1.0-beta.1 to 1.1.0-rc.10.

**Tested on:** 2023 Hyundai Ioniq 5, US, head unit software 260507, NEMESIS 1.16.9.
On-car check on 2026-11-28 using signed test build `test-release-110-1` (commit `cdfd4f4`):
HMG-API and bundled mods updated successfully; the Manager app, wireless connection and ADB
were confirmed working.

**Bundled mods:** Wireless CarPlay + Android Auto 2.2.0 (2.2.0-rc.9's code), ADB 1.0.1
(1.0.1-rc.1's code), NEMESIS in the app menu.

## 1.1.0-rc.10 (2026-11-25)

- **No owner-facing way to force an unknown `app_process`, for now.** An empty `HMGAPI/FORCE`
  file on the USB stick no longer forces the USB install or the NEMESIS package, and the
  refusals no longer say how to force: an `app_process` not in `stock.txt` is refused with
  nothing changed (install and uninstall). The refusal says HMG-API hasn't checked that build
  yet and asks the owner to open an issue with the line, the car and its head unit software;
  the USB installer's toast says the same in short. The build then goes into `stock.txt`. Forcing past that check is how #397's unit lost its last stock file.
  The override stays in the scripts for maintainers (over adb), and the stick file's lines are
  commented out, not deleted, to put back later. Tested off-car only.
- **The stock `app_process` list names what it covers** (`install/common/stock.txt`). It held one
  line, labelled "Kia EV6 US 260507". That one md5 is the stock `app_process` of every Gen5W
  system image checked so far: HMC, ECOHMC, KMC and ECOKMC for the US and Canada (260206, 260507,
  260903) and KMC and ECOHMC for Korea (260902). So cars on those builds were already taken for
  stock; the label said otherwise. The file now says which builds were checked and which
  weren't (Genesis, India, some Korean images, the newer Hyundai and Kia images). Nothing the
  installer does changes.
- **Updating over an older release installed with `HMGAPI/FORCE` on NEMESIS 1.17 no longer
  stops Android from starting** (#397, a Korean 2020 K5). Releases before #396 refused NEMESIS
  1.17's LivePatch script at `app_process` as an unknown build (md5
  `f0fa894f6898c28850bfcebfb8db69d0`); forcing them kept that script as HMG-API's stock copy and
  backup, and the stock binary stayed only in `app_process.real`. rc.9 took that for an update
  and wrote its wrapper over `.real`: the wrapper ran NEMESIS's script, the script ran the
  wrapper, and no zygote started, with no stock `app_process` left on the unit. Now a stock copy
  that is NEMESIS's script means installing again from `.real` (a known stock build, or forced),
  as a new install that keeps the engine's backups; the backup is taken again when it's the
  script; with no stock binary in `.real` the install is refused even when forced. The install
  checks the stock copy once more before any wrapper is written, and the uninstall never puts the
  script or a wrapper back as stock, even forced. Tested off-car (the K5's sequence reproduced
  with rc.9's scripts, then fixed); not on a car.
- **The same repair when NEMESIS was uninstalled after the forced install** (#406 review).
  NEMESIS's uninstall moves `app_process.real` back to `app_process`, so the stock binary is
  there and the stock copy and backup are still its script. The install looked only in `.real`
  and refused, which left the older release's own uninstall as the one way out: that asks for
  `HMGAPI_FORCE` and then writes the script over `app_process` with NEMESIS gone. Now it installs
  again from `app_process`.
- **A stock `app_process` must be a binary, and a backup must be the bytes it was copied from**
  (#406 review). The install and the uninstall share one check (`lib.sh`, `not_stock`): an HMG-API
  wrapper, NEMESIS's script, any other script, an empty file and a missing one are all refused,
  forced or not, so an empty `app_process.real` or another tool's script is never kept as the
  stock copy. The backup is copied beside its name, checked and renamed, so an install that fails
  or is cut off there no longer leaves a short file that the next install keeps and a forced
  uninstall puts into `app_process.real`; a short one from an earlier release is taken again,
  and the uninstall puts back the stock copy the wrapper runs instead. That check now runs before
  anything on `/system` is written. On a unit rc.9 already broke, the uninstall no longer says to
  install again first (the install refuses the same unit): it says no stock `app_process` is
  left and what that takes. Tested off-car only (sh and dash); not on a car.
- **A test that tries every order of events** (`tools/zygote-orders.py`,
  `install/common/orders-test.sh`). It runs the real install and uninstall scripts, this tree's
  and 1.0.2's, rc.8's and rc.9's from their tags, on a made-up head unit through every order of
  installs, forced installs, uninstalls, restarts, NEMESIS 1.17 installed and uninstalled, firmware
  installs and factory resets, and installs with a copy cut off, and follows what the zygote start
  would run after each. With rc.9's scripts it finds #397's K5 three events in, and the same
  mistake by other roads; it fails when this tree's install or uninstall is the step that leaves
  no zygote. `ORDERS_FULL=1` goes seven events deep, for before a release.

## 1.1.0-rc.9 (2026-11-24)

- **The missing-stock-copy rescue works for every HMG-API version, and can't be forced
  past** (#398 review). #399 recognised the leftover wrapper by this release's md5, which
  rc.6 to rc.8 share; rc.5 and older ship other bytes, so their units were refused, and the
  refusal suggested `HMGAPI/FORCE`. Forcing then took the old wrapper for an unknown stock
  build, deleted HMG-API's stock backup as an old firmware's and kept the wrapper as the
  "stock" copy, leaving no stock `app_process` on the unit for #397's stick. Now any HMG-API
  wrapper (each version names `app_process.hmgapi-stock`) without its stock copy is rescued
  from the backup the same way, before `HMGAPI_FORCE` is looked at, and refused with a
  pointer to #397 when there's no backup. Tested off-car; not on a car.
- **A factory reset no longer leaves HMG-API with a wrapper for a stock backup, and a forced
  install can't keep a wrapper as the stock copy** (#400 review). A head-unit factory reset
  wipes `/data/hmgapi` (its stock backups) while HMG-API stays on `/system`. Reinstalling then
  took the missing backup from `app_process`, HMG-API's own wrapper, so the uninstall refused
  ever after. With an older wrapper on `/system` the install refused it as an unknown build and
  suggested `HMGAPI/FORCE`, and forcing copied that wrapper over the stock copy: the wrapper then
  ran itself and Android couldn't start. Now any HMG-API wrapper with its stock copy there is an
  update, a missing backup comes from the stock copy, a backup that is a wrapper is taken again,
  and a stock copy that is a wrapper is refused even when forced.

- **Installing puts back a missing stock copy of `app_process` instead of taking it for an
  update** (#398 review). HMG-API's zygote wrapper is the same bytes from release to release,
  so after an older uninstall on NEMESIS 1.17 and one restart, `app_process.real` was still
  that wrapper with `app_process.hmgapi-stock` gone, and installing again took it for an
  update: it never made the stock copy, said "installed", and the next restart couldn't start
  Android. Now the install counts as an update only when the stock copy is there. Our wrapper
  without one gets it back from `/data/hmgapi/stock` (a plain uninstall keeps it) when that's
  a known stock build, checked by md5; with no usable backup (uninstalled with `--purge`) the
  install refuses, changes nothing, and points to #397. The same holds without NEMESIS.
  Tested off-car (`install-test.sh`, with the wrapper byte-identical to the installed one);
  not on a car.

- **HMG-API works under NEMESIS 1.17's LivePatch, and uninstalling no longer stops Android
  from starting there.** NEMESIS 1.17 puts its own script at `/system/bin/app_process`
  (its watchdog writes it again on every boot, LivePatch package or not) and runs
  `app_process.real`, which holds the binary it found there first: stock, or HMG-API's
  wrapper. The installer and uninstaller only knew `app_process`, so on such a unit:
  - uninstalling put the stock binary over NEMESIS's script and deleted
    `app_process.hmgapi-stock`. The next boot worked; then NEMESIS's script came back,
    `.real` was still HMG-API's wrapper, its stock copy was gone, and the zygote could not
    start on any later boot (no safe mode helps: the chain is the same). Getting out needs
    adb and a stock `app_process`.
  - an update wrote the new wrapper where NEMESIS overwrote it at the next boot (`.real`
    kept the old one);
  - with NEMESIS 1.17 there first, the install refused (`app_process` isn't a known stock
    build).

  Now both recognise NEMESIS's script (`# NEMESIS LivePatch` on its second line,
  `lib.sh` `zygote_files`) and work on `app_process.real` instead: the wrapper goes there,
  the stock bytes it held are the backup and `app_process.hmgapi-stock`, and the uninstall
  puts them back there. NEMESIS's script is left alone. When an older HMG-API's update or
  uninstall wrote over NEMESIS's script before the next boot (so `.real` still holds an
  older wrapper), both files get the wrapper, or both the stock bytes: whatever the next
  boot runs ends at stock. That also rescues a unit an older uninstall left this way, if
  this release is installed before it restarts. Without NEMESIS's script nothing
  changes. Mods can't change `app_process.real` (`Engine.HMGAPI_OWNED`). The uninstall
  that runs is the one saved at install, so **on NEMESIS 1.17, update HMG-API to this
  release before uninstalling it.** Tested off-car (`install/common/install-test.sh`:
  HMG-API then NEMESIS, NEMESIS then HMG-API, an update between, NEMESIS's boot after
  each step); not yet on a car.

## 1.1.0-rc.8 (2026-11-20)

- **Comes with wireless CarPlay + Android Auto 2.2.0-rc.9** (it needs this RC): #91's fix (an iPhone
  can be picked again after an Android phone) and the projection AP from HMG-API.
- **hmgapid takes its version from Engine.java** at build (#370): a release sets it in one place.
- **HMG-API brings up the projection AP for mods that ask** (`"wifi": {"projection": true}`).
  On some builds nothing starts the access point wireless Android Auto joins (apMode 2): on a
  US Sorento PHEV (MQ4PHEV 260507, #314) Android Auto saw no AP when the phone's Bluetooth
  came back, never sent the phone the Wi-Fi details, and didn't try again later. HMG-API's
  Wi-Fi keeper now starts it from boot, as soon as Android's Wi-Fi service is there, once each
  boot, with the name and key the phone is told (the rc.5 hook). It's left alone when it's
  already up, while a Wi-Fi client is on (the car's own, or home Wi-Fi's), and after its first
  start that boot. Bringing Wi-Fi up is HMG-API's job now, not a mod's. The keeper (`hmgapi
  wifi`) starts from boot instead of after Android, home Wi-Fi included. The ask brings the
  hotspot feature with it.
  - **Back after QuickBoot:** a QuickBoot resume is the same boot, so the keeper also
    checks the AP again when the head unit comes back from a suspend.
  - **A mod attaching a phone asks again:** `hmgapi.hook.Wifi.projectionAp(context, who)`
    starts the AP right then, the way the stock apps do, if the car turned it off since,
    a plain hotspot is on, or the car's own Wi-Fi client has the radio. Only home Wi-Fi
    keeps the radio while parked (it brings the AP back itself). The Wireless mod calls it
    before every CarPlay attach, where it used to start the AP itself.
  - **Fewer tries when it can't come up:** every 2 s for about a minute, then every 30 s.

  Off-car only.

## 1.1.0-rc.7 (2026-11-19)

- **Comes with wireless CarPlay + Android Auto 2.2.0-rc.8** (it needs this RC's hook points): more
  Kia and Hyundai builds, wireless ending when you park and leave, the "connect a phone" popup
  fixed. No other change from rc.6.

## 1.1.0-rc.6 (2026-11-19)

- **"Install anyway" now covers a mod's patch sets too.** A mod's `patches.json` can list the
  builds it has a set for (`"cars"`); on a head unit missing there, every plan was refused
  ("doesn't support this head unit") even after the owner chose Install anyway, while the
  mod's hooks still loaded. So the mod ran half-installed: its code without its system files
  (seen on a US K5 with the Wireless mod: no audio converter, so CarPlay failed as soon as
  music started). With `overrides.ignore_system` set for the mod, a missing set is now a
  warning, and a plan whose changes need no set (props, added files, merges onto any version)
  applies. A change made against a set's stock files still refuses the plan, and now says why
  ("<mod> has no patch set for this head unit ... turn <mod> off, or install a version made
  for this car") instead of blaming a NEMESIS package.
- **Record a problem** (Logs tab; `engine problem record [--crash-dumps] [--usb] [--seconds N]`,
  `engine problem stop`): for an owner with an issue (a crash, CarPlay with no sound) to send to
  whoever helps them. The page says what it takes before it starts; the owner makes the problem
  happen and stops it (30 minutes at most). The file (`problem-<car>-<stamp>.txt`, on the USB stick
  and in `public/reports`) holds the unit, the mods and the md5 of the libraries their native
  patches are for, HMG-API's errors, and logcat lines (main and system) from crash, CarPlay,
  Android Auto, audio, Bluetooth connection, Wi-Fi hotspot and HMG-API tags only, every other line dropped and only
  counted; messages are scrubbed (addresses, numbers, VIN, phone ids, GPS positions). Always in
  it: HMG-API's state (hook switches, the boot guard, its own kernel lines from each start) and
  each mod's added system files with whether they're there. The owner picks the rest, each off
  by default and said what it takes: crash dumps (the newest 5 tombstones, cut to the crashed
  process, signal, registers, backtraces and the map near the fault; no stack or memory, no log
  lines), Android's crash reports (`/data/system/dropbox`: app and system crashes, freezes and
  native crashes, kept across restarts, so a crash while the head unit starts is there; the
  newest 10, cut to header and stack trace), and the kernel log. With recording off it
  collects at once, for a problem that already happened.
- **New hook point `framework.activity.start_activity_for_result`** (`android.app.Activity`,
  `startActivityForResult(Intent, int, Bundle)`, which `startActivity` goes through too), in
  the base map for every car. First user: the Wireless mod, whose wireless features make the
  car's "connect a phone" popup (`com.mobis.system`) open an app the US/Canadian builds don't
  have; it sends that one intent to Phone Projection's own Device Connections page.
- **The boot guard no longer mistakes quick restarts for crashes.** It turned HMG-API's hooks
  off after three zygote starts in a row that didn't last 120 s, so restarting the head unit
  (or switching the car off) within two minutes of starting, three times, as during an
  install, an apply and a restart, turned them off with nothing wrong (seen on a US K5; the
  v1.0.1 and v1.0.2 notes describe the same). The zygote wrapper now also keeps the kernel's
  `boot_id` with a count for that boot (`/data/hmgapi/hook/boot`): three failed starts within
  one boot (a hook crashing the system: init starts the zygote again in the same boot) turn
  the hooks off as before, and starts across restarts count only toward six in a row, which
  still stops a loop of full restarts. With no `boot_id`, every start counts as before.
- **Maps from rc.4 and rc.5 Car Reports: the newest hook points on five builds.** Ioniq 6
  260206 (Canada and US, #354, #319: two cars, same points) and Elantra `CN7PE` USA 260507
  (#252) now map all 391 points; Genesis G70 USA 260507 (#2) and Palisade USA 260903 (#54)
  gain the 26 and 8 points their older reports lacked, and the points those maps had from
  before code signatures (#233) are now confirmed. Genesis G70 Canada 260903 (#231) gains
  the 30 framework points; its 10 newest DiPO and GPM points stay missing, since this car's
  EPP replaces the projection apps and their stock files aren't known yet. Off-car only.
- Add the Palisade USA 260507 hook map: 343 points checked in the November 5
  owner Car Report and eight more resolved off-car. Keep the map marked `mapped`
  and explicitly list the 40 newer, unresolved points as missing.
- **A mod's settings save themselves; no more "Save settings" button.** Changing a
  setting and pressing Apply changes without saving first lost the change. Now a switch
  or choice saves when tapped, a text or number field when you tap Done or move on, and
  anything still being typed is saved before Apply changes runs, before another tab or
  mod is shown, and when you leave the app. A value that can't be saved (a number field
  with letters) stops Apply and says why. Fast taps no longer start overlapping saves or
  show "Changes not applied" twice. Built only: not tried on a car.
- **Installing a mod from Updates could stop at "engine error: java.io.IOException: rename
  …/.features/….xml.tmp"** (the wireless mod, and any mod with `"feature_flags"` or
  `"wifi"`). Back from Updates, the app checked what would change twice at once, and both
  runs wrote the mod's new feature file through the same temporary file. Opening HMG-API
  again and applying worked. Now only one engine run happens at a time (`state/engine.lock`;
  a run waits up to 15 minutes, then says which run is still busy), each run writes its own
  temporary files, and the app checks once. A plan could also wipe the folder an install
  or USB scan was using; the lock fixes that too.
- **Home Wi-Fi's "Connect now" can run until you drive off.** The page has a "Turn off
  after [30] minutes" box (the minutes and the box are remembered); unticked, home Wi-Fi
  stays on, with wireless CarPlay and Android Auto off, until you shift out of P, tap
  Back, or the head unit restarts. Leaving the app doesn't end it (it never did: the
  keeper runs on its own). `hmgapid wifi now 0` is the same from a shell; minutes with a
  leading zero (`030`) are read as decimal. The status line says "connected" instead of
  "connected (the car is off)", since Connect now runs with the car on. Off-car only.

## 1.1.0-rc.5 (2026-11-19)

- **The older Hyundai models on 260903, US and Canada: a hook map from stock files**
  (`maps/hyundai/hmc/usa/260903`, all 391 points with code signatures). One system image
  serves 25 models in both countries: Elantra (and Hybrid), Sonata (and Hybrid), Santa Fe
  (and Hybrid, Plug-in Hybrid), Kona, Kona Electric 2020-21, Ioniq (Electric, Hybrid,
  Plug-in Hybrid), Venue 2020-22, Veloster N and Palisade 2020-22 (#320). Their maps for
  260507 (US) and 260206 (Canada) stay for cars not yet updated. Waiting for a check on a car.
- **Maps for five more cars, from Car Reports.**
  - The Korean Avante (`CN7`, #275) has the same 18 stock files as the Korean Hyundai
    260902 map, and a US Ioniq 6 on 260206 (#319) has the same files as the Canadian
    Ioniq 6 260206 map: `CN7.KOR.` and `CEEV.USA.` join those maps' products. #319's
    report also confirms the Canadian map's 9 points that were mapped before code
    signatures, so none are unconfirmed now.
  - New maps: the facelifted Avante in Korea (`CN7PE.KOR` 260902, all 351 rc.4
    points, #297), the Creta Electric in India (`SU2IEV.IND` 260430, all 351, #325)
    and the Ioniq 6 in Korea (`CEEV.KOR` 260902, 333 of 351 from a 1.0.2 report, #310).
    Each one is waiting for a check on a car.
  - `tools/report-map.py` leaves out points that aren't in the catalogue, from a fork
    or a local build (#325's report carried 127 of them), and says how many.
  - The EV6 India map (#295) lists the 9 Phone Projection service points (#331) as
    missing, like the other maps made from Car Reports; it claimed all 391 before.
- **Kia EV6, India 260430 (`CVEV.IND`): a hook map** (`maps/kia/ev6/ind/260430`): 283
  points from stock files plus 68 from two agreeing Car Reports from one car, all 351
  of rc.4's points. The 283 pass the check on that car; the full map waits for one.
  The 31 points newer than the reports are listed as missing (#295).
- **Hook points for Phone Projection's service** (`framework.pp_service.*`: `PPService` in
  system_server, binder `phoneprojection`): `connect_pp`, `disconnect_pp`,
  `cancel_connection_pp`, `send_connect_pp_from_bt` (Device Connections), `on_wireless_connected`,
  `on_wireless_disconnected`, `aa_connected_address`, `cp_connected_address`. Every CarPlay and
  Android Auto connect, from any screen, and every wireless session report goes through it;
  the Wireless mod's projection manager (which phone projects) uses them. Mapped on the 17
  builds with stock files, missing on the Car Report maps until a newer report maps them.
  Off-car only.

- **The `parked` reading works without a mod asking for car events.** The vehicle service
  only followed the power and gear for the parking rule when a mod declared
  `"car_events"`, so on a car where none did, `parked` stayed 0 (a US EV6: switched off,
  door closed, no "car off" in the vehicle log). It now follows them whenever the map is
  ready; an event no mod asked for is still only logged. A door already open when the car
  goes off counts as "opened" (a test for that order).

- **A swapped voice button no longer leaves the car's voice assistant to start by
  itself.** A binding's `send` injected the key with scan code 0. For a sent hold of
  the voice button, the car makes the long press itself
  (`ModeKeyDispatcher.generateLongKeyEventForPtt`: device 5, the real button's scan
  code), and Android pairs a key's up with its down by device, source, key code and
  scan code, so HMG-API's up never ended that down: the button stayed down in the
  window on screen (Android Auto). The next key the car or HMG-API consumed, or the
  reversing camera taking the screen, made Android cancel it there, and GPM took the
  cancelled up for a release and started the car's own assistant, minutes later and
  with no press. A sent key now carries the press's scan code when it is the same
  button; for another button, a car repeat with a different scan code is logged, and
  the input log line says the scan code sent (#301).
- **Car events: mods can tidy up when you park and before the head unit shuts down.**
  A mod asks for them in mod.json (`"car_events": {"parked": {"script": "bin/x.sh"},
  "shutdown": {}}`): its script runs (as the user it gives, with its own log), its apps
  hear `hmgapi.intent.action.CAR_EVENT`, and its hooks get them through
  `ModContext.onCarEvent`.
  - `parked`: the car is off, in P, and by the owner's rule (Settings > Vehicle >
    "When the car is parked"; `hmgapid park-rule`) a door opened and then all four
    closed (the default), all four are closed, or they've been closed for a minute or
    five. The head unit stays on after you switch off, so the default waits for you to
    get out.
  - `unparked`: the car is switched on again after `parked`, before the head unit shut
    down, so a mod can bring back what it put away.
  - `shutdown`: the head unit is about to shut down. HMG-API answers the car's own
    system-off (it registers as a responder only while a mod asks), gives scripts 6 s,
    then lets the shutdown go on; the car never waits more than its own 10 s.
  - `wake`: back from a QuickBoot suspend, where apps kept running through the off.

  New readings `power`, `doors.closed` and `parked`. Car Check shows every car event.
  New hook points: the power service (`framework.power_service.*`,
  `framework.power_listener*`, `framework.car_services.power`), the door status
  (`framework.bcm_listener_stub.doors`), and for Wireless CarPlay + Android Auto's
  teardown GPM's ByeBye and wireless reconnect (`gpm.connection_manager.*`,
  `gpm.receiver_service.connection_manager`, `.wireless_explorer`, `.on_create`,
  `.connect_wireless_session`, `gpm.wireless_explorer.*`) and DiPO's
  `dipo.carplay.disconnect` and `.restart_bonjour`: mapped on the 17 builds with stock
  files, missing on the Car Report maps until a newer report maps them. Off-car only.
- **Home Wi-Fi while the car is off.** A new owner switch (HMG-API app, Settings > Home Wi-Fi,
  off by default; it turns the car's own Wi-Fi client feature on, one file and a restart): when
  the car has been off for 30 s (its screen goes dark with it, and the stock apps end projection
  then) or is parked (car events), the projection hotspot goes off and the car's own Wi-Fi
  client joins your home network; the moment you switch on, it's the other way round, the
  hotspot as it was. "Connect now" on the page (`hmgapid wifi now [minutes]`, `back`) does the
  same with the car on, in P only, until back, out of P or the time is up (30 minutes by
  default). While joined, the car's own traffic stays on mobile data
  (HKMC's `mobile_hipri` keeps its services there; HMG-API puts the default route and DNS
  back); only HMG-API and mods that ask (`"wifi": {"home": true}`) use home Wi-Fi. The page
  adds and forgets networks (in Android's own Wi-Fi config; a key needs P) and lists what home
  Wi-Fi saw. The client library has `homeWifi()` / `homeWifiUp()`. Tried on a US EV6. (A
  client next to the hotspot, on a second interface, was tried first and dropped: on these
  units' driver the hotspot's channel moved whenever it scanned, and any hotspot restart left
  it unusable until a restart.)
- **Mods never use the car's mobile data**, DNS included: every enabled mod's apps (by
  uid) and services (now run with HMG-API's group 2950/2951) are refused on `rmnet`, and
  their lookups can't reach the car's DNS servers. Internet for mods is home Wi-Fi only;
  `overrides.allow_cellular` lets the owner allow one mod, with a warning in the plan.
  This changes mods that used mobile data until now.
- `hmgapid wpa` (the keeper's helper: a `wpa_supplicant` control command), and `hmgapid wifi
  saved|seen|join|forget|now|back` for HMG-API's app (a key only ever in the keeper's
  environment).

- **Wireless CarPlay and Android Auto on the older Hyundai and Kia builds: the
  projection AP gets the name and key the phone is given.** On the US 260507, Canada
  260206 and Korea 260902 `hmc`/`kmc` builds (Sonata, Santa Fe, Elantra, K5, Sorento, Niro...),
  `NetworkManagementService.startAccessPoint` has no branch for the connectivity AP
  (apMode 2), so it came up with the hotspot's own name and key, and the phone, told
  `ConnectivitySSID`/`ConnectivityPSK`, never joined (#159; a Korean Palisade too).
  HMG-API now hands it a copy of the config with those in it, and on the config's own
  channel even when the hotspot is set to 2.4 GHz, as the newer builds do; the saved
  hotspot settings aren't touched, and builds that have the branch see no change. New
  hook points `framework.network_management_service.start_access_point` and
  `framework.wifi_configuration.ap_mode`, `.connectivity_ssid`, `.connectivity_psk`,
  `.is_24ghz_band`:
  mapped on the 17 builds with stock files, missing on the Car Report maps until a
  newer report maps them.

## 1.1.0-rc.4 (2026-11-17)

- **Catalogue updates merge themselves.** A pull request that only moves an existing
  entry to the mod's next release (same author key, a newer final version, a signed
  release of the mod's own repo, nothing else but the package's own description) is
  merged once the Catalogue check passes (`tools/catalog.py bump`,
  `catalog-automerge.yml`). New mods and anything else still wait for a maintainer.
- **The vehicle service's per-drive guards reset on a new drive (#269, lemoyneiv).** With
  QuickBoot the service lives across drives, so a dismissed startup notice, a manual stop
  or a conditioning timeout from one drive blocked the next. A resume from suspend
  (`elapsedRealtime` moving while `uptimeMillis` doesn't) or EV ready going off now
  resets them, stops conditioning still running, and clears cached readings.
- **Routed battery conditioning waits for the car to be 18 minutes out (#270,
  lemoyneiv).** For a fast charger farther away, the battery accepts the route and waits;
  the activation timeout now starts only within 18 minutes, instead of timing out while
  the battery is still waiting.
- **The vehicle service's socket and readings (#271, lemoyneiv):** a failed `accept()`
  no longer spins, a connection is shut down both ways before its fd is closed, `speed`
  and `moving` are at most 100 ms old (was 250 ms), and the startup notice's dismissal
  is sent again a few times while parked, as the car can put it back.
- **`outside_temp` ignores -40 (#180, zpoon):** climate control's raw zero right after
  the car wakes, the same in °F and °C, was passed on as a reading.
- **The Ioniq 5 `NEEV23SE` on US 260903 uses the Ioniq 5 2023 map (#268, lemoyneiv).**
- **Catalogue:** CarPlay Keys (DeFlight, LLC; #249, now 1.5.0, #284) and Comfort &
  Startup 1.1.1 (lemoyneiv; #272), with their author keys.
- **Maps from Car Reports: Elantra `CN7PE` (USA 260507), Elantra N 2024 `CN7NPE` and
  Kona `OSPE` (USA 260903), Niro EV `SG225EV` (Canada 260206).** All 351 points each,
  from rc.3 reports with code signatures (#252, #254, #257, #261), in the base map's
  form: each differs from the base map in 1 to 4 points. Their builds' stock files
  match no other map's. `SystemCheck` knows the three new model codes (`CN7PE`,
  `CN7NPE`, `SG225EV`).
- **Ioniq 6 Singapore 260907: 312 points, up from 305**, from two rc.3 Car Reports
  (#265): the Phone Projection helper, the panel's test switch and the split-screen
  item type, every smali-only point with its code signature. The 39 still missing are
  in this build's button settings and iAP2 server, whose code differs.
- **Genesis G70 Canada 260903 and the Korean Hyundai build (Sonata, Santa Fe,
  Palisade, 260902): all 351 points**, from rc.3 Car Reports (#231, #276) with the
  same stock files as their maps: the G70 up from 277 (3 apps weren't in the first
  report), the Korean build up from 341 with its 7 unconfirmed points confirmed by code
  signature. Both maps keep their folder and products.
- **The Canadian Ioniq 5 on 260903 uses the US Ioniq 5 2023 map.** Its 18 stock files
  are the same as that map's (Car Report #274), so `NEEV.CAN.` joins its products.
- **Hyundai Ioniq 6 (`CEEV`), USA 260507: a hook map** (`maps/hyundai/ceev/usa/260507`),
  made with `tools/map-car.py` from the car's stock files, with the 4 newest 12 V battery
  points (`framework.hscan_service.battery_12v_*`) and the smali-only points' code
  signatures from an rc.3 Car Report (#253): all 351 points. Its apps are the same files as
  the Canadian 260206 build's. `verify-map` passed on the car (343 of 343 with 1.0.2, and
  351 of 351 against the car's own map with rc.3); it waits for a check on a car with this
  map.
- **A file a mod added, deleted by something else, no longer blocks uninstall and apply
  (#226).** The file wasn't there before HMG-API added it, so gone is its stock state:
  restore and uninstall go through, and apply puts it back. Seen with the wireless mod's
  `libleafiaaac.so` after an old package's uninstall deleted it.
- **`engine apply --force` writes back owned files that were deleted or changed outside
  HMG-API (#103),** as its hint says. Before, a file whose rebuilt bytes matched HMG-API's
  record was "same" and never written, so `--force` ended with "nothing to do".
- The Ioniq 6 on 260903 (USA and Canada) is checked on a car. `hmgapid engine verify-map`
  passed all 351 points on a US car (`CEEV.USA.0000.V016.010.260903`), so the map runs
  without "Try unchecked maps".
- **The Ioniq 6 on 260903 has all 351 hook points, in Canada as well as the USA.** The
  shared `hyundai/ceev/usa/260903` map (products `CEEV.CAN.` and `CEEV.USA.`) listed the 4
  `btsettings.projection_helper` points missing: they were looked for in class `iP`, which
  has none of them. The cars' own mapper found them in `iO` (Canadian Car Reports, same 18
  stock file md5s as the map's), so the map now names `iO` and the four methods are the
  base map's. A Canadian car needs no map of its own and no mapping to the USA: its product
  `CEEV.CAN.0000.V016.010.260903` already picks this build's map.
  The panel's test switch (`panel.test_gate.on`) is `pB`, as the three newest Canadian
  reports find it by code signature; the map had the older report's `py`, matched by name
  only. With that, none of this build's points are unconfirmed.
- **Kia Canada 260206 (Niro, Sportage, Carnival, Telluride, Forte, Soul, Seltos 2024):
  the Phone Projection hook points.** The map, from an rc.1 Car Report, had borrowed the
  helper class name `iP`, a different class on this build (it's `iO`), so all four
  points were missing and Wireless CarPlay + Android Auto's hooks stayed off
  (hmgapi-wireless-cp-aa#47). The map is now made from the build's stock files.
- **Maps that look wrong fail the map check.** A class mapped while every one of its
  members is missing is almost always a borrowed name that a different class has on
  that build; `check-maps.py` fails on it.
- **Maps from Car Reports don't keep doubtful by-reference classes.** `report-map.py`
  lists a by-reference class and its members as missing ("not kept from the Car Report")
  when the report's mapper is older than 1.1.0-rc.3 (it didn't check a reference class's
  members), or when none of the class's members were found: stock files or a newer Car
  Report map them.
- **The Car Report says when the unit's mapper and HMG-API's map disagree:** points the
  map lists as missing that the unit finds, and points found under other names ("Check
  the map", with each point).
- **Six more maps from their builds' stock files:** the Ioniq 5 2023 (USA 260903), the
  Ioniq 6 260903 (USA and Canada; the same points as above, now confirmed from stock) and
  the newer Kia build in the USA (260507: Sportage, Telluride, Carnival, Niro). All 351
  points each, every smali-only point with its code signature. On the Ioniq 5 2023 the
  panel's test switch is `pB`, not the borrowed `py`; the Kia maps gain the 8 points
  their Car Reports predated.
- **Four maps list the Phone Projection helper as missing** instead of the borrowed `iP`,
  which has none of its members there: the Ioniq 6 Singapore 260907, the G70 Canada
  260903, the Creta India 260430 and the Korean EV6 260902. Stock files or a Car Report
  from 1.1.0-rc.3 on will map them.

## 1.1.0-rc.3 (2026-11-16)

The third release candidate: hook maps for many more cars (one map per system build), the
Wi-Fi hotspot for cars without one, and a mapper that can map a car with no map from its own
files. It comes with Wireless CarPlay + Android Auto 2.2.0-rc.4 and ADB 1.0.1-rc.1, and
NEMESIS in the app menu.

- **`check-points.py`: a floor that is the SDK's own version uses its own points.** A mod
  and the core release it needs can now be built before that release is tagged (wireless
  2.2.0-rc.4's `">=1.1.0-rc.3"` on the rc.3 SDK); before, it fetched the floor's points
  from a release that wasn't there yet.
- **`"wifi": {"hotspot": true}`: HMG-API turns on the Wi-Fi hotspot feature** for mods
  that need the Wi-Fi chip. Without the stock hotspot feature the unit never powers its
  chip, so it was never seen and HMG-API said "no Wi-Fi chip" (Korean units, and US cars
  such as the 2023 Santa Fe, #112, #170). Where the stock file is there, only its
  `featurexml.cfg` line is commented out; otherwise HMG-API's own file goes in, shared by
  every mod that asks, back to stock when none does. The older Hyundai and Kia builds and
  the Korean ones mapped in this release have no stock hotspot file.
- **A chip that isn't powered yet counts for the mod that powers it.** The driver,
  firmware and `wifi.module` feature without the stock hotspot are now
  `hmgapi.wifi.unpowered`; for a mod that asks for the hotspot, that meets `hmgapi.wifi`.
  HMG-API's own hotspot file doesn't count as the car's, so `hmgapi.wifi` still means a
  chip that showed on SDIO or a car whose stock software has the hotspot. The Car Report
  says which (`unit.wifi`).
- **The repo keeps one base map and each build's differences** (#236). The names a hook point
  resolves to hardly change between builds, so `maps/base/<app>.json` holds each point's
  entry on most builds, and a build's `car.json` lists only what's its own: `"names"` (0 to
  3 per build today), `"unconfirmed"` (methods mapped before code signatures) and
  `"missing"`. 326 map files become 40. `build.sh` expands them into the same per-app files
  as before (byte for byte), so the unit, the mod SDK and local maps read what they read;
  `map-car.py`, `report-map.py`, `check-maps.py`, `mkhookdoc.py` and `probe-test.py` read
  and write through `tools/maplib.py`.
- **A unit maps the points HMG-API's map lacks only because the map is older than them.**
  This happens after each HMG-API install or update (a boot step), or from Settings ("Map the
  points HMG-API's map lacks"). Only points found by name are mapped, in apps whose stock
  files are the ones the map was made from. Each is checked in the car's own apps before
  it's kept. They're kept in `/data/hmgapi/state/local-map.json`, which an update doesn't
  replace, and go in the Car Report for a maintainer to make official. Readings and mods'
  observe hooks use them. HMG-API's own hooks, calls, constructors and mods' change or
  replace hooks need the point in HMG-API's map, or "Try unchecked maps". An app whose
  stock files change, or a broken file, leaves HMG-API's map as it is. The owner can turn
  them off in Settings ("Use points mapped on this car"). Every point missing from a map
  today is a by-name one, so units can fill each of them.
- **"Map this car from its files" survives updates, and works on a car whose map doesn't
  fit.** `map-car --write` keeps the car's own map in `state/local-map.json`. It used to
  write into `maps/`, which every HMG-API update replaces. It's now also used when HMG-API's
  map for the car doesn't fit its framework (`mismatch`): before, `--write` refused there.
  With HMG-API's map fitting, `--write` now says to use `--local`; before, it overwrote a
  shipped `probed` map in place.
- Add a Canadian Ioniq 6 (CEEV) 260206 map with 351 hook points, from a Car Report
  and matching stock Bluetooth settings files. Its projection helper is `iO`, not
  the `iP` used by the other maps. All 351 points passed verification on the car.
- Recognize CEEV as Hyundai Ioniq 6. Report import accepts an explicit make/name for
  older reports and preserves their unresolved points and absent apps.
- The on-car mapper checks a reference class's members together, so an unrelated
  class reusing another build's name does not hide the correct projection helper.
- **The on-car mapper finds every hook point on a car with no map.** The 3 methods it left
  for a Car Report share their code with others (25 identical flag getters for the panel's
  test switch), so the code signature alone couldn't pick one. A catalogue `"site"` now
  says how the smali pattern calls each, in terms the dex still shows after odex
  quickening: the calling class and the instructions after an `invoke-static`, the method
  called next, or that the call is virtual (`core/hookpoints/README.md`). On every stock
  tree `engine map-car` now matches `map-car.py` on all 351 points, Korea included (the
  test switch is `pB` there, not the US `py`).
- **The on-car mapper takes another car's method name only for the same code.** For the
  methods only a smali pattern finds, it used to keep another map's name if this car had a
  method of that name and signature. On the Korean 260902 builds that picks the wrong
  method twice: `py()Z` is the test gate elsewhere but reads `ro.product.model` there, and
  `gl()I` is another field's getter; `verify-map` passes both. Maps now keep a code
  signature (`"sig"`, `tools/dexsig.py`) on those 9 methods, and `engine map-car` takes the
  one method whose code matches, whatever its name; when several share that code, the point
  is left for the car's own map. The maps made from stock trees gain `sig`; the runtime
  ignores it. The seven maps made on cars (Car Reports) have none yet: their smali-only
  methods were taken by name. `tools/check-maps.py` lists them as unconfirmed until a
  Car Report from a newer HMG-API confirms them (one per build: the Carnival, Sportage,
  Telluride and Niro EV maps are one build).
### Cars

- **Six more maps from Car Reports** (status probed: hooks run after `verify-map` passes on
  the car, or with "Try unchecked maps"):
  - `hyundai/ceev/usa/260903`: the Ioniq 6 on 260903, in the USA **and** Canada. The US
    (#208) and Canadian (#234) reports have the same files and points (347);
  - `kia/ev6/kor/260902` (#9, 319 points) and `kia/bdpe/kor/260902`, the K3 (#17, 323);
  - `genesis/ikfl/can/260903`: the Canadian G70 (#231, 278 points: three apps weren't in
    the report);
  - `hyundai/ceev/sgp/260907`: the Ioniq 6 in Singapore (#228, 306 points);
  - `hyundai/su2ifl/ind/260430`: the Creta in India (#191, 339 points).
  On the EV6 and K3 Korea and Singapore maps the panel's test switch is left out: there the
  borrowed `split_item.type` didn't fit either, as on the Korean builds read from stock
  files, where the borrowed `py` is another method. `SystemCheck` knows `SU2IFL` (Creta).
- **The newer Kia build in the US covers more cars.** The Sportage map
  (`kia/nq5/usa/260507`) now also lists the Sportage Hybrid and Plug-in Hybrid, Forte,
  2022 Carnival, Niro Hybrid and Plug-in Hybrid, Soul and 2024 Seltos: the US packages
  that install the same build as the Sportage, Telluride, Carnival and Niro EV maps (their
  Car Reports have the same files). Before, those cars had no map.
- **The older Hyundai and Kia builds in Canada (260206), from stock files** (351 of 351
  hook points each, status mapped: waiting for a check on a car):
  - `hyundai/hmc/can/260206`: Elantra, Sonata, Santa Fe, Kona, Ioniq, Venue, Veloster N
    and the 2020-22 Palisade, with their hybrids and EVs (25 products);
  - `kia/kmc/can/260206`: K5, Sorento, Stinger, Soul, the 2021 Seltos, the 2020-21 Niro
    and Telluride (23 products).
  Every `onebin` folder in these builds is a product: no Canadian package of another build
  has one there. The Kia build's names differ from its US build in the same two fields as
  the Canadian Ioniq 5's (`homesetting.edit_list.items`, `dipo.iap2_client.manager`), and
  the Hyundai build's projection helper is the EV6's `iP`, not its US build's `iO`. Neither
  build has the Wi-Fi hotspot feature file.
- **Four maps from Car Reports** (status probed: hooks run after `verify-map` passes on
  the car, or with "Try unchecked maps"):
  - `hyundai/hmc/kor/260902`: the Korean Sonata, Sonata Hybrid, Santa Fe and Palisade, 341
    points. Five reports from three of them (#89, #91, #160) have the same files and points;
  - `kia/sg2ev/can/260206`: the newer Kia build in Canada, 347 points, from a Niro EV's
    report (#205). Its products are the Canadian packages that install that build: Niro,
    Sportage, Carnival, Telluride, Forte, Soul and the 2024 Seltos. On the US build, the
    products its Car Reports show (`NQ5`, `ONPE`, `SG2EV`, `KA423`) are all among the codes
    that rule gives;
  - `genesis/ikfl/usa/260507` (#2, 325 points) and `genesis/ikfl/kor/260902` (#93, 341
    points): the G70. The points newer than each report are listed as missing.
  These reports predate #233, so their smali-only methods were borrowed by name;
  `check-maps.py` lists them as unconfirmed. On the two Korean maps the panel's test switch
  (`panel.test_gate.on`) is left out: its borrowed name `py` is another method on the
  Korean builds read from stock files (the switch is `pB` there). `SystemCheck` knows the new model codes.
- **The 2022 Ioniq 5 (`NEEV`) on US 260903 uses the 260903 map**, as the 2023-on
  (`NEEV23`) does. Its 18 mapped files are the same bytes, and its owner's check found all
  351 hook points (#192; also #72, #186). Before, it had no map there: hooks were off
  unless the owner made one on the car.
- **Four maps from stock files, for the older Hyundai and Kia builds and Korea** (351 of
  351 hook points each, status mapped: waiting for a check on a car). One map per build,
  so each covers every model on it:
  - `hyundai/hmc/usa/260507`: Elantra, Sonata, Santa Fe, Kona, Ioniq, Venue, Veloster N
    and the 2020-22 Palisade, with their hybrids and EVs (25 products);
  - `kia/kmc/usa/260507`: K5, Sorento, Stinger, Soul, the 2021 Seltos, the 2020-22 Niro,
    Cadenza and the 2020-21 Telluride (24 products);
  - `kia/kmc/kor/260902`: the Korean K5, Sorento, Stinger, Seltos, Soul, Niro, Mohave,
    K7, Morning and Ray (33 products). The K5 Hybrid owner's files from a Car Report are
    the same bytes;
  - `hyundai/neev/kor/260902`: the Korean Ioniq 5.
  A map lists the cars whose `onebin` folder is in that build, less those known to
  install another build (the Korean 2021 Mohave and the Carnival). For a car on another
  build, the stock-file md5s give `mismatch`, never another build's names.
  `SystemCheck` knows the new model codes. None of the four builds has the Wi-Fi hotspot
  feature file, so the wireless mods can't use the hotspot there yet.

### Fixes

- **The USB install puts the HMG-API app in right away** (#187). With Android up, the
  package manager couldn't read the app where the USB installer had copied it (root only),
  so it refused it (`INSTALL_FAILED_INVALID_URI`) and the head unit came back without the
  app. It now installs from the copy in `/data/hmgapi/public/`, which it can read, as the
  retry at the next restart already did.
- **A mod's NEMESIS package depends on the mods it requires.** `tools/mknemesismod.sh`
  (and the mod SDK's copy) wrote only `hmgapi@>=1.0` and the refusals, so NEMESIS installed
  a mod without the mods in its `"requires"`; HMG-API's install only noted the missing mod.
  EGMP Android Auto EV, which requires `wireless-carplay-aa >=2.1.0`, got
  `depends="hmgapi@>=1.0,!hmgapi.egmp-aa-ev-standalone"`. Each required mod is now
  `hmgapi.<id>@>=<lowest version its range allows>`, a pre-release floor as its NEMESIS
  package-version (`^2.2.0-rc.1` is `>=2.1.99.1`); an optional one (`"optional": true`)
  stays out. NEMESIS checks only that floor; the
  rest of a range (`^`, `~`, upper bounds) stays HMG-API's check, and the build says so.
  The build refuses a `"requires"` entry that isn't a mod id, and a mod that requires a mod
  whose package it refuses. Since NEMESIS won't unlist a package another one needs, the
  NEMESIS sync and HMG-API's uninstall now unlist mod packages in rounds, so a required
  mod's comes off after the one needing it instead of staying listed (and keeping
  HMG-API's own package listed with it).
- **A mod's `"conflicts"` hold for mods that only hook.** The list was checked only for
  mods with files or settings to apply (`patches.json` and the like), so two hook-only
  mods that said they can't run together both loaded, and `engine plan` said nothing
  (two builds of egmp-aa-ev, with and without the Wireless mod, list each other). The mod
  loader and the plan now load the first of the two in load order (mods they require
  first, then by id), whichever of them lists the other; the other is shown as a
  conflict in the HMG-API app, with which mod to turn off to use it instead. A mod turned
  on while apps run doesn't load next to one it conflicts with that those apps loaded
  (even one turned off since); the next restart settles it.
- **A mod whose `"requires"` aren't met isn't loaded.** One whose required mod was off
  or missing still loaded at start (its code ran, then it was switched off), and one
  outside the version range it asked for ran; the HMG-API app showed it as on. It now
  isn't loaded, and the app shows why. This also keeps such a mod from winning a
  conflict it then can't use.


### For mod authors

- **EV readings for routing and charging** (#45):
  - `hv.energy`, the usable energy left (Wh), and `hv.capacity_nominal`;
  - `range` as the cluster shows it (km);
  - the AC and DC charge limits (`charge.target_ac`, `charge.target_dc`) and the car's DC charge time estimate (`charge.minutes_dc`);
  - live power drawn by climate control, the electronics and the battery's compressor (`aux.*`, W);
  - `drive_mode`, pushed by body control and never asked for (asking can show the drive mode pop-up).
  Nine new framework hook points, mapped on the US Ioniq 5 260507. On other cars they're listed missing until mapped, and their readings answer `-`. Range and `hv.battery_temp_min` now share one cluster battery info request every 2 s at most. (docs/mod-reference.md, "Vehicle readings")
- **Mod SDK and mod workflow:** `build-mod.sh` now runs a mod's own build step, an
  executable `build.sh` in its folder, after building `hooks.jar` and the app: what it
  writes in the build folder (a service's jar, a native binary) goes into the package, and
  the mod's tests see it too. `mkmodpkg.sh` packages that build (from `HMGAPI_MOD_BUILD`,
  or building it itself) instead of running `build.sh` again. A mod's folder needn't be
  named by its id any more: `build-mod.sh` and the reusable mod workflow take the id from
  `mod.json` (the workflow refuses two folders with one id, and an id the engine would
  refuse). Mods without a `build.sh` package as before.
  **For an existing `build.sh`:** it used to get the package's folder (a copy of the whole
  mod folder); now it gets the build folder, with only the mod's `*.json`, `hooks.jar` and
  APK in it. One that only adds files (hmgapi-adbd) works as it is, but now needs its tools
  (hmgapi-adbd: the NDK) for `build-mod.sh` too. One that changed the folder's files in
  place (a script, an asset) must now write its changed copy to the same path in the build
  folder, where it replaces the folder's file in the package. (docs/mod-reference.md,
  "Building a mod outside this repo")

## 1.1.0-rc.2 (2026-11-15)

The second release candidate: fixes from a review of rc.1, nothing new in HMG-API itself.

- **Wireless CarPlay + Android Auto 2.2.0-rc.3** comes with it: wireless CarPlay no longer
  drops after about a minute on some phones, because the phone's Bluetooth link stays up
  during the session (wireless #5, #2), and the US Ioniq 5 (2023 on) on 260903 is in its
  car list. It needs HMG-API 1.1.0. ADB 1.0.1-rc.1 and NEMESIS
  in the app menu 1.1.0 are as in rc.1.

### Fixes

- **The Car Report's network keeper log is scrubbed like the rest.** Its last 40 lines
  went into the report as they were, so an address in one (a mod's route, a phone on the
  hotspot) could end up in a public issue. MAC addresses, IPv6 interface ids and public
  IPv4 addresses now come out of them, as they do from the interfaces, routes and logged
  drops.
- **Uninstalling gives the boot scripts their stock bytes back.** HMG-API's block was
  taken out of `install-recovery.sh` and `qb_runtime.sh` by writing every other line
  again through the shell, which is only close to stock: a last line with no newline
  gained one, and a shell's `echo` may expand a backslash (the EV6's `qb_runtime.sh` has
  two). The uninstall now puts the install's backup back byte for byte when nothing else
  changed the file since; when something did (a NEMESIS install or update rewrites
  `install-recovery.sh`), only HMG-API's block comes out, as before.
- **No restart at every start after a rollback that failed part-way.** At boot, an apply
  that was cut off is rolled back and the head unit restarts once. The restart went by
  the words "rolled back" in the log, which a rollback that then fails (no space left,
  say) prints too while keeping its journal, so the unit would have restarted at each
  start. It now restarts only when the rollback finished; one that didn't is tried again
  at the next start, and `boot.log` says so.
- **A mod's native patch recipes are read from its own folder only.** A recipe path that
  led out of the mod's folder (`../`, an absolute path, a symlink) made that file readable
  by every app: the owner's settings, another mod's private files. Such paths are left
  alone now, as they already were for a mod's code JAR.
- **hmgapid never sets up a service's folders through a symlink.** A service that doesn't
  run as root owns its folder, and a link put where its `dalvik-cache` goes had hmgapid
  hand it whatever the link pointed at, at the service's next start.
- **`mkmodpkg.sh` refuses a mod folder with a signing key in it.** Everything in the
  folder goes into the signed package, which is public: a key file (`.key`, `.p12`,
  `.pem`, `.jks`, a PEM private key, or a copy of the author key under any name) now
  stops the packaging, with the files named.
- **The app says when over-the-air updates aren't blocked.** The block is one of HMG-API's
  hooks, so on a car where the hooks don't run (no hook map that fits it, or the boot
  guard turned them off) the car can still download and install its own updates, while
  the Updates page said HMG-API blocks them. The page now says they aren't blocked there
  and points at the car's own switch (Settings > General > Install Infotainment System
  Updates Automatically). Nothing else changes: HMG-API doesn't touch that switch without
  its hooks.
- **Removing or updating a mod never deletes what a symlink in its folder points at.** The
  engine's delete went into a linked folder (one a mod's script made, to a USB stick or
  another place under `/data`) and emptied it. A link is now removed as the link it is.
- **`guide_lines off` waits for the owner's OK like `on`.** A mod's first use of a car
  command waits for the owner, except when it gives back what it took (release, stop,
  restore, off). For the rear camera's guide lines, `off` isn't giving back: it turns
  the owner's lines off, and `restore` is the undo. It ran without asking.
- **Cars mapped from Car Reports have their make and name.** The Sportage, Telluride,
  Niro EV, Carnival, Palisade and the Ioniq 5's `NEEV23SE` had a hook map but no line in
  the engine's model table, so a mod whose `"system"` names a make or a name refused
  them, and their Car Reports were titled "Car Report: null …". A car HMG-API has no name
  for yet now goes by its model code there.

### For mod authors

- **`check-points.py` knows the first release with an SDK is 1.1.0-beta.1.** It took the
  name this release had while it was planned (1.0.3), so a floor between the two ended
  in a traceback; a floor that isn't a release now fails in one line. The docs say
  "from 1.1.0" where they said "from 1.0.3".

## 1.1.0-rc.1 (2026-11-13)

The release candidate: feature freeze. 1.1.0 will be this code unless a blocker turns up.

- **Wireless CarPlay + Android Auto 2.2.0-rc.1** and **ADB 1.0.1-rc.1** come with it
  (NEMESIS in the app menu 1.1.0 as before). Wireless: Android Auto roundabouts the right
  way round (wireless #19, #20), "Recalculating…" on a reroute (wireless #21), CarPlay
  survives a short Wi-Fi stall (wireless #25, #26), Android Auto's maneuvers in the log
  (wireless #22, #27). ADB: port 5555 opened on the hotspot for adb over it, on cars whose
  stock firewall drops it (adb #3).

### Cars

- **Hook maps from Car Reports** (made on owners' cars by HMG-API's own mapper, not yet
  checked on a car): Kia Sportage, Telluride, Niro EV and Carnival (US 260507), Hyundai
  Palisade (US 260903). The Niro EV, Carnival and Palisade reports came from an HMG-API
  older than 1.1.0, so the 8 newest hook points (four for wireless CarPlay, four for the
  12 V battery) are listed missing until a newer Car Report.
- **`tools/report-map.py`:** `--make` and `--name` for a report from a car HMG-API had no
  name for, and catalogue points newer than the report are listed missing (with why).

### Fixes

- **`outside_temp` no longer reads -40 before climate control has a value.** Right
  after the car wakes, climate control can report -40 (the raw zero of its signal, the
  same in °F and °C), and `outside_temp`/`outside_temp_f` passed it on as a reading (seen
  on an Ioniq 5 through Battery Watchdog). Such a -40 is held back: the last real value
  stays, or the reading stays `-`. It counts if it holds for 10 minutes, or at once when
  the last reading was already -31 °F or colder, so a real -40 still shows.
- **The right split-screen panel keeps the Mobis font with hooks on** (#174). HMG-API
  made its panel page's views as soon as the panel app started, even with no mod page;
  that loaded the process's fonts before the Mobis font's fallback was in place, so
  Korean text in the whole panel showed in NanumGothic (seen on an Avante CN7 KOR
  260902). The views are now made only when the panel first shows HMG-API's page.
- **Vehicle readings answer at once, with code 0** (#145). Every `hmgapid vehicle` read
  took 3 s and came back with code 1, the values right: on these units an accepted
  `LocalSocket`'s `close()` doesn't close its fd, so the vehicle service never ended its
  answer, and it leaked an fd per read, command and light status. It now closes the fd
  itself, and hmgapid takes a whole answer as success even if the connection stays open.
- **After a firmware update, installing HMG-API again works, and so does uninstalling it**
  (#166). An update puts the system files back to stock and removes HMG-API's own, but
  `/data/hmgapi` stays. The uninstall failed (NEMESIS: "Operation failed"), and could have
  put the old firmware's `app_process` back. Now the install finds the update, drops its
  backups of the old firmware (`engine firmware-reset`) and starts from the new firmware's
  files; the uninstall leaves those as they are. The app says what happened instead of
  "Can't reach hmgapid". Units on 1.0.2 or 1.1.0-beta.1 get out of it by installing this
  release over the old one.

## 1.1.0-beta.1 (2026-11-08)

### For mod authors

- **The mod SDK** (`hmgapi-mod-sdk-<version>.zip` on each release from 1.0.3, or
  `./build.sh sdk`): build, test and package a mod in its own repository, with HMG-API's
  reusable mod workflow (`.github/workflows/mod.yml`) as its CI. See "Building a mod outside
  this repo" in `docs/mod-reference.md`.
- **`"nemesis_conflicts"` in mod.json:** the NEMESIS packages a mod's own NEMESIS package
  refuses to be installed with. HMG-API's NEMESIS sync uses it too, when it lists a mod
  installed through HMG-API in NEMESIS.
- **The mods HMG-API ships have their own repos:**
  [Wireless CarPlay + Android Auto](https://github.com/Open-HMG/hmgapi-wireless-cp-aa),
  [ADB](https://github.com/Open-HMG/hmgapi-adb), [adbd](https://github.com/Open-HMG/hmgapi-adbd)
  and [NEMESIS in the app menu](https://github.com/Open-HMG/hmgapi-nemesis-shortcut). A
  HMG-API release still carries the wireless, ADB and NEMESIS-menu mods, taken from their
  catalogue entries (same files, signature checked). A HMG-API pre-release may instead pin
  a mod's pre-release in `tools/release-mods.txt`, with the same checks.
- **`mknemesismod.sh`, `mkmodpkg.sh`, the mod SDK and HMG-API's downloads give the same zip
  bytes on any machine.** Outside UTC and the C locale, the times inside the zip and the
  order of its files changed.
- **Versions: alpha, beta, rc and final** ([docs/releasing.md](docs/releasing.md)).
  Pre-releases sort by semver (`rc.9` < `rc.10`, alpha < beta < rc < final), in the engine,
  the catalogue and the mod checks. A mod's `"hmgapi"` may name a core pre-release
  (`">=1.1.0-rc.1"`, for a mod's own pre-release), checked against the full core version.
  NEMESIS package-versions: `.97.N` alpha, `.98.N` beta, `.99.N` rc. The catalogue lists
  final releases only.
- **The mod workflow can install an Android NDK** (`with: ndk: "21.4.7075529"`), for a mod
  whose `build.sh` compiles native code.
- **`tools/test-all.sh --fast`:** the off-car tests that need no build and no ARM
  toolchain, in under a minute on Linux or macOS. The full run is several tests at once
  (`-j`), and a test that skipped everything shows as `skip`.

### Changes

- **Wireless CarPlay + Android Auto 2.2.0-beta.1** comes with this beta (ADB 1.0.0 and NEMESIS
  in the app menu 1.1.0 as before): CarPlay turns for more maneuvers (#15), lanes only from
  the phone and Android Auto turns in the car's own format, a setting (wireless #4), no
  loading spinner at roundabouts (wireless #11).
- **The US Ioniq 5 (2023 on) 260903 map has every hook point** (351 of 351): the 26 it
  lacked, made on the car by HMG-API's own mapper. Thanks to joelsmith for the Car Report.
  Mods that need them (the 12V battery readings, the iAP2 service points, the cluster and
  CarPlay points) now run there too. Still waiting for a check on a car.
- **"Support the project" in the app's Settings** now shows the wiki's
  [Supporting HMG-API](https://github.com/Open-HMG/HMG-API/wiki/Support) page, which lists
  each maintainer's own donation links, instead of one Ko-fi link.

### Fixes

- **The head unit no longer restarts at car start when a car sends Digital Key data.** The
  vehicle service answered the car's `out` array callbacks without the array, which crashed
  system_server. This could happen with any mod that reads the car (US Niro EV 260507).

### For mod authors

- **Readings for the 12V battery sensor:** `battery12v.sensor_state`,
  `battery12v.sensor_invalid` and `battery12v.sensor_error` (the sensor's flags) and
  `battery12v.saver` (the Auxiliary Battery Saver option), raw until their values are
  understood, and read unsigned as the car sends them (0-255; the getters return a byte).
  On the US and Canada EV6 and Ioniq 5; `-` on cars whose map lacks them.
- **The script check reads more shell forms:** continued lines, `a|b)` case patterns and
  nested parentheses in `$(( ))` no longer show up as missing commands.

## 1.0.2 (2026-11-04)

### Fixes

- **NEMESIS starts on time, for real this time.** 1.0.1's fix didn't work on the cars:
  the head unit's shell keeps copies of a job's output above fd 9 while it sets up the
  job's redirections, so the boot hook's background NEMESIS sync still held `hmgapid sh`,
  and NEMESIS still started about two minutes late (US EV6). `hmgapid sh` now finishes
  when its command exits, whatever a background job still holds.
- **HMG-API never holds up NEMESIS's start.** HMG-API's boot hook is now one line,
  `hmgapid boot`, which returns at once: it starts HMG-API if the zygote hasn't already,
  and runs its boot steps (`/data/hmgapi/boot.sh`) detached, alongside NEMESIS instead of
  before it, once per boot. So no slow boot step (an `engine recover` after a cut-off
  apply, say) can make NEMESIS wait either.
- **HMG-API starts with NEMESIS too.** HMG-API's NEMESIS package has a boot service
  that runs the same `hmgapid boot`, so HMG-API starts even when a NEMESIS install or
  update has rewritten `install-recovery.sh` without HMG-API's block. Whichever comes
  first starts HMG-API; the other does nothing. Cars without NEMESIS start from the boot hook alone, as before.

## 1.0.1 (2026-11-03)

### Fixes

- **NEMESIS starts on time again.** With 1.0.0, NEMESIS showed no packages and "daemon
  not running" for about two minutes after every start: the boot hook's background
  NEMESIS sync (`(sleep 120; hmgapid engine nemesis-sync) &`) inherited `hmgapid sh`'s
  output pipe, so the boot script waited on that line, above NEMESIS's own start.
  `hmgapid` now hands a command only fds 0-2.

## 1.0.0 (2026-11-03)

HMG-API replaces HMG Leafia Plus 1.x. Leafia was one NEMESIS package for wireless
CarPlay and Android Auto; HMG-API is a mod manager. Any number of mods can be
installed together, none of them overwrites another, and removing one puts back
exactly what it changed.

**Tested on:** a US Kia EV6 260507 (2026-10-31, `docs/car-test.md`): the hook runtime,
mods, the app, buttons, the side panel, Android Auto turn-by-turn and projection events,
the MICOM recording, the Car Report, wireless CarPlay and Android Auto. HMG-API's
hook map verified on the US EV6 260507 (331 of 331 points); US Ioniq 5 260507 and Canadian
EV6 and Ioniq 5 260206 mapped from their stock files, to check on a car once. Not yet:
Ioniq 5 260903 (being checked), installs without adb, the conditioning checks below.
HMG-API runs on any Gen5W navigation head unit. A car's hook map (US Kia EV6 260507
today) turns on the parts that change the car's own apps; without one, or for points a
map lacks, only those parts stay off and the app says why.

### For owners

- **Install** from a USB stick (with or without NEMESIS), as a NEMESIS package, or
  over adb. Uninstalling puts every file and setting back to the stock bytes.
- **Mods as NEMESIS packages** (`<mod>-<version>-nemesis.zip`): install, update and
  uninstall a mod from NEMESIS Manager or a stick. HMG-API's engine does the work, with
  the same checks as the app; uninstalling puts the mod's files back to stock. Authors
  make one with `tools/mknemesismod.sh`.
- **The HMG-API app** (its own menu tile and ★ choice): a status bar (hooks on, changes
  not applied, restart needed) with *Apply changes* (a plan of what will change before
  anything does), *Check USB updates* and *Restart unit*; tabs for **Mods** (each mod's
  state in colour, switch, settings, log), **Settings** (vehicle, updates, phone
  projection, hook map, about), **Car Report** and **Logs** (HMG-API's own log, kept
  since the start).
- **Car Report:** checks how HMG-API fits the car and maps it from its own software on
  the spot; saved to a USB stick, with a QR code that opens a filled-in GitHub issue.
  Model-level facts only, logs scrubbed. Since beta 2 it also holds the head unit's
  network: the stock firewall (its service, script, rules and counters), routes,
  and the packets the firewall dropped (device addresses removed).
- **Asked first:** the first time a mod uses a car command, HMG-API asks you on screen
  (once per mod and command; giving back never asks).
- **Mods are signed by their author.** Updates must come from the same author key
  as the installed mod, so nobody can install over someone else's mod. A mod from
  an author not on HMG-API's trusted author list installs with a warning.
- **Nothing is hidden.** The plan lists, per mod, the apps it installs, the services
  it runs, the car readings and commands it uses, the buttons it binds, its side
  panel pages and its Android Auto settings. When two mods want the same thing (a
  button press, Android Auto's density), the plan says which one has it, and you can
  pick the other.
- **Wireless CarPlay and Android Auto** are now a mod, with the same features as
  Leafia 1.x (turn-by-turn in the cluster and HUD, the CarPlay Bluetooth bridge,
  extra audio formats), and no app or library file replaced: the changes are made in
  memory as the apps load.
- **OTA updates** stay blocked by default while HMG-API is installed (USB and dealer
  updates still work), so an update can't silently remove it.
- **Startup notice:** a switch in the app (off by default) lets a mod dismiss the
  notice shown at start. It says what it skips.
- **With a NEMESIS package that does the same** (since beta 3): files a package
  changed and then put back when it was uninstalled no longer stop HMG-API ("changed
  outside HMG-API"): a mod's line edits go on the file as found, and an exact file
  that is stock again is built on again; a file no mod wants any more is let go. A
  file a mod adds that a package already added names the package to uninstall
  first. NEMESIS packages' own backup names (`featurexml.<onebin>.cfg`, `perm.*`,
  `*.absent`) are recognized.
- **The NEMESIS download** (since beta 3) is laid out like NEMESIS's own packages:
  unzipped onto a stick, its `NEMESIS.data` (`type=install`) installs
  `packages/hmgapi.zip`. Before, it was the bare package, which NEMESIS's USB handler
  reports as invalid when it's unzipped onto a stick, and doesn't see as a zip copied
  onto one.
- **NEMESIS descriptor 1.1** (since beta 4): `version=1.1` (the descriptor's),
  `type`, `package-version` (dotted numbers: a beta of 1.0.0 is 0.99.<beta>),
  `short-desc`, `detailed-desc`, `os` (`any`: every Gen5W car), `models`, `depends`, as
  NEMESIS's Package Store takes them. `hmgapi-<v>-nemesis-package.zip` is the package
  itself, for the store and `nemesis install`.
- **Opening the app without a tile** (since beta 5): NEMESIS Manager's **Launch** for
  HMG-API (and `hmgapid sh 'sh /data/hmgapi/open.sh'` over adb) opens the app,
  installing it first from the copy HMG-API keeps if it's missing. The tile and ★
  choice come from the hooks, so on a car without a hook map this was the missing way
  in (and to its Car Report). An app install that fails with Android up is tried again
  at the next restart, with a message on screen, instead of only a line in the log.
- **Install and uninstall scripts** (since beta 4): the installer checks the hook maps
  with the rest of the payload, before anything changes (it used to find them
  missing after `/system` was already changed); NEMESIS's preuninstall only takes an
  update for one when an HMG-API package is staged and the command isn't an
  uninstall (a stage left by an interrupted install made an uninstall do nothing);
  the uninstaller starts hmgapid if it isn't running, since restoring the mods'
  changes goes through it.
- **Hook maps lost when unzipping** (since beta 4): the payload had a file `MAPS` next
  to the folder `maps`. On FAT/exFAT sticks, Windows and macOS those are the same name,
  so one was lost when the download was unzipped there, and HMG-API installed without
  its hook maps (hooks off) or stopped on the MANIFEST check. The file is now
  `MAPS.md5`; the installer stops with a clear message if the maps folder is missing;
  every download is checked for names that clash without case or that FAT can't hold.
- **The network keeper** leaves another tool's rules ahead of HMG-API's if they can't
  drop anything (accept, return, log, mark), instead of moving itself back to the top
  every 10 s.
- **Hook maps for four more cars** (since beta 6): US Hyundai Ioniq 5 260507 (all
  trims) and 260903 (2023 on), Canadian Kia EV6 260206 and Hyundai Ioniq 5 260206.
  Made from official update files and owners' Car Reports. Until a map is marked
  verified (`tools/mark-verified.py` records an on-car `engine verify-map` in its
  `car.json`), hooks on that car wait for the owner's *Check the map on this car*.
  The US EV6 260507 is verified; the others are mapped; 260903 isn't confirmed yet. In NEMESIS, HMG-API shows as fully compatible on every Gen5W car.
- **The NEMESIS download is a Package Store list** (`type=list`, NEMESIS 1.16 or
  newer): HMG-API and each mod's NEMESIS package, picked on screen. Mod packages need
  HMG-API 1.0 or newer (`depends="hmgapi@>=1.0"`), so NEMESIS installs HMG-API first.
- **HMG-API and NEMESIS show the same thing** (`engine nemesis-sync`): HMG-API and every
  mod installed by any route are listed in NEMESIS 1.16 or newer, and taken off when
  they're removed. HMG-API does every install and uninstall; the sync runs after each
  one, at boot and by hand, and fixes what doesn't match. Uninstalling a listed package
  in NEMESIS Manager uninstalls through HMG-API. HMG-API's NEMESIS uninstall no longer
  runs a second time after HMG-API was uninstalled another way.
- **Battery conditioning starts once:** the `conditioning` command's 5-second keep-alive
  resent the station event (the start) with the route data, so the car was asked to
  start again every 5 s; on a US EV6 its conditioning indicator stayed off. It now
  resends the route data only, as Launchpad does.
- **Battery conditioning checks the car** ([#68](https://github.com/Open-HMG/HMG-API/issues/68),
  Launchpad's checks): a start is refused when the car isn't READY, Battery Conditioning
  is off in the EV settings, or the car is already conditioning; a warm pack (EV6 and
  Ioniq 6 20 °C / 68 °F, Ioniq 5 21 °C / 70 °F) is refused unless the request ends with
  `warm`. If the car's indicator isn't on within 5 minutes (EV6) or 2 (others), the
  request is stopped and reported. New readings `hv.conditioning_active`,
  `hv.battery_temp_min`, `hv.conditioning_failure`, `conditioning.state`; 12 new hook
  points, mapped on every car with stock files. Not yet tested on a car.
- **Boot hooks kept after a NEMESIS update:** NEMESIS's install and its updates write
  `/system/etc/install-recovery.sh` as a whole new file, which dropped one of HMG-API's
  two boot hooks (the one in `qb_runtime.sh` still started it). At each start
  `hook-check.sh` puts a missing hook back and says so in `install.log`.
- **Incompatible NEMESIS packages** (`install/nemesis/conflicts.txt`, `!<id>` in
  `depends`): HMG-API with HMG Leafia Plus (`wireless.carplay.aa`), and with
  `carplay.session` and `voicehandler.vr-gates` until we know they don't clash; the wireless mod with
  `wireless.projection` and `projection.tbt`; the adb mod with `adb.tcp`. NEMESIS
  refuses to install one while the other is installed.
- **Install anyway** (since beta 6): a mod whose author didn't list your car or
  software can be installed at your own risk, with a warning first (`--any-car` over
  adb); every file it changes is still backed up and put back on removal.
- **"No Wi-Fi chip found"** (fixed in beta 6, #10): the chip is only powered once Wi-Fi
  or the hotspot has been on, so HMG-API now also recognises it from its driver and
  remembers it once seen.
- **Two mods with code** (fixed in beta 6) could stop the head unit from starting: both
  `hooks.jar` files shared one cache, and the boot guard then turned hooks off. Each
  mod has its own cache now.
- **The app's menu tile** is HMG-API's logo in the launcher's own style, day and night,
  with a greyed-out version.

### For mod authors

A mod is a folder with a `mod.json`; everything below is declared there, shown to the
owner in the plan, and undone when the mod is turned off or removed. Reference:
`docs/mod-reference.md`. An existing package can be offered as a mod as well, side by
side with it: `tools/mod-draft.py` drafts its `mod.json`.

- **Hooks:** Java methods in any app, by stable hook point names mapped per car
  (`core/hookpoints`, `maps/`), never by an app's obfuscated names. Native library
  patches in memory (`hooks.native`).
- **Your own APK** (`apps`): installed, turned off and removed with the mod.
- **Services:** scripts or `app_process` jars, run as root, system or your app's own
  user; restarted with backoff, logged, stopped when the mod is turned off.
- **The client library** (`hmgapi-client.jar`): your app and services ask HMG-API
  for their settings, services, logs, USB folders, readings and commands, without
  root.
- **Vehicle readings** (22, by name: gear, speed, steering angle, pedals, 12V and HV
  battery, conditioning and its indicator, pack temperature, charging, odometer, seat heat, guide lines), read through
  the car's own services and shared between mods.
- **Vehicle commands**, each reviewed and guarded: charge door (park only), seat
  heat, wheel heat, battery conditioning, ambient light (one mod at a time), parking
  guide lines, rear camera turns, startup notice (owner's switch).
- **Buttons** (`input`): 40 head unit, steering wheel and overhead buttons. A held
  button is a mod's shortcut (the car's hold gives way; a short press still reaches
  the car); a short press can be watched or taken; knobs report every click. Star
  keys: the short press stays the owner's pick in the car's menu, the hold a mod's.
- **Side panel pages:** a standard Android app widget from your app, in the
  right-hand split screen.
- **Phone projection:** Android Auto density, sensors (no tap limit, EV sensor
  types), fuel and connector types; events for Android Auto and CarPlay sessions,
  guidance and navigation messages.
- **Network** (since beta 2): firewall rules (filter, nat, mangle; any chain),
  routes, routing rules and `net.*` sysctls, declared in `mod.json` and kept in place
  by HMG-API's network keeper even when the stock firewall reloads. Rules go in
  HMG-API's own chains, checked before the car's; hotspot-only rules need nothing
  more, anything that can reach the car's own network needs the owner's
  `overrides.allow_network`. Found on the Ioniq 6, whose firewall allows the CarPlay
  ports only on the wired link.
- **Not while driving:** your app follows the car's own driving restriction and
  popup.
- **USB folders, tiles with day and night icons, the car's notices.** Tile pictures
  in the stock style from any PNG, JPEG or SVG: `tools/mkicon.sh`.
- **iAP2 (CarPlay) hook points** (since beta 6): the service starting and stopping, and
  the vehicle information and vehicle status switches, for mods such as EV routing.
  A mod's code file can now have any name, not only `hooks.jar`.
- **Shared files and settings:** feature flags, the Wi-Fi client, `media_codecs.xml`
  by codec name, list settings (enabled keyboards), and an install-time probe for
  decisions made on the unit.
- **MICOM watch** (owners and developers): records the frames the head unit gets
  from the car's MICOM, for mapping new readings with the community CAN projects
  (`docs/micom-map.md`). Listening only; identity never reaches the log.
- **Community mod catalogue:** one pull request (`tools/catalog.py add`) lists your mod
  on the wiki's Community mods page, linking your repository and your own signed
  release zip, and puts your author key on the trusted list. CI downloads the zip and
  checks its SHA-256 and signature; an entry's author key can't change.

### Compared with Leafia 1.x

- One mod per feature, installable together, instead of one package for all.
- No replaced app or library files: hooks and in-memory patches.
- Settings change without reinstalling; most changes apply without a restart.
- `stepofspec` is never changed.
