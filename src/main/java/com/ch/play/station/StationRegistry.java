package com.ch.play.station;

import com.ch.play.CHPlay;
import com.ch.play.Text;
import com.ch.play.pal.WorkType;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.io.File;
import java.io.IOException;
import java.util.*;

/** 작업장 종류 (station-types.yml) + 작업장 아이템 */
public final class StationRegistry {

    private final CHPlay plugin;
    private final Map<String, StationType> types = new LinkedHashMap<>();
    private final NamespacedKey key;

    public StationRegistry(CHPlay plugin) {
        this.plugin = plugin;
        this.key = new NamespacedKey(plugin, "station");
    }

    public Map<String, StationType> types() { return types; }
    public StationType type(String id) { return id == null ? null : types.get(id); }

    // ------------------------------------------------------------------ 아이템

    public ItemStack item(StationType t, int amount) {
        List<String> lore = new ArrayList<>();
        lore.add("&7" + StationType.tierName(t.tier) + " " + t.work.korean + " 작업장");
        lore.add(t.work == WorkType.RANCH ? "&7배치할 수 있는 펠: &f목장 펠 &7(펠마다 생산품이 달라요)" : "&7배치할 수 있는 펠: &f" + t.work.korean + " " + t.level + "레벨 이상");
        lore.add("&7펠 칸: &f" + t.slots + "칸 &7· 보관함 &f" + (plugin.stations() == null ? StationService.STORAGE : plugin.stations().storageSize(t)) + "칸");
        lore.add("");
        lore.add("&e내 땅 안에 설치하세요.");
        lore.add("&e설치한 작업장을 우클릭하면 펠을 배치해요.");
        ItemStack it = Text.item(t.block, t.name, lore);
        ItemMeta meta = it.getItemMeta();
        meta.getPersistentDataContainer().set(key, PersistentDataType.STRING, t.id);
        it.setItemMeta(meta);
        if (com.ch.play.IA.isIa(t.model)) com.ch.play.IA.skin(it, com.ch.play.IA.id(t.model));
        it.setAmount(Math.max(1, Math.min(it.getMaxStackSize(), amount)));
        return it;
    }

    public StationType typeOf(ItemStack it) {
        if (it == null || it.getType().isAir() || !it.hasItemMeta()) return null;
        return type(it.getItemMeta().getPersistentDataContainer().get(key, PersistentDataType.STRING));
    }

    // ------------------------------------------------------------------ 불러오기 · 저장

    private boolean feedV1, feedV2;

