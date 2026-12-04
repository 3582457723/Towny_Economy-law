package dev.townyeconomylaw;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.NotePlayEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.Recipe;
import org.bukkit.inventory.RecipeChoice;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.ShapelessRecipe;
import org.bukkit.persistence.PersistentDataType;

import static dev.townyeconomylaw.State.require;

final class NewYearItems implements Listener {
    private static final Material PEDESTAL = Material.NOTE_BLOCK;
    private static final Material FUNDED_POCHI_BAG = Material.RECOVERY_COMPASS;
    private static final String POCHI_BAGS = "new-year.pochi-bags.";
    private static final List<String> FORTUNES = List.of("大吉", "中吉", "小吉", "吉", "末吉", "凶");
    private static final Set<String> NOODLE_BLOCKS = Set.of("raw_ramen_block", "raw_udon_block", "raw_soba_block");

    private enum Kind {
        KADOMATSU("門松", Material.BAMBOO, Material.SPRUCE_LEAVES, Material.WHEAT),
        SANPO("三方", Material.BIRCH_PLANKS, Material.BOWL, Material.STICK),
        POCHI_BAG("ポチ袋", Material.PAPER, "お年玉を入れる /tel newyear pochi <金額>"),
        OZONI("お雑煮", Material.RABBIT_STEW, "食べられます", Material.BOWL, Material.COOKED_CHICKEN, Material.CARROT, Material.WHEAT),
        OSECHI("おせち", Material.BEETROOT_SOUP, "食べられます", Material.BOWL, Material.COOKED_SALMON, Material.DRIED_KELP, Material.PUMPKIN_PIE),
        OSHIRUKO("おしるこ", Material.MUSHROOM_STEW, "食べられます", Material.BOWL, Material.COCOA_BEANS, Material.SUGAR, Material.WHEAT),
        JOYA_BELL("除夜の鐘", Material.BELL, Material.COPPER_INGOT, Material.IRON_CHAIN),
        SHICHIRIN("七輪", Material.BRICKS, Material.CHARCOAL, Material.IRON_BARS),
        OMIKUJI_BOX("おみくじ箱", Material.BARREL, Material.PAPER, Material.YELLOW_DYE),
        SAVINGS_BOX("貯金箱", Material.CLAY_BALL, Material.PINK_DYE, Material.IRON_NUGGET),
        NENGAJO("年賀状", Material.PAPER, "右クリックで新年の挨拶を表示", Material.PAPER, Material.INK_SAC, Material.RED_DYE),
        FUKUBUKURO("福袋", Material.LEATHER, "右クリックで開封", Material.RED_WOOL, Material.STRING, Material.COOKIE, Material.PUMPKIN_PIE),
        HINOKI("ヒノキ", Material.BIRCH_LOG, Material.SPRUCE_LEAVES, Material.YELLOW_DYE),
        SUGI("スギ", Material.SPRUCE_LOG, Material.SPRUCE_LEAVES, Material.GREEN_DYE),
        TORII_WOOD("鳥居の木", Material.MANGROVE_LOG, Material.RED_DYE, Material.CHARCOAL),
        SHRINE_MARKER("社号標", Material.SMOOTH_STONE, Material.GLOW_INK_SAC, Material.PAPER),
        GATE_PILLAR("門柱", Material.STONE_BRICKS, Material.POLISHED_ANDESITE, Material.SMOOTH_STONE),
        TEMIZUYA("手水舎", Material.CAULDRON, Material.WATER_BUCKET, Material.STONE_SLAB),
        KOMAINU("狛犬", Material.STONE_BRICKS, Material.COBBLESTONE, Material.BONE),
        LANTERN("灯籠", Material.LANTERN, Material.STONE_BRICKS, Material.STONE_SLAB),
        SHIMENAWA("注連縄", Material.HAY_BLOCK, Material.STRING, Material.PAPER),
        EMA("絵馬", Material.OAK_PLANKS, Material.STRING, Material.INK_SAC),
        SHRINE("お社", Material.DARK_OAK_PLANKS, Material.DARK_OAK_STAIRS, Material.RED_DYE),
        HOKORA("祠", Material.OAK_STAIRS, Material.STONE_BRICK_SLAB, Material.COPPER_INGOT),
        SAISEN_BOX("賽銭箱", Material.OAK_PLANKS, Material.OAK_TRAPDOOR, Material.GOLD_NUGGET);

