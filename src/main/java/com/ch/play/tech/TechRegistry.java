package com.ch.play.tech;

import com.ch.play.CHPlay;
import com.ch.play.Text;
import com.ch.play.station.StationType;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.io.File;
import java.io.IOException;
import java.util.*;

/** 기술 목록 (tech.yml) + 플레이어 기술 데이터 (tech/<uuid>.yml) */
public final class TechRegistry {

    /** 플레이어 한 명의 기술 */
    public static final class Data {
        public int points;
        /** 포인트를 이미 받은 가장 높은 레벨 */
        public int rewarded = -1;
        public final Set<String> unlocked = new LinkedHashSet<>();
    }

    private final CHPlay plugin;
    private final Map<String, TechEntry> entries = new LinkedHashMap<>();
    private final Map<UUID, Data> data = new HashMap<>();
    public int pointsPerLevel = 3;

    public TechRegistry(CHPlay plugin) {
        this.plugin = plugin;
    }

    public Map<String, TechEntry> entries() { return entries; }
    public TechEntry get(String id) { return id == null ? null : entries.get(id); }

    // ------------------------------------------------------------------ 아이템

    /** 기술이 주는 아이템 (없어진 작업장이면 null) */
    public ItemStack result(TechEntry e) {
        if (e.ref.startsWith("station:")) {
            StationType t = plugin.stationTypes().type(e.ref.substring(8));
            return t == null ? null : plugin.stationTypes().item(t, 1);
        }
        if (e.ref.equals("foodbox")) return plugin.food().item(1);
        return e.item == null ? null : e.item.clone();
    }

    public String name(TechEntry e) {
        ItemStack it = result(e);
        if (it == null) return "&c없어진 항목 (" + e.ref + ")";
        if (it.hasItemMeta() && it.getItemMeta().hasDisplayName()) {
            return net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer.legacyAmpersand().serialize(it.getItemMeta().displayName());
        }
        return "&f" + it.getType().name().toLowerCase(Locale.ROOT).replace('_', ' ');
    }

    // ------------------------------------------------------------------ 플레이어

    private File file(UUID id) {
        return new File(plugin.getDataFolder(), "tech/" + id + ".yml");
    }

    public Data data(Player p) {
        return data.computeIfAbsent(p.getUniqueId(), id -> {
            Data d = new Data();
            File f = file(id);
            if (f.exists()) {
                YamlConfiguration y = YamlConfiguration.loadConfiguration(f);
                d.points = y.getInt("points", 0);
                d.rewarded = y.getInt("rewarded", -1);
                d.unlocked.addAll(y.getStringList("unlocked"));
            }
            return d;
        });
    }

    public void save(UUID id) {
        Data d = data.get(id);
        if (d == null) return;
        YamlConfiguration y = new YamlConfiguration();
        y.set("points", d.points);
        y.set("rewarded", d.rewarded);
        y.set("unlocked", new ArrayList<>(d.unlocked));
        try {
            file(id).getParentFile().mkdirs();
            y.save(file(id));
        } catch (IOException e) {
            plugin.getLogger().warning("기술 저장 실패: " + e.getMessage());
        }
    }

    public void unload(UUID id) {
        save(id);
        data.remove(id);
    }

    public void saveAll() {
        for (UUID id : data.keySet()) save(id);
    }

    /** 지금 레벨까지 못 받은 포인트를 줘요. 준 포인트 수 */
    public int reward(Player p, int level) {
        Data d = data(p);
        if (d.rewarded < 0) d.rewarded = 0; // 처음: 0레벨부터 지금 레벨까지
        if (level <= d.rewarded) return 0;
        int gain = (level - d.rewarded) * pointsPerLevel;
        d.points += gain;
        d.rewarded = level;
        save(p.getUniqueId());
        return gain;
    }

    // ------------------------------------------------------------------ 불러오기 · 저장

    public void load() {
        entries.clear();
        pointsPerLevel = Math.max(0, plugin.getConfig().getInt("tech-points-per-level", 3));
        File f = new File(plugin.getDataFolder(), "tech.yml");
        if (!f.exists()) {
            defaults();
            save();
            return;
        }
        YamlConfiguration y = YamlConfiguration.loadConfiguration(f);
        for (String id : y.getKeys(false)) {
            ConfigurationSection s = y.getConfigurationSection(id);
            if (s == null) continue;
            TechEntry e = new TechEntry(id);
            e.ref = s.getString("ref", "item");
            e.item = s.getItemStack("item");
            e.level = Math.max(0, s.getInt("level", 1));
            e.points = Math.max(0, s.getInt("points", 1));
            e.gold = Math.max(0, s.getDouble("gold", 0));
            ConfigurationSection ms = s.getConfigurationSection("materials");
            if (ms != null) for (String k : ms.getKeys(false)) {
                ItemStack it = ms.getItemStack(k);
                if (it != null && !it.getType().isAir()) e.materials.add(it);
            }
            entries.put(id, e);
        }
    }

