package dev.townyeconomylaw;

import java.util.Comparator;
import java.util.UUID;
import java.util.function.Function;
import java.util.random.RandomGenerator;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.entity.Fox;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import static dev.townyeconomylaw.State.require;

final class FoxBreeding {
    enum Action {
        FEED(0, "油揚げ"), BIB(1, "赤い前掛け"), BRAID(2, "狐の尾編み");

        final int bit;
        final String label;

        Action(int bit, String label) {
            this.bit = bit;
            this.label = label;
        }
    }

    private static final int RADIUS = 6;
    private static final int FEED_WINDOW = 600;
    private static final int COOLDOWN = 6000;
    private static final int DAY = 24_000;
    private static final int WHITE_ODDS = 100_000;
    private static final int BOTH_ACCESSORIES = Action.BIB.bit | Action.BRAID.bit;

    private final GameFoxes foxes;
    private final FoodCatalog food;
    private final GameCalendar calendar;
    private final Function<ItemStack, String> accessory;
    private final RandomGenerator random;
    private final NamespacedKey fedWorld;
    private final NamespacedKey fedUntil;
    private final NamespacedKey birthWorld;
    private final NamespacedKey birthTick;
    private final NamespacedKey gear;

    FoxBreeding(Plugin plugin, GameFoxes foxes, FoodCatalog food, GameCalendar calendar,
               Function<ItemStack, String> accessory, RandomGenerator random) {
        this.foxes = foxes;
        this.food = food;
        this.calendar = calendar;
        this.accessory = accessory;
        this.random = random;
        fedWorld = new NamespacedKey(plugin, "fox_breeding_world");
        fedUntil = new NamespacedKey(plugin, "fox_breeding_until");
        birthWorld = new NamespacedKey(plugin, "fox_white_birth_world");
        birthTick = new NamespacedKey(plugin, "fox_white_birth_tick");
        gear = new NamespacedKey(plugin, "fox_white_accessories");
    }

    Action action(ItemStack item) {
        if ("fried_tofu".equals(food.id(item))) return Action.FEED;
        String id = accessory.apply(item);
        if ("red_bib".equals(id)) return Action.BIB;
        return "fox_tail_braid".equals(id) ? Action.BRAID : null;
    }

    void interact(Player player, Fox fox, Action action) {
        require(player.getUniqueId().equals(foxes.owner(fox)), "自分で飼いならしたキツネに使ってください。");
        if (action == Action.FEED) feed(player, fox);
        else equip(player, fox, action);
    }

    private void feed(Player player, Fox fox) {
        require(eligible(fox), "繁殖できる成獣のキツネに油揚げを与えてください。");
        Location location = fox.getLocation();
        World world = fox.getWorld();
        long now = calendar.elapsedTicks(world);
        require(!ready(fox, now), "このキツネには油揚げを与えました。近くの別のキツネに与えてください。");
        Fox mate = fox.getNearbyEntities(RADIUS, RADIUS, RADIUS).stream()
            .filter(Fox.class::isInstance).map(Fox.class::cast)
            .filter(other -> !fox.equals(other) && other.getWorld().equals(world) && eligible(other) && ready(other, now))
            .filter(other -> other.getLocation().distanceSquared(location) <= RADIUS * RADIUS)
            .min(Comparator.comparingDouble((Fox other) -> other.getLocation().distanceSquared(location))
                .thenComparing(Fox::getUniqueId)).orElse(null);
        if (mate == null) {
            foxes.feedBreedingFood(player, fox);
            var data = fox.getPersistentDataContainer();
            data.set(fedWorld, PersistentDataType.STRING, world.getUID().toString());
            data.set(fedUntil, PersistentDataType.LONG, Math.min(now, Long.MAX_VALUE - FEED_WINDOW) + FEED_WINDOW);
            player.sendMessage("近くでもう1匹のキツネに油揚げを与えると繁殖できます。");
            return;
        }
        breed(player, fox, mate, location, now);
    }

