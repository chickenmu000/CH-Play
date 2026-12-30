package com.ch.play.raid;

import com.ch.play.CHPlay;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.entity.*;

import java.util.*;

import static com.ch.play.raid.RaidGimmicks.*;
import static com.ch.play.raid.WitherGimmicks.dust;
import static com.ch.play.raid.WitherGimmicks.stun;

/**
 * 용암 발톱 엠버클로 기믹 (글자 힌트 없음)
 *  rhythm  — 분출 리듬: 분출구 4개가 각자 박자로 터져요. 조용해진 뒤 마지막 큰 박에 안 터지는 분출구 위에 서기
 *  pipes   — 냉각 파이프: 칸을 쳐서 돌려 물길을 잇기. 금 간 파이프(색이 바랜 칸)를 돌리면 그 칸에서 용암이 솟아요
 *  cooling — 식는 돌다리: 마그마 → 현무암 → 흑암 → 현무암 → 마그마로 도는 발판을 밟고 반대편 제단까지
 *  ores    — 광석 녹이기: 엠버클로 몸의 불꽃 색 순서대로 광석 블록을 쳐서 녹이기
 */
final class EmberGimmicks {

    private EmberGimmicks() {}

    static Block under(Player p) {
        return p.getLocation().subtract(0, 0.2, 0).getBlock();
    }

    // ================================================================ 분출 리듬

    static final class Rhythm implements Gimmick {
        private final CHPlay plugin;
        private static final int ROUNDS = 2;
        private static final long PREP = 2000, BEAT = 750, AFTER = 1500;
        private final WitherGimmicks.Blocks blocks = new WitherGimmicks.Blocks();
        private final List<Location> vent = new ArrayList<>();
        private final Map<Location, Integer> ventOf = new HashMap<>();
        private EmberLogic.Rhythm rh;
        private int round, lastBeat;
        private long roundAt;
        private boolean anyDied;
        private final Random rnd = new Random();

        Rhythm(CHPlay plugin, RaidService.Run r) {
            this.plugin = plugin;
            Location c = r.def.bossAt;
            double base = rnd.nextDouble() * Math.PI * 2;
            for (int k = 0; k < 4; k++) {
                double a = base + Math.PI / 2 * k;
                Location g = ground(c, Math.cos(a) * 7, Math.sin(a) * 7).getBlock().getLocation().subtract(0, 1, 0);
                vent.add(g.clone().add(0.5, 1, 0.5));
                for (int dx = -1; dx <= 1; dx++)
                    for (int dz = -1; dz <= 1; dz++) {
                        Location l = g.clone().add(dx, 0, dz);
                        blocks.set(l, dx == 0 && dz == 0 ? Material.CHISELED_POLISHED_BLACKSTONE : Material.POLISHED_BLACKSTONE_BRICKS);
                        ventOf.put(l, k);
                    }
            }
            title(r, "&6분출 리듬", "");
            sound(r, Sound.BLOCK_LAVA_AMBIENT, 0.8f);
            next(System.currentTimeMillis());
        }

        private void next(long now) {
            round++;
            roundAt = now;
            lastBeat = 0;
            rh = EmberLogic.rhythm(rnd);
        }

        private long beatAt(int b) {
            return roundAt + PREP + (long) (b - 1) * BEAT;
        }

        @Override
        public String label() {
            return "분출 리듬 " + round + "/" + ROUNDS;
        }

        private int ventUnder(Player p) {
            Integer v = ventOf.get(under(p).getLocation());
            return v == null ? -1 : v;
        }

        private void erupt(int v, boolean big) {
            Location l = vent.get(v);
            World w = l.getWorld();
            for (double y = 0; y < (big ? 5 : 3); y += 0.4)
                w.spawnParticle(Particle.FLAME, l.clone().add(0, y, 0), big ? 6 : 3, 0.5, 0.1, 0.5, 0.01);
            w.spawnParticle(Particle.LAVA, l, big ? 12 : 4, 0.6, 0.2, 0.6, 0);
            w.playSound(l, Sound.ENTITY_BLAZE_SHOOT, 0.2f, big ? 0.5f : 0.9f);
        }

