package com.ch.play.raid;

import com.ch.play.CHPlay;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.entity.*;
import org.bukkit.inventory.ItemStack;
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
 * 사막의 심판자 아누비스 기믹 (글자 힌트 없음)
 *  hourglass — 모래시계 저글링: 치면 뒤집혀요 (남은 = 전체 − 남은). 하나라도 비면 랜덤 한 명 즉사. 25초
 *  glyphs    — 상형문자 짝맞추기: 타일을 2장씩 뒤집어 같은 그림 맞추기. 틀리면 체력만 조금 (죽지는 않아요)
 *  sphinx    — 스핑크스 수열: 금 머리 기둥부터 높이 규칙을 보고 다음 높이의 기둥 치기 (틀리면 즉사)
 *  mummies   — 미라 행렬: 미라가 오가는 줄 5개를 건너 반대편까지 (닿으면 즉사)
 */
final class AnubisGimmicks {

    private AnubisGimmicks() {}

    /** 죽지 않게 체력만 깎기 */
    static void soft(Player p, double ratio) {
        double h = Math.max(1, p.getHealth() - maxHp(p) * ratio);
        p.setHealth(Math.min(h, maxHp(p)));
        p.playHurtAnimation(0);
    }

    static Transformation box(float x0, float y0, float sx, float sy) {
        return new Transformation(new Vector3f(x0, y0, x0), new AxisAngle4f(), new Vector3f(sx, sy, sx), new AxisAngle4f());
    }

    // ================================================================ 모래시계 저글링

    static final class Hourglass implements Gimmick {
        private final CHPlay plugin;
        private final long start;
        private static final long LAST = 25000;
        private final List<AnubisLogic.Glass> glass;
        private final List<Location> at = new ArrayList<>();
        private final List<BlockDisplay> top = new ArrayList<>(), bottom = new ArrayList<>(), shell = new ArrayList<>();
        private final List<Interaction> hits = new ArrayList<>();
        private final long[] flipAt = new long[4];
        private long last;
        private boolean anyEmpty;
        private final Random rnd = new Random();

        Hourglass(CHPlay plugin, RaidService.Run r) {
            this.plugin = plugin;
            this.start = System.currentTimeMillis();
            this.last = start;
            int n = Math.max(1, r.alive().size());
            glass = AnubisLogic.glasses(rnd, n);
            double rad = AnubisLogic.glassRadius(n);
            Location c = r.def.bossAt;
            double base = rnd.nextDouble() * Math.PI * 2;
            for (int i = 0; i < 4; i++) {
                double a = base + Math.PI / 2 * i;
                Location l = ground(c, Math.cos(a) * rad, Math.sin(a) * rad).getBlock().getLocation().add(0.5, 0, 0.5);
                at.add(l);
                World w = l.getWorld();
                shell.add(w.spawn(l, BlockDisplay.class, e -> {
                    e.setBlock(Material.GLASS.createBlockData());
                    e.setTransformation(box(-0.5f, 0, 1f, 2.3f));
                    e.setPersistent(false);
                }));
                top.add(w.spawn(l, BlockDisplay.class, e -> {
                    e.setBlock(Material.SAND.createBlockData());
                    e.setPersistent(false);
                    e.setInterpolationDuration(5);
                }));
                bottom.add(w.spawn(l, BlockDisplay.class, e -> {
                    e.setBlock(Material.SAND.createBlockData());
                    e.setPersistent(false);
                    e.setInterpolationDuration(5);
                }));
                hits.add(w.spawn(l, Interaction.class, e -> {
                    e.setInteractionWidth(1.3f);
                    e.setInteractionHeight(2.4f);
                    e.setPersistent(false);
                    e.setResponsive(true);
                }));
                draw(i);
            }
            title(r, "&e모래시계", "");
            sound(r, Sound.BLOCK_SAND_PLACE, 0.6f);
        }

        private void draw(int i) {
            AnubisLogic.Glass g = glass.get(i);
            float f = (float) Math.max(0, Math.min(1, g.left / (double) g.total));
            BlockDisplay t = top.get(i), b = bottom.get(i);
            t.setInterpolationDelay(0);
            t.setTransformation(box(-0.4f, 1.2f, 0.8f, Math.max(0.01f, 0.95f * f)));
            b.setInterpolationDelay(0);
            b.setTransformation(box(-0.4f, 0.08f, 0.8f, Math.max(0.01f, 0.95f * (1 - f))));
        }