    private void breed(Player player, Fox fox, Fox mate, Location location, long now) {
        int age = fox.getAge();
        int mateAge = mate.getAge();
        fox.setAge(COOLDOWN);
        mate.setAge(COOLDOWN);
        Fox kit = null;
        boolean white = random.nextInt(WHITE_ODDS) == 0;
        try {
            World world = fox.getWorld();
            kit = world.spawn(location, Fox.class, SpawnReason.BREEDING, baby -> {
                baby.setBaby();
                baby.setFoxType(white ? Fox.Type.SNOW : Fox.Type.RED);
                if (white) {
                    var data = baby.getPersistentDataContainer();
                    data.set(birthWorld, PersistentDataType.STRING, world.getUID().toString());
                    data.set(birthTick, PersistentDataType.LONG, now);
                }
            });
            require(kit.isValid(), "この場所ではキツネを繁殖できません。");
            require(action(player.getInventory().getItemInMainHand()) == Action.FEED, "油揚げを持ったまま繁殖させてください。");
            foxes.tame(player, kit);
        } catch (RuntimeException failed) {
            if (kit != null) kit.remove();
            fox.setAge(age);
            mate.setAge(mateAge);
            throw failed;
        }
        clearFeed(fox);
        clearFeed(mate);
        foxes.feedBreedingFood(player, fox);
        player.sendMessage(white ? "白い子ギツネが生まれました。白い毛色を保つには、1ゲーム日以内に赤い前掛けと狐の尾編みを装着してください。"
            : "子ギツネが生まれました。");
    }

    private boolean eligible(Fox fox) {
        return fox.isValid() && !fox.isDead() && fox.isAdult() && fox.canBreed()
            && foxes.owner(fox) != null && !foxes.protectedByRescue(fox);
    }

    private boolean ready(Fox fox, long now) {
        var data = fox.getPersistentDataContainer();
        return fox.getWorld().getUID().toString().equals(data.get(fedWorld, PersistentDataType.STRING))
            && now < data.getOrDefault(fedUntil, PersistentDataType.LONG, 0L);
    }

    private void clearFeed(Fox fox) {
        var data = fox.getPersistentDataContainer();
        data.remove(fedWorld);
        data.remove(fedUntil);
    }

    private void equip(Player player, Fox fox, Action action) {
        updateCoat(fox);
        var data = fox.getPersistentDataContainer();
        require(data.has(birthTick, PersistentDataType.LONG) && fox.getFoxType() == Fox.Type.SNOW,
            "繁殖で生まれた白いキツネに使ってください。");
        int equipped = data.getOrDefault(gear, PersistentDataType.INTEGER, 0);
        require((equipped & action.bit) == 0, "このキツネはすでに「" + action.label + "」を着けています。");
        int updated = equipped | action.bit;
        data.set(gear, PersistentDataType.INTEGER, updated);
        foxes.consume(player);
        player.sendMessage("「" + action.label + "」を装着しました。"
            + (updated == BOTH_ACCESSORIES ? "白い毛色を保てるようになりました。" : "両方の装飾をそろえると白い毛色を保てます。"));
    }

    void updateCoat(Fox fox) {
        PersistentDataContainer data = fox.getPersistentDataContainer();
        Long born = data.get(birthTick, PersistentDataType.LONG);
        if (born == null || data.getOrDefault(gear, PersistentDataType.INTEGER, 0) == BOTH_ACCESSORIES) return;
        String world = data.get(birthWorld, PersistentDataType.STRING);
        if (world == null || calendar.elapsedTicks(UUID.fromString(world)) - born < DAY) return;
        fox.setFoxType(Fox.Type.RED);
        data.remove(birthWorld);
        data.remove(birthTick);
        data.remove(gear);
    }

    void showCoat(Player player, Fox fox) {
        updateCoat(fox);
        if (fox.getFoxType() != Fox.Type.SNOW) {
            player.sendMessage("毛色 赤");
            return;
        }
        var data = fox.getPersistentDataContainer();
        if (!data.has(birthTick, PersistentDataType.LONG)) {
            player.sendMessage("毛色 白");
            return;
        }
        int equipped = data.getOrDefault(gear, PersistentDataType.INTEGER, 0);
        player.sendMessage("毛色 白 / 赤い前掛け " + ((equipped & Action.BIB.bit) != 0 ? "装着済み" : "未装着")
            + " / 狐の尾編み " + ((equipped & Action.BRAID.bit) != 0 ? "装着済み" : "未装着"));
    }
}
