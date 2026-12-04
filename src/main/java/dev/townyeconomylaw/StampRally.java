package dev.townyeconomylaw;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataType;

import static dev.townyeconomylaw.State.require;

final class StampRally {
    enum Kind {
        STATION("駅", Material.RAIL), PORT("港", Material.OAK_BOAT), RELIGIOUS("宗教施設", Material.CANDLE);

        final String label;
        final Material icon;

        Kind(String label, Material icon) {
            this.label = label;
            this.icon = icon;
        }

        static Kind parse(String value) {
            try {
                return valueOf(value.toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException error) {
                throw new State.Rejected("地点の種類は station / port / religious です。");
            }
        }
    }

    record Point(int number, Kind kind, String name, String site, String plot, String ownership,
                 UUID world, String worldName, int x, int y, int z) {
        String coordinates() {
            var loaded = Bukkit.getWorld(world);
            return (loaded == null ? worldName : loaded.getName()) + " / " + x + ", " + y + ", " + z;
        }
    }

    record Course(String id, String name, UUID town, String townName, boolean published, boolean archived, List<Point> points) {}

    record Progress(boolean joined, Set<Integer> visited, boolean rewarded) {
        boolean completed(Course course) {
            return joined && !course.points().isEmpty() && course.points().stream().allMatch(point -> visited.contains(point.number()));
        }
    }

    private record Site(Kind kind, String name, String id) {}

    private static final String COURSES = "stamp-rally.courses";
    private static final String PROGRESS = "stamp-rally.progress";
    private final State state;
    private final Integrations api;
    private final EnterpriseLots lots;
    private final NamespacedKey courseKey;
    private final NamespacedKey holderKey;
    private final NamespacedKey souvenirKey;
    private final NamespacedKey passModel;
    private final NamespacedKey rewardModel;

    StampRally(TownyEconomyLaw plugin, State state, Integrations api, EnterpriseLots lots) {
        this.state = state;
        this.api = api;
        this.lots = lots;
        courseKey = new NamespacedKey(plugin, "stamp_rally_course");
        holderKey = new NamespacedKey(plugin, "stamp_rally_holder");
        souvenirKey = new NamespacedKey(plugin, "stamp_rally_souvenir");
        passModel = new NamespacedKey(plugin, "tour/stamp_pass");
        rewardModel = new NamespacedKey(plugin, "tour/commemorative_ticket");
    }

    void create(Player player, String title) {
        Integrations.Town town = mayor(player);
        String name = title.strip();
        require(!name.isEmpty() && name.length() <= 60, "コース名は1〜60文字です。");
        require(all().stream().noneMatch(course -> course.town().equals(town.id())
            && !course.archived() && course.name().equalsIgnoreCase(name)), "町内に同じ名前のコースがあります。");
        long sequence = Math.incrementExact(state.data().getLong("stamp-rally.sequence"));
        String id = "r" + sequence;
        state.transaction(undo -> {
            state.data().set("stamp-rally.sequence", sequence);
            state.data().set(path(id) + ".name", name);
            state.data().set(path(id) + ".town", town.id().toString());
            state.data().set(path(id) + ".town-name", town.name());
        });
        player.sendMessage("スタンプラリーの下書きを作成しました。 " + id + " / " + name);
    }

    void add(Player player, String id, Kind kind) {
        Course course = managed(player, id);
        require(!course.published() && !course.archived(), "地点を追加できるのは公開前のコースです。");
        Location location = player.getLocation();
        Integrations.PlotAccess plot = api.plotAccess(location);
        require(plot != null && plot.town().equals(course.town()), "このコースを管理する町内の地点を指定してください。");
        List<Site> sites = sites(location, plot);
        Site site = sites.stream().filter(candidate -> kind == null || candidate.kind() == kind).findFirst()
            .orElseThrow(() -> new State.Rejected("登録済みの駅・港・宗教施設に立って実行してください。"));
        require(course.points().stream().noneMatch(point -> point.site().equals(site.id())), "この施設はすでにコースに含まれています。");
        int number = course.points().size() + 1;
        String entry = path(course.id()) + ".points." + number;
        state.transaction(undo -> {
            var data = state.data();
            data.set(entry + ".kind", site.kind().name());
            data.set(entry + ".name", site.name());
            data.set(entry + ".site", site.id());
            data.set(entry + ".plot", plot.key());
            data.set(entry + ".ownership", plot.ownership());
            data.set(entry + ".world", location.getWorld().getUID().toString());
            data.set(entry + ".world-name", location.getWorld().getName());
            data.set(entry + ".x", location.getBlockX());
            data.set(entry + ".y", location.getBlockY());
            data.set(entry + ".z", location.getBlockZ());
        });
        player.sendMessage("第" + number + "地点を登録しました。 " + site.kind().label + " / " + site.name());
    }