    public void load() {
        types.clear();
        File f = new File(plugin.getDataFolder(), "station-types.yml");
        if (!f.exists()) {
            defaults();
            save();
            return;
        }
        YamlConfiguration y = YamlConfiguration.loadConfiguration(f);
        boolean craftAdded = y.getBoolean("_craft-added", false);
        for (String id : y.getKeys(false)) {
            ConfigurationSection s = y.getConfigurationSection(id);
            if (s == null) continue;
            StationType t = new StationType(id);
            t.name = s.getString("name", t.name);
            WorkType w = WorkType.parse(s.getString("work"));
            if (w != null) t.work = w;
            t.tier = Math.max(1, Math.min(3, s.getInt("tier", 1)));
            Material m = Material.matchMaterial(s.getString("block", "OAK_PLANKS"));
            if (m != null && m.isBlock()) t.block = m;
            t.slots = Math.max(1, Math.min(5, s.getInt("slots", 1)));
            t.level = Math.max(1, Math.min(10, s.getInt("level", 1)));
            t.seconds = Math.max(1, s.getInt("seconds", 60));
            t.model = s.getString("model", "");
            ConfigurationSection ps = s.getConfigurationSection("products");
            if (ps != null) {
                for (String k : ps.getKeys(false)) {
                    ItemStack it = ps.getItemStack(k + ".item");
                    if (it == null || it.getType().isAir()) continue;
                    t.products.add(new StationType.Product(it, ps.getDouble(k + ".chance", 100)));
                }
            }
            types.put(id, t);
        }
        // 1.4.0: 제작대 3종을 한 번만 넣어요
        if (!craftAdded) {
            craftDefaults();
            save();
        }
        feedV1 = y.getBoolean("_feed-v1", false);
        if (!feedV1) {
            // 하급 채집장: 달콤한 열매 → 하급 펠먹이
            StationType g = types.get(WorkType.GATHER.korean + "_" + StationType.tierName(1));
            if (g != null) {
                g.products.removeIf(pr -> pr.item != null && pr.item.getType() == Material.SWEET_BERRIES && !pr.item.hasItemMeta());
                g.products.add(0, new StationType.Product(Materials.goldenWheat(1), 100));
            }
            feedV1 = true;
            save();
        }
        feedV2 = y.getBoolean("_feed-v2", false);
        if (!feedV2) {
            // 중급 채집장 → 중급 펠먹이, 상급 채집장 → 고급 펠먹이
            for (int tier = 2; tier <= 3; tier++) {
                StationType g = types.get(WorkType.GATHER.korean + "_" + StationType.tierName(tier));
                if (g == null) continue;
                Material old = tier == 2 ? Material.SWEET_BERRIES : Material.GLOW_BERRIES;
                g.products.removeIf(pr -> pr.item != null && pr.item.getType() == old && !pr.item.hasItemMeta());
                g.products.add(0, new StationType.Product(Materials.goldenWheat(tier == 3 ? 2 : 1), 100));
            }
            feedV2 = true;
            save();
        }
        golden = y.getBoolean("_golden-wheat", false);
        if (!golden) {
            goldenWheat();
            save();
        }
        if (!y.getBoolean("_ranch-added", false)) {
            ranchDefaults();
            save();
        }
        // 2.61.0: 채광 → 정제된 돌, 상급 벌목 → 고대 목재 (한 번만)
        if (!y.getBoolean("_mat-v2", false)) {
            double[] stone = {0, 10, 15, 20};
            for (int tier = 1; tier <= 3; tier++) {
                StationType m = types.get(WorkType.MINING.korean + "_" + StationType.tierName(tier));
                if (m != null && m.products.stream().noneMatch(pr -> "refined_stone".equals(Materials.idOf(pr.item))))
                    m.products.add(new StationType.Product(Materials.refinedStone(1), stone[tier]));
            }
            StationType lum = types.get(WorkType.LUMBER.korean + "_" + StationType.tierName(3));
            if (lum != null && lum.products.stream().noneMatch(pr -> "ancient_wood".equals(Materials.idOf(pr.item))))
                lum.products.add(new StationType.Product(Materials.ancientWood(1), 10));
            save();
        }
        // 3.15.0: 펠먹이 없앰 → 작업장이 만들던 펠먹이는 황금 밀로 (한 번만)
        if (!y.getBoolean("_feed-off", false)) {
            for (StationType t : types.values())
                for (int i = 0; i < t.products.size(); i++) {
                    StationType.Product pr = t.products.get(i);
                    int ft = Materials.feedTier(pr.item);
                    if (ft > 0) t.products.set(i, new StationType.Product(Materials.goldenWheat(ft >= 3 ? 2 : 1), pr.chance));
                }
            save();
        }
        // 2.60.0: 모든 작업장 펠 5칸 (한 번만)
        if (!y.getBoolean("_slots-5", false)) {
            for (StationType t : types.values()) t.slots = 5;
            save();
        }
    }

