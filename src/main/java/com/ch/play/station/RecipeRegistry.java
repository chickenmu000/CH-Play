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
        matV1 = y.getBoolean("_mat-v1", false);
        for (String id : y.getKeys(false)) {
            ConfigurationSection s = y.getConfigurationSection(id);
            if (s == null) continue;
            ItemStack result = s.getItemStack("result");
            if (result == null || result.getType().isAir()) continue;
            CraftRecipe r = new CraftRecipe(id, result);
            r.seconds = Math.max(1, s.getInt("seconds", 20));
            r.tier = Math.max(1, Math.min(3, s.getInt("tier", 1)));
            r.research = s.getString("research", null);
            ConfigurationSection is = s.getConfigurationSection("ingredients");
            if (is != null) for (String k : is.getKeys(false)) {
                ItemStack it = is.getItemStack(k);
                if (it != null && !it.getType().isAir()) r.ingredients.add(it);
            }
            recipes.put(id, r);
        }
        feedV1 = y.getBoolean("_feed-v1", false);
        if (!feedV1) {
            addFeeds();
            feedV1 = true;
            save();
        }
        if (!y.getBoolean("_golden-v1", false) || !f.exists()) {
            // 밀 · 빵 재료 → 황금 밀
            for (CraftRecipe r : recipes.values()) r.ingredients.replaceAll(it ->
                    Materials.idOf(it) == null && (it.getType() == Material.WHEAT || it.getType() == Material.BREAD)
                            ? Materials.goldenWheat(it.getAmount()) : it);
            save();
        }
        if (!matV1) {
            // 하급 제작대 레시피 정리: 기존 하급 레시피는 빼고 강철 · 단단한 판자
            recipes.values().removeIf(r -> r.tier <= 1);
            addMaterials();
            matV1 = true;
            save();
        }
    }

    private boolean matV1;
    private boolean feedV1;

    /** 펠먹이 레시피 빼기 (펠 밥은 조리대 요리로). 빠졌으면 true */
    public boolean removeFeeds() {
        boolean ch = recipes.values().removeIf(r -> r.result != null && Materials.feedTier(r.result) > 0);
        if (ch) save();
        return ch;
    }

    /** 펠먹이 올리기: 중급(하급 제작대) · 고급(중급) · 최고급(상급) */
    private void addFeeds() {
        Object[][] fs = {
                {"중급펠먹이", 2, 1, 30, new ItemStack[]{Materials.palFeed(1, 3), Materials.goldenWheat(2)}},
                {"고급펠먹이", 3, 2, 45, new ItemStack[]{Materials.palFeed(2, 3), new ItemStack(Material.GOLDEN_CARROT, 1)}},
                {"최고급펠먹이", 4, 3, 60, new ItemStack[]{Materials.palFeed(3, 3), new ItemStack(Material.GOLDEN_CARROT, 2), new ItemStack(Material.HONEY_BOTTLE, 1)}}};
        for (Object[] f : fs) {
            String id = (String) f[0];
            if (recipes.containsKey(id)) continue;
            CraftRecipe r = new CraftRecipe(id, Materials.palFeed((Integer) f[1], 1));
            r.tier = (Integer) f[2];
            r.seconds = (Integer) f[3];
            for (ItemStack it : (ItemStack[]) f[4]) r.ingredients.add(it);
            recipes.put(id, r);
        }
    }

    private void addMaterials() {
        CraftRecipe st = new CraftRecipe("강철", Materials.steel(1));
        st.seconds = 30;
        st.tier = 1;
        st.ingredients.add(new ItemStack(Material.IRON_INGOT, 10));
        recipes.put(st.id, st);
        CraftRecipe hp = new CraftRecipe("단단한판자", Materials.hardPlank(1));
        hp.seconds = 30;
        hp.tier = 1;
        hp.ingredients.add(new ItemStack(Material.OAK_LOG, 10));
        recipes.put(hp.id, hp);
    }

    public void save() {
        YamlConfiguration y = new YamlConfiguration();
        if (matV1) y.set("_mat-v1", true);
        if (feedV1) y.set("_feed-v1", true);
        y.set("_golden-v1", true);
        for (CraftRecipe r : recipes.values()) {
            y.set(r.id + ".result", r.result);
            y.set(r.id + ".seconds", r.seconds);
            y.set(r.id + ".tier", r.tier);
            if (r.research != null) y.set(r.id + ".research", r.research);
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
        matV1 = true;
        addMaterials();
        feedV1 = true;
        addFeeds();
        def("철주괴", Material.IRON_INGOT, 1, 30, 2, Material.RAW_IRON, 1);
        def("금주괴", Material.GOLD_INGOT, 1, 30, 2, Material.RAW_GOLD, 1);
        def("구운연어", Material.COOKED_SALMON, 1, 20, 2, Material.SALMON, 1);
        def("황금당근", Material.GOLDEN_CARROT, 1, 40, 3, Material.CARROT, 1, Material.GOLD_INGOT, 1);
    }
}
