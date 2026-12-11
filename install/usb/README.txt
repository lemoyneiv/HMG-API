HMG-API @VERSION@ - USB stick
============================

Copy everything in this folder to the top level of an empty USB stick (FAT32).
Then pick one of these. The head unit restarts when it's done.

Put the car in P first and keep it there until the head unit has restarted.
Shifting into reverse while an install runs can cut it off half done. HMG-API
refuses to install when it can tell the car isn't in P. An uninstall always
runs, but then the head unit doesn't restart on its own: restart it once in P.

A. The head unit has nothing installed yet (no NEMESIS):
   1. Plug the stick into the car's USB port.
   2. Open Engineering Mode > USB Copy > DSP > Update OTA.
   3. Messages show "HMG-API ... installing", then "HMG-API installed, restarting".
      The OTA screen then shows error 684. That's expected: nothing is undone.

B. NEMESIS is installed: this stick doesn't install HMG-API alongside NEMESIS.
   Uninstall NEMESIS first with NEMESIS Manager (Wipe NEMESIS), restart the head
   unit, then follow A.

C. HMG-API is installed: the HMG-API app offers the update from HMGAPI/updates.
   That folder also holds the mods (install them from the app).

Uninstall with the stick (route A): add an empty file named UNINSTALL to the
HMGAPI folder (UNINSTALL-PURGE also deletes HMG-API's data: mods, settings,
backups). Every change HMG-API or its mods made goes back to stock.

If installation stopped partway, installing the fixed package again (route A
or B) completes the installation and keeps HMG-API installed. To remove it
instead, use a complete current USB package with HMGAPI/UNINSTALL. The stick carries its own uninstaller, so cleanup also works
when the failed installation never saved one on the unit. Recovery stops if
the required stock backup cannot be validated; check HMGAPI/install.log.
When a newer release is installed, an older stick uses the on-unit uninstaller
if it exists, so that release's file list and stock checks are retained.

The result is written to HMGAPI/install.log on the stick.

Keep this stick. After an install or update (route A), HMGAPI-RESCUE/app_process
on it is your head unit's own stock app_process. If Android ever stops starting
because HMG-API's copy of that file was lost, plug this stick in and switch the
car on: HMG-API takes the file from the stick (only a checked stock build) and
Android starts again. It works with FAT32, exFAT and NTFS sticks.

Take the stick out afterwards: with it in, the head unit can try to start
wired Android Auto.

Only for the cars and firmware HMG-API supports (see the compatibility page).
On anything else HMG-API stays off and says why.
