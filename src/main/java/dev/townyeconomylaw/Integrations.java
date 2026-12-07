package dev.townyeconomylaw;

import java.lang.reflect.InvocationTargetException;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.RegisteredServiceProvider;

import static dev.townyeconomylaw.State.require;

final class Integrations {
    record Nation(UUID id, String name, UUID leader) {}
    record ShopPrices(String currency, double average, int count) {
        String display() {
            return String.format(Locale.ROOT, "平均単価 %.2f %s / %d 店舗", average, currency, count);
        }

        ShopPrices include(double price) {
            return new ShopPrices(currency, average + (price - average) / (count + 1), count + 1);
        }
    }

    record ShopItem(ItemStack icon, List<ShopPrices> prices) {}

    private final Object towny;
    private final ClassLoader townyLoader;
    private final Class<?> economyType;

    Integrations() {
        Plugin townyPlugin = Bukkit.getPluginManager().getPlugin("Towny");
        Plugin vaultPlugin = Bukkit.getPluginManager().getPlugin("Vault");
        try {
            townyLoader = townyPlugin.getClass().getClassLoader();
            Class<?> api = townyClass("TownyAPI");
            towny = api.getMethod("getInstance").invoke(null);
            economyType = Class.forName("net.milkbowl.vault.economy.Economy", true,
                vaultPlugin.getClass().getClassLoader());
        } catch (ReflectiveOperationException error) {
            throw new IllegalStateException("Towny / Vault API unavailable", error);
        }
    }

    Nation nation(UUID player) {
        Object resident = call(towny, "getResident", UUID.class, player);
        return resident == null ? null : nation(call(resident, "getNationOrNull"));
    }

    record Town(UUID id, String name, UUID mayor, Nation nation) {}

    Town town(UUID residentId) {
        Object resident = call(towny, "getResident", UUID.class, residentId);
        return resident == null ? null : townInfo(call(resident, "getTownOrNull"));
    }

    Town town(String name) {
        return townInfo(call(towny, "getTown", String.class, name));
    }

    Town townById(UUID id) {
        return townInfo(call(towny, "getTown", UUID.class, id));
    }

    Nation nation(String name) {
        return nation(call(towny, "getNation", String.class, name));
    }

    List<String> territoryNames(boolean national) {
        Object territories = call(towny, national ? "getNations" : "getTowns");
        return ((Collection<?>) territories).stream().map(territory -> (String) call(territory, "getName"))
            .sorted(String.CASE_INSENSITIVE_ORDER).toList();
    }

    Nation nationById(UUID id) {
        return nation(call(towny, "getNation", UUID.class, id));
    }

    List<UUID> citizens(Nation nation) {
        Object nativeNation = call(towny, "getNation", UUID.class, nation.id());
        return ((List<?>) call(nativeNation, "getResidents")).stream()
            .map(resident -> (UUID) call(resident, "getUUID")).toList();
    }

    int townPopulation(UUID id) {
        Object nativeTown = call(towny, "getTown", UUID.class, id);
        require(nativeTown != null, "請願先の町が見つかりません。");
        return (int) call(nativeTown, "getNumResidents");
    }

    private Town townInfo(Object town) {
        if (town == null) return null;
        Object mayor = call(town, "getMayor");
        return new Town((UUID) call(town, "getUUID"), (String) call(town, "getName"),
            mayor == null ? null : (UUID) call(mayor, "getUUID"), nation(call(town, "getNationOrNull")));
    }

    Nation createNation(Player actor, String name, Town capital) {
        Object town = call(towny, "getTown", UUID.class, capital.id());
        invoke(townyType("command.NationCommand"), null, "newNation",
            new Class<?>[]{org.bukkit.command.CommandSender.class, String.class, townyType("object.Town"), boolean.class},
            actor, name, town, true);
        Nation created = townById(capital.id()).nation();
        require(created != null, "Towny で建国できませんでした。");
        return created;
    }

