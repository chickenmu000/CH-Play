package com.ch.play.raid;

import com.ch.play.CHPlay;
import com.ch.play.Text;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.*;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.*;

import static com.ch.play.raid.RaidGimmicks.*;

/**
 * 멸망의 위더 기믹 (머리 쓰는 기믹)
 *  order — 세 머리의 명령: 색·번호 순서를 외워서 정해진 사람이 정해진 색 발판을 순서대로 밟기
 *  trust — 거짓 해골: 믿을 머리의 해골만 쳐내기 (믿지 말 머리의 해골을 치면 즉사)
 *  totem — 토템 숫자: 토템 숫자 합을 정확히 맞추기 (한 사람당 하나, 넘치면 부순 사람 즉사)
 *  chain — 얽힌 사슬: 꼬인 사슬을 12초 안에 풀기 (길이 6~12칸 유지)
 */
final class WitherGimmicks {

    private WitherGimmicks() {}

    static final String[] CN = {"&c빨강", "&9파랑", "&a초록"};
    static final Material[] WOOL = {Material.RED_WOOL, Material.BLUE_WOOL, Material.LIME_WOOL};
    static final Color[] COL = {Color.RED, Color.fromRGB(60, 110, 255), Color.LIME};

    /**
     * 바꾼 블록 되돌리기.
     * 서버가 갑자기 꺼져도 다음에 켤 때 원래대로 돌리려고 바꾼 블록을 파일에도 적어둬요 (raid-blocks.yml)
     */
    static final class Blocks {
        final Map<Location, BlockData> before = new LinkedHashMap<>();

        /** 모든 기믹이 바꾼 블록 (위치 → 원래 블록) */
        static final Map<String, String> JOURNAL = new LinkedHashMap<>();
        static boolean dirty;

        static String key(Location l) {
            return l.getWorld().getName() + "," + l.getBlockX() + "," + l.getBlockY() + "," + l.getBlockZ();
        }

        void set(Location l, Material m) {
            Block b = l.getBlock();
            Location k = b.getLocation();
            if (!before.containsKey(k)) {
                before.put(k, b.getBlockData());
                JOURNAL.putIfAbsent(key(k), b.getBlockData().getAsString());
                dirty = true;
            }
            b.setType(m, false);
        }

        void restore(Location l) {
            BlockData d = before.remove(l);
            if (d != null) {
                l.getBlock().setBlockData(d, false);
                JOURNAL.remove(key(l));
                dirty = true;
            }
        }

        void restoreAll() {
            for (Location l : new ArrayList<>(before.keySet())) restore(l);
        }

        static void flush(java.io.File file) {
            if (!dirty) return;
            dirty = false;
            try {
                if (JOURNAL.isEmpty()) {
                    if (file.exists()) file.delete();
                    return;
                }
                org.bukkit.configuration.file.YamlConfiguration y = new org.bukkit.configuration.file.YamlConfiguration();
                List<String> l = new ArrayList<>();
                for (Map.Entry<String, String> e : JOURNAL.entrySet()) l.add(e.getKey() + "|" + e.getValue());
                y.set("blocks", l);
                y.save(file);
            } catch (Exception ignored) {
            }
        }

        /** 서버 켤 때: 지난번에 못 돌린 블록 되돌리기 */
        static int recover(java.io.File file) {
            if (!file.exists()) return 0;
            int n = 0;
            org.bukkit.configuration.file.YamlConfiguration y = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(file);
            for (String line : y.getStringList("blocks")) {
                try {
                    String[] kv = line.split("\\|", 2);
                    String[] p = kv[0].split(",");
                    World w = Bukkit.getWorld(p[0]);
                    if (w == null) continue;
                    w.getBlockAt(Integer.parseInt(p[1]), Integer.parseInt(p[2]), Integer.parseInt(p[3])).setBlockData(Bukkit.createBlockData(kv[1]), false);
                    n++;
                } catch (Exception ignored) {
                }
            }
            file.delete();
            return n;
        }
    }

