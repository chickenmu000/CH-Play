package com.ch.play.pal;

import com.ch.play.CHPlay;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.*;

/** 플레이어별 펠 상자 (pals/<uuid>.yml) */
public final class PalStorage {

    private final CHPlay plugin;
    private final Map<UUID, List<OwnedPal>> cache = new HashMap<>();
    private final Map<UUID, Integer> extra = new HashMap<>();

    public PalStorage(CHPlay plugin) {
        this.plugin = plugin;
    }

    private File file(UUID id) {
        return new File(plugin.getDataFolder(), "pals/" + id + ".yml");
    }

    public List<OwnedPal> get(UUID player) {
        return cache.computeIfAbsent(player, this::load);
    }

    private List<OwnedPal> load(UUID player) {
        List<OwnedPal> out = new ArrayList<>();
        File f = file(player);
        if (!f.exists()) return out;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(f);
        extra.put(player, y.getInt("extra-slots", 0));
        ConfigurationSection ps = y.getConfigurationSection("pals");
        if (ps == null) return out;
        for (String k : ps.getKeys(false)) {
            ConfigurationSection s = ps.getConfigurationSection(k);
            if (s == null) continue;
            try {
                OwnedPal p = new OwnedPal(UUID.fromString(k), s.getString("type", ""), s.getLong("caught", 0));
                p.nick = s.getString("nick", "");
                p.station = s.getString("station", "");
                p.hunger = s.getDouble("hunger", 100);
                p.speed = s.getInt("speed", 0);
                p.level = Math.max(1, s.getInt("level", 1));
                p.traits.addAll(s.getStringList("traits"));
                p.affinity = s.getInt("affinity", 0);
                p.fatigue = s.getDouble("fatigue", 0);
                p.sleeping = s.getBoolean("sleeping", false);
                p.fatigueAt = s.getLong("fatigue-at", 0);
                out.add(p);
            } catch (IllegalArgumentException ignored) {
            }
        }
        return out;
    }

    public void save(UUID player) {
        List<OwnedPal> list = cache.get(player);
        if (list == null) return;
        YamlConfiguration y = new YamlConfiguration();
        y.set("extra-slots", extra.getOrDefault(player, 0));
        for (OwnedPal p : list) {
            String b = "pals." + p.id + ".";
            y.set(b + "type", p.type);
            if (p.speed > 0) y.set(b + "speed", p.speed);
            if (p.level > 1) y.set(b + "level", p.level);
            if (!p.traits.isEmpty()) y.set(b + "traits", p.traits);
            if (p.affinity > 0) y.set(b + "affinity", p.affinity);
            if (p.fatigue > 0) y.set(b + "fatigue", Math.round(p.fatigue * 100) / 100.0);
            if (p.sleeping) y.set(b + "sleeping", true);
            if (p.fatigueAt > 0) y.set(b + "fatigue-at", p.fatigueAt);
            y.set(b + "nick", p.nick);
            y.set(b + "caught", p.caughtAt);
            if (p.station != null && !p.station.isEmpty()) y.set(b + "station", p.station);
            y.set(b + "hunger", Math.round(p.hunger * 100) / 100.0);
        }
        try {
            file(player).getParentFile().mkdirs();
            y.save(file(player));
        } catch (IOException e) {
            plugin.getLogger().warning("펠 저장 실패: " + e.getMessage());
        }
    }

    public void unload(UUID player) {
        save(player);
        cache.remove(player);
        extra.remove(player);
    }

    // ------------------------------------------------------------------ 보관함 칸 (골드로 늘리기)

    /** 레벨에 따라 배고픔이 줄어드는 양을 덜어요: 1레벨당 pal.hunger-level-bonus% (기본 2), 최대 pal.hunger-level-max% (기본 60) */
    public double hungerCut(int level) {
        double per = plugin.getConfig().getDouble("pal.hunger-level-bonus", 2);
        double max = plugin.getConfig().getDouble("pal.hunger-level-max", 60);
        return Math.max(0, Math.min(max, (Math.max(1, level) - 1) * per));
    }

    public OwnedPal find(UUID owner, UUID id) {
        for (OwnedPal p : get(owner)) if (p.id.equals(id)) return p;
        return null;
    }

    public int base() { return Math.max(1, plugin.getConfig().getInt("pal-box.base", 6)); }
    public int max() { return Math.max(base(), plugin.getConfig().getInt("pal-box.max", 36)); }

    public int extra(UUID player) {
        get(player);
        return extra.getOrDefault(player, 0);
    }

    /** 보관함 칸 수 */
    public int capacity(UUID player) {
        int perk = 2 * com.ch.play.tech.Perks.tier(plugin, player, com.ch.play.tech.Perks.Kind.PALBOX);
        return Math.min(max() + perk, base() + extra(player) + perk);
    }

    public boolean full(UUID player) {
        return get(player).size() >= capacity(player);
    }

    /** n 번째로 늘리는 칸의 가격 (0부터) */
    public double price(int n) {
        double start = plugin.getConfig().getDouble("pal-box.price", 1000);
        double mult = plugin.getConfig().getDouble("pal-box.price-multiplier", 2);
        double cap = plugin.getConfig().getDouble("pal-box.max-price", 100000);
        double v = start * Math.pow(Math.max(1, mult), n);
        return cap > 0 ? Math.min(cap, v) : v;
    }

    public void addSlot(UUID player) {
        get(player);
        extra.merge(player, 1, Integer::sum);
        save(player);
    }

    public void saveAll() {
        for (UUID id : cache.keySet()) save(id);
    }
}
