package com.ch.play.raid;

import com.ch.play.CHPlay;
import com.ch.play.Text;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.Candle;
import org.bukkit.entity.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;

import java.util.*;

import static com.ch.play.raid.RaidGimmicks.*;
import static com.ch.play.raid.WitherGimmicks.dust;
import static com.ch.play.raid.WitherGimmicks.stun;
import static com.ch.play.raid.WitherGimmicks.tag;

/**
 * 망자의 장군 기믹 (글자 힌트 없음)
 *  rollcall — 망자의 점호: 번호 순서대로 병사가 대답해요. 남의 차례에 대답한 가짜 병사를 찾아 치기 (진짜를 치면 즉사)
 *  mirror   — 거울 무덤: 내 그림자가 축 반대편에서 따라 움직여요. 종이 울릴 때 그림자가 마그마 위면 즉사
 *  stones   — 봉인 비석: 영혼이 비석을 도는 순서를 외우고, 자리가 섞인 뒤 그 순서대로 깨기
 *  chess    — 장군의 체스판: 장군이 룩 · 비숍 · 나이트 순서로 번갈아 공격해요. 처음 세 번만 미리 보여줘요
 */
final class SkeletonGimmicks {

    private SkeletonGimmicks() {}

    // ================================================================ 망자의 점호

    static final class Rollcall implements Gimmick {
        private final CHPlay plugin;
        private static final int N = 8, ROUNDS = 2;
        private final List<Skeleton> men = new ArrayList<>();
        private final List<TextDisplay> tags = new ArrayList<>();
        /** men[i] 의 번호 */
        private final int[] num = new int[N];
        private int fake, fakeSlot, round;
        private long roundAt, step;
        private int lastSlot = -1;
        private boolean solved, struck;
        private final Random rnd = new Random();

        Rollcall(CHPlay plugin, RaidService.Run r) {
            this.plugin = plugin;
            Location c = r.def.bossAt;
            double base = rnd.nextDouble() * Math.PI * 2;
            for (int i = 0; i < N; i++) {
                double a = base + Math.PI * 2 * i / N;
                Location l = ground(c, Math.cos(a) * 7, Math.sin(a) * 7);
                l.setDirection(c.toVector().subtract(l.toVector()));
                men.add(l.getWorld().spawn(l, Skeleton.class, s -> {
                    s.setAI(false);
                    s.setInvulnerable(true);
                    s.setSilent(true);
                    s.setPersistent(false);
                    s.setRemoveWhenFarAway(false);
                    s.addScoreboardTag("ch_gimmick");
                    if (s.getEquipment() != null) s.getEquipment().clear();
                }));
                tags.add(tag(l.clone().add(0, 2.6, 0), ""));
            }
            title(r, "&7망자의 점호", "");
            sound(r, Sound.ENTITY_SKELETON_AMBIENT, 0.6f);
            next(r, System.currentTimeMillis() + 1500);
        }

        private void next(RaidService.Run r, long at) {
            round++;
            roundAt = at;
            step = round == 1 ? 700 : 450;
            solved = false;
            struck = false;
            lastSlot = -1;
            List<Integer> nums = new ArrayList<>();
            for (int i = 1; i <= N; i++) nums.add(i);
            Collections.shuffle(nums, rnd);
            for (int i = 0; i < N; i++) {
                num[i] = nums.get(i);
                tags.get(i).text(Text.c("&f&l" + num[i]));
            }
            fake = rnd.nextInt(N);
            do fakeSlot = 1 + rnd.nextInt(N); while (fakeSlot == num[fake]);
        }

        private long callEnd() {
            return roundAt + 1000 + step * N;
        }

        @Override
        public String label() {
            long now = System.currentTimeMillis();
            if (now < callEnd()) return "망자의 점호 " + round + "/" + ROUNDS;
            return "망자의 점호 " + round + "/" + ROUNDS + " · " + Math.max(0, (callEnd() + 8000 - now) / 1000 + 1) + "초";
        }

