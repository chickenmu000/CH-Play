package com.ch.play.station;

import com.ch.play.CHPlay;
import com.ch.play.pal.OwnedPal;
import com.ch.play.pal.WorkType;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Entity;
import org.bukkit.util.Vector;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 작업장에서 일하는 펠의 소리 · 동작
 *  - 가끔 작업장 쪽을 보고 콩 뛰어요 (AI 가 꺼져 있어서 순간이동으로 살짝 띄워요)
 *  - 작업 종류마다 다른 소리 · 입자 (벌목 = 나무 두드리는 소리, 채광 = 돌 깨는 소리 …)
 *  - 하나 다 만들면 "완성" 소리
 *  설정: station.work-effects (true/false) · station.work-sound-volume
 */
final class WorkFx {

    private static final double[] HOP = {0.12, 0.22, 0.28, 0.22, 0.12, 0};

    private final CHPlay plugin;
    private final java.util.Set<UUID> hopping = new java.util.HashSet<>();

    WorkFx(CHPlay plugin) {
        this.plugin = plugin;
    }

    private boolean on() { return plugin.getConfig().getBoolean("station.work-effects", true); }

    private float vol() { return (float) plugin.getConfig().getDouble("station.work-sound-volume", 0.3); }

    /** 1초마다, 일하는 중인 작업장에서 */
    void animate(Station st, StationType t, World w) {
        if (!on() || t == null) return;
        ThreadLocalRandom r = ThreadLocalRandom.current();
        Location center = new Location(w, st.x + 0.5, st.y + 0.5, st.z + 0.5);
        for (Station.Worker wk : st.workers) {
            Entity mob = st.mobs.get(wk.pal());
            if (mob == null || !mob.isValid()) continue;
            OwnedPal op = plugin.palStorage().find(wk.owner(), wk.pal());
            if (op != null && op.sleeping) continue;
            if (st.hunger(wk.pal()) <= 0) continue;
            if (r.nextDouble() > 0.4) continue; // 펠마다 가끔씩 (2~3초에 한 번 꼴)
            act(mob, center, t.work, r);
        }
    }

    /** 밥 먹으러 가는 중인 펠 */
    private final java.util.Set<UUID> walking = new java.util.HashSet<>();

    public boolean walking(Entity e) {
        return e != null && walking.contains(e.getUniqueId());
    }

    /** 걷는 속도 (초당 블록): 펠 속도 1~100 → walk-speed-min ~ walk-speed-max */
    public double walkSpeed(OwnedPal op) {
        var c = plugin.getConfig();
        double min = c.getDouble("station.walk-speed-min", 2.0);
        double max = c.getDouble("station.walk-speed-max", 8.0);
        int sp = op == null || op.speed <= 0 ? 30 : Math.min(100, op.speed);
        return min + (max - min) * sp / 100.0;
    }

