package dev.townyeconomylaw;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.function.Predicate;

final class CommandCompletions {
    private static final String HELP = "help company|auction|bank|law|court|civics|train|nation|world|fox|petition|stamp|seasonal|newyear";
    private static final String ADMIN_ILLNESS = """
        illness status @player
        illness seed|clear @player cold|influenza|parasite|covid
        """;
    private static final String TEL = HELP + "\n" + """
        market
        buy|sell
        company list|create|info|join|leave|ipo
        company invite|transfer * @player
        crypto create
        auction GUI|list|bid|cancel|claims|claim
        bank list|create|info|deposit|withdraw|fee|collect
        law GUI|list|show|set|remove
        constitution|regulations GUI
        role mine
        role grant|revoke @player minister|legislator|judge|warden|treasurer|prosecutor|policeman|politician
        tax show|set|collect
        jail arrest|release @player
        court GUI|show|execute
        court create @player
        court charge
        court judge * acquit|fine|jail|both
        bulletin GUI
        petition GUI|draft|submit|sign|show town|nation
        petition decide town|nation * accept|reject
        stamp|stamp_rally GUI|show|create|publish|archive|join|collect|reward
        stamp|stamp_rally add * station|port|religious
        seasonal GUI|open|close|sell|buy|cancel|claim|inspect
        newyear pochi
        blackmarket|black_market GUI|list|buy|cancel|claims|claim
        blackmarket|black_market trade @player
        chat public|political_party|potilical_party|spy|alliance|legislature|teritory_readers|territory_leaders
        season
        illness status|seed|clear
        fox call|info|lost|found|recover|lost_list|lost_cancel|reward
        """;

    private static final Node PLAYER_TEL = tree(TEL + CivicCommands.COMPLETIONS + EnterpriseCommands.TEL_COMPLETIONS + ADMIN_ILLNESS);
    private static final Node CONSOLE_TEL = tree(HELP + "\njail release @player\n" + ADMIN_ILLNESS);
    private static final Node COMPANY = tree(EnterpriseCommands.COMPLETIONS);
    private static final Node GUI = tree("GUI");
    private static final Map<String, Node> COMMANDS = Map.of(
        "tel", PLAYER_TEL, "company", COMPANY, "corporation", COMPANY,
        "election", GUI, "approval_rating", GUI,
        "request", tree("passport|visa|status"), "shopaverage", tree("hand"));

    private CommandCompletions() {}

    static List<String> player(String root, String[] args, Function<String, List<String>> values, boolean illnessAdmin) {
        if (!illnessAdmin && root.equals("tel") && args.length >= 3 && args[0].equalsIgnoreCase("illness")) {
            return List.of();
        }
        return complete(COMMANDS.get(root), args, values, token -> true,
            (parent, token) -> illnessAdmin || !parent.equals("illness") || token.equals("status"));
    }

    static List<String> console(String root, String[] args, Function<String, List<String>> values,
                                boolean illnessAdmin, boolean jailAdmin) {
        if (!root.equals("tel")) return List.of();
        return complete(CONSOLE_TEL, args, values,
            token -> token.equals("help") || (illnessAdmin && token.equals("illness")) || (jailAdmin && token.equals("jail")),
            (parent, token) -> true);
    }

    private static List<String> complete(Node root, String[] args, Function<String, List<String>> values,
                                         Predicate<String> allowedRoot, BiPredicate<String, String> allowedChild) {
        if (root == null) return List.of();
        int current = Math.max(0, args.length - 1);
        String prefix = args.length == 0 ? "" : args[current];
        if (prefix.startsWith("\"")) prefix = prefix.substring(1);
        prefix = fold(prefix);

        List<String> previous;
        try {
            previous = Input.arguments(Arrays.copyOf(args, current));
        } catch (State.Rejected incompleteQuote) {
            return List.of();
        }
        String first = previous.isEmpty() ? "" : fold(previous.getFirst());
        if (!previous.isEmpty() && !allowedRoot.test(first)) return List.of();
        Node node = root;
        for (int index = 0; index < previous.size(); index++) {
            String word = fold(previous.get(index));
            if (index == 1 && !allowedChild.test(first, word)) return List.of();
            node = node.next(word);
            if (node == null) return List.of();
        }

        LinkedHashSet<String> suggestions = new LinkedHashSet<>();
        for (Edge edge : node.edges.values()) {
            String key = fold(edge.token());
            if (previous.isEmpty() && !allowedRoot.test(key)) continue;
            if (previous.size() == 1 && !allowedChild.test(first, key)) continue;
            if (edge.token().equals("*")) continue;
            List<String> choices = edge.token().startsWith("@") ? values.apply(edge.token().substring(1)) : List.of(edge.token());
            for (String choice : choices) {
                if (!choice.isBlank() && !choice.contains("\"") && fold(choice).startsWith(prefix)) {
                    suggestions.add(choice.chars().anyMatch(Character::isWhitespace) ? "\"" + choice + "\"" : choice);
                }
            }
        }
        return List.copyOf(suggestions);
    }

    private static Node tree(String spec) {
        Node root = new Node();
        spec.lines().map(String::strip).filter(line -> !line.isEmpty()).forEach(line -> add(root, line.split("\\s+"), 0));
        return root;
    }

    private static void add(Node node, String[] path, int index) {
        if (index == path.length) return;
        for (String token : path[index].split("\\|")) {
            Edge edge = node.edges.computeIfAbsent(fold(token), ignored -> new Edge(token, new Node()));
            add(edge.next(), path, index + 1);
        }
    }

    private static String fold(String text) {
        return text.toLowerCase(Locale.ROOT);
    }

    private record Edge(String token, Node next) {}

    private static final class Node {
        private final Map<String, Edge> edges = new LinkedHashMap<>();

        Node next(String word) {
            Edge literal = edges.get(word);
            if (literal != null) return literal.next();
            return edges.values().stream().filter(edge -> edge.token().equals("*") || edge.token().startsWith("@"))
                .map(Edge::next).findFirst().orElse(null);
        }
    }
}