    public void save() {
        YamlConfiguration y = new YamlConfiguration();
        for (TechEntry e : entries.values()) {
            y.set(e.id + ".ref", e.ref);
            if (e.ref.equals("item") && e.item != null) y.set(e.id + ".item", e.item);
            y.set(e.id + ".level", e.level);
            y.set(e.id + ".points", e.points);
            y.set(e.id + ".gold", e.gold);
            for (int i = 0; i < e.materials.size(); i++) y.set(e.id + ".materials." + i, e.materials.get(i));
        }
        try {
            plugin.getDataFolder().mkdirs();
            y.save(new File(plugin.getDataFolder(), "tech.yml"));
        } catch (IOException e) {
            plugin.getLogger().warning("tech.yml 저장 실패: " + e.getMessage());
        }
    }

    public String newId(String base) {
        String id = base.replaceAll("[.\\s:'\"&]+", "");
        if (id.isEmpty()) id = "기술";
        String b = id;
        int n = 2;
        while (entries.containsKey(id)) id = b + n++;
        return id;
    }

    private void def(String ref, int level, int points, Object... mats) {
        String id = newId(ref.startsWith("station:") ? ref.substring(8) : ref);
        TechEntry e = new TechEntry(id);
        e.ref = ref;
        e.level = level;
        e.points = points;
        for (int i = 0; i + 1 < mats.length; i += 2) e.materials.add(new ItemStack((Material) mats[i], (Integer) mats[i + 1]));
        entries.put(id, e);
    }

    private void defaults() {
        def("foodbox", 1, 1, Material.OAK_PLANKS, 16);
        def("station:벌목_하급", 2, 1, Material.OAK_LOG, 16, Material.COBBLESTONE, 8);
        def("station:채집_하급", 2, 1, Material.OAK_LOG, 16, Material.COBBLESTONE, 8);
        def("station:농사_하급", 3, 1, Material.OAK_LOG, 16, Material.WHEAT_SEEDS, 16);
        def("station:채광_하급", 3, 1, Material.OAK_LOG, 16, Material.COBBLESTONE, 32);
        def("station:제작_하급", 4, 1, Material.OAK_PLANKS, 32, Material.COBBLESTONE, 16);
        def("station:낚시_하급", 5, 1, Material.OAK_LOG, 16, Material.STRING, 8);

        def("station:벌목_중급", 10, 2, Material.SPRUCE_LOG, 32, Material.IRON_INGOT, 8);
        def("station:채집_중급", 10, 2, Material.SPRUCE_LOG, 32, Material.IRON_INGOT, 8);
        def("station:농사_중급", 12, 2, Material.SPRUCE_LOG, 32, Material.IRON_INGOT, 8);
        def("station:채광_중급", 12, 2, Material.SPRUCE_LOG, 32, Material.IRON_INGOT, 12);
        def("station:제작_중급", 14, 2, Material.SPRUCE_PLANKS, 48, Material.IRON_INGOT, 12);
        def("station:낚시_중급", 15, 2, Material.SPRUCE_LOG, 32, Material.IRON_INGOT, 8);

        def("station:벌목_상급", 20, 3, Material.DARK_OAK_LOG, 48, Material.GOLD_INGOT, 8, Material.DIAMOND, 2);
        def("station:채집_상급", 20, 3, Material.DARK_OAK_LOG, 48, Material.GOLD_INGOT, 8, Material.DIAMOND, 2);
        def("station:농사_상급", 22, 3, Material.DARK_OAK_LOG, 48, Material.GOLD_INGOT, 8, Material.DIAMOND, 2);
        def("station:채광_상급", 22, 3, Material.DARK_OAK_LOG, 48, Material.GOLD_INGOT, 12, Material.DIAMOND, 3);
        def("station:제작_상급", 25, 3, Material.DARK_OAK_PLANKS, 64, Material.GOLD_INGOT, 12, Material.DIAMOND, 3);
        def("station:낚시_상급", 25, 3, Material.DARK_OAK_LOG, 48, Material.GOLD_INGOT, 8, Material.DIAMOND, 2);
    }

    /** 레벨별 줄 (한 줄에 8개까지, 넘치면 같은 레벨로 한 줄 더) */
    public List<Map.Entry<Integer, List<TechEntry>>> rows() {
        TreeMap<Integer, List<TechEntry>> byLevel = new TreeMap<>();
        for (TechEntry e : entries.values()) byLevel.computeIfAbsent(e.level, k -> new ArrayList<>()).add(e);
        List<Map.Entry<Integer, List<TechEntry>>> out = new ArrayList<>();
        for (Map.Entry<Integer, List<TechEntry>> en : byLevel.entrySet()) {
            List<TechEntry> l = en.getValue();
            for (int i = 0; i < l.size(); i += 8) out.add(Map.entry(en.getKey(), new ArrayList<>(l.subList(i, Math.min(l.size(), i + 8)))));
        }
        return out;
    }

    static String text(String s) {
        return Text.plainName(s);
    }
}