    Town createLocalTown(ArrayDeque<Runnable> undo, Player actor, String name, UUID founder, Nation parent) {
        Object member = call(towny, "getResident", UUID.class, actor.getUniqueId());
        Object source = call(member, "getTownOrNull");
        Object resident = call(towny, "getResident", UUID.class, founder);
        require(resident != null && source.equals(call(resident, "getTownOrNull")),
            "町長には実行者と同じ町に所属する住民を指定してください。");
        require(!resident.equals(call(source, "getMayor")) && (int) call(source, "getNumResidents") > 1,
            "現在の町長や、町に残る住民がいなくなる対象者は移籍できません。");

        Location location = actor.getLocation();
        Object plot = call(towny, "getTownBlock", Location.class, location);
        require(plot != null && source.equals(call(plot, "getTownOrNull")), "自分の町のプロットに立って実行してください。");
        Object nation = call(towny, "getNation", UUID.class, parent.id());
        Object owner = call(plot, "getResidentOrNull");
        Object coord = call(plot, "getWorldCoord");
        Object nationSpawn = call(nation, "spawnPosition");
        boolean outpostSpawn = ((Collection<?>) call(source, "getOutpostSpawns")).stream()
            .anyMatch(position -> coord.equals(call(position, "worldCoord")));
        require(!(boolean) call(plot, "isHomeBlock") && !(boolean) call(plot, "isOutpost") && !outpostSpawn
            && !(boolean) call(plot, "isJail") && !(boolean) call(plot, "isForSale")
            && !(boolean) call(plot, "hasDistrict") && call(plot, "getPlotObjectGroup") == null
            && (nationSpawn == null || !coord.equals(call(nationSpawn, "worldCoord")))
            && (owner == null || owner.equals(resident)),
            "町の中心、前哨地、牢獄、売出中、地区・グループ所属、国のスポーン地点、第三者の私有地は移管できません。");
        require(((Collection<?>) call(resident, "getTownBlocks")).stream().noneMatch(other -> other != plot
            && source.equals(call(other, "getTownOrNull")) && !"embassy".equals(call(call(other, "getType"), "getName"))),
            "町長候補が元の町に持つ別の私有地は、移籍の前に整理してください。");
        require(!(boolean) call(nation, "hasReachedMaxTowns"), "Towny で設定された国の町数上限に達しています。");

        Class<?> settings = townyType("TownySettings");
        Object universe = invoke(townyType("TownyUniverse"), null, "getInstance", new Class<?>[0]);
        require(!(boolean) invoke(settings, null, "hasTownLimit", new Class<?>[0])
            || ((Collection<?>) call(universe, "getTowns")).size() < (int) invoke(settings, null, "getTownLimit", new Class<?>[0]),
            "Towny の町数上限に達しています。");
        String townName = localTownName(settings, name);
        require(call(universe, "getTown", String.class, townName) == null, "同名の町が存在します。");
        townEvent("PreNewTownEvent", new Class<?>[]{Player.class, String.class, Location.class, double.class},
            actor, townName, location, 0.0);

        Object database = call(universe, "getDataSource");
        call(universe, "newTown", String.class, townName);
        Object town = call(universe, "getTown", String.class, townName);
        undo.push(() -> removeProvisionalTown(universe, database, town, actor));
        Class<?> townType = townyType("object.Town");
        Class<?> plotType = townyType("object.TownBlock");
        townEvent("town.TownCedePlotEvent", new Class<?>[]{townType, townType, plotType}, source, town, plot);
        moveLocalPlot(undo, database, plot, source, town, owner);
        townEvent("TownPreClaimEvent", new Class<?>[]{townType, plotType, Player.class, boolean.class, boolean.class, boolean.class},
            town, plot, actor, false, true, false);
        call(plot, "setType", townyType("object.TownBlockType"), call(plot, "getType"));
        call(town, "setRegistered", long.class, System.currentTimeMillis());
        call(town, "setMapColorHexCode", String.class, invoke(settings, null, "getDefaultTownMapColor", new Class<?>[0]));
        call(town, "setFounder", String.class, call(resident, "getName"));
        call(town, "setSpawn", Location.class, location);

        moveLocalResident(undo, database, resident, source, town, nation);
        require(resident.equals(call(town, "getMayor")) && nation.equals(call(town, "getNationOrNull")),
            "Towny で町長または所属国を設定できませんでした。");
        saveTowny(database, "Resident", resident);
        saveTowny(database, "TownBlock", plot);
        saveTowny(database, "Town", town);
        saveTowny(database, "Town", source);
        saveTowny(database, "Nation", nation);
        saveTowny(database, "TownyWorld", call(plot, "getWorld"));
        return townInfo(town);
    }

