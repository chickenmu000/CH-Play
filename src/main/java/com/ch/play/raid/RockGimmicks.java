package com.ch.play.raid;

import com.ch.play.CHPlay;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.entity.*;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.*;

import static com.ch.play.raid.EmberGimmicks.under;
import static com.ch.play.raid.RaidGimmicks.*;
import static com.ch.play.raid.WitherGimmicks.stun;

/**
 * 대지를 삼킨 암석룡 기믹 (글자 힌트 없음)
 *  shell  — 땅굴 야바위: 흔들린 흙더미를 끝까지 따라가서 치기 (빈 흙더미를 치면 즉사)
 *  scale  — 돌 저울: 발판 옆 돌 개수만큼 정확히 올라서기. 금 간 돌 발판은 비워두기
 *  quake  — 지진 예측: 차례로 무너지는 칸의 규칙대로 다음 두 칸을 피하기
 *  mosaic — 암석 모자이크: 잠깐 보인 무늬대로 바닥 칸을 쳐서 밝음/어두움 맞추기
 */
final class RockGimmicks {

    private RockGimmicks() {}

    static void rubble(Location l) {
        l.getWorld().spawnParticle(Particle.BLOCK, l, 25, 0.6, 0.3, 0.6, 0, Material.COBBLED_DEEPSLATE.createBlockData());
    }

    // ================================================================ 땅굴 야바위

    static final class Shell implements Gimmick {
        private final CHPlay plugin;
        private static final int SLOTS = 4, ROUNDS = 3;
        private static final int[] MOVES = {5, 7, 9};
        private static final long[] GAP = {900, 700, 550};
        private static final long SHAKE = 2000, ANSWER = 10000;
        private final Location[] slot = new Location[SLOTS];
        private final BlockDisplay[] mound = new BlockDisplay[SLOTS];
        /** pos[무더기] = 자리 */
        private final int[] pos = new int[SLOTS];
        private final List<Interaction> hits = new ArrayList<>();
        private List<int[][]> moves;
        private int round, dragon, done;
        private long roundAt;
        private boolean answered, failed;
        private final Random rnd = new Random();

        Shell(CHPlay plugin, RaidService.Run r) {
            this.plugin = plugin;
            Location c = r.def.bossAt;
            double base = rnd.nextDouble() * Math.PI * 2;
            for (int k = 0; k < SLOTS; k++) {
                double a = base + Math.PI * 2 * k / SLOTS;
                slot[k] = ground(c, Math.cos(a) * 6, Math.sin(a) * 6).getBlock().getLocation().add(0.5, 0, 0.5);
                mound[k] = c.getWorld().spawn(slot[k], BlockDisplay.class, e -> {
                    e.setBlock(Material.COARSE_DIRT.createBlockData());
                    e.setTransformation(new Transformation(new Vector3f(-1f, 0, -1f), new AxisAngle4f(), new Vector3f(2f, 1.3f, 2f), new AxisAngle4f()));
                    e.setPersistent(false);
                });
            }
            title(r, "&8땅굴 야바위", "");
            sound(r, Sound.BLOCK_ROOTED_DIRT_BREAK, 0.6f);
            next(System.currentTimeMillis() + 1000);
        }

        private void next(long at) {
            round++;
            roundAt = at;
            answered = false;
            for (Interaction i : hits) i.remove();
            hits.clear();
            for (int k = 0; k < SLOTS; k++) {
                pos[k] = k;
                mound[k].setTeleportDuration(2);
                mound[k].teleport(slot[k]);
            }
            dragon = rnd.nextInt(SLOTS);
            moves = RockLogic.shuffle(rnd, SLOTS, MOVES[round - 1], round == ROUNDS);
            done = 0;
        }

        private long gap() {
            return GAP[round - 1];
        }

        private long answerAt() {
            return roundAt + SHAKE + 500 + gap() * moves.size() + 300;
        }

        @Override
        public String label() {
            long now = System.currentTimeMillis();
            if (now < answerAt()) return "땅굴 야바위 " + round + "/" + ROUNDS;
            return "땅굴 야바위 " + round + "/" + ROUNDS + " · " + Math.max(0, (answerAt() + ANSWER - now) / 1000 + 1) + "초";
        }

