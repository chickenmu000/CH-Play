package com.ch.play.pal;

import com.ch.play.CHPlay;
import com.ch.play.Mythic;
import com.ch.play.Text;
import io.papermc.paper.entity.TeleportFlag;
import org.bukkit.Bukkit;
import org.bukkit.Input;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDismountEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.util.*;

/**
 * 펠 탑승: 펠 보관함의 [탑승하기] → 펠 몹 소환 + 좌석(보이지 않는 Interaction)에 태우기.
 *   WASD 이동 · 스페이스 점프 · 웅크리기 = 내리기 (내리면 펠은 돌아가요)
 *   속도 = 펠마다 잡을 때 정한 탑승 속도 1~100 → config mount.speed-blocks (초당 블록)
 */
public final class MountService implements Listener {

    private static final class Ride {
        final Player player;
        final OwnedPal pal;
        final Entity mob;
        final Interaction seat;
        final double perTick;

        Ride(Player player, OwnedPal pal, Entity mob, Interaction seat, double perTick) {
            this.player = player;
            this.pal = pal;
            this.mob = mob;
            this.seat = seat;
            this.perTick = perTick;
        }
    }

    private final CHPlay plugin;
    private final NamespacedKey key;
    private final Map<UUID, Ride> rides = new HashMap<>();
    private BukkitTask task;

    public MountService(CHPlay plugin) {
        this.plugin = plugin;
        this.key = new NamespacedKey(plugin, "mount");
    }

    /** 이 펠을 타고 있는지 */
    public boolean riding(UUID player, UUID pal) {
        Ride r = rides.get(player);
        return r != null && r.pal.id.equals(pal);
    }

    public boolean isMount(Entity e) {
        return e != null && e.getPersistentDataContainer().has(key, PersistentDataType.STRING);
    }

    /** 펠의 탑승 속도 (아직 없으면 지금 정해요) */
    public int speedOf(UUID owner, OwnedPal pal) {
        if (pal.speed <= 0) {
            pal.speed = plugin.pals().rollSpeed(plugin.pals().type(pal.type));
            plugin.palStorage().save(owner);
        }
        return (int) Math.max(1, Math.min(100, Math.round(pal.speed * plugin.traits().mount(pal))));
    }

    /** 탑승 속도 → 초당 블록 */
    public double blocksPerSecond(int speed) {
        double min = plugin.getConfig().getDouble("mount.speed-blocks.min", 4);
        double max = plugin.getConfig().getDouble("mount.speed-blocks.max", 14);
        return min + (max - min) * Math.max(0, Math.min(100, speed)) / 100.0;
    }

    /** 탈 수 있으면 null, 아니면 이유 */
    public String canRide(Player p, OwnedPal pal) {
        PalType t = plugin.pals().type(pal.type);
        if (t == null) return "&c없어진 펠 종류예요.";
        if (!t.mount) return "&c이 펠은 탈 수 없어요.";
        plugin.stations().fixPal(pal);
        if (pal.station != null && !pal.station.isEmpty()) return "&c일하는 펠은 탈 수 없어요. 작업장에서 먼저 빼 주세요.";
        if (plugin.expeditions().away(p.getUniqueId(), pal.id)) return "&c원정 중인 펠은 탈 수 없어요.";
        if (!Mythic.available()) return "&cMythicMobs 가 없어요.";
        if (plugin.getConfig().getStringList("mount.disabled-worlds").contains(p.getWorld().getName())) return "&c이 월드에서는 펠을 탈 수 없어요.";
        if (p.isInsideVehicle() && !(p.getVehicle() instanceof Interaction s && isMount(s))) return "&c지금은 탈 수 없어요.";
        return null;
    }

    public void ride(Player p, OwnedPal pal) {
        String why = canRide(p, pal);
        if (why != null) {
            plugin.msg(p, why);
            return;
        }
        end(p.getUniqueId(), false);
        PalType t = plugin.pals().type(pal.type);
        Location at = p.getLocation();
        // 산책 중인 펠이면 그 자리에서 바로 타요
        if (plugin.companions() != null && plugin.companions().walking(p.getUniqueId(), pal.id)) {
            Entity walkMob = plugin.companions().mobOf(p.getUniqueId());
            plugin.companions().dismiss(p.getUniqueId(), false);
            if (walkMob != null && walkMob.getWorld() == p.getWorld() && walkMob.getLocation().distanceSquared(at) < 64) {
                Location w = walkMob.getLocation();
                w.setYaw(at.getYaw());
                w.setPitch(at.getPitch());
                at = w;
            }
        }
        Entity mob = Mythic.spawn(t.mountMob(), at);
        if (mob == null) {
            plugin.msg(p, "&c펠 몹을 소환하지 못했어요. &7(" + t.mountMob() + ")");
            return;
        }
        String tag = p.getUniqueId() + "|" + pal.id;
        mob.setPersistent(false);
        mob.getPersistentDataContainer().set(key, PersistentDataType.STRING, tag);
        mob.setSilent(true);
        if (mob instanceof Mob m) m.setAware(false);
        if (mob instanceof LivingEntity le) {
            le.setRemoveWhenFarAway(false);
            le.setCollidable(false);
        }
        mob.setRotation(at.getYaw(), 0);
        Interaction seat = at.getWorld().spawn(at, Interaction.class, s -> {
            s.setPersistent(false);
            s.setInteractionWidth(0.2f);
            s.setInteractionHeight((float) Math.max(0.1, t.seatHeight));
            s.setResponsive(false);
            s.getPersistentDataContainer().set(key, PersistentDataType.STRING, tag);
        });
        seat.addPassenger(p);
        int speed = speedOf(p.getUniqueId(), pal);
        rides.put(p.getUniqueId(), new Ride(p, pal, mob, seat, blocksPerSecond(speed) / 20.0));
        p.playSound(p.getLocation(), Sound.ENTITY_HORSE_SADDLE, 0.6f, 1.2f);
        String name = pal.nick.isEmpty() ? Text.plainName(t.name) : pal.nick;
        p.sendActionBar(Text.c("&a" + name + " &f탑승! &7속도 " + speed + " &8· 웅크리면 내려요"));
        start();
    }

