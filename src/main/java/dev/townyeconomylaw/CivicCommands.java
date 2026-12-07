package dev.townyeconomylaw;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import static dev.townyeconomylaw.Input.knownPlayer;
import static dev.townyeconomylaw.Input.number;
import static dev.townyeconomylaw.Input.value;
import static dev.townyeconomylaw.State.require;

final class CivicCommands {
    static final String COMPLETIONS = """
        nation set MDSA 君主|一党|民主|限定民主|君民主|限定民主と君主
        nation set EA 無し|政党|限定民主|民主
        nation set PFPP|basic_income
        nation constitution|law add|remove
        nation election GUI|list|show|stand
        nation election start * 総選挙|国事選挙|議席選挙
        nation election vote * yes|no
        nation election vote * @player
        nation impeachment|no_confidence start @player
        nation passport|visa list
        nation passport|visa agree|deny|revoke @player
        nation tariffs
        nation fta list
        nation fta offer|accept|revoke @nation
        nation border open|visa|status
        nation reaty|treaty create|accept|remove|list|show @nation
        nation alliance create|leave|join_request|info|list
        nation alliance request list
        nation alliance request accept|deny @nation
        nation alliance kick|ban|unban @nation
        nation alliance set clause duty-free|NBC|ACP on|off
        nation alliance add|remove NBC_exeption|NBC_exception @nation
        nation alliance rules create|remove|change|list
        nation ES list
        nation ES add|revoke @nation
        nation wanted list
        nation wanted create|revoke @player
        nation spy list
        nation spy hire|fire @player
        nation|town lockdown on|off|status
        nation|town emergency status|clear
        nation emergency declare crisis|illness|pandemic|martial_law|危機|病気|パンデミック|戒厳令
        town emergency declare crisis|illness|pandemic|危機|病気|パンデミック
        nation puppet status|rebel
        nation puppet join|release @nation
        town regulations add|edit|remove
        job set @player judge|prosecutor|policeman|politician
        plot set jail|courthouse|courtroom|police|legislature|religious
        plot show
        plot rent show|accept|leave
        plot rent add|set|remove @player
        plot religious set|show|list|remove
        plot puppet create * @player
        plot puppet annex|add @nation
        plot decentralization create * @player
        plot decentralization add|remove @town
        plot decentralization rebel
        political_party|potilical_party GUI|remove|join|leave|bank|deposit|withdrawal|history|grant
        political_party|potilical_party create * * @player
        political_party|potilical_party add @player
        """;

    private final Civics civics;
    private final Government government;
    private final Territory territory;
    private final CivicMenu menu;
    private final ElectionMenu electionMenu;
    private final PartyFinance partyFinance;
    private final Diplomacy diplomacy;
    private final Alliances alliances;
    private final BasicIncome basicIncome;
    private final PlotRent rent;
    private final Wanted wanted;
    private final Spies spies;
    private final GameEmergency emergency;
    private final ReligiousSites religiousSites;

    CivicCommands(Civics civics, Government government, Territory territory, CivicMenu menu,
                  ElectionMenu electionMenu, PartyFinance partyFinance, Diplomacy diplomacy, Alliances alliances,
                  BasicIncome basicIncome, PlotRent rent, Wanted wanted, Spies spies,
                  GameEmergency emergency, ReligiousSites religiousSites) {
        this.civics = civics;
        this.government = government;
        this.territory = territory;
        this.menu = menu;
        this.electionMenu = electionMenu;
        this.partyFinance = partyFinance;
        this.diplomacy = diplomacy;
        this.alliances = alliances;
        this.basicIncome = basicIncome;
        this.rent = rent;
        this.wanted = wanted;
        this.spies = spies;
        this.emergency = emergency;
        this.religiousSites = religiousSites;
    }

    void nation(Player player, String[] input) {
        List<String> args = Input.arguments(input);
        String operation = action(args, 1);
        switch (operation) {
            case "set" -> {
                String system = action(args, 2);
                switch (system) {
                    case "pfpp" -> partyFinance.setGrant(player, Input.cents(argument(args, 3), 0, Input.MAX_CASH));
                    case "basic_income" -> basicIncome.set(player, Input.cents(argument(args, 3), 0, Input.MAX_CASH));
                    default -> civics.setSystem(player, system, argument(args, 3));
                }
            }
            case "passport", "visa", "tariffs", "fta", "border" -> diplomacy.nation(player, input);
            case "reaty", "treaty", "alliance", "es" -> alliances.nation(player, input);
            case "wanted" -> wanted.command(player, args);
            case "emergency", "lockdown" -> emergency.command(player, true, args);
            case "spy" -> spies.command(player, args);
            case "impeachment", "no_confidence" -> {
                require(action(args, 2).equals("start"),
                    "使い方 /tel nation <impeachment|no_confidence> start <後任のMCID> [理由]");
                String reason = args.size() > 4 ? limited(String.join(" ", args.subList(4, args.size())), 240) : "";
                civics.removalMotion(player, knownPlayer(argument(args, 3)), operation.equals("impeachment"), reason);
            }
            case "constitution" -> document(player, Civics.Document.CONSTITUTION, args);
            case "law" -> document(player, Civics.Document.LAW, args);
            case "election" -> election(player, args);
            case "puppet" -> {
                switch (action(args, 2)) {
                    case "join" -> territory.joinPuppet(player, argument(args, 3));
                    case "rebel" -> territory.rebel(player, "puppet");
                    case "release" -> territory.departure(player, "puppet", argument(args, 3), civics);
                    case "status" -> territory.status(player);
                    default -> throw new State.Rejected("使い方 /tel nation puppet <join|rebel|release|status>");
                }
            }
            default -> throw new State.Rejected("使い方 /tel nation <set|constitution|law|election|impeachment|no_confidence|passport|visa|tariffs|fta|border|puppet>");
        }
    }

