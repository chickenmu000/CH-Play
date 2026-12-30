package com.ch.play.raid;

import com.ch.play.CHPlay;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.*;

import static com.ch.play.raid.AnubisGimmicks.soft;
import static com.ch.play.raid.EmberGimmicks.under;
import static com.ch.play.raid.RaidGimmicks.*;
import static com.ch.play.raid.WitherGimmicks.stun;

/**
 * 피의 분노 전쟁군주 크라간 기믹 (글자 힌트 없음)
 *  warmap   — 전쟁 지도: 탁자 모형의 붉은 칸이 투석 떨어질 칸. 금 기둥으로 방향을 맞춰 실제 경기장에서 피하기
 *  arrows   — 화살비 엄폐: 깃발 든 궁수 쪽을 기둥으로 가리기
 *  anger    — 분노 조절: 때린 만큼 몸빛이 노랑 → 주황 → 빨강 → 하양. 빨강에서 멈추기 (하양까지 때린 사람 즉사)
 *  offering — 피의 제물: 제단 위에 서 있으면 체력이 빠지며 붉은 돌이 쌓여요. 금 기둥 높이와 똑같이 맞추기
 */
final class KraganGimmicks {

    private KraganGimmicks() {}

    // ================================================================ 전쟁 지도

    static final class WarMap implements Gimmick {
        private final CHPlay plugin;
        private static final int SIZE = 6, T = 3, ROUNDS = 3;
        private static final long[] WAIT = {8000, 7000, 6000};
        private static final double SCALE = 1.0 / 6;
        private final WitherGimmicks.Blocks blocks = new WitherGimmicks.Blocks();
        private final List<BlockDisplay> mini = new ArrayList<>();
        private final int ox, oz, y;
        private final double gx, gz;
        private final World w;
        private final Location table;
        private final double[] marker;
        private Set<Integer> hit;
        private int round, rot;
        private long roundAt;
        private boolean struck, anyDied;
        private final Random rnd = new Random();