        final String id = name().toLowerCase(Locale.ROOT);
        final String label;
        final String description;
        final Material carrier;
        final Material[] ingredients;

        Kind(String label, Material... ingredients) {
            this(label, PEDESTAL, "設置して飾る", ingredients);
        }

        Kind(String label, Material carrier, String description, Material... ingredients) {
            this.label = label;
            this.carrier = carrier;
            this.description = description;
            this.ingredients = ingredients;
        }

        boolean placeable() {
            return carrier == PEDESTAL;
        }

        static Kind byId(String id) {
            if (id != null) {
                for (Kind kind : values()) if (kind.id.equals(id)) return kind;
            }
            return null;
        }
    }

    private final TownyEconomyLaw plugin;
    private final Government government;
    private final FoodCatalog food;
    private final State state;
    private final Integrations api;
    private final NamespacedKey itemKey;
    private final NamespacedKey anchorKey;
    private final NamespacedKey pochiSerialKey;
    private final List<NamespacedKey> recipes = new ArrayList<>();
    private final Map<UUID, Long> recentInteractions = new HashMap<>();

    NewYearItems(TownyEconomyLaw plugin, Government government, FoodCatalog food, State state, Integrations api) {
        this.plugin = plugin;
        this.government = government;
        this.food = food;
        this.state = state;
        this.api = api;
        this.itemKey = new NamespacedKey(plugin, "new_year_item");
        this.anchorKey = new NamespacedKey(plugin, "new_year_anchor");
        this.pochiSerialKey = new NamespacedKey(plugin, "pochibukuro_serial");
    }

    static List<String> ids() {
        return Arrays.stream(Kind.values()).map(kind -> kind.id).toList();
    }

    ItemStack create(String id) {
        Kind kind = Kind.byId(id);
        require(kind != null, "正月アイテムの ID が見つかりません。");
        return item(kind);
    }

    private ItemStack item(Kind kind) {
        ItemStack item = new ItemStack(kind.carrier);
        var meta = item.getItemMeta();
        meta.displayName(line(kind.label));
        meta.lore(List.of(line(kind.description)));
        meta.setItemModel(new NamespacedKey(plugin, "new_year/" + kind.id));
        meta.getPersistentDataContainer().set(itemKey, PersistentDataType.STRING, kind.id);
        item.setItemMeta(meta);
        return item;
    }

    private Component line(String value) {
        return Component.text(value).decoration(TextDecoration.ITALIC, false);
    }

    private Kind kind(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return null;
        Kind kind = Kind.byId(item.getItemMeta().getPersistentDataContainer().get(itemKey, PersistentDataType.STRING));
        if (kind == Kind.POCHI_BAG && item.getType() == FUNDED_POCHI_BAG) return kind;
        return kind != null && kind.carrier == item.getType() ? kind : null;
    }

    void fillPochiBag(Player player, long cents) {
        require(cents > 0 && cents <= Input.MAX_CASH, "有効なお年玉の金額を指定してください。");
        PlayerInventory inventory = player.getInventory();
        ItemStack hand = inventory.getItemInMainHand();
        require(kind(hand) == Kind.POCHI_BAG && hand.getType() == Kind.POCHI_BAG.carrier
            && hand.getAmount() > 0, "空のポチ袋をメインハンドに持ってください。");

        ItemStack previous = hand.clone();
        ItemStack remainder = null;
        int spareSlot = -1;
        if (previous.getAmount() > 1) {
            ItemStack[] storage = inventory.getStorageContents();
            for (int slot = 0; slot < storage.length; slot++) {
                if (slot != inventory.getHeldItemSlot() && (storage[slot] == null || storage[slot].getType().isAir())) {
                    spareSlot = slot;
                    break;
                }
            }
            require(spareSlot >= 0, "空のポチ袋を1枚だけ持つか、インベントリを1枠空けてください。");
            remainder = previous.clone();
            remainder.setAmount(previous.getAmount() - 1);
        }

        String serial = UUID.randomUUID().toString();
        ItemStack funded = fundedPochiBag(serial, cents);
        int slot = spareSlot;
        ItemStack unfilled = remainder;
        state.transaction(undo -> {
            api.economy(undo, player.getUniqueId(), cents, false);
            state.data().set(POCHI_BAGS + serial, cents);
            undo.push(() -> {
                inventory.setItemInMainHand(previous);
                if (slot >= 0) inventory.setItem(slot, null);
            });
            if (slot >= 0) inventory.setItem(slot, unfilled);
            inventory.setItemInMainHand(funded);
        });
        player.sendMessage("ポチ袋にお年玉を入れました。 " + Input.money(cents));
    }

