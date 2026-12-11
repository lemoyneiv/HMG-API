# Hook point names

Every hook point has a stable id that mods and HMG-API use instead of an app's own
(often obfuscated) names (`core/hookpoints/README.md`). This page is the convention for
those ids. `tools/rename-points.py` applies it and writes the table below; the old ids keep
working (see "Old ids").

## The shape

    <app>.<Class>.<member>

- **app**: lowercase, one word, says what the app is: `carplay`, `androidauto`,
  `rightscreen`, `bluetoothsettings`, `framework` (the system framework and its services).
- **Class**: PascalCase. Acronyms are written as words (`BcmService`, not `BCMService`).
  A class keeps the stock component's acronym so a mapper can find it: `Bcm` (body control),
  `Usm` (owner settings), `Datc` (climate), `Pgs` (parking guidance), `Hscan` (telematics CAN),
  `Hev`, `Gpm`, `Dipo`, `Iap2`. An acronym nobody outside the code knows is spelled out
  (`PhoneProjectionService`, stock `PPService`). When the stock class name isn't
  obfuscated, the class says the same thing (`RegulationActivityManager`).
- **member**: camelCase, words spelled out (`driverSeatHeatState`, not `drv_seat_heat_state`).
- A member's class is its id without the last segment: `launcher.MenuList.load` is a member
  of `launcher.MenuList`. So a class and its members always rename together.

## Members

| Kind | Rule | Examples |
|---|---|---|
| constructor | `new` | `launcher.MenuEntry.new` |
| Binder stub of an interface | `<Interface>Stub`, cast with `asInterface` | `framework.BcmServiceStub.asInterface` |
| yes/no | `is…` / `has…` | `framework.HscanService.isMoving`, `framework.GpmManager.isInCall` |
| a stock method with a real name | its own name in camelCase | `framework.Resources.getDrawable`, `iap2.Iap2Service.onCreate` |
| an obfuscated method or field | what it does | `launcher.MenuList.items`, `carplay.Iap2Manager.bluetoothAddress` |
| one thing on several seats | `<seat>SeatHeat<what>`, seats `driver`, `passenger`, `rearLeft`, `rearRight` | `framework.BcmService.rearLeftSeatHeatOption` |
| units | in the name when there are several | `framework.DatcStatus.outsideTempFahrenheit` |
| raw byte version of a call | `…Frame` | `framework.NavigationCluster.updateLaneFrame` |
| a stock overload nobody has described yet | the stock name, overloads `B`, `C` | `framework.NavigationCluster.updateTbtSubInfo2B` |

Don't repeat the class in the member (`PhoneProjectionService.connect`, not `connectPp`), and don't
abbreviate a member unless the abbreviation is the everyday word (`12v`, `Ssid`).

## Old ids

