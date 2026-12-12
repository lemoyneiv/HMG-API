- **One install or uninstall at a time.** The USB stick carried both the Engineering Mode
  install and a `NEMESIS.data`, so on a unit with NEMESIS both could start the same install at
  once, each swapping `app_process`. `install.sh` and `uninstall.sh` now take a lock first
  (`/dev/.hmgapi-install`, gone at every restart, taken over when its holder has ended) and
  refuse with "another HMG-API install or uninstall is running" while it's held; a USB stick
  refused so stops there, with no restart, so the run holding the lock isn't cut off. The stick no
  longer has a `NEMESIS.data` or the NEMESIS package (HMG-API isn't installed alongside NEMESIS).
