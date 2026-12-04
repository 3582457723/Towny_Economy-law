package dev.townyeconomylaw;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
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

import static dev.townyeconomylaw.State.require;

final class BulletinMenu implements Listener {
    private static final int PAGE_SIZE = 36;
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm 'JST'", Locale.ROOT)
        .withZone(ZoneId.of("Asia/Tokyo"));

    private enum Tab {
        EMERGENCY(0, Material.REDSTONE_TORCH, "緊急情報"),
        ELECTIONS(2, Material.PAPER, "選挙"),
        LAWS(4, Material.WRITTEN_BOOK, "法令"),
        TRANSPORT(6, Material.RAIL, "交通");

        final int slot;
        final Material icon;
        final String title;

        Tab(int slot, Material icon, String title) {
            this.slot = slot;
            this.icon = icon;
            this.title = title;
        }
    }

    private record Row(Material icon, String title, List<String> details, String command) {}
    private record StationKey(UUID town, String firm, String station) {}

    private final TownyEconomyLaw plugin;
    private final Integrations api;
    private final Government government;
    private final Civics civics;
    private final GameEmergency emergency;
    private final Enterprises firms;
    private final EnterpriseLots lots;
    private final Transit transit;

    BulletinMenu(TownyEconomyLaw plugin, Integrations api, Government government, Civics civics,
                 GameEmergency emergency, Enterprises firms, EnterpriseLots lots, Transit transit) {
        this.plugin = plugin;
        this.api = api;
        this.government = government;
        this.civics = civics;
        this.emergency = emergency;
        this.firms = firms;
        this.lots = lots;
        this.transit = transit;
    }

    void open(Player player) {
        Integrations.Town town = api.town(player.getUniqueId());
        require(town != null, "掲示板を見るには Towny の町に所属してください。");
        View view = new View(player.getUniqueId(), town);
        render(player, view, town);
        player.openInventory(view.inventory);
    }