        @Override
        public boolean tick(RaidService.Run r, long now) {
            long t = now - roundAt;
            if (t < 0) return true;
            int slot = t < 1000 ? 0 : (int) ((t - 1000) / step) + 1;
            if (slot >= 1 && slot <= N && slot != lastSlot) {
                lastSlot = slot;
                for (int i = 0; i < N; i++) {
                    boolean answers = i == fake ? slot == fakeSlot : num[i] == slot;
                    if (!answers) continue;
                    Skeleton s = men.get(i);
                    s.swingMainHand();
                    s.getWorld().spawnParticle(Particle.NOTE, s.getEyeLocation().add(0, 0.6, 0), 1, 0, 0, 0, 0);
                    s.getWorld().playSound(s.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASEDRUM, 0.2f, 0.6f + slot * 0.1f);
                }
            }
            if (solved || struck) {
                if (round >= ROUNDS || r.alive().isEmpty()) return false;
                next(r, now + 1500);
                return true;
            }
            if (now > callEnd() + 8000) {
                List<Player> a = r.alive();
                if (!a.isEmpty()) kill(plugin, a.get(rnd.nextInt(a.size())), "");
                struck = true;
            }
            return true;
        }

        private int sOk;

        @Override
        public boolean onPreAttack(RaidService.Run r, Player p, Entity target) {
            if (!(target instanceof Skeleton s)) return false;
            int i = men.indexOf(s);
            if (i < 0) return false;
            if (solved || struck || System.currentTimeMillis() < roundAt) return true;
            if (i == fake) {
                solved = true;
                sOk++;
                s.getWorld().spawnParticle(Particle.SOUL, s.getLocation().add(0, 1, 0), 25, 0.3, 0.6, 0.3, 0.03);
                s.getWorld().playSound(s.getLocation(), Sound.ENTITY_SKELETON_DEATH, 0.2f, 0.8f);
            } else {
                kill(plugin, p, "");
            }
            return true;
        }

        @Override
        public void end(RaidService.Run r, boolean cleanup) {
            for (Skeleton s : men) s.remove();
            for (TextDisplay t : tags) t.remove();
            if (cleanup) return;
            if (sOk >= ROUNDS) {
                title(r, "&a가짜를 모두 찾았어요!", "&e장군이 쓰러졌어요 · 지금 공격하세요!");
                stun(r, 6000);
            } else title(r, "&7점호가 끝났어요", "");
        }
    }

    // ================================================================ 거울 무덤

    static final class Mirror implements Gimmick {
        private final CHPlay plugin;
        private final long start;
        private static final long FIRST = 4000, GAP = 3500;
        private static final int CHECKS = 4, R = 11;
        private final WitherGimmicks.Blocks blocks = new WitherGimmicks.Blocks();
        private final Set<Location> traps = new HashSet<>();
        private final Map<UUID, ArmorStand> shadow = new HashMap<>();
        private final boolean axisX;
        private final Location c;
        private final int y;
        private int done;
        private boolean anyDied;
        private final Random rnd = new Random();

        Mirror(CHPlay plugin, RaidService.Run r) {
            this.plugin = plugin;
            this.start = System.currentTimeMillis();
            this.c = r.def.bossAt.clone();
            this.y = c.getBlockY() - 1;
            this.axisX = rnd.nextBoolean();
            for (Player p : r.alive()) {
                ItemStack head = new ItemStack(Material.PLAYER_HEAD);
                if (head.getItemMeta() instanceof SkullMeta m) {
                    m.setOwningPlayer(p);
                    head.setItemMeta(m);
                }
                ArmorStand a = c.getWorld().spawn(mirror(p.getLocation()), ArmorStand.class, s -> {
                    s.setGravity(false);
                    s.setInvulnerable(true);
                    s.setPersistent(false);
                    s.setArms(true);
                    s.setBasePlate(false);
                    s.setGlowing(true);
                    s.addScoreboardTag("ch_gimmick");
                    if (s.getEquipment() != null) {
                        s.getEquipment().setHelmet(head);
                        s.getEquipment().setChestplate(new ItemStack(Material.LEATHER_CHESTPLATE));
                    }
                });
                shadow.put(p.getUniqueId(), a);
            }
            roll();
            title(r, "&8거울 무덤", "");
            sound(r, Sound.BLOCK_BELL_RESONATE, 0.6f);
        }