    private String localTownName(Class<?> settings, String name) {
        if ((boolean) invoke(settings, null, "getTownAutomaticCapitalisationEnabled", new Class<?>[0])) {
            name = (String) invoke(townyDependency("com.palmergames.util.StringMgmt"), null, "capitalizeStrings",
                new Class<?>[]{String.class}, name);
        }
        try {
            return (String) invoke(townyDependency("com.palmergames.bukkit.util.NameValidation"), null,
                "checkAndFilterTownNameOrThrow", new Class<?>[]{String.class}, name);
        } catch (IllegalStateException error) {
            if (townyType("exceptions.InvalidNameException").isInstance(error.getCause())) {
                throw new State.Rejected("Towny で使用できない町名です。");
            }
            throw error;
        }
    }

    private void moveLocalPlot(ArrayDeque<Runnable> undo, Object database, Object plot, Object source, Object town, Object owner) {
        String permissions = call(plot, "getPermissions").toString();
        Object changed = call(plot, "isChanged");
        Map<?, ?> overrides = Map.copyOf((Map<?, ?>) call(plot, "getPermissionOverrides"));
        Set<?> trusted = Set.copyOf((Set<?>) call(plot, "getTrustedResidents"));
        Object minDays = call(plot, "getMinTownMembershipDays");
        Object maxDays = call(plot, "getMaxTownMembershipDays");
        Object taxed = call(plot, "isTaxed");
        Class<?>[] setTown = {townyType("object.Town"), boolean.class};
        Class<?>[] setResident = {townyType("object.Resident"), boolean.class};
        undo.push(() -> {
            if (town.equals(call(plot, "getTownOrNull"))) {
                invoke(plot.getClass(), plot, "setTown", setTown, source, false);
            }
            if (!source.equals(call(plot, "getTownOrNull"))) throw new IllegalStateException("Cannot restore source plot");
            if (owner != null && !owner.equals(call(plot, "getResidentOrNull"))) {
                invoke(plot.getClass(), plot, "setResident", setResident, owner, false);
            }
            call(plot, "setPermissions", String.class, permissions);
            call(plot, "setChanged", boolean.class, changed);
            call(plot, "setPermissionOverrides", Map.class, overrides);
            call(plot, "setTrustedResidents", Set.class, trusted);
            call(plot, "setMinTownMembershipDays", int.class, minDays);
            call(plot, "setMaxTownMembershipDays", int.class, maxDays);
            call(plot, "setTaxed", boolean.class, taxed);
            saveTowny(database, "TownBlock", plot);
            saveTowny(database, "Town", source);
        });
        if (owner != null) {
            require((boolean) invoke(plot.getClass(), plot, "setResident", setResident, null, true),
                "Towny が町長候補の私有地の移管を拒否しました。");
        }
        invoke(plot.getClass(), plot, "setTown", setTown, town, false);
        require(town.equals(call(plot, "getTownOrNull")) && plot.equals(call(town, "getHomeBlockOrNull")),
            "Towny でプロットを新しい町の中心に設定できませんでした。");
    }

    private void moveLocalResident(ArrayDeque<Runnable> undo, Object database, Object resident, Object source, Object town, Object nation) {
        List<?> townRanks = List.copyOf((List<?>) call(resident, "getTownRanksForSaving"));
        List<?> nationRanks = List.copyOf((List<?>) call(resident, "getNationRanksForSaving"));
        Object title = call(resident, "getTitle");
        Object surname = call(resident, "getSurname");
        Object joined = call(resident, "getJoinedTownAt");
        Class<?> townType = townyType("object.Town");
        Class<?> residentType = townyType("object.Resident");
        undo.push(() -> {
            if (town.equals(call(resident, "getTownOrNull"))) call(resident, "removeTown", boolean.class, true);
            if (call(resident, "getTownOrNull") == null) {
                invoke(resident.getClass(), resident, "setTown", new Class<?>[]{townType, boolean.class}, source, false);
            }
            if (!source.equals(call(resident, "getTownOrNull"))) throw new IllegalStateException("Cannot restore source resident");
            call(resident, "setJoinedTownAt", long.class, joined);
            call(resident, "setTownRanks", List.class, townRanks);
            restoreNationMembership(resident, nationRanks, title, surname);
            saveTowny(database, "Resident", resident);
            saveTowny(database, "Town", source);
        });
        call(resident, "removeTown");
        call(resident, "setTown", townType, town);
        invoke(town.getClass(), town, "setMayor", new Class<?>[]{residentType, boolean.class}, resident, false);
        Class<?> nationType = townyType("object.Nation");
        townEvent("NationPreAddTownEvent", new Class<?>[]{nationType, townType}, nation, town);
        call(town, "setNation", nationType, nation);
        restoreNationMembership(resident, nationRanks, title, surname);
    }

