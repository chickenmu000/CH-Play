package com.ch.play.shop;

import com.ch.play.CHPlay;
import com.ch.play.Mythic;
import io.papermc.paper.event.entity.EntityKnockbackEvent;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.util.Vector;

import java.util.*;

/**
 * NPC 고정: 스킬 · 넉백 · 밀치기로 NPC가 밀려나지 않게 해요.
 *  NPC = MythicMobs 몹 종류(또는 ModelEngine 모델)가 npc 로 시작하거나 npc-links 에 있는 것 + npc-anchor.extra-types
 *  - 넉백 이벤트 취소 · 넉백 저항 1
 *  - 2틱마다 처음 자리에서 벗어났으면 제자리로 (관리자가 멀리 옮긴 건 새 자리로 인정)
 */
public final class NpcAnchor implements Listener {

    private final CHPlay plugin;
    /** NPC → 고정 자리 */
    private final Map<UUID, Location> anchors = new HashMap<>();
    /** 이미 확인한 엔티티 (NPC 아님) */
    private final Set<UUID> notNpc = new HashSet<>();

    public NpcAnchor(CHPlay plugin) {
        this.plugin = plugin;
        Bukkit.getScheduler().runTaskTimer(plugin, this::scan, 40L, 100L);
        Bukkit.getScheduler().runTaskTimer(plugin, this::hold, 20L, 2L);
    }

    private ConfigurationSection cfg() {
        ConfigurationSection c = plugin.getConfig().getConfigurationSection("npc-anchor");
        return c != null ? c : new org.bukkit.configuration.file.YamlConfiguration();
    }

    private boolean enabled() { return cfg().getBoolean("enabled", true); }

    private boolean isNpcType(String id) {
        if (id == null || id.isEmpty()) return false;
        String low = id.toLowerCase(Locale.ROOT);
        if (cfg().getStringList("ignore-types").contains(id)) return false;
        if (low.startsWith("npc")) return true;
        ConfigurationSection links = plugin.getConfig().getConfigurationSection("npc-links");
        if (links != null && links.contains(id)) return true;
        return cfg().getStringList("extra-types").contains(id);
    }

    private boolean isNpc(Entity e) {
        if (!(e instanceof LivingEntity) || e instanceof Player) return false;
        if (e.getScoreboardTags().contains("ch_npc")) return true;
        if (!Mythic.available()) return false;
        if (isNpcType(Mythic.type(e))) return true;
        for (String m : models(e)) if (isNpcType(m)) return true;
        return false;
    }

    private static List<String> models(Entity ent) {
        List<String> out = new ArrayList<>();
        if (!Bukkit.getPluginManager().isPluginEnabled("ModelEngine")) return out;
        try {
            Class<?> api = Class.forName("com.ticxo.modelengine.api.ModelEngineAPI");
            Object me;
            try {
                me = api.getMethod("getModeledEntity", Entity.class).invoke(null, ent);
            } catch (NoSuchMethodException e) {
                me = api.getMethod("getModeledEntity", UUID.class).invoke(null, ent.getUniqueId());
            }
            if (me == null) return out;
            Object models = me.getClass().getMethod("getModels").invoke(me);
            if (models instanceof Map<?, ?> m) for (Object k : m.keySet()) out.add(String.valueOf(k));
        } catch (Throwable ignored) {
        }
        return out;
    }

    /** 5초마다 새 NPC 찾기 */
    private void scan() {
        if (!enabled()) return;
        List<String> worlds = cfg().getStringList("worlds");
        for (World w : Bukkit.getWorlds()) {
            if (!worlds.isEmpty() && !worlds.contains(w.getName())) continue;
            for (LivingEntity e : w.getLivingEntities()) {
                UUID id = e.getUniqueId();
                if (anchors.containsKey(id) || notNpc.contains(id)) continue;
                if (!isNpc(e)) {
                    notNpc.add(id);
                    continue;
                }
                anchors.put(id, e.getLocation().clone());
                AttributeInstance kr = e.getAttribute(Attribute.KNOCKBACK_RESISTANCE);
                if (kr != null) kr.setBaseValue(1.0);
            }
        }
        if (notNpc.size() > 50_000) notNpc.clear();
    }

    /** 2틱마다 제자리로 */
    private void hold() {
        if (!enabled() || anchors.isEmpty()) return;
        double far = cfg().getDouble("re-anchor-distance", 24);
        Iterator<Map.Entry<UUID, Location>> it = anchors.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, Location> en = it.next();
            Entity e = Bukkit.getEntity(en.getKey());
            if (e == null || !e.isValid()) {
                it.remove();
                continue;
            }
            Location home = en.getValue();
            Location now = e.getLocation();
            if (now.getWorld() != home.getWorld() || now.distanceSquared(home) > far * far) {
                // 관리자가 옮겼어요 → 새 자리
                en.setValue(now.clone());
                continue;
            }
            double dx = now.getX() - home.getX(), dy = now.getY() - home.getY(), dz = now.getZ() - home.getZ();
            if (dx * dx + dz * dz > 0.0025 || Math.abs(dy) > 0.05) {
                Location back = home.clone();
                back.setYaw(now.getYaw());
                back.setPitch(now.getPitch());
                e.setVelocity(new Vector());
                e.teleport(back);
            } else if (e.getVelocity().lengthSquared() > 0.0001) {
                e.setVelocity(new Vector());
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onKnockback(EntityKnockbackEvent e) {
        if (enabled() && anchors.containsKey(e.getEntity().getUniqueId())) e.setCancelled(true);
    }

    /** NPC가 맞아서 다치거나 밀리지 않게 (이미 무적이면 그대로) */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        if (!enabled() || !cfg().getBoolean("invulnerable", true)) return;
        if (anchors.containsKey(e.getEntity().getUniqueId())) e.setCancelled(true);
    }
}