        @Override
        public boolean tick(RaidService.Run r, long now) {
            long t = now - roundAt;
            if (t < 0) return true;
            if (t < SHAKE) {
                // 암석룡이 들어간 흙더미만 들썩여요
                BlockDisplay m = mound[dragon];
                m.setTeleportDuration(2);
                m.teleport(slot[pos[dragon]].clone().add(0, (t / 250) % 2 == 0 ? 0.25 : 0, 0));
                m.getWorld().spawnParticle(Particle.BLOCK, slot[pos[dragon]].clone().add(0, 1.3, 0), 6, 0.6, 0.1, 0.6, 0, Material.COARSE_DIRT.createBlockData());
                if (t % 500 < 250) m.getWorld().playSound(m.getLocation(), Sound.BLOCK_GRAVEL_STEP, 0.2f, 0.7f);
                return true;
            }
            // 섞기 (틱이 밀려도 건너뛰지 않게 하나씩)
            while (done < moves.size() && now >= roundAt + SHAKE + 500 + gap() * done) {
                long ticks = Math.max(1, Math.min(59, (gap() - 100) / 50));
                RockLogic.apply(pos, moves.get(done));
                for (int k = 0; k < SLOTS; k++) {
                    mound[k].setTeleportDuration((int) ticks);
                    mound[k].teleport(slot[pos[k]]);
                }
                sound(r, Sound.BLOCK_ROOTED_DIRT_STEP, 0.6f + done * 0.05f);
                done++;
            }
            if (now < answerAt()) return true;
            if (hits.isEmpty() && !answered) {
                for (int k = 0; k < SLOTS; k++) {
                    Location l = slot[k];
                    hits.add(l.getWorld().spawn(l, Interaction.class, e -> {
                        e.setInteractionWidth(2.2f);
                        e.setInteractionHeight(1.6f);
                        e.setPersistent(false);
                        e.setResponsive(true);
                    }));
                }
            }
            if (answered || now >= answerAt() + ANSWER) {
                if (!answered) {
                    failed = true;
                    List<Player> a = r.alive();
                    if (!a.isEmpty()) kill(plugin, a.get(rnd.nextInt(a.size())), "");
                }
                if (round >= ROUNDS || r.alive().isEmpty()) return false;
                next(now + 1500);
            }
            return true;
        }

        @Override
        public boolean onPreAttack(RaidService.Run r, Player p, Entity target) {
            if (!(target instanceof Interaction it)) return false;
            int s = hits.indexOf(it);
            if (s < 0) return false;
            if (answered) return true;
            if (pos[dragon] == s) {
                answered = true;
                for (Interaction i : hits) i.remove();
                hits.clear();
                Location l = slot[s];
                l.getWorld().spawnParticle(Particle.BLOCK, l.clone().add(0, 1, 0), 60, 1, 0.6, 1, 0, Material.COARSE_DIRT.createBlockData());
                l.getWorld().playSound(l, Sound.ENTITY_RAVAGER_ROAR, 0.2f, 0.8f);
            } else {
                Location l = slot[s];
                l.getWorld().spawnParticle(Particle.BLOCK, l.clone().add(0, 1, 0), 15, 0.6, 0.3, 0.6, 0, Material.COARSE_DIRT.createBlockData());
                kill(plugin, p, "");
            }
            return true;
        }

        @Override
        public void end(RaidService.Run r, boolean cleanup) {
            for (Interaction i : hits) i.remove();
            for (BlockDisplay m : mound) if (m != null) m.remove();
            if (cleanup) return;
            if (!failed) {
                title(r, "&a끝까지 따라갔어요!", "&e암석룡이 쓰러졌어요 · 지금 공격하세요!");
                stun(r, 6000);
            } else title(r, "&7흙더미가 무너졌어요", "");
        }
    }

    // ================================================================ 돌 저울

    static final class Scale implements Gimmick {
        private final CHPlay plugin;
        private static final int ROUNDS = 2;
        private static final long WAIT = 15000;
        private final WitherGimmicks.Blocks blocks = new WitherGimmicks.Blocks();
        /** 발판 칸 → 발판 번호 */
        private final Map<Location, Integer> padOf = new HashMap<>();
        /** 발판마다 필요한 인원 (가짜는 -1) */
        private final List<Integer> need = new ArrayList<>();
        private int round, lastCount = -1;
        private long roundAt;
        private boolean anyDied;
        private final Random rnd = new Random();
        private final Location c;

        Scale(CHPlay plugin, RaidService.Run r) {
            this.plugin = plugin;
            this.c = r.def.bossAt.clone();
            title(r, "&8돌 저울", "");
            sound(r, Sound.BLOCK_STONE_PLACE, 0.6f);
            next(r, System.currentTimeMillis());
        }

