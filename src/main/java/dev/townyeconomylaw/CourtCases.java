package dev.townyeconomylaw;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

import static dev.townyeconomylaw.Input.money;
import static dev.townyeconomylaw.State.require;

final class CourtCases {
    enum Stage {
        REGISTERED("捜査中"), CHARGED("起訴済み"), ACQUITTED("無罪"), SENTENCED("判決済み・執行待ち"), EXECUTED("執行済み");

        final String label;

        Stage(String label) {
            this.label = label;
        }
    }

    enum Verdict {
        ACQUIT("無罪"), FINE("罰金"), JAIL("収監"), BOTH("罰金と収監");

        final String label;

        Verdict(String label) {
            this.label = label;
        }
    }

    record Audit(String action, String actor, long at) {}
    record Case(String id, UUID defendant, String defendantName, String title, Stage stage, Civics.Entry law,
                Verdict verdict, long fine, int minutes, String reason, List<Audit> history) {}

    private final State state;
    private final Integrations api;
    private final Government government;
    private final Civics civics;
    private final JailGuard jail;

    CourtCases(State state, Integrations api, Government government, Civics civics, JailGuard jail) {
        this.state = state;
        this.api = api;
        this.government = government;
        this.civics = civics;
        this.jail = jail;
    }

    UUID nation(Player player) {
        return government.citizenship(player).id();
    }

    boolean hasRole(Player player, Government.Role role) {
        Integrations.Nation nation = api.nation(player.getUniqueId());
        return nation != null && government.hasRole(nation, player.getUniqueId(), role);
    }

    List<Case> cases(Player player) {
        Integrations.Nation nation = government.citizenship(player);
        String root = root(nation);
        UUID viewer = player.getUniqueId();
        boolean staff = staff(nation, viewer);
        return state.keys(root).stream()
            .filter(id -> staff || viewer.toString().equals(state.data().getString(root + "." + id + ".defendant")))
            .map(id -> read(nation, id))
            .sorted(Comparator.comparingLong((Case entry) -> entry.history().getFirst().at()).reversed()
                .thenComparing(Case::id))
            .toList();
    }

    Case view(Player player, String selector) {
        Integrations.Nation nation = government.citizenship(player);
        return read(nation, resolve(player, nation, selector));
    }

