package com.ch.artmap;

import org.bukkit.Location;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import java.util.ArrayDeque;
import java.util.Deque;

/** 이젤에 앉아서 그리는 중 */
public final class PaintSession {

    final Player player;
    final Easel easel;
    final ArtStore.Art art;
    final ArmorStand seat;
    private final Location planeCenter;
    private final Vector normal, right, up;
    private int cx = -1, cy = -1;
    /** 오른쪽 누르고 있을 때 선 긋기 */
    int lastX = -1, lastY = -1;
    long lastStroke;
    long lastRight;
    final Deque<byte[]> undo = new ArrayDeque<>();

    PaintSession(Player player, Easel easel, ArtStore.Art art, ArmorStand seat, ItemFrame frame) {
        this.player = player;
        this.easel = easel;
        this.art = art;
        this.seat = seat;
        this.normal = easel.facing.getDirection().normalize();
        Vector viewer = normal.clone().multiply(-1);
        this.up = new Vector(0, 1, 0);
        this.right = viewer.clone().crossProduct(up).normalize();
        Location fl = frame != null ? frame.getLocation() : easel.frameBlock().getLocation().add(0.5, 0.5, 0.5).subtract(normal.clone().multiply(0.46875));
        this.planeCenter = fl;
    }

    public int mapId() { return art.mapId; }
    public int cursorX() { return cx; }
    public int cursorY() { return cy; }

    /** 눈이 보는 곳 → 칸 (못 보면 -1) */
    void aim(int res) {
        Location eye = player.getEyeLocation();
        Vector d = eye.getDirection();
        double denom = d.dot(normal);
        if (Math.abs(denom) < 1e-6) {
            cx = cy = -1;
            return;
        }
        double t = planeCenter.toVector().subtract(eye.toVector()).dot(normal) / denom;
        if (t <= 0 || t > 6) {
            cx = cy = -1;
            return;
        }
        Vector hit = eye.toVector().add(d.clone().multiply(t)).subtract(planeCenter.toVector());
        double u = hit.dot(right), v = hit.dot(up);
        int px = (int) Math.floor((u + 0.5) * res), py = (int) Math.floor((0.5 - v) * res);
        if (px < 0 || py < 0 || px >= res || py >= res) {
            cx = cy = -1;
            return;
        }
        cx = px;
        cy = py;
    }

    void snapshot() {
        undo.push(art.pixels.clone());
        while (undo.size() > 20) undo.removeLast();
    }
}
