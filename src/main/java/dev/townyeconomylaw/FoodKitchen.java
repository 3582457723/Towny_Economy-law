package dev.townyeconomylaw;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BiFunction;
import org.bukkit.GameMode;
import org.bukkit.Keyed;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.data.Ageable;
import org.bukkit.block.data.type.Leaves;
import org.bukkit.entity.Item;
import org.bukkit.entity.Pig;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.FurnaceRecipe;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;
import org.bukkit.inventory.RecipeChoice;
import org.bukkit.inventory.ShapelessRecipe;

final class FoodKitchen implements Listener {
    private static final String CROPS = "food-crops";
    private static final Map<String, String> EARLY_PRODUCE = Map.of("corn", "young_corn", "soybean", "edamame");

    private final TownyEconomyLaw plugin;
    private final State state;
    private final Government government;
    private final GameHerbs herbs;
    private final FoodCatalog catalog;
    private final List<NamespacedKey> registered = new ArrayList<>();
    private BiFunction<Location, ItemStack, ItemStack> harvestBrand = (location, stack) -> null;

    FoodKitchen(TownyEconomyLaw plugin, State state, Government government, GameHerbs herbs, FoodCatalog catalog) {
        this.plugin = plugin;
        this.state = state;
        this.government = government;
        this.herbs = herbs;
        this.catalog = catalog;
    }

    void setHarvestBrand(BiFunction<Location, ItemStack, ItemStack> harvestBrand) {
        this.harvestBrand = harvestBrand;
    }

    void register() {
        for (String[] row : FoodCatalog.rows(plugin, "food/recipes.tsv", 3, 4)) {
            String result = row[0];
            String operation = row[1];
            List<RecipeChoice> ingredients = List.of(row[2].split(" ")).stream().map(this::ingredient).toList();
            ItemStack output = catalog.item(result);
            if (row.length == 4) {
                int amount = Integer.parseInt(row[3]);
                if (amount < 1 || amount > output.getMaxStackSize()) {
                    throw new IllegalStateException("Invalid recipe output amount: " + result);
                }
                output.setAmount(amount);
            }
            NamespacedKey recipeId = new NamespacedKey(plugin, "food_kitchen/" + result);
            if ("craft".equals(operation) && !ingredients.isEmpty() && ingredients.size() <= 9) {
                ShapelessRecipe recipe = new ShapelessRecipe(recipeId, output);
                ingredients.forEach(recipe::addIngredient);
                add(recipe);
            } else if ("furnace".equals(operation) && ingredients.size() == 1) {
                add(new FurnaceRecipe(recipeId, output, ingredients.getFirst(), 0.15F, 200));
            } else {
                throw new IllegalStateException("Invalid food recipe: " + result);
            }
        }
        for (Player player : plugin.getServer().getOnlinePlayers()) player.discoverRecipes(registered);
    }

    @EventHandler
    public void join(PlayerJoinEvent event) {
        event.getPlayer().discoverRecipes(registered);
    }

    void unregister() {
        for (NamespacedKey key : registered) plugin.getServer().removeRecipe(key);
        registered.clear();
    }

    private <T extends Recipe & Keyed> void add(T recipe) {
        if (!plugin.getServer().addRecipe(recipe)) throw new IllegalStateException("Could not register food recipe " + recipe.getKey());
        registered.add(recipe.getKey());
    }

    private RecipeChoice ingredient(String token) {
        if (token.equals("HERB_TEA_LEAVES")) {
            return new RecipeChoice.ExactChoice(herbs.item(GameHerbs.Kind.TEA_LEAVES));
        }
        if (catalog.contains(token)) return new RecipeChoice.ExactChoice(catalog.item(token));
        Material material = Material.getMaterial(token);
        if (material == null || !material.isItem()) throw new IllegalStateException("Unknown recipe ingredient " + token);
        return new RecipeChoice.ExactChoice(new ItemStack(material));
    }

    private boolean usable(Player player) {
        return player.getGameMode() == GameMode.SURVIVAL && !government.jailed(player);
    }

