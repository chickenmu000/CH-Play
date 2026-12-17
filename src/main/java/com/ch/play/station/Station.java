package com.ch.play.station;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.ItemStack;

import java.util.*;

/** 땅에 설치된 작업장 하나 */
public final class Station {

    /** 배치된 펠 (펠 ID · 주인 · 펠 종류) */
    public record Worker(UUID pal, UUID owner, String type) {}

    public final String key;
    public final String typeId;
    public final String world;
    public final int x, y, z;
    public final UUID owner;
    public final List<Worker> workers = new ArrayList<>();
    public double progress;
    public final ItemStack[] storage = new ItemStack[StationService.STORAGE];
    /** 펠별 배고픔 (100 = 배부름) */
    public final Map<UUID, Double> hunger = new HashMap<>();
    /** 제작대: 고른 레시피 · 재료 9칸 */
    public String recipe = "";
    public final ItemStack[] input = new ItemStack[StationService.INPUT];
    /** 제작대: 만들 개수 (0 = 재료가 있는 만큼 계속) · 지금까지 만든 개수 */
    public int goal;
    public int made;

    // 저장 안 하는 것
    boolean full;
    /** 제작대: 재료 부족 · 레시피 없음 */
    String blocked;
    boolean hungry;
    boolean active;
    double rate;
    /** 두 배 생산 확률 (일하는 펠 특성 합) */
    double luck;
    /** 자는 펠 수 */
    int sleeping;
    /** 이번에 일한 펠 종류 (목장 생산용) */
    final java.util.List<String> producing = new java.util.ArrayList<>();
    TextDisplay display;
    Entity model;
    final Map<UUID, Entity> mobs = new HashMap<>();
    /** 일하는 펠 머리 위 글씨 (이름 · 작업 · 배고픔) */
    final Map<UUID, org.bukkit.entity.TextDisplay> labels = new HashMap<>();
    final Map<UUID, Double> heights = new HashMap<>();

    public Station(String typeId, String world, int x, int y, int z, UUID owner) {
        this.key = key(world, x, y, z);
        this.typeId = typeId;
        this.world = world;
        this.x = x;
        this.y = y;
        this.z = z;
        this.owner = owner;
    }

    public static String key(String world, int x, int y, int z) {
        return world + ";" + x + ";" + y + ";" + z;
    }

    public static String key(Block b) {
        return key(b.getWorld().getName(), b.getX(), b.getY(), b.getZ());
    }

    public World bukkitWorld() {
        return Bukkit.getWorld(world);
    }

    public Location center() {
        World w = bukkitWorld();
        return w == null ? null : new Location(w, x + 0.5, y + 0.5, z + 0.5);
    }

    public double hunger(UUID pal) { return hunger.getOrDefault(pal, 100.0); }
    public boolean full() { return full; }
    public String blocked() { return blocked; }
    public boolean hungry() { return hungry; }
    public boolean active() { return active; }
    public double rate() { return rate; }
}