    private ItemStack fundedPochiBag(String serial, long cents) {
        ItemStack funded = new ItemStack(FUNDED_POCHI_BAG);
        var meta = funded.getItemMeta();
        meta.displayName(line("お年玉入りポチ袋"));
        meta.lore(List.of(line("お年玉 " + Input.money(cents)), line("渡した相手が右クリックで受け取れます")));
        meta.setItemModel(new NamespacedKey(plugin, "new_year/pochi_bag_filled"));
        meta.setMaxStackSize(1);
        var tags = meta.getPersistentDataContainer();
        tags.set(itemKey, PersistentDataType.STRING, Kind.POCHI_BAG.id);
        tags.set(pochiSerialKey, PersistentDataType.STRING, serial);
        funded.setItemMeta(meta);
        return funded;
    }

    private void openPochiBag(Player player) {
        PlayerInventory inventory = player.getInventory();
        ItemStack hand = inventory.getItemInMainHand();
        require(kind(hand) == Kind.POCHI_BAG, "ポチ袋をメインハンドに持ってください。");
        if (hand.getType() == Kind.POCHI_BAG.carrier) {
            player.sendMessage(Kind.POCHI_BAG.description);
            return;
        }
        String serial = hand.getItemMeta().getPersistentDataContainer().get(pochiSerialKey, PersistentDataType.STRING);
        require(serial != null && serial.matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")
            && hand.getAmount() == 1, "有効なお年玉入りポチ袋を1枚持ってください。");
        String path = POCHI_BAGS + serial;
        long cents = state.data().getLong(path);
        require(cents > 0, "このポチ袋のお年玉は受け取り済みです。");
        ItemStack previous = hand.clone();
        state.transaction(undo -> {
            api.economy(undo, player.getUniqueId(), cents, true);
            state.data().set(path, null);
            undo.push(() -> inventory.setItemInMainHand(previous));
            inventory.setItemInMainHand(null);
        });
        player.sendMessage("お年玉を受け取りました。 " + Input.money(cents));
    }

    private String noodleBlock(ItemStack item) {
        if (item == null || item.getType() != PEDESTAL) return null;
        String id = food.id(item);
        return id != null && NOODLE_BLOCKS.contains(id) ? id : null;
    }

    private ItemStack decoration(ItemStack item) {
        Kind kind = kind(item);
        if (kind != null && kind.placeable()) return item(kind);
        String noodle = noodleBlock(item);
        return noodle == null ? null : food.item(noodle);
    }

    void register() {
        for (Kind kind : Kind.values()) {
            NamespacedKey key = new NamespacedKey(plugin, "new_year_" + kind.id);
            Recipe recipe;
            if (kind == Kind.POCHI_BAG) {
                ShapedRecipe pouch = new ShapedRecipe(key, item(kind));
                pouch.shape("P P", "P P", "PPP");
                pouch.setIngredient('P', new RecipeChoice.ExactChoice(new ItemStack(Material.PAPER)));
                recipe = pouch;
            } else {
                ShapelessRecipe festive = new ShapelessRecipe(key, item(kind));
                for (Material material : kind.ingredients) {
                    festive.addIngredient(new RecipeChoice.ExactChoice(new ItemStack(material)));
                }
                recipe = festive;
            }
            if (!plugin.getServer().addRecipe(recipe)) {
                throw new IllegalStateException("Could not register festive recipe " + key);
            }
            recipes.add(key);
        }
        for (var world : Bukkit.getWorlds()) cleanDisplays(world.getEntitiesByClass(ItemDisplay.class));
        for (Player player : Bukkit.getOnlinePlayers()) player.discoverRecipes(recipes);
    }

