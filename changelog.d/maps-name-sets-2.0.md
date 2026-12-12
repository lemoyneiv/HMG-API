- **Maps for every 2026 build we have stock files for, and hook point ids in one style.** 14
  new maps from stock files (Kia US/Canada 260903 among them), and every build mapped again:
  870 hook points that were missing on builds whose stock files have them are now mapped, so
  mods that need them (the EV readings and EV routing points, for example) load there. Hook
  point ids now read like the code they hook (`framework.BcmService.driverSeatHeatState`,
  `androidauto.SensorSource.shutdown`; `docs/hook-naming.md`). Old ids keep working everywhere,
  with a warning naming the new one, until a later release removes them, announced ahead. The on-car mapper reuses the
  names of a build with the same app (its name set), checked against the car's own classes
  and code (a reused class or field only while no other one fits as well), and the Car Report carries the car's name sets. The Ioniq 5 US 260903 map is
  marked checked on a car. Off-car only; the mapper and Car Report run on a car with the 2.0
  alpha build.
