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

    /** 밥 먹으러 가는 중 / 음식통 앞에서 기다리는 중인 펠 */
    private final Map<UUID, Trip> trips = new java.util.HashMap<>();

    private static final class Trip {
        Location home, box;
        java.util.List<org.bukkit.inventory.ItemStack> food = new java.util.ArrayList<>();
        boolean waiting, sleep;
        int phase, ticks, wait;
        double step;
    }

    public boolean walking(Entity e) {
        return e != null && trips.containsKey(e.getUniqueId());
    }

    /** 배고파서 음식통 앞에서 밥을 기다리는 중 */
    public boolean waiting(Entity e) {
        Trip t = e == null ? null : trips.get(e.getUniqueId());
        return t != null && t.waiting && !t.sleep;
    }

    /** 침대에서 자는 중 (또는 침대로 가는 중) */
    public boolean inBed(Entity e) {
        Trip t = e == null ? null : trips.get(e.getUniqueId());
        return t != null && t.sleep && t.phase < 2;
    }

    /** 침대로 가서 아침까지 자요 */
    public void goSleep(Entity mob, Location bed, double bps) {
        if (mob == null || bed == null) return;
        if (trips.containsKey(mob.getUniqueId())) return;
        start(mob, bed, java.util.List.of(), bps, true);
        Trip t = trips.get(mob.getUniqueId());
        if (t != null) t.sleep = true;
        else if (mob.getWorld() == bed.getWorld()) {
            // 걸어가지 않으면 바로 침대로
            Trip n = new Trip();
            n.home = mob.getLocation();
            n.box = bed.clone();
            n.sleep = n.waiting = true;
            n.phase = 1;
            trips.put(mob.getUniqueId(), n);
            mob.teleport(bed);
            sleepTask(mob, n);
        }
    }

    /** 아침: 일어나서 작업장으로 돌아가요 */
    public void wake(Entity mob) {
        Trip t = mob == null ? null : trips.get(mob.getUniqueId());
        if (t == null || !t.sleep) return;
        t.waiting = false;
        t.phase = 2;
    }

    private void sleepTask(Entity mob, Trip t) {
        new org.bukkit.scheduler.BukkitRunnable() {
            @Override public void run() {
                if (!mob.isValid() || trips.get(mob.getUniqueId()) != t) { if (!mob.isValid()) trips.remove(mob.getUniqueId(), t); cancel(); return; }
                if (t.phase == 2) { end(mob, t); cancel(); return; }
                t.wait++;
                if (t.wait % 40 == 0) mob.getWorld().spawnParticle(Particle.CLOUD, mob.getLocation().add(0, 1.0, 0), 1, 0.1, 0.05, 0.1, 0);
            }
        }.runTaskTimer(plugin, 1L, 1L);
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
    public void goEat(Entity mob, Location box, java.util.List<org.bukkit.inventory.ItemStack> food, double bps) {
        start(mob, box, food, bps, false);
    }

    /** 음식통 앞에 가서 밥이 들어올 때까지 기다려요 */
    public void goWait(Entity mob, Location box, double bps) {
        start(mob, box, java.util.List.of(), bps, true);
    }

    /** 기다리던 펠이 밥을 먹었어요 → 먹고 돌아가요 */
    public void fed(Entity mob, java.util.List<org.bukkit.inventory.ItemStack> food) {
        Trip t = mob == null ? null : trips.get(mob.getUniqueId());
        if (t == null) return;
        t.food = new java.util.ArrayList<>(food);
        t.waiting = false;
        t.wait = 0;
    }

    private void start(Entity mob, Location box, java.util.List<org.bukkit.inventory.ItemStack> food, double bps, boolean waiting) {
        if (mob == null || !mob.isValid() || box == null) return;
        if (trips.containsKey(mob.getUniqueId())) return;
        boolean walk = plugin.getConfig().getBoolean("station.eat-walk", true) && box.getWorld() == mob.getWorld();
        Location home = mob.getLocation();
        double d2 = walk ? home.distanceSquared(box) : Double.MAX_VALUE;
        if (!walk || d2 > 48 * 48 || d2 < 2.5 * 2.5) {
            // 제자리에서 먹어요 (기다리기는 안 해요)
            for (int i = 0; i < Math.min(3, food.size()); i++) eatFx(home, food.get(i));
            return;
        }
        Trip t = new Trip();
        t.home = home;
        t.box = box.clone();
        t.food = new java.util.ArrayList<>(food);
        t.waiting = waiting;
        t.step = Math.max(0.05, bps / 20.0);
        trips.put(mob.getUniqueId(), t);
        new org.bukkit.scheduler.BukkitRunnable() {
            @Override public void run() {
                t.ticks++;
                if (!mob.isValid() || (!t.waiting && !t.sleep && t.ticks > 20 * 90)) {
                    end(mob, t);
                    cancel();
                    return;
                }
                if (t.phase == 1) { // 먹는 중 · 기다리는 중 · 자는 중
                    if (t.sleep && t.waiting) {
                        if (t.wait++ % 40 == 0) mob.getWorld().spawnParticle(Particle.CLOUD, mob.getLocation().add(0, 1.0, 0), 1, 0.1, 0.05, 0.1, 0);
                        return;
                    }
                    if (t.waiting) {
                        if (t.wait++ % 40 == 0) mob.getWorld().spawnParticle(Particle.ANGRY_VILLAGER, mob.getLocation().add(0, 1.2, 0), 1, 0.1, 0.1, 0.1, 0);
                        return;
                    }
                    int bites = Math.max(1, Math.min(6, t.food.size()));
                    if (t.wait % 10 == 0) {
                        int i = t.wait / 10;
                        eatFx(mob.getLocation(), t.food.isEmpty() ? null : t.food.get(Math.min(i, t.food.size() - 1)));
                    }
                    if (++t.wait >= bites * 15) t.phase = 2;
                    return;
                }
                Location goal = t.phase == 0 ? t.box : t.home;
                Location at = mob.getLocation();
                Vector d = goal.toVector().subtract(at.toVector()).setY(0);
                double left = d.length();
                double stop = t.phase == 0 ? (t.sleep ? 0.3 : 1.3) : 0.15;
                if (left <= stop) {
                    if (t.phase == 0 && t.sleep) {
                        mob.teleport(t.box); // 침대에 눕기
                        t.phase = 1;
                    } else if (t.phase == 0) {
                        Location face = at.clone();
                        Vector look = t.box.toVector().subtract(at.toVector()).setY(0);
                        if (look.lengthSquared() > 0.01) face.setDirection(look);
                        face.setPitch(0);
                        mob.teleport(face);
                        t.phase = 1;
                    } else {
                        end(mob, t);
                        cancel();
                    }
                    return;
                }
                Vector mv = d.normalize().multiply(Math.min(t.step, left - stop + 0.01));
                Location next = at.clone().add(mv);
                // 땅 따라 걷기 (한 칸 오르내리기)
                org.bukkit.block.Block feet = next.getBlock();
                if (!feet.isPassable()) {
                    if (feet.getRelative(0, 1, 0).isPassable()) next.setY(feet.getY() + 1);
                    else {
                        // 막혔어요: 기다리는 중이면 그 자리에서 기다리고, 아니면 돌아가요
                        if (t.phase == 0) t.phase = 1;
                        else { end(mob, t); cancel(); }
                        return;
                    }
                } else if (feet.getRelative(0, -1, 0).isPassable() && !feet.getRelative(0, -2, 0).isPassable()) {
                    next.setY(feet.getY() - 1);
                }
                next.setDirection(mv);
                next.setPitch(0);
                mob.teleport(next);
                if (t.ticks % 6 == 0) next.getWorld().playSound(next, Sound.BLOCK_GRASS_STEP, vol() * 0.6f, 1.2f);
            }
        }.runTaskTimer(plugin, 1L, 1L);
    }

    private void end(Entity mob, Trip t) {
        trips.remove(mob.getUniqueId());
        if (mob.isValid()) mob.teleport(t.home);
    }

    private void eatFx(Location at, org.bukkit.inventory.ItemStack food) {
        World w = at.getWorld();
        Location m = at.clone().add(0, 0.8, 0);
        w.playSound(m, Sound.ENTITY_GENERIC_EAT, vol(), 0.9f + ThreadLocalRandom.current().nextFloat() * 0.3f);
        if (food != null && !food.getType().isAir())
            w.spawnParticle(Particle.ITEM, m, 6, 0.2, 0.1, 0.2, 0.05, food);
    }

    private void act(Entity mob, Location center, WorkType work, ThreadLocalRandom r) {
        if (hopping.contains(mob.getUniqueId()) || trips.containsKey(mob.getUniqueId())) return;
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
                // 첨벙 소리는 커서 작게, 세 번에 한 번만
                if (r.nextInt(3) == 0) w.playSound(fx, Sound.ENTITY_FISHING_BOBBER_SPLASH, v * 0.25f, pitch);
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
