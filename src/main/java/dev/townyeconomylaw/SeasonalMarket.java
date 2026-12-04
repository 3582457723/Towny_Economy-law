package dev.townyeconomylaw;

import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.data.Ageable;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockDropItemEvent;
import org.bukkit.event.player.PlayerHarvestBlockEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataType;

import static dev.townyeconomylaw.Input.money;
import static dev.townyeconomylaw.State.require;

final class SeasonalMarket implements Listener {
    record Brand(UUID town, String townName, long year, GameCalendar.Season season) {
        String label() {
            return townName + " 産 / " + year + "年 " + season.label + "収穫";
        }
    }

    record Fair(String id, UUID town, String townName, String plot, String world, int x, int y, int z,
                GameCalendar.Season season, long endDay) {}
    record Listing(String id, String fair, UUID town, UUID seller, UUID sellerNation, String sellerName,
                   ItemStack item, long price) {}
    record Quote(long price, Diplomacy.Tariff tariff) {
        long total() {
            return Input.credit(price, tariff.cents());
        }
    }

    private static final String ROOT = "seasonal-market";
    private static final String FAIRS = ROOT + ".fairs";
    private static final String LISTINGS = ROOT + ".listings";

    private final State state;
    private final Integrations api;
    private final GameCalendar calendar;
    private final Government government;
    private final Diplomacy diplomacy;
    private final NamespacedKey originTown;
    private final NamespacedKey originName;
    private final NamespacedKey harvestYear;
    private final NamespacedKey harvestSeason;

    SeasonalMarket(TownyEconomyLaw plugin, State state, Integrations api, GameCalendar calendar,
                   Government government, Diplomacy diplomacy) {
        this.state = state;
        this.api = api;
        this.calendar = calendar;
        this.government = government;
        this.diplomacy = diplomacy;
        originTown = new NamespacedKey(plugin, "harvest_town");
        originName = new NamespacedKey(plugin, "harvest_town_name");
        harvestYear = new NamespacedKey(plugin, "harvest_year");
        harvestSeason = new NamespacedKey(plugin, "harvest_season");
    }

