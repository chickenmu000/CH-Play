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

    /** 다른 땅과 겹치는지 (자기 자신 빼고) */
    public boolean overlapsOther(Plot self, String world, int x1, int z1, int x2, int z2) {
        for (Plot p : plots.values()) if (p != self && p.overlaps(world, x1, z1, x2, z2)) return true;
        return false;
    }

    /** 땅 크기 바꾸기 (마을 넓히기) */
    public void resize(Plot p, int x1, int z1, int x2, int z2) {
        p.minX = Math.min(x1, x2);
        p.maxX = Math.max(x1, x2);
        p.minZ = Math.min(z1, z2);
        p.maxZ = Math.max(z1, z2);
        rebuildIndex();
        save();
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
        villageNext = y.getInt("village-next", 0);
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
                if (s.isInt("height")) p.height = s.getInt("height");
                p.village = s.getBoolean("village", false);
                p.name = s.getString("name", "");
                p.open = s.getBoolean("open", true);
                p.created = s.getLong("created", 0);
                p.likes = s.getInt("likes", 0);
                p.weekLikes = s.getInt("week-likes", 0);
                p.week = s.getString("week", "");
                p.sizeLv = s.getInt("size-lv", 0);
                p.memberLv = s.getInt("member-lv", 0);
                p.nameColor = s.getString("name-color", "");
                p.enterMsg = s.getString("enter-msg", "");
                p.enterFx = s.getString("enter-fx", "");
                p.timeLock = s.getString("time-lock", "");
                if (s.isList("visitor")) p.visitor = Perm.parse(s.getStringList("visitor"));
                ConfigurationSection pm = s.getConfigurationSection("perms");
                if (pm != null) for (String k2 : pm.getKeys(false)) {
                    try {
                        p.perms.put(UUID.fromString(k2), Perm.parse(pm.getStringList(k2)));
                    } catch (IllegalArgumentException ignored) {
                    }
                }
                ConfigurationSection rs = s.getConfigurationSection("roles");
                if (rs != null) for (String k2 : rs.getKeys(false)) {
                    try {
                        VillageRole r = VillageRole.parse(rs.getString(k2));
                        if (r != null) p.roles.put(UUID.fromString(k2), r);
                    } catch (IllegalArgumentException ignored) {
                    }
                }
                ConfigurationSection rn = s.getConfigurationSection("role-names");
                if (rn != null) for (String k2 : rn.getKeys(false)) {
                    VillageRole r = VillageRole.parse(k2);
                    if (r != null) p.roleNames.put(r, rn.getString(k2, ""));
                }
                ConfigurationSection rp = s.getConfigurationSection("role-perms");
                if (rp != null) for (String k2 : rp.getKeys(false)) {
                    VillageRole r = VillageRole.parse(k2);
                    if (r != null) p.rolePerms.put(r, Perm.parse(rp.getStringList(k2)));
                }
                ConfigurationSection rd = s.getConfigurationSection("role-duties");
                if (rd != null) for (String k2 : rd.getKeys(false)) {
                    VillageRole r = VillageRole.parse(k2);
                    if (r != null) p.roleDuties.put(r, VillageRole.Duty.parse(rd.getStringList(k2)));
                }
                ConfigurationSection pu = s.getConfigurationSection("part-until");
                if (pu != null) for (String k2 : pu.getKeys(false)) {
                    try {
                        p.partUntil.put(UUID.fromString(k2), pu.getLong(k2));
                    } catch (IllegalArgumentException ignored) {
                    }
                }
                plots.put(id, p);
                nextId = Math.max(nextId, id + 1);
            }
        }
        rebuildIndex();
    }

    private boolean syncing;
    /** 다음 마을 자리 번호 (지운 마을 자리는 다시 안 써요) */
    public int villageNext;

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
        y.set("village-next", villageNext);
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
            if (p.height != null) y.set(b + "height", p.height);
            if (p.village) {
                y.set(b + "village", true);
                y.set(b + "name", p.name);
                y.set(b + "open", p.open);
                y.set(b + "created", p.created);
                if (p.likes > 0) y.set(b + "likes", p.likes);
                if (p.weekLikes > 0) y.set(b + "week-likes", p.weekLikes);
                if (!p.week.isEmpty()) y.set(b + "week", p.week);
                if (p.sizeLv > 0) y.set(b + "size-lv", p.sizeLv);
                if (p.memberLv > 0) y.set(b + "member-lv", p.memberLv);
                if (!p.nameColor.isEmpty()) y.set(b + "name-color", p.nameColor);
                if (!p.enterMsg.isEmpty()) y.set(b + "enter-msg", p.enterMsg);
                if (!p.enterFx.isEmpty()) y.set(b + "enter-fx", p.enterFx);
                if (!p.timeLock.isEmpty()) y.set(b + "time-lock", p.timeLock);
            }
            List<String> vis = new ArrayList<>();
            for (Perm pr : p.visitor) vis.add(pr.name());
            y.set(b + "visitor", vis);
            for (Map.Entry<UUID, VillageRole> en : p.roles.entrySet())
                if (p.trusted.contains(en.getKey())) y.set(b + "roles." + en.getKey(), en.getValue().name());
            for (Map.Entry<VillageRole, String> en : p.roleNames.entrySet()) y.set(b + "role-names." + en.getKey().name(), en.getValue());
            for (Map.Entry<VillageRole, java.util.EnumSet<Perm>> en : p.rolePerms.entrySet()) {
                List<String> l = new ArrayList<>();
                for (Perm pr : en.getValue()) l.add(pr.name());
                y.set(b + "role-perms." + en.getKey().name(), l);
            }
            for (Map.Entry<VillageRole, java.util.EnumSet<VillageRole.Duty>> en : p.roleDuties.entrySet()) {
                List<String> l = new ArrayList<>();
                for (VillageRole.Duty d : en.getValue()) l.add(d.name());
                y.set(b + "role-duties." + en.getKey().name(), l);
            }
            for (Map.Entry<UUID, Long> en : p.partUntil.entrySet())
                if (p.trusted.contains(en.getKey())) y.set(b + "part-until." + en.getKey(), en.getValue());
            for (Map.Entry<UUID, java.util.EnumSet<Perm>> en : p.perms.entrySet()) {
                if (!p.trusted.contains(en.getKey())) continue;
                List<String> l = new ArrayList<>();
                for (Perm pr : en.getValue()) l.add(pr.name());
                y.set(b + "perms." + en.getKey(), l);
            }
        }
        // 내용은 여기서 만들고, 파일 쓰기는 메인 스레드 밖에서 (서버 끌 때만 바로)
        String text = y.saveToString();
        long n = ++saveSeq;
        Runnable write = () -> writeFile(n, text);
        if (plugin.isEnabled()) org.bukkit.Bukkit.getScheduler().runTaskAsynchronously(plugin, write);
        else write.run();
    }

    private final Object writeLock = new Object();
    private long saveSeq;
    private long written;

    /** 늦게 끝난 옛 저장이 새 저장을 덮지 않게 번호를 봐요 */
    private void writeFile(long n, String text) {
        synchronized (writeLock) {
            if (n <= written) return;
            written = n;
            try {
                plugin.getDataFolder().mkdirs();
                java.nio.file.Files.writeString(file().toPath(), text, java.nio.charset.StandardCharsets.UTF_8);
            } catch (IOException e) {
                plugin.getLogger().warning("plots.yml 저장 실패: " + e.getMessage());
            }
        }
    }
}
