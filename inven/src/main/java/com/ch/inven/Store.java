package com.ch.inven;

import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;

import java.io.File;
import java.io.IOException;
import java.util.*;

/**
 * 백업 저장소: plugins/CH-Inven/data/<uuid>.yml
 * 오프라인 수정: plugins/CH-Inven/pending/<uuid>.yml (다음 접속 때 적용)
 * 이름 목록: plugins/CH-Inven/names.yml (이름 · 별명 검색용)
 */
public final class Store {

    private final InvenPlugin plugin;
    private final File dataDir, pendingDir, namesFile;
    private final Map<UUID, List<Snapshot>> cache = new HashMap<>();
    /** uuid → [이름, 별명] */
    private final Map<UUID, String[]> names = new LinkedHashMap<>();
    private boolean namesDirty;

    public Store(InvenPlugin plugin) {
        this.plugin = plugin;
        this.dataDir = new File(plugin.getDataFolder(), "data");
        this.pendingDir = new File(plugin.getDataFolder(), "pending");
        this.namesFile = new File(plugin.getDataFolder(), "names.yml");
        dataDir.mkdirs();
        pendingDir.mkdirs();
        loadNames();
    }

    // ------------------------------------------------------------------ 이름

    private void loadNames() {
        names.clear();
        YamlConfiguration y = YamlConfiguration.loadConfiguration(namesFile);
        for (String k : y.getKeys(false)) {
            try {
                UUID id = UUID.fromString(k);
                names.put(id, new String[]{y.getString(k + ".name", ""), y.getString(k + ".nick", "")});
            } catch (IllegalArgumentException ignored) {
            }
        }
    }

    public void remember(UUID id, String name, String nick) {
        String[] old = names.get(id);
        String n = nick == null ? "" : nick;
        if (old != null && old[0].equals(name) && old[1].equals(n)) return;
        names.put(id, new String[]{name, n});
        namesDirty = true;
    }

    public Map<UUID, String[]> names() {
        return names;
    }

    public void saveNames() {
        if (!namesDirty) return;
        namesDirty = false;
        YamlConfiguration y = new YamlConfiguration();
        for (Map.Entry<UUID, String[]> e : names.entrySet()) {
            y.set(e.getKey() + ".name", e.getValue()[0]);
            y.set(e.getKey() + ".nick", e.getValue()[1]);
        }
        String text = y.saveToString();
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> write(namesFile, text));
    }

    // ------------------------------------------------------------------ 백업

    public List<Snapshot> list(UUID id) {
        return cache.computeIfAbsent(id, this::load);
    }

    private List<Snapshot> load(UUID id) {
        List<Snapshot> out = new ArrayList<>();
        File f = new File(dataDir, id + ".yml");
        if (!f.exists()) return out;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(f);
        for (Map<?, ?> m : y.getMapList("snapshots")) {
            try {
                out.add(Snapshot.fromMap(m));
            } catch (Throwable t) {
                plugin.getLogger().warning("백업을 읽지 못했어요 (" + id + "): " + t.getMessage());
            }
        }
        out.sort(Comparator.comparingLong((Snapshot s) -> s.time).reversed());
        return out;
    }

    public void add(UUID id, Snapshot s) {
        List<Snapshot> l = list(id);
        l.add(0, s);
        // 이유별 최대 개수
        Map<Snapshot.Reason, Integer> seen = new EnumMap<>(Snapshot.Reason.class);
        Iterator<Snapshot> it = l.iterator();
        while (it.hasNext()) {
            Snapshot x = it.next();
            int n = seen.merge(x.reason, 1, Integer::sum);
            if (n > plugin.limit(x.reason)) it.remove();
        }
        save(id);
    }

    public void remove(UUID id, Snapshot s) {
        if (list(id).remove(s)) save(id);
    }

    public Snapshot latest(UUID id) {
        List<Snapshot> l = list(id);
        return l.isEmpty() ? null : l.get(0);
    }

    private void save(UUID id) {
        YamlConfiguration y = new YamlConfiguration();
        List<Map<String, Object>> maps = new ArrayList<>();
        for (Snapshot s : list(id)) maps.add(s.toMap());
        y.set("snapshots", maps);
        String text = y.saveToString();
        File f = new File(dataDir, id + ".yml");
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> write(f, text));
    }

    /** 오래 안 본 플레이어는 메모리에서 내려요 */
    public void trim() {
        cache.keySet().removeIf(id -> Bukkit.getPlayer(id) == null);
    }

    // ------------------------------------------------------------------ 오프라인 수정 (다음 접속 때)

    public static final class Pending {
        public ItemStack[] inv, ender;
        public Integer level;
        public Float exp;
        public Double health;
        public Integer food;
        public String by = "";

        public boolean empty() {
            return inv == null && ender == null && level == null && health == null && food == null;
        }
    }

    public Pending pending(UUID id) {
        File f = new File(pendingDir, id + ".yml");
        Pending p = new Pending();
        if (!f.exists()) return p;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(f);
        if (y.isList("inv")) p.inv = Snapshot.decode(y.getStringList("inv"), 41);
        if (y.isList("ender")) p.ender = Snapshot.decode(y.getStringList("ender"), 27);
        if (y.contains("level")) p.level = y.getInt("level");
        if (y.contains("exp")) p.exp = (float) y.getDouble("exp");
        if (y.contains("health")) p.health = y.getDouble("health");
        if (y.contains("food")) p.food = y.getInt("food");
        p.by = y.getString("by", "");
        return p;
    }

    public void savePending(UUID id, Pending p) {
        File f = new File(pendingDir, id + ".yml");
        if (p == null || p.empty()) {
            f.delete();
            return;
        }
        YamlConfiguration y = new YamlConfiguration();
        if (p.inv != null) y.set("inv", Snapshot.encode(p.inv));
        if (p.ender != null) y.set("ender", Snapshot.encode(p.ender));
        if (p.level != null) y.set("level", p.level);
        if (p.exp != null) y.set("exp", (double) p.exp);
        if (p.health != null) y.set("health", p.health);
        if (p.food != null) y.set("food", p.food);
        y.set("by", p.by);
        write(f, y.saveToString());
    }

    private static synchronized void write(File f, String text) {
        try {
            f.getParentFile().mkdirs();
            File tmp = new File(f.getParentFile(), f.getName() + ".tmp");
            java.nio.file.Files.writeString(tmp.toPath(), text, java.nio.charset.StandardCharsets.UTF_8);
            java.nio.file.Files.move(tmp.toPath(), f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            try {
                java.nio.file.Files.writeString(f.toPath(), text, java.nio.charset.StandardCharsets.UTF_8);
            } catch (IOException ex) {
                Bukkit.getLogger().warning("[CH-Inven] 저장 실패: " + f.getName() + " " + ex.getMessage());
            }
        }
    }
}
