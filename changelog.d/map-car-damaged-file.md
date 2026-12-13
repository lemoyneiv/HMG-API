- **A damaged hook point catalogue file says which one, and the Car Report says map-car didn't
  run** (#470). On a 2022 Ioniq 5 (NEEV.USA, 260903) one of `maps/catalogue/*.json` was all zero
  bytes after the install had checked it, so every `map-car` stopped with "JSON: unexpected
  character '\u0000' at offset 0", naming no file, and the report summed it up as "null hook
  point(s) found". The error now names the file and says to install HMG-API again; the report,
  its Markdown and the issue link say "didn't run, <why>". By htunnicliff (#476). Tested off-car
  (`core/runtime/local-map-test.sh`, a new case that fails before this change).
