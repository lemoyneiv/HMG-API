- **Android still starts when the zygote wrapper's stock copy is missing or wrong.** The
  wrapper used to stop when `app_process.hmgapi-stock` was gone, empty or itself a wrapper
  (#397, #400): no zygote, Android never came up, and only adb (if it was already on) or the
  dealer could fix it. It now falls back to the stock backup the install keeps in
  `/data/hmgapi/stock/system/bin/app_process`, so Android starts and the unit can be
  repaired from there. It never runs a file that is an HMG-API wrapper or NEMESIS
  LivePatch's script, either as the stock copy or as the backup, so it can't loop; the
  kernel log says which one ran (`hmgapi-hook: falling back to ...`). (The fallback started
  in #436, which ran an ELF backup; this one also refuses a wrapper or LivePatch's script
  there.) Each copy's md5 is checked as it's read: a known stock build runs first, so a
  copy whose start is whole but whose later blocks never reached storage gives way to a
  known backup, and a copy stock.txt doesn't know runs only if it's an ELF binary (a forced
  install's build). A start that runs nothing isn't counted by the boot guard, so a unit
  waiting for its rescue stick comes back with hooks on. Every `app_process` caller then runs the backup, the shell user's `am` and `pm`
  too, so it is runnable by anyone (its folders can be passed through but not listed, the
  file is 0755 as on `/system`; only root can change either). If the backup is gone too, a
  USB stick (FAT32, exFAT or NTFS) with `HMGAPI-RESCUE/app_process` is used when its md5 is
  a known stock build (the list in `install/common/stock.txt`, built into the wrapper: a
  stick can't add to it). It becomes the backup and Android starts. Nothing else on the unit
  is needed, hmgapid included: the zygote is started again every few seconds, so a stick
  plugged in at any time is found, and the first try in a boot also sets `sys.boot.vbus=on`
  (otherwise set by Android) so the port has power. Nothing is written to `/system`. The USB
  stick installer now leaves that file on its own stick: after an install or update it
  copies the unit's stock `app_process` (only a known stock build) to
  `HMGAPI-RESCUE/app_process`, so the install stick is the unit's rescue stick (the stick's
  README says to keep it). Any time after an install, Settings > Recovery stick in the
  HMG-API app makes one on every stick plugged in (`hmgapid engine rescue-stick`).
  Tested on a Gen5W head unit emulator, not a car (stock copy deleted with hmgapid gone,
  stock copy replaced by a wrapper, and stock copy, backup and hmgapid all gone, with the
  stick in at power-on and plugged in later, on FAT32, exFAT and NTFS sticks; Android
  finished starting each time). Not yet on a car: the emulator can't show whether a real
  unit powers the USB port this early. The known-build order and the boot guard's give-back
  are tested off-car only.