    private void render(Player player, View view, Integrations.Town town) {
        Integrations.Nation nation = town.nation();
        List<Row> rows = switch (view.tab) {
            case EMERGENCY -> emergencies(town, view.national);
            case ELECTIONS -> elections(player, nation);
            case LAWS -> laws(player, view.national);
            case TRANSPORT -> stations(town, view.national);
        };
        view.inventory.clear();
        view.actions.clear();
        for (Tab tab : Tab.values()) {
            put(view, tab.slot, tab.icon, tab.title,
                tab == view.tab ? List.of("表示中") : List.of(),
                () -> {
                    view.tab = tab;
                    view.page = 0;
                });
        }
        put(view, 8, Material.WRITABLE_BOOK, "住民請願", List.of("請願の閲覧と署名"),
            () -> openRelated(player, view, "tel petition GUI " + (view.national ? "nation" : "town")));
        put(view, 1, Material.EMERALD, "季節市", List.of("開催中の市と特産品"),
            () -> openRelated(player, view, "tel seasonal"));
        put(view, 3, Material.FOX_SPAWN_EGG, "迷子のキツネ", List.of("捜索・保護の掲示を表示"),
            () -> openRelated(player, view, "tel fox lost_list"));
        put(view, 5, Material.BOOK, "観光スタンプラリー", List.of("コース一覧とスタンプ帳"),
            () -> openRelated(player, view, "tel stamp"));
        put(view, 7, Material.CLOCK, "駅の発車案内", List.of("時刻表と運行情報"),
            () -> openRelated(player, view, "tel departures"));
        int pageCount = Math.max(1, (rows.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        view.page = Math.min(view.page, pageCount - 1);
        int first = view.page * PAGE_SIZE;
        for (int slot = 9, index = first; slot < 45 && index < rows.size(); slot++, index++) {
            Row row = rows.get(index);
            Runnable action = row.command() == null ? null : () -> openRelated(player, view, row.command());
            put(view, slot, row.icon(), row.title(), row.details(), action);
        }
        if (rows.isEmpty()) put(view, 22, Material.BARRIER, "掲示情報はありません", List.of(), null);
        if (view.page > 0) put(view, 45, Material.ARROW, "前のページ", List.of(), () -> view.page--);
        if (view.page + 1 < pageCount) put(view, 53, Material.ARROW, "次のページ", List.of(), () -> view.page++);
        put(view, 47, Material.BOOK, (view.national ? "国 " + nation.name() : "町 " + town.name()),
            List.of("ページ " + (view.page + 1) + " / " + pageCount), null);
        if (nation != null) {
            put(view, 49, Material.COMPASS, view.national ? "町の掲示板へ" : "国の掲示板へ", List.of(), () -> {
                view.national = !view.national;
                view.page = 0;
            });
        }
        put(view, 51, Material.CLOCK, "更新", List.of(), () -> {});
    }

    private List<Row> emergencies(Integrations.Town town, boolean national) {
        List<Row> rows = new ArrayList<>();
        if (!national) rows.add(notice(false, town.id(), town.name()));
        if (town.nation() != null) rows.add(notice(true, town.nation().id(), town.nation().name()));
        return rows;
    }

    private Row notice(boolean national, UUID id, String name) {
        GameEmergency.Notice notice = emergency.notice(national, id);
        List<String> details = new ArrayList<>();
        details.add(notice.type() == null ? "発令中の緊急事態なし" : notice.type());
        details.add(notice.locked() ? "ロックダウン中" : "ロックダウンなし");
        if (notice.announcement() != null) details.add(notice.announcement());
        return new Row(notice.type() != null || notice.locked() ? Material.BELL : Material.GREEN_BANNER,
            (national ? "国 " : "町 ") + name, details, null);
    }

    private List<Row> elections(Player player, Integrations.Nation nation) {
        if (nation == null) return List.of();
        return civics.ballots(player, nation.id()).stream().map(ballot -> new Row(ballot.open() ? Material.PAPER : Material.BOOK,
            ballot.type(), List.of(ballot.content(), ballot.status(), "クリックで選挙一覧を開く"), "election GUI")).toList();
    }

    private List<Row> laws(Player player, boolean national) {
        List<Row> rows = new ArrayList<>();
        for (Civics.LawChange change : civics.lawChanges(player, national)) {
            String action = switch (change.action()) {
                case "add" -> "制定";
                case "edit" -> "改正";
                case "remove" -> "廃止";
                default -> "変更";
            };
            rows.add(new Row(Material.WRITTEN_BOOK, change.type().label + " " + action,
                List.of(change.title(), DATE.format(Instant.ofEpochMilli(change.changedAt()))), null));
        }
        if (national) {
            documents(rows, player, Civics.Document.CONSTITUTION, "tel constitution GUI");
            documents(rows, player, Civics.Document.LAW, "tel law GUI");
        } else {
            documents(rows, player, Civics.Document.REGULATION, "tel regulations GUI");
        }
        return rows;
    }

    private void documents(List<Row> rows, Player player, Civics.Document type, String command) {
        for (Civics.Entry entry : civics.documents(player, type)) {
            rows.add(new Row(Material.BOOK, entry.title(), List.of("現行の" + type.label, "クリックで法令一覧を開く"), command));
        }
    }

    private List<Row> stations(Integrations.Town home, boolean national) {
        Map<UUID, Integrations.Town> towns = new HashMap<>();
        towns.put(home.id(), home);
        Map<StationKey, Row> rows = new LinkedHashMap<>();
        Map<String, List<Transit.Route>> routes = new HashMap<>();
        for (EnterpriseLots.StationPlot station : lots.liveStations()) {
            if (!national && !home.id().equals(station.town())) continue;
            Integrations.Town town = towns.computeIfAbsent(station.town(), api::townById);
            if (town == null || (national && (town.nation() == null || !home.nation().id().equals(town.nation().id())))) continue;
            EnterpriseLots.Claim claim = station.claim();
            station(rows, routes, town, claim.firm(), claim.lot().station(), false);
            for (String share : claim.lot().shares()) {
                Enterprises.Firm operator = firms.get(share);
                if (operator != null) station(rows, routes, town, operator, claim.lot().station(), true);
            }
        }
        return rows.values().stream().sorted(Comparator.comparing(Row::title)
            .thenComparing(row -> row.details().getFirst())).toList();
    }

    private void station(Map<StationKey, Row> rows, Map<String, List<Transit.Route>> routes, Integrations.Town town,
                         Enterprises.Firm operator, String name, boolean shared) {
        StationKey key = new StationKey(town.id(), operator.id(), name.toLowerCase(Locale.ROOT));
        if (rows.containsKey(key)) return;
        List<String> stopping = routes.computeIfAbsent(operator.id(), ignored -> transit.routes(operator)).stream()
            .filter(route -> route.stops().stream().anyMatch(name::equalsIgnoreCase))
            .map(Transit.Route::name).sorted().toList();
        if (shared && stopping.isEmpty()) return;
        List<String> details = new ArrayList<>();
        details.add(town.name() + " / " + operator.name() + " [" + operator.code() + "]");
        if (!stopping.isEmpty()) {
            details.add("路線 " + String.join("、", stopping));
            details.add("クリックで路線図を開く");
        }
        rows.put(key, new Row(Material.RAIL, name, details, stopping.isEmpty() ? null : "tel train_route " + operator.code()));
    }

    private void put(View view, int slot, Material material, String title, List<String> details, Runnable action) {
        ItemStack icon = new ItemStack(material);
        var meta = icon.getItemMeta();
        meta.displayName(line(title));
        var lore = new ArrayList<Component>();
        for (String paragraph : details) {
            int[] points = paragraph.codePoints().toArray();
            for (int start = 0; start < points.length; start += 30) {
                lore.add(line(new String(points, start, Math.min(30, points.length - start))));
            }
        }
        meta.lore(lore);
        icon.setItemMeta(meta);
        view.inventory.setItem(slot, icon);
        if (action != null) view.actions.put(slot, action);
    }

    private Component line(String text) {
        return Component.text(text).decoration(TextDecoration.ITALIC, false);
    }

    private Integrations.Town currentTown(Player player, View view) {
        Integrations.Town town = api.town(player.getUniqueId());
        require(town != null && view.town.equals(town.id()) && Objects.equals(view.nation, nationId(town)),
            "所属先が変わりました。掲示板を開き直してください。");
        return town;
    }

    private void openRelated(Player player, View view, String command) {
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!player.isOnline() || player.getOpenInventory().getTopInventory() != view.inventory || !usable(player)) return;
            plugin.run(player, () -> {
                currentTown(player, view);
                player.performCommand("townyeconomylaw:" + command);
            });
        });
    }

    private boolean usable(Player player) {
        return !government.jailed(player) && player.hasPermission("townyeconomylaw.use");
    }

    private static UUID nationId(Integrations.Town town) {
        return town.nation() == null ? null : town.nation().id();
    }

    @EventHandler
    public void click(InventoryClickEvent event) {
        Inventory top = event.getView().getTopInventory();
        if (top == null || !(top.getHolder() instanceof View view)) return;
        boolean cancelled = event.isCancelled();
        event.setCancelled(true);
        if (cancelled || event.getClick() != ClickType.LEFT || !(event.getWhoClicked() instanceof Player player)
            || !view.owner.equals(player.getUniqueId()) || !usable(player)) return;
        Runnable action = view.actions.get(event.getRawSlot());
        if (action != null) plugin.run(player, () -> {
            Integrations.Town town = currentTown(player, view);
            action.run();
            render(player, view, town);
        });
    }

    @EventHandler
    public void drag(InventoryDragEvent event) {
        Inventory top = event.getView().getTopInventory();
        if (top != null && top.getHolder() instanceof View) event.setCancelled(true);
    }

    private static final class View implements InventoryHolder {
        private final Inventory inventory;
        private final UUID owner;
        private final UUID town;
        private final UUID nation;
        private final Map<Integer, Runnable> actions = new HashMap<>();
        private Tab tab = Tab.EMERGENCY;
        private boolean national;
        private int page;

        private View(UUID owner, Integrations.Town town) {
            this.owner = owner;
            this.town = town.id();
            nation = nationId(town);
            inventory = Bukkit.createInventory(this, 54, Component.text("国・町の掲示板"));
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }
}
