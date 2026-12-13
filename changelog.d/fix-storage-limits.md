- **HMG-API no longer slowly fills `/data` or rewrites the same files every few seconds.**
  `hmgapid.log` used to grow forever: every request but `ping` added a line, and with home
  Wi-Fi on, the keeper's readings added one every few seconds (up to about 2 MB a day). Now it
  moves to `hmgapid.log.1` at 256 KB, and successful plain reads (`vehicle`, `version`,
  `whoami`, `setting-get`, `log`, `service-log`, `micom-log`) aren't logged at all; refusals
  and failures still are. A log that grew past 512 KB under an older release is emptied (a line
  says how big it was) instead of being kept as `.1`. The Car Report now reads both files.
- **Old reports are cleaned up.** `public/reports` keeps the newest 5 Car Reports and the
  newest 3 problem logs (each can be up to 16 MB), and says when it removes older ones.
  Copies on USB sticks are left alone.
- **Removing a mod removes its logs and service data** (`logs/<mod>`, `run/<mod>`). Before,
  they stayed on `/data` for good. Its settings still stay.
- **The home Wi-Fi keeper writes less.** `wifi.json` is written when it changes, or every 20 s
  at most to show the keeper is still running (it used to be every 2 to 10 s), and the list of
  networks it sees is refreshed at most once a minute. Tested off-car only.