    /** 음식통까지 걸어가서 먹고 제자리로 돌아와요 (보기용, 배고픔은 이미 찼어요) */
    public void goEat(Entity mob, Location box, org.bukkit.inventory.ItemStack food, double bps) {
        if (mob == null || !mob.isValid() || box == null) return;
        if (!plugin.getConfig().getBoolean("station.eat-walk", true)) return;
        if (box.getWorld() != mob.getWorld()) return;
        Location home = mob.getLocation();
        if (home.distanceSquared(box) > 48 * 48 || home.distanceSquared(box) < 2.5 * 2.5) {
            eatFx(home, food);
            return;
        }
        if (!walking.add(mob.getUniqueId())) return;
        double step = Math.max(0.05, bps / 20.0);
        Location target = box.clone();
        new org.bukkit.scheduler.BukkitRunnable() {
            int phase = 0, ticks = 0, wait = 0;
            @Override public void run() {
                ticks++;
                if (!mob.isValid() || ticks > 20 * 40) {
                    walking.remove(mob.getUniqueId());
                    if (mob.isValid()) mob.teleport(home);
                    cancel();
                    return;
                }
                if (phase == 1) { // 먹는 중
                    if (wait++ % 10 == 0) eatFx(mob.getLocation(), food);
                    if (wait >= 30) phase = 2;
                    return;
                }
                Location goal = phase == 0 ? target : home;
                Location at = mob.getLocation();
                Vector d = goal.toVector().subtract(at.toVector()).setY(0);
                double left = d.length();
                double stop = phase == 0 ? 1.3 : 0.15;
                if (left <= stop) {
                    if (phase == 0) {
                        Location face = at.clone();
                        Vector look = target.toVector().subtract(at.toVector()).setY(0);
                        if (look.lengthSquared() > 0.01) face.setDirection(look);
                        face.setPitch(0);
                        mob.teleport(face);
                        phase = 1;
                    } else {
                        Location back = home.clone();
                        mob.teleport(back);
                        walking.remove(mob.getUniqueId());
                        cancel();
                    }
                    return;
                }
                Vector mv = d.normalize().multiply(Math.min(step, left - stop + 0.01));
                Location next = at.clone().add(mv);
                // 땅 따라 걷기 (한 칸 오르내리기)
                org.bukkit.block.Block feet = next.getBlock();
                if (!feet.isPassable()) {
                    if (feet.getRelative(0, 1, 0).isPassable()) next.setY(feet.getY() + 1);
                    else { mob.teleport(home); walking.remove(mob.getUniqueId()); cancel(); return; }
                } else if (feet.getRelative(0, -1, 0).isPassable() && !feet.getRelative(0, -2, 0).isPassable()) {
                    next.setY(feet.getY() - 1);
                }
                next.setDirection(mv);
                next.setPitch(0);
                mob.teleport(next);
                if (ticks % 6 == 0) next.getWorld().playSound(next, Sound.BLOCK_GRASS_STEP, vol() * 0.6f, 1.2f);
            }
        }.runTaskTimer(plugin, 1L, 1L);
    }

    private void eatFx(Location at, org.bukkit.inventory.ItemStack food) {
        World w = at.getWorld();
        Location m = at.clone().add(0, 0.8, 0);
        w.playSound(m, Sound.ENTITY_GENERIC_EAT, vol(), 0.9f + ThreadLocalRandom.current().nextFloat() * 0.3f);
        if (food != null && !food.getType().isAir())
            w.spawnParticle(Particle.ITEM, m, 6, 0.2, 0.1, 0.2, 0.05, food);
    }

