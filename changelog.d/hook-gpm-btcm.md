- **New hook point `androidauto.BtcmManager.connectivityStatus`** (with its class, `androidauto.BtcmManager`): GPM's
  `HfDeviceBTCMManager.IbtcmSetupConnectivityConnectionStatus(int, boolean, int)`, a
  synchronous call into the car's Bluetooth manager that GPM makes on the wireless Android
  Auto session's reader thread when the phone's pairing request comes in. When the manager is
  busy it can take several seconds, the phone's ping goes unanswered and the session ends
  (hmgapi-wireless-cp-aa#132); a mod can move the call off that thread. GPM's file list
  in every map now includes `com.broadcom.bt.jar`, the library the class comes from (DiPO's
  already did). So a unit whose `com.broadcom.bt.jar` was changed now runs without GPM's hook
  points as well as DiPO's; no known mod or package changes that file. `tools/check-maps.py`
  now fails a map whose `app_files` list for an app isn't the catalogue's `files`, since the
  car builds the map check's loader from that list.
- **Creta Electric India 260902:** with `androidauto.BtcmManager` and its method the map has 382 of 410 hook
  points. They come out the same from the stock files; with the 13 EV and sensor points, 15
  wait for a check on the car, so the map stays `mapped`.
