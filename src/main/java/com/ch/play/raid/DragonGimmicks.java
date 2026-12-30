package com.ch.play.raid;

import com.ch.play.CHPlay;
import com.ch.play.Text;
import org.bukkit.*;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.*;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.*;

import static com.ch.play.raid.RaidGimmicks.*;
import static com.ch.play.raid.WitherGimmicks.dust;
import static com.ch.play.raid.WitherGimmicks.tag;
import static com.ch.play.raid.WitherGimmicks.stun;

/**
 * 종말의 날개 엔더 드래곤 기믹 (머리 쓰는 기믹)
 *  eyes     — 눈 색깔 규칙: 보라 눈은 보면 즉사, 초록 눈은 2초 이상 봐야 해요 (마지막 판은 반대!)
 *  prophet  — 예언자의 지도: 한 사람만 안전한 칸을 3초 봐요. 말로 알려줘서 모두 안전한 칸(한 칸에 한 명)에 서기
 *  bomb     — 숨결 폭탄 돌리기: 모두 한 번씩 들고 마지막 사람이 드래곤에게 가져가기 (들었던 사람에겐 안 넘어가요)
 *  circuit  — 수정 회로 끄기: 수정을 치면 연결된 수정이 같이 켜지고 꺼져요. 25초 안에 모두 끄기
 */
final class DragonGimmicks {

    private DragonGimmicks() {}

    static final Color PURPLE = Color.fromRGB(170, 40, 255), GREEN = Color.fromRGB(60, 255, 90);

    // ================================================================ 눈 색깔 규칙

    static final class Eyes implements Gimmick {
        private final CHPlay plugin;
        private final long start;
        private static final long PREP = 3000, PHASE = 5000;
        private static final int PHASES = 3;
        private final List<Enderman> men = new ArrayList<>();
        private final List<TextDisplay> eyes = new ArrayList<>();
        private final boolean[] green;
        private int phase = -1;
        private final Map<UUID, Long> good = new HashMap<>(), bad = new HashMap<>();
        private final Random rnd = new Random();
        private boolean anyDied;

        Eyes(CHPlay plugin, RaidService.Run r) {
            this.plugin = plugin;
            this.start = System.currentTimeMillis();
            int n = 5;
            green = new boolean[n];
            Location c = r.def.bossAt;
            double base = rnd.nextDouble() * Math.PI * 2;
            for (int i = 0; i < n; i++) {
                double a = base + Math.PI * 2 * i / n;
                Location l = ground(c, Math.cos(a) * 11, Math.sin(a) * 11);
                l.setDirection(c.toVector().subtract(l.toVector()));
                Enderman e = l.getWorld().spawn(l, Enderman.class, m -> {
                    m.setAI(false);
                    m.setInvulnerable(true);
                    m.setSilent(true);
                    m.setPersistent(false);
                    m.setRemoveWhenFarAway(false);
                    m.addScoreboardTag("ch_gimmick");
                });
                men.add(e);
                eyes.add(tag(l.clone().add(0, 3.4, 0), "&8◉ ◉"));
            }
            title(r, "&5눈 색깔 규칙", "&d보라 눈&7은 보면 즉사 · &a초록 눈&7은 &f2초 이상&7 바라보기");
            sound(r, Sound.ENTITY_ENDERMAN_STARE, 0.8f);
        }

        @Override
        public String label() {
            long t = System.currentTimeMillis() - start;
            if (t < PREP) return "눈 색깔 규칙 · 준비";
            return "눈 색깔 규칙 " + (phase + 1) + "/" + PHASES + (phase == PHASES - 1 ? " · 반대!" : "");
        }

        private void roll(RaidService.Run r) {
            int g = 0;
            do {
                g = 0;
                for (int i = 0; i < green.length; i++) {
                    green[i] = rnd.nextInt(5) < 2;
                    if (green[i]) g++;
                }
            } while (g == 0 || g == green.length);
            boolean rev = phase == PHASES - 1;
            for (int i = 0; i < eyes.size(); i++) eyes.get(i).text(Text.c(green[i] ? "&a&l◉ ◉" : "&d&l◉ ◉"));
            good.clear();
            bad.clear();
            if (rev) title(r, "&c&l반대!", "&d보라 눈&7을 2초 이상 보고 · &a초록 눈&7은 보면 즉사");
            sound(r, Sound.ENTITY_ENDERMAN_TELEPORT, 0.7f + phase * 0.2f);
        }