    void town(Player player, String[] input) {
        List<String> args = Input.arguments(input);
        switch (action(args, 1)) {
            case "regulations" -> document(player, Civics.Document.REGULATION, args);
            case "emergency", "lockdown" -> emergency.command(player, false, args);
            default -> throw new State.Rejected("使い方 /tel town <regulations|emergency|lockdown>");
        }
    }

    void job(Player player, String[] args) {
        require(value(args, 1).equalsIgnoreCase("set"), "使い方 /tel job set <MCID> <judge|prosecutor|policeman|politician>");
        Government.Role role = switch (value(args, 3).toLowerCase(Locale.ROOT)) {
            case "judge" -> Government.Role.JUDGE;
            case "prosecutor" -> Government.Role.PROSECUTOR;
            case "policeman" -> Government.Role.POLICEMAN;
            case "politician" -> Government.Role.POLITICIAN;
            default -> throw new State.Rejected("役職は judge / prosecutor / policeman / politician です。");
        };
        government.grant(player, knownPlayer(value(args, 2)).getUniqueId(), role, true);
        player.sendMessage("役職を任命しました。");
    }

    void plot(Player player, String[] input) {
        List<String> args = Input.arguments(input);
        String operation = action(args, 1);
        if (operation.equals("set")) {
            String kind = action(args, 2);
            if (kind.equals("religious")) {
                religiousSites.mark(player);
                return;
            }
            Government.Plot type = switch (kind) {
                case "jail" -> Government.Plot.JAIL;
                case "courthouse", "courtroom" -> Government.Plot.COURTHOUSE;
                case "police" -> Government.Plot.POLICE;
                case "legislature" -> Government.Plot.LEGISLATURE;
                default -> throw new State.Rejected("プロット種別は jail / courthouse / police / legislature / religious です。");
            };
            government.setPlot(player, type);
            player.sendMessage("現在地のプロット種別を " + type.name().toLowerCase(Locale.ROOT) + " に設定しました。");
            return;
        }
        if (operation.equals("show")) {
            player.sendMessage("現在地のプロット種別 " + (religiousSites.registered(player) ? "religious" : government.plotType(player)));
            return;
        }
        switch (operation) {
            case "rent" -> rent(player, args);
            case "religious" -> religiousSites.command(player, args);
            case "puppet" -> {
                switch (action(args, 2)) {
                    case "create" -> territory.createPuppet(player, argument(args, 3), knownPlayer(argument(args, 4)));
                    case "add" -> territory.invitePuppet(player, argument(args, 3));
                    case "annex" -> territory.annex(player, argument(args, 3));
                    default -> throw new State.Rejected("使い方 /tel plot puppet <create|annex|add>");
                }
            }
            case "decentralization" -> {
                switch (action(args, 2)) {
                    case "create" -> territory.createLocal(player, argument(args, 3), knownPlayer(argument(args, 4)));
                    case "add" -> territory.addLocal(player, argument(args, 3));
                    case "remove" -> territory.departure(player, "local", argument(args, 3), civics);
                    case "rebel" -> territory.rebel(player, "local");
                    default -> throw new State.Rejected("使い方 /tel plot decentralization <create|add|remove|rebel>");
                }
            }
            default -> throw new State.Rejected("使い方 /tel plot <set|show|religious|rent|puppet|decentralization>");
        }
    }

    private void rent(Player player, List<String> args) {
        String operation = args.size() > 2 ? action(args, 2) : "show";
        switch (operation) {
            case "add" -> rent.add(player, knownPlayer(argument(args, 3)), Input.cents(argument(args, 4), 0, Input.MAX_CASH));
            case "set" -> rent.set(player, knownPlayer(argument(args, 3)), Input.cents(argument(args, 4), 0, Input.MAX_CASH));
            case "remove" -> rent.remove(player, knownPlayer(argument(args, 3)));
            case "accept" -> rent.accept(player);
            case "leave" -> rent.leave(player);
            case "show" -> rent.show(player);
            default -> throw new State.Rejected("使い方 /tel plot rent <add|set|remove|accept|leave|show>");
        }
    }

