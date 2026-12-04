package dev.townyeconomylaw;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

import static dev.townyeconomylaw.State.require;

final class StampRallyMenu implements Listener {
    private static final int PAGE_SIZE = 45;
    private final TownyEconomyLaw plugin;
    private final StampRally rallies;
    private final Government government;

    StampRallyMenu(TownyEconomyLaw plugin, StampRally rallies, Government government) {
        this.plugin = plugin;
        this.rallies = rallies;
        this.government = government;
    }

    void command(Player player, String[] input) {
        List<String> args = Input.arguments(input);
        if (args.size() == 1 || (args.size() == 2 && args.get(1).equalsIgnoreCase("gui"))) {
            open(player, null);
            return;
        }
        switch (args.get(1).toLowerCase(Locale.ROOT)) {
            case "show" -> open(player, id(args));
            case "create" -> {
                require(args.size() >= 3, "使い方 /tel stamp create <コース名>");
                rallies.create(player, String.join(" ", args.subList(2, args.size())));
            }
            case "add" -> {
                require(args.size() == 3 || args.size() == 4, "使い方 /tel stamp add <ID> [station|port|religious]");
                rallies.add(player, args.get(2), args.size() == 4 ? StampRally.Kind.parse(args.get(3)) : null);
            }
            case "publish" -> rallies.publish(player, id(args));
            case "archive" -> rallies.archive(player, id(args));
            case "join" -> rallies.join(player, id(args));
            case "collect" -> rallies.collect(player, id(args));
            case "reward" -> rallies.reward(player, id(args));
            default -> throw new State.Rejected("使い方 /tel stamp [GUI|show|create|add|publish|archive|join|collect|reward]");
        }
    }

    private String id(List<String> args) {
        require(args.size() == 3, "コース ID を1件指定してください。");
        return args.get(2);
    }

    private void open(Player player, String course) {
        View view = new View(player.getUniqueId(), course);
        render(player, view);
        player.openInventory(view.inventory);
    }

    private void render(Player player, View view) {
        view.inventory.clear();
        view.actions.clear();
        if (view.course == null) list(player, view);
        else details(player, view, rallies.course(player, view.course));
    }

    private void list(Player player, View view) {
        List<StampRally.Course> courses = rallies.catalog(player);
        int first = page(view, courses.size());
        for (int index = first, slot = 0; index < courses.size() && slot < PAGE_SIZE; index++, slot++) {
            StampRally.Course course = courses.get(index);
            StampRally.Progress progress = rallies.progress(player, course);
            String state = course.archived() ? "開催終了" : course.published() ? "開催中" : "公開前";
            put(view, slot, Material.MAP, course.name(), List.of(rallies.townName(course) + " / " + course.id(),
                state + " / " + progress.visited().size() + "／" + course.points().size()), () -> {
                    view.listPage = view.page;
                    view.course = course.id();
                    view.page = 0;
                });
        }
        if (courses.isEmpty()) put(view, 22, Material.MAP, "閲覧できるコースはありません", List.of(), null);
        put(view, 49, Material.COMPASS, "鉄道の乗換案内", List.of(), () -> route(player, view));
    }

    private void details(Player player, View view, StampRally.Course course) {
        StampRally.Progress progress = rallies.progress(player, course);
        List<StampRally.Point> points = course.points();
        int first = page(view, points.size());
        for (int index = first, slot = 0; index < points.size() && slot < PAGE_SIZE; index++, slot++) {
            StampRally.Point point = points.get(index);
            boolean done = progress.visited().contains(point.number());
            put(view, slot, done ? Material.LIME_DYE : point.kind().icon, point.name(),
                List.of("第" + point.number() + "地点 / " + point.kind().label, point.coordinates(), done ? "取得済み" : "未取得"), null);
        }
        if (points.isEmpty()) put(view, 22, Material.PAPER, "コースの地点が登録されていません", List.of(), null);
        put(view, 46, Material.BOOK, course.name(), List.of(rallies.townName(course) + " / " + course.id(),
            "収集 " + progress.visited().size() + "／" + points.size()), null);
        if (course.published() && !course.archived()) {
            if (progress.joined()) {
                put(view, 47, Material.INK_SAC, "現在地でスタンプを押す", List.of("登録先の施設プロットで操作"),
                    () -> rallies.collect(player, course.id()));
            } else {
                put(view, 47, Material.WRITABLE_BOOK, "コースに参加する", List.of("スタンプ台帳を受け取る"),
                    () -> rallies.join(player, course.id()));
            }
        }
        put(view, 49, Material.OAK_DOOR, "コース一覧に戻る", List.of(), () -> {
            view.course = null;
            view.page = view.listPage;
        });
        if (progress.completed(course)) {
            put(view, 50, Material.PAPER, progress.rewarded() ? "記念乗車券を受取済み" : "記念乗車券を受け取る", List.of(),
                progress.rewarded() ? null : () -> rallies.reward(player, course.id()));
        }
        put(view, 51, Material.COMPASS, "鉄道の乗換案内", List.of(), () -> route(player, view));
    }

    private int page(View view, int rows) {
        int last = Math.max(0, (rows - 1) / PAGE_SIZE);
        view.page = Math.min(view.page, last);
        if (view.page > 0) put(view, 45, Material.ARROW, "前のページ", List.of(), () -> view.page--);
        if (view.page < last) put(view, 53, Material.ARROW, "次のページ", List.of(), () -> view.page++);
        return view.page * PAGE_SIZE;
    }

    private void put(View view, int slot, Material material, String name, List<String> lore, Runnable action) {
        ItemStack item = new ItemStack(material);
        var meta = item.getItemMeta();
        meta.displayName(line(name));
        meta.lore(lore.stream().map(this::line).toList());
        item.setItemMeta(meta);
        view.inventory.setItem(slot, item);
        if (action != null) view.actions.put(slot, action);
    }

    private Component line(String text) {
        return Component.text(text).decoration(TextDecoration.ITALIC, false);
    }

    private void route(Player player, View view) {
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (usable(player) && player.getOpenInventory().getTopInventory() == view.inventory) {
                player.performCommand("townyeconomylaw:tel train_planner");
            }
        });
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
            action.run();
            render(player, view);
        });
    }

    @EventHandler
    public void drag(InventoryDragEvent event) {
        Inventory top = event.getView().getTopInventory();
        if (top != null && top.getHolder() instanceof View) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void pass(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_AIR || event.getHand() != EquipmentSlot.HAND) return;
        Player player = event.getPlayer();
        if (!usable(player)) return;
        String course = rallies.passCourse(player, event.getItem());
        if (course == null) return;
        event.setCancelled(true);
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (usable(player) && course.equals(rallies.passCourse(player, player.getInventory().getItemInMainHand()))) {
                plugin.run(player, () -> open(player, course));
            }
        });
    }

    private boolean usable(Player player) {
        return player.isOnline() && !government.jailed(player) && player.hasPermission("townyeconomylaw.use");
    }

    private static final class View implements InventoryHolder {
        private final UUID owner;
        private final Inventory inventory;
        private final Map<Integer, Runnable> actions = new HashMap<>();
        private String course;
        private int page;
        private int listPage;

        View(UUID owner, String course) {
            this.owner = owner;
            this.course = course;
            this.inventory = Bukkit.createInventory(this, 54, Component.text("観光・スタンプラリー"));
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }
}
