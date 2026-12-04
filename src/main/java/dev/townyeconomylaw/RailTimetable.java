package dev.townyeconomylaw;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.entity.Player;

import static dev.townyeconomylaw.State.require;

final class RailTimetable {
    private static final long TICKS_PER_DAY = 24_000;
    private static final long MINUTES_PER_DAY = 24 * 60;
    private static final int MAX_SERVICES = 128;
    private static final int LIST_PAGE_SIZE = 10;

    private record Service(String id, String route, boolean reverse, int minute, int hopMinutes,
                           int delay, boolean cancelled, String notice) {
        String status() {
            return operation(cancelled, delay);
        }
    }

    record Occurrence(long scheduledTick, long departureTick, long now) {
        long waitTicks() {
            return departureTick - now;
        }

        String display() {
            long days = departureTick / TICKS_PER_DAY - now / TICKS_PER_DAY;
            String prefix = days == 0 ? "" : days == 1 ? "翌日 " : days + " 日後 ";
            return prefix + formatTick(departureTick);
        }
    }

    record Departure(String code, String name, String route, String destination, String world,
                     Occurrence time, int delay, boolean cancelled, String notice) {
        String status() {
            return operation(cancelled, delay);
        }

        String display() {
            return time.display() + " / " + code + " " + name + " / " + status();
        }
    }

    private final State state;
    private final Enterprises firms;
    private final Transit transit;
    private final GameCalendar calendar;

    RailTimetable(State state, Enterprises firms, Transit transit, GameCalendar calendar) {
        this.state = state;
        this.firms = firms;
        this.transit = transit;
        this.calendar = calendar;
    }

    void command(Player player, Enterprises.Firm firm, List<String> args) {
        String action = args.size() == 2 ? "list" : args.get(2).toLowerCase(Locale.ROOT);
        if (action.equals("list")) {
            require(args.size() <= 4, "使い方 train timetable list [ページ]");
            list(player, firm, args.size() == 4 ? Input.number(args.get(3), 1, MAX_SERVICES) : 1);
            return;
        }
        firms.leader(player, firm);
        require(args.size() >= 4, "使い方 train timetable <set|delay|cancel|resume|remove> <便ID>");
        String id = Input.key(args.get(3));
        String entry = root(firm) + "." + id;
        if (action.equals("set")) {
            set(player, firm, entry, args);
            return;
        }
        require(state.data().contains(entry), "その運行便は登録されていません。");
        switch (action) {
            case "delay" -> {
                require(args.size() >= 5, "使い方 train timetable delay <便ID> <分> [案内]");
                setStatus(entry, false, Input.number(args.get(4), 1, 1440), notice(args, 5));
            }
            case "cancel" -> setStatus(entry, true, 0, notice(args, 4));
            case "resume" -> {
                require(args.size() == 4, "使い方 train timetable resume <便ID>");
                setStatus(entry, false, 0, "");
            }
            case "remove" -> {
                require(args.size() == 4, "使い方 train timetable remove <便ID>");
                state.transaction(undo -> state.data().set(entry, null));
            }
            default -> throw new State.Rejected("操作は set / list / delay / cancel / resume / remove です。");
        }
        player.sendMessage("運行情報を更新しました。 " + id);
    }