    private YamlConfiguration data() {
        return state.data();
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void breakHarvest(BlockDropItemEvent event) {
        if (!harvester(event.getPlayer()) || event.getBlockState().getBlockData() instanceof Ageable age
                && age.getAge() < age.getMaximumAge()) return;
        Material produce = produce(event.getBlockState().getType());
        if (produce == null) return;
        Brand origin = origin(event.getBlock().getLocation());
        if (origin == null) return;
        for (var entity : event.getItems()) {
            ItemStack stack = entity.getItemStack();
            if (stack.getType() == produce) entity.setItemStack(branded(stack, origin));
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void pickHarvest(PlayerHarvestBlockEvent event) {
        if (!harvester(event.getPlayer())) return;
        Material produce = produce(event.getHarvestedBlock().getType());
        if (produce == null) return;
        Brand origin = origin(event.getHarvestedBlock().getLocation());
        if (origin == null) return;
        List<ItemStack> drops = event.getItemsHarvested();
        for (int index = 0; index < drops.size(); index++) {
            ItemStack stack = drops.get(index);
            if (stack.getType() == produce) drops.set(index, branded(stack, origin));
        }
    }

    private boolean harvester(Player player) {
        return player.getGameMode() == GameMode.SURVIVAL && !government.jailed(player);
    }

    private static Material produce(Material plant) {
        return switch (plant) {
            case WHEAT -> Material.WHEAT;
            case CARROTS -> Material.CARROT;
            case POTATOES -> Material.POTATO;
            case BEETROOTS -> Material.BEETROOT;
            case COCOA -> Material.COCOA_BEANS;
            case NETHER_WART -> Material.NETHER_WART;
            case SWEET_BERRY_BUSH -> Material.SWEET_BERRIES;
            case CAVE_VINES, CAVE_VINES_PLANT -> Material.GLOW_BERRIES;
            default -> null;
        };
    }

    ItemStack brandSpecialty(Location location, ItemStack item) {
        if (ThreadLocalRandom.current().nextInt(10) != 0) return null;
        Brand origin = origin(location);
        return origin == null ? null : branded(item.asQuantity(1), origin);
    }

    private Brand origin(Location location) {
        Integrations.PlotAccess plot = api.plotAccess(location);
        if (plot == null) return null;
        Integrations.Town town = api.townById(plot.town());
        if (town == null) return null;
        GameCalendar.Date date = calendar.current(location.getWorld());
        return new Brand(town.id(), town.name(), date.year(), date.season());
    }

    private ItemStack branded(ItemStack item, Brand brand) {
        if (brand(item) != null) return item;
        ItemStack copy = item.clone();
        var meta = copy.getItemMeta();
        var properties = meta.getPersistentDataContainer();
        properties.set(originTown, PersistentDataType.STRING, brand.town().toString());
        properties.set(originName, PersistentDataType.STRING, brand.townName());
        properties.set(harvestYear, PersistentDataType.LONG, brand.year());
        properties.set(harvestSeason, PersistentDataType.STRING, brand.season().name());
        List<Component> previous = meta.lore();
        var lore = new java.util.ArrayList<>(previous == null ? List.<Component>of() : previous);
        lore.add(Component.text(brand.label()).decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC, false));
        meta.lore(lore);
        copy.setItemMeta(meta);
        return copy;
    }

    Brand brand(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return null;
        var properties = item.getItemMeta().getPersistentDataContainer();
        String id = properties.get(originTown, PersistentDataType.STRING);
        String name = properties.get(originName, PersistentDataType.STRING);
        String season = properties.get(harvestSeason, PersistentDataType.STRING);
        Long year = properties.get(harvestYear, PersistentDataType.LONG);
        if (id == null || name == null || season == null || year == null || year < 1) return null;
        try {
            return new Brand(UUID.fromString(id), name, year, GameCalendar.Season.valueOf(season));
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    void command(Player player, String[] args) {
        String action = Input.value(args, 1).toLowerCase(Locale.ROOT);
        switch (action) {
            case "open" -> start(player);
            case "close" -> close(player);
            case "sell" -> sell(player, Input.cents(Input.value(args, 2), 1, Input.MAX_CASH));
            case "buy" -> buy(player, listing(Input.value(args, 2)), null);
            case "cancel", "claim" -> cancel(player, listing(Input.value(args, 2)));
            case "inspect" -> {
                Brand origin = brand(player.getInventory().getItemInMainHand());
                require(origin != null, "産地情報付きの農産物をメインハンドに持ってください。");
                player.sendMessage(origin.label());
            }
            default -> throw new State.Rejected("使い方 /tel seasonal <gui|open|close|sell <価格>|buy <ID>|cancel <ID>|inspect>");
        }
    }

    private Integrations.Town mayor(Player player) {
        Integrations.Town town = api.town(player.getUniqueId());
        require(town != null && player.getUniqueId().equals(town.mayor()), "町長のみ季節市を管理できます。");
        return town;
    }

    void start(Player player) {
        Integrations.Town town = mayor(player);
        var location = player.getLocation();
        Integrations.PlotAccess plot = api.plotAccess(location);
        require(plot != null && town.id().equals(plot.town()), "季節市にする自分の町のプロットに立ってください。");
        require(fair(town.id()) == null, "この町の季節市はすでに開催中です。");
        World world = location.getWorld();
        String entry = FAIRS + "." + town.id();
        String id = UUID.randomUUID().toString();
        long day = calendar.day(world);
        GameCalendar.Season season = GameCalendar.date(day).season();
        state.transaction(undo -> {
            data().set(entry + ".id", id);
            data().set(entry + ".plot", plot.key());
            data().set(entry + ".world", world.getUID().toString());
            data().set(entry + ".x", location.getBlockX());
            data().set(entry + ".y", location.getBlockY());
            data().set(entry + ".z", location.getBlockZ());
            data().set(entry + ".season", season.name());
            data().set(entry + ".end-day", seasonEnd(day));
        });
        player.sendMessage(town.name() + " の" + season.label + "の季節市を開きました。");
    }

    void close(Player player) {
        Integrations.Town town = mayor(player);
        String entry = FAIRS + "." + town.id();
        require(data().contains(entry + ".id"), "この町の季節市は開催されていません。");
        state.transaction(undo -> data().set(entry, null));
        player.sendMessage("季節市を閉じました。出品者は未売却の品を回収できます。");
    }

    static long seasonEnd(long day) {
        long firstDay = day - day % 360;
        int month = (int) ((day % 360) / 30);
        int nextMonth = switch (month) {
            case 0, 1 -> 2;
            case 2, 3, 4 -> 5;
            case 5, 6, 7 -> 8;
            case 8, 9, 10 -> 11;
            default -> 14;
        };
        return firstDay + 30L * nextMonth;
    }

    private Fair fair(UUID townId) {
        String entry = FAIRS + "." + townId;
        String id = data().getString(entry + ".id");
        if (id == null) return null;
        World world = Bukkit.getWorld(UUID.fromString(data().getString(entry + ".world")));
        long end = data().getLong(entry + ".end-day");
        if (world == null || calendar.day(world) >= end) return null;
        int x = data().getInt(entry + ".x");
        int y = data().getInt(entry + ".y");
        int z = data().getInt(entry + ".z");
        String key = data().getString(entry + ".plot");
        Integrations.PlotAccess plot = api.plotAccess(new Location(world, x, y, z));
        Integrations.Town town = api.townById(townId);
        if (plot == null || town == null || !plot.key().equals(key) || !plot.town().equals(townId)) return null;
        return new Fair(id, townId, town.name(), key, world.getName(), x, y, z,
            GameCalendar.Season.valueOf(data().getString(entry + ".season")), end);
    }

    List<Fair> fairs() {
        return state.keys(FAIRS).stream().map(UUID::fromString).map(this::fair).filter(java.util.Objects::nonNull)
            .sorted(Comparator.comparing(Fair::townName).thenComparing(Fair::id)).toList();
    }

    Fair at(Player player) {
        Integrations.PlotAccess plot = api.plotAccess(player.getLocation());
        if (plot == null) return null;
        Fair fair = fair(plot.town());
        return fair != null && fair.plot().equals(plot.key()) ? fair : null;
    }

    private String listingPath(String id) {
        require(id.matches("s[0-9]+"), "出品IDは季節市の画面で確認してください。");
        return LISTINGS + "." + id;
    }

    Listing listing(String id) {
        String entry = listingPath(id);
        ItemStack item = data().getItemStack(entry + ".item");
        require(item != null, "この出品は終了しています。");
        String nation = data().getString(entry + ".nation");
        return new Listing(id, data().getString(entry + ".fair"), UUID.fromString(data().getString(entry + ".town")),
            UUID.fromString(data().getString(entry + ".seller")), nation == null ? null : UUID.fromString(nation),
            data().getString(entry + ".seller-name"), item, data().getLong(entry + ".price"));
    }

    List<Listing> listings(Fair fair) {
        return state.keys(LISTINGS).stream().filter(id -> fair.id().equals(data().getString(LISTINGS + "." + id + ".fair")))
            .map(this::listing).sorted(Comparator.comparing((Listing listing) -> listing.item().getType().name())
                .thenComparingLong(Listing::price).thenComparing(Listing::id)).toList();
    }

    List<Listing> ownedListings(Player player) {
        String id = player.getUniqueId().toString();
        return state.keys(LISTINGS).stream().filter(key -> id.equals(data().getString(LISTINGS + "." + key + ".seller")))
            .map(this::listing).sorted(Comparator.comparing(Listing::id)).toList();
    }

    void sell(Player player, long price) {
        Fair fair = at(player);
        require(fair != null, "開催中の季節市プロットで出品してください。");
        require(price > 0 && price <= Input.MAX_CASH, "出品額が範囲外です。");
        PlayerInventory inventory = player.getInventory();
        ItemStack stock = inventory.getItemInMainHand().clone();
        require(brand(stock) != null && stock.getAmount() > 0, "出品する産地情報付き農産物をメインハンドに持ってください。");
        long next = Math.incrementExact(data().getLong(ROOT + ".sequence"));
        String id = "s" + next;
        String entry = listingPath(id);
        UUID seller = player.getUniqueId();
        UUID nation = nation(seller);
        state.transaction(undo -> {
            undo.push(() -> inventory.setItemInMainHand(stock));
            inventory.setItemInMainHand(null);
            data().set(ROOT + ".sequence", next);
            data().set(entry + ".fair", fair.id());
            data().set(entry + ".town", fair.town().toString());
            data().set(entry + ".seller", seller.toString());
            data().set(entry + ".seller-name", player.getName());
            data().set(entry + ".nation", nation == null ? null : nation.toString());
            data().set(entry + ".price", price);
            data().set(entry + ".item", stock);
        });
        player.sendMessage("季節市に出品しました。 " + id + " / " + stock.getAmount() + "個 / 一式 " + money(price));
    }

    Quote quote(Player player, Listing listing) {
        UUID importer = nation(player.getUniqueId());
        UUID exporter = listing.sellerNation();
        require(!diplomacy.tradeBlocked(importer, exporter) && !diplomacy.tradeBlocked(importer, nation(listing.seller())),
            "経済制裁によりこの取引はできません。");
        return new Quote(listing.price(), diplomacy.tariff(importer, exporter, listing.price()));
    }

    void buy(Player player, Listing snapshot, Quote expected) {
        Listing listing = listing(snapshot.id());
        Fair here = at(player);
        require(here != null && listing.fair().equals(here.id()), "この出品の季節市プロットで購入してください。");
        UUID buyer = player.getUniqueId();
        require(!buyer.equals(listing.seller()), "自分の出品は購入できません。");
        Quote actual = quote(player, listing);
        require(expected == null || expected.equals(actual), "合計額が変更されました。購入画面を開き直してください。");
        long total = actual.total();
        state.transaction(undo -> {
            give(player, listing.item(), undo);
            api.economy(undo, buyer, total, false);
            api.economy(undo, listing.seller(), actual.price(), true);
            diplomacy.collectTariff(actual.tariff());
            data().set(listingPath(listing.id()), null);
        });
        player.sendMessage("季節市で購入しました。 " + listing.id() + " / " + money(total));
        Player vendor = Bukkit.getPlayer(listing.seller());
        if (vendor != null) vendor.sendMessage("季節市の出品が売れました。 " + listing.id() + " / 売上 " + money(actual.price()));
    }

    void cancel(Player player, Listing snapshot) {
        Listing listing = listing(snapshot.id());
        require(player.getUniqueId().equals(listing.seller()), "出品者のみ品を回収できます。");
        state.transaction(undo -> {
            give(player, listing.item(), undo);
            data().set(listingPath(listing.id()), null);
        });
        player.sendMessage("季節市の出品を回収しました。 " + listing.id());
    }

    private UUID nation(UUID player) {
        Integrations.Nation nation = api.nation(player);
        return nation == null ? null : nation.id();
    }

    private void give(Player player, ItemStack item, ArrayDeque<Runnable> undo) {
        PlayerInventory inventory = player.getInventory();
        ItemStack[] before = inventory.getStorageContents();
        ItemStack[] after = before.clone();
        int maximum = Math.min(inventory.getMaxStackSize(), item.getMaxStackSize());
        int remaining = item.getAmount();
        for (int slot = 0; slot < after.length && remaining > 0; slot++) {
            ItemStack existing = after[slot];
            if (existing == null || !item.isSimilar(existing) || existing.getAmount() >= maximum) continue;
            int added = Math.min(remaining, maximum - existing.getAmount());
            after[slot] = existing.asQuantity(existing.getAmount() + added);
            remaining -= added;
        }
        for (int slot = 0; slot < after.length && remaining > 0; slot++) {
            if (after[slot] != null && !after[slot].getType().isAir()) continue;
            int added = Math.min(remaining, maximum);
            after[slot] = item.asQuantity(added);
            remaining -= added;
        }
        require(remaining == 0, "インベントリに空きを作ってください。");
        undo.push(() -> inventory.setStorageContents(before));
        inventory.setStorageContents(after);
    }
}
