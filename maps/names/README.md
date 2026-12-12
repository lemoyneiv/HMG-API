# Name sets

An app's hook point names usually stay the same across many system builds, even when its
odex file changes (odex optimisation rewrites code against the framework beside it, but
leaves the name tables alone). So names are mapped once per **name set** and shared by every
build that has it.

    maps/names/<app>/<name set>.json     {"app", "name_set", "files", "points": {id: entry}}

- `tools/nameset.py <stock tree>` gives each app's name set: a hash of the name tables
  (strings, types, fields, methods, classes) of every file the app's points come from
  (`car.json` `app_files`). Same name set, same names: guaranteed, not guessed.
- Entries are as in the per-app map files, without `"sig"` and `"access"`.

A build in this form keeps in its `car.json`:

| Key | What |
|---|---|
| `namesets` | each app's name set on this build |
| `sig` | each pattern method's code signature on this build (generated) |
| `access` | each pattern field's accesses on this build: `<sig>@<n>`, the n-th field instruction of a method of its class that names it (generated) |
| `missing`, `files`, `products`, ... | as before |

`tools/maplib.py expand` builds exactly the per-app files the unit reads, as before.

## A new build

1. `tools/nameset.py <its stock tree>`: every app whose name set is already here is done.
2. For a new name set: `tools/map-car.py` on the tree, review as usual, then
   `tools/maplib.py namesets <car>` writes the new name set and the build's `car.json`.

`maplib.py namesets` refuses to write if two builds with the same name set disagree on a
name: that would be a mapping bug.

Builds with no stock tree on any maintainer's machine stay in the older form
(`maps/base/` plus the build's differences in `car.json` `names`) until stock files or a Car
Report give their name sets.

## On the car

The unit computes the same name sets (`NameSet.java`, the same bytes hashed: `map-test.sh`
checks the two agree). `maplib.py expand` writes `namesets.json` beside the maps it ships
(app -> name set -> builds), and the on-car mapper (`MapProbe`, `engine map-car`) takes an
app's names from a build with the car's name set: exactly that build's names, each checked
against the car's own classes, code signatures from the car's own code. Apps with a name set
HMG-API hasn't mapped are found by shape as before. `engine verify-map` still checks the
result on the car before hooks use it.

## From a Car Report

A Car Report from HMG-API 2.0 on carries the unit's name sets (`map_car.namesets`, and which
points came from them, `by_name_set`). `tools/report-map.py` keeps them in the build's
`car.json` (`reported_namesets`) and says which apps' name sets are already mapped; only the
new ones need a maintainer. `tools/maplib.py namesets` then moves such a build to the name set
form, the same as one with a stock tree.