    private void set(Player player, Enterprises.Firm firm, String entry, List<String> args) {
        require(args.size() == 8, "使い方 train timetable set <便ID> <路線名> <forward|reverse> <HH:mm> <駅間分>");
        Transit.Route route = transit.routes(firm).stream().filter(candidate -> candidate.name().equalsIgnoreCase(args.get(4)))
            .findFirst().orElseThrow(() -> new State.Rejected("指定の路線が見つかりません。"));
        require(route.stops().size() >= 2, "時刻表を登録するには路線に2駅以上が必要です。");
        String direction = args.get(5).toLowerCase(Locale.ROOT);
        require(direction.equals("forward") || direction.equals("reverse"), "方向は forward または reverse です。");
        boolean reverse = direction.equals("reverse");
        String start = reverse ? route.stops().getLast() : route.stops().getFirst();
        require(resolve(transit.networkStations(), firm.id(), start) != null,
            "起点駅のロットを1つ登録し、別事業者所有なら共有してください。 " + start);
        int minute = parseClock(args.get(6));
        int hop = Input.number(args.get(7), 1, 720);
        require(state.data().contains(entry) || state.keys(root(firm)).size() < MAX_SERVICES,
            "この組織の運行便は " + MAX_SERVICES + " 件までです。");
        state.transaction(undo -> {
            state.data().set(entry + ".route", route.name());
            state.data().set(entry + ".reverse", reverse);
            state.data().set(entry + ".minute", minute);
            state.data().set(entry + ".station-minutes", hop);
        });
        player.sendMessage("時刻表を登録しました。 " + start + " 発 " + formatMinute(minute));
    }

    private void setStatus(String entry, boolean cancelled, int delay, String notice) {
        state.transaction(undo -> {
            state.data().set(entry + ".cancelled", cancelled ? true : null);
            state.data().set(entry + ".delay-minutes", delay == 0 ? null : delay);
            state.data().set(entry + ".notice", notice.isEmpty() ? null : notice);
        });
    }

    private String notice(List<String> args, int start) {
        String notice = String.join(" ", args.subList(start, args.size())).strip();
        require(notice.length() <= 140, "運行案内は140文字までです。");
        return notice;
    }

    private void list(Player player, Enterprises.Firm firm, int page) {
        List<Service> services = services(firm);
        if (services.isEmpty()) {
            player.sendMessage("時刻表に登録された運行便がありません。");
            return;
        }
        int first = (page - 1) * LIST_PAGE_SIZE;
        require(first < services.size(), "そのページはありません。");
        player.sendMessage(firm.code() + " 時刻表 " + page + "/" + Math.ceilDiv(services.size(), LIST_PAGE_SIZE));
        services.stream().skip(first).limit(LIST_PAGE_SIZE).forEach(service -> player.sendMessage(
            service.id() + " / " + service.route() + " " + (service.reverse() ? "逆方向" : "順方向") + " / 起点発 "
                + formatMinute(service.minute()) + " / 駅間 " + service.hopMinutes() + " 分 / " + service.status()));
    }

    private String root(Enterprises.Firm firm) {
        return Enterprises.path(firm) + ".timetable";
    }

    private List<Service> services(Enterprises.Firm firm) {
        String root = root(firm);
        return state.keys(root).stream().sorted().map(id -> {
            String path = root + "." + id;
            var data = state.data();
            return new Service(id, data.getString(path + ".route"), data.getBoolean(path + ".reverse"),
                data.getInt(path + ".minute"), data.getInt(path + ".station-minutes"), data.getInt(path + ".delay-minutes"),
                data.getBoolean(path + ".cancelled"), data.getString(path + ".notice", ""));
        }).toList();
    }

    List<Departure> departures(Transit.NetworkStation station) {
        List<Transit.NetworkStation> stations = transit.networkStations();
        return departures(stations, station.station(), null);
    }

    List<List<String>> journeyNotices(RailPlanner.Journey journey) {
        List<Transit.NetworkStation> stations = transit.networkStations();
        return journey.legs().stream().map(leg -> {
            List<Departure> departures = departures(stations, leg.from(), leg);
            List<String> rows = new ArrayList<>();
            Departure active = departures.stream().filter(departure -> !departure.cancelled()).findFirst().orElse(null);
            appendNotice(rows, "次の運行便 ", active);
            appendNotice(rows, "運休便 ", departures.stream().filter(Departure::cancelled).findFirst().orElse(null));
            Departure delayed = departures.stream().filter(departure -> !departure.cancelled() && departure.delay() > 0).findFirst().orElse(null);
            if (delayed != active) appendNotice(rows, "遅延便 ", delayed);
            return List.copyOf(rows);
        }).toList();
    }

