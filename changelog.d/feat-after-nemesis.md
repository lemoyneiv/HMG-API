- **After NEMESIS is removed, HMG-API checks itself.** On a unit that had both, the first start
  after NEMESIS is gone (the owner's Wipe NEMESIS in NEMESIS Manager) runs `after-nemesis.sh`, after
  `hook-check.sh` has put the boot line back. It checks `app_process` (HMG-API's wrapper with a
  known stock binary behind it), the boot line in both boot scripts, HMG-API's `/system` files
  against its install record, and that the hooks are on (not turned off by the boot guard or by an
  uninstall that didn't finish). It names what NEMESIS left: a LivePatch script still at
  `app_process` is a leftover, NEMESIS's to remove; `/data/nemesis`, NEMESIS's boot lines (which do
  nothing without it) and SELinux now Enforcing are notes. HMG-API never removes or changes any of
  NEMESIS's files. The app shows a pill with the result. An all-clear, or only what NEMESIS left,
  can be hidden; HMG-API's own problems can't. Anything off is checked again at the next start, so
  the notice clears once it's fixed. Off-car tested only.
