package dev.townyeconomylaw;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.bukkit.entity.Player;

import static dev.townyeconomylaw.State.require;

final class Petitions {
    enum Scope {
        TOWN("町"), NATION("国");

        final String label;

        Scope(String label) {
            this.label = label;
        }

        String key() {
            return name().toLowerCase(Locale.ROOT);
        }

        static Scope parse(String token) {
            return switch (token.toLowerCase(Locale.ROOT)) {
                case "town" -> TOWN;
                case "nation" -> NATION;
                default -> throw new State.Rejected("請願の提出先は town / nation から選択してください。");
            };
        }
    }

    enum Status {
        DRAFT("下書き"), OPEN("署名受付中"), REVIEW("審査待ち"), ACCEPTED("採択"), REJECTED("不採択");

        final String label;

        Status(String label) {
            this.label = label;
        }
    }

    record Jurisdiction(Scope scope, UUID id, String name, boolean reviewAllowed) {}
    record Entry(String id, String title, String body, UUID author, String authorName, Status status, int signatures,
                 int threshold, boolean signed, String reviewer, String reason, long changedAt) {}

    private final State state;
    private final Integrations api;
    private final Government government;

    Petitions(State state, Integrations api, Government government) {
        this.state = state;
        this.api = api;
        this.government = government;
    }

    Jurisdiction jurisdiction(Player player, Scope scope) {
        UUID member = player.getUniqueId();
        if (scope == Scope.TOWN) {
            Integrations.Town town = api.town(member);
            require(town != null, "請願を利用するには Towny の町に所属してください。");
            return new Jurisdiction(scope, town.id(), town.name(), member.equals(town.mayor()));
        }
        Integrations.Nation nation = government.citizenship(player);
        boolean reviewer = member.equals(nation.leader()) || government.hasRole(nation, member, Government.Role.LEGISLATOR)
            || government.hasRole(nation, member, Government.Role.POLITICIAN);
        return new Jurisdiction(scope, nation.id(), nation.name(), reviewer);
    }

    List<Entry> entries(Player player, Scope scope) {
        Jurisdiction jurisdiction = jurisdiction(player, scope);
        UUID viewer = player.getUniqueId();
        String root = root(jurisdiction);
        return state.keys(root).stream().filter(id -> visible(root, id, viewer))
            .map(id -> read(root, id, viewer))
            .sorted(Comparator.comparingLong(Entry::changedAt).reversed().thenComparing(Entry::id)).toList();
    }

    Entry view(Player player, Scope scope, String selector) {
        String root = root(jurisdiction(player, scope));
        UUID viewer = player.getUniqueId();
        return read(root, resolve(root, selector, viewer), viewer);
    }

    Entry draft(Player player, Scope scope, String title, String body) {
        requireAvailable(player);
        require(!title.isBlank() && title.length() <= 80, "請願の題名は1〜80文字で指定してください。");
        require(!body.isBlank() && body.length() <= 400, "請願の本文は1〜400文字で指定してください。");
        String root = root(jurisdiction(player, scope));
        UUID author = player.getUniqueId();
        String id = state.keys(root).stream().filter(candidate -> draftOf(root + "." + candidate, author))
            .findFirst().orElseGet(() -> UUID.randomUUID().toString());
        String path = root + "." + id;
        state.transaction(undo -> {
            state.data().set(path + ".author", author.toString());
            state.data().set(path + ".author-name", player.getName());
            state.data().set(path + ".title", title.strip());
            state.data().set(path + ".body", body.strip());
            transition(path, Status.DRAFT);
        });
        return read(root, id, author);
    }

    Entry submit(Player player, Scope scope, String selector) {
        requireAvailable(player);
        Jurisdiction jurisdiction = jurisdiction(player, scope);
        String root = root(jurisdiction);
        UUID author = player.getUniqueId();
        String id = resolve(root, selector, author);
        String path = root + "." + id;
        require(draftOf(path, author), "自分の下書きだけ提出できます。");
        int threshold = Math.min(5, population(jurisdiction) / 2 + 1);
        state.transaction(undo -> {
            state.data().set(path + ".threshold", threshold);
            sign(path, author, threshold);
        });
        return read(root, id, author);
    }

    Entry sign(Player player, Scope scope, String selector) {
        requireAvailable(player);
        String root = root(jurisdiction(player, scope));
        UUID signer = player.getUniqueId();
        String id = resolve(root, selector, signer);
        Entry entry = read(root, id, signer);
        require(!entry.signed(), "この請願には署名済みです。");
        require(entry.status() == Status.OPEN, "この請願の署名受付は終了しています。");
        state.transaction(undo -> sign(root + "." + id, signer, entry.threshold()));
        return read(root, id, signer);
    }

    Entry decide(Player player, Scope scope, String selector, boolean accept, String reason) {
        requireAvailable(player);
        require(!reason.isBlank() && reason.length() <= 240, "審査理由は1〜240文字で指定してください。");
        Jurisdiction jurisdiction = jurisdiction(player, scope);
        require(jurisdiction.reviewAllowed(), "この請願を審査する権限がありません。");
        String root = root(jurisdiction);
        UUID reviewer = player.getUniqueId();
        String id = resolve(root, selector, reviewer);
        String path = root + "." + id;
        require(read(root, id, reviewer).status() == Status.REVIEW, "必要な署名に達した審査待ちの請願を指定してください。");
        state.transaction(undo -> {
            state.data().set(path + ".reviewer-id", reviewer.toString());
            state.data().set(path + ".reviewer", player.getName());
            state.data().set(path + ".reason", reason.strip());
            transition(path, accept ? Status.ACCEPTED : Status.REJECTED);
        });
        return read(root, id, reviewer);
    }

