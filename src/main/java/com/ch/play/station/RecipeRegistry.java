package com.ch.play.station;

import com.ch.play.CHPlay;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;

import java.io.File;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

/** 제작대 레시피 (recipes.yml, 모든 제작대 공용) */
public final class RecipeRegistry {

    private final CHPlay plugin;
    private final Map<String, CraftRecipe> recipes = new LinkedHashMap<>();

    public RecipeRegistry(CHPlay plugin) {
        this.plugin = plugin;
    }

    public Map<String, CraftRecipe> all() { return recipes; }
    public CraftRecipe get(String id) { return id == null ? null : recipes.get(id); }

    public void load() {
        recipes.clear();
        File f = new File(plugin.getDataFolder(), "recipes.yml");
        if (!f.exists()) {
            defaults();
            save();
            return;
        }
        YamlConfiguration y = YamlConfiguration.loadConfiguration(f);
        for (String id : y.getKeys(false)) {
            ConfigurationSection s = y.getConfigurationSection(id);
            if (s == null) continue;
            ItemStack result = s.getItemStack("result");
            if (result == null || result.getType().isAir()) continue;
            CraftRecipe r = new CraftRecipe(id, result);
            r.seconds = Math.max(1, s.getInt("seconds", 20));
            r.tier = Math.max(1, Math.min(3, s.getInt("tier", 1)));
            ConfigurationSection is = s.getConfigurationSection("ingredients");
            if (is != null) for (String k : is.getKeys(false)) {
                ItemStack it = is.getItemStack(k);
                if (it != null && !it.getType().isAir()) r.ingredients.add(it);
            }
            recipes.put(id, r);
        }
    }

    public void save() {
        YamlConfiguration y = new YamlConfiguration();
        for (CraftRecipe r : recipes.values()) {
            y.set(r.id + ".result", r.result);
            y.set(r.id + ".seconds", r.seconds);
            y.set(r.id + ".tier", r.tier);
            for (int i = 0; i < r.ingredients.size(); i++) y.set(r.id + ".ingredients." + i, r.ingredients.get(i));
        }
        try {
            plugin.getDataFolder().mkdirs();
            y.save(new File(plugin.getDataFolder(), "recipes.yml"));
        } catch (IOException e) {
            plugin.getLogger().warning("recipes.yml 저장 실패: " + e.getMessage());
        }
    }

    private void def(String id, Material result, int amount, int seconds, int tier, Object... ings) {
        CraftRecipe r = new CraftRecipe(id, new ItemStack(result, amount));
        r.seconds = seconds;
        r.tier = tier;
        for (int i = 0; i + 1 < ings.length; i += 2) r.ingredients.add(new ItemStack((Material) ings[i], (Integer) ings[i + 1]));
        recipes.put(id, r);
    }

    private void defaults() {
        def("참나무판자", Material.OAK_PLANKS, 4, 10, 1, Material.OAK_LOG, 1);
        def("막대기", Material.STICK, 4, 10, 1, Material.OAK_PLANKS, 2);
        def("횃불", Material.TORCH, 4, 10, 1, Material.STICK, 1, Material.COAL, 1);
        def("빵", Material.BREAD, 1, 20, 1, Material.WHEAT, 3);
        def("구운감자", Material.BAKED_POTATO, 1, 15, 1, Material.POTATO, 1);
        def("철주괴", Material.IRON_INGOT, 1, 30, 2, Material.RAW_IRON, 1);
        def("금주괴", Material.GOLD_INGOT, 1, 30, 2, Material.RAW_GOLD, 1);
        def("구운연어", Material.COOKED_SALMON, 1, 20, 2, Material.SALMON, 1);
        def("황금당근", Material.GOLDEN_CARROT, 1, 40, 3, Material.CARROT, 1, Material.GOLD_INGOT, 1);
    }
}