        /** 지금 바라보는 엔더맨 번호 (-1 없음) */
        private int lookingAt(Player p) {
            Location eye = p.getEyeLocation();
            Vector dir = eye.getDirection();
            int best = -1;
            double bestDot = 0.985;
            for (int i = 0; i < men.size(); i++) {
                Enderman e = men.get(i);
                Vector to = e.getLocation().add(0, 2.4, 0).toVector().subtract(eye.toVector());
                double len = to.length();
                if (len > 40 || len < 0.5) continue;
                double dot = to.normalize().dot(dir);
                if (dot > bestDot && p.hasLineOfSight(e)) {
                    bestDot = dot;
                    best = i;
                }
            }
            return best;
        }

        @Override
        public boolean tick(RaidService.Run r, long now) {
            long t = now - start;
            if (t < PREP) return true;
            int ph = (int) ((t - PREP) / PHASE);
            if (ph != phase) {
                if (phase >= 0) judge(r);
                if (ph >= PHASES) return false;
                phase = ph;
                roll(r);
            }
            boolean rev = phase == PHASES - 1;
            for (Player p : r.alive()) {
                int i = lookingAt(p);
                UUID id = p.getUniqueId();
                if (i >= 0) {
                    boolean want = green[i] != rev;
                    if (want) good.merge(id, 250L, Long::sum);
                    else if (bad.merge(id, 250L, Long::sum) >= 500) {
                        anyDied = true;
                        kill(plugin, p, "보면 안 되는 눈을 봤어요!");
                        continue;
                    }
                }
                long g = good.getOrDefault(id, 0L);
                p.sendActionBar(Text.c((g >= 2000 ? "&a" : "&e") + (rev ? "보라" : "초록") + " 눈 보기 " + String.format("%.1f", Math.min(2000, g) / 1000.0) + " / 2.0초"));
            }
            return true;
        }

        private void judge(RaidService.Run r) {
            for (Player p : r.alive())
                if (good.getOrDefault(p.getUniqueId(), 0L) < 2000) {
                    anyDied = true;
                    kill(plugin, p, "봐야 하는 눈을 충분히 안 봤어요!");
                }
        }

        @Override
        public void end(RaidService.Run r, boolean cleanup) {
            for (Enderman e : men) e.remove();
            for (TextDisplay t : eyes) t.remove();
            if (cleanup) return;
            if (!anyDied) {
                title(r, "&a눈을 모두 읽어냈어요!", "&e드래곤이 멈췄어요 · 지금 공격하세요!");
                stun(r, 6000);
            } else title(r, "&7엔더맨이 사라졌어요", "");
        }
    }

    // ================================================================ 예언자의 지도

    static final class Prophet implements Gimmick {
        private final CHPlay plugin;
        private final long start;
        private static final long INTRO = 1500, SEE = 3000, MOVE = 9000, FALL = 1500;
        private static final int N = 5, SIZE = 3;
        private final int ox, oz, y;
        private final World w;
        private final Set<Integer> safe = new HashSet<>();
        private UUID prophet;
        private final List<TextDisplay> marks = new ArrayList<>();
        private int stage;
        private boolean anyDied;

