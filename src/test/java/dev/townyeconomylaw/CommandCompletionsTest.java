package dev.townyeconomylaw;

import java.util.List;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class CommandCompletionsTest {
    private static final Function<String, List<String>> VALUES = name -> switch (name) {
        case "player" -> List.of("Alice", "Bob");
        case "code" -> List.of("INFO", "NORT");
        case "firm" -> List.of("NORT");
        case "town" -> List.of("桜町", "花の 町");
        default -> List.of();
    };

    @Test
    void completesNestedSubcommandsAndQuotedArguments() {
        assertEquals(List.of("decentralization"), player("tel", "plot", "dec"));
        assertEquals(List.of("君主", "君民主"), player("tel", "nation", "set", "MDSA", "君"));
        assertEquals(List.of("forward", "reverse"),
            player("corporation", "train", "timetable", "set", "daytime", "\"東", "中央線\"", ""));
        assertEquals(List.of(), player("corporation", "train", "timetable", "set", "daytime", "\"東", "中央線", ""));
        assertEquals(List.of("acquit", "fine", "jail", "both"), player("tel", "court", "judge", "12345678", ""));
    }

    @Test
    void suggestsRealIdentifiersAndKeepsTheInfosDistinct() {
        assertEquals(List.of("Alice"), player("tel", "job", "set", "al"));
        assertEquals(List.of("\"花の 町\""), player("tel", "plot", "decentralization", "add", "花"));
        assertTrue(player("tel", "borrow", "i").containsAll(List.of("info", "INFO")));
        assertEquals(List.of("NORT"), player("company", "use", "n"));
        assertEquals(List.of(), player("company", "use", "i"));
    }

    @Test
    void limitsAdministrativeSuggestionsToReachableCommands() {
        assertEquals(List.of("status"), player("tel", "illness", ""));
        assertEquals(List.of(), player("tel", "illness", "status", ""));
        assertEquals(List.of("cold", "covid"),
            CommandCompletions.player("tel", new String[]{"illness", "seed", "Alice", "co"}, VALUES, true));
        assertEquals(List.of("help"), CommandCompletions.console("tel", new String[]{""}, VALUES, false, false));
        assertEquals(List.of("release"), CommandCompletions.console("tel", new String[]{"jail", ""}, VALUES, false, true));
        assertEquals(List.of(), CommandCompletions.console("tel", new String[]{"jail", "release", ""}, VALUES, false, false));
    }

    private List<String> player(String root, String... args) {
        return CommandCompletions.player(root, args, VALUES, false);
    }
}