    private void restoreNationMembership(Object resident, List<?> ranks, Object title, Object surname) {
        call(resident, "setNationRanks", List.class, ranks);
        call(resident, "setTitle", String.class, title);
        call(resident, "setSurname", String.class, surname);
        invoke(townyType("permissions.TownyPerms"), null, "assignPermissions",
            new Class<?>[]{townyType("object.Resident"), Player.class}, resident, null);
    }

    private void saveTowny(Object database, String type, Object entity) {
        String method = type.equals("TownyWorld") ? "saveWorld" : "save" + type;
        if (!(boolean) call(database, method, townyType("object." + type), entity)) {
            throw new IllegalStateException("Towny persistence failed: " + method);
        }
    }

    private void removeProvisionalTown(Object universe, Object database, Object town, Player actor) {
        if ((int) call(town, "getNumTownBlocks") != 0 || (int) call(town, "getNumResidents") != 0) {
            throw new IllegalStateException("Cannot remove a provisional town with land or residents");
        }
        Class<?> townType = townyType("object.Town");
        if (!(boolean) call(town, "hasWorld")) {
            call(universe, "unregisterTown", townType, town);
            return;
        }
        Class<?> causeType = townyType("event.DeleteTownEvent$Cause");
        Object cause = invoke(causeType, null, "valueOf", new Class<?>[]{String.class}, "NO_RESIDENTS");
        if (!(boolean) invoke(database.getClass(), database, "removeTown",
                new Class<?>[]{townType, causeType, CommandSender.class, boolean.class}, town, cause, actor, false)) {
            throw new IllegalStateException("Towny declined to remove the provisional town");
        }
    }

    void notifyTownCreated(Town town) {
        call(Bukkit.getPluginManager().getPlugin("Towny"), "resetCache");
        townEvent("NewTownEvent", new Class<?>[]{townyType("object.Town")}, call(towny, "getTown", UUID.class, town.id()));
    }

    private void townEvent(String name, Class<?>[] types, Object... args) {
        Event event;
        try {
            event = (Event) townyType("event." + name).getConstructor(types).newInstance(args);
        } catch (ReflectiveOperationException error) {
            throw new IllegalStateException("Towny event unavailable: " + name, error);
        }
        if (name.equals("TownPreClaimEvent")) {
            call(event, "setCancelMessage", String.class, "Towny がプロットの移管を拒否しました。");
        }
        Bukkit.getPluginManager().callEvent(event);
        if (event instanceof Cancellable cancellable && cancellable.isCancelled()) {
            String reason = (String) call(event, "getCancelMessage");
            throw new State.Rejected(reason == null || reason.isBlank() ? "Towny が自治体の設立を拒否しました。" : reason);
        }
    }

    void detachTown(Town town) {
        Object nation = call(towny, "getNation", UUID.class, town.nation().id());
        Object nativeTown = call(towny, "getTown", UUID.class, town.id());
        require(!nativeTown.equals(call(nation, "getCapital")), "首都は離脱できません。");
        call(nativeTown, "removeNation");
        call(nativeTown, "save");
        call(nation, "save");
    }

    void annexPlot(Location location, Nation source, Nation parent) {
        Object plot = call(towny, "getTownBlock", Location.class, location);
        Nation territory = plotNation(location);
        require(plot != null && territory != null && territory.id().equals(source.id()), "指定した傀儡国のプロットに立ってください。");
        require(!(boolean) call(plot, "isHomeBlock") && !(boolean) call(plot, "isOutpost")
            && call(plot, "getResidentOrNull") == null && call(plot, "getPlotObjectGroup") == null,
            "首都・町の中心、前哨地、私有地、グループ所属のプロットは併合できません。");
        Object from = call(plot, "getTownOrNull");
        Object to = call(call(towny, "getNation", UUID.class, parent.id()), "getCapital");
        require(to != null, "併合先の首都が見つかりません。");
        call(plot, "setTown", townyType("object.Town"), to);
        require(to.equals(call(plot, "getTownOrNull")), "Towny がプロットの移管を完了できませんでした。");
        call(plot, "save");
        call(from, "save");
        call(to, "save");
    }

