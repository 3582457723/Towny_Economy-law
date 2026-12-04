package dev.townyeconomylaw;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

final class FoodCatalog {
    private record Food(String id, String label, Material material, int nutrition) {}

    private static final Set<String> EMPTY_CUPS = Set.of("glass_cup", "tea_cup", "mug");
    private static final Set<String> EDIBLE_BLOCKS = Set.of("silken_tofu", "firm_tofu", "stone_tofu", "butter", "cheese");
    private static final Set<String> BOTTLED_FOODS = Set.of("soy_milk", "cream");
    private static final Set<String> NOODLE_BLOCKS = Set.of("raw_ramen_block", "raw_udon_block", "raw_soba_block");

    private final Plugin plugin;
    private final NamespacedKey foodId;
    private final Map<String, Food> foods;

    FoodCatalog(TownyEconomyLaw plugin) {
        this.plugin = plugin;
        foodId = new NamespacedKey(plugin, "food_item");
        Map<String, Food> loaded = new LinkedHashMap<>();
        for (String[] row : rows(plugin, "pack/food.tsv", 4, 4)) {
            String id = row[0];
            if (!id.matches("[a-z][a-z0-9_]*") || row[1].isBlank() || !row[3].matches("[0-9a-fA-F]{6}")) {
                throw new IllegalStateException("Invalid food definition: " + id);
            }
            Food previous = loaded.putIfAbsent(id, definition(id, row[1], row[2]));
            if (previous != null) throw new IllegalStateException("Duplicate food definition: " + id);
        }
        foods = Collections.unmodifiableMap(loaded);
    }

    static List<String[]> rows(Plugin plugin, String path, int minimumColumns, int maximumColumns) {
        var stream = plugin.getResource(path);
        if (stream == null) throw new IllegalStateException("Missing food resource " + path);
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            return reader.lines().filter(line -> !line.isBlank() && !line.startsWith("#")).map(line -> {
                String[] fields = line.split("\t", -1);
                if (fields.length < minimumColumns || fields.length > maximumColumns) {
                    throw new IllegalStateException("Invalid row in " + path + ": " + line);
                }
                return fields;
            }).toList();
        } catch (IOException error) {
            throw new IllegalStateException("Cannot read " + path, error);
        }
    }

    private Food definition(String id, String label, String style) {
        Material material;
        int nutrition = 0;
        switch (style) {
            case "seed" -> material = Material.WHEAT_SEEDS;
            case "grain" -> material = Material.WHEAT;
            case "leaf" -> material = id.equals("tea_leaves") ? Material.GREEN_DYE : Material.KELP;
            case "powder" -> material = Material.SUGAR;
            case "vegetable" -> {
                material = Material.CARROT;
                nutrition = id.equals("grilled_corn") || id.equals("roasted_sweet_potato") ? 6 : 3;
            }
            case "fruit" -> {
                material = Material.APPLE;
                nutrition = 4;
            }
            case "block" -> {
                if (EDIBLE_BLOCKS.contains(id)) {
                    material = Material.BAKED_POTATO;
                    nutrition = 3;
                } else {
                    material = NOODLE_BLOCKS.contains(id) ? Material.NOTE_BLOCK : Material.BRICK;
                }
            }
            case "bottle" -> {
                material = BOTTLED_FOODS.contains(id) ? Material.BAKED_POTATO : Material.GLASS_BOTTLE;
                if (BOTTLED_FOODS.contains(id)) nutrition = 4;
            }
            case "cup" -> {
                material = EMPTY_CUPS.contains(id) ? Material.BOWL : Material.BAKED_POTATO;
                if (!EMPTY_CUPS.contains(id)) nutrition = 3;
            }
            case "bowl" -> {
                material = Material.MUSHROOM_STEW;
                nutrition = 8;
            }
            case "sweet", "bread" -> {
                material = Material.BREAD;
                nutrition = 4;
            }
            case "noodle" -> {
                material = Material.BAKED_POTATO;
                nutrition = 4;
            }
            case "meat" -> {
                material = Material.COOKED_PORKCHOP;
                nutrition = 7;
            }
            case "fish" -> {
                material = id.equals("grilled_saury") ? Material.COOKED_COD : Material.TROPICAL_FISH;
                nutrition = id.equals("grilled_saury") ? 6 : 2;
            }
            case "tool" -> material = id.equals("barrel") ? Material.BARREL : Material.STICK;
            default -> throw new IllegalStateException("Unknown food style " + style + " for " + id);
        }
        return new Food(id, label, material, nutrition);
    }

    boolean contains(String id) {
        return foods.containsKey(id);
    }

    Set<String> ids() {
        return foods.keySet();
    }

    ItemStack item(String id) {
        Food food = foods.get(id);
        if (food == null) throw new IllegalArgumentException("Unknown food " + id);
        ItemStack result = new ItemStack(food.material());
        var meta = result.getItemMeta();
        meta.displayName(Component.text(food.label()).decoration(TextDecoration.ITALIC, false));
        meta.setItemModel(new NamespacedKey(plugin, "food/" + id));
        meta.getPersistentDataContainer().set(foodId, PersistentDataType.STRING, id);
        if (food.nutrition() != 0) {
            var nutrition = meta.getFood();
            nutrition.setNutrition(food.nutrition());
            nutrition.setSaturation(food.nutrition() * 0.6f);
            meta.setFood(nutrition);
        }
        result.setItemMeta(meta);
        return result;
    }

    String id(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return null;
        String id = item.getItemMeta().getPersistentDataContainer().get(foodId, PersistentDataType.STRING);
        Food food = foods.get(id);
        return food != null && food.material().equals(item.getType()) ? id : null;
    }
}