    static TextDisplay tag(Location l, String text) {
        return l.getWorld().spawn(l, TextDisplay.class, e -> {
            e.setBillboard(Display.Billboard.CENTER);
            e.setPersistent(false);
            e.setBackgroundColor(Color.fromARGB(120, 0, 0, 0));
            e.text(Text.c(text));
        });
    }

    static void stun(RaidService.Run r, long ms) {
        r.stunUntil = System.currentTimeMillis() + ms;
    }

    static void dust(Location l, Color c, int n) {
        l.getWorld().spawnParticle(Particle.DUST, l, n, 0.3, 0.3, 0.3, 0, new Particle.DustOptions(c, 1.6f));
    }

    // ================================================================ 세 머리의 명령

    static final class Order implements Gimmick {
        private final CHPlay plugin;
        private final long start;
        private final Blocks blocks = new Blocks();
        private final Map<Location, Integer> pad = new HashMap<>();
        private final List<UUID> who = new ArrayList<>();
        private final List<TextDisplay> tags = new ArrayList<>();
        private final List<int[]> seq = new ArrayList<>();
        private final Map<UUID, Integer> prev = new HashMap<>();
        private static final long INTRO = 2500, STEP = 1100;
        private long execAt = -1, stepAt;
        private int cur;
        private boolean done, failed;
        private final Random rnd = new Random();

        Order(CHPlay plugin, RaidService.Run r) {
            this.plugin = plugin;
            this.start = System.currentTimeMillis();
            Location c = r.def.bossAt;
            double base = rnd.nextDouble() * Math.PI * 2;
            for (int k = 0; k < 3; k++) {
                double a = base + Math.PI * 2 * k / 3;
                Location g = ground(c, Math.cos(a) * 8, Math.sin(a) * 8).getBlock().getLocation().subtract(0, 1, 0);
                for (int dx = -1; dx <= 1; dx++)
                    for (int dz = -1; dz <= 1; dz++) {
                        Location l = g.clone().add(dx, 0, dz);
                        blocks.set(l, WOOL[k]);
                        pad.put(l, k);
                    }
            }
            List<Player> a = r.alive();
            Collections.shuffle(a);
            for (int i = 0; i < a.size(); i++) {
                Player p = a.get(i);
                who.add(p.getUniqueId());
                int num = i + 1;
                TextDisplay td = tag(p.getLocation().add(0, 2.3, 0), "&e&l" + num + "번");
                td.setTeleportDuration(3);
                tags.add(td);
            }
            int n = who.size();
            int len = Math.min(9, 5 + n);
            int[] last = {-1, -1};
            for (int i = 0; i < len; i++) {
                int pi, col;
                do {
                    pi = rnd.nextInt(n);
                    col = rnd.nextInt(3);
                } while (pi == last[0] && col == last[1]);
                seq.add(new int[]{pi, col});
                last = new int[]{pi, col};
            }
            title(r, "&5세 머리의 명령", "");
            sound(r, Sound.ENTITY_WITHER_AMBIENT, 0.7f);
        }

        @Override
        public String label() {
            if (execAt < 0) return "세 머리의 명령";
            return "세 머리의 명령 " + cur + "/" + seq.size() + " · " + Math.max(0, (stepAt + 6000 - System.currentTimeMillis()) / 1000 + 1) + "초";
        }

        private int padUnder(Player p) {
            Integer k = pad.get(p.getLocation().subtract(0, 0.2, 0).getBlock().getLocation());
            return k == null ? -1 : k;
        }

