package com.ch.play.pal;

import com.ch.play.CHPlay;
import com.ch.play.Text;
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

/** 펠 종류(pals.yml) + 스피어(spheres.yml) */
public final class PalRegistry {

    /** 스피어: 아이템 모양 + 포획 배율 */
    public static final class Sphere {
        public final String id;
        public ItemStack item;
        public double power;

        Sphere(String id, ItemStack item, double power) {
            this.id = id;
            this.item = item;
            this.power = power;
        }
    }

    private final CHPlay plugin;
    private final Map<String, PalType> types = new LinkedHashMap<>();
    private final Map<String, Sphere> spheres = new LinkedHashMap<>();
    private final NamespacedKey sphereKey;

    public PalRegistry(CHPlay plugin) {
        this.plugin = plugin;
        this.sphereKey = new NamespacedKey(plugin, "sphere");
    }

    public Map<String, PalType> types() { return types; }
    public Map<String, Sphere> spheres() { return spheres; }
    public PalType type(String id) { return id == null ? null : types.get(id); }

    public PalType byMob(String mythic) {
        if (mythic == null) return null;
        for (PalType t : types.values()) if (t.mob.equalsIgnoreCase(mythic)) return t;
        return null;
    }

    /** 일하는 펠 몹인지 (야생으로 치지 않아요) */
    public boolean isWorkMob(String mythic) {
        if (mythic == null) return false;
        for (PalType t : types.values()) if (!t.workMob.isEmpty() && t.workMob.equalsIgnoreCase(mythic)) return true;
        return false;
    }

    // ------------------------------------------------------------------ 스피어

    public ItemStack sphereItem(Sphere s, int amount) {
        ItemStack it = s.item.clone();
        ItemMeta meta = it.getItemMeta();
        meta.getPersistentDataContainer().set(sphereKey, PersistentDataType.STRING, s.id);
        it.setItemMeta(meta);
        it.setAmount(Math.max(1, Math.min(it.getMaxStackSize(), amount)));
        return it;
    }

    public Sphere sphereOf(ItemStack it) {
        if (it == null || it.getType().isAir() || !it.hasItemMeta()) return null;
        String id = it.getItemMeta().getPersistentDataContainer().get(sphereKey, PersistentDataType.STRING);
        return id == null ? null : spheres.get(id);
    }

    // ------------------------------------------------------------------ 저장

    public void load() {
        types.clear();
        YamlConfiguration y = YamlConfiguration.loadConfiguration(new File(plugin.getDataFolder(), "pals.yml"));
        for (String id : y.getKeys(false)) {
            ConfigurationSection s = y.getConfigurationSection(id);
            if (s == null) continue;
            PalType t = new PalType(id);
            t.name = s.getString("name", t.name);
            t.mob = s.getString("mob", "");
            t.workMob = s.getString("work-mob", "");
            t.capture = s.getDouble("capture", 20);
            t.icon = s.getItemStack("icon");
            ConfigurationSection ws = s.getConfigurationSection("works");
            if (ws != null) {
                for (String k : ws.getKeys(false)) {
                    WorkType w = WorkType.parse(k);
                    if (w != null) t.works.put(w, Math.max(1, Math.min(10, ws.getInt(k))));
                }
            }
            types.put(id, t);
        }
        spheres.clear();
        YamlConfiguration sy = YamlConfiguration.loadConfiguration(new File(plugin.getDataFolder(), "spheres.yml"));
        for (String id : sy.getKeys(false)) {
            ItemStack it = sy.getItemStack(id + ".item");
            if (it == null) continue;
            spheres.put(id, new Sphere(id, it, sy.getDouble(id + ".power", 1)));
        }
        if (spheres.isEmpty()) {
            ItemStack it = Text.item(Material.SNOWBALL, "&f펠 스피어", List.of("&7야생 펠을 잡는 스피어", "",
                    "&e펠을 보고 Q 꾹: 포획 확률 보기", "&eQ 한 번 더: 던지기 &7/ 우클릭: 취소"));
            spheres.put("기본", new Sphere("기본", it, 1));
            saveSpheres();
        }
    }

    public void saveTypes() {
        YamlConfiguration y = new YamlConfiguration();
        for (PalType t : types.values()) {
            ConfigurationSection s = y.createSection(t.id);
            s.set("name", t.name);
            s.set("mob", t.mob);
            s.set("work-mob", t.workMob);
            s.set("capture", t.capture);
            if (t.icon != null) s.set("icon", t.icon);
            for (Map.Entry<WorkType, Integer> e : t.works.entrySet()) s.set("works." + e.getKey().korean, e.getValue());
        }
        save(y, "pals.yml");
    }

    public void saveSpheres() {
        YamlConfiguration y = new YamlConfiguration();
        for (Sphere s : spheres.values()) {
            y.set(s.id + ".item", s.item);
            y.set(s.id + ".power", s.power);
        }
        save(y, "spheres.yml");
    }

    private void save(YamlConfiguration y, String name) {
        try {
            plugin.getDataFolder().mkdirs();
            y.save(new File(plugin.getDataFolder(), name));
        } catch (IOException e) {
            plugin.getLogger().warning(name + " 저장 실패: " + e.getMessage());
        }
    }
}
