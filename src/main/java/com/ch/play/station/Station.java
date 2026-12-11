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

    // 저장 안 하는 것
    boolean full;
    boolean active;
    double rate;
    TextDisplay display;
    final Map<UUID, Entity> mobs = new HashMap<>();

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

    public boolean full() { return full; }
    public boolean active() { return active; }
    public double rate() { return rate; }
}
