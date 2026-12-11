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
        for (OwnedPal p : list) {
            String b = "pals." + p.id + ".";
            y.set(b + "type", p.type);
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
    }

    public void saveAll() {
        for (UUID id : cache.keySet()) save(id);
    }
}
