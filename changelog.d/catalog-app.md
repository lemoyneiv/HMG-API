- **Get mods: HMG-API's catalogue on the head unit.** Mods tab → Get mods lists `catalog/`
  (each mod's own GitHub release, pinned by SHA-256 and author key) with what installing it
  would do here; Install downloads it over home Wi-Fi and installs it. No server of our own:
  the catalogue comes from `catalog/index.json` when there is one (`tools/catalog.py index`),
  else from GitHub's listing of the folder. Engine: `catalog`, `catalog-plan`, `catalog-install`.
- **Updates.** Mods tab → Updates (with how many) lists installed mods with a newer catalogue
  version, and a newer HMG-API release (on a pre-release, only that version's next ones), with
  its release notes, Update and Update all (each mod that can go; the ones that can't are listed
  with why). "Install anyway" is per mod and says for what: not listed for this head unit, or an
  author who isn't on the trusted list. A mod's row in the list says "update x.y.z". A new mod
  that takes over from an installed one (its `"replaces"`) shows as "Replaces <name> <version>
  → <version>" with a Replace button, and the confirmation lists the old mod's removal. HMG-API checks by itself each time
  home Wi-Fi comes up, at most every 6 hours (owner switch `no_update_check` turns that off), and
  can also download and stage the mods' plain updates then (`auto_stage_updates`, off by
  default): they wait aside until the owner applies.
  HMG-API itself only updates on the owner's tap: its update zip is checked against its
  release's `SHA256SUMS`, then against the release key as from a USB stick. Engine: `updates`,
  `update <id>... | --all | hmgapi`, `update-check`; `logs/hmgapi/updates.log`.
