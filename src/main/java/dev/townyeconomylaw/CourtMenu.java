package dev.townyeconomylaw;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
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

final class CourtMenu implements Listener {
    private enum Screen { CASES, CITIZENS, CASE, LAWS, VERDICTS, HISTORY, CONFIRM }

    private record Confirmation(Screen previous, String title, List<String> details, Runnable apply) {}
    private record Sentence(CourtCases.Verdict verdict, long fine, int minutes) {}

    private static final int PAGE_SIZE = 45;
    private static final DateTimeFormatter AUDIT_TIME = DateTimeFormatter.ofPattern("uuuu/MM/dd HH:mm:ss 'JST'")
        .withZone(ZoneId.of("Asia/Tokyo"));
    private static final List<Sentence> SENTENCES = List.of(
        new Sentence(CourtCases.Verdict.ACQUIT, 0, 0),
        new Sentence(CourtCases.Verdict.FINE, 10_000, 0),
        new Sentence(CourtCases.Verdict.FINE, 100_000, 0),
        new Sentence(CourtCases.Verdict.JAIL, 0, 5),
        new Sentence(CourtCases.Verdict.JAIL, 0, 15),
        new Sentence(CourtCases.Verdict.BOTH, 10_000, 5));

    private final TownyEconomyLaw plugin;
    private final CourtCases cases;
    private final Government government;

    CourtMenu(TownyEconomyLaw plugin, CourtCases cases, Government government) {
        this.plugin = plugin;
        this.cases = cases;
        this.government = government;
    }

    void open(Player player) {
        View view = new View(cases.nation(player), player.getUniqueId());
        render(player, view);
        player.openInventory(view.inventory);
    }

    private void render(Player player, View view) {
        view.inventory.clear();
        view.actions.clear();
        switch (view.screen) {
            case CASES -> caseList(player, view);
            case CITIZENS -> citizens(player, view);
            case CASE -> details(player, view, cases.view(player, view.selected));
            case LAWS -> laws(player, view, cases.view(player, view.selected));
            case VERDICTS -> verdicts(player, view, cases.view(player, view.selected));
            case HISTORY -> history(view, cases.view(player, view.selected));
            case CONFIRM -> confirmation(view, cases.view(player, view.selected));
        }
    }

    private void caseList(Player player, View view) {
        List<CourtCases.Case> entries = cases.cases(player);
        for (int index = start(view, entries.size()), slot = 0; index < entries.size() && slot < PAGE_SIZE; index++, slot++) {
            CourtCases.Case entry = entries.get(index);
            put(view, slot, Material.WRITTEN_BOOK, entry.title(),
                List.of("当事者 " + entry.defendantName(), entry.stage().label, "事件 ID " + entry.id()), () -> {
                    view.listPage = view.page;
                    view.selected = entry.id();
                    go(view, Screen.CASE);
                });
        }
        if (entries.isEmpty()) put(view, 22, Material.PAPER, "閲覧できる事件はありません", List.of(), null);
        if (cases.hasRole(player, Government.Role.POLICEMAN)) {
            put(view, 49, Material.WRITABLE_BOOK, "事件を登録", List.of("自国の住民を選択"), () -> {
                view.listPage = view.page;
                go(view, Screen.CITIZENS);
            });
        }
        pages(view, entries.size());
    }

    private void citizens(Player player, View view) {
        if (!cases.hasRole(player, Government.Role.POLICEMAN)) {
            go(view, Screen.CASES);
            caseList(player, view);
            return;
        }
        List<OfflinePlayer> candidates = cases.candidates(player);
        for (int index = start(view, candidates.size()), slot = 0; index < candidates.size() && slot < PAGE_SIZE; index++, slot++) {
            OfflinePlayer candidate = candidates.get(index);
            String name = candidate.getName() == null ? candidate.getUniqueId().toString() : candidate.getName();
            put(view, slot, Material.NAME_TAG, name, List.of("クリックして事件を登録"), () -> {
                view.selected = cases.create(player, candidate, "").id();
                go(view, Screen.CASE);
            });
        }
        if (candidates.isEmpty()) put(view, 22, Material.BARRIER, "登録対象の住民はいません", List.of(), null);
        put(view, 47, Material.BOOK, "件名を付ける", List.of("/tel court create <MCID> <件名>"), null);
        backToList(view);
        pages(view, candidates.size());
    }

