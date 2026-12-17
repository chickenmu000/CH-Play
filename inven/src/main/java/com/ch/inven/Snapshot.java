package com.ch.inven;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;

/** 인벤토리 백업 한 개 */
public final class Snapshot {

    /** 백업 이유 */
    public enum Reason {
        DEATH("죽음"), JOIN("접속"), QUIT("퇴장"), WORLD("월드 이동"), AUTO("자동"), MANUAL("수동"), RESTORE("복구 전");
        public final String ko;
        Reason(String ko) { this.ko = ko; }

        public static Reason of(String s) {
            try { return valueOf(s); } catch (Exception e) { return MANUAL; }
        }
    }

    public long time;
    public Reason reason;
    public String world;
    public double x, y, z;
    public float yaw, pitch;
    public int level;
    public float exp;
    public double health, maxHealth;
    public int food;
    public float saturation;
    public String note = "";
    /** 0~35 보관함 · 핫바, 36~39 신발 · 바지 · 갑옷 · 투구, 40 왼손 (PlayerInventory 순서) */
    public ItemStack[] inv = new ItemStack[41];
    public ItemStack[] ender = new ItemStack[27];

    public static Snapshot of(Player p, Reason reason, String note) {
        Snapshot s = new Snapshot();
        s.time = System.currentTimeMillis();
        s.reason = reason;
        s.note = note == null ? "" : note;
        Location l = p.getLocation();
        s.world = l.getWorld() == null ? "" : l.getWorld().getName();
        s.x = l.getX();
        s.y = l.getY();
        s.z = l.getZ();
        s.yaw = l.getYaw();
        s.pitch = l.getPitch();
        s.level = p.getLevel();
        s.exp = p.getExp();
        s.health = p.getHealth();
        var a = p.getAttribute(Attribute.MAX_HEALTH);
        s.maxHealth = a == null ? 20 : a.getValue();
        s.food = p.getFoodLevel();
        s.saturation = p.getSaturation();
        s.inv = copy(p.getInventory().getContents(), 41);
        s.ender = copy(p.getEnderChest().getContents(), 27);
        return s;
    }

    static ItemStack[] copy(ItemStack[] src, int size) {
        ItemStack[] out = new ItemStack[size];
        for (int i = 0; i < Math.min(size, src.length); i++)
            out[i] = src[i] == null || src[i].getType().isAir() ? null : src[i].clone();
        return out;
    }

    public Location location() {
        World w = Bukkit.getWorld(world);
        return w == null ? null : new Location(w, x, y, z, yaw, pitch);
    }

    public int itemCount() {
        int n = 0;
        for (ItemStack it : inv) if (it != null) n++;
        return n;
    }

    /** 인벤토리 내용이 같은지 (자동 백업 중복 방지) */
    public boolean sameItems(Snapshot o) {
        return o != null && Arrays.equals(inv, o.inv) && Arrays.equals(ender, o.ender);
    }

    // ------------------------------------------------------------------ 저장

    static List<String> encode(ItemStack[] items) {
        List<String> out = new ArrayList<>(items.length);
        for (ItemStack it : items) {
            if (it == null || it.getType().isAir()) out.add("");
            else {
                try {
                    out.add(Base64.getEncoder().encodeToString(it.serializeAsBytes()));
                } catch (Throwable t) {
                    out.add("");
                }
            }
        }
        return out;
    }

    static ItemStack[] decode(List<String> list, int size) {
        ItemStack[] out = new ItemStack[size];
        if (list == null) return out;
        for (int i = 0; i < Math.min(size, list.size()); i++) {
            String s = list.get(i);
            if (s == null || s.isEmpty()) continue;
            try {
                out[i] = ItemStack.deserializeBytes(Base64.getDecoder().decode(s));
            } catch (Throwable t) {
                out[i] = null;
            }
        }
        return out;
    }

    public Map<String, Object> toMap() {
        Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("time", time);
        m.put("reason", reason.name());
        m.put("note", note);
        m.put("world", world);
        m.put("x", x);
        m.put("y", y);
        m.put("z", z);
        m.put("yaw", (double) yaw);
        m.put("pitch", (double) pitch);
        m.put("level", level);
        m.put("exp", (double) exp);
        m.put("health", health);
        m.put("max-health", maxHealth);
        m.put("food", food);
        m.put("saturation", (double) saturation);
        m.put("inv", encode(inv));
        m.put("ender", encode(ender));
        return m;
    }

    @SuppressWarnings("unchecked")
    public static Snapshot fromSection(ConfigurationSection c) {
        Snapshot s = new Snapshot();
        s.time = c.getLong("time");
        s.reason = Reason.of(c.getString("reason", "MANUAL"));
        s.note = c.getString("note", "");
        s.world = c.getString("world", "");
        s.x = c.getDouble("x");
        s.y = c.getDouble("y");
        s.z = c.getDouble("z");
        s.yaw = (float) c.getDouble("yaw");
        s.pitch = (float) c.getDouble("pitch");
        s.level = c.getInt("level");
        s.exp = (float) c.getDouble("exp");
        s.health = c.getDouble("health", 20);
        s.maxHealth = c.getDouble("max-health", 20);
        s.food = c.getInt("food", 20);
        s.saturation = (float) c.getDouble("saturation", 5);
        s.inv = decode(c.getStringList("inv"), 41);
        s.ender = decode(c.getStringList("ender"), 27);
        return s;
    }

    @SuppressWarnings("unchecked")
    public static Snapshot fromMap(Map<?, ?> m) {
        org.bukkit.configuration.MemoryConfiguration c = new org.bukkit.configuration.MemoryConfiguration();
        for (Map.Entry<?, ?> e : m.entrySet()) c.set(String.valueOf(e.getKey()), e.getValue());
        return fromSection(c);
    }
}
