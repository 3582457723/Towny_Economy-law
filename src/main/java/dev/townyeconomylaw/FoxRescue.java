package dev.townyeconomylaw;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Fox;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.persistence.PersistentDataType;

import static dev.townyeconomylaw.Input.MAX_CASH;
import static dev.townyeconomylaw.Input.money;
import static dev.townyeconomylaw.State.require;

final class FoxRescue implements Listener {
    private static final String PETS = "fox-rescue.pets";
    private static final String REPORTS = "fox-rescue.reports";
    private static final String CLAIMS = "fox-rescue.claims";
    private static final int PAGE_SIZE = 10;
    private static final int REACH = 6;
    private record Pet(UUID fox, UUID owner, String name) {}
    private record Report(Pet pet, String id, String ownerName, long reward, UUID finder, long issued) {}

    private final TownyEconomyLaw plugin;
    private final State state;
    private final Integrations api;
    private final Government government;
    private final GameFoxes foxes;
    private final NamespacedKey priorAi;
    private final NamespacedKey priorSit;

    FoxRescue(TownyEconomyLaw plugin, State state, Integrations api, Government government, GameFoxes foxes) {
        this.plugin = plugin;
        this.state = state;
        this.api = api;
        this.government = government;
        this.foxes = foxes;
        priorAi = new NamespacedKey(plugin, "rescue_prior_ai");
        priorSit = new NamespacedKey(plugin, "rescue_prior_sit");
        foxes.attachRescue(this);
    }

    void command(Player player, String[] input) {
        require(!government.jailed(player), "拘禁中はキツネを保護できません。");
        List<String> args = Input.arguments(input);
        require(args.size() >= 2, "使い方 /tel help fox");
        switch (args.get(1).toLowerCase(Locale.ROOT)) {
            case "lost" -> {
                require(args.size() == 3 || args.size() == 4, "使い方 /tel fox lost <名前またはID> [謝礼]");
                lost(player, args.get(2), args.size() == 4 ? Input.cents(args.get(3), 0, MAX_CASH) : 0);
            }
            case "found" -> found(player, target(player));
            case "recover" -> recover(player, target(player));
            case "lost_list" -> list(player, args.size() > 2 ? Input.number(args.get(2), 1, 100_000) : 1);
            case "lost_cancel" -> {
                require(args.size() == 3, "使い方 /tel fox lost_cancel <名前またはID>");
                cancel(player, args.get(2));
            }
            case "reward" -> claim(player, args.size() > 2 ? args.get(2) : null);
            default -> throw new State.Rejected("使い方 /tel help fox");
        }
    }

    void observe(Fox fox) {
        UUID owner = foxes.owner(fox);
        if (owner == null) return;
        if (held(fox)) hold(fox);
        else release(fox);
        if (fox.customName() == null) return;
        String name = PlainTextComponentSerializer.plainText().serialize(fox.customName());
        if (name.isBlank()) return;
        String path = pet(fox.getUniqueId());
        String actor = owner.toString();
        if (name.equals(state.data().getString(path + ".name")) && actor.equals(state.data().getString(path + ".owner"))) return;
        state.transaction(undo -> {
            state.data().set(path + ".owner", actor);
            state.data().set(path + ".name", name);
        });
    }

    void unload(Fox fox) {
        release(fox);
    }

    void releaseAll() {
        for (String id : state.keys(REPORTS)) {
            if (Bukkit.getEntity(UUID.fromString(id)) instanceof Fox fox) release(fox);
        }
    }

    boolean held(Fox fox) {
        UUID owner = foxes.owner(fox);
        String path = report(fox.getUniqueId());
        return owner != null && owner.toString().equals(state.data().getString(path + ".owner"))
            && state.data().contains(path + ".finder");
    }

    private void lost(Player player, String selector, long reward) {
        Pet pet = select(player, selector);
        String path = report(pet.fox());
        require(!state.data().contains(path), "このキツネには有効な捜索届があります。");
        String id = UUID.randomUUID().toString();
        state.transaction(undo -> {
            api.economy(undo, player.getUniqueId(), reward, false);
            state.data().set(path + ".id", id);
            state.data().set(path + ".owner", pet.owner().toString());
            state.data().set(path + ".owner-name", player.getName());
            state.data().set(path + ".name", pet.name());
            state.data().set(path + ".reward", reward);
            state.data().set(path + ".issued", System.currentTimeMillis());
        });
        player.sendMessage("「" + pet.name() + "」の捜索届を掲示しました。謝礼 " + money(reward));
    }

