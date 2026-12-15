package com.ch.play.pal;

import com.ch.play.CHPlay;
import com.ch.play.Mythic;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntitySpawnEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.util.*;

/**
 * 야생 펠: 스폰되면 이름 · 소멸 시각을 몹에 적어 두고 (CH-MOB 체력바가 읽어요),
 * pal.despawn-seconds (기본 300초) 가 지나면 사라져요. 스피어에 들어가 흔들리는 중이면 기다려요.
 *
 * 몹에 적는 값 (다른 플러그인용)
 *   ch-play:pal_name   펠 이름 (&색코드)
 *   ch-play:despawn_at 사라지는 시각 (System.currentTimeMillis 기준 ms)
 */
public final class WildPalService implements Listener {

    private final CHPlay plugin;
    private final NamespacedKey nameKey, despawnKey;
    private final Set<UUID> tracked = new HashSet<>();
    private BukkitTask task;

    public WildPalService(CHPlay plugin) {
        this.plugin = plugin;
        this.nameKey = new NamespacedKey(plugin, "pal_name");
        this.despawnKey = new NamespacedKey(plugin, "despawn_at");
    }

    private long lifeMillis() {
        return Math.max(10, plugin.getConfig().getLong("pal.despawn-seconds", 300)) * 1000L;
    }