    void party(Player player, String[] input) {
        List<String> args = Input.arguments(input);
        switch (action(args, 1)) {
            case "gui" -> menu.open(player, "政党", civics.parties(player).stream()
                .map(party -> new CivicMenu.Row(Material.PAPER, party.name() + " [" + party.code() + "]",
                    List.of("メンバー " + party.members() + " 人", "招待済みの場合 /tel political_party join " + party.code())))
                .toList());
            case "create" -> {
                List<UUID> invites = new ArrayList<>();
                if (args.size() > 4) {
                    for (String name : argument(args, 4).split(",", -1)) {
                        invites.add(knownPlayer(name.strip()).getUniqueId());
                    }
                }
                civics.createParty(player, limited(argument(args, 2), 48), argument(args, 3), invites);
            }
            case "remove", "join" -> civics.partyAction(player, action(args, 1), argument(args, 2));
            case "add" -> civics.invite(player, knownPlayer(argument(args, 2)).getUniqueId());
            case "leave" -> civics.leaveParty(player);
            case "bank" -> partyFinance.bank(player);
            case "deposit" -> partyFinance.deposit(player, Input.cents(argument(args, 2), 1, Input.MAX_CASH));
            case "withdrawal" -> partyFinance.withdrawal(player, Input.cents(argument(args, 2), 1, Input.MAX_CASH));
            case "history" -> partyFinance.history(player, args.size() > 2 ? number(argument(args, 2), 1, 50) : 10);
            case "grant" -> partyFinance.grant(player);
            default -> throw new State.Rejected("使い方 /tel political_party <create|remove|join|add|leave|GUI|bank|deposit|withdrawal|history|grant>");
        }
    }

    void gui(Player player, Civics.Document type) {
        menu.open(player, type.label, civics.documents(player, type).stream().map(entry -> {
            ArrayList<String> lines = new ArrayList<>();
            lines.add("ID " + entry.id());
            lines.add(entry.body());
            if (!entry.penalty().isEmpty()) lines.add("罰則 " + entry.penalty());
            if (!entry.note().isEmpty()) lines.add("追記 " + entry.note());
            return new CivicMenu.Row(Material.WRITTEN_BOOK, entry.title(), lines);
        }).toList());
    }

    private void document(Player player, Civics.Document type, List<String> args) {
        String action = action(args, 2);
        require(action.equals("add") || action.equals("remove") || (action.equals("edit") && type == Civics.Document.REGULATION),
            "法令操作は add / remove（条例は edit も可）です。");
        String selector = action.equals("add") ? "" : argument(args, 3);
        if (action.equals("remove")) {
            civics.changeDocument(player, type, action, selector, List.of());
            return;
        }
        int offset = action.equals("edit") ? 4 : 3;
        String title = limited(argument(args, offset), 80);
        String body = limited(argument(args, offset + 1), 400);
        boolean penalty = type != Civics.Document.CONSTITUTION;
        String sanctions = penalty ? optional(args, offset + 2) : "";
        String note = optional(args, offset + (penalty ? 3 : 2));
        civics.changeDocument(player, type, action, selector, List.of(title, body, sanctions, note));
    }

    private void election(Player player, List<String> args) {
        switch (action(args, 2)) {
            case "gui" -> electionMenu.open(player);
            case "start" -> civics.election(player, number(argument(args, 3), 1, 365), argument(args, 4),
                limited(String.join(" ", args.subList(5, args.size())), 300));
            case "list" -> civics.elections(player, null);
            case "show" -> civics.elections(player, id(argument(args, 3)));
            case "stand" -> civics.stand(player, id(argument(args, 3)));
            case "vote" -> civics.vote(player, id(argument(args, 3)), argument(args, 4));
            default -> throw new State.Rejected("使い方 /tel nation election <start|list|show|stand|vote>");
        }
    }

    private String optional(List<String> args, int index) {
        return index >= args.size() || args.get(index).equals("-") ? "" : limited(args.get(index), 300);
    }

    private String limited(String value, int limit) {
        require(!value.isBlank() && value.length() <= limit, "入力は 1〜" + limit + " 文字です。");
        return value;
    }

    private String id(String value) {
        try {
            return UUID.fromString(value).toString();
        } catch (IllegalArgumentException error) {
            throw new State.Rejected("投票 ID が無効です。");
        }
    }

    private String action(List<String> args, int index) {
        return argument(args, index).toLowerCase(Locale.ROOT);
    }

    private String argument(List<String> args, int index) {
        require(index < args.size(), "引数が足りません。 /tel help civics");
        return args.get(index);
    }


}