        @Override
        public boolean tick(RaidService.Run r, long now) {
            // 지난 틱 이후 지나간 박을 하나씩 처리해요 (틱이 밀려도 박을 건너뛰지 않게)
            while (lastBeat < rh.finalBeat() && now >= beatAt(lastBeat + 1)) {
                int b = ++lastBeat;
                if (b <= rh.shown()) {
                    sound(r, Sound.BLOCK_NOTE_BLOCK_BASEDRUM, 0.7f);
                    for (int v = 0; v < 4; v++) {
                        if (!rh.erupts(v, b)) continue;
                        erupt(v, false);
                        for (Player p : r.alive()) if (ventUnder(p) == v) hurt(p, 0.3);
                    }
                } else if (b < rh.finalBeat()) {
                    sound(r, Sound.BLOCK_NOTE_BLOCK_HAT, 0.8f);
                } else {
                    sound(r, Sound.ENTITY_GENERIC_EXPLODE, 0.6f);
                    for (int v = 0; v < 4; v++) if (rh.erupts(v, b)) erupt(v, true);
                    for (Player p : r.alive()) {
                        int v = ventUnder(p);
                        if (v < 0 || rh.erupts(v, b)) {
                            anyDied = true;
                            kill(plugin, p, "");
                        }
                    }
                }
            }
            if (lastBeat >= rh.finalBeat() && now >= beatAt(rh.finalBeat()) + AFTER) {
                if (round >= ROUNDS || r.alive().isEmpty()) return false;
                next(now);
            }
            return true;
        }

        @Override
        public void end(RaidService.Run r, boolean cleanup) {
            blocks.restoreAll();
            if (cleanup) return;
            if (!anyDied) {
                title(r, "&a박자를 읽었어요!", "&e엠버클로가 쓰러졌어요 · 지금 공격하세요!");
                stun(r, 6000);
            } else title(r, "&7분출이 멈췄어요", "");
        }
    }

    // ================================================================ 냉각 파이프

    static final class Pipes implements Gimmick {
        private final CHPlay plugin;
        private final long start;
        private static final int SIZE = 4, T = 3;
        private static final long LAST = 40000;
        private final WitherGimmicks.Blocks blocks = new WitherGimmicks.Blocks();
        private final EmberLogic.Pipes p;
        private final int ox, oz, y;
        private final World w;
        private final Map<UUID, Long> cool = new HashMap<>();
        private boolean ok;
        private final Random rnd = new Random();

        Pipes(CHPlay plugin, RaidService.Run r) {
            this.plugin = plugin;
            this.start = System.currentTimeMillis();
            Location c = r.def.bossAt;
            w = c.getWorld();
            ox = c.getBlockX() - SIZE * T / 2;
            oz = c.getBlockZ() - SIZE * T / 2;
            y = c.getBlockY() - 1;
            p = EmberLogic.pipes(rnd, SIZE, 2);
            for (int x = 0; x < SIZE; x++)
                for (int z = 0; z < SIZE; z++) draw(x, z);
            blocks.set(new Location(w, ox - 1, y, oz + p.inRow * T + 1), Material.BLUE_ICE);
            blocks.set(new Location(w, ox + SIZE * T, y, oz + p.outRow * T + 1), Material.MAGMA_BLOCK);
            title(r, "&6냉각 파이프", "");
            sound(r, Sound.BLOCK_COPPER_PLACE, 0.6f);
        }

        private void draw(int tx, int tz) {
            int m = p.mask[tx][tz];
            Material pipe = p.cracked[tx][tz] ? Material.WAXED_WEATHERED_COPPER : Material.WAXED_COPPER_BLOCK;
            for (int cx = 0; cx < T; cx++)
                for (int cz = 0; cz < T; cz++) {
                    boolean on = (cx == 1 && cz == 1)
                            || (cx == 1 && cz == 0 && (m & EmberLogic.N) != 0)
                            || (cx == 2 && cz == 1 && (m & EmberLogic.E) != 0)
                            || (cx == 1 && cz == 2 && (m & EmberLogic.S) != 0)
                            || (cx == 0 && cz == 1 && (m & EmberLogic.W) != 0);
                    blocks.set(new Location(w, ox + tx * T + cx, y, oz + tz * T + cz), on ? pipe : Material.POLISHED_BLACKSTONE);
                }
        }

