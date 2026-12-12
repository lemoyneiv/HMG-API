# NEMESIS listings left by older releases

HMG-API 2.0 doesn't install through NEMESIS, isn't installed alongside it (a new install on a
unit with NEMESIS stops, `install/common/install.sh`), and never lists itself or its mods in
NEMESIS's package list.

Units that already have both, from HMG-API 1.x, still carry the listings 1.x made
(`/data/nemesis/apps/hmgapi` and `hmgapi.<id>`). Until the owner moves off NEMESIS, two hooks
keep those listings from doing harm. `engine nemesis-sync` (`NemesisSync`) copies them into
every listing on each run, and unlists `hmgapi.<id>` once that mod is gone from HMG-API:

| File | NEMESIS runs it | What it does |
|---|---|---|
| `scripts/preuninstall.sh` | before it removes the `hmgapi` listing | HMG-API's sync, an update or NEMESIS's wipe: only the listing goes. The owner uninstalling it in NEMESIS Manager: HMG-API's own uninstall (`uninstall.sh`), as for keeping NEMESIS and removing HMG-API. |
| `mod/scripts/preuninstall.sh` | before it removes an `hmgapi.<id>` listing | the same for a mod: only the listing goes, or the owner's uninstall removes the mod from HMG-API (`engine remove <id> --from-nemesis`). |

`install.sh` copies them from the payload (`nemesis/`) to `/data/hmgapi/nemesis`, and
`uninstall.sh` unlists every listing itself, after refreshing its hooks. Tests:
`install/nemesis/mod-test.sh`, `install/nemesis/sync-test.sh`.
