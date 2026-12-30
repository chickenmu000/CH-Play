package com.ch.play.raid;

import com.ch.play.CHPlay;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.*;

import static com.ch.play.raid.EmberGimmicks.under;
import static com.ch.play.raid.RaidGimmicks.*;
import static com.ch.play.raid.WitherGimmicks.stun;

/**
 * 천공의 뇌신 제우스 기믹 (글자 힌트 없음)
 *  bolt    — 번개 사슬: 제우스에서 피뢰침까지 5칸 간격으로 이어 서기. 못 이으면 제우스와 이어진 사람이 맞아요
 *  stars   — 신탁의 별자리: 하늘 별자리에서 빠진 별 바로 아래에 서기
 *  thunder — 천둥 세기: 번개를 가장 많이 맞은 기둥 옆으로
 *  stairs  — 올림포스의 계단: 빛난 순서대로 발판 밟기 (4 → 6 → 8)
 */
final class ZeusGimmicks {

    private ZeusGimmicks() {}

    static void spark(Location a, Location b) {
        Vector d = b.toVector().subtract(a.toVector());
        double len = d.length();
        if (len < 0.1) return;
        d.normalize();
        for (double i = 0; i < len; i += 0.35)
            a.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, a.clone().add(d.clone().multiply(i)), 2, 0.05, 0.05, 0.05, 0);
    }

    // ================================================================ 번개 사슬

    static final class Bolt implements Gimmick {
        private final CHPlay plugin;
        private static final int ROUNDS = 3;
        private static final long CHARGE = 9000, AFTER = 1500;
        private static final double REACH = 5;
        private final WitherGimmicks.Blocks blocks = new WitherGimmicks.Blocks();
        private final Location c;
        private Location rod;
        private int round;
        private long roundAt;
        private boolean struck, anyDied;
        private final Random rnd = new Random();

        Bolt(CHPlay plugin, RaidService.Run r) {
            this.plugin = plugin;
            this.c = r.def.bossAt.clone();
            title(r, "&b번개 사슬", "");
            sound(r, Sound.ITEM_TRIDENT_THUNDER, 0.8f);
            next(r, System.currentTimeMillis());
        }

        private void next(RaidService.Run r, long now) {
            round++;
            roundAt = now;
            struck = false;
            blocks.restoreAll();
            double d = AbyssLogic.rodDistance(r.alive().size());
            double a = rnd.nextDouble() * Math.PI * 2;
            Location g = ground(c, Math.cos(a) * d, Math.sin(a) * d).getBlock().getLocation();
            blocks.set(g, Material.LIGHTNING_ROD);
            rod = g.add(0.5, 0.5, 0.5);
        }

        @Override
        public String label() {
            return "번개 사슬 " + round + "/" + ROUNDS + (struck ? "" : " · " + Math.max(0, (roundAt + CHARGE - System.currentTimeMillis()) / 1000 + 1) + "초");
        }

        @Override
        public boolean tick(RaidService.Run r, long now) {
            long t = now - roundAt;
            if (t < 0) return true;
            if (!struck && t < CHARGE) {
                Location top = c.clone().add(0, 4, 0);
                top.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, top, 6, 1, 1, 1, 0.1);
                rod.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, rod.clone().add(0, 0.6, 0), 3, 0.1, 0.3, 0.1, 0);
                if (t % 1000 < 260) sound(r, Sound.BLOCK_BEACON_AMBIENT, 1.5f);
                return true;
            }
            if (!struck) {
                struck = true;
                List<Player> a = r.alive();
                double[][] pts = new double[a.size()][];
                for (int i = 0; i < a.size(); i++) pts[i] = new double[]{a.get(i).getLocation().getX() - c.getX(), a.get(i).getLocation().getZ() - c.getZ()};
                boolean ok = AbyssLogic.chained(pts, rod.getX() - c.getX(), rod.getZ() - c.getZ(), REACH);
                boolean[] on = AbyssLogic.reached(pts, REACH);
                Location top = c.clone().add(0, 3, 0);
                for (int i = 0; i < a.size(); i++) if (on[i]) spark(top, a.get(i).getLocation().add(0, 1, 0));
                sound(r, Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 1f);
                if (ok) {
                    for (int i = 0; i < a.size(); i++)
                        if (on[i] && a.get(i).getLocation().distance(rod) <= REACH + 1) spark(a.get(i).getLocation().add(0, 1, 0), rod);
                    rod.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, rod, 60, 0.3, 1.5, 0.3, 0.2);
                } else {
                    anyDied = true;
                    boolean any = false;
                    for (int i = 0; i < a.size(); i++)
                        if (on[i]) {
                            any = true;
                            kill(plugin, a.get(i), "");
                        }
                    if (!any && !a.isEmpty()) kill(plugin, a.get(rnd.nextInt(a.size())), "");
                }
                return true;
            }
            if (t >= CHARGE + AFTER) {
                if (round >= ROUNDS || r.alive().isEmpty()) return false;
                next(r, now);
            }
            return true;
        }

        @Override
        public void end(RaidService.Run r, boolean cleanup) {
            blocks.restoreAll();
            if (cleanup) return;
            if (!anyDied) {
                title(r, "&a번개를 흘려보냈어요!", "&e제우스가 쓰러졌어요 · 지금 공격하세요!");
                stun(r, 6000);
            } else title(r, "&7번개가 그쳤어요", "");
        }
    }

    // ================================================================ 신탁의 별자리

    static final class Stars implements Gimmick {
        private final CHPlay plugin;
        private static final int ROUNDS = 3;
        private static final long LOOK = 10000, AFTER = 1500;
        private static final double HEIGHT = 9, SAFE = 1.5;
        private final List<BlockDisplay> sky = new ArrayList<>();
        private final List<double[]> missing = new ArrayList<>();
        private final Location c;
        private int round;
        private long roundAt;
        private boolean judged, anyDied;
        private final Random rnd = new Random();

        Stars(CHPlay plugin, RaidService.Run r) {
            this.plugin = plugin;
            this.c = r.def.bossAt.clone();
            title(r, "&b신탁의 별자리", "");
            sound(r, Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 1f);
            next(r, System.currentTimeMillis());
        }

        private void clear() {
            for (BlockDisplay b : sky) b.remove();
            sky.clear();
            missing.clear();
        }

        private void next(RaidService.Run r, long now) {
            round++;
            roundAt = now;
            judged = false;
            clear();
            AbyssLogic.Shape sh = AbyssLogic.shape(rnd);
            double ang = rnd.nextInt(4) * Math.PI / 2 + (rnd.nextBoolean() ? Math.PI / 8 : 0);
            double cos = Math.cos(ang), sin = Math.sin(ang);
            List<Integer> can = new ArrayList<>();
            for (int i : sh.canMiss()) can.add(i);
            Collections.shuffle(can, rnd);
            int m = Math.max(1, Math.min(can.size() - 1, r.alive().size()));
            Set<Integer> miss = new HashSet<>(can.subList(0, m));
            for (int i = 0; i < sh.stars().length; i++) {
                double x = sh.stars()[i][0] * cos - sh.stars()[i][1] * sin, z = sh.stars()[i][0] * sin + sh.stars()[i][1] * cos;
                if (miss.contains(i)) {
                    missing.add(new double[]{x, z});
                    continue;
                }
                Location l = c.clone().add(x, HEIGHT, z);
                sky.add(l.getWorld().spawn(l, BlockDisplay.class, e -> {
                    e.setBlock(Material.SEA_LANTERN.createBlockData());
                    e.setTransformation(new Transformation(new Vector3f(-0.3f, -0.3f, -0.3f), new AxisAngle4f(), new Vector3f(0.6f, 0.6f, 0.6f), new AxisAngle4f()));
                    e.setBrightness(new Display.Brightness(15, 15));
                    e.setGlowing(true);
                    e.setGlowColorOverride(Color.AQUA);
                    e.setPersistent(false);
                }));
            }
            sound(r, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1.2f);
        }

        @Override
        public String label() {
            return "신탁의 별자리 " + round + "/" + ROUNDS + (judged ? "" : " · " + Math.max(0, (roundAt + LOOK - System.currentTimeMillis()) / 1000 + 1) + "초");
        }

        @Override
        public boolean tick(RaidService.Run r, long now) {
            long t = now - roundAt;
            if (!judged && t >= LOOK) {
                judged = true;
                for (Player p : r.alive()) {
                    Location l = p.getLocation();
                    boolean safe = false;
                    for (double[] m : missing) {
                        double dx = l.getX() - (c.getX() + m[0]), dz = l.getZ() - (c.getZ() + m[1]);
                        if (dx * dx + dz * dz <= SAFE * SAFE) safe = true;
                    }
                    if (!safe) {
                        anyDied = true;
                        spark(l.clone().add(0, 8, 0), l);
                        kill(plugin, p, "");
                    }
                }
                for (double[] m : missing) {
                    Location l = c.clone().add(m[0], HEIGHT, m[1]);
                    l.getWorld().spawnParticle(Particle.END_ROD, l, 20, 0.2, 0.2, 0.2, 0.02);
                }
                sound(r, Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 1.2f);
            }
            if (judged && t >= LOOK + AFTER) {
                if (round >= ROUNDS || r.alive().isEmpty()) return false;
                next(r, now);
            }
            return true;
        }

        @Override
        public void end(RaidService.Run r, boolean cleanup) {
            clear();
            if (cleanup) return;
            if (!anyDied) {
                title(r, "&a신탁을 읽었어요!", "&e제우스가 쓰러졌어요 · 지금 공격하세요!");
                stun(r, 6000);
            } else title(r, "&7별이 졌어요", "");
        }
    }

    // ================================================================ 천둥 세기

    static final class Thunder implements Gimmick {
        private final CHPlay plugin;
        private static final int PILLARS = 5, ROUNDS = 3;
        private static final long[] GAP = {320, 260, 220};
        private static final long MOVE = 4000, AFTER = 1500;
        private final WitherGimmicks.Blocks blocks = new WitherGimmicks.Blocks();
        private final List<Location> top = new ArrayList<>();
        private List<Integer> seq;
        private int round, shown;
        private long roundAt;
        private boolean judged, anyDied;
        private final BukkitTask task;
        private RaidService.Run run;
        private final Random rnd = new Random();

        Thunder(CHPlay plugin, RaidService.Run r) {
            this.plugin = plugin;
            this.run = r;
            Location c = r.def.bossAt;
            double base = rnd.nextDouble() * Math.PI * 2;
            for (int i = 0; i < PILLARS; i++) {
                double a = base + Math.PI * 2 * i / PILLARS;
                Location g = ground(c, Math.cos(a) * 7, Math.sin(a) * 7).getBlock().getLocation();
                for (int h = 0; h < 3; h++) blocks.set(g.clone().add(0, h, 0), Material.POLISHED_DIORITE);
                blocks.set(g.clone().add(0, 3, 0), Material.LIGHTNING_ROD);
                top.add(g.clone().add(0.5, 4, 0.5));
            }
            title(r, "&b천둥", "");
            sound(r, Sound.ITEM_TRIDENT_THUNDER, 0.8f);
            next(System.currentTimeMillis() + 1500);
            task = Bukkit.getScheduler().runTaskTimer(plugin, this::strikes, 1L, 1L);
        }

        private void next(long at) {
            round++;
            roundAt = at;
            shown = 0;
            judged = false;
            seq = AbyssLogic.thunder(rnd, PILLARS, round - 1);
        }

        private long seqEnd() {
            return roundAt + GAP[round - 1] * seq.size();
        }

        /** 번개는 매 틱 정확한 시각에 하나씩 (한 틱에 두 번 겹쳐 보이지 않게) */
        private void strikes() {
            long now = System.currentTimeMillis();
            if (shown < seq.size() && now >= roundAt + GAP[round - 1] * shown) {
                Location t = top.get(seq.get(shown));
                spark(t.clone().add(0, 10, 0), t);
                t.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, t, 25, 0.2, 0.3, 0.2, 0.15);
                for (Player p : run.online()) p.playSound(t, Sound.ENTITY_LIGHTNING_BOLT_IMPACT, 0.2f, 1.2f);
                shown++;
            }
        }

        @Override
        public String label() {
            return "천둥 " + round + "/" + ROUNDS;
        }

        @Override
        public boolean tick(RaidService.Run r, long now) {
            run = r;
            if (!judged && shown >= seq.size() && now >= seqEnd() + MOVE) {
                judged = true;
                int best = AbyssLogic.most(seq, PILLARS);
                Location b = top.get(best);
                for (Player p : r.alive()) {
                    Location l = p.getLocation();
                    double dx = l.getX() - b.getX(), dz = l.getZ() - b.getZ();
                    if (dx * dx + dz * dz > 2.5 * 2.5) {
                        anyDied = true;
                        spark(l.clone().add(0, 8, 0), l);
                        kill(plugin, p, "");
                    }
                }
                sound(r, Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 1f);
            }
            if (judged && now >= seqEnd() + MOVE + AFTER) {
                if (round >= ROUNDS || r.alive().isEmpty()) return false;
                next(now + 500);
            }
            return true;
        }

        @Override
        public void end(RaidService.Run r, boolean cleanup) {
            task.cancel();
            blocks.restoreAll();
            if (cleanup) return;
            if (!anyDied) {
                title(r, "&a천둥을 셌어요!", "&e제우스가 쓰러졌어요 · 지금 공격하세요!");
                stun(r, 6000);
            } else title(r, "&7천둥이 멎었어요", "");
        }
    }

    // ================================================================ 올림포스의 계단

    static final class Stairs implements Gimmick {
        private final CHPlay plugin;
        private static final int[] LEN = {4, 6, 8};
        private static final long STEP = 800, LIT = 600, STEP_LIMIT = 10000;
        private final WitherGimmicks.Blocks blocks = new WitherGimmicks.Blocks();
        private final Map<Location, Integer> padOf = new HashMap<>();
        private final List<List<Location>> pads = new ArrayList<>();
        private final Map<UUID, Integer> prev = new HashMap<>();
        private int[] seq;
        private int round, cur, lit = -1;
        private long roundAt, execAt = -1, stepAt, litUntil;
        private boolean anyDied;
        private final Random rnd = new Random();

        Stairs(CHPlay plugin, RaidService.Run r) {
            this.plugin = plugin;
            Location c = r.def.bossAt;
            int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
            int[] d = dirs[rnd.nextInt(4)];
            int gx = c.getBlockX() + d[0] * 8, gz = c.getBlockZ() + d[1] * 8;
            int y = c.getBlockY() - 1;
            for (int i = 0; i < 9; i++) {
                int px = gx + (i % 3 - 1) * 4 - 1, pz = gz + (i / 3 - 1) * 4 - 1;
                List<Location> l = new ArrayList<>();
                for (int a = 0; a < 2; a++)
                    for (int b = 0; b < 2; b++) {
                        Location at = new Location(c.getWorld(), px + a, y, pz + b);
                        l.add(at);
                        padOf.put(at, i);
                    }
                pads.add(l);
                paint(i, Material.QUARTZ_BLOCK);
            }
            title(r, "&b올림포스의 계단", "");
            sound(r, Sound.BLOCK_BEACON_ACTIVATE, 1.2f);
            next(System.currentTimeMillis() + 1000);
        }

        private void paint(int i, Material m) {
            for (Location l : pads.get(i)) blocks.set(l, m);
        }

        private void next(long at) {
            round++;
            roundAt = at;
            execAt = -1;
            cur = 0;
            seq = AbyssLogic.stairs(rnd, LEN[round - 1]);
        }

        private int padUnder(Player p) {
            Integer k = padOf.get(under(p).getLocation());
            return k == null ? -1 : k;
        }

        private void flash(int i, long until) {
            if (lit >= 0 && lit != i) paint(lit, Material.QUARTZ_BLOCK);
            lit = i;
            litUntil = until;
            paint(i, Material.SEA_LANTERN);
        }

        @Override
        public String label() {
            if (execAt < 0) return "올림포스의 계단 " + round + "/3";
            return "올림포스의 계단 " + round + "/3 · " + cur + "/" + seq.length;
        }

        @Override
        public boolean tick(RaidService.Run r, long now) {
            if (lit >= 0 && now >= litUntil) {
                paint(lit, Material.QUARTZ_BLOCK);
                lit = -1;
            }
            if (now < roundAt) return true;
            if (execAt < 0) {
                int i = (int) ((now - roundAt) / STEP);
                if (i < seq.length && (now - roundAt) % STEP < 250 && lit != seq[i]) {
                    flash(seq[i], now + LIT);
                    sound(r, Sound.BLOCK_NOTE_BLOCK_CHIME, 0.7f + seq[i] * 0.1f);
                }
                if (now - roundAt >= STEP * seq.length + 600) {
                    execAt = now;
                    stepAt = now;
                    prev.clear();
                    for (Player p : r.alive()) prev.put(p.getUniqueId(), padUnder(p));
                    sound(r, Sound.BLOCK_BELL_USE, 1f);
                }
                return true;
            }
            for (Player p : r.alive()) {
                int k = padUnder(p);
                Integer pv = prev.put(p.getUniqueId(), k);
                if (k < 0 || (pv != null && pv == k) || cur >= seq.length) continue;
                if (k == seq[cur]) {
                    cur++;
                    stepAt = now;
                    flash(k, now + 300);
                    sound(r, Sound.BLOCK_NOTE_BLOCK_CHIME, 0.7f + k * 0.1f);
                } else {
                    anyDied = true;
                    kill(plugin, p, "");
                }
            }
            if (cur < seq.length && now - stepAt > STEP_LIMIT) {
                anyDied = true;
                List<Player> a = r.alive();
                if (!a.isEmpty()) kill(plugin, a.get(rnd.nextInt(a.size())), "");
                cur++;
                stepAt = now;
            }
            if (cur >= seq.length) {
                if (round >= LEN.length || r.alive().isEmpty()) return false;
                next(now + 1500);
            }
            return true;
        }

        @Override
        public void end(RaidService.Run r, boolean cleanup) {
            blocks.restoreAll();
            if (cleanup) return;
            if (!anyDied) {
                title(r, "&a올림포스에 올랐어요!", "&e제우스가 쓰러졌어요 · 지금 공격하세요!");
                stun(r, 7000);
            } else title(r, "&7계단이 사라졌어요", "");
        }
    }
}
