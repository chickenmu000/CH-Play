package com.ch.artmap;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemFrame;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.UUID;

/**
 * 이젤: 아래 · 위 두 칸은 보이지 않는 방벽, 앞면에 그림 액자(지도), 나무 다리는 블록 디스플레이.
 *  facing = 그림이 보는 쪽 (앉는 쪽)
 */
public final class Easel {
    public final String id;
    public final String world;
    public final int x, y, z;
    public final BlockFace facing;
    public UUID owner;
    /** 올려 둔 캔버스 지도 번호 (-1 = 없음) */
    public int mapId = -1;

    public Easel(String id, String world, int x, int y, int z, BlockFace facing, UUID owner) {
        this.id = id;
        this.world = world;
        this.x = x;
        this.y = y;
        this.z = z;
        this.facing = facing;
        this.owner = owner;
    }

    public World bukkitWorld() {
        return Bukkit.getWorld(world);
    }

    public Block base() {
        World w = bukkitWorld();
        return w == null ? null : w.getBlockAt(x, y, z);
    }

    public Block top() {
        Block b = base();
        return b == null ? null : b.getRelative(BlockFace.UP);
    }

    /** 액자 자리 (위 칸 앞) */
    public Block frameBlock() {
        Block t = top();
        return t == null ? null : t.getRelative(facing);
    }

    public boolean isPart(Block b) {
        return b != null && b.getWorld().getName().equals(world) && b.getX() == x && b.getZ() == z && (b.getY() == y || b.getY() == y + 1);
    }

    /** 앉는 자리 */
    public Location seat() {
        World w = bukkitWorld();
        Vector f = facing.getDirection();
        Location l = new Location(w, x + 0.5 + f.getX() * 1.45, y + 0.05, z + 0.5 + f.getZ() * 1.45);
        l.setDirection(f.clone().multiply(-1));
        return l;
    }

    public static float yaw(BlockFace f) {
        return switch (f) {
            case SOUTH -> 0;
            case WEST -> 90;
            case NORTH -> 180;
            case EAST -> -90;
            default -> 0;
        };
    }

    public ItemFrame frame(NamespacedKey key) {
        Block fb = frameBlock();
        if (fb == null || !fb.getWorld().isChunkLoaded(x >> 4, z >> 4)) return null;
        for (Entity e : fb.getWorld().getNearbyEntities(fb.getLocation().add(0.5, 0.5, 0.5), 0.8, 0.8, 0.8)) {
            if (e instanceof ItemFrame f && id.equals(f.getPersistentDataContainer().get(key, PersistentDataType.STRING))) return f;
        }
        return null;
    }

    // ------------------------------------------------------------------ 만들기 · 치우기

    public void build(NamespacedKey key) {
        World w = bukkitWorld();
        base().setType(Material.BARRIER);
        top().setType(Material.BARRIER);
        Block fb = frameBlock();
        w.spawn(fb.getLocation(), ItemFrame.class, f -> {
            f.setFacingDirection(facing, true);
            f.setFixed(true);
            f.setVisible(false);
            f.setInvulnerable(true);
            f.setSilent(true);
            f.getPersistentDataContainer().set(key, PersistentDataType.STRING, id);
        });
        Location o = new Location(w, x + 0.5, y, z + 0.5, yaw(facing), 0);
        // 앞다리 둘 · 뒷다리 · 받침 · 윗대
        leg(o, key, -0.40f, 0f, 0.36f, 0.08f, 2.15f, 0.08f, -6f);
        leg(o, key, 0.32f, 0f, 0.36f, 0.08f, 2.15f, 0.08f, -6f);
        leg(o, key, -0.04f, 0f, -0.55f, 0.08f, 2.2f, 0.08f, 24f);
        leg(o, key, -0.46f, 0.93f, 0.40f, 0.92f, 0.07f, 0.22f, 0f);
        leg(o, key, -0.46f, 2.02f, 0.44f, 0.92f, 0.07f, 0.07f, 0f);
    }

    private void leg(Location o, NamespacedKey key, float tx, float ty, float tz, float sx, float sy, float sz, float tiltDeg) {
        o.getWorld().spawn(o, BlockDisplay.class, d -> {
            d.setBlock(Material.STRIPPED_SPRUCE_WOOD.createBlockData());
            d.setTransformation(new Transformation(new Vector3f(tx, ty, tz),
                    new AxisAngle4f((float) Math.toRadians(tiltDeg), 1, 0, 0),
                    new Vector3f(sx, sy, sz), new AxisAngle4f()));
            d.setRotation(o.getYaw(), 0);
            d.getPersistentDataContainer().set(key, PersistentDataType.STRING, id);
        });
    }

    public void destroy(NamespacedKey key) {
        World w = bukkitWorld();
        if (w == null) return;
        Location c = new Location(w, x + 0.5, y + 1, z + 0.5);
        for (Entity e : w.getNearbyEntities(c, 2.5, 2.5, 2.5)) {
            if (id.equals(e.getPersistentDataContainer().get(key, PersistentDataType.STRING))) e.remove();
        }
        if (base().getType() == Material.BARRIER) base().setType(Material.AIR);
        if (top().getType() == Material.BARRIER) top().setType(Material.AIR);
    }
}