        private int[] tileOf(Location l) {
            if (l.getBlockY() != y || l.getWorld() != w) return null;
            int x = Math.floorDiv(l.getBlockX() - ox, T), z = Math.floorDiv(l.getBlockZ() - oz, T);
            if (x < 0 || z < 0 || x >= SIZE || z >= SIZE) return null;
            return new int[]{x, z};
        }

        @Override
        public String label() {
            return "냉각 파이프 · " + Math.max(0, (LAST - (System.currentTimeMillis() - start)) / 1000 + 1) + "초";
        }

        @Override
        public boolean onClickBlock(RaidService.Run r, Player pl, Block b) {
            int[] t = tileOf(b.getLocation());
            if (t == null) return false;
            if (ok) return true;
            long now = System.currentTimeMillis();
            Long last = cool.get(pl.getUniqueId());
            if (last != null && now - last < 250) return true;
            cool.put(pl.getUniqueId(), now);
            p.rotate(t[0], t[1]);
            draw(t[0], t[1]);
            Location mid = new Location(w, ox + t[0] * T + 1.5, y + 1, oz + t[1] * T + 1.5);
            w.playSound(mid, Sound.BLOCK_COPPER_HIT, 0.2f, 1.2f);
            if (p.cracked[t[0]][t[1]]) {
                w.spawnParticle(Particle.LAVA, mid, 25, 1, 0.3, 1, 0);
                w.spawnParticle(Particle.FLAME, mid, 30, 1, 1.5, 1, 0.02);
                w.playSound(mid, Sound.BLOCK_LAVA_POP, 0.2f, 0.6f);
                for (Player q : r.alive()) {
                    int[] qt = tileOf(under(q).getLocation());
                    if (qt != null && qt[0] == t[0] && qt[1] == t[1]) kill(plugin, q, "");
                }
            }
            if (p.solved()) ok = true;
            return true;
        }

        @Override
        public boolean tick(RaidService.Run r, long now) {
            // 물이 닿은 칸까지 물방울
            for (int[] t : p.flow())
                w.spawnParticle(Particle.DRIPPING_WATER, new Location(w, ox + t[0] * T + 1.5, y + 1.3, oz + t[1] * T + 1.5), 3, 0.4, 0, 0.4, 0);
            if (ok) {
                for (int[] t : p.flow())
                    w.spawnParticle(Particle.SPLASH, new Location(w, ox + t[0] * T + 1.5, y + 1.2, oz + t[1] * T + 1.5), 20, 0.6, 0.2, 0.6, 0);
                return false;
            }
            if (now - start >= LAST) {
                List<Player> a = r.alive();
                if (!a.isEmpty()) kill(plugin, a.get(rnd.nextInt(a.size())), "");
                return false;
            }
            return true;
        }

        @Override
        public void end(RaidService.Run r, boolean cleanup) {
            blocks.restoreAll();
            if (cleanup) return;
            if (ok) {
                title(r, "&a물길이 이어졌어요!", "&e엠버클로가 식었어요 · 지금 공격하세요!");
                sound(r, Sound.BLOCK_FIRE_EXTINGUISH, 0.8f);
                stun(r, 7000);
            } else title(r, "&7파이프가 녹았어요", "");
        }
    }

    // ================================================================ 식는 돌다리