    void publish(Player player, String id) {
        Course course = managed(player, id);
        require(!course.archived() && !course.published(), "公開前の下書きを指定してください。");
        require(!course.points().isEmpty(), "公開するには地点を登録してください。");
        require(course.points().stream().allMatch(this::available), "登録先の施設を確認できません。施設かワールドの状態を確認してください。");
        state.transaction(undo -> state.data().set(path(course.id()) + ".published", true));
        player.sendMessage("スタンプラリーを公開しました。 " + course.id());
    }

    void archive(Player player, String id) {
        Course course = managed(player, id);
        require(!course.archived(), "すでに受付を終了しているコースです。");
        state.transaction(undo -> state.data().set(path(course.id()) + ".archived", true));
        player.sendMessage("コースの受付を終了しました。 " + course.id());
    }

    List<Course> catalog(Player player) {
        Integrations.Town town = api.town(player.getUniqueId());
        return all().stream().filter(course -> visible(player, course, town)).toList();
    }

    Course course(Player player, String id) {
        Course course = read(id);
        require(visible(player, course, api.town(player.getUniqueId())), "閲覧できるコースが見つかりません。");
        return course;
    }

    private boolean visible(Player player, Course course, Integrations.Town town) {
        return (course.published() && !course.archived()) || progress(player, course).joined()
            || (town != null && course.town().equals(town.id()) && player.getUniqueId().equals(town.mayor()));
    }

    String townName(Course course) {
        Integrations.Town town = api.townById(course.town());
        return town == null ? course.townName() : town.name();
    }

    private Course managed(Player player, String id) {
        Integrations.Town town = mayor(player);
        Course course = read(id);
        require(town.id().equals(course.town()), "自分が町長を務める町のコースを指定してください。");
        return course;
    }

    private Integrations.Town mayor(Player player) {
        Integrations.Town town = api.town(player.getUniqueId());
        require(town != null && player.getUniqueId().equals(town.mayor()), "コースを管理できるのは町長です。");
        return town;
    }

    private List<Course> all() {
        return state.keys(COURSES).stream().map(this::read)
            .sorted(Comparator.comparing(Course::name).thenComparing(Course::id)).toList();
    }

    private Course read(String input) {
        String id = input.toLowerCase(Locale.ROOT);
        require(id.matches("r[1-9][0-9]{0,18}") && state.data().contains(path(id) + ".name"), "コースが見つかりません。");
        String entry = path(id);
        List<Point> points = state.keys(entry + ".points").stream().map(Integer::parseInt).sorted()
            .map(number -> readPoint(entry + ".points." + number, number)).toList();
        var data = state.data();
        return new Course(id, data.getString(entry + ".name"), UUID.fromString(data.getString(entry + ".town")),
            data.getString(entry + ".town-name"), data.getBoolean(entry + ".published"), data.getBoolean(entry + ".archived"), points);
    }

    private Point readPoint(String entry, int number) {
        var data = state.data();
        return new Point(number, Kind.valueOf(data.getString(entry + ".kind")), data.getString(entry + ".name"),
            data.getString(entry + ".site"), data.getString(entry + ".plot"), data.getString(entry + ".ownership"),
            UUID.fromString(data.getString(entry + ".world")), data.getString(entry + ".world-name"),
            data.getInt(entry + ".x"), data.getInt(entry + ".y"), data.getInt(entry + ".z"));
    }

    Progress progress(Player player, Course course) {
        String entry = progressPath(player, course);
        Set<Integer> visited = new HashSet<>();
        for (int number : state.data().getIntegerList(entry + ".visited")) visited.add(number);
        return new Progress(state.data().getBoolean(entry + ".joined"), Set.copyOf(visited), state.data().getBoolean(entry + ".rewarded"));
    }

    void join(Player player, String id) {
        Course course = course(player, id);
        require(course.published() && !course.archived(), "このコースは現在参加を受け付けていません。");
        require(!progress(player, course).joined(), "このコースには参加済みです。");
        state.transaction(undo -> {
            state.data().set(progressPath(player, course) + ".joined", true);
            give(player, item(player, course, false), undo);
        });
        player.sendMessage("スタンプラリーに参加しました。 " + course.name() + " / " + course.id());
    }

    void collect(Player player, String id) {
        Course course = course(player, id);
        Progress progress = progress(player, course);
        require(course.published() && !course.archived(), "このコースは現在収集を受け付けていません。");
        require(progress.joined(), "先にコースへ参加してください。");
        Location location = player.getLocation();
        Integrations.PlotAccess plot = api.plotAccess(location);
        List<Site> sites = plot == null ? List.of() : sites(location, plot);
        List<Point> local = course.points().stream().filter(point -> matches(point, plot, sites)).toList();
        require(!local.isEmpty(), "このコースに登録された対象の施設プロットで実行してください。");
        List<Point> added = local.stream().filter(point -> !progress.visited().contains(point.number())).toList();
        require(!added.isEmpty(), "この地点のスタンプは取得済みです。");
        Set<Integer> visited = new HashSet<>(progress.visited());
        added.forEach(point -> visited.add(point.number()));
        state.transaction(undo -> state.data().set(progressPath(player, course) + ".visited", visited.stream().sorted().toList()));
        player.sendMessage("スタンプを獲得しました。 " + added.stream().map(Point::name).toList()
            + " / " + visited.size() + "／" + course.points().size());
        if (visited.size() == course.points().size()) player.sendMessage("コースを達成しました。 /tel stamp reward " + course.id());
    }