    private void appendNotice(List<String> rows, String prefix, Departure departure) {
        if (departure == null) return;
        rows.add(prefix + departure.display() + " （" + departure.world() + "）");
        if (!departure.notice().isEmpty()) rows.add(departure.notice());
    }

    private List<Departure> departures(List<Transit.NetworkStation> stations, RailPlanner.Station station, RailPlanner.Leg leg) {
        List<Departure> result = new ArrayList<>();
        for (String operator : station.operators()) {
            if (leg != null && !leg.operator().equals(operator)) continue;
            Transit.NetworkStation live = resolve(stations, operator, station.name());
            if (live == null || !live.station().id().equals(station.id())) continue;
            Enterprises.Firm firm = firms.get(operator);
            if (firm == null) continue;
            List<Transit.Route> routes = transit.routes(firm);
            for (Service service : services(firm)) {
                Transit.Route route = routes.stream().filter(candidate -> candidate.name().equals(service.route())).findFirst().orElse(null);
                if (route == null || (leg != null && !leg.line().equals(route.name()))) continue;
                List<String> stops = service.reverse() ? route.stops().reversed() : route.stops();
                int index = stopIndex(stops, station.name());
                if (index < 0 || index == stops.size() - 1) continue;
                if (leg != null && stopIndex(stops, leg.alighting()) <= index) continue;
                Transit.NetworkStation origin = resolve(stations, operator, stops.getFirst());
                World world = origin == null ? null : Bukkit.getWorld(origin.world());
                if (world == null) continue;
                long minute = service.minute() + (long) index * service.hopMinutes();
                Occurrence time = nextOccurrence(calendar.elapsedTicks(world), minute, service.delay());
                result.add(new Departure(firm.code(), service.id(), route.name(), stops.getLast(), world.getName(),
                    time, service.delay(), service.cancelled(), service.notice()));
            }
        }
        result.sort(Comparator.comparingLong((Departure departure) -> departure.time().waitTicks())
            .thenComparing(Departure::code).thenComparing(Departure::name));
        return result;
    }

    private static Transit.NetworkStation resolve(List<Transit.NetworkStation> stations, String operator, String name) {
        List<Transit.NetworkStation> matches = stations.stream()
            .filter(station -> station.station().name().equalsIgnoreCase(name) && station.station().operators().contains(operator))
            .limit(2).toList();
        return matches.size() == 1 ? matches.getFirst() : null;
    }

    private static int stopIndex(List<String> stops, String station) {
        for (int index = 0; index < stops.size(); index++) {
            if (stops.get(index).equalsIgnoreCase(station)) return index;
        }
        return -1;
    }

    static Occurrence nextOccurrence(long now, long minute, int delay) {
        long planned = minuteToTick(minute);
        long effective = minuteToTick(minute + delay);
        long wait = Math.floorMod(effective - Math.floorMod(now, TICKS_PER_DAY), TICKS_PER_DAY);
        long next = Math.max(effective, Math.min(now, Long.MAX_VALUE - wait) + wait);
        return new Occurrence(next - (effective - planned), next, now);
    }

    private static long minuteToTick(long minute) {
        return Math.ceilDiv(minute * TICKS_PER_DAY, MINUTES_PER_DAY);
    }

    static int parseClock(String clock) {
        require(clock.matches("(?:[01][0-9]|2[0-3]):[0-5][0-9]"), "出発時刻は 00:00〜23:59 の形式で指定してください。");
        return Integer.parseInt(clock.substring(0, 2)) * 60 + Integer.parseInt(clock.substring(3));
    }

    static String formatTick(long tick) {
        return formatMinute(Math.floorMod(tick, TICKS_PER_DAY) * MINUTES_PER_DAY / TICKS_PER_DAY);
    }

    private static String formatMinute(long minute) {
        return String.format(Locale.ROOT, "%02d:%02d", minute / 60, minute % 60);
    }

    private static String operation(boolean cancelled, int delay) {
        return cancelled ? "運休" : delay == 0 ? "定刻" : "遅延 +" + delay + " 分";
    }
}