    private void act(Entity mob, Location center, WorkType work, ThreadLocalRandom r) {
        if (hopping.contains(mob.getUniqueId()) || walking.contains(mob.getUniqueId())) return;
        Location base = mob.getLocation();
        // 작업장 쪽 보기
        Vector dir = center.toVector().subtract(base.toVector()).setY(0);
        if (dir.lengthSquared() > 0.01) base.setDirection(dir);
        base.setPitch(0);
        mob.teleport(base);

        boolean hop = r.nextDouble() < 0.6;
        if (hop) hopAnim(mob, base);
        Location fx = base.clone().add(dir.lengthSquared() > 0.01 ? dir.normalize().multiply(0.6) : new Vector()).add(0, 0.6, 0);
        World w = base.getWorld();
        float v = vol();
        float pitch = 0.9f + r.nextFloat() * 0.3f;
        switch (work) {
            case LUMBER -> {
                w.playSound(fx, Sound.ITEM_AXE_STRIP, v, pitch);
                w.spawnParticle(Particle.BLOCK, fx, 8, 0.2, 0.2, 0.2, 0, block(Material.OAK_LOG));
            }
            case MINING -> {
                w.playSound(fx, Sound.BLOCK_STONE_HIT, v + 0.1f, pitch);
                w.spawnParticle(Particle.BLOCK, fx, 8, 0.2, 0.2, 0.2, 0, block(Material.STONE));
                if (r.nextDouble() < 0.3) w.spawnParticle(Particle.CRIT, fx, 4, 0.15, 0.15, 0.15, 0.1);
            }
            case GATHER -> {
                w.playSound(fx, Sound.BLOCK_SWEET_BERRY_BUSH_PICK_BERRIES, v, pitch);
                w.spawnParticle(Particle.HAPPY_VILLAGER, fx, 4, 0.25, 0.2, 0.25, 0);
            }
            case FARM -> {
                w.playSound(fx, r.nextBoolean() ? Sound.ITEM_HOE_TILL : Sound.ITEM_CROP_PLANT, v, pitch);
                w.spawnParticle(Particle.BLOCK, fx.clone().add(0, -0.5, 0), 8, 0.25, 0.05, 0.25, 0, block(Material.FARMLAND));
                w.spawnParticle(Particle.COMPOSTER, fx, 3, 0.25, 0.2, 0.25, 0);
            }
            case FISH -> {
                w.playSound(fx, Sound.ENTITY_FISHING_BOBBER_SPLASH, v * 0.8f, pitch);
                w.spawnParticle(Particle.SPLASH, fx, 10, 0.3, 0.1, 0.3, 0.05);
            }
            case CRAFT -> {
                Sound s = switch (r.nextInt(3)) {
                    case 0 -> Sound.BLOCK_ANVIL_USE;
                    case 1 -> Sound.BLOCK_SMITHING_TABLE_USE;
                    default -> Sound.UI_CARTOGRAPHY_TABLE_TAKE_RESULT;
                };
                w.playSound(fx, s, s == Sound.BLOCK_ANVIL_USE ? v * 0.5f : v, pitch);
                w.spawnParticle(Particle.CRIT, fx, 6, 0.2, 0.2, 0.2, 0.15);
            }
            case RANCH -> {
                w.playSound(fx, r.nextBoolean() ? Sound.ENTITY_SHEEP_SHEAR : Sound.BLOCK_GRASS_STEP, v, pitch);
                if (r.nextDouble() < 0.4) w.spawnParticle(Particle.HEART, base.clone().add(0, 1.2, 0), 1, 0.2, 0.1, 0.2, 0);
            }
        }
    }

    /** 콩 뛰기 (몇 틱에 걸쳐 살짝 올라갔다 내려와요) */
    private void hopAnim(Entity mob, Location base) {
        if (!hopping.add(mob.getUniqueId())) return; // 이미 뛰는 중
        double y0 = base.getY();
        for (int i = 0; i < HOP.length; i++) {
            double dy = HOP[i];
            boolean last = i == HOP.length - 1;
            plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
                if (last) hopping.remove(mob.getUniqueId());
                if (!mob.isValid()) return;
                Location l = mob.getLocation();
                l.setY(y0 + dy);
                mob.teleport(l);
            }, i + 1L);
        }
    }

    /** 하나 다 만들었을 때 */
    void done(Station st, StationType t, World w) {
        if (!on() || w == null || t == null) return;
        Location at = new Location(w, st.x + 0.5, st.y + 1.2, st.z + 0.5);
        float v = vol();
        w.playSound(at, t.work == WorkType.CRAFT ? Sound.BLOCK_SMITHING_TABLE_USE : Sound.ENTITY_ITEM_PICKUP, v, 1.2f);
        w.playSound(at, Sound.ENTITY_EXPERIENCE_ORB_PICKUP, v * 0.6f, 1.4f);
        w.spawnParticle(Particle.HAPPY_VILLAGER, at, 6, 0.3, 0.2, 0.3, 0);
        // 일한 펠 하나가 기뻐서 한 번 더 뛰어요
        for (Map.Entry<UUID, Entity> e : st.mobs.entrySet()) {
            if (e.getValue().isValid()) {
                hopAnim(e.getValue(), e.getValue().getLocation());
                break;
            }
        }
    }

    private static BlockData block(Material m) {
        return m.createBlockData();
    }
}