    private boolean seed(String id) {
        return id != null && id.endsWith("_seed") && catalog.contains(id);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void plant(BlockPlaceEvent event) {
        Block block = event.getBlockPlaced();
        if (block.getType() != Material.WHEAT) return;
        String path = path(block);
        String id = catalog.id(event.getItemInHand());
        if (!seed(id) && !state.data().contains(path)) return;
        if (government.jailed(event.getPlayer())) {
            event.setCancelled(true);
            return;
        }
        try {
            state.transaction(undo -> state.data().set(path, seed(id) ? id : null));
        } catch (RuntimeException error) {
            event.setCancelled(true);
            plugin.run(event.getPlayer(), () -> { throw error; });
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void harvest(BlockBreakEvent event) {
        Block block = event.getBlock();
        if (block.getType() != Material.WHEAT || !(block.getBlockData() instanceof Ageable age)) return;
        String path = path(block);
        String id = state.data().getString(path);
        if (!seed(id)) return;
        try {
            state.transaction(undo -> state.data().set(path, null));
        } catch (RuntimeException error) {
            event.setCancelled(true);
            plugin.run(event.getPlayer(), () -> { throw error; });
            return;
        }

        boolean produce = event.isDropItems() && usable(event.getPlayer());
        event.setDropItems(false);
        if (!produce) return;
        boolean mature = age.getAge() >= age.getMaximumAge();
        drop(block, id, mature ? 2 : 1, false);
        String crop = id.substring(0, id.length() - "_seed".length());
        String item = mature ? crop : age.getAge() > 0 ? EARLY_PRODUCE.get(crop) : null;
        if (item != null) drop(block, item, mature ? 2 : 1, true);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void gather(BlockBreakEvent event) {
        if (!event.isDropItems() || !usable(event.getPlayer())) return;
        Block block = event.getBlock();
        List<String> seeds = switch (block.getType()) {
            case SHORT_GRASS, TALL_GRASS -> List.of("corn", "soybean", "rice", "buckwheat", "scallion", "sesame", "black_sesame", "red_bean");
            case FERN, LARGE_FERN -> List.of("cucumber", "eggplant", "yam");
            case JUNGLE_LEAVES -> List.of("pineapple", "kiwi");
            case OAK_LEAVES -> List.of("grape", "muscat");
            case BIRCH_LEAVES -> List.of("mandarin", "chestnut");
            case POPPY -> List.of("strawberry");
            case ROOTED_DIRT -> List.of("sweet_potato");
            case LILY_PAD -> List.of("lotus_root");
            default -> List.of();
        };
        if (seeds.isEmpty()) return;
        if (block.getBlockData() instanceof Leaves leaves && leaves.isPersistent()) return;
        var random = ThreadLocalRandom.current();
        boolean guaranteed = seeds.size() == 1;
        if (guaranteed || random.nextInt(3) == 0) drop(block, seeds.get(random.nextInt(seeds.size())) + "_seed", 1, false);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void fish(PlayerFishEvent event) {
        if (event.getState() != PlayerFishEvent.State.CAUGHT_FISH || !usable(event.getPlayer())
            || !(event.getCaught() instanceof Item caught)) return;
        if (switch (caught.getItemStack().getType()) {
            case COD, SALMON, TROPICAL_FISH, PUFFERFISH -> false;
            default -> true;
        }) return;
        var random = ThreadLocalRandom.current();
        if (random.nextInt(3) == 0) {
            List<String> seafood = List.of("shrimp", "scallop", "saury");
            caught.setItemStack(catalog.item(seafood.get(random.nextInt(seafood.size()))));
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void porkBone(EntityDeathEvent event) {
        Player player = event.getEntity().getKiller();
        if (event.getEntity() instanceof Pig && player != null && usable(player)) {
            event.getDrops().add(catalog.item("pork_bone"));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void explode(BlockExplodeEvent event) {
        clear(event.blockList());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void explode(EntityExplodeEvent event) {
        clear(event.blockList());
    }

    private void clear(List<Block> blocks) {
        List<String> affected = blocks.stream().filter(block -> block.getType() == Material.WHEAT)
            .map(this::path).filter(state.data()::contains).toList();
        if (!affected.isEmpty()) state.transaction(undo -> affected.forEach(field -> state.data().set(field, null)));
    }

    private String path(Block block) {
        return CROPS + "." + block.getWorld().getUID() + ":" + block.getX() + ":" + block.getY() + ":" + block.getZ();
    }

    private void drop(Block block, String id, int amount, boolean crop) {
        ItemStack stack = catalog.item(id);
        stack.setAmount(amount);
        Location location = block.getLocation().toCenterLocation();
        block.getWorld().dropItemNaturally(location, stack);
        if (crop) {
            ItemStack sample = stack.clone();
            sample.setAmount(1);
            ItemStack specialty = harvestBrand.apply(location, sample);
            if (specialty != null) block.getWorld().dropItemNaturally(location, specialty);
        }
    }
}