        @Override
        public String label() {
            return "모래시계 · " + Math.max(0, (LAST - (System.currentTimeMillis() - start)) / 1000 + 1) + "초";
        }

        @Override
        public boolean onPreAttack(RaidService.Run r, Player p, Entity target) {
            if (!(target instanceof Interaction it)) return false;
            int i = hits.indexOf(it);
            if (i < 0) return false;
            long now = System.currentTimeMillis();
            if (now - flipAt[i] < 500) return true;
            flipAt[i] = now;
            glass.get(i).flip();
            draw(i);
            Location l = at.get(i);
            l.getWorld().playSound(l, Sound.BLOCK_SAND_BREAK, 0.2f, 0.8f);
            l.getWorld().spawnParticle(Particle.BLOCK, l.clone().add(0, 1.2, 0), 15, 0.3, 0.5, 0.3, 0, Material.SAND.createBlockData());
            return true;
        }

        @Override
        public boolean tick(RaidService.Run r, long now) {
            long dt = Math.max(0, now - last);
            last = now;
            for (int i = 0; i < 4; i++) {
                AnubisLogic.Glass g = glass.get(i);
                if (g.run(dt)) {
                    anyEmpty = true;
                    List<Player> a = r.alive();
                    if (!a.isEmpty()) kill(plugin, a.get(rnd.nextInt(a.size())), "");
                    g.left = g.total;
                    Location l = at.get(i);
                    l.getWorld().playSound(l, Sound.ENTITY_HUSK_DEATH, 0.2f, 0.6f);
                }
                draw(i);
                if (g.left > 0) {
                    Location l = at.get(i).clone().add(0, 1.15, 0);
                    l.getWorld().spawnParticle(Particle.FALLING_DUST, l, 1, 0.02, 0, 0.02, 0, Material.SAND.createBlockData());
                }
            }
            return now - start < LAST;
        }

        @Override
        public void end(RaidService.Run r, boolean cleanup) {
            for (BlockDisplay b : top) b.remove();
            for (BlockDisplay b : bottom) b.remove();
            for (BlockDisplay b : shell) b.remove();
            for (Interaction i : hits) i.remove();
            if (cleanup) return;
            if (!anyEmpty) {
                title(r, "&a시간을 지켰어요!", "&e아누비스가 쓰러졌어요 · 지금 공격하세요!");
                stun(r, 6000);
            } else title(r, "&7모래가 멈췄어요", "");
        }
    }

    // ================================================================ 상형문자 짝맞추기

    static final class Glyphs implements Gimmick {
        private final CHPlay plugin;
        private final long start;
        private static final long LAST = 75000, HIDE = 1200;
        private static final int COLS = 4, ROWS = 3, T = 2, GAP = 1;
        private static final Material[] ITEMS = {Material.GOLD_INGOT, Material.EMERALD, Material.BONE, Material.FEATHER, Material.ENDER_EYE, Material.CLOCK};
        private final WitherGimmicks.Blocks blocks = new WitherGimmicks.Blocks();
        private final int[] deck;
        private final boolean[] matched = new boolean[COLS * ROWS];
        private final ItemDisplay[] shown = new ItemDisplay[COLS * ROWS];
        private final Map<Location, Integer> tileOf = new HashMap<>();
        private final int ox, oz, y;
        private final World w;
        private int first = -1, second = -1, done;
        private long hideAt = -1;
        private boolean ok;
        private final Random rnd = new Random();

        Glyphs(CHPlay plugin, RaidService.Run r) {
            this.plugin = plugin;
            this.start = System.currentTimeMillis();
            Location c = r.def.bossAt;
            w = c.getWorld();
            int wide = COLS * (T + GAP) - GAP, deep = ROWS * (T + GAP) - GAP;
            ox = c.getBlockX() - wide / 2;
            oz = c.getBlockZ() - deep / 2;
            y = c.getBlockY() - 1;
            deck = AnubisLogic.deck(rnd);
            for (int i = 0; i < COLS * ROWS; i++) paint(i, Material.SMOOTH_SANDSTONE);
            title(r, "&e상형문자", "");
            sound(r, Sound.BLOCK_SANDSTONE_PLACE, 0.6f);
        }