        @Override
        public boolean tick(RaidService.Run r, long now) {
            for (int i = 0; i < who.size(); i++) {
                Player p = Bukkit.getPlayer(who.get(i));
                TextDisplay td = tags.get(i);
                if (p == null || p.isDead() || p.getGameMode() == GameMode.SPECTATOR) {
                    if (td.isValid()) td.remove();
                    continue;
                }
                if (td.isValid() && td.getWorld() == p.getWorld()) td.teleport(p.getLocation().add(0, 2.3, 0));
            }
            long t = now - start;
            if (execAt < 0) {
                int i = (int) ((t - INTRO) / STEP);
                if (t >= INTRO && i < seq.size() && (t - INTRO) % STEP < 250) {
                    int[] s = seq.get(i);
                    for (Player p : r.online())
                        p.showTitle(net.kyori.adventure.title.Title.title(Text.c("&f&l" + (s[0] + 1) + "번 &7→ " + CN[s[1]]), Text.c("&8" + (i + 1) + "/" + seq.size()),
                                net.kyori.adventure.title.Title.Times.times(java.time.Duration.ZERO, java.time.Duration.ofMillis(800), java.time.Duration.ofMillis(150))));
                    if (r.boss != null) dust(r.boss.getEyeLocation().add(0, 0.6, 0), COL[s[1]], 25);
                    sound(r, Sound.BLOCK_NOTE_BLOCK_BELL, 0.8f + s[1] * 0.3f);
                }
                if (t >= INTRO + STEP * seq.size() + 500) {
                    execAt = now;
                    stepAt = now;
                    for (Player p : r.alive()) prev.put(p.getUniqueId(), padUnder(p));
                    title(r, "&e시작!", "");
                    skipDead(r);
                }
                return true;
            }
            if (cur >= seq.size() || r.alive().isEmpty()) {
                done = cur >= seq.size();
                return false;
            }
            for (Player p : r.alive()) {
                int k = padUnder(p);
                Integer pv = prev.put(p.getUniqueId(), k);
                if (k < 0 || (pv != null && pv == k)) continue;
                int[] s = seq.get(cur);
                UUID want = who.get(s[0]);
                if (p.getUniqueId().equals(want) && k == s[1]) {
                    cur++;
                    stepAt = now;
                    dust(p.getLocation().add(0, 1, 0), COL[k], 20);
                    sound(r, Sound.BLOCK_NOTE_BLOCK_CHIME, 0.9f + cur * 0.08f);
                    skipDead(r);
                } else {
                    failed = true;
                    kill(plugin, p, p.getUniqueId().equals(want) ? "색이 틀렸어요!" : "내 차례가 아니에요!");
                }
            }
            if (cur < seq.size() && now - stepAt > 6000) {
                Player p = Bukkit.getPlayer(who.get(seq.get(cur)[0]));
                if (p != null) kill(plugin, p, "차례를 놓쳤어요!");
                failed = true;
                cur++;
                stepAt = now;
                skipDead(r);
            }
            return true;
        }

        private void skipDead(RaidService.Run r) {
            List<Player> a = r.alive();
            while (cur < seq.size()) {
                Player p = Bukkit.getPlayer(who.get(seq.get(cur)[0]));
                if (p != null && a.contains(p)) break;
                cur++;
            }
        }

        @Override
        public void end(RaidService.Run r, boolean cleanup) {
            blocks.restoreAll();
            for (TextDisplay t : tags) t.remove();
            if (cleanup) return;
            if (done && !failed) {
                title(r, "&a명령을 모두 따랐어요!", "&e위더가 쓰러졌어요 · 지금 공격하세요!");
                stun(r, 7000);
            } else title(r, "&7명령이 끝났어요", "");
        }
    }

    // ================================================================ 거짓 해골

    static final class Trust implements Gimmick {
        private final CHPlay plugin;
        private static final int ROUNDS = 3;
        private static final long ANNOUNCE = 2500, FIRE = 6000, GAP = 1500;
        private int round;
        private long roundAt;
        private final Set<Integer> trusted = new HashSet<>();
        private final Map<Interaction, Skull> skulls = new HashMap<>();
        private long nextSpawn;
        private final Random rnd = new Random();
        private boolean hurtAny;

        private record Skull(int color, UUID target, BlockDisplay look) {}

        Trust(CHPlay plugin, RaidService.Run r) {
            this.plugin = plugin;
            title(r, "&5거짓 해골", "");
            sound(r, Sound.ENTITY_WITHER_AMBIENT, 1.2f);
            next(r, System.currentTimeMillis() + 1500);
        }