        private Location mirror(Location l) {
            Location m = l.clone();
            if (axisX) m.setX(2 * c.getX() - l.getX());
            else m.setZ(2 * c.getZ() - l.getZ());
            m.setY(y + 1);
            m.setYaw(axisX ? -l.getYaw() : 180 - l.getYaw());
            return m;
        }

        private void roll() {
            for (Location l : traps) blocks.restore(l);
            traps.clear();
            World w = c.getWorld();
            for (int dx = -R; dx <= R; dx++)
                for (int dz = -R; dz <= R; dz++) {
                    if (dx * dx + dz * dz > R * R || rnd.nextInt(100) >= 32) continue;
                    Block b = w.getBlockAt(c.getBlockX() + dx, y, c.getBlockZ() + dz);
                    if (!b.getType().isSolid() || !b.getRelative(0, 1, 0).getType().isAir()) continue;
                    blocks.set(b.getLocation(), Material.MAGMA_BLOCK);
                    traps.add(b.getLocation());
                }
        }

        @Override
        public String label() {
            return "거울 무덤 " + done + "/" + CHECKS;
        }

        @Override
        public boolean tick(RaidService.Run r, long now) {
            for (Map.Entry<UUID, ArmorStand> e : shadow.entrySet()) {
                Player p = Bukkit.getPlayer(e.getKey());
                ArmorStand a = e.getValue();
                if (p == null || p.isDead() || p.getGameMode() == GameMode.SPECTATOR) {
                    a.setInvisible(true);
                    continue;
                }
                a.teleport(mirror(p.getLocation()));
            }
            long t = now - start;
            if (t >= FIRST + GAP * done) {
                done++;
                sound(r, Sound.BLOCK_BELL_USE, 0.5f);
                for (Player p : r.alive()) {
                    ArmorStand a = shadow.get(p.getUniqueId());
                    if (a == null) continue;
                    Location under = a.getLocation().getBlock().getLocation().subtract(0, 1, 0);
                    under.setY(y);
                    if (traps.contains(under)) {
                        anyDied = true;
                        a.getWorld().spawnParticle(Particle.LAVA, a.getLocation(), 12, 0.3, 0.3, 0.3, 0);
                        kill(plugin, p, "");
                    }
                }
                if (done >= CHECKS) return false;
                roll();
            }
            return true;
        }

        @Override
        public void end(RaidService.Run r, boolean cleanup) {
            for (ArmorStand a : shadow.values()) a.remove();
            blocks.restoreAll();
            if (cleanup) return;
            if (!anyDied) {
                title(r, "&a그림자를 지켰어요!", "&e장군이 쓰러졌어요 · 지금 공격하세요!");
                stun(r, 6000);
            } else title(r, "&7무덤이 닫혔어요", "");
        }
    }

    // ================================================================ 봉인 비석

    static final class Stones implements Gimmick {
        private final CHPlay plugin;
        private final long start;
        private static final int N = 5;
        private static final long SHOW = 1300, LAST = 25000;
        private static final Material[] CANDLE = {Material.RED_CANDLE, Material.BLUE_CANDLE, Material.LIME_CANDLE, Material.YELLOW_CANDLE, Material.WHITE_CANDLE};
        private static final Color[] COL = {Color.RED, Color.BLUE, Color.LIME, Color.YELLOW, Color.WHITE};
        private final WitherGimmicks.Blocks blocks = new WitherGimmicks.Blocks();
        private final List<Location> spots = new ArrayList<>();
        /** 자리 → 비석(색) */
        private final int[] at = new int[N];
        private final List<Integer> order = new ArrayList<>();
        private final Set<Integer> broken = new HashSet<>();
        private int stage, cur, shown = -1;
        private long playAt;
        private boolean ok;
        private final Random rnd = new Random();