    private void details(Player player, View view, CourtCases.Case entry) {
        put(view, 4, Material.WRITTEN_BOOK, entry.title(), List.of("事件 ID " + entry.id(),
            "当事者 " + entry.defendantName(), entry.stage().label), null);
        if (entry.law() != null) {
            put(view, 20, Material.BOOK, "適用法「" + entry.law().title() + "」", lawDetails(entry.law()), null);
        }
        if (entry.verdict() != null) {
            List<String> result = new ArrayList<>(sanctions(entry.verdict(), entry.fine(), entry.minutes()));
            if (entry.reason() != null && !entry.reason().isBlank()) result.add("理由 " + entry.reason());
            put(view, 22, Material.PAPER, "判決", result, null);
        }
        put(view, 24, Material.CLOCK, "手続きの履歴", List.of(), () -> go(view, Screen.HISTORY));
        backToList(view);
        if (player.getUniqueId().equals(entry.defendant())) return;
        switch (entry.stage()) {
            case REGISTERED -> {
                if (cases.hasRole(player, Government.Role.PROSECUTOR)) {
                    put(view, 51, Material.BOOK, "起訴する", List.of("適用する法律を選択"), () -> go(view, Screen.LAWS));
                }
            }
            case CHARGED -> {
                if (cases.hasRole(player, Government.Role.JUDGE)) {
                    put(view, 51, Material.WRITABLE_BOOK, "判決を記録", List.of(), () -> go(view, Screen.VERDICTS));
                }
            }
            case SENTENCED -> {
                if (cases.hasRole(player, Government.Role.JUDGE)) {
                    put(view, 51, Material.IRON_BARS, "執行する", List.of(), () -> confirm(view, "判決を執行する",
                        sanctions(entry.verdict(), entry.fine(), entry.minutes()), () -> cases.execute(player, entry.id())));
                }
            }
            case ACQUITTED, EXECUTED -> { }
        }
    }

    private void laws(Player player, View view, CourtCases.Case entry) {
        if (entry.stage() != CourtCases.Stage.REGISTERED || !cases.hasRole(player, Government.Role.PROSECUTOR)) {
            go(view, Screen.CASE);
            details(player, view, entry);
            return;
        }
        List<Civics.Entry> available = cases.laws(player);
        for (int index = start(view, available.size()), slot = 0; index < available.size() && slot < PAGE_SIZE; index++, slot++) {
            Civics.Entry law = available.get(index);
            put(view, slot, Material.BOOK, law.title(), lawDetails(law), () -> confirm(view, "この法律で起訴する",
                List.of(law.title()), () -> cases.charge(player, entry.id(), law)));
        }
        if (available.isEmpty()) put(view, 22, Material.BARRIER, "起訴に使える法律はありません", List.of(), null);
        backToCase(view);
        pages(view, available.size());
    }

    private void verdicts(Player player, View view, CourtCases.Case entry) {
        if (entry.stage() != CourtCases.Stage.CHARGED || !cases.hasRole(player, Government.Role.JUDGE)) {
            go(view, Screen.CASE);
            details(player, view, entry);
            return;
        }
        for (int slot = 0; slot < SENTENCES.size(); slot++) {
            Sentence preset = SENTENCES.get(slot);
            List<String> options = sanctions(preset.verdict, preset.fine, preset.minutes);
            put(view, slot, Material.PAPER, String.join(" / ", options), List.of(), () -> confirm(view, "判決を記録する",
                options, () -> cases.judge(player, entry.id(), preset.verdict, preset.fine, preset.minutes, "")));
        }
        put(view, 47, Material.BOOK, "金額・時間・理由を指定する", List.of("/tel help court"), null);
        backToCase(view);
    }

    private void history(View view, CourtCases.Case entry) {
        List<CourtCases.Audit> records = entry.history();
        for (int index = start(view, records.size()), slot = 0; index < records.size() && slot < PAGE_SIZE; index++, slot++) {
            CourtCases.Audit audit = records.get(index);
            put(view, slot, Material.PAPER, audit.action(),
                List.of("担当 " + audit.actor(), AUDIT_TIME.format(Instant.ofEpochMilli(audit.at()))), null);
        }
        backToCase(view);
        pages(view, records.size());
    }