    void found(Player finder, Fox fox) {
        require(inReach(finder, fox), "保護するキツネから6ブロック以内で実行してください。");
        Report report = get(fox.getUniqueId());
        require(!finder.getUniqueId().equals(report.pet().owner()), "飼い主は /tel fox recover で回収してください。");
        require(report.pet().owner().equals(foxes.owner(fox)), "届出のキツネを確認できません。");
        require(report.finder() == null, "このキツネは保護済みです。");
        String path = report(fox.getUniqueId());
        Location location = fox.getLocation();
        state.transaction(undo -> {
            state.data().set(path + ".finder", finder.getUniqueId().toString());
            state.data().set(path + ".finder-name", finder.getName());
            state.data().set(path + ".found-world", location.getWorld().getName());
            state.data().set(path + ".found-x", location.getBlockX());
            state.data().set(path + ".found-y", location.getBlockY());
            state.data().set(path + ".found-z", location.getBlockZ());
        });
        hold(fox);
        finder.sendMessage("「" + report.pet().name() + "」を保護しました。飼い主に連絡しました。");
        Player owner = Bukkit.getPlayer(report.pet().owner());
        if (owner != null) notifyOwner(owner, get(fox.getUniqueId()));
    }

    void recover(Player player, Fox fox) {
        require(inReach(player, fox), "回収するキツネから6ブロック以内で実行してください。");
        Report report = get(fox.getUniqueId());
        require(player.getUniqueId().equals(report.pet().owner()) && player.getUniqueId().equals(foxes.owner(fox)),
            "このキツネを回収できるのは飼い主です。");
        UUID recipient = report.finder() == null ? player.getUniqueId() : report.finder();
        finish(report, recipient);
        release(fox);
        player.sendMessage("「" + report.pet().name() + "」を回収し、捜索届を終了しました。");
        Player receiver = Bukkit.getPlayer(recipient);
        if (receiver != null && report.reward() > 0) receiver.sendMessage("謝礼の受取が可能です。 /tel fox reward");
    }

    private void cancel(Player player, String name) {
        Pet pet = select(player, name);
        Report report = get(pet.fox());
        require(player.getUniqueId().equals(report.pet().owner()), "自分の捜索届を指定してください。");
        require(report.finder() == null, "保護済みの捜索届は現地でキツネを回収してください。");
        finish(report, report.pet().owner());
        player.sendMessage("捜索届を取り消しました。" + (report.reward() > 0 ? " 預けた謝礼は /tel fox reward で回収できます。" : ""));
    }

    private void finish(Report report, UUID recipient) {
        state.transaction(undo -> {
            if (report.reward() > 0) {
                String path = claimPath(recipient, report.id());
                state.data().set(path + ".amount", report.reward());
                state.data().set(path + ".name", report.pet().name());
            }
            state.data().set(report(report.pet().fox()), null);
        });
    }

    private void claim(Player player, String selector) {
        UUID actor = player.getUniqueId();
        var ids = state.keys(CLAIMS + "." + actor);
        if (selector == null && ids.size() > 1) {
            player.sendMessage("受け取る謝礼の ID を選んでください。 /tel fox reward <ID>");
            for (String id : ids.stream().sorted().limit(10).toList()) {
                String path = claimPath(actor, id);
                player.sendMessage(id + " / " + state.data().getString(path + ".name") + " / " + money(state.data().getLong(path + ".amount")));
            }
            return;
        }
        String id = selector == null ? ids.stream().findFirst().orElse(null) : selector;
        require(id != null && ids.contains(id), "受け取れる謝礼がありません。");
        String path = claimPath(actor, id);
        long amount = state.data().getLong(path + ".amount");
        state.transaction(undo -> {
            state.data().set(path, null);
            api.economy(undo, actor, amount, true);
        });
        player.sendMessage("謝礼を受け取りました。 " + money(amount));
    }

    private void list(Player player, int page) {
        List<Report> reports = state.keys(REPORTS).stream().map(UUID::fromString).map(this::get)
            .sorted(Comparator.comparingLong(Report::issued).reversed().thenComparing(Report::id)).toList();
        if (reports.isEmpty()) {
            player.sendMessage("掲示中の捜索届はありません。");
            return;
        }
        int first = (page - 1) * PAGE_SIZE;
        require(first < reports.size(), "そのページには捜索届がありません。");
        player.sendMessage("キツネの捜索掲示板 / " + page + "ページ");
        for (Report report : reports.subList(first, Math.min(first + PAGE_SIZE, reports.size()))) {
            player.sendMessage(report.pet().name() + " / 飼い主 " + report.ownerName() + " / "
                + (report.finder() == null ? "捜索中" : "保護済み") + " / 謝礼 " + money(report.reward()));
            if (report.finder() != null && player.getUniqueId().equals(report.pet().owner())) {
                showLocation(player, report);
            }
        }
    }

    @EventHandler
    public void login(PlayerJoinEvent event) {
        Player owner = event.getPlayer();
        state.keys(REPORTS).stream().map(UUID::fromString).map(this::get)
            .filter(report -> owner.getUniqueId().equals(report.pet().owner()) && report.finder() != null)
            .limit(10).forEach(report -> notifyOwner(owner, report));
        if (!state.keys(CLAIMS + "." + owner.getUniqueId()).isEmpty()) owner.sendMessage("保護に関する未受取の謝礼があります。 /tel fox reward");
    }

