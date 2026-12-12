- **HMG-API no longer installs through NEMESIS.** No NEMESIS downloads in a release
  (`hmgapi-<v>-nemesis.zip`, `-nemesis-package.zip`, mods' NEMESIS packages), no NEMESIS package
  of HMG-API or of a mod, and the engine never lists HMG-API or its mods in NEMESIS. The mod SDK
  drops `mknemesismod.sh`, `nemesis-meta.py` and `nemesis-version.py`, and the mod workflow no
  longer builds NEMESIS packages. Install from the USB stick; over adb, `hmgapi-adb.sh` needs
  HMG-API running already (it no longer borrows NEMESIS's root). On a unit that already has both
  from HMG-API 1.x, the listings 1.x made keep working until the owner moves off NEMESIS:
  `engine nemesis-sync` keeps their uninstall hooks current and unlists mods removed in HMG-API,
  and uninstalling a listing in NEMESIS Manager still removes the mod, or HMG-API. A mod's own
  NEMESIS package (made for 1.x) no longer installs it: the engine refuses and says the mod's zip
  is inside it (`mod/package.zip`), for `HMGAPI/updates` on a USB stick.