    void changeNationLeader(ArrayDeque<Runnable> undo, UUID country, UUID expected, UUID successor) {
        Object nation = call(towny, "getNation", UUID.class, country);
        Nation current = nation(nation);
        require(current != null && expected.equals(current.leader()), "国のリーダーが変更されています。");
        Town nextTown = town(successor);
        require(nextTown != null && successor.equals(nextTown.mayor()) && nextTown.nation() != null
            && country.equals(nextTown.nation().id()), "後継者は同じ国の町長である必要があります。");

        Object previous = call(nation, "getKing");
        Object next = call(towny, "getResident", UUID.class, successor);
        Class<?> residentType = townyType("object.Resident");
        Class<?> positionType = townyType("object.Position");
        Object spawn = call(nation, "spawnPosition");
        undo.push(() -> {
            if (!expected.equals(nation(nation).leader())) {
                call(nation, "setKing", residentType, previous);
                call(nation, "spawnPosition", positionType, spawn);
                call(nation, "save");
            }
        });
        call(nation, "setKing", residentType, next);
        if (!successor.equals(nation(nation).leader())) {
            throw new IllegalStateException("Towny did not apply the approved leadership change");
        }
    }

    void guardLocalDepartures(Plugin plugin, java.util.function.BiPredicate<UUID, UUID> registered) {
        org.bukkit.event.Listener listener = new org.bukkit.event.Listener() {};
        for (String name : List.of("NationPreTownLeaveEvent", "NationPreTownKickEvent")) {
            try {
                Class<? extends org.bukkit.event.Event> type = townyClass("event.nation." + name)
                    .asSubclass(org.bukkit.event.Event.class);
                Bukkit.getPluginManager().registerEvent(type, listener, org.bukkit.event.EventPriority.HIGHEST,
                    (ignored, event) -> {
                        UUID nationId = (UUID) call(call(event, "getNation"), "getUUID");
                        UUID townId = (UUID) call(call(event, "getTown"), "getUUID");
                        if (registered.test(nationId, townId)) {
                            call(event, "setCancelMessage", String.class, "自治体の離脱は /tel plot decentralization remove で承認してください。");
                            ((org.bukkit.event.Cancellable) event).setCancelled(true);
                        }
                    }, plugin, true);
            } catch (ClassNotFoundException error) {
                plugin.getLogger().warning("Towny event unavailable: " + name);
            }
        }
    }

    private Class<?> townyClass(String type) throws ClassNotFoundException {
        return Class.forName("com.palmergames.bukkit.towny." + type, true, townyLoader);
    }

    private Class<?> townyType(String type) {
        return townyDependency("com.palmergames.bukkit.towny." + type);
    }

    private Class<?> townyDependency(String type) {
        try {
            return Class.forName(type, true, townyLoader);
        } catch (ClassNotFoundException error) {
            throw new IllegalStateException("Towny API unavailable: " + type, error);
        }
    }

    Nation plotNation(Location location) {
        Object plot = call(towny, "getTownBlock", Location.class, location);
        Object town = plot == null ? null : call(plot, "getTownOrNull");
        return town == null ? null : nation(call(town, "getNationOrNull"));
    }

    record PlotAccess(String key, UUID town, UUID resident, UUID controller) {
        String ownership() {
            return town + ":" + (resident == null ? "" : resident);
        }
    }

    PlotAccess plotAccess(Location location) {
        Object plot = call(towny, "getTownBlock", Location.class, location);
        return plot == null ? null : plotAccess(plotKey(location, plot), plot);
    }

    PlotAccess plotAccess(String key) {
        String[] fields = key.split(":", -1);
        if (fields.length != 3) return null;
        UUID worldId;
        int x;
        int z;
        try {
            worldId = UUID.fromString(fields[0]);
            x = Integer.parseInt(fields[1]);
            z = Integer.parseInt(fields[2]);
        } catch (IllegalArgumentException malformed) {
            return null;
        }
        org.bukkit.World world = Bukkit.getWorld(worldId);
        if (world == null) return null;

        Class<?> coordinateType = townyType("object.WorldCoord");
        try {
            Object coordinate = coordinateType.getConstructor(String.class, UUID.class, int.class, int.class)
                .newInstance(world.getName(), worldId, x, z);
            Object plot = call(towny, "getTownBlock", coordinateType, coordinate);
            return plot == null ? null : plotAccess(key, plot);
        } catch (ReflectiveOperationException error) {
            throw new IllegalStateException("Towny plot coordinates are unavailable", error);
        }
    }