    public void save() {
        YamlConfiguration y = new YamlConfiguration();
        y.set("_craft-added", true);
        y.set("_slots-5", true);
        y.set("_mat-v2", true);
        y.set("_feed-off", true);
        y.set("_ranch-added", true);
        if (feedV1) y.set("_feed-v1", true);
        if (feedV2) y.set("_feed-v2", true);
        if (golden) y.set("_golden-wheat", true);
        for (StationType t : types.values()) {
            ConfigurationSection s = y.createSection(t.id);
            s.set("name", t.name);
            s.set("work", t.work.korean);
            s.set("tier", t.tier);
            s.set("block", t.block.name());
            s.set("slots", t.slots);
            s.set("level", t.level);
            s.set("seconds", t.seconds);
            if (t.hasModel()) s.set("model", t.model);
            int i = 0;
            for (StationType.Product p : t.products) {
                s.set("products." + i + ".item", p.item);
                s.set("products." + i + ".chance", p.chance);
                i++;
            }
        }
        try {
            plugin.getDataFolder().mkdirs();
            y.save(new File(plugin.getDataFolder(), "station-types.yml"));
        } catch (IOException e) {
            plugin.getLogger().warning("station-types.yml 저장 실패: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------------ 기본 작업장 (5작업 × 하급 · 중급 · 상급)

    private static final Material[] TIER_BLOCK = {Material.OAK_PLANKS, Material.OAK_PLANKS, Material.SPRUCE_PLANKS, Material.DARK_OAK_PLANKS};
    private static final int[] TIER_SLOTS = {5, 5, 5, 5};
    private static final int[] TIER_LEVEL = {1, 1, 4, 7};
    private static final int[] TIER_SECONDS = {60, 60, 50, 40};

    private void def(WorkType w, String suffix, int tier, Object... prods) {
        String id = w.korean + "_" + StationType.tierName(tier);
        StationType t = new StationType(id);
        t.name = StationType.tierColor(tier) + StationType.tierName(tier) + " " + suffix;
        t.work = w;
        t.tier = tier;
        t.block = TIER_BLOCK[tier];
        t.slots = TIER_SLOTS[tier];
        t.level = TIER_LEVEL[tier];
        t.seconds = TIER_SECONDS[tier];
        for (int i = 0; i + 2 < prods.length; i += 3) {
            t.products.add(new StationType.Product(new ItemStack((Material) prods[i], (Integer) prods[i + 1]), ((Number) prods[i + 2]).doubleValue()));
        }
        types.put(id, t);
    }

    private void defaults() {
        def(WorkType.LUMBER, "벌목장", 1, Material.OAK_LOG, 1, 100);
        def(WorkType.LUMBER, "벌목장", 2, Material.OAK_LOG, 2, 100, Material.BIRCH_LOG, 1, 50);
        def(WorkType.LUMBER, "벌목장", 3, Material.OAK_LOG, 3, 100, Material.DARK_OAK_LOG, 2, 50, Material.APPLE, 1, 20);

        def(WorkType.MINING, "채광장", 1, Material.COBBLESTONE, 2, 100, Material.COAL, 1, 30);
        def(WorkType.MINING, "채광장", 2, Material.COBBLESTONE, 2, 100, Material.COAL, 1, 50, Material.RAW_IRON, 1, 40);
        def(WorkType.MINING, "채광장", 3, Material.RAW_IRON, 1, 60, Material.RAW_GOLD, 1, 30, Material.DIAMOND, 1, 5);

        def(WorkType.GATHER, "채집장", 1);
        types.get(WorkType.GATHER.korean + "_" + StationType.tierName(1)).products.add(new StationType.Product(Materials.goldenWheat(1), 100));
        feedV1 = true;
        def(WorkType.GATHER, "채집장", 2, Material.APPLE, 1, 40);
        types.get(WorkType.GATHER.korean + "_" + StationType.tierName(2)).products.add(0, new StationType.Product(Materials.goldenWheat(1), 100));
        def(WorkType.GATHER, "채집장", 3, Material.APPLE, 1, 60, Material.HONEYCOMB, 1, 20);
        types.get(WorkType.GATHER.korean + "_" + StationType.tierName(3)).products.add(0, new StationType.Product(Materials.goldenWheat(2), 100));
        feedV2 = true;

        def(WorkType.FARM, "농장", 1);
        def(WorkType.FARM, "농장", 2, Material.CARROT, 1, 100, Material.POTATO, 1, 50);
        def(WorkType.FARM, "농장", 3, Material.CARROT, 2, 100, Material.BEETROOT, 1, 50);

        goldenWheat();
        def(WorkType.FISH, "낚시터", 1, Material.COD, 1, 100);
        def(WorkType.FISH, "낚시터", 2, Material.COD, 1, 100, Material.SALMON, 1, 50);
        def(WorkType.FISH, "낚시터", 3, Material.SALMON, 1, 100, Material.TROPICAL_FISH, 1, 30, Material.PUFFERFISH, 1, 10);
        craftDefaults();
        ranchDefaults();
    }

    private boolean golden;

    /** 농장: 일반 밀 → 황금 밀 (하급 2 · 중급 2 · 상급 3) */
    private void goldenWheat() {
        int[] amt = {0, 2, 2, 3};
        for (int tier = 1; tier <= 3; tier++) {
            StationType t = types.get(WorkType.FARM.korean + "_" + StationType.tierName(tier));
            if (t == null) continue;
            t.products.removeIf(pr -> pr.item != null && pr.item.getType() == Material.WHEAT && !"golden_wheat".equals(Materials.idOf(pr.item)));
            if (t.products.stream().noneMatch(pr -> "golden_wheat".equals(Materials.idOf(pr.item))))
                t.products.add(0, new StationType.Product(Materials.goldenWheat(amt[tier]), 100));
        }
        golden = true;
    }

    private void ranchDefaults() {
        int[] slots = {0, 5, 5, 5};
        int[] secs = {0, 120, 90, 60};
        for (int tier = 1; tier <= 3; tier++) {
            String id = WorkType.RANCH.korean + "_" + StationType.tierName(tier);
            if (types.containsKey(id)) continue;
            def(WorkType.RANCH, "목장", tier);
            StationType t = types.get(id);
            t.block = Material.HAY_BLOCK;
            t.slots = slots[tier];
            t.seconds = secs[tier];
            t.level = 1;
        }
    }

    private void craftDefaults() {
        for (int tier = 1; tier <= 3; tier++) {
            String id = WorkType.CRAFT.korean + "_" + StationType.tierName(tier);
            if (types.containsKey(id)) continue;
            def(WorkType.CRAFT, "제작대", tier);
            types.get(id).block = Material.CRAFTING_TABLE;
        }
    }
}