        Prophet(CHPlay plugin, RaidService.Run r) {
            this.plugin = plugin;
            this.start = System.currentTimeMillis();
            Location c = r.def.bossAt;
            w = c.getWorld();
            ox = c.getBlockX() - (N * SIZE) / 2;
            oz = c.getBlockZ() - (N * SIZE) / 2;
            y = c.getBlockY() - 1;
            List<Player> a = r.alive();
            Random rnd = new Random();
            if (a.size() >= 2) prophet = a.get(rnd.nextInt(a.size())).getUniqueId();
            int need = Math.max(1, a.size() - (prophet == null ? 0 : 1));
            List<Integer> cells = new ArrayList<>();
            for (int i = 0; i < N * N; i++) cells.add(i);
            Collections.shuffle(cells);
            safe.addAll(cells.subList(0, need));
            // 줄 번호 · 칸 번호 (서쪽 A~E, 북쪽 1~5)
            for (int i = 0; i < N; i++) {
                marks.add(tag(new Location(w, ox + i * SIZE + 1.5, y + 2.5, oz - 1.5), "&e&l" + (i + 1)));
                marks.add(tag(new Location(w, ox - 1.5, y + 2.5, oz + i * SIZE + 1.5), "&b&l" + (char) ('A' + i)));
            }
            Player pp = prophet == null ? null : Bukkit.getPlayer(prophet);
            for (Player p : r.alive()) {
                if (p == pp)
                    p.showTitle(net.kyori.adventure.title.Title.title(Text.c("&d&l당신이 예언자!"), Text.c("&7안전한 칸을 3초 보여줘요 · &f채팅으로 알려주세요"),
                            net.kyori.adventure.title.Title.Times.times(java.time.Duration.ZERO, java.time.Duration.ofMillis(1800), java.time.Duration.ofMillis(200))));
                else
                    p.showTitle(net.kyori.adventure.title.Title.title(Text.c("&5예언자의 지도"), Text.c(pp == null ? "&7안전한 칸을 3초 보여줘요 · 외우세요" : "&d" + pp.getName() + "&7의 말을 듣고 &f안전한 칸&7에 서세요 &8(한 칸에 한 명)"),
                            net.kyori.adventure.title.Title.Times.times(java.time.Duration.ZERO, java.time.Duration.ofMillis(2500), java.time.Duration.ofMillis(300))));
            }
            if (pp != null) pp.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, (int) ((INTRO + SEE + MOVE + FALL) / 50), 10, false, false, false));
            sound(r, Sound.ENTITY_ENDER_DRAGON_GROWL, 1.2f);
        }

        private int cellOf(Location l) {
            int cx = Math.floorDiv(l.getBlockX() - ox, SIZE), cz = Math.floorDiv(l.getBlockZ() - oz, SIZE);
            if (cx < 0 || cz < 0 || cx >= N || cz >= N) return -1;
            return cz * N + cx;
        }

        private void paint(Player p, java.util.function.IntFunction<BlockData> f) {
            for (int cell = 0; cell < N * N; cell++) {
                BlockData d = f.apply(cell);
                if (d == null) continue;
                int cx = cell % N, cz = cell / N;
                for (int dx = 0; dx < SIZE; dx++)
                    for (int dz = 0; dz < SIZE; dz++)
                        p.sendBlockChange(new Location(w, ox + cx * SIZE + dx, y, oz + cz * SIZE + dz), d);
            }
        }

        private void real(Player p) {
            for (int cell = 0; cell < N * N; cell++) {
                int cx = cell % N, cz = cell / N;
                for (int dx = 0; dx < SIZE; dx++)
                    for (int dz = 0; dz < SIZE; dz++) {
                        Location l = new Location(w, ox + cx * SIZE + dx, y, oz + cz * SIZE + dz);
                        p.sendBlockChange(l, l.getBlock().getBlockData());
                    }
            }
        }

        @Override
        public String label() {
            long t = System.currentTimeMillis() - start;
            if (t < INTRO + SEE) return "예언자의 지도 · 보는 중";
            return "예언자의 지도 · 무너지기까지 " + Math.max(0, (INTRO + SEE + MOVE - t) / 1000 + 1) + "초";
        }

        @Override
        public boolean tick(RaidService.Run r, long now) {
            long t = now - start;
            BlockData lit = Material.SEA_LANTERN.createBlockData(), dark = Material.BLACK_CONCRETE.createBlockData(), grid = Material.PURPLE_CONCRETE.createBlockData(), grid2 = Material.MAGENTA_CONCRETE.createBlockData();
            if (stage == 0 && t >= INTRO) {
                stage = 1;
                for (Player p : r.online()) {
                    boolean sees = prophet == null || p.getUniqueId().equals(prophet);
                    paint(p, cell -> sees ? (safe.contains(cell) ? lit : dark) : ((cell % N + cell / N) % 2 == 0 ? grid : grid2));
                }
            } else if (stage == 1 && t >= INTRO + SEE) {
                stage = 2;
                for (Player p : r.online()) paint(p, cell -> (cell % N + cell / N) % 2 == 0 ? grid : grid2);
                title(r, "&e움직이세요!", "&7" + (MOVE / 1000) + "초 뒤 무너져요");
            } else if (stage == 2 && t >= INTRO + SEE + MOVE) {
                stage = 3;
                Map<Integer, Integer> taken = new HashMap<>();
                for (Player p : r.alive()) {
                    if (p.getUniqueId().equals(prophet)) continue;
                    int cell = cellOf(p.getLocation());
                    if (cell < 0 || !safe.contains(cell)) {
                        anyDied = true;
                        kill(plugin, p, "무너지는 칸에 서 있었어요!");
                    } else if (taken.merge(cell, 1, Integer::sum) > 1) {
                        anyDied = true;
                        kill(plugin, p, "한 칸에 한 명만 버틸 수 있어요!");
                    }
                }
                for (Player p : r.online()) paint(p, cell -> safe.contains(cell) ? lit : Material.AIR.createBlockData());
                sound(r, Sound.ENTITY_GENERIC_EXPLODE, 0.6f);
            } else if (stage == 3 && t >= INTRO + SEE + MOVE + FALL) {
                return false;
            }
            return true;
        }

        @Override
        public void end(RaidService.Run r, boolean cleanup) {
            for (Player p : r.online()) real(p);
            for (TextDisplay t : marks) t.remove();
            if (prophet != null) {
                Player p = Bukkit.getPlayer(prophet);
                if (p != null) p.removePotionEffect(PotionEffectType.SLOWNESS);
            }
            if (cleanup) return;
            if (!anyDied) {
                title(r, "&a모두 살아남았어요!", "&e드래곤이 멈췄어요 · 지금 공격하세요!");
                stun(r, 6000);
            } else title(r, "&7바닥이 돌아왔어요", "");
        }
    }

    // ================================================================ 숨결 폭탄 돌리기

    static final class Bomb implements Gimmick {
        private final CHPlay plugin;
        private final long start, limit;
        private UUID holder;
        private final Set<UUID> held = new LinkedHashSet<>();
        private long passAt;
        private int result; // 0 진행 · 1 성공 · 2 실패

        Bomb(CHPlay plugin, RaidService.Run r) {
            this.plugin = plugin;
            this.start = System.currentTimeMillis();
            List<Player> a = r.alive();
            this.limit = 8000 + 5000L * a.size();
            if (!a.isEmpty()) give(r, a.get(new Random().nextInt(a.size())));
            title(r, "&5숨결 폭탄 돌리기", "&7모두 한 번씩 들고 &f마지막 사람&7이 드래곤에게! &8(들었던 사람에겐 안 넘어가요)");
            sound(r, Sound.ENTITY_ENDER_DRAGON_SHOOT, 0.8f);
        }

        private void give(RaidService.Run r, Player p) {
            Player old = holder == null ? null : Bukkit.getPlayer(holder);
            if (old != null) {
                old.removePotionEffect(PotionEffectType.SLOWNESS);
                old.setGlowing(false);
            }
            holder = p.getUniqueId();
            held.add(holder);
            passAt = System.currentTimeMillis();
            p.setGlowing(true);
            p.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 20 * 60, 0, false, false, false));
            int left = remaining(r);
            p.showTitle(net.kyori.adventure.title.Title.title(Text.c("&d폭탄을 들었어요!"),
                    Text.c(left > 0 ? "&7아직 안 든 사람 &f" + left + "명&7에게 닿으세요" : "&e드래곤에게 가져가세요!"),
                    net.kyori.adventure.title.Title.Times.times(java.time.Duration.ZERO, java.time.Duration.ofMillis(1500), java.time.Duration.ofMillis(200))));
        }

        private int remaining(RaidService.Run r) {
            int n = 0;
            for (Player p : r.alive()) if (!held.contains(p.getUniqueId())) n++;
            return n;
        }

        @Override
        public String label() {
            long left = Math.max(0, (start + limit - System.currentTimeMillis()) / 1000 + 1);
            return "숨결 폭탄 · " + left + "초";
        }

        @Override
        public boolean tick(RaidService.Run r, long now) {
            Player h = holder == null ? null : Bukkit.getPlayer(holder);
            List<Player> a = r.alive();
            if (h == null || !a.contains(h)) {
                // 든 사람이 쓰러지면 그 자리에서 터져요
                Location at = h != null ? h.getLocation() : r.def.bossAt;
                boom(r, at);
                result = 2;
                return false;
            }
            Location hl = h.getLocation().add(0, 1, 0);
            hl.getWorld().spawnParticle(Particle.DRAGON_BREATH, hl, 12, 0.5, 0.5, 0.5, 0.01);
            int left = remaining(r);
            if (left == 0) {
                Location bl = r.boss != null && r.boss.isValid() ? r.boss.getLocation() : r.def.bossAt;
                double dist = bl.toVector().subtract(h.getLocation().toVector()).setY(0).length();
                h.sendActionBar(Text.c("&e드래곤까지 " + String.format("%.0f", Math.max(0, dist - 5)) + "칸"));
                if (dist < 5.5) {
                    result = 1;
                    return false;
                }
            } else if (now - passAt > 800) {
                for (Player q : a) {
                    if (q == h || held.contains(q.getUniqueId())) continue;
                    if (q.getLocation().distanceSquared(h.getLocation()) < 2.6) {
                        give(r, q);
                        sound(r, Sound.ENTITY_ITEM_PICKUP, 0.6f);
                        break;
                    }
                }
            }
            if (now - start >= limit) {
                kill(plugin, h, "숨결 폭탄이 터졌어요!");
                boom(r, h.getLocation());
                result = 2;
                return false;
            }
            return true;
        }

        private void boom(RaidService.Run r, Location at) {
            at.getWorld().spawnParticle(Particle.DRAGON_BREATH, at, 120, 2.5, 1, 2.5, 0.05);
            at.getWorld().playSound(at, Sound.ENTITY_GENERIC_EXPLODE, 0.2f, 0.7f);
            for (Player p : r.alive()) if (p.getLocation().distanceSquared(at) < 25) hurt(p, 0.4);
        }

        @Override
        public void end(RaidService.Run r, boolean cleanup) {
            Player h = holder == null ? null : Bukkit.getPlayer(holder);
            if (h != null) {
                h.removePotionEffect(PotionEffectType.SLOWNESS);
                h.setGlowing(false);
            }
            if (cleanup) return;
            if (result == 1) {
                Location bl = r.boss != null && r.boss.isValid() ? r.boss.getLocation() : r.def.bossAt;
                bl.getWorld().spawnParticle(Particle.DRAGON_BREATH, bl.clone().add(0, 2, 0), 150, 2, 2, 2, 0.05);
                title(r, "&a드래곤에게 되돌려줬어요!", "&e드래곤이 쓰러졌어요 · 지금 공격하세요!");
                sound(r, Sound.ENTITY_ENDER_DRAGON_HURT, 0.7f);
                stun(r, 7000);
            } else title(r, "&c폭탄이 터졌어요", "");
        }
    }

    // ================================================================ 수정 회로 끄기

    static final class Circuit implements Gimmick {
        private final CHPlay plugin;
        private final long start;
        private static final long LAST = 25000;
        private static final int N = 6;
        private final List<EnderCrystal> cs = new ArrayList<>();
        private final List<TextDisplay> labels = new ArrayList<>();
        private final List<int[]> link = new ArrayList<>();
        private final boolean[] on = new boolean[N];
        private final Map<UUID, Long> cool = new HashMap<>();
        private boolean ok;
        private static final String[] NUM = {"①", "②", "③", "④", "⑤", "⑥"};

        Circuit(CHPlay plugin, RaidService.Run r) {
            this.plugin = plugin;
            this.start = System.currentTimeMillis();
            Random rnd = new Random();
            Location c = r.def.bossAt;
            double base = rnd.nextDouble() * Math.PI * 2;
            for (int i = 0; i < N; i++) {
                double a = base + Math.PI * 2 * i / N;
                Location l = ground(c, Math.cos(a) * 9, Math.sin(a) * 9).add(0.5, 0, 0.5);
                cs.add(l.getWorld().spawn(l, EnderCrystal.class, e -> {
                    e.setShowingBottom(false);
                    e.setInvulnerable(true);
                    e.setPersistent(false);
                    e.addScoreboardTag("ch_gimmick");
                }));
                labels.add(tag(l.clone().add(0, 3, 0), ""));
                // 치면 자기 + 다른 2개가 바뀌어요
                List<Integer> o = new ArrayList<>();
                for (int j = 0; j < N; j++) if (j != i) o.add(j);
                Collections.shuffle(o, rnd);
                link.add(new int[]{i, o.get(0), o.get(1)});
            }
            // 꺼진 상태에서 몇 번 눌러서 시작 상태 만들기 (항상 풀 수 있어요)
            do {
                Arrays.fill(on, false);
                for (int i = 0; i < N; i++) if (rnd.nextInt(3) == 0) press(i);
            } while (count() < 3);
            refresh();
            title(r, "&5수정 회로 끄기", "&7수정을 치면 &f연결된 수정도 같이&7 켜지고 꺼져요 · 25초 안에 모두 끄기");
            sound(r, Sound.BLOCK_BEACON_POWER_SELECT, 0.8f);
        }

        private void press(int i) {
            for (int j : link.get(i)) on[j] = !on[j];
        }

        private int count() {
            int n = 0;
            for (boolean b : on) if (b) n++;
            return n;
        }

        private void refresh() {
            for (int i = 0; i < N; i++) {
                StringBuilder s = new StringBuilder();
                s.append(on[i] ? "&d&l" : "&8&l").append(NUM[i]).append(on[i] ? " &d켜짐" : " &8꺼짐").append("\n&7같이 바뀜: &f");
                int[] l = link.get(i);
                s.append(NUM[l[1]]).append(NUM[l[2]]);
                labels.get(i).text(Text.c(s.toString()));
                EnderCrystal e = cs.get(i);
                e.setBeamTarget(on[i] ? e.getLocation().add(0, 40, 0) : null);
                e.setGlowing(on[i]);
            }
        }

        @Override
        public String label() {
            long left = Math.max(0, (LAST - (System.currentTimeMillis() - start)) / 1000 + 1);
            return "수정 회로 · 켜진 수정 " + count() + "개 · " + left + "초";
        }

        @Override
        public boolean onPreAttack(RaidService.Run r, Player p, Entity target) {
            if (!(target instanceof EnderCrystal ec)) return false;
            int i = cs.indexOf(ec);
            if (i < 0) return false;
            long now = System.currentTimeMillis();
            Long last = cool.get(p.getUniqueId());
            if (last != null && now - last < 350) return true;
            cool.put(p.getUniqueId(), now);
            press(i);
            refresh();
            ec.getWorld().playSound(ec.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_HIT, 0.2f, on[i] ? 1.4f : 0.8f);
            if (count() == 0) ok = true;
            return true;
        }

        @Override
        public boolean tick(RaidService.Run r, long now) {
            if (ok) return false;
            if (now - start >= LAST) {
                List<Player> a = r.alive();
                Collections.shuffle(a);
                int n = count();
                for (int i = 0; i < n && i < a.size(); i++) kill(plugin, a.get(i), "켜진 수정이 남았어요! (" + n + "개)");
                return false;
            }
            for (int i = 0; i < N; i++) if (on[i] && now % 1000 < 260) dust(cs.get(i).getLocation().add(0, 1.5, 0), PURPLE, 4);
            return true;
        }

        @Override
        public void end(RaidService.Run r, boolean cleanup) {
            for (EnderCrystal e : cs) e.remove();
            for (TextDisplay t : labels) t.remove();
            if (cleanup) return;
            if (ok) {
                title(r, "&a회로를 모두 껐어요!", "&e드래곤이 쓰러졌어요 · 지금 공격하세요!");
                stun(r, 7000);
            } else title(r, "&c수정이 폭주했어요", "");
        }
    }
}