        Stones(CHPlay plugin, RaidService.Run r) {
            this.plugin = plugin;
            this.start = System.currentTimeMillis();
            Location c = r.def.bossAt;
            double base = rnd.nextDouble() * Math.PI * 2;
            for (int i = 0; i < N; i++) {
                double a = base + Math.PI * 2 * i / N;
                spots.add(ground(c, Math.cos(a) * 8, Math.sin(a) * 8).getBlock().getLocation());
                at[i] = i;
                order.add(i);
            }
            Collections.shuffle(order, rnd);
            build();
            title(r, "&8봉인 비석", "");
            sound(r, Sound.BLOCK_RESPAWN_ANCHOR_CHARGE, 0.6f);
        }

        private void build() {
            for (int i = 0; i < N; i++) {
                Location l = spots.get(i);
                blocks.restore(l.clone().add(0, 1, 0));
                blocks.restore(l);
                int s = at[i];
                if (broken.contains(s)) continue;
                blocks.set(l, Material.CHISELED_DEEPSLATE);
                blocks.set(l.clone().add(0, 1, 0), CANDLE[s]);
                Block cb = l.clone().add(0, 1, 0).getBlock();
                if (cb.getBlockData() instanceof Candle cd) {
                    cd.setCandles(3);
                    cd.setLit(true);
                    cb.setBlockData(cd, false);
                }
            }
        }

        private int spotOf(int stone) {
            for (int i = 0; i < N; i++) if (at[i] == stone) return i;
            return -1;
        }

        @Override
        public String label() {
            if (stage < 2) return "봉인 비석";
            return "봉인 비석 · " + Math.max(0, (playAt + LAST - System.currentTimeMillis()) / 1000 + 1) + "초";
        }

        @Override
        public boolean tick(RaidService.Run r, long now) {
            long t = now - start;
            if (stage == 0) {
                int i = (int) ((t - 1500) / SHOW);
                if (t >= 1500 && i < N) {
                    Location l = spots.get(spotOf(order.get(i))).clone().add(0.5, 1.5, 0.5);
                    l.getWorld().spawnParticle(Particle.SOUL, l, 6, 0.2, 0.4, 0.2, 0.02);
                    if (i != shown) {
                        shown = i;
                        l.getWorld().playSound(l, Sound.BLOCK_NOTE_BLOCK_CHIME, 0.2f, 0.7f + i * 0.15f);
                        dust(l.clone().add(0, 1, 0), COL[order.get(i)], 15);
                    }
                }
                if (t >= 1500 + SHOW * N + 1000) {
                    stage = 1;
                    // 자리 섞기
                    List<Integer> s = new ArrayList<>();
                    for (int k = 0; k < N; k++) s.add(k);
                    do Collections.shuffle(s, rnd); while (same(s));
                    for (int k = 0; k < N; k++) at[k] = s.get(k);
                    for (Location l : spots) l.getWorld().spawnParticle(Particle.LARGE_SMOKE, l.clone().add(0.5, 1, 0.5), 20, 0.4, 0.6, 0.4, 0.02);
                    build();
                    sound(r, Sound.BLOCK_GRINDSTONE_USE, 0.6f);
                    stage = 2;
                    playAt = now;
                }
                return true;
            }
            if (ok) return false;
            if (now - playAt >= LAST) {
                List<Player> a = r.alive();
                if (!a.isEmpty()) kill(plugin, a.get(rnd.nextInt(a.size())), "");
                return false;
            }
            return true;
        }

        private boolean same(List<Integer> s) {
            for (int k = 0; k < N; k++) if (s.get(k) == at[k]) return true;
            return false;
        }