    public void start() {
        if (task == null) task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, 20L);
    }

    public void stop() {
        if (task != null) task.cancel();
        task = null;
    }

    /** 야생 펠이면 이름 · 소멸 시각 적기 */
    public void mark(Entity e) {
        if (!(e instanceof LivingEntity) || !e.isValid()) return;
        if (plugin.stations().isWorker(e) || plugin.mounts().isMount(e)) return;
        PalType t = plugin.pals().byMob(Mythic.type(e));
        var pdc = e.getPersistentDataContainer();
        if (t == null) {
            // 예전에 잘못 붙은 펠 표시 지우기
            pdc.remove(nameKey);
            pdc.remove(despawnKey);
            return;
        }
        pdc.set(nameKey, PersistentDataType.STRING, t.name);
        if (!pdc.has(despawnKey, PersistentDataType.LONG) && e instanceof LivingEntity le) rollLevel(le, t);
        if (!pdc.has(despawnKey, PersistentDataType.LONG)) {
            pdc.set(despawnKey, PersistentDataType.LONG, System.currentTimeMillis() + lifeMillis());
        }
        tracked.add(e.getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSpawn(EntitySpawnEvent e) {
        Entity ent = e.getEntity();
        if (!(ent instanceof LivingEntity)) return;
        // MythicMobs 는 스폰한 다음에 몹 종류를 붙여요 -> 한 틱 뒤에 확인
        Bukkit.getScheduler().runTaskLater(plugin, () -> mark(ent), 2L);
    }

    // ------------------------------------------------------------------ 안 죽게

    private static final Set<org.bukkit.event.entity.EntityDamageEvent.DamageCause> ENV = EnumSet.of(
            org.bukkit.event.entity.EntityDamageEvent.DamageCause.SUFFOCATION,
            org.bukkit.event.entity.EntityDamageEvent.DamageCause.FIRE,
            org.bukkit.event.entity.EntityDamageEvent.DamageCause.FIRE_TICK,
            org.bukkit.event.entity.EntityDamageEvent.DamageCause.LAVA,
            org.bukkit.event.entity.EntityDamageEvent.DamageCause.HOT_FLOOR,
            org.bukkit.event.entity.EntityDamageEvent.DamageCause.CAMPFIRE,
            org.bukkit.event.entity.EntityDamageEvent.DamageCause.DROWNING,
            org.bukkit.event.entity.EntityDamageEvent.DamageCause.CONTACT,
            org.bukkit.event.entity.EntityDamageEvent.DamageCause.CRAMMING,
            org.bukkit.event.entity.EntityDamageEvent.DamageCause.FALL,
            org.bukkit.event.entity.EntityDamageEvent.DamageCause.FREEZE);

    public boolean isWild(Entity e) {
        return e != null && e.getPersistentDataContainer().has(nameKey);
    }

    /**
     * 야생 펠: 벽 끼임 · 불 · 용암 · 익사 · 낙하로는 안 죽어요.
     * pal.invincible-worlds (기본 adventure) 에서는 아무 피해도 안 받아요 (너클은 체력을 직접 깎아서 상관없어요)
     */
    @EventHandler(priority = EventPriority.HIGH)
    public void onDamage(org.bukkit.event.entity.EntityDamageEvent e) {
        Entity ent = e.getEntity();
        if (!isWild(ent)) return;
        boolean world = plugin.getConfig().getStringList("pal.invincible-worlds").contains(ent.getWorld().getName());
        if (world || ENV.contains(e.getCause())) {
            e.setCancelled(true);
            ent.setFireTicks(0);
            if (e.getCause() == org.bukkit.event.entity.EntityDamageEvent.DamageCause.SUFFOCATION) unstuck(ent);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onCombust(org.bukkit.event.entity.EntityCombustEvent e) {
        if (isWild(e.getEntity()) || plugin.stations().isWorker(e.getEntity())) e.setCancelled(true);
    }

    /** 벽에 끼면 위로 빼주기 */
    public static void unstuck(Entity ent) {
        Location l = ent.getLocation();
        for (int dy = 1; dy <= 6; dy++) {
            Location to = l.clone().add(0, dy, 0);
            if (to.getBlock().isPassable() && to.clone().add(0, 1, 0).getBlock().isPassable()) {
                ent.teleport(to.getBlock().getLocation().add(0.5, 0, 0.5).setDirection(l.getDirection()));
                return;
            }
        }
    }

    /**
     * 새로 나온 야생 펠 레벨: 희귀도별 범위 (pal.levels.<희귀도>: "최소-최대")
     * 레벨 1당 최대 체력 +pal.level-health% (기본 5)
     */
    private void rollLevel(LivingEntity e, PalType t) {
        String range = plugin.getConfig().getString("pal.levels." + Math.max(1, Math.min(6, t.rarity)),
                new String[]{"", "1-5", "3-10", "8-16", "12-22", "18-28", "25-35"}[Math.max(1, Math.min(6, t.rarity))]);
        int lo = 1, hi = 1;
        try {
            String[] a = range.split("-");
            lo = Math.max(1, Integer.parseInt(a[0].trim()));
            hi = Math.max(lo, Integer.parseInt(a[a.length - 1].trim()));
        } catch (RuntimeException ignored) {
        }
        int lv = lo + java.util.concurrent.ThreadLocalRandom.current().nextInt(hi - lo + 1);
        if (lv <= 1) return;
        Mythic.setLevel(e, lv);
        double per = plugin.getConfig().getDouble("pal.level-health", 5) / 100.0;
        var attr = e.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH);
        if (attr != null && per > 0) {
            double max = attr.getBaseValue() * (1 + per * (lv - 1));
            attr.setBaseValue(max);
            e.setHealth(max);
        }
    }

    /** 청크가 다시 올라올 때: 펠 다시 추적 (잘못 붙은 표시는 지우기) */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onLoad(org.bukkit.event.world.EntitiesLoadEvent e) {
        List<Entity> list = new ArrayList<>(e.getEntities());
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            for (Entity ent : list) {
                if (ent instanceof LivingEntity && (ent.getPersistentDataContainer().has(nameKey) || Mythic.type(ent) != null)) mark(ent);
            }
        }, 2L);
    }

    private void tick() {
        long now = System.currentTimeMillis();
        for (UUID id : new ArrayList<>(tracked)) {
            Entity e = Bukkit.getEntity(id);
            if (e == null || !e.isValid()) {
                tracked.remove(id);
                continue;
            }
            Long at = e.getPersistentDataContainer().get(despawnKey, PersistentDataType.LONG);
            if (at == null || now < at || plugin.capture().isShaking(id)) continue;
            Location l = e.getLocation();
            l.getWorld().spawnParticle(Particle.POOF, l.clone().add(0, e.getHeight() / 2, 0), 15, 0.4, 0.4, 0.4, 0.02);
            e.remove();
            tracked.remove(id);
        }
    }
}