    static final class Cooling implements Gimmick {
        private final CHPlay plugin;
        private final long start;
        private static final long PREP = 3000, LAST = 28000;
        private static final Material[] STATE = {Material.MAGMA_BLOCK, Material.BASALT, Material.BLACKSTONE, Material.BASALT};
        private final WitherGimmicks.Blocks blocks = new WitherGimmicks.Blocks();
        private final int dx, dz, cx, cz, y;
        private final World w;
        /** 발판 칸 (블록 위치 4개씩) */
        private final List<List<Location>> pads = new ArrayList<>();
        private final List<long[]> cycle = new ArrayList<>(); // {주기, 시작 어긋남}
        private final int[] shown;
        private final Map<Location, Integer> padOf = new HashMap<>();
        private final Set<Location> altar = new HashSet<>(), startPad = new HashSet<>(), floor = new HashSet<>();
        private final Map<UUID, Integer> hotTicks = new HashMap<>();
        private boolean anyDied;
        private final Random rnd = new Random();

        /** along: 시작 → 제단 방향, side: 옆 */
        private Location at(int along, int side) {
            return new Location(w, cx + dx * along - dz * side, y, cz + dz * along + dx * side);
        }

        Cooling(CHPlay plugin, RaidService.Run r) {
            this.plugin = plugin;
            this.start = System.currentTimeMillis();
            Location c = r.def.bossAt;
            w = c.getWorld();
            cx = c.getBlockX();
            cz = c.getBlockZ();
            y = c.getBlockY() - 1;
            int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
            int[] d = dirs[rnd.nextInt(4)];
            dx = d[0];
            dz = d[1];
            // 바닥 → 마그마
            for (int a = -9; a <= 9; a++)
                for (int s = -5; s <= 5; s++) {
                    Location l = at(a, s);
                    Block b = l.getBlock();
                    if (!b.getType().isSolid() || !b.getRelative(0, 1, 0).getType().isAir()) continue;
                    blocks.set(l, Material.MAGMA_BLOCK);
                    floor.add(l);
                }
            // 시작 발판 · 제단 (3×3, 항상 안전)
            for (int a = 0; a < 3; a++)
                for (int s = -1; s <= 1; s++) {
                    Location st = at(-12 + a, s), al = at(10 + a, s);
                    blocks.set(st, Material.POLISHED_BLACKSTONE);
                    blocks.set(al, Material.GILDED_BLACKSTONE);
                    if (!st.clone().add(0, 1, 0).getBlock().getType().isAir()) blocks.set(st.clone().add(0, 1, 0), Material.AIR);
                    if (!st.clone().add(0, 2, 0).getBlock().getType().isAir()) blocks.set(st.clone().add(0, 2, 0), Material.AIR);
                    if (!al.clone().add(0, 1, 0).getBlock().getType().isAir()) blocks.set(al.clone().add(0, 1, 0), Material.AIR);
                    if (!al.clone().add(0, 2, 0).getBlock().getType().isAir()) blocks.set(al.clone().add(0, 2, 0), Material.AIR);
                    startPad.add(st);
                    altar.add(al);
                }
            // 돌 발판 (2×2, 사이 1칸)
            for (int a = -8; a <= 7; a += 3)
                for (int s = -4; s <= 3; s += 3) {
                    List<Location> pad = new ArrayList<>();
                    for (int i = 0; i < 2; i++)
                        for (int j = 0; j < 2; j++) {
                            Location l = at(a + i, s + j);
                            pad.add(l);
                            padOf.put(l, pads.size());
                        }
                    pads.add(pad);
                    cycle.add(new long[]{6000 + rnd.nextInt(5) * 1000L, rnd.nextInt(10000)});
                }
            shown = new int[pads.size()];
            Arrays.fill(shown, -1);
            paintPads(0);
            // 모두 시작 발판으로
            List<Player> a = r.alive();
            for (int i = 0; i < a.size(); i++) {
                Location to = at(-11, (i % 3) - 1).add(0.5, 1, 0.5);
                to.setDirection(new org.bukkit.util.Vector(dx, 0, dz));
                a.get(i).teleport(to);
            }
            title(r, "&6식는 돌다리", "");
            sound(r, Sound.BLOCK_LAVA_AMBIENT, 0.6f);
        }

