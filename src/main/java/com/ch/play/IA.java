package com.ch.play;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.lang.reflect.Method;

/**
 * ItemsAdder 가구 연결 (ItemsAdder 가 없어도 플러그인이 켜지도록 리플렉션으로).
 * 모양 값 "ia:네임스페이스:아이디" = ItemsAdder 가구
 */
public final class IA {
    private IA() {}

    public static final String PREFIX = "ia:";

    public static boolean isIa(String model) {
        return model != null && model.startsWith(PREFIX) && model.length() > PREFIX.length();
    }

    public static String id(String model) {
        return model.substring(PREFIX.length());
    }

    public static boolean available() {
        return Bukkit.getPluginManager().isPluginEnabled("ItemsAdder") && cls("dev.lone.itemsadder.api.CustomFurniture") != null;
    }

    private static Class<?> cls(String n) {
        try {
            return Class.forName(n);
        } catch (Throwable t) {
            return null;
        }
    }

    /** ItemsAdder 아이템 (없으면 null) */
    public static ItemStack stack(String id) {
        try {
            Class<?> c = cls("dev.lone.itemsadder.api.CustomStack");
            if (c == null) return null;
            Object cs = c.getMethod("getInstance", String.class).invoke(null, id);
            return cs == null ? null : (ItemStack) c.getMethod("getItemStack").invoke(cs);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 손에 든 아이템이 ItemsAdder 아이템이면 "네임스페이스:아이디", 아니면 null */
    public static String idOf(ItemStack item) {
        if (item == null || item.getType().isAir()) return null;
        try {
            Class<?> c = cls("dev.lone.itemsadder.api.CustomStack");
            if (c == null) return null;
            Object cs = c.getMethod("byItemStack", ItemStack.class).invoke(null, item);
            return cs == null ? null : (String) c.getMethod("getNamespacedID").invoke(cs);
        } catch (Throwable t) {
            return null;
        }
    }

    public static boolean exists(String id) {
        return stack(id) != null;
    }

    /** 우리 아이템에 ItemsAdder 아이템 모양만 입혀요 (설치는 우리 플러그인이 해요) */
    @SuppressWarnings("deprecation")
    public static void skin(ItemStack target, String id) {
        ItemStack src = stack(id);
        if (src == null || !src.hasItemMeta()) return;
        ItemMeta s = src.getItemMeta();
        ItemMeta m = target.getItemMeta();
        try {
            // 모양이 원래 재료(예: 종이)의 모델 번호로 정해지는 아이템이면, 그 재료의 모델을 쓰게 해요
            if (s.hasItemModel()) m.setItemModel(s.getItemModel());
            else if (src.getType() != target.getType()) m.setItemModel(src.getType().getKey());
        } catch (Throwable ignored) { }
        try {
            if (s.hasCustomModelData()) m.setCustomModelDataComponent(s.getCustomModelDataComponent());
        } catch (Throwable t) {
            try {
                if (s.hasCustomModelData()) m.setCustomModelData(s.getCustomModelData());
            } catch (Throwable ignored) { }
        }
        target.setItemMeta(m);
    }

    /** 가구 놓기 (보이는 모양만, 단단하지 않게). 실패하면 null */
    public static Entity spawn(String id, Location at) {
        try {
            Class<?> c = cls("dev.lone.itemsadder.api.CustomFurniture");
            if (c == null) return null;
            Object f = c.getMethod("spawnPreciseNonSolid", String.class, Location.class).invoke(null, id, at);
            if (f == null) return null;
            Entity ent = (Entity) c.getMethod("getEntity").invoke(f);
            if (ent != null && at.getYaw() != 0) Facing.apply(ent, at.getYaw());
            return ent;
        } catch (Throwable t) {
            Bukkit.getLogger().warning("[CH-Play] ItemsAdder 가구를 놓지 못했어요: " + id + " (" + t + ")");
            return null;
        }
    }

    /** 가구 치우기 */
    public static void remove(Entity e) {
        if (e == null) return;
        try {
            Class<?> c = cls("dev.lone.itemsadder.api.CustomFurniture");
            if (c != null) {
                Object f = c.getMethod("byAlreadySpawned", Entity.class).invoke(null, e);
                if (f != null) {
                    c.getMethod("remove", boolean.class).invoke(f, false);
                    return;
                }
            }
        } catch (Throwable ignored) { }
        e.remove();
    }

    /**
     * 가구 우클릭 · 부수기 이벤트 연결.
     * handler(player, entity, breaking) 가 true 를 주면 그 이벤트를 취소해요.
     */
    public static void listen(CHPlay plugin, Handler handler) {
        if (!available()) return;
        hook(plugin, "dev.lone.itemsadder.api.Events.FurnitureInteractEvent", false, handler);
        hook(plugin, "dev.lone.itemsadder.api.Events.FurnitureBreakEvent", true, handler);
    }

    public interface Handler {
        boolean on(Player p, Entity furniture, boolean breaking);
    }

    @SuppressWarnings("unchecked")
    private static void hook(CHPlay plugin, String name, boolean breaking, Handler handler) {
        Class<?> c = cls(name);
        if (c == null || !Event.class.isAssignableFrom(c)) return;
        try {
            Method ge = c.getMethod("getBukkitEntity");
            Method gp = c.getMethod("getPlayer");
            Bukkit.getPluginManager().registerEvent((Class<? extends Event>) c, new Listener() { }, EventPriority.LOWEST, (l, ev) -> {
                if (!c.isInstance(ev)) return;
                try {
                    Entity ent = (Entity) ge.invoke(ev);
                    Player p = (Player) gp.invoke(ev);
                    if (ent != null && p != null && handler.on(p, ent, breaking) && ev instanceof Cancellable ca) ca.setCancelled(true);
                } catch (Throwable ignored) { }
            }, plugin, false);
        } catch (Throwable t) {
            plugin.getLogger().warning("ItemsAdder 가구 이벤트 연결 실패: " + name);
        }
    }
}