    void unregister() {
        for (NamespacedKey recipe : recipes) plugin.getServer().removeRecipe(recipe);
        recipes.clear();
        recentInteractions.clear();
    }

    @EventHandler
    public void join(PlayerJoinEvent event) {
        event.getPlayer().discoverRecipes(recipes);
    }

    @EventHandler
    public void quit(PlayerQuitEvent event) {
        recentInteractions.remove(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void place(BlockPlaceEvent event) {
        Block block = event.getBlockPlaced();
        if (!event.canBuild() || block.getType() != PEDESTAL) return;
        ItemStack placed = decoration(event.getItemInHand());
        float yaw = 90f * Math.round(event.getPlayer().getLocation().getYaw() / 90f);
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (event.isCancelled() || block.getType() != PEDESTAL) return;
            removeDisplays(block);
            if (placed == null) return;
            block.getWorld().spawn(displayLocation(block), ItemDisplay.class, display -> {
                display.setItemStack(placed);
                display.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.FIXED);
                display.setBillboard(Display.Billboard.FIXED);
                display.setRotation(yaw, 0);
                display.setPersistent(true);
                display.setInvulnerable(true);
                display.setGravity(false);
                display.getPersistentDataContainer().set(anchorKey, PersistentDataType.INTEGER_ARRAY, coordinates(block));
            });
        });
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void broken(BlockBreakEvent event) {
        Block block = event.getBlock();
        if (block.getType() != PEDESTAL) return;
        List<ItemDisplay> displayed = displays(block);
        if (displayed.isEmpty()) return;
        boolean drop = event.isDropItems() && event.getPlayer().getGameMode() != GameMode.CREATIVE;
        event.setDropItems(false);
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (event.isCancelled() || block.getType() == PEDESTAL) return;
            ItemStack returned = decoration(displayed.getFirst().getItemStack());
            for (ItemDisplay display : displayed) display.remove();
            if (drop && returned != null) block.getWorld().dropItemNaturally(block.getLocation().clone().add(.5, .5, .5), returned);
        });
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void blockExplosion(BlockExplodeEvent event) {
        clearExploded(event.blockList());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void entityExplosion(EntityExplodeEvent event) {
        clearExploded(event.blockList());
    }

    private void clearExploded(List<Block> blocks) {
        List<Block> candidates = blocks.stream().filter(block -> block.getType() == PEDESTAL).toList();
        if (!candidates.isEmpty()) Bukkit.getScheduler().runTask(plugin, () -> {
            for (Block block : candidates) if (block.getType() != PEDESTAL) removeDisplays(block);
        });
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void pistonExtend(BlockPistonExtendEvent event) {
        if (movesDecoration(event.getBlocks())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void pistonRetract(BlockPistonRetractEvent event) {
        if (movesDecoration(event.getBlocks())) event.setCancelled(true);
    }

    private boolean movesDecoration(List<Block> blocks) {
        return blocks.stream().anyMatch(block -> block.getType() == PEDESTAL && !displays(block).isEmpty());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void note(NotePlayEvent event) {
        if (!displays(event.getBlock()).isEmpty()) event.setCancelled(true);
    }

    @EventHandler
    public void chunkLoaded(EntitiesLoadEvent event) {
        cleanDisplays(event.getEntities().stream().filter(ItemDisplay.class::isInstance).map(ItemDisplay.class::cast).toList());
    }

    private void cleanDisplays(Iterable<ItemDisplay> displays) {
        Set<Location> retained = new HashSet<>();
        for (ItemDisplay display : displays) {
            int[] coordinates = display.getPersistentDataContainer().get(anchorKey, PersistentDataType.INTEGER_ARRAY);
            if (coordinates == null || coordinates.length != 3) continue;
            Block block = display.getWorld().getBlockAt(coordinates[0], coordinates[1], coordinates[2]);
            Kind kind = kind(display.getItemStack());
            boolean validItem = kind != null && kind.placeable() || noodleBlock(display.getItemStack()) != null;
            if (block.getType() != PEDESTAL || display.getLocation().distanceSquared(displayLocation(block)) > .25
                || !validItem || !retained.add(block.getLocation())) display.remove();
        }
    }

    private List<ItemDisplay> displays(Block block) {
        return block.getWorld().getNearbyEntities(displayLocation(block), .35, .35, .35, ItemDisplay.class::isInstance).stream()
            .map(ItemDisplay.class::cast).filter(display -> Arrays.equals(coordinates(block),
                display.getPersistentDataContainer().get(anchorKey, PersistentDataType.INTEGER_ARRAY))).toList();
    }

    private void removeDisplays(Block block) {
        for (ItemDisplay display : displays(block)) display.remove();
    }

    private int[] coordinates(Block block) {
        return new int[]{block.getX(), block.getY(), block.getZ()};
    }

    private Location displayLocation(Block block) {
        return block.getLocation().clone().add(.5, 1.5, .5);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void interact(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND || (event.getAction() != Action.RIGHT_CLICK_AIR
            && event.getAction() != Action.RIGHT_CLICK_BLOCK)) return;
        Player player = event.getPlayer();
        if (government.jailed(player) || !player.hasPermission("townyeconomylaw.use")) return;
        Block block = event.getClickedBlock();
        if (block != null && event.useInteractedBlock() == Event.Result.DENY) return;

        if (block != null && block.getType() == PEDESTAL && !player.isSneaking()) {
            List<ItemDisplay> displays = displays(block);
            if (!displays.isEmpty()) {
                Kind kind = kind(displays.getFirst().getItemStack());
                event.setCancelled(true);
                if (kind != null) useDecoration(player, block, kind);
                return;
            }
        }

        Kind kind = kind(event.getItem());
        if (kind == null || (kind != Kind.POCHI_BAG && kind != Kind.NENGAJO && kind != Kind.FUKUBUKURO)) return;
        if (block != null && event.useItemInHand() == Event.Result.DENY) return;
        event.setCancelled(true);
        if (!ready(player)) return;
        switch (kind) {
            case POCHI_BAG -> plugin.run(player, () -> openPochiBag(player));
            case FUKUBUKURO -> openGift(player, item(List.of(Kind.OZONI, Kind.OSECHI, Kind.OSHIRUKO)
                .get(ThreadLocalRandom.current().nextInt(3))));
            case NENGAJO -> player.sendMessage("あけましておめでとうございます！ 本年もよろしくお願いします。");
            default -> { }
        }
    }

    private void useDecoration(Player player, Block block, Kind kind) {
        if (!ready(player)) return;
        Location location = block.getLocation();
        switch (kind) {
            case JOYA_BELL -> block.getWorld().playSound(location, Sound.BLOCK_BELL_USE, 1f, .7f);
            case OMIKUJI_BOX -> player.sendMessage("おみくじ / " + FORTUNES.get(ThreadLocalRandom.current().nextInt(FORTUNES.size())));
            case SHICHIRIN -> block.getWorld().playSound(location, Sound.BLOCK_CAMPFIRE_CRACKLE, .8f, 1f);
            case TEMIZUYA -> {
                block.getWorld().playSound(location, Sound.ITEM_BUCKET_EMPTY, .65f, 1.2f);
                player.sendMessage("手水舎で手を清めました。");
            }
            case SAISEN_BOX -> {
                if (player.getInventory().getItemInMainHand().getType() == Material.GOLD_NUGGET) {
                    if (player.getGameMode() != GameMode.CREATIVE) consume(player);
                    block.getWorld().playSound(location, Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1f, 1f);
                    player.sendMessage("金塊を1個お供えしました。");
                } else player.sendMessage("金塊を手に持って右クリックするとお供えできます。");
            }
            default -> { }
        }
    }

    private boolean ready(Player player) {
        long now = System.nanoTime();
        long previous = recentInteractions.getOrDefault(player.getUniqueId(), now - 1_000_000_000L);
        if (now - previous < 800_000_000L) return false;
        recentInteractions.put(player.getUniqueId(), now);
        return true;
    }

    private void openGift(Player player, ItemStack gift) {
        consume(player);
        for (ItemStack rest : player.getInventory().addItem(gift).values()) {
            player.getWorld().dropItemNaturally(player.getLocation(), rest);
        }
        player.sendMessage("包みを開けました。");
    }

    private void consume(Player player) {
        ItemStack item = player.getInventory().getItemInMainHand();
        if (item.getAmount() == 1) player.getInventory().setItemInMainHand(null);
        else item.setAmount(item.getAmount() - 1);
    }
}
