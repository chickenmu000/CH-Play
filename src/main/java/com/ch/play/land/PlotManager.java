package com.ch.play.land;

import com.ch.play.CHPlay;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.*;

/** 땅 목록 (plots.yml). 청크 단위로 찾아서 빨라요. */
public final class PlotManager {

    private final CHPlay plugin;
    private final Map<Integer, Plot> plots = new TreeMap<>();
    /** 월드:청크 -> 그 청크에 걸친 땅들 */
    private final Map<String, List<Plot>> index = new HashMap<>();
    private int nextId = 1;

    public PlotManager(CHPlay plugin) {
        this.plugin = plugin;
    }

    public Collection<Plot> all() { return plots.values(); }
    public Plot get(int id) { return plots.get(id); }

    public Plot at(Location l) {
        if (l == null || l.getWorld() == null) return null;
        return at(l.getWorld().getName(), l.getBlockX(), l.getBlockZ());
    }

    public Plot at(String world, int x, int z) {
        List<Plot> list = index.get(key(world, x >> 4, z >> 4));
        if (list == null) return null;
        for (Plot p : list) if (p.contains(x, z)) return p;
        return null;
    }

    public List<Plot> ownedBy(UUID id) {
        List<Plot> out = new ArrayList<>();
        for (Plot p : plots.values()) if (id.equals(p.owner)) out.add(p);
        return out;
    }

    public boolean overlaps(String world, int x1, int z1, int x2, int z2) {
        for (Plot p : plots.values()) if (p.overlaps(world, x1, z1, x2, z2)) return true;
        return false;
    }

    public Plot create(String world, int x1, int z1, int x2, int z2, double price) {
        Plot p = new Plot(nextId++, world, x1, z1, x2, z2, price);
        plots.put(p.id, p);
        indexAdd(p);
        return p;
    }

    public void remove(Plot p) {
        plots.remove(p.id);
        rebuildIndex();
    }

    private static String key(String world, int cx, int cz) {
        return world + ":" + cx + ":" + cz;
    }

    private void indexAdd(Plot p) {
        for (int cx = p.minX >> 4; cx <= p.maxX >> 4; cx++) {
            for (int cz = p.minZ >> 4; cz <= p.maxZ >> 4; cz++) {
                index.computeIfAbsent(key(p.world, cx, cz), k -> new ArrayList<>()).add(p);
            }
        }
    }

    private void rebuildIndex() {
        index.clear();
        for (Plot p : plots.values()) indexAdd(p);
    }

    // ------------------------------------------------------------------ 저장

    private File file() {
        return new File(plugin.getDataFolder(), "plots.yml");
    }

    public void load() {
        plots.clear();
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file());
        nextId = y.getInt("next-id", 1);
        ConfigurationSection ps = y.getConfigurationSection("plots");
        if (ps != null) {
            for (String k : ps.getKeys(false)) {
                ConfigurationSection s = ps.getConfigurationSection(k);
                if (s == null) continue;
                int id;
                try {
                    id = Integer.parseInt(k);
                } catch (NumberFormatException e) {
                    continue;
                }
                Plot p = new Plot(id, s.getString("world", "world"), s.getInt("x1"), s.getInt("z1"),
                        s.getInt("x2"), s.getInt("z2"), s.getDouble("price", 0));
                String owner = s.getString("owner");
                if (owner != null && !owner.isEmpty()) {
                    try {
                        p.owner = UUID.fromString(owner);
                    } catch (IllegalArgumentException ignored) {
                    }
                }
                p.ownerName = s.getString("owner-name", "");
                for (String t : s.getStringList("trusted")) {
                    try {
                        p.trusted.add(UUID.fromString(t));
                    } catch (IllegalArgumentException ignored) {
                    }
                }
                p.home = s.getLocation("home");
                if (s.isInt("floor")) p.floor = s.getInt("floor");
                plots.put(id, p);
                nextId = Math.max(nextId, id + 1);
            }
        }
        rebuildIndex();
    }

    private boolean syncing;

    public void save() {
        // 채널 월드: 원본 월드 땅을 복사 월드에 맞춰요
        if (!syncing && plugin.copies() != null) {
            syncing = true;
            try {
                plugin.copies().syncPlots();
            } finally {
                syncing = false;
            }
        }
        YamlConfiguration y = new YamlConfiguration();
        y.set("next-id", nextId);
        for (Plot p : plots.values()) {
            String b = "plots." + p.id + ".";
            y.set(b + "world", p.world);
            y.set(b + "x1", p.minX);
            y.set(b + "z1", p.minZ);
            y.set(b + "x2", p.maxX);
            y.set(b + "z2", p.maxZ);
            y.set(b + "price", p.price);
            y.set(b + "owner", p.owner == null ? "" : p.owner.toString());
            y.set(b + "owner-name", p.ownerName);
            List<String> tr = new ArrayList<>();
            for (UUID u : p.trusted) tr.add(u.toString());
            y.set(b + "trusted", tr);
            if (p.home != null) y.set(b + "home", p.home);
            if (p.floor != null) y.set(b + "floor", p.floor);
        }
        try {
            plugin.getDataFolder().mkdirs();
            y.save(file());
        } catch (IOException e) {
            plugin.getLogger().warning("plots.yml 저장 실패: " + e.getMessage());
        }
    }
}