    void command(Player player, String[] input) {
        List<String> args = Input.arguments(input);
        String operation = argument(args, 1).toLowerCase(Locale.ROOT);
        Scope scope = Scope.parse(argument(args, 2));
        String value = argument(args, 3);
        switch (operation) {
            case "draft" -> report(player, draft(player, scope, value, remainder(args, 4)));
            case "submit", "sign", "show" -> {
                require(args.size() == 4, "請願 ID を1件指定してください。");
                switch (operation) {
                    case "submit" -> report(player, submit(player, scope, value));
                    case "sign" -> report(player, sign(player, scope, value));
                    default -> show(player, view(player, scope, value));
                }
            }
            case "decide" -> {
                String action = argument(args, 4).toLowerCase(Locale.ROOT);
                require(action.equals("accept") || action.equals("reject"), "accept（採択）または reject（不採択）を指定してください。");
                report(player, decide(player, scope, value, action.equals("accept"), remainder(args, 5)));
            }
            default -> throw new State.Rejected("使い方 /tel help petition");
        }
    }

    private int population(Jurisdiction jurisdiction) {
        if (jurisdiction.scope() == Scope.TOWN) return api.townPopulation(jurisdiction.id());
        Integrations.Nation nation = api.nationById(jurisdiction.id());
        require(nation != null, "請願先の国が見つかりません。");
        return Math.toIntExact(api.citizens(nation).stream().distinct().count());
    }

    private void sign(String path, UUID signer, int threshold) {
        String signatures = path + ".signatures";
        state.data().set(signatures + "." + signer, true);
        transition(path, state.keys(signatures).size() >= threshold ? Status.REVIEW : Status.OPEN);
    }

    private void transition(String path, Status status) {
        state.data().set(path + ".status", status.name());
        state.data().set(path + ".changed-at", System.currentTimeMillis());
    }

    private Entry read(String root, String id, UUID viewer) {
        String path = root + "." + id;
        var data = state.data();
        var signatures = state.keys(path + ".signatures");
        return new Entry(id, data.getString(path + ".title"), data.getString(path + ".body"),
            UUID.fromString(data.getString(path + ".author")), data.getString(path + ".author-name"),
            Status.valueOf(data.getString(path + ".status")), signatures.size(), data.getInt(path + ".threshold"),
            signatures.contains(viewer.toString()), data.getString(path + ".reviewer", ""), data.getString(path + ".reason", ""),
            data.getLong(path + ".changed-at"));
    }

    private String resolve(String root, String selector, UUID viewer) {
        String prefix = selector.toLowerCase(Locale.ROOT);
        require(prefix.matches("[0-9a-f-]{8,36}"), "請願 ID か、先頭8文字以上を指定してください。");
        List<String> matches = state.keys(root).stream().filter(id -> id.startsWith(prefix) && visible(root, id, viewer))
            .limit(2).toList();
        require(!matches.isEmpty(), "閲覧できる請願が見つかりません。");
        require(matches.size() == 1, "複数の請願が一致します。より長い ID を入力してください。");
        return matches.getFirst();
    }

    private boolean visible(String root, String id, UUID viewer) {
        String path = root + "." + id;
        return !Status.DRAFT.name().equals(state.data().getString(path + ".status")) || draftOf(path, viewer);
    }

    private boolean draftOf(String path, UUID viewer) {
        return Status.DRAFT.name().equals(state.data().getString(path + ".status"))
            && viewer.toString().equals(state.data().getString(path + ".author"));
    }

    private String root(Jurisdiction jurisdiction) {
        String prefix = jurisdiction.scope() == Scope.NATION ? Civics.nationPath(jurisdiction.id()) : "towns." + jurisdiction.id();
        return prefix + ".petitions";
    }

    private void requireAvailable(Player player) {
        require(!government.jailed(player), "拘禁中は請願を操作できません。");
    }

    private String argument(List<String> args, int index) {
        require(args.size() > index, "引数が足りません。/tel help petition で使い方を表示します。");
        return args.get(index);
    }

    private String remainder(List<String> args, int index) {
        return index >= args.size() ? "" : String.join(" ", args.subList(index, args.size()));
    }

    private void report(Player player, Entry entry) {
        String count = entry.threshold() == 0 ? "" : " / 署名 " + entry.signatures() + " / " + entry.threshold();
        player.sendMessage(entry.status().label + count + " / 請願 ID " + entry.id());
    }

    private void show(Player player, Entry entry) {
        report(player, entry);
        player.sendMessage(entry.title() + " / 提出者 " + entry.authorName());
        player.sendMessage(entry.body());
        if (!entry.reason().isBlank()) player.sendMessage("審査担当 " + entry.reviewer() + " / 理由 " + entry.reason());
    }
}
