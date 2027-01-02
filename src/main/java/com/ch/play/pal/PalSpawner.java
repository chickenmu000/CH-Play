package com.ch.play.pal;

import com.ch.play.CHPlay;
import com.ch.play.Mythic;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 야생 펠 직접 소환: 야생 월드에 있는 플레이어 주변(48칸)에 펠이 정해진 수만큼 있게 해요.
 *  - 희귀도별 확률은 랜덤스폰과 같은 비율 (일반 50 · 고급 30 · 희귀 12 · 레어 6 · 에픽 2.5 · 전설 1)
 *  - 플레이어에게서 20~40칸 떨어진, 하늘이 보이는 땅 위에 나와요
 *  config pal.spawner: enabled · worlds · per-player · radius · interval-seconds · per-cycle · world-max
 */
public final class PalSpawner {

    private static final double[] DEFAULT_WEIGHT = {0, 45, 28, 14, 8, 4, 2};

    /** 희귀도별 출현 가중치 (config pal.spawner.weights.1~6) · 유성우 밤엔 에픽 · 전설 × meteor-bonus */
    private double weight(int rarity, boolean meteor) {
        int r = Math.max(1, Math.min(6, rarity));
        double w = plugin.getConfig().getDouble("pal.spawner.weights." + r, DEFAULT_WEIGHT[r]);
        if (meteor && r >= 5) w *= plugin.getConfig().getDouble("pal.spawner.meteor-bonus", 3);
        return Math.max(0, w);
    }

    private final CHPlay plugin;
    private BukkitTask task;

    public PalSpawner(CHPlay plugin) {
        this.plugin = plugin;
    }

    public void start() {
        stop();
        if (!plugin.getConfig().getBoolean("pal.spawner.enabled", true)) return;
        long every = Math.max(2, plugin.getConfig().getLong("pal.spawner.interval-seconds", 8)) * 20L;
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 100L, every);
    }

    public void stop() {
        if (task != null) task.cancel();
        task = null;
    }

    private void tick() {
        if (!Mythic.available() || plugin.pals() == null || plugin.wildPals() == null) return;
        List<String> worlds = plugin.getConfig().getStringList("pal.spawner.worlds");
        if (worlds.isEmpty()) worlds = List.of("adventure");
        int want = Math.max(0, plugin.getConfig().getInt("pal.spawner.per-player", 6));
        double radius = Math.max(16, plugin.getConfig().getDouble("pal.spawner.radius", 48));
        int perCycle = Math.max(1, plugin.getConfig().getInt("pal.spawner.per-cycle", 2));
        int worldMax = Math.max(1, plugin.getConfig().getInt("pal.spawner.world-max", 200));
        Map<World, Integer> worldCount = new HashMap<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            World w = p.getWorld();
            if (!worlds.contains(w.getName()) || p.getGameMode() == org.bukkit.GameMode.SPECTATOR) continue;
            int total = worldCount.computeIfAbsent(w, this::countWorld);
            if (total >= worldMax) continue;
            int near = 0;
            for (Entity e : p.getNearbyEntities(radius, radius, radius))
                if (plugin.wildPals().isWild(e)) near++;
            for (int i = 0; i < Math.min(perCycle, want - near); i++) {
                if (spawnNear(p)) worldCount.merge(w, 1, Integer::sum);
            }
        }
    }

    private int countWorld(World w) {
        int n = 0;
        for (Entity e : w.getEntities()) if (plugin.wildPals().isWild(e)) n++;
        return n;
    }

    private boolean spawnNear(Player p) {
        PalType t = pick(plugin.meteor() != null && plugin.meteor().anyActive());
        if (t == null) return false;
        List<String> mobs = new ArrayList<>();
        for (String m : t.mobs()) if (Mythic.exists(m)) mobs.add(m);
        if (mobs.isEmpty()) return false;
        Location at = spot(p);
        if (at == null) return false;
        String mob = mobs.get(ThreadLocalRandom.current().nextInt(mobs.size()));
        return Mythic.spawn(mob, at) != null;
    }

    private PalType pick(boolean meteor) {
        List<PalType> list = new ArrayList<>();
        double sum = 0;
        Set<String> skip = new HashSet<>(plugin.getConfig().getStringList("pal.spawner.exclude"));
        skip.add("training_squirrel");
        for (PalType t : plugin.pals().types().values()) {
            if (skip.contains(t.id) || t.mobs().isEmpty()) continue;
            list.add(t);
            sum += weight(t.rarity, meteor);
        }
        if (list.isEmpty()) return null;
        double r = ThreadLocalRandom.current().nextDouble(sum);
        for (PalType t : list) {
            r -= weight(t.rarity, meteor);
            if (r <= 0) return t;
        }
        return list.get(list.size() - 1);
    }

    /** 플레이어에게서 20~40칸, 땅 위 (물 · 용암 · 나뭇잎 위는 안 돼요) */
    private Location spot(Player p) {
        World w = p.getWorld();
        ThreadLocalRandom r = ThreadLocalRandom.current();
        for (int tries = 0; tries < 8; tries++) {
            double ang = r.nextDouble(Math.PI * 2), dist = 20 + r.nextDouble(20);
            int x = (int) Math.floor(p.getLocation().getX() + Math.cos(ang) * dist);
            int z = (int) Math.floor(p.getLocation().getZ() + Math.sin(ang) * dist);
            if (!w.isChunkLoaded(x >> 4, z >> 4)) continue;
            Block top = w.getHighestBlockAt(x, z);
            Material m = top.getType();
            if (!m.isSolid() || top.isLiquid() || m.name().endsWith("LEAVES") || m == Material.CACTUS || m == Material.MAGMA_BLOCK) continue;
            Block above = top.getRelative(0, 1, 0), above2 = top.getRelative(0, 2, 0);
            if (!above.isPassable() || above.isLiquid() || !above2.isPassable()) continue;
            if (Math.abs(top.getY() - p.getLocation().getY()) > 24) continue;
            return top.getLocation().add(0.5, 1.05, 0.5);
        }
        return null;
    }
}