        private void paintPads(long t) {
            for (int i = 0; i < pads.size(); i++) {
                int st = EmberLogic.heat(t, cycle.get(i)[0], cycle.get(i)[1]);
                if (st == shown[i]) continue;
                shown[i] = st;
                for (Location l : pads.get(i)) blocks.set(l, STATE[st]);
            }
        }

        private boolean hotAt(Location l, long t) {
            Integer pad = padOf.get(l);
            if (pad != null) return EmberLogic.hot(EmberLogic.heat(t, cycle.get(pad)[0], cycle.get(pad)[1]));
            return floor.contains(l);
        }

        @Override
        public String label() {
            return "식는 돌다리 · " + Math.max(0, (PREP + LAST - (System.currentTimeMillis() - start)) / 1000 + 1) + "초";
        }

        @Override
        public boolean tick(RaidService.Run r, long now) {
            long t = now - start;
            paintPads(t);
            if (t < PREP) return true;
            for (Player p : r.alive()) {
                Location l = under(p).getLocation();
                if (p.isOnGround() && hotAt(l, t)) {
                    int h = hotTicks.merge(p.getUniqueId(), 1, Integer::sum);
                    if (h >= 2) {
                        anyDied = true;
                        p.getWorld().spawnParticle(Particle.LAVA, p.getLocation(), 10, 0.3, 0.1, 0.3, 0);
                        kill(plugin, p, "");
                    }
                } else hotTicks.remove(p.getUniqueId());
            }
            if (t >= PREP + LAST) {
                for (Player p : r.alive())
                    if (!altar.contains(under(p).getLocation())) {
                        anyDied = true;
                        kill(plugin, p, "");
                    }
                return false;
            }
            return true;
        }

        @Override
        public void end(RaidService.Run r, boolean cleanup) {
            blocks.restoreAll();
            if (cleanup) return;
            if (!anyDied) {
                title(r, "&a모두 건넜어요!", "&e엠버클로가 쓰러졌어요 · 지금 공격하세요!");
                stun(r, 6000);
            } else title(r, "&7용암이 식었어요", "");
        }
    }

    // ================================================================ 광석 녹이기

    static final class Ores implements Gimmick {
        private final CHPlay plugin;
        private final long start;
        private static final long SHOW = 1300, LAST = 25000;
        private static final Material[] ORE = {Material.COAL_BLOCK, Material.COPPER_BLOCK, Material.IRON_BLOCK, Material.GOLD_BLOCK, Material.DIAMOND_BLOCK};
        private static final Color[] COL = {Color.fromRGB(45, 45, 45), Color.fromRGB(230, 120, 60), Color.fromRGB(225, 225, 225), Color.fromRGB(250, 210, 40), Color.fromRGB(80, 230, 225)};
        private final WitherGimmicks.Blocks blocks = new WitherGimmicks.Blocks();
        private final Map<Location, Integer> oreAt = new HashMap<>();
        private final List<Integer> order = new ArrayList<>();
        private final Location pool;
        private int cur, shownIdx = -1;
        private long playAt = -1;
        private boolean ok;
        private final Random rnd = new Random();

        Ores(CHPlay plugin, RaidService.Run r) {
            this.plugin = plugin;
            this.start = System.currentTimeMillis();
            Location c = r.def.bossAt;
            Location f = c.getBlock().getLocation().subtract(0, 1, 0);
            for (int dx = -1; dx <= 1; dx++)
                for (int dz = -1; dz <= 1; dz++) {
                    Location l = f.clone().add(dx, 0, dz);
                    if (l.getBlock().getType().isSolid()) blocks.set(l, Material.MAGMA_BLOCK);
                }
            pool = f.clone().add(0.5, 1, 0.5);
            List<Integer> spots = new ArrayList<>(List.of(0, 1, 2, 3, 4));
            Collections.shuffle(spots, rnd);
            double base = rnd.nextDouble() * Math.PI * 2;
            for (int i = 0; i < 5; i++) {
                double a = base + Math.PI * 2 * i / 5;
                Location l = ground(c, Math.cos(a) * 7, Math.sin(a) * 7).getBlock().getLocation();
                blocks.set(l, ORE[spots.get(i)]);
                oreAt.put(l, spots.get(i));
                order.add(i);
            }
            Collections.shuffle(order, rnd);
            title(r, "&6광석 녹이기", "");
            sound(r, Sound.BLOCK_FURNACE_FIRE_CRACKLE, 0.7f);
        }