        private void next(RaidService.Run r, long now) {
            round++;
            roundAt = now;
            lastCount = -1;
            blocks.restoreAll();
            padOf.clear();
            need.clear();
            int[] t = RockLogic.scale(rnd, r.alive().size());
            for (int v : t) need.add(v);
            need.add(-1); // 가짜
            Collections.shuffle(need, rnd);
            double base = rnd.nextDouble() * Math.PI * 2;
            int n = need.size();
            for (int k = 0; k < n; k++) {
                double a = base + Math.PI * 2 * k / n;
                double ox = Math.cos(a), oz = Math.sin(a);
                Location g = ground(c, ox * 7, oz * 7).getBlock().getLocation().subtract(0, 1, 0);
                for (int dx = -1; dx <= 1; dx++)
                    for (int dz = -1; dz <= 1; dz++) {
                        Location l = g.clone().add(dx, 0, dz);
                        blocks.set(l, Material.POLISHED_ANDESITE);
                        padOf.put(l, k);
                    }
                // 바깥쪽 옆에 돌 쌓기
                Location st = ground(c, ox * 10, oz * 10).getBlock().getLocation();
                int h = need.get(k) > 0 ? need.get(k) : 1 + rnd.nextInt(3);
                Material m = need.get(k) > 0 ? Material.STONE_BRICKS : Material.CRACKED_STONE_BRICKS;
                for (int i = 0; i < h; i++) blocks.set(st.clone().add(0, i, 0), m);
            }
        }

        @Override
        public String label() {
            return "돌 저울 " + round + "/" + ROUNDS + " · " + Math.max(0, (roundAt + WAIT - System.currentTimeMillis()) / 1000 + 1) + "초";
        }

        @Override
        public boolean tick(RaidService.Run r, long now) {
            long left = roundAt + WAIT - now;
            int sec = (int) (left / 1000);
            if (left > 0 && sec < 5 && sec != lastCount) {
                lastCount = sec;
                sound(r, Sound.BLOCK_NOTE_BLOCK_HAT, 1.2f);
            }
            if (left > 0) return true;
            sound(r, Sound.BLOCK_BELL_USE, 0.6f);
            Map<Integer, List<Player>> on = new HashMap<>();
            List<Player> off = new ArrayList<>();
            for (Player p : r.alive()) {
                Integer k = padOf.get(under(p).getLocation());
                if (k == null) off.add(p);
                else on.computeIfAbsent(k, x -> new ArrayList<>()).add(p);
            }
            Set<Player> die = new HashSet<>(off);
            for (int k = 0; k < need.size(); k++) {
                List<Player> ps = on.getOrDefault(k, List.of());
                int want = need.get(k);
                if (want < 0 ? !ps.isEmpty() : ps.size() != want) die.addAll(ps);
            }
            for (Player p : die) {
                anyDied = true;
                kill(plugin, p, "");
            }
            if (round >= ROUNDS || r.alive().isEmpty()) return false;
            next(r, now + 1500);
            return true;
        }

        @Override
        public void end(RaidService.Run r, boolean cleanup) {
            blocks.restoreAll();
            if (cleanup) return;
            if (!anyDied) {
                title(r, "&a저울이 맞았어요!", "&e암석룡이 쓰러졌어요 · 지금 공격하세요!");
                stun(r, 6000);
            } else title(r, "&7저울이 무너졌어요", "");
        }
    }

    // ================================================================ 지진 예측

    static final class Quake implements Gimmick {
        private final CHPlay plugin;
        private static final int SIZE = 9, T = 2, ROUNDS = 2;
        private static final long FIRST = 1500, STEP = 1200, WAIT = 4000, AFTER = 1500;
        private final WitherGimmicks.Blocks blocks = new WitherGimmicks.Blocks();
        private final int ox, oz, y;
        private final World w;
        private List<int[][]> lines;
        private int round, shown;
        private long roundAt;
        private boolean finalDone, anyDied;
        private int lastSec = -1;
        private final Random rnd = new Random();

        Quake(CHPlay plugin, RaidService.Run r) {
            this.plugin = plugin;
            Location c = r.def.bossAt;
            w = c.getWorld();
            ox = c.getBlockX() - SIZE * T / 2;
            oz = c.getBlockZ() - SIZE * T / 2;
            y = c.getBlockY() - 1;
            title(r, "&8지진 예측", "");
            sound(r, Sound.ENTITY_RAVAGER_STUNNED, 0.6f);
            next(System.currentTimeMillis());
        }