    private PlotAccess plotAccess(String key, Object plot) {
        Object town = call(plot, "getTownOrNull");
        if (town == null) return null;
        Object resident = call(plot, "getResidentOrNull");
        Object controller = resident == null ? call(town, "getMayor") : resident;
        return new PlotAccess(key, (UUID) call(town, "getUUID"),
            resident == null ? null : (UUID) call(resident, "getUUID"),
            controller == null ? null : (UUID) call(controller, "getUUID"));
    }

    boolean registerPlotTenancy(Plugin plugin, java.util.function.BiPredicate<UUID, PlotAccess> allowed) {
        try {
            Class<? extends org.bukkit.event.Event> type = townyClass("event.player.PlayerCacheGetTownBlockStatusEvent")
                .asSubclass(org.bukkit.event.Event.class);
            Class<?> coordinateType = townyClass("object.WorldCoord");
            Class<?> statusType = type.getMethod("getTownBlockStatus").getReturnType();
            Object trusted = statusType.getField("PLOT_TRUSTED").get(null);
            type.getMethod("setTownBlockStatus", statusType);
            Bukkit.getPluginManager().getPlugin("Towny").getClass().getMethod("deleteCache", UUID.class);

            org.bukkit.event.Listener listener = new org.bukkit.event.Listener() {};
            Bukkit.getPluginManager().registerEvent(type, listener, org.bukkit.event.EventPriority.HIGH,
                (ignored, event) -> {
                    String status = ((Enum<?>) call(event, "getTownBlockStatus")).name();
                    if (!List.of("OUTSIDER", "PLOT_FRIEND", "PLOT_TOWN", "PLOT_ALLY", "TOWN_RESIDENT",
                            "TOWN_ALLY", "TOWN_NATION").contains(status)) return;

                    Player player = (Player) call(event, "getPlayer");
                    Object coordinate = call(event, "getWorldCoord");
                    org.bukkit.World world = Bukkit.getWorld((String) call(coordinate, "getWorldName"));
                    if (world == null) return;
                    Object plot = call(towny, "getTownBlock", coordinateType, coordinate);
                    if (plot == null) return;
                    String key = world.getUID() + ":" + call(coordinate, "getX") + ":" + call(coordinate, "getZ");
                    PlotAccess access = plotAccess(key, plot);
                    if (access != null && allowed.test(player.getUniqueId(), access)) {
                        call(event, "setTownBlockStatus", statusType, trusted);
                    }
                }, plugin);
            return true;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException error) {
            plugin.getLogger().warning("Towny plot rental access unavailable: " + error.getMessage());
            return false;
        }
    }

    void invalidatePlotTenant(UUID tenant) {
        call(Bukkit.getPluginManager().getPlugin("Towny"), "deleteCache", UUID.class, tenant);
    }

    String plotKey(Location location) {
        Object plot = call(towny, "getTownBlock", Location.class, location);
        return plot == null ? null : plotKey(location, plot);
    }

    String plotCoordinate(Location location) {
        Class<?> type = townyType("object.WorldCoord");
        Object coordinate = invoke(type, null, "parseWorldCoord", new Class<?>[]{Location.class}, location);
        return location.getWorld().getUID() + ":" + call(coordinate, "getX") + ":" + call(coordinate, "getZ");
    }

    private String plotKey(Location location, Object plot) {
        Object coord = call(plot, "getCoord");
        return location.getWorld().getUID() + ":" + call(coord, "getX") + ":" + call(coord, "getZ");
    }

    private Nation nation(Object nation) {
        if (nation == null) return null;
        Object king = call(nation, "getKing");
        return new Nation((UUID) call(nation, "getUUID"), (String) call(nation, "getName"),
            king == null ? null : (UUID) call(king, "getUUID"));
    }

