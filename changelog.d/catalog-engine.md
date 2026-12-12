- **A mod can take over from another under a new id** (`"replaces"` in mod.json and its
  catalogue entry, as `requires`), when the old mod's author agrees: both signed with the same
  key, or the old key signs a step for the old id into the new mod's `key-handover.json`
  (`Signing handover <folder> <old key> <new key> <old id>`; `catalog.py add` records it in
  `"replaces_keys"`, and the install checks it, and that the package's own signed `mod.json`
  names the old mod and its installed version). The Updates list offers it to owners of the
  mod it replaces ("Replaces <name> <version>"), and once the old mod is out of the catalogue
  `update <old id>` installs it instead, off if the mod it replaces was off. Installing it removes the replaced mod in the same
  plan, after the new one is in, carrying over each setting the owner changed where the new
  mod has the same key and kind of value (a choice only if it's one of the new options); the
  next apply puts both into effect together. If the removal fails, the new mod stays off. A
  mod requiring the replaced one stops the plan, and the automatic check never stages a
  replacement. `catalog.py` checks the fields and copies them from the zip; a version bump
  adding them isn't auto-merged.
- **A mod can move to a new author key** without owners removing it: the old key signs
  `key-handover.json` (`Signing handover`), and an update by the new key goes in only when
  those steps lead from the installed key to it. The catalogue takes the new key the same way
  (`"key_from"`), always through a maintainer. So each mod can have its own key.
- **Dependencies are installed with a mod.** A mod's `requires` (copied into its catalogue
  entry by `catalog.py add`, and read again from the downloaded zip's `mod.json`) are met
  by what's installed, or by the catalogue's version, installed first; a required mod that's
  turned off is turned on. Loops, conflicts, a requirement newer than the catalogue's or not
  in it, an unreadable range, and a mod for a newer HMG-API are refused before anything is
  downloaded or installed. The result is checked as a whole: every mod that will be on keeps
  what it requires (an update that breaks another mod's range is refused), and conflicts count
  whichever side lists them. Every mod zip is downloaded and checked (SHA-256, signature,
  author key, HMG-API, car) before the first install. When a mod zip requires more than the
  plan said, nothing is installed and the new plan is shown for a second OK. Removing a mod
  others require says which won't load.
- **A first install from the catalogue needs a known author.** The catalogue isn't signed, so
  a new mod's author key from it must already be on the head unit's trusted author list (which
  only HMG-API's releases bring), or the owner says yes for that mod.
- **Staged updates wait for apply.** The automatic check stages only plain updates (nothing new
  installed or turned on, signed with the installed key) into `/data/hmgapi/pending/`, which
  nothing loads; `engine apply` puts them in place first and keeps the previous version in
  `/data/hmgapi/previous/`.
- **HMG-API's own HTTPS** (`/data/hmgapi/lib/libhmgapi_fetch.so`, `core/fetch`): Android 4.4's
  Java TLS can't reach GitHub, so the engine uses the unit's own `libssl.so` (TLS 1.2), on a
  socket marked for home Wi-Fi only, with its own DNS lookup on home Wi-Fi's server. Tested
  first as a mod on an Ioniq 5 US 260507 (HMG-API rc.10): the catalogue and three mods
  over home Wi-Fi, each with its SHA-256. Each socket has home Wi-Fi's mark and is bound to
  `wlan0`, or the call fails (never an unmarked socket on the main table's mobile data, even
  before the fwmark rule is in), with 20 s send and receive timeouts (connect, the handshake,
  each read). The DNS server comes from home Wi-Fi's lease (there only while its route is up,
  not a leftover `dhcp.wlan0.dns1`), asked on the same kind of socket. An answer the server
  didn't end with a TLS close counts only when its Content-Length or last chunk says it is
  whole; chunk sizes are hex digits only (a negative one passed the cap), and a broken body
  leaves no `.part`. Each call has its own answer file, opened `O_EXCL` and `O_NOFOLLOW`.