    private void confirm(View view, String title, List<String> details, Runnable apply) {
        view.pending = new Confirmation(view.screen, title, details, apply);
        go(view, Screen.CONFIRM);
    }

    private void confirmation(View view, CourtCases.Case entry) {
        Confirmation pending = view.pending;
        List<String> description = new ArrayList<>();
        description.add(entry.title());
        description.addAll(pending.details());
        put(view, 22, Material.WRITTEN_BOOK, pending.title(), description, null);
        put(view, 49, Material.OAK_DOOR, "戻る", List.of(), () -> {
            view.pending = null;
            go(view, pending.previous());
        });
        put(view, 51, Material.LIME_DYE, "確定する", List.of(), () -> {
            pending.apply().run();
            view.pending = null;
            go(view, Screen.CASE);
        });
    }

    private List<String> lawDetails(Civics.Entry law) {
        List<String> lore = new ArrayList<>();
        lore.add("法律 ID " + law.id());
        lore.add(law.body());
        if (!law.penalty().isEmpty()) lore.add("罰則 " + law.penalty());
        if (!law.note().isEmpty()) lore.add("追記 " + law.note());
        return lore;
    }

    private List<String> sanctions(CourtCases.Verdict verdict, long fine, int minutes) {
        if (verdict == CourtCases.Verdict.ACQUIT) return List.of(verdict.label);
        List<String> summary = new ArrayList<>();
        if (fine > 0) summary.add("罰金 " + Input.money(fine));
        if (minutes > 0) summary.add("収監 " + minutes + "分");
        return summary;
    }

    private void backToList(View view) {
        put(view, 49, Material.OAK_DOOR, "事件一覧に戻る", List.of(), () -> {
            view.selected = null;
            go(view, Screen.CASES);
            view.page = view.listPage;
        });
    }

    private void backToCase(View view) {
        put(view, 49, Material.OAK_DOOR, "事件に戻る", List.of(), () -> go(view, Screen.CASE));
    }

    private void go(View view, Screen screen) {
        view.screen = screen;
        view.page = 0;
    }

    private int start(View view, int size) {
        view.page = Math.min(view.page, Math.max(0, (size - 1) / PAGE_SIZE));
        return view.page * PAGE_SIZE;
    }

    private void pages(View view, int size) {
        if (view.page > 0) put(view, 45, Material.ARROW, "前のページ", List.of(), () -> view.page--);
        if ((view.page + 1) * PAGE_SIZE < size) put(view, 53, Material.ARROW, "次のページ", List.of(), () -> view.page++);
    }

    private void put(View view, int slot, Material icon, String title, List<String> description, Runnable action) {
        ItemStack item = new ItemStack(icon);
        var meta = item.getItemMeta();
        meta.displayName(line(title));
        List<Component> lore = new ArrayList<>();
        for (String paragraph : description) {
            int[] codePoints = paragraph.codePoints().toArray();
            for (int from = 0; from < codePoints.length; from += 30) {
                lore.add(line(new String(codePoints, from, Math.min(30, codePoints.length - from))));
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
        if (cancelled || event.getClick() != ClickType.LEFT || !(event.getWhoClicked() instanceof Player player)
            || !view.owner.equals(player.getUniqueId()) || government.jailed(player)
            || !player.hasPermission("townyeconomylaw.use")) return;
        Runnable action = view.actions.get(event.getRawSlot());
        if (action == null) return;
        plugin.run(player, () -> {
            require(view.nation.equals(cases.nation(player)), "所属国が変更されました。事件一覧を開き直してください。");
            action.run();
            render(player, view);
        });
    }

    @EventHandler
    public void drag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof View) event.setCancelled(true);
    }

    private static final class View implements InventoryHolder {
        private final UUID nation;
        private final UUID owner;
        private final Inventory inventory;
        private final Map<Integer, Runnable> actions = new HashMap<>();
        private Screen screen = Screen.CASES;
        private String selected;
        private Confirmation pending;
        private int page;
        private int listPage;

        private View(UUID nation, UUID owner) {
            this.nation = nation;
            this.owner = owner;
            this.inventory = Bukkit.createInventory(this, 54, Component.text("裁判・事件管理"));
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }
}
