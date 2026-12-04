package dev.townyeconomylaw;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

final class RailPlanner {
    record Station(String id, String name, String ownerCode, Set<String> operators) {
        Station {
            operators = Set.copyOf(operators);
        }
    }

    record Line(String operator, String name, List<String> stops) {
        Line {
            stops = List.copyOf(stops);
        }
    }

    record Price(String operator, String code, String from, String to, long cents) {}
    record Leg(Station from, Station to, String operator, String code, String line, String boarding, String alighting, long cents) {}
    record Journey(Station from, Station to, List<Leg> legs, long cents) {
        Journey {
            legs = List.copyOf(legs);
        }
    }

    private record Stop(String operator, String name) {}
    private record Path(Station station, long cents, int legs, Leg last) {}
    private static final Comparator<Station> STATIONS = Comparator.comparing(Station::name)
        .thenComparing(Station::ownerCode).thenComparing(Station::id);
    private static final Comparator<Path> PATH_COST = Comparator.comparingLong(Path::cents)
        .thenComparingInt(Path::legs).thenComparing(Path::station, STATIONS);
    private static final Comparator<Leg> DEPARTURES = Comparator.comparing(Leg::to, STATIONS)
        .thenComparing(Leg::code).thenComparing(Leg::line);

    private final Map<Station, List<Leg>> outgoing = new HashMap<>();

    RailPlanner(Collection<Station> stations, Collection<Line> lines, Collection<Price> prices) {
        Map<Stop, Station> locations = resolveStops(stations);
        Map<String, List<Line>> operatorLines = new HashMap<>();
        for (Line line : lines) operatorLines.computeIfAbsent(line.operator(), ignored -> new ArrayList<>()).add(line);
        for (Price price : prices) {
            Station from = locations.get(stop(price.operator(), price.from()));
            Station to = locations.get(stop(price.operator(), price.to()));
            if (from == null || to == null || from.equals(to) || price.cents() < 0 || price.cents() > Input.MAX_CASH) continue;

            Line line = route(operatorLines.getOrDefault(price.operator(), List.of()), price.from(), price.to());
            if (line == null) continue;
            Leg leg = new Leg(from, to, price.operator(), price.code(), line.name(), price.from(), price.to(), price.cents());
            outgoing.computeIfAbsent(from, ignored -> new ArrayList<>()).add(leg);
        }
        outgoing.values().forEach(legs -> legs.sort(DEPARTURES));
    }

    private static Map<Stop, Station> resolveStops(Collection<Station> stations) {
        Map<Stop, Station> locations = new HashMap<>();
        Set<Stop> ambiguous = new HashSet<>();
        for (Station station : stations) {
            for (String operator : station.operators()) {
                Stop stop = stop(operator, station.name());
                Station previous = locations.putIfAbsent(stop, station);
                if (previous != null && !previous.id().equals(station.id())) ambiguous.add(stop);
            }
        }
        ambiguous.forEach(locations::remove);
        return locations;
    }

    private static Stop stop(String operator, String name) {
        return new Stop(operator, name.toLowerCase(Locale.ROOT));
    }

    private static Line route(List<Line> lines, String from, String to) {
        Line selected = null;
        int shortest = Integer.MAX_VALUE;
        for (Line line : lines) {
            int start = stopIndex(line, from);
            int end = stopIndex(line, to);
            if (start < 0 || end < 0) continue;
            int distance = Math.abs(start - end);
            if (distance < shortest || (distance == shortest && selected != null && line.name().compareTo(selected.name()) < 0)) {
                selected = line;
                shortest = distance;
            }
        }
        return selected;
    }

    private static int stopIndex(Line line, String name) {
        for (int index = 0; index < line.stops().size(); index++) {
            if (line.stops().get(index).equalsIgnoreCase(name)) return index;
        }
        return -1;
    }

    List<Station> origins() {
        return outgoing.keySet().stream().sorted(STATIONS).toList();
    }

    Search search(Station from) {
        Map<Station, Path> best = new HashMap<>();
        PriorityQueue<Path> queue = new PriorityQueue<>(PATH_COST);
        Path start = new Path(from, 0, 0, null);
        queue.add(start);
        best.put(from, start);
        while (!queue.isEmpty()) {
            Path current = queue.remove();
            if (current != best.get(current.station())) continue;
            for (Leg leg : outgoing.getOrDefault(current.station(), List.of())) {
                if (leg.cents() > Input.MAX_CASH - current.cents()) continue;
                Path candidate = new Path(leg.to(), current.cents() + leg.cents(), current.legs() + 1, leg);
                Path previous = best.get(leg.to());
                if (previous != null && PATH_COST.compare(candidate, previous) >= 0) continue;
                best.put(leg.to(), candidate);
                queue.add(candidate);
            }
        }
        return new Search(from, best);
    }

    static final class Search {
        private final Station from;
        private final Map<Station, Path> best;

        private Search(Station from, Map<Station, Path> best) {
            this.from = from;
            this.best = best;
        }

        List<Station> destinations() {
            return best.keySet().stream().filter(station -> !station.equals(from)).sorted(STATIONS).toList();
        }

        long fare(Station destination) {
            return best.get(destination).cents();
        }

        Journey journey(Station destination) {
            Path end = best.get(destination);
            if (end == null || end.last() == null) return null;
            ArrayDeque<Leg> legs = new ArrayDeque<>();
            for (Path path = end; path.last() != null; path = best.get(path.last().from())) {
                legs.addFirst(path.last());
            }
            return new Journey(from, destination, List.copyOf(legs), end.cents());
        }
    }
}