        @Override
        public boolean onClickBlock(RaidService.Run r, Player p, Block b) {
            Location l = b.getLocation();
            int spot = spots.indexOf(l);
            if (spot < 0) spot = spots.indexOf(l.clone().subtract(0, 1, 0));
            if (spot < 0) return false;
            int stone = at[spot];
            if (stage < 2 || broken.contains(stone)) return true;
            if (order.get(cur) != stone) {
                kill(plugin, p, "");
                return true;
            }
            broken.add(stone);
            cur++;
            Location sl = spots.get(spot);
            blocks.restore(sl.clone().add(0, 1, 0));
            blocks.restore(sl);
            sl.getWorld().spawnParticle(Particle.SOUL_FIRE_FLAME, sl.clone().add(0.5, 1, 0.5), 20, 0.3, 0.4, 0.3, 0.03);
            sl.getWorld().playSound(sl, Sound.BLOCK_DEEPSLATE_BREAK, 0.2f, 0.8f);
            if (cur >= N) ok = true;
            return true;
        }

        @Override
        public void end(RaidService.Run r, boolean cleanup) {
            blocks.restoreAll();
            if (cleanup) return;
            if (ok) {
                title(r, "&a봉인이 풀렸어요!", "&e장군이 쓰러졌어요 · 지금 공격하세요!");
                stun(r, 7000);
            } else title(r, "&7비석이 무너졌어요", "");
        }
    }

    // ================================================================ 장군의 체스판

    static final class Chess implements Gimmick {
        private final CHPlay plugin;
        private static final int N = 8, T = 2, ROUNDS = 6;
        private static final long MOVE = 600, WARN = 2000, STRIKE = 3000, GAP = 3600;
        private final int ox, oz, y;
        private final World w;
        /** 0 룩 · 1 비숍 · 2 나이트 (순서는 매번 달라요) */
        private final int[] cycle = {0, 1, 2};
        private int round, bx, bz;
        private long roundAt;
        private boolean warned, hit, anyDied;
        private final Random rnd = new Random();

        Chess(CHPlay plugin, RaidService.Run r) {
            this.plugin = plugin;
            Location c = r.def.bossAt;
            w = c.getWorld();
            ox = c.getBlockX() - N * T / 2;
            oz = c.getBlockZ() - N * T / 2;
            y = c.getBlockY() - 1;
            List<Integer> l = new ArrayList<>(List.of(0, 1, 2));
            Collections.shuffle(l, rnd);
            for (int i = 0; i < 3; i++) cycle[i] = l.get(i);
            for (Player p : r.online()) paint(p, false);
            title(r, "&8장군의 체스판", "");
            sound(r, Sound.ENTITY_WITHER_SKELETON_AMBIENT, 0.6f);
            next(r, System.currentTimeMillis() + 1500);
        }

        private void paint(Player p, boolean real) {
            BlockData a = Material.WHITE_CONCRETE.createBlockData(), b = Material.BLACK_CONCRETE.createBlockData();
            for (int x = 0; x < N * T; x++)
                for (int z = 0; z < N * T; z++) {
                    Location l = new Location(w, ox + x, y, oz + z);
                    p.sendBlockChange(l, real ? l.getBlock().getBlockData() : ((x / T + z / T) % 2 == 0 ? a : b));
                }
        }

        private void next(RaidService.Run r, long at) {
            round++;
            roundAt = at;
            warned = false;
            hit = false;
            bx = rnd.nextInt(N);
            bz = rnd.nextInt(N);
        }

