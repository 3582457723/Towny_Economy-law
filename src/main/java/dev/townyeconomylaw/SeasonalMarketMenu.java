package dev.townyeconomylaw;

import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

import static dev.townyeconomylaw.Input.money;

final class SeasonalMarketMenu implements Listener {
    private static final int PAGE_SIZE = 45;

    private record Row(ItemStack item, Runnable action) {}

    private final TownyEconomyLaw plugin;
    private final Government government;
    private final SeasonalMarket market;

    SeasonalMarketMenu(TownyEconomyLaw plugin, Government government, SeasonalMarket market) {
        this.plugin = plugin;
        this.government = government;
        this.market = market;
    }

    void open(Player player) {
        var local = market.at(player);
        if (local == null) fairs(player);
        else fair(player, local);
    }

    private void fairs(Player player) {
        List<Row> rows = market.fairs().stream().map(fair -> new Row(icon(Material.MAP,
            fair.townName() + " / " + fair.season().label + "の市", coordinates(fair)), () -> fair(player, fair))).toList();
        show(player, "開催中の季節市", rows, null, () -> owned(player));
    }

    private String coordinates(SeasonalMarket.Fair fair) {
        return fair.world() + " / X " + fair.x() + "  Y " + fair.y() + "  Z " + fair.z();
    }

    private void fair(Player player, SeasonalMarket.Fair fair) {
        List<Row> rows = market.listings(fair).stream().map(listing -> new Row(listingIcon(listing),
            () -> preview(player, fair, listing))).toList();
        show(player, fair.townName() + " / " + fair.season().label + "の季節市", rows, () -> fairs(player), () -> owned(player));
    }

    private ItemStack listingIcon(SeasonalMarket.Listing listing) {
        ItemStack item = listing.item().clone();
        var meta = item.getItemMeta();
        List<Component> previous = meta.lore();
        var lore = new ArrayList<>(previous == null ? List.<Component>of() : previous);
        lore.add(line(listing.id() + " / " + listing.sellerName() + " / " + item.getAmount() + "個"));
        lore.add(line("一式 " + money(listing.price())));
        meta.lore(lore);
        item.setItemMeta(meta);
        return item;
    }

    private void preview(Player player, SeasonalMarket.Fair fair, SeasonalMarket.Listing snapshot) {
        SeasonalMarket.Listing listing = market.listing(snapshot.id());
        List<Row> rows = new ArrayList<>();
        rows.add(new Row(listingIcon(listing), null));
        if (listing.seller().equals(player.getUniqueId())) {
            rows.add(new Row(icon(Material.CHEST, "出品を回収"), () -> {
                market.cancel(player, listing);
                fair(player, fair);
            }));
        } else {
            SeasonalMarket.Fair here = market.at(player);
            if (here == null || !listing.fair().equals(here.id())) {
                rows.add(new Row(icon(Material.COMPASS, "現地で購入できます", coordinates(fair)), null));
            } else {
                SeasonalMarket.Quote quote = market.quote(player, listing);
                rows.add(new Row(icon(Material.EMERALD, "購入する / " + money(quote.total()),
                    "商品代 " + money(quote.price()), "関税 " + money(quote.tariff().cents())), () -> {
                        market.buy(player, listing, quote);
                        fair(player, fair);
                    }));
            }
        }
        show(player, "出品 " + listing.id(), rows, () -> fair(player, fair), null);
    }

    private void owned(Player player) {
        List<Row> rows = market.ownedListings(player).stream().map(listing -> new Row(listingIcon(listing),
            () -> show(player, "回収 " + listing.id(), List.of(
                new Row(listingIcon(listing), null),
                new Row(icon(Material.CHEST, "出品を回収"), () -> {
                    market.cancel(player, listing);
                    owned(player);
                })), () -> owned(player), null))).toList();
        show(player, "自分の季節市出品", rows, () -> open(player), null);
    }

    private void show(Player player, String name, List<Row> rows, Runnable back, Runnable owned) {
        Holder holder = new Holder(name, rows, back, owned);
        render(holder);
        player.openInventory(holder.inventory);
    }

    private void render(Holder holder) {
        Inventory inventory = holder.inventory;
        inventory.clear();
        int start = holder.page * PAGE_SIZE;
        int end = Math.min(start + PAGE_SIZE, holder.rows.size());
        for (int index = start; index < end; index++) inventory.setItem(index - start, holder.rows.get(index).item());
        if (holder.rows.isEmpty()) inventory.setItem(22, icon(Material.BARRIER, "表示する品がありません"));
        if (holder.page > 0) inventory.setItem(45, icon(Material.ARROW, "前のページ"));
        if (holder.back != null) inventory.setItem(49, icon(Material.OAK_DOOR, "戻る"));
        if (holder.owned != null) inventory.setItem(50, icon(Material.CHEST, "自分の出品"));
        if (end < holder.rows.size()) inventory.setItem(53, icon(Material.ARROW, "次のページ"));
    }

    private ItemStack icon(Material material, String name, String... descriptions) {
        ItemStack item = new ItemStack(material);
        var meta = item.getItemMeta();
        meta.displayName(line(name));
        meta.lore(java.util.Arrays.stream(descriptions).map(this::line).toList());
        item.setItemMeta(meta);
        return item;
    }

    private Component line(String text) {
        return Component.text(text).decoration(TextDecoration.ITALIC, false);
    }

    private boolean canUse(Player player) {
        return player.isOnline() && !player.isDead() && player.hasPermission("townyeconomylaw.use") && !government.jailed(player);
    }

    @EventHandler
    public void click(InventoryClickEvent event) {
        Inventory inventory = event.getView().getTopInventory();
        if (!(inventory.getHolder() instanceof Holder holder)) return;
        boolean cancelled = event.isCancelled();
        event.setCancelled(true);
        if (cancelled || event.getClick() != ClickType.LEFT || !(event.getWhoClicked() instanceof Player player) || !canUse(player)) return;

        int slot = event.getRawSlot();
        if (slot < 0 || slot >= inventory.getSize() || inventory.getItem(slot) == null || holder.pending) return;
        if (slot == 45 || slot == 53) {
            holder.page += slot == 45 ? -1 : 1;
            render(holder);
            return;
        }
        int index = holder.page * PAGE_SIZE + slot;
        Runnable action = switch (slot) {
            case 49 -> holder.back;
            case 50 -> holder.owned;
            default -> slot < PAGE_SIZE && index < holder.rows.size() ? holder.rows.get(index).action() : null;
        };
        if (action == null) return;

        holder.pending = true;
        Bukkit.getScheduler().runTask(plugin, () -> {
            holder.pending = false;
            if (canUse(player) && player.getOpenInventory().getTopInventory() == inventory) plugin.run(player, action);
        });
    }

    @EventHandler
    public void drag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof Holder) event.setCancelled(true);
    }

    private static final class Holder implements InventoryHolder {
        final Inventory inventory;
        final List<Row> rows;
        final Runnable back;
        final Runnable owned;
        int page;
        boolean pending;

        Holder(String name, List<Row> rows, Runnable back, Runnable owned) {
            inventory = Bukkit.createInventory(this, 54, Component.text(name));
            this.rows = rows;
            this.back = back;
            this.owned = owned;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }
}