    void economy(ArrayDeque<Runnable> undo, UUID account, long cents, boolean deposit) {
        if (cents == 0) return;
        RegisteredServiceProvider<?> registration = Bukkit.getServicesManager().getRegistration(economyType);
        require(registration != null, "Vault の経済プロバイダーが登録されていません。");
        Object provider = registration.getProvider();
        int digits = (int) invoke(economyType, provider, "fractionalDigits", new Class<?>[0]);
        require(digits < 0 || digits >= 2, "小数第2位に対応する Vault 経済プロバイダーが必要です。");
        OfflinePlayer player = Bukkit.getOfflinePlayer(account);
        require(move(provider, player, cents, deposit),
            deposit ? "Vault への入金に失敗しました。" : "Vault から出金できません。残高を確認してください。");
        undo.push(() -> {
            if (!move(provider, player, cents, !deposit)) {
                throw new IllegalStateException("Vault compensation failed for " + account);
            }
        });
    }

    private boolean move(Object provider, OfflinePlayer player, long cents, boolean deposit) {
        Object result = invoke(economyType, provider, deposit ? "depositPlayer" : "withdrawPlayer",
            new Class<?>[]{OfflinePlayer.class, double.class}, player, cents / 100.0);
        return (boolean) call(result, "transactionSuccess");
    }

    List<ShopPrices> prices(Player player) {
        ItemStack hand = player.getInventory().getItemInMainHand();
        require(!hand.getType().isAir(), "メインハンドに調べたいアイテムを持ってください。");
        return shopItems(player, hand).stream().findFirst().map(ShopItem::prices).orElseGet(List::of);
    }

    List<ShopItem> shopItems(Player player, ItemStack filter) {
        Plugin shopPlugin = Bukkit.getPluginManager().getPlugin("QuickShop-Hikari");
        if (shopPlugin == null || !shopPlugin.isEnabled()) {
            shopPlugin = Bukkit.getPluginManager().getPlugin("QuickShop");
        }
        require(shopPlugin != null && shopPlugin.isEnabled(), "QuickShop-Hikari または QuickShop が必要です。");
        Object manager = call(shopCore(shopPlugin), "getShopManager");
        Iterable<?> shops = (Iterable<?>) call(manager, "getAllShops");
        Map<ItemStack, Map<String, ShopPrices>> items = new LinkedHashMap<>();
        for (Object shop : shops) {
            Object shopLocation = call(shop, "getLocation");
            if (!(shopLocation instanceof Location location) || !location.isWorldLoaded()
                    || !player.getWorld().equals(location.getWorld())) continue;
            Object shopItem = call(shop, "getItem");
            if (!(shopItem instanceof ItemStack item) || item.getAmount() < 1 || item.getType().isAir()
                    || (filter != null && !filter.isSimilar(item))) continue;
            double price = ((Number) call(shop, "getPrice")).doubleValue() / item.getAmount();
            if (!Double.isFinite(price) || price < 0) continue;
            String currency = (String) call(shop, "getCurrency");
            String label = currency == null || currency.isBlank() ? "既定通貨" : currency;
            ItemStack icon = item.clone();
            icon.setAmount(1);
            Map<String, ShopPrices> averages = items.computeIfAbsent(icon, ignored -> new TreeMap<>());
            ShopPrices prices = averages.getOrDefault(label, new ShopPrices(label, 0, 0));
            averages.put(label, prices.include(price));
        }
        return items.entrySet().stream()
            .sorted(Comparator.comparing(entry -> entry.getKey().getType().name()))
            .map(entry -> new ShopItem(entry.getKey(), List.copyOf(entry.getValue().values())))
            .toList();
    }

    private static Object shopCore(Plugin plugin) {
        // Hikari 6.3 loads a Bukkit bootstrap; earlier builds expose the manager on the plugin.
        try {
            plugin.getClass().getMethod("getQuickShop");
        } catch (NoSuchMethodException olderPlugin) {
            return plugin;
        }
        Object core = call(plugin, "getQuickShop");
        require(core != null, "QuickShop の初期化が完了していません。");
        return core;
    }

    private static Object call(Object target, String method) {
        return invoke(target.getClass(), target, method, new Class<?>[0]);
    }

    private static Object call(Object target, String method, Class<?> parameter, Object value) {
        return invoke(target.getClass(), target, method, new Class<?>[]{parameter}, value);
    }

    private static Object invoke(Class<?> type, Object target, String method, Class<?>[] parameters, Object... args) {
        try {
            return type.getMethod(method, parameters).invoke(target, args);
        } catch (InvocationTargetException error) {
            throw new IllegalStateException(type.getName() + "." + method, error.getCause());
        } catch (ReflectiveOperationException error) {
            throw new IllegalStateException(type.getName() + "." + method, error);
        }
    }
}