    private void notifyOwner(Player owner, Report report) {
        String path = report(report.pet().fox());
        owner.sendMessage("「" + report.pet().name() + "」を " + state.data().getString(path + ".finder-name") + " が保護しました。");
        showLocation(owner, report);
    }

    private void showLocation(Player owner, Report report) {
        String path = report(report.pet().fox());
        String coordinates;
        if (Bukkit.getEntity(report.pet().fox()) instanceof Fox fox && held(fox)) {
            Location current = fox.getLocation();
            coordinates = fox.getWorld().getName() + " / " + current.getBlockX() + ", " + current.getBlockY() + ", " + current.getBlockZ();
        } else {
            coordinates = state.data().getString(path + ".found-world") + " / " + state.data().getInt(path + ".found-x")
                + ", " + state.data().getInt(path + ".found-y") + ", " + state.data().getInt(path + ".found-z");
        }
        owner.sendMessage("保護地点 " + coordinates + "。 現地で /tel fox recover");
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void protect(EntityDamageEvent event) {
        if (event.getEntity() instanceof Fox fox && held(fox)) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void death(EntityDeathEvent event) {
        if (!(event.getEntity() instanceof Fox fox)) return;
        UUID id = fox.getUniqueId();
        if (state.data().contains(report(id))) {
            Report report = get(id);
            finish(report, report.pet().owner());
            Player owner = Bukkit.getPlayer(report.pet().owner());
            if (owner != null) owner.sendMessage("「" + report.pet().name() + "」の捜索届が終了しました。 掲載した謝礼は /tel fox reward で回収できます。");
        }
        if (state.data().contains(pet(id))) state.transaction(undo -> state.data().set(pet(id), null));
    }

    private void hold(Fox fox) {
        var tags = fox.getPersistentDataContainer();
        if (!tags.has(priorAi, PersistentDataType.BYTE)) {
            tags.set(priorAi, PersistentDataType.BYTE, (byte) (fox.hasAI() ? 1 : 0));
            tags.set(priorSit, PersistentDataType.BYTE, (byte) (fox.isSitting() ? 1 : 0));
        }
        fox.setTarget(null);
        fox.setSleeping(false);
        fox.setAI(false);
        fox.setSitting(true);
    }

    private void release(Fox fox) {
        var tags = fox.getPersistentDataContainer();
        Byte ai = tags.get(priorAi, PersistentDataType.BYTE);
        if (ai == null) return;
        fox.setAI(ai != 0);
        fox.setSitting(tags.getOrDefault(priorSit, PersistentDataType.BYTE, (byte) 0) != 0);
        tags.remove(priorAi);
        tags.remove(priorSit);
    }

    private Pet select(Player player, String selector) {
        UUID owner = player.getUniqueId();
        String filter = selector.strip();
        List<Pet> matches = state.keys(PETS).stream().map(UUID::fromString)
            .map(id -> new Pet(id, UUID.fromString(state.data().getString(pet(id) + ".owner")), state.data().getString(pet(id) + ".name")))
            .filter(pet -> owner.equals(pet.owner()) && (filter.equalsIgnoreCase(pet.name()) || filter.equalsIgnoreCase(pet.fox().toString())))
            .limit(2).toList();
        require(!matches.isEmpty(), "名付けた自分のキツネが見つかりません。");
        require(matches.size() == 1, "同じ名前のキツネがいます。 /tel fox info に表示される ID を指定してください。");
        return matches.getFirst();
    }

    private Report get(UUID fox) {
        String path = report(fox);
        String owner = state.data().getString(path + ".owner");
        require(owner != null, "このキツネに有効な捜索届はありません。");
        String finder = state.data().getString(path + ".finder");
        return new Report(new Pet(fox, UUID.fromString(owner), state.data().getString(path + ".name")),
            state.data().getString(path + ".id"), state.data().getString(path + ".owner-name"), state.data().getLong(path + ".reward"),
            finder == null ? null : UUID.fromString(finder), state.data().getLong(path + ".issued"));
    }

    private Fox target(Player player) {
        Entity entity = player.getTargetEntity(REACH);
        require(entity instanceof Fox, "キツネに照準を合わせてください。");
        return (Fox) entity;
    }

    private boolean inReach(Player player, Fox fox) {
        return fox.isValid() && player.getWorld().equals(fox.getWorld())
            && player.getLocation().distanceSquared(fox.getLocation()) <= REACH * REACH;
    }

    private String claimPath(UUID owner, String id) {
        return CLAIMS + "." + owner + "." + id;
    }

    private String pet(UUID fox) {
        return PETS + "." + fox;
    }

    private String report(UUID fox) {
        return REPORTS + "." + fox;
    }
}