        private void next(RaidService.Run r, long at) {
            round++;
            roundAt = at;
            trusted.clear();
            // 판마다 거짓말하는 머리가 바뀌어요 (마지막 판은 둘). 아무것도 알려주지 않아요
            int liar = rnd.nextInt(3);
            int liar2 = round == ROUNDS ? (liar + 1 + rnd.nextInt(2)) % 3 : liar;
            for (int i = 0; i < 3; i++) if (i != liar && i != liar2) trusted.add(i);
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                for (Player p : r.online())
                    p.showTitle(net.kyori.adventure.title.Title.title(Text.c("&f" + round + "판"), Text.c(""),
                            net.kyori.adventure.title.Title.Times.times(java.time.Duration.ZERO, java.time.Duration.ofMillis(1200), java.time.Duration.ofMillis(200))));
                sound(r, Sound.ENTITY_WITHER_HURT, 0.6f);
            }, Math.max(1, (at - System.currentTimeMillis()) / 50));
            nextSpawn = at + ANNOUNCE;
        }

        @Override
        public String label() {
            return "거짓 해골 " + round + "/" + ROUNDS;
        }

        private Location head(RaidService.Run r, int c) {
            Location b = r.boss != null && r.boss.isValid() ? r.boss.getEyeLocation() : r.def.bossAt.clone().add(0, 3, 0);
            Vector side = b.getDirection().setY(0);
            if (side.lengthSquared() < 0.01) side = new Vector(1, 0, 0);
            side = new Vector(-side.getZ(), 0, side.getX()).normalize();
            return b.clone().add(side.multiply((c - 1) * 1.4)).add(0, c == 1 ? 0.6 : 0, 0);
        }

        @Override
        public boolean tick(RaidService.Run r, long now) {
            long t = now - roundAt;
            if (t >= ANNOUNCE && t < ANNOUNCE + FIRE && now >= nextSpawn) {
                nextSpawn = now + Math.max(350, 900 - r.alive().size() * 120L);
                List<Player> a = r.alive();
                if (!a.isEmpty()) spawn(r, rnd.nextInt(3), a.get(rnd.nextInt(a.size())));
            }
            for (Iterator<Map.Entry<Interaction, Skull>> it = skulls.entrySet().iterator(); it.hasNext(); ) {
                Map.Entry<Interaction, Skull> e = it.next();
                Interaction hit = e.getKey();
                Skull s = e.getValue();
                Player tg = Bukkit.getPlayer(s.target());
                if (!hit.isValid() || tg == null || tg.isDead() || tg.getGameMode() == GameMode.SPECTATOR) {
                    hit.remove();
                    s.look().remove();
                    it.remove();
                    continue;
                }
                Location goal = tg.getLocation().add(0, 1.1, 0);
                Vector d = goal.toVector().subtract(hit.getLocation().toVector());
                if (d.lengthSquared() < 1.2) {
                    if (trusted.contains(s.color())) {
                        hurt(tg, 0.5);
                        hurtAny = true;
                        tg.getWorld().spawnParticle(Particle.EXPLOSION, goal, 1);
                        tg.getWorld().playSound(goal, Sound.ENTITY_WITHER_SHOOT, 0.2f, 0.8f);
                    } else {
                        dust(goal, COL[s.color()], 10);
                    }
                    hit.remove();
                    s.look().remove();
                    it.remove();
                    continue;
                }
                d.normalize().multiply(0.65);
                Location nl = hit.getLocation().add(d);
                hit.teleport(nl);
                s.look().teleport(nl.clone().add(0, 0.2, 0));
                dust(nl.clone().add(0, 0.3, 0), COL[s.color()], 1);
                if (trusted.contains(s.color())) nl.getWorld().spawnParticle(Particle.SMOKE, nl.clone().add(0, 0.2, 0), 2, 0.05, 0.05, 0.05, 0);
            }
            if (t >= ANNOUNCE + FIRE && skulls.isEmpty() && t >= ANNOUNCE + FIRE + GAP) {
                if (round >= ROUNDS || r.alive().isEmpty()) return false;
                next(r, now);
            }
            return true;
        }

        private void spawn(RaidService.Run r, int c, Player target) {
            Location at = head(r, c);
            World w = at.getWorld();
            BlockDisplay look = w.spawn(at.clone().add(0, 0.2, 0), BlockDisplay.class, e -> {
                e.setBlock(Material.WITHER_SKELETON_SKULL.createBlockData());
                e.setTransformation(new Transformation(new Vector3f(-0.35f, -0.35f, -0.35f), new AxisAngle4f(), new Vector3f(0.7f, 0.7f, 0.7f), new AxisAngle4f()));
                e.setPersistent(false);
                e.setGlowing(true);
                e.setGlowColorOverride(COL[c]);
                e.setTeleportDuration(5);
                e.setBrightness(new Display.Brightness(15, 15));
            });
            Interaction hit = w.spawn(at, Interaction.class, e -> {
                e.setInteractionWidth(0.9f);
                e.setInteractionHeight(0.9f);
                e.setPersistent(false);
                e.setResponsive(true);
            });
            boolean real = trusted.contains(c);
            if (real) w.playSound(at, Sound.ENTITY_WITHER_SHOOT, 0.2f, 1.1f);
            else look.setTransformation(new Transformation(new Vector3f(-0.35f, 0.35f, -0.35f), new AxisAngle4f((float) Math.PI, 1, 0, 0), new Vector3f(0.7f, 0.7f, 0.7f), new AxisAngle4f()));
            skulls.put(hit, new Skull(c, target.getUniqueId(), look));
        }

        @Override
        public boolean onPreAttack(RaidService.Run r, Player p, Entity target) {
            if (!(target instanceof Interaction it)) return false;
            Skull s = skulls.remove(it);
            if (s == null) return false;
            it.remove();
            s.look().remove();
            if (trusted.contains(s.color())) {
                p.getWorld().spawnParticle(Particle.CRIT, it.getLocation(), 12, 0.2, 0.2, 0.2, 0.2);
                p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_ATTACK_CRIT, 0.2f, 1.2f);
            } else {
                kill(plugin, p, "가짜 해골이었어요!");
            }
            return true;
        }

        @Override
        public void end(RaidService.Run r, boolean cleanup) {
            for (Map.Entry<Interaction, Skull> e : skulls.entrySet()) {
                e.getKey().remove();
                e.getValue().look().remove();
            }
            skulls.clear();
            if (!cleanup) {
                title(r, hurtAny ? "&7해골 폭풍이 끝났어요" : "&a완벽하게 가려냈어요!", hurtAny ? "" : "&e위더가 쓰러졌어요 · 지금 공격하세요!");
                if (!hurtAny) stun(r, 6000);
            }
        }
    }

    // ================================================================ 토템 숫자

    static final class Totem implements Gimmick {
        private final CHPlay plugin;
        private final long start;
        private static final long LAST = 20000;
        private final Blocks blocks = new Blocks();
        private final Map<Location, Integer> value = new LinkedHashMap<>();
        private final Map<Location, Location> baseOf = new HashMap<>();
        private final Map<Location, TextDisplay> labels = new HashMap<>();
        private final Set<UUID> broke = new HashSet<>();
        private final int target;
        private int sum;
        private boolean ok;
        private final Random rnd = new Random();

        Totem(CHPlay plugin, RaidService.Run r) {
            this.plugin = plugin;
            this.start = System.currentTimeMillis();
            int n = Math.max(1, r.alive().size());
            Location c = r.def.bossAt;
            double base = rnd.nextDouble() * Math.PI * 2;
            List<Integer> nums = new ArrayList<>();
            for (int i = 1; i <= 9; i++) nums.add(i);
            Collections.shuffle(nums);
            List<Location> locs = new ArrayList<>();
            for (int i = 0; i < 5; i++) {
                double a = base + Math.PI * 2 * i / 5;
                Location l = ground(c, Math.cos(a) * 8, Math.sin(a) * 8).getBlock().getLocation();
                blocks.set(l, Material.CRYING_OBSIDIAN);
                blocks.set(l.clone().add(0, 1, 0), Material.WITHER_SKELETON_SKULL);
                int v = nums.get(i);
                value.put(l, v);
                baseOf.put(l, l);
                baseOf.put(l.clone().add(0, 1, 0), l);
                locs.add(l);
                labels.put(l, tag(l.clone().add(0.5, 2.6, 0.5), "&f&l" + v));
            }
            // 정답: 사람 수보다 적거나 같은 개수 (1~3개)
            int k = Math.min(n, 2 + rnd.nextInt(2));
            List<Integer> pick = new ArrayList<>(nums.subList(0, 5));
            Collections.shuffle(pick);
            int t = 0;
            for (int i = 0; i < k; i++) t += pick.get(i);
            this.target = t;
            title(r, "&5토템 숫자", "&e" + target);
            sound(r, Sound.BLOCK_BEACON_ACTIVATE, 0.7f);
        }

        @Override
        public String label() {
            long left = Math.max(0, (LAST - (System.currentTimeMillis() - start)) / 1000 + 1);
            return "토템 합 " + sum + " / " + target + " · " + left + "초";
        }

        @Override
        public boolean onClickBlock(RaidService.Run r, Player p, Block b) {
            Location base = baseOf.get(b.getLocation());
            if (base == null) return false;
            Integer v = value.get(base);
            if (v == null) return true;
            if (broke.contains(p.getUniqueId())) {
                return true;
            }
            broke.add(p.getUniqueId());
            value.remove(base);
            blocks.restore(base.clone().add(0, 1, 0));
            blocks.restore(base);
            TextDisplay td = labels.remove(base);
            if (td != null) td.remove();
            base.getWorld().spawnParticle(Particle.SOUL, base.clone().add(0.5, 1, 0.5), 15, 0.3, 0.4, 0.3, 0.02);
            if (sum + v > target) {
                kill(plugin, p, "합이 넘쳤어요! (" + (sum + v) + " > " + target + ")");
                return true;
            }
            sum += v;
            sound(r, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.8f + sum * 0.03f);
            if (sum == target) ok = true;
            return true;
        }

        @Override
        public boolean tick(RaidService.Run r, long now) {
            if (ok) return false;
            if (now - start >= LAST) {
                boolean anyNone = false;
                for (Player p : r.alive())
                    if (!broke.contains(p.getUniqueId())) {
                        anyNone = true;
                        kill(plugin, p, "합이 모자랐어요!");
                    }
                if (!anyNone) for (Player p : r.alive()) hurt(p, 0.5);
                return false;
            }
            return true;
        }

        @Override
        public void end(RaidService.Run r, boolean cleanup) {
            blocks.restoreAll();
            for (TextDisplay t : labels.values()) t.remove();
            labels.clear();
            if (cleanup) return;
            if (ok) {
                title(r, "&a정확히 " + target + "!", "&e위더가 쓰러졌어요 · 지금 공격하세요!");
                stun(r, 6000);
            } else title(r, "&c토템이 터졌어요", "");
        }
    }

    // ================================================================ 얽힌 사슬

    static final class Chain implements Gimmick {
        private final CHPlay plugin;
        private final long start;
        private static final long PREP = 2500, LAST = 12000;
        private static final double MIN = 6, MAX = 12;
        /** 짝: b 가 null 이면 보스와 묶여요 */
        private final List<UUID[]> pairs = new ArrayList<>();
        private boolean ok = true;

        Chain(CHPlay plugin, RaidService.Run r) {
            this.plugin = plugin;
            this.start = System.currentTimeMillis();
            List<Player> a = r.alive();
            Collections.shuffle(a);
            Location c = r.def.bossAt;
            double base = new Random().nextDouble() * Math.PI;
            // 짝끼리 마주 보게 + 짝 사이 선이 서로 엇갈리게 세워요
            for (int i = 0; i < a.size(); i += 2) {
                Player p = a.get(i);
                Player q = i + 1 < a.size() ? a.get(i + 1) : null;
                double ang = base + (i / 2) * Math.PI / 2;
                put(p, ground(c, Math.cos(ang) * 4.5, Math.sin(ang) * 4.5), c);
                if (q != null) put(q, ground(c, -Math.cos(ang) * 4.5, -Math.sin(ang) * 4.5), c);
                pairs.add(new UUID[]{p.getUniqueId(), q == null ? null : q.getUniqueId()});
            }
            title(r, "&5얽힌 사슬", "");
            sound(r, Sound.BLOCK_CHAIN_PLACE, 0.6f);
        }

        private void put(Player p, Location l, Location c) {
            l.setDirection(c.toVector().subtract(l.toVector()));
            p.teleport(l);
            p.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, (int) (PREP / 50), 10, false, false, false));
        }

        private Location end(UUID id, RaidService.Run r) {
            if (id == null) return r.boss != null && r.boss.isValid() ? r.boss.getLocation() : r.def.bossAt;
            Player p = Bukkit.getPlayer(id);
            return p == null || p.isDead() || p.getGameMode() == GameMode.SPECTATOR ? null : p.getLocation();
        }

        @Override
        public String label() {
            long t = System.currentTimeMillis() - start;
            if (t < PREP) return "얽힌 사슬";
            return "얽힌 사슬 · " + Math.max(0, (PREP + LAST - t) / 1000 + 1) + "초";
        }

        @Override
        public boolean tick(RaidService.Run r, long now) {
            long t = now - start;
            List<Location[]> seg = new ArrayList<>();
            for (UUID[] pr : pairs) {
                Location a = end(pr[0], r), b = end(pr[1], r);
                seg.add(a == null || b == null ? null : new Location[]{a, b});
                if (a == null || b == null) continue;
                Vector d = b.toVector().subtract(a.toVector()).setY(0);
                double len = d.length();
                Color col = len < MIN || len > MAX ? Color.RED : Color.GRAY;
                if (len > 0.1) {
                    d.normalize();
                    for (double i = 0; i < len; i += 0.6)
                        a.getWorld().spawnParticle(Particle.DUST, a.clone().add(d.clone().multiply(i)).add(0, 1, 0), 1, 0, 0, 0, 0, new Particle.DustOptions(col, 1.1f));
                }
            }
            if (t < PREP + LAST) return true;
            Set<UUID> die = new HashSet<>();
            for (int i = 0; i < pairs.size(); i++) {
                Location[] s = seg.get(i);
                if (s == null) continue;
                double len = s[0].toVector().subtract(s[1].toVector()).setY(0).length();
                if (len < MIN || len > MAX) mark(die, pairs.get(i));
                for (int j = i + 1; j < pairs.size(); j++) {
                    Location[] o = seg.get(j);
                    if (o != null && cross(s[0], s[1], o[0], o[1])) {
                        mark(die, pairs.get(i));
                        mark(die, pairs.get(j));
                    }
                }
            }
            for (UUID id : die) {
                Player p = Bukkit.getPlayer(id);
                if (p != null) kill(plugin, p, "사슬이 꼬였거나 길이가 안 맞았어요!");
            }
            ok = die.isEmpty();
            return false;
        }

        private static void mark(Set<UUID> s, UUID[] pr) {
            for (UUID id : pr) if (id != null) s.add(id);
        }

        private static double side(double ax, double az, double bx, double bz, double cx, double cz) {
            return (bx - ax) * (cz - az) - (bz - az) * (cx - ax);
        }

        static boolean cross(Location a, Location b, Location c, Location d) {
            double d1 = side(c.getX(), c.getZ(), d.getX(), d.getZ(), a.getX(), a.getZ());
            double d2 = side(c.getX(), c.getZ(), d.getX(), d.getZ(), b.getX(), b.getZ());
            double d3 = side(a.getX(), a.getZ(), b.getX(), b.getZ(), c.getX(), c.getZ());
            double d4 = side(a.getX(), a.getZ(), b.getX(), b.getZ(), d.getX(), d.getZ());
            return ((d1 > 0 && d2 < 0) || (d1 < 0 && d2 > 0)) && ((d3 > 0 && d4 < 0) || (d3 < 0 && d4 > 0));
        }

        @Override
        public void end(RaidService.Run r, boolean cleanup) {
            if (cleanup) return;
            if (ok) {
                title(r, "&a사슬을 풀었어요!", "&e위더가 쓰러졌어요 · 지금 공격하세요!");
                stun(r, 6000);
            } else title(r, "&7사슬이 끊어졌어요", "");
        }
    }
}