        private void paintBoard() {
            for (int x = 0; x < SIZE; x++)
                for (int z = 0; z < SIZE; z++) tile(x, z, (x + z) % 2 == 0 ? Material.SMOOTH_STONE : Material.POLISHED_ANDESITE);
        }

        private void tile(int x, int z, Material m) {
            for (int i = 0; i < T; i++)
                for (int j = 0; j < T; j++) blocks.set(new Location(w, ox + x * T + i, y, oz + z * T + j), m);
        }

        private Location center(int x, int z) {
            return new Location(w, ox + x * T + T / 2.0, y + 1, oz + z * T + T / 2.0);
        }

        private int[] cellOf(Player p) {
            Location l = under(p).getLocation();
            if (l.getBlockY() != y) return null;
            int x = Math.floorDiv(l.getBlockX() - ox, T), z = Math.floorDiv(l.getBlockZ() - oz, T);
            if (x < 0 || z < 0 || x >= SIZE || z >= SIZE) return null;
            return new int[]{x, z};
        }

        private void next(long now) {
            round++;
            roundAt = now;
            shown = 0;
            finalDone = false;
            lastSec = -1;
            paintBoard();
            lines = RockLogic.quake(rnd, SIZE, round == 1 ? 2 : 3);
        }

        private long finalAt() {
            return roundAt + FIRST + STEP * RockLogic.SHOWN + WAIT;
        }

        @Override
        public String label() {
            return "지진 예측 " + round + "/" + ROUNDS;
        }

        @Override
        public boolean tick(RaidService.Run r, long now) {
            // 앞 칸들: 차례로 무너져요 (모든 줄이 같이)
            while (shown < RockLogic.SHOWN && now >= roundAt + FIRST + STEP * shown) {
                for (int[][] line : lines) {
                    int[] cell = line[shown];
                    tile(cell[0], cell[1], Material.COBBLED_DEEPSLATE);
                    rubble(center(cell[0], cell[1]));
                    for (Player p : r.alive()) {
                        int[] pc = cellOf(p);
                        if (pc != null && pc[0] == cell[0] && pc[1] == cell[1]) hurt(p, 0.3);
                    }
                }
                sound(r, Sound.BLOCK_DEEPSLATE_BREAK, 0.6f + shown * 0.15f);
                shown++;
            }
            if (!finalDone && shown >= RockLogic.SHOWN) {
                int sec = (int) ((finalAt() - now) / 1000);
                if (sec >= 0 && sec != lastSec) {
                    lastSec = sec;
                    sound(r, Sound.BLOCK_NOTE_BLOCK_HAT, 0.8f);
                }
            }
            if (!finalDone && now >= finalAt()) {
                finalDone = true;
                Set<Integer> danger = new HashSet<>();
                for (int[][] line : lines)
                    for (int i = RockLogic.SHOWN; i < line.length; i++) {
                        danger.add(line[i][0] * 100 + line[i][1]);
                        tile(line[i][0], line[i][1], Material.COBBLED_DEEPSLATE);
                        rubble(center(line[i][0], line[i][1]));
                    }
                sound(r, Sound.ENTITY_GENERIC_EXPLODE, 0.6f);
                for (Player p : r.alive()) {
                    int[] pc = cellOf(p);
                    if (pc == null || danger.contains(pc[0] * 100 + pc[1])) {
                        anyDied = true;
                        kill(plugin, p, "");
                    }
                }
            }
            if (finalDone && now >= finalAt() + AFTER) {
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
                title(r, "&a지진을 읽었어요!", "&e암석룡이 쓰러졌어요 · 지금 공격하세요!");
                stun(r, 6000);
            } else title(r, "&7땅이 잠잠해졌어요", "");
        }
    }

    // ================================================================ 암석 모자이크

    static final class Mosaic implements Gimmick {
        private final CHPlay plugin;
        private final long start;
        private static final int SIZE = 3, T = 2;
        private static final long SHOW_FROM = 1000, SHOW = 4000, PLAY = 20000;
        private static final Material BRIGHT = Material.SMOOTH_QUARTZ, DARK = Material.POLISHED_BLACKSTONE;
        private final WitherGimmicks.Blocks blocks = new WitherGimmicks.Blocks();
        private final boolean[][] target, cur;
        private final int ox, oz, y;
        private final World w;
        private final List<BlockDisplay> sky = new ArrayList<>();
        private final Map<UUID, Long> cool = new HashMap<>();
        private boolean judged, ok;
        private final Random rnd = new Random();

