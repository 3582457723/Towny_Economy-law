package dev.townyeconomylaw;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

class RailPlannerTest {
    @Test
    void findsTransferAtSharedStationAndUsesDirectionalFares() {
        RailPlanner.Station start = new RailPlanner.Station("start", "中央", "NORT", Set.of("north"));
        RailPlanner.Station transfer = new RailPlanner.Station("hub", "連絡駅", "NORT", Set.of("north", "south"));
        RailPlanner.Station finish = new RailPlanner.Station("finish", "港", "SOUT", Set.of("south"));
        RailPlanner planner = new RailPlanner(List.of(start, transfer, finish), List.of(
            new RailPlanner.Line("north", "北線", List.of("中央", "連絡駅")),
            new RailPlanner.Line("south", "南線", List.of("連絡駅", "港"))), List.of(
            new RailPlanner.Price("north", "NORT", "中央", "連絡駅", 125),
            new RailPlanner.Price("south", "SOUT", "連絡駅", "港", 225)));

        RailPlanner.Search search = planner.search(start);
        RailPlanner.Journey journey = search.journey(finish);
        assertEquals(350L, search.fare(finish));
        assertEquals(350L, journey.cents());
        assertEquals(List.of(
            new RailPlanner.Leg(start, transfer, "north", "NORT", "北線", "中央", "連絡駅", 125),
            new RailPlanner.Leg(transfer, finish, "south", "SOUT", "南線", "連絡駅", "港", 225)), journey.legs());
        assertNull(planner.search(finish).journey(start));
    }

    @Test
    void identicalNamesWithoutSharedLotDoNotConnectCompanies() {
        RailPlanner.Station start = new RailPlanner.Station("start", "中央", "NORT", Set.of("north"));
        RailPlanner.Station north = new RailPlanner.Station("north-hub", "連絡駅", "NORT", Set.of("north"));
        RailPlanner.Station south = new RailPlanner.Station("south-hub", "連絡駅", "SOUT", Set.of("south"));
        RailPlanner.Station finish = new RailPlanner.Station("finish", "港", "SOUT", Set.of("south"));
        RailPlanner planner = new RailPlanner(List.of(start, north, south, finish), List.of(
            new RailPlanner.Line("north", "北線", List.of("中央", "連絡駅")),
            new RailPlanner.Line("south", "南線", List.of("連絡駅", "港"))), List.of(
            new RailPlanner.Price("north", "NORT", "中央", "連絡駅", 125),
            new RailPlanner.Price("south", "SOUT", "連絡駅", "港", 225)));

        assertEquals(List.of(north), planner.search(start).destinations());
        assertNull(planner.search(start).journey(finish));
    }

    @Test
    void prefersLowerFareAndBreaksTiesWithFewerTickets() {
        RailPlanner.Station start = new RailPlanner.Station("start", "Central", "NORT", Set.of("north"));
        RailPlanner.Station middle = new RailPlanner.Station("middle", "Bridge", "NORT", Set.of("north"));
        RailPlanner.Station finish = new RailPlanner.Station("finish", "Harbor", "NORT", Set.of("north"));
        List<RailPlanner.Station> stations = List.of(start, middle, finish);
        List<RailPlanner.Line> lines = List.of(new RailPlanner.Line("north", "Northern", List.of("Central", "Bridge", "Harbor")));
        RailPlanner.Price first = new RailPlanner.Price("north", "NORT", "central", "bridge", 200);
        RailPlanner.Price second = new RailPlanner.Price("north", "NORT", "bridge", "harbor", 250);
        RailPlanner cheaperTransfer = new RailPlanner(stations, lines, List.of(first, second,
            new RailPlanner.Price("north", "NORT", "Central", "Harbor", 600)));
        RailPlanner equalFare = new RailPlanner(stations, lines, List.of(first, second,
            new RailPlanner.Price("north", "NORT", "Central", "Harbor", 450)));

        assertEquals(2, cheaperTransfer.search(start).journey(finish).legs().size());
        assertEquals(1, equalFare.search(start).journey(finish).legs().size());
    }

    @Test
    void omitsAmbiguousStopsAndFaresOutsideOfAnActualRoute() {
        RailPlanner.Station start = new RailPlanner.Station("start", "中央", "NORT", Set.of("north"));
        RailPlanner.Station first = new RailPlanner.Station("first", "連絡駅", "NORT", Set.of("north"));
        RailPlanner.Station second = new RailPlanner.Station("second", "連絡駅", "SOUT", Set.of("north", "south"));
        RailPlanner.Station finish = new RailPlanner.Station("finish", "港", "NORT", Set.of("north"));
        RailPlanner planner = new RailPlanner(List.of(start, first, second, finish), List.of(
            new RailPlanner.Line("north", "北線", List.of("中央", "連絡駅"))), List.of(
            new RailPlanner.Price("north", "NORT", "中央", "連絡駅", 125),
            new RailPlanner.Price("north", "NORT", "中央", "港", 225)));

        assertFalse(planner.origins().contains(start));
        assertNull(planner.search(start).journey(finish));
    }
}