    List<OfflinePlayer> candidates(Player player) {
        Integrations.Nation nation = authorize(player, Government.Role.POLICEMAN);
        return api.citizens(nation).stream().filter(id -> !id.equals(player.getUniqueId())).distinct()
            .map(Bukkit::getOfflinePlayer).filter(candidate -> candidate.getName() != null)
            .sorted(Comparator.comparing(OfflinePlayer::getName, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(OfflinePlayer::getUniqueId)).toList();
    }

    List<Civics.Entry> laws(Player player) {
        authorize(player, Government.Role.PROSECUTOR);
        return civics.documents(player, Civics.Document.LAW);
    }

    Case create(Player player, OfflinePlayer defendant, String title) {
        Integrations.Nation nation = authorize(player, Government.Role.POLICEMAN);
        UUID subject = defendant.getUniqueId();
        require(!subject.equals(player.getUniqueId()), "自分自身の事件は登録できません。");
        requireCitizen(nation, subject);
        String name = defendant.getName();
        require(name != null, "対象住民の MCID を確認できません。");
        require(title.length() <= 80, "件名は80文字以内で指定してください。");
        String id = UUID.randomUUID().toString();
        String path = path(nation, id);
        state.transaction(undo -> {
            state.data().set(path + ".defendant", subject.toString());
            state.data().set(path + ".defendant-name", name);
            state.data().set(path + ".title", title.isBlank() ? name + " の事件" : title.strip());
            transition(path, Stage.REGISTERED, player, "事件登録");
        });
        return read(nation, id);
    }

    Case charge(Player player, String selector, String lawSelector) {
        return charge(player, selector, lawSelector, null);
    }

    Case charge(Player player, String selector, Civics.Entry selectedLaw) {
        return charge(player, selector, selectedLaw.id(), selectedLaw);
    }

    private Case charge(Player player, String selector, String lawSelector, Civics.Entry selectedLaw) {
        Integrations.Nation nation = authorize(player, Government.Role.PROSECUTOR);
        Case entry = atStage(player, nation, selector, Stage.REGISTERED);
        requireCitizen(nation, entry.defendant());
        List<Civics.Entry> laws = civics.documents(player, Civics.Document.LAW);
        Civics.Entry law = laws.stream().filter(candidate -> candidate.id().equalsIgnoreCase(lawSelector)).findFirst()
            .orElseGet(() -> laws.stream().filter(candidate -> candidate.title().equalsIgnoreCase(lawSelector)).findFirst()
                .orElseThrow(() -> new State.Rejected("適用する法律が見つかりません。")));
        require(selectedLaw == null || selectedLaw.equals(law), "選択した法律が変更されました。法令一覧を開き直してください。");
        String path = path(nation, entry.id());
        state.transaction(undo -> {
            state.data().set(path + ".law.id", law.id());
            state.data().set(path + ".law.title", law.title());
            state.data().set(path + ".law.body", law.body());
            state.data().set(path + ".law.penalty", law.penalty());
            state.data().set(path + ".law.note", law.note());
            transition(path, Stage.CHARGED, player, "起訴");
        });
        return read(nation, entry.id());
    }

    Case judge(Player player, String selector, Verdict verdict, long fine, int minutes, String reason) {
        Integrations.Nation nation = authorize(player, Government.Role.JUDGE);
        Case entry = atStage(player, nation, selector, Stage.CHARGED);
        boolean withFine = verdict == Verdict.FINE || verdict == Verdict.BOTH;
        boolean withJail = verdict == Verdict.JAIL || verdict == Verdict.BOTH;
        require(withFine ? fine > 0 && fine <= Input.MAX_CASH : fine == 0, "罰金の金額が無効です。");
        require(withJail ? minutes >= 1 && minutes <= 10_080 : minutes == 0, "収監期間は1〜10080分です。");
        require(reason.length() <= 240, "判決理由は240文字以内で指定してください。");
        if (withFine || withJail) requireCitizen(nation, entry.defendant());
        String path = path(nation, entry.id());
        state.transaction(undo -> {
            state.data().set(path + ".verdict", verdict.name());
            state.data().set(path + ".fine", fine);
            state.data().set(path + ".minutes", minutes);
            state.data().set(path + ".reason", reason.strip());
            Stage stage = verdict == Verdict.ACQUIT ? Stage.ACQUITTED : Stage.SENTENCED;
            transition(path, stage, player, "判決 " + verdict.label);
        });
        return read(nation, entry.id());
    }

    Case execute(Player player, String selector) {
        Integrations.Nation nation = authorize(player, Government.Role.JUDGE);
        Case entry = atStage(player, nation, selector, Stage.SENTENCED);
        requireCitizen(nation, entry.defendant());
        OfflinePlayer subject = Bukkit.getOfflinePlayer(entry.defendant());
        String path = path(nation, entry.id());
        state.transaction(undo -> {
            if (entry.minutes() > 0) government.recordJail(nation, player.getUniqueId(), subject, entry.minutes(), entry.law().id());
            transition(path, Stage.EXECUTED, player, "判決執行");
            if (entry.fine() > 0) {
                String treasury = Civics.nationPath(nation.id()) + ".treasury";
                long balance = Input.credit(state.data().getLong(treasury), entry.fine());
                api.economy(undo, entry.defendant(), entry.fine(), false);
                state.data().set(treasury, balance);
            }
        });
        Player online = subject.getPlayer();
        if (online != null) {
            online.sendMessage("事件 " + entry.id() + " の判決が執行されました。 " + sentence(entry));
            if (entry.minutes() > 0) {
                online.closeInventory();
                jail.sendToJail(online);
            }
        }
        return read(nation, entry.id());
    }

    void command(Player player, String[] input) {
        List<String> args = Input.arguments(input);
        String operation = argument(args, 1).toLowerCase(Locale.ROOT);
        switch (operation) {
            case "create" -> report(player, create(player, Input.knownPlayer(argument(args, 2)), remainder(args, 3)));
            case "charge" -> {
                argument(args, 3);
                report(player, charge(player, argument(args, 2), remainder(args, 3)));
            }
            case "judge" -> judgeCommand(player, args);
            case "show", "execute" -> {
                require(args.size() == 3, "事件 ID を1件指定してください。");
                String id = args.get(2);
                if (operation.equals("execute")) report(player, execute(player, id));
                else show(player, view(player, id));
            }
            default -> throw new State.Rejected("使い方 /tel help court");
        }
    }

    private void judgeCommand(Player player, List<String> args) {
        String selector = argument(args, 2);
        Verdict verdict;
        try {
            verdict = Verdict.valueOf(argument(args, 3).toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException error) {
            throw new State.Rejected("判決種別は acquit / fine / jail / both です。");
        }
        int index = 4;
        long fine = (verdict == Verdict.FINE || verdict == Verdict.BOTH)
            ? Input.cents(argument(args, index++), 1, Input.MAX_CASH) : 0;
        int minutes = (verdict == Verdict.JAIL || verdict == Verdict.BOTH)
            ? Input.number(argument(args, index++), 1, 10_080) : 0;
        report(player, judge(player, selector, verdict, fine, minutes, remainder(args, index)));
    }

    private void report(Player player, Case entry) {
        player.sendMessage(entry.stage().label + " / 事件 ID " + entry.id());
    }

    private void show(Player player, Case entry) {
        report(player, entry);
        player.sendMessage(entry.title() + " / 対象 " + entry.defendantName());
        if (entry.law() != null) {
            player.sendMessage("適用法 " + entry.law().title() + " / " + entry.law().id());
            player.sendMessage(entry.law().body());
            if (!entry.law().penalty().isEmpty()) player.sendMessage("法令の罰則 " + entry.law().penalty());
        }
        if (entry.verdict() != null) player.sendMessage("判決 " + sentence(entry));
        if (!entry.reason().isBlank()) player.sendMessage("理由 " + entry.reason());
        entry.history().forEach(event -> player.sendMessage(event.action() + " / " + event.actor()));
    }

    private String sentence(Case entry) {
        return switch (entry.verdict()) {
            case ACQUIT -> entry.verdict().label;
            case FINE -> "罰金 " + money(entry.fine());
            case JAIL -> "収監 " + entry.minutes() + "分";
            case BOTH -> "罰金 " + money(entry.fine()) + " / 収監 " + entry.minutes() + "分";
        };
    }

    private Integrations.Nation authorize(Player player, Government.Role role) {
        require(!government.jailed(player), "拘禁中は事件を操作できません。");
        Integrations.Nation nation = government.citizenship(player);
        require(government.hasRole(nation, player.getUniqueId(), role), "この手続きに必要な国内の役職がありません。");
        return nation;
    }

    private boolean staff(Integrations.Nation nation, UUID viewer) {
        return viewer.equals(nation.leader()) || government.hasRole(nation, viewer, Government.Role.MINISTER)
            || government.hasRole(nation, viewer, Government.Role.POLICEMAN)
            || government.hasRole(nation, viewer, Government.Role.PROSECUTOR)
            || government.hasRole(nation, viewer, Government.Role.JUDGE);
    }

    private Case atStage(Player player, Integrations.Nation nation, String selector, Stage expected) {
        Case entry = read(nation, resolve(player, nation, selector));
        require(entry.stage() == expected, "現在の事件の状態ではこの手続きはできません。 " + entry.stage().label);
        require(!entry.defendant().equals(player.getUniqueId()), "自分自身の事件は操作できません。");
        return entry;
    }

    private void requireCitizen(Integrations.Nation nation, UUID subject) {
        Integrations.Nation membership = api.nation(subject);
        require(membership != null && membership.id().equals(nation.id()), "対象者は自国の住民である必要があります。");
    }

    private String resolve(Player player, Integrations.Nation nation, String selector) {
        String prefix = selector.toLowerCase(Locale.ROOT);
        require(prefix.matches("[0-9a-f-]{8,36}"), "事件 ID か、先頭8文字以上を指定してください。");
        UUID viewer = player.getUniqueId();
        boolean staff = staff(nation, viewer);
        List<String> matches = state.keys(root(nation)).stream().filter(id -> id.startsWith(prefix))
            .filter(id -> staff || viewer.toString().equals(state.data().getString(path(nation, id) + ".defendant")))
            .limit(2).toList();
        require(!matches.isEmpty(), "閲覧できる事件が見つかりません。");
        require(matches.size() == 1, "複数の事件が一致します。より長い事件 ID を入力してください。");
        return matches.getFirst();
    }

    private Case read(Integrations.Nation nation, String id) {
        String path = path(nation, id);
        var data = state.data();
        Stage stage = Stage.valueOf(data.getString(path + ".stage"));
        String verdict = data.getString(path + ".verdict");
        String lawId = data.getString(path + ".law.id");
        Civics.Entry law = lawId == null ? null : new Civics.Entry(lawId, data.getString(path + ".law.title"),
            data.getString(path + ".law.body", ""), data.getString(path + ".law.penalty", ""), data.getString(path + ".law.note", ""));
        List<Audit> history = java.util.Arrays.stream(Stage.values()).map(step -> path + ".history." + step.name())
            .filter(data::contains).map(event -> new Audit(data.getString(event + ".action"), data.getString(event + ".actor"),
                data.getLong(event + ".at"))).toList();
        return new Case(id, UUID.fromString(data.getString(path + ".defendant")), data.getString(path + ".defendant-name"),
            data.getString(path + ".title"), stage, law, verdict == null ? null : Verdict.valueOf(verdict),
            data.getLong(path + ".fine"), data.getInt(path + ".minutes"), data.getString(path + ".reason", ""), history);
    }

    private void transition(String path, Stage stage, Player actor, String action) {
        var data = state.data();
        String event = path + ".history." + stage.name();
        data.set(path + ".stage", stage.name());
        data.set(event + ".action", action);
        data.set(event + ".actor-id", actor.getUniqueId().toString());
        data.set(event + ".actor", actor.getName());
        data.set(event + ".at", System.currentTimeMillis());
    }

    private String root(Integrations.Nation nation) {
        return Civics.nationPath(nation.id()) + ".court-cases";
    }

    private String path(Integrations.Nation nation, String id) {
        return root(nation) + "." + id;
    }

    private String argument(List<String> args, int index) {
        require(args.size() > index, "引数が足りません。/tel help court で使い方を表示します。");
        return args.get(index);
    }

    private String remainder(List<String> args, int start) {
        return args.size() <= start ? "" : String.join(" ", args.subList(start, args.size()));
    }
}
