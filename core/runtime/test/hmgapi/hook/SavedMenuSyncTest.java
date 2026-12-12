package hmgapi.hook;

import hmgapi.engine.Json;
import hmgapi.engine.SystemCheck;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Off-car tests for Bridge priority ordering (PRIORITY_CORE_AFTER vs mod observe/change/replace),
 * shared mod.json launcher tile loading (pictures, id check, SystemCheck), and SavedMenuSync
 * (seeding, upgrade migration, hidden-tile preservation, slot preservation on disable, and
 * cleanup on uninstall).
 */
public final class SavedMenuSyncTest {
    static int fail;

    static void check(String what, boolean ok) {
        System.out.println((ok ? "ok    " : "FAIL  ") + what);
        if (!ok) fail = 1;
    }

    static MethodHook tagged(final String tag, int priority) {
        MethodHook h = new MethodHook() {
            @Override
            public String toString() {
                return tag;
            }
        };
        h.priority = priority;
        return h;
    }

    static String beforeOrder(MethodHook[] hooks) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < hooks.length; i++) {
            if (i > 0) b.append(',');
            b.append(hooks[i]);
        }
        return b.toString();
    }

    static String afterOrder(MethodHook[] hooks) {
        StringBuilder b = new StringBuilder();
        for (int i = hooks.length - 1; i >= 0; i--) {
            if (b.length() > 0) b.append(',');
            b.append(hooks[i]);
        }
        return b.toString();
    }

    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> slotsOf(String json) {
        return (List<Map<String, Object>>) Json.object(json).get("menuItems");
    }

    static void writeFile(File f, byte[] bytes) throws Exception {
        f.getParentFile().mkdirs();
        FileOutputStream out = new FileOutputStream(f);
        try {
            out.write(bytes);
        } finally {
            out.close();
        }
    }

    public static void main(String[] args) throws Exception {
        File dir = new File(args[0]);
        dir.mkdirs();

        // 1. Hook priority ordering: core after-hooks run before boot-loaded and late-loaded mod after-hooks,
        //    while replace hooks still run last in beforeHookedMethod.
        MethodHook[] hooks = new MethodHook[0];
        hooks = Bridge.insertHook(hooks, tagged("core", MethodHook.PRIORITY_CORE_AFTER));
        hooks = Bridge.insertHook(hooks, tagged("modA", MethodHook.PRIORITY_DEFAULT));
        hooks = Bridge.insertHook(hooks, tagged("rep", MethodHook.PRIORITY_REPLACE));
        hooks = Bridge.insertHook(hooks, tagged("liveModB", MethodHook.PRIORITY_DEFAULT));
        check("Bridge.insertHook before order: observe/change (incl. live), core, replace",
                "modA,liveModB,core,rep".equals(beforeOrder(hooks)));
        check("Bridge.insertHook after order (no replace): core populates items before mod after-hooks",
                "core,liveModB,modA".equals(afterOrder(Arrays.copyOf(hooks, 3))));

        // 2. Shared tile parsing (SavedMenuSync.tilesOf, used by boot loadOne and live syncLiveEnabled):
        //    all four pictures, relative class expansion, mod.json id check, and SystemCheck.
        File fakeRoot = new File(dir, "car-root");
        writeFile(new File(fakeRoot, "props.txt"),
                ("ro.build.product=NEEV.USA.0000.V015.012.260507\n"
                        + "ro.board.platform=tcc803x\n"
                        + "ro.build.version.release=4.4.2\n"
                        + "ro.mobis.onebindir=neev_us\n").getBytes("UTF-8"));
        SystemCheck.Facts facts = new SystemCheck.Facts(fakeRoot.getPath(), null);

        File modDir = new File(dir, "mods/tile-mod");
        writeFile(new File(modDir, "day.png"), new byte[] {1, 2, 3});
        writeFile(new File(modDir, "night.png"), new byte[] {4, 5});
        writeFile(new File(modDir, "off-day.png"), new byte[] {6});
        writeFile(new File(modDir, "off-night.png"), new byte[] {7, 8, 9, 10});
        String modJson = "{\"id\":\"tile-mod\",\"version\":\"1.0.0\","
                + "\"system\":{\"model\":[\"NEEV\"]},"
                + "\"provides\":{\"launcher\":[{\"package\":\"dev.mod.tile\",\"class\":\".MainActivity\","
                + "\"title\":\"Tile Mod\",\"icon\":\"day.png\",\"icon_night\":\"night.png\","
                + "\"icon_disabled\":\"off-day.png\",\"icon_disabled_night\":\"off-night.png\"}]}}";
        writeFile(new File(modDir, "mod.json"), modJson.getBytes("UTF-8"));
        List<String> tileLogs = new ArrayList<String>();
        List<SavedMenuSync.Tile> tiles = SavedMenuSync.tilesOf("tile-mod", modDir, Json.object(modJson),
                Collections.<String, Object>emptyMap(), facts, tileLogs);
        check("tilesOf reads all four tile pictures and expands relative class name",
                tiles != null && tiles.size() == 1
                        && "dev.mod.tile.MainActivity".equals(tiles.get(0).className)
                        && "Tile Mod".equals(tiles.get(0).title)
                        && Arrays.equals(new byte[] {1, 2, 3}, tiles.get(0).iconDay)
                        && Arrays.equals(new byte[] {4, 5}, tiles.get(0).iconNight)
                        && Arrays.equals(new byte[] {6}, tiles.get(0).iconDisabledDay)
                        && Arrays.equals(new byte[] {7, 8, 9, 10}, tiles.get(0).iconDisabledNight));
        check("declaredClasses resolves class names for valid mod.json and rejects wrong id",
                Arrays.asList("dev.mod.tile.MainActivity").equals(SavedMenuSync.declaredClasses("tile-mod", modDir))
                        && SavedMenuSync.declaredClasses("other-id", modDir).isEmpty());

        boolean rejectedMismatch = false;
        try {
            SavedMenuSync.tilesOf("wrong-folder", modDir, Json.object(modJson),
                    Collections.<String, Object>emptyMap(), facts, tileLogs);
        } catch (IllegalArgumentException expected) {
            rejectedMismatch = true;
        }
        check("tilesOf rejects mod.json id mismatch", rejectedMismatch);

        Map<String, Object> kiaOnly = Json.object("{\"id\":\"tile-mod\",\"version\":\"1.0.0\","
                + "\"system\":{\"make\":[\"kia\"]},"
                + "\"provides\":{\"launcher\":[{\"package\":\"dev.mod.tile\",\"class\":\".MainActivity\"}]}}");
        check("tilesOf refuses unsupported mod via SystemCheck",
                SavedMenuSync.tilesOf("tile-mod", modDir, kiaOnly,
                        Collections.<String, Object>emptyMap(), facts, tileLogs) == null);
        Map<String, Object> ignoredOverride = Json.object("{\"overrides\":{\"ignore_system\":[\"tile-mod\"]}}");
        List<SavedMenuSync.Tile> overridden = SavedMenuSync.tilesOf("tile-mod", modDir, kiaOnly,
                ignoredOverride, facts, tileLogs);
        check("tilesOf honors overrides.ignore_system", overridden != null && overridden.size() == 1);

        // 3. Fresh seeding into first Empty view slots + compact JSON + file persistence
        String initial = "{\"menuItems\":["
                + "{\"packageName\":\"com.stock.radio\",\"itemId\":1,\"className\":\"com.stock.radio.Main\"},"
                + "{\"packageName\":\"Empty view\",\"itemId\":39,\"className\":\"Empty view\"},"
                + "{\"packageName\":\"Empty view\",\"itemId\":39,\"className\":\"Empty view\"}"
                + "]}";
        List<SavedMenuSync.Spec> specs = Arrays.asList(
                new SavedMenuSync.Spec("hmgapi.app", "hmgapi.app.MainActivity", 9000, true, true),
                new SavedMenuSync.Spec("dev.mod.one", "dev.mod.one.MainActivity", 9001, true, true));
        Set<String> noDisabled = Collections.emptySet();
        Set<String> seeded = new LinkedHashSet<String>();
        SavedMenuSync.ProfileResult r1 = SavedMenuSync.syncProfile("Driver 1", initial, specs, noDisabled, seeded);
        check("fresh active mods are seeded into Empty view slots",
                r1.updatedMenuJson != null && !r1.updatedMenuJson.contains("\n") && r1.seededChanged);
        List<Map<String, Object>> s1 = slotsOf(r1.updatedMenuJson);
        check("slot 0 stays stock, slots 1 and 2 get HMG-API and mod one",
                "com.stock.radio.Main".equals(s1.get(0).get("className"))
                        && "hmgapi.app.MainActivity".equals(s1.get(1).get("className"))
                        && Long.valueOf(9000).equals(s1.get(1).get("itemId"))
                        && "dev.mod.one.MainActivity".equals(s1.get(2).get("className"))
                        && Long.valueOf(9001).equals(s1.get(2).get("itemId")));

        File seededFile = new File(dir, SavedMenuSync.SEEDED_FILE);
        Map<String, Set<String>> persisted = new LinkedHashMap<String, Set<String>>();
        persisted.put("Driver 1", seeded);
        SavedMenuSync.writeSeeded(seededFile, persisted);
        Map<String, Set<String>> reloaded = SavedMenuSync.readSeeded(seededFile);
        check("seeded state round-trips through hmgapi-seeded-menu.json",
                reloaded.get("Driver 1") != null
                        && reloaded.get("Driver 1").contains("hmgapi.app.MainActivity")
                        && reloaded.get("Driver 1").contains("dev.mod.one.MainActivity"));

        // 4. Previously seeded active mod removed/hidden from grid is NOT re-inserted on restart
        String hiddenModOne = "{\"menuItems\":["
                + "{\"packageName\":\"com.stock.radio\",\"itemId\":1,\"className\":\"com.stock.radio.Main\"},"
                + "{\"packageName\":\"hmgapi.app\",\"itemId\":9000,\"className\":\"hmgapi.app.MainActivity\"},"
                + "{\"packageName\":\"Empty view\",\"itemId\":39,\"className\":\"Empty view\"}"
                + "]}";
        SavedMenuSync.ProfileResult r2 = SavedMenuSync.syncProfile("Driver 1", hiddenModOne, specs,
                noDisabled, reloaded.get("Driver 1"));
        check("hidden/removed active mod tile is not re-inserted on launcher restart",
                r2.updatedMenuJson == null && !r2.seededChanged);

        // 5. Upgrade from older HMG-API (empty seeded set): existing tiles stay put, stale itemId updates in place
        String legacyGrid = "{\"menuItems\":["
                + "{\"packageName\":\"Empty view\",\"itemId\":39,\"className\":\"Empty view\"},"
                + "{\"packageName\":\"dev.mod.one\",\"itemId\":90,\"className\":\"dev.mod.one.MainActivity\"},"
                + "{\"packageName\":\"hmgapi.app\",\"itemId\":9000,\"className\":\"hmgapi.app.MainActivity\"}"
                + "]}";
        Set<String> upgradeSeeded = new LinkedHashSet<String>();
        SavedMenuSync.ProfileResult r3 = SavedMenuSync.syncProfile("Driver 2", legacyGrid, specs,
                noDisabled, upgradeSeeded);
        List<Map<String, Object>> s3 = slotsOf(r3.updatedMenuJson);
        check("upgrade records existing grid tiles as seeded without moving them and updates legacy itemId",
                r3.seededChanged
                        && upgradeSeeded.size() == 2
                        && "Empty view".equals(s3.get(0).get("packageName"))
                        && "dev.mod.one.MainActivity".equals(s3.get(1).get("className"))
                        && Long.valueOf(9001).equals(s3.get(1).get("itemId")));

        // 6. Disabling a mod (live OR across a reboot) preserves the owner's custom slot position and parks the tile!
        String customMovedGrid = "{\"menuItems\":["
                + "{\"packageName\":\"Empty view\",\"itemId\":39,\"className\":\"Empty view\"},"
                + "{\"packageName\":\"com.stock.radio\",\"itemId\":1,\"className\":\"com.stock.radio.Main\"},"
                + "{\"packageName\":\"dev.mod.one\",\"itemId\":9001,\"className\":\"dev.mod.one.MainActivity\"},"
                + "{\"packageName\":\"hmgapi.app\",\"itemId\":9000,\"className\":\"hmgapi.app.MainActivity\"}"
                + "]}";
        List<SavedMenuSync.Spec> modOneDisabledLive = Arrays.asList(
                new SavedMenuSync.Spec("hmgapi.app", "hmgapi.app.MainActivity", 9000, true, true),
                new SavedMenuSync.Spec("dev.mod.one", "dev.mod.one.MainActivity", 9001, false, true));
        Set<String> parked = new LinkedHashSet<String>();
        SavedMenuSync.ProfileResult r4 = SavedMenuSync.syncProfile("Driver 1", customMovedGrid,
                modOneDisabledLive, noDisabled, seeded, parked);
        check("live-disabled mod keeps its custom saved slot, stays seeded, and marks parked",
                r4.updatedMenuJson == null
                        && r4.seededChanged
                        && seeded.contains("dev.mod.one.MainActivity")
                        && parked.contains("dev.mod.one.MainActivity")
                        && r4.logs.isEmpty());

        // Reboot while mod one is .disabled on disk (not in specs, listed in disabledClasses): slot & parked preserved
        List<SavedMenuSync.Spec> onlyHmgApiLoaded = Arrays.asList(
                new SavedMenuSync.Spec("hmgapi.app", "hmgapi.app.MainActivity", 9000, true, true));
        Set<String> bootDisabled = new LinkedHashSet<String>(Arrays.asList("dev.mod.one.MainActivity"));
        SavedMenuSync.ProfileResult r4b = SavedMenuSync.syncProfile("Driver 1", customMovedGrid,
                onlyHmgApiLoaded, bootDisabled, seeded, parked);
        check("boot-disabled mod keeps its custom saved slot and parked state across restarts",
                r4b.updatedMenuJson == null && !r4b.seededChanged
                        && seeded.contains("dev.mod.one.MainActivity")
                        && parked.contains("dev.mod.one.MainActivity"));

        // Persist and reload SeededState (both seeded and parked)
        SavedMenuSync.SeededState stPersist = new SavedMenuSync.SeededState();
        stPersist.seeded.put("Driver 1", new LinkedHashSet<String>(seeded));
        stPersist.parked.put("Driver 1", new LinkedHashSet<String>(parked));
        SavedMenuSync.writeState(seededFile, stPersist);
        SavedMenuSync.SeededState stReloaded = SavedMenuSync.readState(seededFile);
        check("parked state round-trips through hmgapi-seeded-menu.json alongside seeded",
                stReloaded.seededFor("Driver 1").contains("dev.mod.one.MainActivity")
                        && stReloaded.parkedFor("Driver 1").contains("dev.mod.one.MainActivity"));

        // Re-enabling mod one when Edit Home was NOT saved leaves it in slot 2 and clears parked
        SavedMenuSync.ProfileResult r4c = SavedMenuSync.syncProfile("Driver 1", customMovedGrid,
                specs, noDisabled, seeded, parked);
        check("re-enabled mod stays in custom slot 2 and clears parked when slot is still present",
                r4c.updatedMenuJson == null
                        && r4c.seededChanged
                        && !parked.contains("dev.mod.one.MainActivity"));

        // 6b. Mod off -> owner opens Edit Home and saves (HomeSetting drops the inactive tile's slot) -> Mod on:
        // parked tile is re-seeded into the first Empty view slot, then stays removed if later removed while on!
        SavedMenuSync.ProfileResult r4d = SavedMenuSync.syncProfile("Driver 1", customMovedGrid,
                modOneDisabledLive, noDisabled, seeded, parked);
        check("disabling mod parks tile before Edit Home save",
                r4d.updatedMenuJson == null && parked.contains("dev.mod.one.MainActivity"));
        SavedMenuSync.ProfileResult r4e = SavedMenuSync.syncProfile("Driver 1", hiddenModOne,
                specs, noDisabled, seeded, parked);
        check("mod turned back on after Edit Home dropped its slot re-seeds into first Empty view slot",
                r4e.updatedMenuJson != null
                        && "dev.mod.one.MainActivity".equals(slotsOf(r4e.updatedMenuJson).get(2).get("className"))
                        && !parked.contains("dev.mod.one.MainActivity"));
        // Boot-disabled mod seen on the grid at launcher's first load sync parks, then re-seeds if Edit Home drops it:
        Set<String> bootParked = new LinkedHashSet<String>();
        SavedMenuSync.ProfileResult r4f0 = SavedMenuSync.syncProfile("Driver 1", customMovedGrid,
                onlyHmgApiLoaded, bootDisabled, seeded, bootParked);
        SavedMenuSync.ProfileResult r4f = SavedMenuSync.syncProfile("Driver 1", hiddenModOne,
                onlyHmgApiLoaded, bootDisabled, seeded, bootParked);
        SavedMenuSync.ProfileResult r4g = SavedMenuSync.syncProfile("Driver 1", hiddenModOne,
                specs, noDisabled, seeded, bootParked);
        check("boot-disabled seeded tile seen on grid parks and re-seeds if Edit Home drops it while off",
                r4f0.updatedMenuJson == null
                        && r4f.updatedMenuJson == null
                        && r4g.updatedMenuJson != null
                        && "dev.mod.one.MainActivity".equals(slotsOf(r4g.updatedMenuJson).get(2).get("className"))
                        && bootParked.isEmpty());

        // 6c. Tile hidden/removed by owner while mod is ON stays hidden across live off/on AND boot off/on
        // (persisting and reloading SeededState between syncs, as syncSavedMenu does):
        File hiddenStateFile = new File(dir, "hidden-state.json");
        SavedMenuSync.SeededState hs = new SavedMenuSync.SeededState();
        hs.seeded.put("Driver 1", new LinkedHashSet<String>(seeded));
        // Mod is ON and owner removed tile in Edit Home (hiddenModOne):
        SavedMenuSync.ProfileResult h1 = SavedMenuSync.syncProfile("Driver 1", hiddenModOne,
                specs, noDisabled, hs.seededFor("Driver 1"), hs.parkedFor("Driver 1"));
        SavedMenuSync.writeState(hiddenStateFile, hs);
        // Live OFF while tile is already absent from grid:
        hs = SavedMenuSync.readState(hiddenStateFile);
        SavedMenuSync.ProfileResult h2 = SavedMenuSync.syncProfile("Driver 1", hiddenModOne,
                modOneDisabledLive, noDisabled, hs.seededFor("Driver 1"), hs.parkedFor("Driver 1"));
        SavedMenuSync.writeState(hiddenStateFile, hs);
        // Live ON again: must NOT come back!
        hs = SavedMenuSync.readState(hiddenStateFile);
        SavedMenuSync.ProfileResult h3 = SavedMenuSync.syncProfile("Driver 1", hiddenModOne,
                specs, noDisabled, hs.seededFor("Driver 1"), hs.parkedFor("Driver 1"));
        SavedMenuSync.writeState(hiddenStateFile, hs);
        check("tile hidden by owner stays hidden across live mod disable and re-enable",
                h1.updatedMenuJson == null
                        && h2.updatedMenuJson == null
                        && h3.updatedMenuJson == null
                        && hs.parkedFor("Driver 1").isEmpty());
        // Boot-disabled restart while tile was already removed by owner, then re-enabled:
        hs = SavedMenuSync.readState(hiddenStateFile);
        SavedMenuSync.ProfileResult h4 = SavedMenuSync.syncProfile("Driver 1", hiddenModOne,
                onlyHmgApiLoaded, bootDisabled, hs.seededFor("Driver 1"), hs.parkedFor("Driver 1"));
        SavedMenuSync.writeState(hiddenStateFile, hs);
        hs = SavedMenuSync.readState(hiddenStateFile);
        SavedMenuSync.ProfileResult h5 = SavedMenuSync.syncProfile("Driver 1", hiddenModOne,
                specs, noDisabled, hs.seededFor("Driver 1"), hs.parkedFor("Driver 1"));
        check("tile hidden by owner stays hidden across boot-disabled restart and re-enable",
                h4.updatedMenuJson == null
                        && h5.updatedMenuJson == null
                        && hs.parkedFor("Driver 1").isEmpty());

        // 7. Uninstalling a mod (folder gone / installed=false) empties its HMG-API slot and clears seeded + parked
        parked.add("dev.mod.one.MainActivity");
        List<SavedMenuSync.Spec> modOneUninstalled = Arrays.asList(
                new SavedMenuSync.Spec("hmgapi.app", "hmgapi.app.MainActivity", 9000, true, true),
                new SavedMenuSync.Spec("dev.mod.one", "dev.mod.one.MainActivity", 9001, false, false));
        SavedMenuSync.ProfileResult r5 = SavedMenuSync.syncProfile("Driver 1", customMovedGrid,
                modOneUninstalled, noDisabled, seeded, parked);
        List<Map<String, Object>> s5 = slotsOf(r5.updatedMenuJson);
        check("uninstalled mod has its HMG-API slot emptied, logs '(its mod is gone)', and clears seeded and parked",
                "Empty view".equals(s5.get(2).get("packageName"))
                        && "com.stock.radio.Main".equals(s5.get(1).get("className"))
                        && !seeded.contains("dev.mod.one.MainActivity")
                        && !parked.contains("dev.mod.one.MainActivity")
                        && r5.seededChanged
                        && r5.logs.size() == 1 && r5.logs.get(0).contains("(its mod is gone)"));
        SavedMenuSync.ProfileResult r5b = SavedMenuSync.syncProfile("Driver 1", r5.updatedMenuJson,
                specs, noDisabled, seeded, parked);
        check("re-installed mod after uninstall seeds into the first Empty view slot",
                r5b.updatedMenuJson != null
                        && "dev.mod.one.MainActivity".equals(slotsOf(r5b.updatedMenuJson).get(0).get("className"))
                        && seeded.contains("dev.mod.one.MainActivity"));

        // 8. Full grid with no Empty view slot does not mark unplaced mod as seeded (and keeps parked until placed)
        String fullGrid = "{\"menuItems\":["
                + "{\"packageName\":\"com.stock.radio\",\"itemId\":1,\"className\":\"com.stock.radio.Main\"}"
                + "]}";
        Set<String> fullSeeded = new LinkedHashSet<String>();
        SavedMenuSync.ProfileResult r6 = SavedMenuSync.syncProfile("Guest", fullGrid, specs, noDisabled, fullSeeded);
        check("full grid leaves unplaced mod unseeded so a freed slot can receive it later",
                r6.updatedMenuJson == null && fullSeeded.isEmpty() && !r6.logs.isEmpty());

        // 9. Corrupt seeded file falls back to empty map without throwing
        File broken = new File(dir, "broken.json");
        writeFile(broken, "{not json".getBytes("UTF-8"));
        check("corrupt seeded file is ignored safely", SavedMenuSync.readSeeded(broken).isEmpty());

        // 10. Boot-refused, unsupported, or errored "live": true mods (recorded in launcherMods at boot)
        // are NOT claimed by syncLiveEnabled, whereas boot-disabled or newly installed live mods ARE claimed once.
        Set<String> launcherMods = Collections.synchronizedSet(new LinkedHashSet<String>(
                Arrays.asList("loaded-mod", "refused-conflict", "unsupported-car", "broken-load")));
        Map<String, Object> liveOn = Json.object("{\"enabled\":true,\"live\":true}");
        Map<String, Object> liveOff = Json.object("{\"enabled\":false,\"live\":true}");
        Map<String, Object> nonLiveOn = Json.object("{\"enabled\":true,\"live\":false}");
        check("boot-refused, unsupported, and errored live mods do not register launcher tiles on live sync",
                !SavedMenuSync.claimLiveLauncher("loaded-mod", liveOn, launcherMods)
                        && !SavedMenuSync.claimLiveLauncher("refused-conflict", liveOn, launcherMods)
                        && !SavedMenuSync.claimLiveLauncher("unsupported-car", liveOn, launcherMods)
                        && !SavedMenuSync.claimLiveLauncher("broken-load", liveOn, launcherMods)
                        && !SavedMenuSync.claimLiveLauncher("hmgapi", liveOn, launcherMods)
                        && !SavedMenuSync.claimLiveLauncher("non-live", nonLiveOn, launcherMods)
                        && !SavedMenuSync.claimLiveLauncher("boot-disabled", liveOff, launcherMods));
        check("boot-disabled or newly installed live mod is claimed once when turned on",
                SavedMenuSync.claimLiveLauncher("boot-disabled", liveOn, launcherMods)
                        && !SavedMenuSync.claimLiveLauncher("boot-disabled", liveOn, launcherMods));

        System.exit(fail);
    }
}

// Stand-ins so Bridge.java compiles on a desktop JVM alongside MethodHook and SavedMenuSync.
final class HmgApi {
    static void zygoteInit() {}
}

final class SelfTest {
    static void selfTest() {}
}
