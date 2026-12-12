# Notices

## NEMESIS

HMG-API builds on [NEMESIS](https://github.com/xwtk/hmg_nemesis) by xwtk (AGPL-3.0), which opened these head units to the community: HMG-API 1.x installed as a NEMESIS package and ran alongside it; from 2.0 it installs on its own. Parts derived from NEMESIS keep its copyright:

- `core/hmgapid/hmgapid.c`: the root daemon design (socket service, the `/system` remount that keeps the mount's flags) comes from NEMESIS's `native/su.c` and `native/util.c`.
- The DSP OTA install path (`install/usb`) uses the same entry point NEMESIS documented.

## Xposed

The Dalvik hook mechanism (`core/loader`) follows what Xposed (rovo89, Apache-2.0) did on Android 4.x; no Xposed code is included.

## EQ Engine

The car volume readings (`volume`, `volume.stream`, `volume.muted`) read the car's audio service the way [EQ Engine](https://github.com/alexkozler/Gen5W-EQ-Engine) by alexkozler found for its Loudness: `getVolume(stream, 0)` is the volume the car shows, and the stream numbers its car logs explained. HMG-API checked this against the stock framework; no EQ Engine code is included.

Mods' audio effects (patches.json `"effects"`, `AudioEffects`) answer what EQ Engine needs from HMG-API. Two parts follow EQ Engine: the guard that turns effects off when Android's audio server keeps crashing with them is the idea of its crash watch (HMG-API's own code and thresholds), and that CarPlay's music skips Android's mixer comes from its documentation (checked on the stock CarPlay library).

## HMG Leafia Plus

`tools/lpatch`, `tools/mkrecipe.py` and `tools/mkdelta.py` come from HMG Leafia Plus 1.x (same author and licence).