    void reward(Player player, String id) {
        Course course = course(player, id);
        Progress progress = progress(player, course);
        require(progress.completed(course), "コースを達成すると記念乗車券を受け取れます。");
        require(!progress.rewarded(), "このコースの記念乗車券は受取済みです。");
        state.transaction(undo -> {
            state.data().set(progressPath(player, course) + ".rewarded", true);
            give(player, item(player, course, true), undo);
        });
        player.sendMessage("記念乗車券を受け取りました。 " + course.name());
    }

    String passCourse(Player player, ItemStack item) {
        if (item == null || !item.hasItemMeta()) return null;
        var tags = item.getItemMeta().getPersistentDataContainer();
        if (tags.has(souvenirKey, PersistentDataType.BYTE)) return null;
        if (!player.getUniqueId().toString().equals(tags.get(holderKey, PersistentDataType.STRING))) return null;
        return tags.get(courseKey, PersistentDataType.STRING);
    }

    private ItemStack item(Player player, Course course, boolean souvenir) {
        ItemStack item = new ItemStack(souvenir ? Material.PAPER : Material.BOOK);
        var meta = item.getItemMeta();
        meta.displayName(Component.text(souvenir ? "スタンプラリー記念乗車券" : "スタンプ台帳"));
        meta.setItemModel(souvenir ? rewardModel : passModel);
        meta.lore(List.of(Component.text(course.name() + " / " + course.id()), Component.text(townName(course)),
            Component.text(souvenir ? "コース達成記念" : "右クリックで進捗を表示")));
        var tags = meta.getPersistentDataContainer();
        tags.set(courseKey, PersistentDataType.STRING, course.id());
        tags.set(holderKey, PersistentDataType.STRING, player.getUniqueId().toString());
        if (souvenir) tags.set(souvenirKey, PersistentDataType.BYTE, (byte) 1);
        item.setItemMeta(meta);
        return item;
    }

    private void give(Player player, ItemStack item, ArrayDeque<Runnable> undo) {
        PlayerInventory inventory = player.getInventory();
        ItemStack[] storage = inventory.getStorageContents();
        require(Arrays.stream(storage).anyMatch(stack -> stack == null || stack.getType().isAir()),
            "インベントリに空きを作ってください。");
        ItemStack[] previous = Arrays.stream(storage)
            .map(stack -> stack == null ? null : stack.clone()).toArray(ItemStack[]::new);
        undo.push(() -> inventory.setStorageContents(previous));
        require(inventory.addItem(item).isEmpty(), "インベントリに空きを作ってください。");
    }

    private boolean available(Point point) {
        var world = Bukkit.getWorld(point.world());
        if (world == null) return false;
        Location location = new Location(world, point.x(), point.y(), point.z());
        Integrations.PlotAccess plot = api.plotAccess(location);
        return plot != null && matches(point, plot, sites(location, plot));
    }

    private boolean matches(Point point, Integrations.PlotAccess plot, List<Site> sites) {
        return plot != null && point.plot().equals(plot.key()) && point.ownership().equals(plot.ownership())
            && sites.stream().anyMatch(site -> point.site().equals(site.id()));
    }

    private List<Site> sites(Location location, Integrations.PlotAccess plot) {
        List<Site> result = new ArrayList<>(2);
        EnterpriseLots.Claim claim = lots.at(location);
        if (claim != null) {
            var lot = claim.lot();
            Kind kind = switch (lot.type()) {
                case "station" -> Kind.STATION;
                case "port" -> Kind.PORT;
                default -> null;
            };
            if (kind != null) {
                String name = !lot.station().isBlank() ? lot.station() : !lot.name().isBlank() ? lot.name() : kind.label;
                result.add(new Site(kind, name, kind.name() + ":" + claim.firm().id() + ":" + lot.id()));
            }
        }
        String religious = ReligiousSites.entry(plot.key());
        if (plot.ownership().equals(state.data().getString(religious + ".ownership"))) {
            result.add(new Site(Kind.RELIGIOUS, state.data().getString(religious + ".name", Kind.RELIGIOUS.label),
                Kind.RELIGIOUS.name() + ":" + plot.key()));
        }
        return result;
    }

    private String path(String id) {
        return COURSES + "." + id;
    }

    private String progressPath(Player player, Course course) {
        return PROGRESS + "." + player.getUniqueId() + "." + course.id();
    }
}