        @Override
        public String label() {
            if (playAt < 0) return "광석 녹이기";
            return "광석 녹이기 · " + Math.max(0, (playAt + LAST - System.currentTimeMillis()) / 1000 + 1) + "초";
        }

        @Override
        public boolean tick(RaidService.Run r, long now) {
            long t = now - start;
            if (playAt < 0) {
                int i = (int) ((t - 1500) / SHOW);
                if (t >= 1500 && i < order.size()) {
                    Location b = r.boss != null && r.boss.isValid() ? r.boss.getLocation().add(0, r.boss.getHeight() * 0.6, 0) : pool.clone().add(0, 2, 0);
                    if (i != shownIdx) {
                        shownIdx = i;
                        b.getWorld().playSound(b, Sound.ITEM_FIRECHARGE_USE, 0.2f, 0.7f + i * 0.12f);
                    }
                    b.getWorld().spawnParticle(Particle.DUST, b, 40, 1.2, 1.2, 1.2, 0, new Particle.DustOptions(COL[order.get(i)], 2f));
                }
                if (t >= 1500 + SHOW * order.size() + 800) playAt = now;
                return true;
            }
            if (ok) return false;
            if (now - playAt >= LAST) {
                List<Player> a = r.alive();
                if (!a.isEmpty()) kill(plugin, a.get(rnd.nextInt(a.size())), "");
                return false;
            }
            if (now % 1000 < 260) pool.getWorld().spawnParticle(Particle.LAVA, pool, 3, 0.8, 0.1, 0.8, 0);
            return true;
        }

        @Override
        public boolean onClickBlock(RaidService.Run r, Player p, Block b) {
            Location l = b.getLocation();
            Integer ore = oreAt.get(l);
            if (ore == null) return false;
            if (playAt < 0 || ok) return true;
            if (!order.get(cur).equals(ore)) {
                kill(plugin, p, "");
                return true;
            }
            cur++;
            oreAt.remove(l);
            blocks.restore(l);
            Location from = l.clone().add(0.5, 0, 0.5);
            BlockDisplay fly = l.getWorld().spawn(from, BlockDisplay.class, e -> {
                e.setBlock(ORE[ore].createBlockData());
                e.setTransformation(new org.bukkit.util.Transformation(new org.joml.Vector3f(-0.4f, 0, -0.4f), new org.joml.AxisAngle4f(), new org.joml.Vector3f(0.8f, 0.8f, 0.8f), new org.joml.AxisAngle4f()));
                e.setPersistent(false);
                e.setTeleportDuration(12);
            });
            Bukkit.getScheduler().runTaskLater(plugin, () -> { if (fly.isValid()) fly.teleport(pool.clone().add(0, 0.3, 0)); }, 2L);
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (fly.isValid()) {
                    fly.getWorld().spawnParticle(Particle.LAVA, pool, 10, 0.4, 0.2, 0.4, 0);
                    fly.getWorld().playSound(pool, Sound.BLOCK_LAVA_EXTINGUISH, 0.2f, 1f);
                    fly.remove();
                }
            }, 16L);
            if (cur >= order.size()) ok = true;
            return true;
        }

        @Override
        public void end(RaidService.Run r, boolean cleanup) {
            blocks.restoreAll();
            if (cleanup) return;
            if (ok) {
                title(r, "&a광석을 모두 녹였어요!", "&e엠버클로가 쓰러졌어요 · 지금 공격하세요!");
                stun(r, 7000);
            } else title(r, "&7불꽃이 사그라들었어요", "");
        }
    }
}
