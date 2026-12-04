package dev.townyeconomylaw;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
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

final class PetitionMenu implements Listener {
    private static final int PAGE_SIZE = 45;
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm 'JST'", Locale.ROOT)
        .withZone(ZoneId.of("Asia/Tokyo"));

    private final TownyEconomyLaw plugin;
    private final Petitions petitions;
    private final Government government;

    PetitionMenu(TownyEconomyLaw plugin, Petitions petitions, Government government) {
        this.plugin = plugin;
        this.petitions = petitions;
        this.government = government;
    }

    void open(Player player) {
        open(player, Petitions.Scope.TOWN);
    }

    void open(Player player, Petitions.Scope scope) {
        View view = new View(player.getUniqueId(), petitions.jurisdiction(player, scope));
        render(player, view);
        player.openInventory(view.inventory);
    }

    private void render(Player player, View view) {
        Petitions.Jurisdiction area = currentArea(player, view);
        view.inventory.clear();
        view.actions.clear();
        if (view.selected == null) {
            renderList(player, view, area);
        } else {
            renderEntry(player, view, area, petitions.view(player, area.scope(), view.selected));
        }
        put(view, 52, Material.CLOCK, "更新", List.of(), () -> {});
    }

    private void renderList(Player player, View view, Petitions.Jurisdiction area) {
        List<Petitions.Entry> entries = petitions.entries(player, area.scope());
        int pageCount = Math.max(1, (entries.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        view.page = Math.min(view.page, pageCount - 1);
        int first = view.page * PAGE_SIZE;
        for (int slot = 0, index = first; slot < PAGE_SIZE && index < entries.size(); slot++, index++) {
            Petitions.Entry entry = entries.get(index);
            put(view, slot, icon(entry.status()), entry.title(), summary(entry), () -> view.selected = entry.id());
        }
        if (entries.isEmpty()) put(view, 22, Material.PAPER, "請願はありません", List.of(), null);
        if (view.page > 0) put(view, 45, Material.ARROW, "前のページ", List.of(), () -> view.page--);
        if (view.page + 1 < pageCount) put(view, 53, Material.ARROW, "次のページ", List.of(), () -> view.page++);
        put(view, 47, Material.BOOK, area.scope().label + " " + area.name(),
            List.of("ページ " + (view.page + 1) + " / " + pageCount), null);
        Petitions.Scope other = area.scope() == Petitions.Scope.TOWN ? Petitions.Scope.NATION : Petitions.Scope.TOWN;
        if (canOpen(player, other)) {
            put(view, 49, Material.COMPASS, other.label + "の請願へ", List.of(), () -> {
                view.area = petitions.jurisdiction(player, other);
                view.page = 0;
            });
        }
        boolean hasDraft = entries.stream().anyMatch(entry -> entry.status() == Petitions.Status.DRAFT);
        draftButton(player, view, area.scope(), 51, hasDraft);
    }

    private void renderEntry(Player player, View view, Petitions.Jurisdiction area, Petitions.Entry entry) {
        List<String> overview = new ArrayList<>(summary(entry));
        overview.add("ID " + entry.id());
        overview.add("更新 " + DATE.format(Instant.ofEpochMilli(entry.changedAt())));
        put(view, 4, icon(entry.status()), entry.title(), overview, null);
        put(view, 13, Material.BOOK, "請願の本文", List.of(entry.body()), null);
        if (entry.status() == Petitions.Status.ACCEPTED || entry.status() == Petitions.Status.REJECTED) {
            put(view, 22, Material.WRITTEN_BOOK, "審査結果", List.of(entry.status().label, "担当 " + entry.reviewer(), entry.reason()), null);
        }
        switch (entry.status()) {
            case DRAFT -> {
                draftButton(player, view, area.scope(), 38, true);
                put(view, 40, Material.LIME_DYE, "提出する", List.of("所属する" + area.scope().label + "に公開します"),
                    () -> petitions.submit(player, area.scope(), entry.id()));
            }
            case OPEN -> {
                if (!entry.signed()) {
                    put(view, 40, Material.FEATHER, "署名する", List.of("この請願を支持します"),
                        () -> petitions.sign(player, area.scope(), entry.id()));
                }
            }
            case REVIEW -> {
                if (area.reviewAllowed()) {
                    String prefix = "/tel petition decide " + area.scope().key() + " " + entry.id() + " ";
                    put(view, 38, Material.LIME_DYE, "採択を記録", List.of("採択理由を入力"),
                        () -> suggest(player, view, "採択理由を入力する", prefix + "accept "));
                    put(view, 42, Material.RED_DYE, "却下を記録", List.of("却下理由を入力"),
                        () -> suggest(player, view, "却下理由を入力する", prefix + "reject "));
                }
            }
            case ACCEPTED, REJECTED -> { }
        }
        put(view, 49, Material.OAK_DOOR, "一覧に戻る", List.of(), () -> view.selected = null);
    }

    private void draftButton(Player player, View view, Petitions.Scope scope, int slot, boolean exists) {
        String title = exists ? "下書きを編集" : "下書きを作る";
        put(view, slot, Material.WRITABLE_BOOK, title, List.of("題名と本文を入力", "空白を含む項目は二重引用符で囲みます"),
            () -> suggest(player, view, "題名と本文を入力する", "/tel petition draft " + scope.key() + " "));
    }

    private List<String> summary(Petitions.Entry entry) {
        List<String> lines = new ArrayList<>();
        lines.add(entry.status().label);
        lines.add("提出者 " + entry.authorName());
        if (entry.status() != Petitions.Status.DRAFT) {
            lines.add("署名 " + entry.signatures() + " / " + entry.threshold());
            if (entry.signed()) lines.add("署名済み");
        }
        return lines;
    }

    private Material icon(Petitions.Status status) {
        return switch (status) {
            case DRAFT -> Material.WRITABLE_BOOK;
            case OPEN -> Material.PAPER;
            case REVIEW -> Material.CLOCK;
            case ACCEPTED -> Material.LIME_DYE;
            case REJECTED -> Material.RED_DYE;
        };
    }

    private boolean canOpen(Player player, Petitions.Scope scope) {
        try {
            petitions.jurisdiction(player, scope);
            return true;
        } catch (State.Rejected unavailable) {
            return false;
        }
    }

    private Petitions.Jurisdiction currentArea(Player player, View view) {
        Petitions.Jurisdiction current = petitions.jurisdiction(player, view.area.scope());
        require(view.area.id().equals(current.id()), "所属先が変更されました。請願一覧を開き直してください。");
        return current;
    }

    private void suggest(Player player, View view, String label, String command) {
        Petitions.Jurisdiction selectedArea = view.area;
        Bukkit.getScheduler().runTask(plugin, () -> plugin.run(player, () -> {
            if (!player.isOnline() || !canUse(player, view) || !selectedArea.equals(view.area)
                || player.getOpenInventory().getTopInventory() != view.inventory) return;
            currentArea(player, view);
            player.closeInventory();
            player.sendMessage(line(label + "  ▶").color(NamedTextColor.AQUA).clickEvent(ClickEvent.suggestCommand(command)));
        }));
    }

    private boolean canUse(Player player, View view) {
        return view.owner.equals(player.getUniqueId()) && !government.jailed(player) && player.hasPermission("townyeconomylaw.use");
    }

    private void put(View view, int slot, Material material, String title, List<String> details, Runnable action) {
        ItemStack item = new ItemStack(material);
        var meta = item.getItemMeta();
        meta.displayName(line(title));
        List<Component> lore = new ArrayList<>();
        for (String paragraph : details) {
            int[] points = paragraph.codePoints().toArray();
            for (int start = 0; start < points.length; start += 30) {
                lore.add(line(new String(points, start, Math.min(30, points.length - start))));
            }
        }
        meta.lore(lore);
        item.setItemMeta(meta);
        view.inventory.setItem(slot, item);
        if (action != null) view.actions.put(slot, action);
    }

    private Component line(String text) {
        return Component.text(text).decoration(TextDecoration.ITALIC, false);
    }

    @EventHandler
    public void click(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof View view)) return;
        boolean cancelled = event.isCancelled();
        event.setCancelled(true);
        if (cancelled || event.getClick() != ClickType.LEFT || !(event.getWhoClicked() instanceof Player player) || !canUse(player, view)) return;
        Runnable action = view.actions.get(event.getRawSlot());
        if (action != null) plugin.run(player, () -> {
            currentArea(player, view);
            action.run();
            render(player, view);
        });
    }

    @EventHandler
    public void drag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof View) event.setCancelled(true);
    }

    private static final class View implements InventoryHolder {
        private final UUID owner;
        private final Inventory inventory;
        private final Map<Integer, Runnable> actions = new HashMap<>();
        private Petitions.Jurisdiction area;
        private String selected;
        private int page;

        private View(UUID owner, Petitions.Jurisdiction area) {
            this.owner = owner;
            this.area = area;
            this.inventory = Bukkit.createInventory(this, 54, Component.text("住民請願"));
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }
}