Ids from before this convention keep working. `core/hookpoints-aliases.json` (compiled into HMG-API as `PointAliases`) maps each old id
to its new one, and every place that takes an id (`Points`, `mod.json` `hooks.points`, mod
permissions, the SDK's point check) accepts both. An old id gives a warning naming the new
one: in the mod workflow and the SDK's `check-points.py`, and once per id in the log on the
unit. Old ids stay until a later release removes them, and that removal is announced ahead.

Renaming a point that already follows this convention: add its current id as an alias of the
new one, and point every alias that named the current id at the new one too. Aliases are never
chained (`PointAliases` looks an id up once), and `rename-points.py --check` fails on an alias
whose target isn't a catalogue id.

## Adding a point

Name it by these rules. `tools/rename-points.py --check` (run by the tests) fails if a new
point's id doesn't follow them, so a word choice the rules can't make goes in its `MEMBER` or
`CLASS` list.

## Every id

<!-- table: tools/rename-points.py -->

| Old id | New id | Words changed |
|---|---|---|
| `btsettings.projection_helper` | `bluetoothsettings.ProjectionHelper` |  |
| `btsettings.projection_helper.device_connections_available` | `bluetoothsettings.ProjectionHelper.deviceConnectionsAvailable` |  |
| `btsettings.projection_helper.open_device_connections` | `bluetoothsettings.ProjectionHelper.openDeviceConnections` |  |
| `btsettings.projection_helper.open_other_page` | `bluetoothsettings.ProjectionHelper.openOtherPage` |  |
| `btsettings.projection_helper.open_wireless_page` | `bluetoothsettings.ProjectionHelper.openWirelessPage` |  |
| `buttonsettings.adapter` | `buttonsettings.Adapter` |  |
| `buttonsettings.adapter.set_boolean_list` | `buttonsettings.Adapter.setBooleanList` |  |
| `buttonsettings.adapter.set_list_items` | `buttonsettings.Adapter.setListItems` |  |
| `buttonsettings.head_screen` | `buttonsettings.HeadScreen` |  |
| `buttonsettings.head_screen.adapter` | `buttonsettings.HeadScreen.adapter` |  |
| `buttonsettings.head_screen.checked_list` | `buttonsettings.HeadScreen.checkedList` |  |
| `buttonsettings.head_screen.cur_list` | `buttonsettings.HeadScreen.curList` |  |
| `buttonsettings.head_screen.init_custom_key` | `buttonsettings.HeadScreen.initCustomKey` |  |
| `buttonsettings.head_screen.init_list` | `buttonsettings.HeadScreen.initList` |  |
| `buttonsettings.head_screen.keycode` | `buttonsettings.HeadScreen.keycode` |  |
| `buttonsettings.head_screen.list_item` | `buttonsettings.HeadScreen.listItem` |  |
| `buttonsettings.head_screen.menu_list` | `buttonsettings.HeadScreen.menuList` |  |
| `buttonsettings.head_screen.set_selected` | `buttonsettings.HeadScreen.setSelected` |  |
| `buttonsettings.head_screen.title_list` | `buttonsettings.HeadScreen.titleList` |  |
| `buttonsettings.item` | `buttonsettings.Item` |  |
| `buttonsettings.item.get_shortcut` | `buttonsettings.Item.getShortcut` |  |
| `buttonsettings.item.new` | `buttonsettings.Item.new` |  |
| `buttonsettings.row` | `buttonsettings.Row` |  |
| `buttonsettings.row.is_check` | `buttonsettings.Row.isCheck` |  |
| `buttonsettings.row.set_check` | `buttonsettings.Row.setCheck` |  |
| `buttonsettings.wheel_screen` | `buttonsettings.WheelScreen` |  |
| `buttonsettings.wheel_screen.adapter` | `buttonsettings.WheelScreen.adapter` |  |
| `buttonsettings.wheel_screen.checked_list` | `buttonsettings.WheelScreen.checkedList` |  |
| `buttonsettings.wheel_screen.cur_list` | `buttonsettings.WheelScreen.curList` |  |
| `buttonsettings.wheel_screen.init_custom_key` | `buttonsettings.WheelScreen.initCustomKey` |  |
| `buttonsettings.wheel_screen.init_list` | `buttonsettings.WheelScreen.initList` |  |
| `buttonsettings.wheel_screen.keycode` | `buttonsettings.WheelScreen.keycode` |  |
| `buttonsettings.wheel_screen.list_item` | `buttonsettings.WheelScreen.listItem` |  |
| `buttonsettings.wheel_screen.menu_list` | `buttonsettings.WheelScreen.menuList` |  |
| `buttonsettings.wheel_screen.set_selected` | `buttonsettings.WheelScreen.setSelected` |  |
| `buttonsettings.wheel_screen.title_list` | `buttonsettings.WheelScreen.titleList` |  |
| `dipo.bt` | `carplay.Bluetooth` | yes |
| `dipo.bt.set_carplay_bt_address` | `carplay.Bluetooth.setCarPlayAddress` | yes |
| `dipo.btcm` | `carplay.BtcmManager` | yes |
| `dipo.btcm.register_listener` | `carplay.BtcmManager.registerListener` | yes |
| `dipo.carplay` | `carplay.CarPlayService` | yes |
| `dipo.carplay.decode_failure` | `carplay.CarPlayService.decodeFailure` | yes |
| `dipo.carplay.disable_bluetooth` | `carplay.CarPlayService.disableBluetooth` | yes |
| `dipo.carplay.disconnect` | `carplay.CarPlayService.disconnect` | yes |
| `dipo.carplay.force_key_frame` | `carplay.CarPlayService.forceKeyFrame` | yes |
| `dipo.carplay.iap_message` | `carplay.CarPlayService.iapMessage` | yes |
| `dipo.carplay.native_iap_send` | `carplay.CarPlayService.nativeIapSend` | yes |
| `dipo.carplay.restart_bonjour` | `carplay.CarPlayService.restartBonjour` | yes |
| `dipo.carplay.screen_timeout` | `carplay.CarPlayService.screenTimeout` | yes |
| `dipo.carplay.session_created` | `carplay.CarPlayService.sessionCreated` | yes |
| `dipo.carplay.session_finalized` | `carplay.CarPlayService.sessionFinalized` | yes |
| `dipo.carplay.session_started` | `carplay.CarPlayService.sessionStarted` | yes |
| `dipo.iap2` | `carplay.Iap2Manager` | yes |
| `dipo.iap2.bt_address` | `carplay.Iap2Manager.bluetoothAddress` | yes |
| `dipo.iap2.set_notify_on` | `carplay.Iap2Manager.setNotifications` | yes |
| `dipo.iap2_client` | `carplay.Iap2Client` |  |
| `dipo.iap2_client.manager` | `carplay.Iap2Client.manager` |  |
| `dipo.iap2_listener` | `carplay.Iap2Listener` |  |
| `dipo.iap2_listener.connected` | `carplay.Iap2Listener.connected` |  |
| `dipo.iap2_listener.disconnected` | `carplay.Iap2Listener.disconnected` |  |
| `dipo.iap2_listener.notify` | `carplay.Iap2Listener.notify` |  |
| `dipo.iap2_listener.owner` | `carplay.Iap2Listener.owner` |  |
| `dipo.iap2_proxy` | `carplay.Iap2Proxy` |  |
| `dipo.iap2_proxy.stop_route_guidance` | `carplay.Iap2Proxy.stopRouteGuidance` |  |
| `dipo.service` | `carplay.DipoService` | yes |
| `dipo.service.reset_usb` | `carplay.DipoService.resetUsb` | yes |
| `dipo.session_listener` | `carplay.SessionListener` |  |
| `dipo.session_listener.session_details` | `carplay.SessionListener.sessionDetails` |  |
| `dipo.utils` | `carplay.Utils` |  |
| `dipo.utils.is_support_wireless_carplay` | `carplay.Utils.isWirelessCarPlaySupported` | yes |
| `framework.activity` | `framework.Activity` |  |
| `framework.activity.start_activity_for_result` | `framework.Activity.startActivityForResult` |  |
| `framework.activity_thread` | `framework.ActivityThread` |  |
| `framework.activity_thread.handle_bind_application` | `framework.ActivityThread.handleBindApplication` |  |
| `framework.activity_thread.initial_application` | `framework.ActivityThread.initialApplication` |  |
| `framework.app_bind_data` | `framework.AppBindData` |  |
| `framework.app_bind_data.app_info` | `framework.AppBindData.appInfo` |  |
| `framework.app_bind_data.process_name` | `framework.AppBindData.processName` |  |
| `framework.bcm_listener` | `framework.BcmListener` |  |
| `framework.bcm_listener_stub` | `framework.BcmListenerStub` |  |
| `framework.bcm_listener_stub.as_interface` | `framework.BcmListenerStub.asInterface` |  |
| `framework.bcm_listener_stub.doors` | `framework.BcmListenerStub.doors` |  |
| `framework.bcm_listener_stub.drive_mode` | `framework.BcmListenerStub.driveMode` |  |
| `framework.bcm_listener_stub.heating` | `framework.BcmListenerStub.heating` |  |
| `framework.bcm_service` | `framework.BcmService` |  |
| `framework.bcm_service.ast_seat_heat_option` | `framework.BcmService.passengerSeatHeatOption` | yes |
| `framework.bcm_service.ast_seat_heat_state` | `framework.BcmService.passengerSeatHeatState` | yes |
| `framework.bcm_service.batt_cond_indicator` | `framework.BcmService.batteryConditioningIndicator` | yes |
| `framework.bcm_service.charge_door` | `framework.BcmService.chargeDoor` |  |
| `framework.bcm_service.drv_seat_heat_option` | `framework.BcmService.driverSeatHeatOption` | yes |
| `framework.bcm_service.drv_seat_heat_state` | `framework.BcmService.driverSeatHeatState` | yes |
| `framework.bcm_service.register_listener` | `framework.BcmService.registerListener` |  |
| `framework.bcm_service.rl_seat_heat_option` | `framework.BcmService.rearLeftSeatHeatOption` | yes |
| `framework.bcm_service.rl_seat_heat_state` | `framework.BcmService.rearLeftSeatHeatState` | yes |
| `framework.bcm_service.rr_seat_heat_option` | `framework.BcmService.rearRightSeatHeatOption` | yes |
| `framework.bcm_service.rr_seat_heat_state` | `framework.BcmService.rearRightSeatHeatState` | yes |
| `framework.bcm_service_stub` | `framework.BcmServiceStub` |  |
| `framework.bcm_service_stub.as_interface` | `framework.BcmServiceStub.asInterface` |  |
| `framework.build_info` | `framework.BuildInfo` |  |
| `framework.build_info.region` | `framework.BuildInfo.region` |  |
| `framework.car_services` | `framework.CarServices` |  |
| `framework.car_services.bcm` | `framework.CarServices.bcm` |  |
| `framework.car_services.cluster` | `framework.CarServices.cluster` |  |
| `framework.car_services.datc` | `framework.CarServices.datc` |  |
| `framework.car_services.factory` | `framework.CarServices.factory` |  |
| `framework.car_services.hev` | `framework.CarServices.hev` |  |
| `framework.car_services.micom_data` | `framework.CarServices.micomData` |  |
| `framework.car_services.pgs` | `framework.CarServices.pgs` |  |
| `framework.car_services.power` | `framework.CarServices.power` |  |
| `framework.car_services.regulation` | `framework.CarServices.regulation` |  |
| `framework.car_services.system` | `framework.CarServices.system` |  |
| `framework.car_services.usm` | `framework.CarServices.usm` |  |
| `framework.car_services.vr` | `framework.CarServices.vr` |  |
| `framework.cluster_listener` | `framework.ClusterListener` |  |
| `framework.cluster_listener_stub` | `framework.ClusterListenerStub` |  |
| `framework.cluster_listener_stub.as_interface` | `framework.ClusterListenerStub.asInterface` |  |
| `framework.cluster_listener_stub.battery_info` | `framework.ClusterListenerStub.batteryInfo` |  |
| `framework.cluster_service` | `framework.ClusterService` |  |
| `framework.cluster_service.add_listener` | `framework.ClusterService.addListener` |  |
| `framework.cluster_service.battery_info` | `framework.ClusterService.batteryInfo` |  |
| `framework.cluster_service_stub` | `framework.ClusterServiceStub` |  |
| `framework.cluster_service_stub.as_interface` | `framework.ClusterServiceStub.asInterface` |  |
| `framework.context_impl` | `framework.ContextImpl` |  |
| `framework.context_impl.start_service` | `framework.ContextImpl.startService` |  |
| `framework.crossroad_name` | `framework.CrossroadName` |  |
| `framework.crossroad_name.name` | `framework.CrossroadName.name` |  |
| `framework.crossroad_name.new` | `framework.CrossroadName.new` |  |
| `framework.datc_listener` | `framework.DatcListener` |  |
| `framework.datc_listener_stub` | `framework.DatcListenerStub` |  |
| `framework.datc_listener_stub.as_interface` | `framework.DatcListenerStub.asInterface` |  |
| `framework.datc_listener_stub.status` | `framework.DatcListenerStub.status` |  |
| `framework.datc_service` | `framework.DatcService` |  |
| `framework.datc_service.is_unit_celsius` | `framework.DatcService.isUnitCelsius` |  |
| `framework.datc_service.register_listener` | `framework.DatcService.registerListener` |  |
| `framework.datc_service.vr_climate_status` | `framework.DatcService.voiceClimateValue` | yes |
| `framework.datc_service_stub` | `framework.DatcServiceStub` |  |
| `framework.datc_service_stub.as_interface` | `framework.DatcServiceStub.asInterface` |  |
| `framework.datc_status` | `framework.DatcStatus` |  |
| `framework.datc_status.ambient_c` | `framework.DatcStatus.outsideTempCelsius` | yes |
| `framework.datc_status.ambient_f` | `framework.DatcStatus.outsideTempFahrenheit` | yes |
| `framework.datc_status.ambient_state_c` | `framework.DatcStatus.outsideTempCelsiusState` | yes |
| `framework.datc_status.creator` | `framework.DatcStatus.creator` |  |
| `framework.destination_name` | `framework.DestinationName` |  |
| `framework.destination_name.name` | `framework.DestinationName.name` |  |
| `framework.destination_name.new` | `framework.DestinationName.new` |  |
| `framework.destination_name.type` | `framework.DestinationName.type` |  |
| `framework.dipo_manager` | `framework.DipoManager` |  |
| `framework.dipo_manager.current_mode` | `framework.DipoManager.currentMode` |  |
| `framework.dipo_manager.current_stat` | `framework.DipoManager.connectionState` | yes |
| `framework.dipo_manager.is_turn_by_turn` | `framework.DipoManager.isTurnByTurn` |  |
| `framework.dipo_mode` | `framework.DipoMode` |  |
| `framework.dipo_mode.phone_call` | `framework.DipoMode.phoneCall` |  |
| `framework.dipo_mode.speech` | `framework.DipoMode.speech` |  |
| `framework.factory_service` | `framework.FactoryService` |  |
| `framework.factory_service.hide_consent_screen` | `framework.FactoryService.hideConsentScreen` |  |
| `framework.factory_service_stub` | `framework.FactoryServiceStub` |  |
| `framework.factory_service_stub.as_interface` | `framework.FactoryServiceStub.asInterface` |  |
| `framework.gpm_manager` | `framework.GpmManager` |  |
| `framework.gpm_manager.is_activated` | `framework.GpmManager.isActivated` |  |
| `framework.gpm_manager.is_call` | `framework.GpmManager.isInCall` | yes |
| `framework.gpm_manager.is_navi_guidance` | `framework.GpmManager.isGuiding` | yes |
| `framework.gpm_manager.is_vr` | `framework.GpmManager.isAssistantOpen` | yes |
| `framework.gpm_manager.new` | `framework.GpmManager.new` |  |
| `framework.hev_flag` | `framework.HevFlag` |  |
| `framework.hev_flag.batt_cond_failure` | `framework.HevFlag.batteryConditioningFailure` | yes |
| `framework.hev_flag.battery_comp_power` | `framework.HevFlag.batteryCompressorPower` | yes |
| `framework.hev_flag.battery_conditioning` | `framework.HevFlag.batteryConditioning` |  |
| `framework.hev_flag.climate_power` | `framework.HevFlag.climatePower` |  |
| `framework.hev_flag.dc_minutes` | `framework.HevFlag.dcChargeMinutes` | yes |
| `framework.hev_flag.display_soc` | `framework.HevFlag.displayStateOfCharge` | yes |
| `framework.hev_flag.energy_capacity` | `framework.HevFlag.energyCapacity` |  |
| `framework.hev_flag.energy_map` | `framework.HevFlag.energyMap` |  |
| `framework.hev_flag.ev_ready` | `framework.HevFlag.evReady` |  |
| `framework.hev_flag.odometer` | `framework.HevFlag.odometer` |  |
| `framework.hev_flag.other_ecu_power` | `framework.HevFlag.otherElectronicsPower` | yes |
| `framework.hev_flag.target_soc_ac` | `framework.HevFlag.acChargeTarget` | yes |
| `framework.hev_flag.target_soc_dc` | `framework.HevFlag.dcChargeTarget` | yes |
| `framework.hev_service` | `framework.HevService` |  |
| `framework.hev_service.batt_cond_remain_time` | `framework.HevService.batteryConditioningRemainingTime` | yes |
| `framework.hev_service.batt_cond_route_distance` | `framework.HevService.batteryConditioningRouteDistance` | yes |
| `framework.hev_service.batt_cond_station` | `framework.HevService.batteryConditioningStation` | yes |
| `framework.hev_service.hev_status` | `framework.HevService.hevStatus` |  |
| `framework.hev_service_stub` | `framework.HevServiceStub` |  |
| `framework.hev_service_stub.as_interface` | `framework.HevServiceStub.asInterface` |  |
| `framework.hkmc_loader` | `framework.HkmcLoader` |  |
| `framework.hkmc_loader.automotive_service` | `framework.HkmcLoader.automotiveService` |  |
| `framework.hkmc_loader.class_loader` | `framework.HkmcLoader.classLoader` |  |
| `framework.hscan_adapter` | `framework.HscanAdapter` |  |
| `framework.hscan_adapter.service_name` | `framework.HscanAdapter.serviceName` |  |
| `framework.hscan_service` | `framework.HscanService` |  |
| `framework.hscan_service.accel_pedal` | `framework.HscanService.acceleratorPedal` | yes |
| `framework.hscan_service.battery_12v_saver` | `framework.HscanService.battery12vSaver` |  |
| `framework.hscan_service.battery_12v_sensor_error` | `framework.HscanService.battery12vSensorError` |  |
| `framework.hscan_service.battery_12v_sensor_invalid` | `framework.HscanService.battery12vSensorInvalid` |  |
| `framework.hscan_service.battery_12v_sensor_state` | `framework.HscanService.battery12vSensorState` |  |
| `framework.hscan_service.battery_12v_soc` | `framework.HscanService.battery12vStateOfCharge` | yes |
| `framework.hscan_service.brake_pressure` | `framework.HscanService.brakePressure` |  |
| `framework.hscan_service.car_speed` | `framework.HscanService.carSpeed` |  |
| `framework.hscan_service.charging_status` | `framework.HscanService.chargingStatus` |  |
| `framework.hscan_service.hv_health` | `framework.HscanService.highVoltageBatteryHealth` | yes |
| `framework.hscan_service.moving` | `framework.HscanService.isMoving` | yes |
| `framework.hscan_service.steering_angle` | `framework.HscanService.steeringAngle` |  |
| `framework.hscan_service_stub` | `framework.HscanServiceStub` |  |
| `framework.hscan_service_stub.as_interface` | `framework.HscanServiceStub.asInterface` |  |
| `framework.io_bridge` | `framework.IoBridge` |  |
| `framework.io_bridge.connect` | `framework.IoBridge.connect` |  |
| `framework.io_bridge.connect_timeout` | `framework.IoBridge.connectTimeout` |  |
| `framework.micom_audio` | `framework.MicomAudioManager` | yes |
| `framework.micom_audio.mode` | `framework.MicomAudioManager.audioMode` | yes |
| `framework.micom_audio.new` | `framework.MicomAudioManager.new` | yes |
| `framework.micomdata_callback_stub` | `framework.MicomDataCallbackStub` |  |
| `framework.micomdata_service` | `framework.MicomDataService` |  |
| `framework.micomdata_service.register` | `framework.MicomDataService.register` |  |
| `framework.micomdata_service.unregister` | `framework.MicomDataService.unregister` |  |
| `framework.micomdata_service_stub` | `framework.MicomDataServiceStub` |  |
| `framework.micomdata_service_stub.as_interface` | `framework.MicomDataServiceStub.asInterface` |  |
| `framework.mode_iface` | `framework.ModeService` | yes |
| `framework.mode_iface.current_mode` | `framework.ModeService.currentMode` | yes |
| `framework.mode_iface_stub` | `framework.ModeServiceStub` | yes |
| `framework.mode_iface_stub.as_interface` | `framework.ModeServiceStub.asInterface` | yes |
| `framework.mode_key_dispatcher` | `framework.ModeKeyDispatcher` |  |
| `framework.mode_key_dispatcher.intercept_key` | `framework.ModeKeyDispatcher.interceptKey` |  |
| `framework.mode_manager` | `framework.ModeManager` |  |
| `framework.mode_manager.current_mode` | `framework.ModeManager.currentMode` |  |
| `framework.mode_manager.new` | `framework.ModeManager.new` |  |
| `framework.mode_manager_service` | `framework.ModeManagerService` |  |
| `framework.mode_manager_service.intercept_key_dispatching` | `framework.ModeManagerService.interceptKeyDispatching` |  |
| `framework.mode_manager_service.intercept_key_queueing` | `framework.ModeManagerService.interceptKeyQueueing` |  |
| `framework.navi_tbt_trap_info` | `framework.NaviTbtTrapInfo` |  |
| `framework.navi_tbt_trap_info.bar_graph_level` | `framework.NaviTbtTrapInfo.barGraphLevel` |  |
| `framework.navi_tbt_trap_info.new` | `framework.NaviTbtTrapInfo.new` |  |
| `framework.navigation_cluster` | `framework.NavigationCluster` |  |
| `framework.navigation_cluster.new` | `framework.NavigationCluster.new` |  |
| `framework.navigation_cluster.update_lane_info` | `framework.NavigationCluster.updateLaneFrame` | yes |
| `framework.navigation_cluster.update_remain_dis` | `framework.NavigationCluster.updateRemainingDistance` | yes |
| `framework.navigation_cluster.update_tbt_info` | `framework.NavigationCluster.updateNextTurn` | yes |
| `framework.navigation_cluster.update_tbt_sub_info` | `framework.NavigationCluster.updateArrival` | yes |
| `framework.navigation_cluster.update_tbt_sub_info2` | `framework.NavigationCluster.updateTbtSubInfo2` |  |
| `framework.navigation_cluster.update_tbt_sub_info2_b` | `framework.NavigationCluster.updateTbtSubInfo2B` |  |
| `framework.navigation_cluster.update_tbt_sub_info_2c` | `framework.NavigationCluster.updateHudDistance` | yes |
| `framework.navigation_cluster.update_tbt_sub_info_b` | `framework.NavigationCluster.updateArrivalWithPoint` | yes |
| `framework.navigation_cluster.update_tbt_trap_info` | `framework.NavigationCluster.updateTbtTrapInfo` |  |
| `framework.navigation_cluster.update_tbt_trap_info_new` | `framework.NavigationCluster.updateTbtTrapInfoNew` |  |
| `framework.navigation_cluster.update_tp_crossroad_name` | `framework.NavigationCluster.updateCrossroadName` | yes |
| `framework.navigation_cluster.update_tp_destination_name` | `framework.NavigationCluster.updateDestinationName` | yes |
| `framework.navigation_cluster.update_tp_lane_info` | `framework.NavigationCluster.updateLanes` | yes |
| `framework.navigation_cluster.update_tp_turn_list` | `framework.NavigationCluster.updateTurnList` | yes |
| `framework.navigation_cluster.update_tp_turn_list_new` | `framework.NavigationCluster.updateHudTurnList` | yes |
| `framework.network_management_service` | `framework.NetworkManagementService` |  |
| `framework.network_management_service.start_access_point` | `framework.NetworkManagementService.startAccessPoint` |  |
| `framework.pgs_service` | `framework.PgsService` |  |
| `framework.pgs_service.driving_rear_view_on` | `framework.PgsService.isDrivingRearViewOn` | yes |
| `framework.pgs_service.front_view_on` | `framework.PgsService.isFrontViewOn` | yes |
| `framework.pgs_service.guide_lines` | `framework.PgsService.guideLines` |  |
| `framework.pgs_service.request_guide_lines` | `framework.PgsService.requestGuideLines` |  |
| `framework.pgs_service.reverse_status` | `framework.PgsService.isReverseStatus` | yes |
| `framework.pgs_service_stub` | `framework.PgsServiceStub` |  |
| `framework.pgs_service_stub.as_interface` | `framework.PgsServiceStub.asInterface` |  |
| `framework.power_listener` | `framework.PowerListener` |  |
| `framework.power_listener_stub` | `framework.PowerListenerStub` |  |
| `framework.power_listener_stub.as_interface` | `framework.PowerListenerStub.asInterface` |  |
| `framework.power_listener_stub.power_status_changed` | `framework.PowerListenerStub.powerStatusChanged` |  |
| `framework.power_listener_stub.system_off` | `framework.PowerListenerStub.systemOff` |  |
| `framework.power_service` | `framework.PowerService` |  |
| `framework.power_service.confirm_system_off` | `framework.PowerService.confirmSystemOff` |  |
| `framework.power_service.power_status` | `framework.PowerService.powerStatus` |  |
| `framework.power_service.register_system_off_responder` | `framework.PowerService.registerSystemOffResponder` |  |
| `framework.power_service.unregister_system_off_responder` | `framework.PowerService.unregisterSystemOffResponder` |  |
| `framework.power_service_stub` | `framework.PowerServiceStub` |  |
| `framework.power_service_stub.as_interface` | `framework.PowerServiceStub.asInterface` |  |
| `framework.pp_service` | `framework.PhoneProjectionService` | yes |
| `framework.pp_service.aa_connected_address` | `framework.PhoneProjectionService.androidAutoAddress` | yes |
| `framework.pp_service.cancel_connection_pp` | `framework.PhoneProjectionService.cancelConnection` | yes |
| `framework.pp_service.connect_pp` | `framework.PhoneProjectionService.connect` | yes |
| `framework.pp_service.cp_connected_address` | `framework.PhoneProjectionService.carPlayAddress` | yes |
| `framework.pp_service.disconnect_pp` | `framework.PhoneProjectionService.disconnect` | yes |
| `framework.pp_service.on_wireless_connected` | `framework.PhoneProjectionService.onWirelessConnected` | yes |
| `framework.pp_service.on_wireless_disconnected` | `framework.PhoneProjectionService.onWirelessDisconnected` | yes |
| `framework.pp_service.send_connect_pp_from_bt` | `framework.PhoneProjectionService.connectFromBluetooth` | yes |
| `framework.regulation_manager` | `framework.RegulationActivityManager` | yes |
| `framework.regulation_manager.get_instance` | `framework.RegulationActivityManager.getInstance` | yes |
| `framework.regulation_manager.show_popup` | `framework.RegulationActivityManager.showPopup` | yes |
| `framework.regulation_manager.status` | `framework.RegulationActivityManager.status` | yes |
| `framework.regulation_service` | `framework.RegulationService` |  |
| `framework.regulation_service.status` | `framework.RegulationService.status` |  |
| `framework.regulation_service_stub` | `framework.RegulationServiceStub` |  |
| `framework.regulation_service_stub.as_interface` | `framework.RegulationServiceStub.asInterface` |  |
| `framework.resources` | `framework.Resources` |  |
| `framework.resources.get_drawable` | `framework.Resources.getDrawable` |  |
| `framework.resources.get_text` | `framework.Resources.getText` |  |
| `framework.runtime` | `framework.Runtime` |  |
| `framework.runtime.load` | `framework.Runtime.load` |  |
| `framework.runtime.load_library` | `framework.Runtime.loadLibrary` |  |
| `framework.service_manager` | `framework.ServiceManager` |  |
| `framework.service_manager.get_service` | `framework.ServiceManager.getService` |  |
| `framework.system_properties` | `framework.SystemProperties` |  |
| `framework.system_properties.get_int` | `framework.SystemProperties.getInt` |  |
| `framework.system_service` | `framework.SystemService` |  |
| `framework.system_service.gear_p_status` | `framework.SystemService.gearParkStatus` | yes |
| `framework.system_service.parking_brake_status` | `framework.SystemService.parkingBrakeStatus` |  |
| `framework.system_service.sml_configuration` | `framework.SystemService.ambientLightSetting` | yes |
| `framework.system_service.sml_rgb` | `framework.SystemService.ambientLightColor` | yes |
| `framework.system_service.sml_status` | `framework.SystemService.ambientLightStatus` | yes |
| `framework.system_service_stub` | `framework.SystemServiceStub` |  |
| `framework.system_service_stub.as_interface` | `framework.SystemServiceStub.asInterface` |  |
| `framework.turn_list` | `framework.TurnList` |  |
| `framework.turn_list.direction` | `framework.TurnList.direction` |  |
| `framework.turn_list.distance` | `framework.TurnList.distance` |  |
| `framework.turn_list.exit_number` | `framework.TurnList.exitNumber` |  |
| `framework.turn_list.name` | `framework.TurnList.name` |  |
| `framework.turn_list.new` | `framework.TurnList.new` |  |
| `framework.turn_list.no` | `framework.TurnList.number` | yes |
| `framework.turn_list.traffic` | `framework.TurnList.traffic` |  |
| `framework.turn_list.type` | `framework.TurnList.type` |  |
| `framework.turn_list.unit` | `framework.TurnList.unit` |  |
| `framework.usm_manager` | `framework.UsmManager` |  |
| `framework.usm_manager.distance_speed_unit` | `framework.UsmManager.distanceSpeedUnit` |  |
| `framework.usm_manager.new` | `framework.UsmManager.new` |  |
| `framework.usm_service` | `framework.UsmService` |  |
| `framework.usm_service.seat_heat_driver` | `framework.UsmService.driverSeatHeat` | yes |
| `framework.usm_service.seat_heat_driver_option` | `framework.UsmService.driverSeatHeatOption` | yes |
| `framework.usm_service.seat_heat_driver_state` | `framework.UsmService.driverSeatHeatState` | yes |
| `framework.usm_service.seat_heat_passenger` | `framework.UsmService.passengerSeatHeat` | yes |
| `framework.usm_service.seat_heat_passenger_option` | `framework.UsmService.passengerSeatHeatOption` | yes |
| `framework.usm_service.seat_heat_passenger_state` | `framework.UsmService.passengerSeatHeatState` | yes |
| `framework.usm_service.seat_heat_rear_left` | `framework.UsmService.rearLeftSeatHeat` | yes |
| `framework.usm_service.seat_heat_rear_right` | `framework.UsmService.rearRightSeatHeat` | yes |
| `framework.usm_service_stub` | `framework.UsmServiceStub` |  |
| `framework.usm_service_stub.as_interface` | `framework.UsmServiceStub.asInterface` |  |
| `framework.vr_service` | `framework.VrService` |  |
| `framework.vr_service.wheel_heat` | `framework.VrService.wheelHeat` |  |
| `framework.vr_service_stub` | `framework.VrServiceStub` |  |
| `framework.vr_service_stub.as_interface` | `framework.VrServiceStub.asInterface` |  |
| `framework.wifi_configuration` | `framework.WifiConfiguration` |  |
| `framework.wifi_configuration.ap_mode` | `framework.WifiConfiguration.apMode` |  |
| `framework.wifi_configuration.connectivity_psk` | `framework.WifiConfiguration.connectivityPsk` |  |
| `framework.wifi_configuration.connectivity_ssid` | `framework.WifiConfiguration.connectivitySsid` |  |
| `framework.wifi_configuration.is_24ghz_band` | `framework.WifiConfiguration.is24GhzBand` |  |
| `framework.window_manager_service` | `framework.WindowManagerService` |  |
| `framework.window_manager_service.intercept_key` | `framework.WindowManagerService.interceptKey` |  |
| `gpm.btcm` | `androidauto.BtcmManager` | yes |
| `gpm.btcm.connectivity_status` | `androidauto.BtcmManager.connectivityStatus` | yes |
| `gpm.cluster_type` | `androidauto.ClusterType` |  |
| `gpm.cluster_type.enum` | `androidauto.ClusterType.turnData` | yes |
| `gpm.cluster_type.image` | `androidauto.ClusterType.pictures` | yes |
| `gpm.connection_manager` | `androidauto.ConnectionManager` |  |
| `gpm.connection_manager.send_byebye` | `androidauto.ConnectionManager.sendByeBye` |  |
| `gpm.navigation_status` | `androidauto.NavigationStatus` |  |
| `gpm.navigation_status.init` | `androidauto.NavigationStatus.init` |  |
| `gpm.navigation_status.next_turn` | `androidauto.NavigationStatus.nextTurn` |  |
| `gpm.navigation_status.next_turn_distance` | `androidauto.NavigationStatus.nextTurnDistance` |  |
| `gpm.navigation_status.receiver` | `androidauto.NavigationStatus.receiver` |  |
| `gpm.navigation_status.status` | `androidauto.NavigationStatus.status` |  |
| `gpm.receiver` | `androidauto.Receiver` |  |
| `gpm.receiver.destroy` | `androidauto.Receiver.destroy` |  |
| `gpm.receiver.focus_native` | `androidauto.Receiver.focusNative` |  |
| `gpm.receiver.send_navigation_focus` | `androidauto.Receiver.sendNavigationFocus` |  |
| `gpm.receiver_service` | `androidauto.ReceiverService` |  |
| `gpm.receiver_service.connect_wireless_session` | `androidauto.ReceiverService.connectWirelessSession` |  |
| `gpm.receiver_service.connection_manager` | `androidauto.ReceiverService.connectionManager` |  |
| `gpm.receiver_service.disconnected` | `androidauto.ReceiverService.disconnected` |  |
| `gpm.receiver_service.on_create` | `androidauto.ReceiverService.onCreate` |  |
| `gpm.receiver_service.wireless_explorer` | `androidauto.ReceiverService.wirelessExplorer` |  |
| `gpm.sensor_source` | `androidauto.SensorSource` |  |
| `gpm.sensor_source.init` | `androidauto.SensorSource.init` |  |
| `gpm.sensor_source.report_diagnostics` | `androidauto.SensorSource.reportDiagnostics` |  |
| `gpm.sensor_source.shutdown` | `androidauto.SensorSource.shutdown` |  |
| `gpm.sensor_source.speed` | `androidauto.SensorSource.speed` |  |
| `gpm.video_sink` | `androidauto.VideoSink` |  |
| `gpm.video_sink.nearest` | `androidauto.VideoSink.nearest` |  |
| `gpm.wireless_explorer` | `androidauto.WirelessExplorer` |  |
| `gpm.wireless_explorer.connected_device` | `androidauto.WirelessExplorer.connectedDevice` |  |
| `homesetting.edit_entry` | `homesettings.EditEntry` |  |
| `homesetting.edit_entry.get_class_name` | `homesettings.EditEntry.getClassName` |  |
| `homesetting.edit_entry.new` | `homesettings.EditEntry.new` |  |
| `homesetting.edit_list` | `homesettings.EditList` |  |
| `homesetting.edit_list.get_context` | `homesettings.EditList.getContext` |  |
| `homesetting.edit_list.items` | `homesettings.EditList.items` |  |
| `homesetting.edit_list.load` | `homesettings.EditList.load` |  |
| `iap2.init_info` | `iap2.InitInfo` |  |
| `iap2.init_info.check_supports_features` | `iap2.InitInfo.checkSupportsFeatures` |  |
| `iap2.init_info.route_guidance` | `iap2.InitInfo.routeGuidance` |  |
| `iap2.init_info.use_vehicle_information` | `iap2.InitInfo.useVehicleInformation` |  |
| `iap2.init_info.use_vehicle_status` | `iap2.InitInfo.useVehicleStatus` |  |
| `iap2.service` | `iap2.Iap2Service` | yes |
| `iap2.service.get_component` | `iap2.Iap2Service.getComponent` | yes |
| `iap2.service.is_connected` | `iap2.Iap2Service.isConnected` | yes |
| `iap2.service.native_handle` | `iap2.Iap2Service.nativeHandle` | yes |
| `iap2.service.native_lock` | `iap2.Iap2Service.nativeLock` | yes |
| `iap2.service.on_bind` | `iap2.Iap2Service.onBind` | yes |
| `iap2.service.on_create` | `iap2.Iap2Service.onCreate` | yes |
| `iap2.service.on_destroy` | `iap2.Iap2Service.onDestroy` | yes |
| `iap2.service.receive_connect` | `iap2.Iap2Service.receiveConnect` | yes |
| `iap2.service.receive_disconnect` | `iap2.Iap2Service.receiveDisconnect` | yes |
| `iap2.service.set_device_serial` | `iap2.Iap2Service.setDeviceSerial` | yes |
| `iap2.service_receiver` | `iap2.ServiceReceiver` |  |
| `iap2.service_receiver.on_receive` | `iap2.ServiceReceiver.onReceive` |  |
| `iap2.service_receiver.service` | `iap2.ServiceReceiver.service` |  |
| `launcher.menu_entry` | `launcher.MenuEntry` |  |
| `launcher.menu_entry.new` | `launcher.MenuEntry.new` |  |
| `launcher.menu_list` | `launcher.MenuList` |  |
| `launcher.menu_list.get_context` | `launcher.MenuList.getContext` |  |
| `launcher.menu_list.items` | `launcher.MenuList.items` |  |
| `launcher.menu_list.load` | `launcher.MenuList.load` |  |
| `launcher.menu_list.lock` | `launcher.MenuList.lock` |  |
| `panel.home` | `rightscreen.Home` |  |
| `panel.home.build_views` | `rightscreen.Home.buildViews` |  |
| `panel.home.page_for_id` | `rightscreen.Home.pageForId` |  |
| `panel.home.test_page` | `rightscreen.Home.testPage` |  |
| `panel.page` | `rightscreen.Page` |  |
| `panel.page.context` | `rightscreen.Page.context` |  |
| `panel.page.handler` | `rightscreen.Page.handler` |  |
| `panel.page.view` | `rightscreen.Page.view` |  |
| `panel.page.view_id` | `rightscreen.Page.viewId` |  |
| `panel.test_gate` | `rightscreen.TestGate` |  |
| `panel.test_gate.on` | `rightscreen.TestGate.on` |  |
| `panel.test_page` | `rightscreen.TestPage` |  |
| `panel.test_page.get_view` | `rightscreen.TestPage.getView` |  |
| `settings.split_screen` | `systemsettings.SplitScreenUtils` | yes |
| `settings.split_screen.supported` | `systemsettings.SplitScreenUtils.supported` | yes |
| `themesettings.split_item` | `themesettings.SplitItem` |  |
| `themesettings.split_item.new` | `themesettings.SplitItem.new` |  |
| `themesettings.split_item.type` | `themesettings.SplitItem.type` |  |
| `themesettings.split_items` | `themesettings.SplitItems` |  |
| `themesettings.split_items.available` | `themesettings.SplitItems.available` |  |
| `themesettings.split_items.make` | `themesettings.SplitItems.make` |  |
| `themesettings.split_items.string_id` | `themesettings.SplitItems.stringId` |  |
| `themesettings.split_items.view_name` | `themesettings.SplitItems.viewName` |  |