        private Set<Long> attacked() {
            int piece = cycle[(round - 1) % 3];
            Set<Long> s = new HashSet<>();
            if (piece == 0) {
                for (int i = 0; i < N; i++) {
                    s.add(key(i, bz));
                    s.add(key(bx, i));
                }
            } else if (piece == 1) {
                for (int d = -N; d <= N; d++) {
                    s.add(key(bx + d, bz + d));
                    s.add(key(bx + d, bz - d));
                }
            } else {
                int[][] m = {{1, 2}, {2, 1}, {-1, 2}, {-2, 1}, {1, -2}, {2, -1}, {-1, -2}, {-2, -1}};
                for (int[] k : m) s.add(key(bx + k[0], bz + k[1]));
            }
            s.removeIf(k -> {
                int x = (int) (k >> 16), z = (int) (k & 0xFFFF) - 0x8000;
                return x - 0x8000 < 0 || z < 0 || x - 0x8000 >= N || z >= N;
            });
            s.remove(key(bx, bz));
            return s;
        }

        private static long key(int x, int z) {
            return ((long) (x + 0x8000) << 16) | (z + 0x8000);
        }

        private Location tileCenter(int x, int z) {
            return new Location(w, ox + x * T + T / 2.0, y + 1, oz + z * T + T / 2.0);
        }

        @Override
        public String label() {
            return "장군의 체스판 " + round + "/" + ROUNDS;
        }

        @Override
        public boolean tick(RaidService.Run r, long now) {
            long t = now - roundAt;
            if (t < 0) return true;
            if (t >= MOVE && r.boss != null && r.boss.isValid() && r.boss.getLocation().distanceSquared(tileCenter(bx, bz)) > 1) {
                Location to = tileCenter(bx, bz);
                to.setDirection(r.def.bossAt.toVector().subtract(to.toVector()).setY(0).add(new org.bukkit.util.Vector(0.01, 0, 0)));
                r.boss.teleport(to);
                to.getWorld().spawnParticle(Particle.LARGE_SMOKE, to, 20, 0.4, 0.8, 0.4, 0.02);
                to.getWorld().playSound(to, Sound.ENTITY_ENDERMAN_TELEPORT, 0.2f, 0.6f);
            }
            // 처음 한 바퀴(3번)만 공격할 칸을 미리 보여줘요
            if (!warned && t >= WARN && round <= 3) {
                warned = true;
                for (long k : attacked()) {
                    int x = (int) (k >> 16) - 0x8000, z = (int) (k & 0xFFFF) - 0x8000;
                    dust(tileCenter(x, z).add(0, 0.2, 0), Color.RED, 8);
                }
            }
            if (!hit && t >= STRIKE) {
                hit = true;
                Set<Long> s = attacked();
                for (long k : s) {
                    int x = (int) (k >> 16) - 0x8000, z = (int) (k & 0xFFFF) - 0x8000;
                    Location l = tileCenter(x, z);
                    l.getWorld().spawnParticle(Particle.SWEEP_ATTACK, l.clone().add(0, 0.5, 0), 2, 0.4, 0.2, 0.4, 0);
                }
                sound(r, Sound.ENTITY_PLAYER_ATTACK_SWEEP, 0.6f);
                for (Player p : r.alive()) {
                    Location l = p.getLocation();
                    int x = Math.floorDiv(l.getBlockX() - ox, T), z = Math.floorDiv(l.getBlockZ() - oz, T);
                    boolean out = x < 0 || z < 0 || x >= N || z >= N;
                    if (out || s.contains(key(x, z))) {
                        anyDied = true;
                        kill(plugin, p, "");
                    }
                }
            }
            if (t >= GAP) {
                if (round >= ROUNDS || r.alive().isEmpty()) return false;
                next(r, now);
            }
            return true;
        }

        @Override
        public void end(RaidService.Run r, boolean cleanup) {
            for (Player p : r.online()) paint(p, true);
            if (r.boss != null && r.boss.isValid()) r.boss.teleport(r.def.bossAt);
            if (cleanup) return;
            if (!anyDied) {
                title(r, "&a장군의 수를 읽었어요!", "&e장군이 쓰러졌어요 · 지금 공격하세요!");
                stun(r, 6000);
            } else title(r, "&7대국이 끝났어요", "");
        }
    }
}