        WarMap(CHPlay plugin, RaidService.Run r) {
            this.plugin = plugin;
            Location c = r.def.bossAt;
            w = c.getWorld();
            ox = c.getBlockX() - SIZE * T / 2;
            oz = c.getBlockZ() - SIZE * T / 2;
            y = c.getBlockY() - 1;
            gx = ox + SIZE * T / 2.0;
            gz = oz + SIZE * T / 2.0;
            for (int i = 0; i < SIZE; i++)
                for (int j = 0; j < SIZE; j++) cell(i, j, (i + j) % 2 == 0 ? Material.SMOOTH_STONE : Material.POLISHED_ANDESITE);
            // 방향 표시 금 기둥 (경기장 한쪽)
            int mx = (int) Math.floor(gx), mz = (int) Math.floor(gz - SIZE * T / 2.0 - 2);
            for (int k = 0; k < 3; k++) blocks.set(new Location(w, mx, y + 1 + k, mz), Material.GOLD_BLOCK);
            marker = new double[]{mx + 0.5 - gx, mz + 0.5 - gz};
            // 탁자 (경기장 밖 다른 쪽)
            int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}};
            int[] d = dirs[rnd.nextInt(3)];
            table = new Location(w, Math.floor(gx + d[0] * (SIZE * T / 2.0 + 3)) + 0.5, y + 1, Math.floor(gz + d[1] * (SIZE * T / 2.0 + 3)) + 0.5);
            blocks.set(table.clone(), Material.POLISHED_DEEPSLATE);
            title(r, "&4전쟁 지도", "");
            sound(r, Sound.ITEM_BOOK_PAGE_TURN, 0.6f);
            next(r, System.currentTimeMillis());
        }

        private void cell(int i, int j, Material m) {
            for (int a = 0; a < T; a++)
                for (int b = 0; b < T; b++) blocks.set(new Location(w, ox + i * T + a, y, oz + j * T + b), m);
        }

        private void clearMini() {
            for (BlockDisplay b : mini) b.remove();
            mini.clear();
        }

        private void cube(double lx, double lz, float size, float h, float lift, Material m) {
            double[] p = KraganLogic.toMap(lx, lz, rot, SCALE);
            Location at = table.clone().add(p[0], 1.05 + lift, p[1]); // 탁자 블록 바로 위
            mini.add(w.spawn(at, BlockDisplay.class, e -> {
                e.setBlock(m.createBlockData());
                e.setTransformation(new Transformation(new Vector3f(-size / 2, 0, -size / 2), new AxisAngle4f(), new Vector3f(size, h, size), new AxisAngle4f()));
                e.setBrightness(new Display.Brightness(15, 15));
                e.setPersistent(false);
            }));
        }

        private void next(RaidService.Run r, long now) {
            round++;
            roundAt = now;
            struck = false;
            rot = rnd.nextInt(4);
            hit = KraganLogic.impacts(rnd, SIZE, Math.max(1, r.alive().size()));
            clearMini();
            float cs = (float) (T * SCALE);
            for (int i = 0; i < SIZE; i++)
                for (int j = 0; j < SIZE; j++) {
                    double lx = ox + i * T + T / 2.0 - gx, lz = oz + j * T + T / 2.0 - gz;
                    boolean h = hit.contains(i * SIZE + j);
                    cube(lx, lz, cs * 0.95f, 0.05f, h ? 0.03f : 0, h ? Material.RED_CONCRETE : (i + j) % 2 == 0 ? Material.SMOOTH_STONE : Material.POLISHED_ANDESITE);
                }
            cube(marker[0], marker[1], 0.15f, 0.4f, 0, Material.GOLD_BLOCK);
            sound(r, Sound.ITEM_BOOK_PAGE_TURN, 1f);
        }

        private int cellOf(Player p) {
            Location l = under(p).getLocation();
            int i = Math.floorDiv(l.getBlockX() - ox, T), j = Math.floorDiv(l.getBlockZ() - oz, T);
            if (i < 0 || j < 0 || i >= SIZE || j >= SIZE || Math.abs(l.getBlockY() - y) > 2) return -1;
            return i * SIZE + j;
        }

        @Override
        public String label() {
            return "전쟁 지도 " + round + "/" + ROUNDS;
        }

        @Override
        public boolean tick(RaidService.Run r, long now) {
            long t = now - roundAt;
            if (t < 0) return true;
            if (!struck && t >= WAIT[round - 1]) {
                struck = true;
                for (int k : hit) {
                    int i = k / SIZE, j = k % SIZE;
                    Location l = new Location(w, ox + i * T + T / 2.0, y + 1, oz + j * T + T / 2.0);
                    w.spawnParticle(Particle.EXPLOSION, l, 2, 0.8, 0.2, 0.8, 0);
                    w.spawnParticle(Particle.BLOCK, l, 20, 1, 0.3, 1, 0, Material.COBBLESTONE.createBlockData());
                }
                sound(r, Sound.ENTITY_GENERIC_EXPLODE, 0.6f);
                for (Player p : r.alive()) {
                    int k = cellOf(p);
                    if (k < 0 || hit.contains(k)) {
                        anyDied = true;
                        kill(plugin, p, "");
                    }
                }
            }
            if (struck && t >= WAIT[round - 1] + 1500) {
                if (round >= ROUNDS || r.alive().isEmpty()) return false;
                next(r, now);
            }
            return true;
        }

        @Override
        public void end(RaidService.Run r, boolean cleanup) {
            clearMini();
            blocks.restoreAll();
            if (cleanup) return;
            if (!anyDied) {
                title(r, "&a지도를 읽었어요!", "&e크라간이 쓰러졌어요 · 지금 공격하세요!");
                stun(r, 6000);
            } else title(r, "&7포격이 멈췄어요", "");
        }
    }

    // ================================================================ 화살비 엄폐

    static final class Arrows implements Gimmick {
        private final CHPlay plugin;
        private static final int VOLLEYS = 6;
        private static final long AFTER = 800;
        private final WitherGimmicks.Blocks blocks = new WitherGimmicks.Blocks();
        private final Set<Long> walls = KraganLogic.pillars();
        private final List<List<Skeleton>> archers = new ArrayList<>();
        private final int cx, cz, y;
        private final World w;
        private int volley, side = -1;
        private long raiseAt, fireAt;
        private boolean fired, anyDied;
        private final Random rnd = new Random();

        Arrows(CHPlay plugin, RaidService.Run r) {
            this.plugin = plugin;
            Location c = r.def.bossAt;
            w = c.getWorld();
            cx = c.getBlockX();
            cz = c.getBlockZ();
            y = c.getBlockY() - 1;
            for (long k : walls) {
                int x = (int) (k >> 20) - 1000, z = (int) (k & 0xFFFFF) - 1000;
                blocks.set(new Location(w, cx + x, y + 1, cz + z), Material.SPRUCE_LOG);
                blocks.set(new Location(w, cx + x, y + 2, cz + z), Material.SPRUCE_LOG);
            }
            for (int d = 0; d < 4; d++) {
                int[] v = KraganLogic.DIRS[d];
                List<Skeleton> l = new ArrayList<>();
                for (int k = -1; k <= 1; k++) {
                    double lx = v[0] * 12 - v[1] * k * 3, lz = v[1] * 12 + v[0] * k * 3;
                    Location at = ground(c, lx, lz);
                    at.setDirection(c.toVector().subtract(at.toVector()));
                    l.add(w.spawn(at, Skeleton.class, s -> {
                        s.setAI(false);
                        s.setInvulnerable(true);
                        s.setSilent(true);
                        s.setPersistent(false);
                        s.setRemoveWhenFarAway(false);
                        s.addScoreboardTag("ch_gimmick");
                    }));
                }
                archers.add(l);
            }
            title(r, "&4화살비", "");
            sound(r, Sound.ITEM_CROSSBOW_LOADING_END, 0.6f);
            next(System.currentTimeMillis() + 1000);
        }

        private void next(long now) {
            volley++;
            fired = false;
            int s;
            do s = rnd.nextInt(4); while (s == side);
            side = s;
            raiseAt = now;
            fireAt = now + Math.max(2000, 3000 - (volley - 1) * 200L);
        }

        private void banners(int active) {
            for (int d = 0; d < 4; d++)
                for (Skeleton s : archers.get(d))
                    if (s.getEquipment() != null) s.getEquipment().setHelmet(d == active ? new ItemStack(Material.RED_BANNER) : null);
        }

        @Override
        public String label() {
            return "화살비 " + volley + "/" + VOLLEYS;
        }

        @Override
        public boolean tick(RaidService.Run r, long now) {
            if (now < raiseAt) return true;
            if (!fired && now < fireAt) {
                banners(side);
                return true;
            }
            if (!fired) {
                fired = true;
                int[] v = KraganLogic.DIRS[side];
                for (Skeleton s : archers.get(side)) {
                    s.swingMainHand();
                    Location from = s.getEyeLocation();
                    for (double t = 0; t < 24; t += 0.8)
                        w.spawnParticle(Particle.CRIT, from.clone().add(-v[0] * t, -0.03 * t, -v[1] * t), 1, 0.1, 0.1, 0.1, 0);
                }
                sound(r, Sound.ENTITY_ARROW_SHOOT, 0.7f);
                for (Player p : r.alive()) {
                    double lx = p.getLocation().getX() - cx, lz = p.getLocation().getZ() - cz;
                    if (!KraganLogic.covered(walls, lx, lz, side)) {
                        anyDied = true;
                        kill(plugin, p, "");
                    }
                }
                banners(-1);
                return true;
            }
            if (now >= fireAt + AFTER) {
                if (volley >= VOLLEYS || r.alive().isEmpty()) return false;
                next(now);
            }
            return true;
        }

        @Override
        public void end(RaidService.Run r, boolean cleanup) {
            for (List<Skeleton> l : archers) for (Skeleton s : l) s.remove();
            blocks.restoreAll();
            if (cleanup) return;
            if (!anyDied) {
                title(r, "&a화살비를 버텼어요!", "&e크라간이 쓰러졌어요 · 지금 공격하세요!");
                stun(r, 6000);
            } else title(r, "&7화살이 멈췄어요", "");
        }
    }

    // ================================================================ 분노 조절

    static final class Anger implements Gimmick {
        private final CHPlay plugin;
        private static final int ROUNDS = 2;
        private static final long LAST = 12000;
        private int[] range;
        private int round, hits;
        private long roundAt;
        private boolean over, ok = true, unlocked;
        private final Random rnd = new Random();

        Anger(CHPlay plugin, RaidService.Run r) {
            this.plugin = plugin;
            title(r, "&4분노", "");
            sound(r, Sound.ENTITY_RAVAGER_ROAR, 0.6f);
            next(r, System.currentTimeMillis() + 1000);
        }

        private void next(RaidService.Run r, long at) {
            round++;
            roundAt = at;
            hits = 0;
            over = false;
            range = KraganLogic.anger(rnd, Math.max(1, r.alive().size()));
        }

        private Color color() {
            if (hits > range[1]) return Color.WHITE;
            if (hits >= range[0]) return Color.fromRGB(190, 0, 0);
            double f = hits / (double) range[0];
            return Color.fromRGB(255, (int) (220 - 110 * f), (int) (80 - 60 * f));
        }

        @Override
        public String label() {
            return "분노 " + round + "/" + ROUNDS + " · " + Math.max(0, (roundAt + LAST - System.currentTimeMillis()) / 1000 + 1) + "초";
        }

        @Override
        public void onAttack(RaidService.Run r, Player p, Entity target) {
            if (target != r.boss || over || System.currentTimeMillis() < roundAt) return;
            hits++;
            if (hits > range[1]) {
                over = true;
                ok = false;
                Location l = r.boss.getLocation();
                l.getWorld().spawnParticle(Particle.EXPLOSION_EMITTER, l, 1);
                l.getWorld().playSound(l, Sound.ENTITY_GENERIC_EXPLODE, 0.2f, 0.6f);
                kill(plugin, p, "");
            }
        }

        @Override
        public boolean tick(RaidService.Run r, long now) {
            // 맞아야 하니까 무적을 풀어요 (움직이지는 않아요)
            if (r.boss != null && r.boss.isValid() && r.boss.isInvulnerable()) r.boss.setInvulnerable(false);
            if (now < roundAt) return true;
            if (r.boss != null && r.boss.isValid()) {
                Location l = r.boss.getLocation().add(0, r.boss.getHeight() * 0.6, 0);
                boolean red = hits >= range[0] && hits <= range[1];
                l.getWorld().spawnParticle(Particle.DUST, l, red ? 30 : 15, 0.8, 1, 0.8, 0, new Particle.DustOptions(color(), 2f));
                if (red && now % 1000 < 260) l.getWorld().playSound(l, Sound.ENTITY_WARDEN_HEARTBEAT, 0.2f, 1f);
            }
            if (over || now - roundAt >= LAST) {
                if (!over && hits < range[0]) {
                    ok = false;
                    for (Player p : r.alive()) soft(p, 0.4);
                    sound(r, Sound.ENTITY_RAVAGER_ROAR, 0.8f);
                }
                if (round >= ROUNDS || r.alive().isEmpty()) return false;
                next(r, now + 1500);
            }
            return true;
        }

        @Override
        public void end(RaidService.Run r, boolean cleanup) {
            if (cleanup) return;
            if (ok) {
                title(r, "&a분노를 다스렸어요!", "&e크라간이 쓰러졌어요 · 지금 공격하세요!");
                stun(r, 6000);
            } else title(r, "&7분노가 가라앉았어요", "");
        }
    }

    // ================================================================ 피의 제물

    static final class Offering implements Gimmick {
        private final CHPlay plugin;
        private final long start;
        private static final long LAST = 30000, EVERY = 1000;
        private static final double COST = 0.05, FLOOR = 0.10;
        private final WitherGimmicks.Blocks blocks = new WitherGimmicks.Blocks();
        private final int[] target, fill = new int[3];
        private final Map<org.bukkit.Location, Integer> padOf = new HashMap<>();
        private final List<Location> fillAt = new ArrayList<>();
        private final Map<UUID, Long> since = new HashMap<>();
        private boolean ok;
        private final Random rnd = new Random();

        Offering(CHPlay plugin, RaidService.Run r) {
            this.plugin = plugin;
            this.start = System.currentTimeMillis();
            target = KraganLogic.offering(rnd, Math.max(1, r.alive().size()));
            Location c = r.def.bossAt;
            double base = rnd.nextDouble() * Math.PI * 2;
            for (int k = 0; k < 3; k++) {
                double a = base + Math.PI * 2 * k / 3;
                double vx = Math.cos(a), vz = Math.sin(a);
                Location g = ground(c, vx * 7, vz * 7).getBlock().getLocation().subtract(0, 1, 0);
                for (int dx = -1; dx <= 1; dx++)
                    for (int dz = -1; dz <= 1; dz++) {
                        Location l = g.clone().add(dx, 0, dz);
                        blocks.set(l, Material.RED_NETHER_BRICKS);
                        padOf.put(l, k);
                    }
                Location gold = ground(c, vx * 10, vz * 10).getBlock().getLocation();
                for (int i = 0; i < target[k]; i++) blocks.set(gold.clone().add(0, i, 0), Material.GOLD_BLOCK);
                // 금 기둥 옆에 붉은 돌이 쌓여요
                Location side = gold.clone().add(Math.abs(vx) > Math.abs(vz) ? 0 : 1, 0, Math.abs(vx) > Math.abs(vz) ? 1 : 0);
                fillAt.add(side);
                blocks.set(side.clone().subtract(0, 1, 0), Material.POLISHED_BLACKSTONE);
            }
            title(r, "&4피의 제물", "");
            sound(r, Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 0.6f);
        }

        private void drawFill(int k) {
            Location base = fillAt.get(k);
            for (int i = 0; i < 6; i++) {
                Location l = base.clone().add(0, i, 0);
                if (i < fill[k]) blocks.set(l, Material.REDSTONE_BLOCK);
                else blocks.restore(l);
            }
        }

        @Override
        public String label() {
            return "피의 제물 · " + Math.max(0, (LAST - (System.currentTimeMillis() - start)) / 1000 + 1) + "초";
        }

        @Override
        public boolean tick(RaidService.Run r, long now) {
            for (Player p : r.alive()) {
                Integer k = padOf.get(under(p).getLocation());
                if (k == null) {
                    since.remove(p.getUniqueId());
                    continue;
                }
                long s = since.computeIfAbsent(p.getUniqueId(), x -> now);
                if (now - s < EVERY) continue;
                since.put(p.getUniqueId(), now);
                double max = maxHp(p);
                if (p.getHealth() - max * COST < max * FLOOR) continue; // 더는 못 바쳐요 (죽지 않아요)
                soft(p, COST);
                fill[k]++;
                Location l = fillAt.get(k).clone().add(0.5, fill[k], 0.5);
                l.getWorld().spawnParticle(Particle.DUST, l, 15, 0.3, 0.3, 0.3, 0, new Particle.DustOptions(Color.RED, 1.5f));
                l.getWorld().playSound(l, Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 0.2f, 0.8f + fill[k] * 0.1f);
                if (fill[k] > target[k]) {
                    kill(plugin, p, "");
                    fill[k] = 0;
                }
                drawFill(k);
            }
            if (now - start < LAST) return true;
            int wrong = 0;
            for (int k = 0; k < 3; k++) if (fill[k] != target[k]) wrong++;
            ok = wrong == 0;
            List<Player> a = r.alive();
            Collections.shuffle(a, rnd);
            for (int i = 0; i < wrong && i < a.size(); i++) kill(plugin, a.get(i), "");
            return false;
        }

        @Override
        public void end(RaidService.Run r, boolean cleanup) {
            blocks.restoreAll();
            if (cleanup) return;
            if (ok) {
                title(r, "&a제물이 받아들여졌어요!", "&e크라간이 쓰러졌어요 · 지금 공격하세요!");
                stun(r, 6000);
            } else title(r, "&7제단이 식었어요", "");
        }
    }
}
