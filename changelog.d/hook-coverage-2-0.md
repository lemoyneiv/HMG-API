- **207 more hook points (630 in all), checked when a mod is installed, and mods' audio
  effects** (#551).
  - New apps mods can hook: climate, USB music, SystemUI, EV, vehicle settings, MediaGate,
    Bluetooth audio, the general, sound and display settings, voice, navigation and phone
    projection; and more of the framework, the right screen, CarPlay, Android Auto and iAP2.
    Each maps on every build that has its code. Call and driving points are observe-only.
  - The install screen and `engine install` say what a mod's hooks meet on this car: hooks
    that won't load here and why, safety functions, points this car leaves out, missing
    requirements, native recipes that don't fit. Notes only; nothing is refused for them.
  - A point on an app this car doesn't install no longer stops a mod from loading: that hook
    just never runs there, and the plan, the mod's log and the Car Report say so.
  - New vehicle readings: the car's volume (`volume`, `volume.stream`, `volume.muted`) and
    what it was built with (`option.trim`, `option.doors`, `option.rear_camera`,
    `option.right_hand_drive`, raw for now). The Car Report lists the options.
  - A mod can add its own audio effects (`"effects"` in patches.json). HMG-API test-loads each
    library first, outside the audio server, and leaves out one that crashes or hangs, since
    an audio server crash during start-up can restart the head unit at every start. From the
    unit's start, a guard turns a mod's effects off if the audio server crashes in its
    library, and every mod's effects off after repeated crashes; `engine audio-effects on`
    turns them back on. The changes take effect at the next start; reverse stays stock.
  - Off-car and on an emulated head unit only; the car checks go with the 2.0 alpha build.