        Mosaic(CHPlay plugin, RaidService.Run r) {
            this.plugin = plugin;
            this.start = System.currentTimeMillis();
            Location c = r.def.bossAt;
            w = c.getWorld();
            int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
            int[] d = dirs[rnd.nextInt(4)];
            int bx = c.getBlockX() + d[0] * 6, bz = c.getBlockZ() + d[1] * 6;
            ox = bx - SIZE * T / 2;
            oz = bz - SIZE * T / 2;
            y = c.getBlockY() - 1;
            target = RockLogic.mosaic(rnd, SIZE);
            boolean[][] s;
            do s = RockLogic.mosaic(rnd, SIZE); while (RockLogic.mismatch(s, target) < 3);
            cur = s;
            for (int x = 0; x < SIZE; x++)
                for (int z = 0; z < SIZE; z++) draw(x, z);
            title(r, "&8암석 모자이크", "");
            sound(r, Sound.BLOCK_STONE_PLACE, 0.6f);
        }

        private void draw(int x, int z) {
            for (int i = 0; i < T; i++)
                for (int j = 0; j < T; j++) blocks.set(new Location(w, ox + x * T + i, y, oz + z * T + j), cur[x][z] ? BRIGHT : DARK);
        }

        private void showSky() {
            for (int x = 0; x < SIZE; x++)
                for (int z = 0; z < SIZE; z++) {
                    Location l = new Location(w, ox + x * T, y + 5, oz + z * T);
                    boolean b = target[x][z];
                    sky.add(w.spawn(l, BlockDisplay.class, e -> {
                        e.setBlock((b ? BRIGHT : DARK).createBlockData());
                        e.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(), new Vector3f(T, 0.3f, T), new AxisAngle4f()));
                        e.setBrightness(new Display.Brightness(15, 15));
                        e.setPersistent(false);
                    }));
                }
        }

        private void hideSky() {
            for (BlockDisplay b : sky) b.remove();
            sky.clear();
        }

        private int[] tileOf(Location l) {
            if (l.getBlockY() != y || l.getWorld() != w) return null;
            int x = Math.floorDiv(l.getBlockX() - ox, T), z = Math.floorDiv(l.getBlockZ() - oz, T);
            if (x < 0 || z < 0 || x >= SIZE || z >= SIZE) return null;
            return new int[]{x, z};
        }

        @Override
        public String label() {
            long t = System.currentTimeMillis() - start;
            if (t < SHOW_FROM + SHOW) return "암석 모자이크";
            return "암석 모자이크 · " + Math.max(0, (SHOW_FROM + SHOW + PLAY - t) / 1000 + 1) + "초";
        }

        @Override
        public boolean onClickBlock(RaidService.Run r, Player p, Block b) {
            int[] t = tileOf(b.getLocation());
            if (t == null) return false;
            if (judged || System.currentTimeMillis() - start < SHOW_FROM + SHOW) return true;
            long now = System.currentTimeMillis();
            Long last = cool.get(p.getUniqueId());
            if (last != null && now - last < 250) return true;
            cool.put(p.getUniqueId(), now);
            cur[t[0]][t[1]] = !cur[t[0]][t[1]];
            draw(t[0], t[1]);
            w.playSound(b.getLocation(), Sound.BLOCK_STONE_HIT, 0.2f, cur[t[0]][t[1]] ? 1.3f : 0.8f);
            return true;
        }

        @Override
        public boolean tick(RaidService.Run r, long now) {
            long t = now - start;
            if (t >= SHOW_FROM && t < SHOW_FROM + SHOW && sky.isEmpty()) showSky();
            if (t >= SHOW_FROM + SHOW && !sky.isEmpty()) hideSky();
            if (t < SHOW_FROM + SHOW + PLAY) return true;
            judged = true;
            int m = RockLogic.mismatch(cur, target);
            ok = m == 0;
            List<Player> a = r.alive();
            Collections.shuffle(a, rnd);
            for (int i = 0; i < m && i < a.size(); i++) kill(plugin, a.get(i), "");
            return false;
        }

        @Override
        public void end(RaidService.Run r, boolean cleanup) {
            hideSky();
            blocks.restoreAll();
            if (cleanup) return;
            if (ok) {
                title(r, "&a무늬를 맞췄어요!", "&e암석룡이 쓰러졌어요 · 지금 공격하세요!");
                stun(r, 6000);
            } else title(r, "&7무늬가 흩어졌어요", "");
        }
    }
}
