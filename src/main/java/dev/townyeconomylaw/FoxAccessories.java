package dev.townyeconomylaw;

import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.persistence.PersistentDataType;

final class FoxAccessories implements Listener {
    private enum Kind {
        RED_BIB("red_bib", "赤い前掛け", Material.LEATHER),
        TAIL_BRAID("fox_tail_braid", "狐の尾編み", Material.STRING);

        final String id;
        final String label;
        final Material carrier;

        Kind(String id, String label, Material carrier) {
            this.id = id;
            this.label = label;
            this.carrier = carrier;
        }
    }

    private final TownyEconomyLaw plugin;
    private final NamespacedKey accessoryKey;
    private final List<NamespacedKey> recipes = new ArrayList<>();

    FoxAccessories(TownyEconomyLaw plugin) {
        this.plugin = plugin;
        accessoryKey = new NamespacedKey(plugin, "fox_accessory");
    }

    String kind(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return null;
        String id = item.getItemMeta().getPersistentDataContainer().get(accessoryKey, PersistentDataType.STRING);
        for (Kind kind : Kind.values()) {
            if (kind.id.equals(id) && item.getType() == kind.carrier) return id;
        }
        return null;
    }

    void register() {
        add(Kind.RED_BIB, Material.RED_WOOL, "S S", "RRR", "RRR");
        add(Kind.TAIL_BRAID, Material.RED_DYE, "S S", "SRS", " S ");
        for (Player player : Bukkit.getOnlinePlayers()) player.discoverRecipes(recipes);
    }

    private void add(Kind kind, Material red, String... shape) {
        var key = new NamespacedKey(plugin, "fox_" + kind.id);
        var recipe = new ShapedRecipe(key, item(kind)).shape(shape);
        recipe.setIngredient('S', Material.STRING);
        recipe.setIngredient('R', red);
        if (!Bukkit.addRecipe(recipe)) throw new IllegalStateException("Could not register " + key);
        recipes.add(key);
    }

    private ItemStack item(Kind kind) {
        ItemStack item = new ItemStack(kind.carrier);
        var meta = item.getItemMeta();
        meta.displayName(line(kind.label));
        meta.lore(List.of(line("飼いならした白狐に右クリックで付ける")));
        meta.setItemModel(new NamespacedKey(plugin, "fox/" + kind.id));
        meta.getPersistentDataContainer().set(accessoryKey, PersistentDataType.STRING, kind.id);
        item.setItemMeta(meta);
        return item;
    }

    private static Component line(String text) {
        return Component.text(text).decoration(TextDecoration.ITALIC, false);
    }

    void unregister() {
        for (NamespacedKey key : recipes) Bukkit.removeRecipe(key);
        recipes.clear();
    }

    @EventHandler
    public void join(PlayerJoinEvent event) {
        event.getPlayer().discoverRecipes(recipes);
    }
}