        private void paint(int i, Material m) {
            int cx = i % COLS, cz = i / COLS;
            for (int a = 0; a < T; a++)
                for (int b = 0; b < T; b++) {
                    Location l = new Location(w, ox + cx * (T + GAP) + a, y, oz + cz * (T + GAP) + b);
                    blocks.set(l, m);
                    tileOf.put(l, i);
                }
        }

        private Location center(int i) {
            int cx = i % COLS, cz = i / COLS;
            return new Location(w, ox + cx * (T + GAP) + T / 2.0, y + 1.6, oz + cz * (T + GAP) + T / 2.0);
        }

        private void reveal(int i) {
            paint(i, Material.CHISELED_SANDSTONE);
            Material m = ITEMS[deck[i]];
            shown[i] = w.spawn(center(i), ItemDisplay.class, e -> {
                e.setItemStack(new ItemStack(m));
                e.setBillboard(Display.Billboard.CENTER);
                e.setPersistent(false);
                e.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(), new Vector3f(1.2f, 1.2f, 1.2f), new AxisAngle4f()));
            });
            w.playSound(center(i), Sound.BLOCK_SAND_BREAK, 0.2f, 1.2f);
        }

        private void cover(int i) {
            if (shown[i] != null) shown[i].remove();
            shown[i] = null;
            paint(i, Material.SMOOTH_SANDSTONE);
        }

        @Override
        public String label() {
            return "상형문자 · " + Math.max(0, (LAST - (System.currentTimeMillis() - start)) / 1000 + 1) + "초";
        }

        @Override
        public boolean onClickBlock(RaidService.Run r, Player p, Block b) {
            Integer i = tileOf.get(b.getLocation());
            if (i == null) return false;
            if (ok || hideAt > 0 || matched[i] || i == first) return true;
            reveal(i);
            if (first < 0) {
                first = i;
                return true;
            }
            second = i;
            if (deck[first] == deck[second]) {
                matched[first] = matched[second] = true;
                done += 2;
                w.playSound(center(i), Sound.ENTITY_PLAYER_LEVELUP, 0.2f, 1.4f);
                first = second = -1;
                if (done >= deck.length) ok = true;
            } else {
                hideAt = System.currentTimeMillis() + HIDE;
                soft(p, 0.1);
            }
            return true;
        }

        @Override
        public boolean tick(RaidService.Run r, long now) {
            if (hideAt > 0 && now >= hideAt) {
                cover(first);
                cover(second);
                first = second = -1;
                hideAt = -1;
            }
            if (ok) return false;
            if (now - start >= LAST) {
                List<Player> a = r.alive();
                if (!a.isEmpty()) kill(plugin, a.get(rnd.nextInt(a.size())), "");
                return false;
            }
            return true;
        }

        @Override
        public void end(RaidService.Run r, boolean cleanup) {
            for (ItemDisplay d : shown) if (d != null) d.remove();
            blocks.restoreAll();
            if (cleanup) return;
            if (ok) {
                title(r, "&a모두 맞췄어요!", "&e아누비스가 쓰러졌어요 · 지금 공격하세요!");
                stun(r, 6000);
            } else title(r, "&7문자가 지워졌어요", "");
        }
    }

    // ================================================================ 스핑크스 수열

    static final class Sphinx implements Gimmick {
        private final CHPlay plugin;
        private static final int ROUNDS = 3;
        private static final long LIMIT = 20000;
        private final WitherGimmicks.Blocks blocks = new WitherGimmicks.Blocks();
        private final Map<Location, Integer> optionOf = new HashMap<>();
        private AnubisLogic.Riddle q;
        private int round;
        private long roundAt;
        private boolean solved, failed;
        private final Random rnd = new Random();
        private final Location c;

        Sphinx(CHPlay plugin, RaidService.Run r) {
            this.plugin = plugin;
            this.c = r.def.bossAt.clone();
            title(r, "&e스핑크스", "");
            sound(r, Sound.ENTITY_ELDER_GUARDIAN_AMBIENT, 0.8f);
            next(r, System.currentTimeMillis());
        }

        private void column(Location base, int h, Material m, Material topBlock) {
            for (int i = 0; i < h; i++) blocks.set(base.clone().add(0, i, 0), i == h - 1 && topBlock != null ? topBlock : m);
        }

        private void next(RaidService.Run r, long now) {
            round++;
            roundAt = now;
            solved = false;
            blocks.restoreAll();
            optionOf.clear();
            q = AnubisLogic.riddle(rnd, round);
            int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
            int[] d = dirs[rnd.nextInt(4)];
            int px = -d[1], pz = d[0];
            int len = q.shown().length + 1;
            // 수열: 금 머리 기둥부터 차례로, 마지막 자리는 빈 받침
            for (int k = 0; k < len; k++) {
                int off = k * 2 - (len - 1);
                Location base = ground(c, d[0] * -7 + px * off, d[1] * -7 + pz * off).getBlock().getLocation();
                if (k < q.shown().length) column(base, q.shown()[k], Material.SANDSTONE, k == 0 ? Material.GOLD_BLOCK : null);
                else blocks.set(base.clone().subtract(0, 1, 0), Material.CHISELED_SANDSTONE);
            }
            // 보기 4개
            for (int k = 0; k < 4; k++) {
                int off = k * 3 - 4;
                Location base = ground(c, d[0] * 7 + px * off, d[1] * 7 + pz * off).getBlock().getLocation();
                int h = q.options()[k];
                for (int i = 0; i < h; i++) {
                    Location l = base.clone().add(0, i, 0);
                    blocks.set(l, Material.SMOOTH_SANDSTONE);
                    optionOf.put(l, k);
                }
            }
            sound(r, Sound.BLOCK_STONE_PLACE, 0.6f);
        }

        @Override
        public String label() {
            return "스핑크스 " + round + "/" + ROUNDS + " · " + Math.max(0, (roundAt + LIMIT - System.currentTimeMillis()) / 1000 + 1) + "초";
        }

        @Override
        public boolean onClickBlock(RaidService.Run r, Player p, Block b) {
            Integer k = optionOf.get(b.getLocation());
            if (k == null) return false;
            if (solved) return true;
            if (q.options()[k] == q.answer()) {
                solved = true;
                b.getWorld().playSound(b.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.2f, 1.2f);
                b.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, b.getLocation().add(0.5, 1, 0.5), 20, 0.4, 1, 0.4, 0);
            } else {
                kill(plugin, p, "");
            }
            return true;
        }

        @Override
        public boolean tick(RaidService.Run r, long now) {
            if (now < roundAt) return true;
            if (solved || now - roundAt >= LIMIT) {
                if (!solved) {
                    failed = true;
                    List<Player> a = r.alive();
                    if (!a.isEmpty()) kill(plugin, a.get(rnd.nextInt(a.size())), "");
                }
                if (round >= ROUNDS || r.alive().isEmpty()) return false;
                next(r, now + 1000);
            }
            return true;
        }

        @Override
        public void end(RaidService.Run r, boolean cleanup) {
            blocks.restoreAll();
            if (cleanup) return;
            if (!failed) {
                title(r, "&a수수께끼를 풀었어요!", "&e아누비스가 쓰러졌어요 · 지금 공격하세요!");
                stun(r, 6000);
            } else title(r, "&7스핑크스가 잠들었어요", "");
        }
    }

    // ================================================================ 미라 행렬

    static final class Mummies implements Gimmick {
        private final CHPlay plugin;
        private final long start;
        private static final long LAST = 40000;
        private static final int SIDE = 11;
        /** 줄 시작 (along) · 줄은 2칸, 사이 쉼터 1칸 */
        private static final int[] LANE = {-7, -4, -1, 2, 5};
        private final WitherGimmicks.Blocks blocks = new WitherGimmicks.Blocks();
        private final List<AnubisLogic.Lane> lanes;
        private final List<List<Husk>> mob = new ArrayList<>();
        private final int dx, dz, cx, cz, y;
        private final World w;
        private final BukkitTask task;
        private boolean anyDied;
        private RaidService.Run run;
        private final Random rnd = new Random();

        Mummies(CHPlay plugin, RaidService.Run r) {
            this.plugin = plugin;
            this.start = System.currentTimeMillis();
            this.run = r;
            Location c = r.def.bossAt;
            w = c.getWorld();
            cx = c.getBlockX();
            cz = c.getBlockZ();
            y = c.getBlockY() - 1;
            int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
            int[] d = dirs[rnd.nextInt(4)];
            dx = d[0];
            dz = d[1];
            lanes = AnubisLogic.lanes(rnd, LANE.length);
            for (int a = -9; a <= 9; a++)
                for (int s = -SIDE - 1; s <= SIDE + 1; s++) {
                    Material m;
                    if (Math.abs(s) == SIDE + 1) m = Material.RED_SANDSTONE;
                    else if (a <= -8 || a >= 8) m = Material.CHISELED_SANDSTONE;
                    else m = laneOf(a) >= 0 ? Material.SANDSTONE : Material.CUT_SANDSTONE;
                    blocks.set(blockAt(a, s), m);
                }
            for (int k = 0; k < lanes.size(); k++) {
                List<Husk> l = new ArrayList<>();
                for (int i = 0; i < lanes.get(k).start().length; i++) {
                    Location at = world(LANE[k] + 1.0, lanes.get(k).at(i, 0));
                    l.add(w.spawn(at, Husk.class, h -> {
                        h.setAI(false);
                        h.setInvulnerable(true);
                        h.setSilent(true);
                        h.setPersistent(false);
                        h.setRemoveWhenFarAway(false);
                        h.addScoreboardTag("ch_gimmick");
                        if (h.getEquipment() != null) h.getEquipment().clear();
                    }));
                }
                mob.add(l);
            }
            List<Player> a = r.alive();
            for (int i = 0; i < a.size(); i++) {
                Location to = world(-8.5, (i - (a.size() - 1) / 2.0) * 2);
                to.setDirection(new Vector(dx, 0, dz));
                a.get(i).teleport(to);
            }
            title(r, "&e미라 행렬", "");
            sound(r, Sound.ENTITY_HUSK_AMBIENT, 0.6f);
            task = Bukkit.getScheduler().runTaskTimer(plugin, this::move, 1L, 1L);
        }

        /** along a 가 몇 번째 줄인지 (-1 은 쉼터) */
        private static int laneOf(int a) {
            for (int k = 0; k < LANE.length; k++) if (a == LANE[k] || a == LANE[k] + 1) return k;
            return -1;
        }

        private Location blockAt(int a, int s) {
            return new Location(w, cx + dx * a - dz * s, y, cz + dz * a + dx * s);
        }

        /** along · side (실수) → 월드 위치 (블록 가운데 기준) */
        private Location world(double a, double s) {
            return new Location(w, cx + 0.5 + dx * a - dz * s, y + 1, cz + 0.5 + dz * a + dx * s);
        }

        /** 사람 위치 → {along, side} */
        private double[] local(Location l) {
            double rx = l.getX() - (cx + 0.5), rz = l.getZ() - (cz + 0.5);
            return new double[]{rx * dx + rz * dz, -rx * dz + rz * dx};
        }

        private void move() {
            double sec = (System.currentTimeMillis() - start) / 1000.0;
            for (int k = 0; k < mob.size(); k++)
                for (int i = 0; i < mob.get(k).size(); i++) {
                    Husk h = mob.get(k).get(i);
                    if (!h.isValid()) continue;
                    Location to = world(LANE[k] + 0.5, lanes.get(k).at(i, sec));
                    to.setDirection(new Vector(-dz, 0, dx).multiply(Math.signum(lanes.get(k).speed())));
                    h.teleport(to);
                }
            for (Player p : run.alive()) {
                double[] lc = local(p.getLocation());
                if (Math.abs(lc[1]) > SIDE + 0.5 && lc[0] > -8 && lc[0] < 8) {
                    anyDied = true;
                    kill(plugin, p, "");
                    continue;
                }
                int k = laneOf((int) Math.floor(lc[0] + 0.5));
                if (k >= 0 && AnubisLogic.hit(lanes.get(k), lc[1], sec)) {
                    anyDied = true;
                    kill(plugin, p, "");
                }
            }
        }

        @Override
        public String label() {
            return "미라 행렬 · " + Math.max(0, (LAST - (System.currentTimeMillis() - start)) / 1000 + 1) + "초";
        }

        @Override
        public boolean tick(RaidService.Run r, long now) {
            run = r;
            if (now - start < LAST) return true;
            for (Player p : r.alive()) {
                double[] lc = local(p.getLocation());
                if (lc[0] < 7.5) {
                    anyDied = true;
                    kill(plugin, p, "");
                }
            }
            return false;
        }

        @Override
        public void end(RaidService.Run r, boolean cleanup) {
            task.cancel();
            for (List<Husk> l : mob) for (Husk h : l) h.remove();
            blocks.restoreAll();
            if (cleanup) return;
            if (!anyDied) {
                title(r, "&a모두 건넜어요!", "&e아누비스가 쓰러졌어요 · 지금 공격하세요!");
                stun(r, 6000);
            } else title(r, "&7미라가 멈췄어요", "");
        }
    }
}