    /** 내리기 (펠은 돌아가요) */
    public void end(UUID player, boolean message) {
        Ride r = rides.remove(player);
        if (r == null) return;
        if (r.seat.isValid()) {
            r.seat.eject();
            r.seat.remove();
        }
        if (r.mob.isValid()) {
            Location l = r.mob.getLocation();
            l.getWorld().spawnParticle(Particle.CLOUD, l.clone().add(0, 0.6, 0), 12, 0.4, 0.4, 0.4, 0.01);
            r.mob.remove();
        }
        if (message && r.player.isOnline()) r.player.sendActionBar(Text.c("&7펠이 보관함으로 돌아갔어요."));
        if (rides.isEmpty()) stop();
    }

    public void endAll() {
        for (UUID id : new ArrayList<>(rides.keySet())) end(id, false);
    }

    private void start() {
        if (task == null) task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
    }

    private void stop() {
        if (task != null) task.cancel();
        task = null;
    }

    // ------------------------------------------------------------------ 매 틱: 입력 → 이동

    private void tick() {
        for (Ride r : new ArrayList<>(rides.values())) {
            Player p = r.player;
            if (!p.isOnline() || !r.mob.isValid() || !r.seat.isValid() || p.getVehicle() != r.seat
                    || r.mob.getWorld() != p.getWorld()) {
                end(p.getUniqueId(), true);
                continue;
            }
            Input in = p.getCurrentInput();
            float yaw = p.getLocation().getYaw();
            double rad = Math.toRadians(yaw);
            Vector forward = new Vector(-Math.sin(rad), 0, Math.cos(rad));
            Vector left = new Vector(Math.cos(rad), 0, Math.sin(rad));
            double f = (in.isForward() ? 1 : 0) - (in.isBackward() ? 0.5 : 0);
            double s = ((in.isLeft() ? 1 : 0) - (in.isRight() ? 1 : 0)) * 0.7;
            Vector move = forward.multiply(f).add(left.multiply(s));
            if (move.lengthSquared() > 1) move.normalize();
            double speed = r.perTick * (in.isSprint() ? 1.15 : 1.0);
            move.multiply(speed);

            Vector v = r.mob.getVelocity();
            double vy = v.getY();
            boolean ground = r.mob.isOnGround();
            if (ground && in.isJump()) vy = 0.5;
            else if (ground && move.lengthSquared() > 1e-4 && blocked(r.mob, move)) vy = 0.45; // 한 칸 턱은 자동으로
            r.mob.setVelocity(new Vector(move.getX(), vy, move.getZ()));
            r.mob.setRotation(yaw, 0);

            Location seatAt = r.mob.getLocation();
            seatAt.setYaw(yaw);
            seatAt.setPitch(0);
            r.seat.teleport(seatAt, TeleportFlag.EntityState.RETAIN_PASSENGERS);
        }
    }

    /** 가는 방향 발밑에 블록이 있고 그 위가 비었는지 */
    private static boolean blocked(Entity mob, Vector move) {
        Vector dir = move.clone().normalize().multiply(mob.getWidth() / 2 + 0.4);
        Location ahead = mob.getLocation().add(dir);
        Block feet = ahead.getBlock();
        return feet.getType().isSolid() && !feet.getRelative(0, 1, 0).getType().isSolid()
                && !feet.getRelative(0, 2, 0).getType().isSolid();
    }

    // ------------------------------------------------------------------ 이벤트

    /** 내리면 (웅크리기) 펠은 돌아가지 않고 옆에서 산책해요 · 우클릭하면 다시 타요 */
    @EventHandler
    public void onDismount(EntityDismountEvent e) {
        if (!(e.getEntity() instanceof Player p) || !isMount(e.getDismounted())) return;
        Ride r = rides.get(p.getUniqueId());
        OwnedPal pal = r == null ? null : r.pal;
        Bukkit.getScheduler().runTask(plugin, () -> {
            boolean walk = pal != null && p.isOnline() && !p.isDead() && plugin.companions() != null
                    && plugin.getConfig().getBoolean("mount.walk-after-dismount", true);
            end(p.getUniqueId(), !walk);
            if (!walk) return;
            String name = pal.nick.isEmpty() ? Text.plainName(plugin.pals().type(pal.type).name) : pal.nick;
            if (!plugin.companions().startWalk(p, pal, "&d" + name + " &f이(가) 옆에서 따라와요 &7· 우클릭: 다시 타기"))
                p.sendActionBar(Text.c("&7펠이 보관함으로 돌아갔어요."));
        });
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        end(e.getPlayer().getUniqueId(), false);
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        end(e.getEntity().getUniqueId(), false);
    }

    @EventHandler
    public void onWorld(PlayerChangedWorldEvent e) {
        end(e.getPlayer().getUniqueId(), false);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDamage(EntityDamageEvent e) {
        if (isMount(e.getEntity())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onTouch(PlayerInteractEntityEvent e) {
        if (isMount(e.getRightClicked())) e.setCancelled(true);
    }
}
