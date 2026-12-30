package com.ch.play.raid;

import com.ch.play.CHPlay;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.*;

import static com.ch.play.raid.RaidGimmicks.*;
import static com.ch.play.raid.WitherGimmicks.dust;
import static com.ch.play.raid.WitherGimmicks.stun;

/**
 * 독거미 여왕 아라크네 기믹 (글자 힌트 없음)
 *  webcut — 거미줄 끊기: 여왕(가운데)과 닻 기둥(우는 흑요석) 사이 연결을 모두 끊기. 독줄은 살짝 떨려요(끊으면 즉사). 한 사람 2번
 *  pulse  — 알 박동: 같은 박자로 뛰는 알 중 박자가 늦은 알만 깨기 (정상 알을 깨면 즉사)
 *  pair   — 독 짝맞추기: 내 독 색은 나만 안 보여요. 같은 색끼리 붙어 서거나, 짝 없는 색은 같은 색 웅덩이 위에 서기
 *  cocoon — 거미줄 감옥: 한 명이 고치에 갇혀요. 줄이 반짝이는 순서대로 동료가 끊어서 구하기
 */
final class SpiderGimmicks {

    private SpiderGimmicks() {}

    static BlockDisplay web(Location l, float size) {
        return l.getWorld().spawn(l, BlockDisplay.class, e -> {
            e.setBlock(Material.COBWEB.createBlockData());
            float h = size / 2;
            e.setTransformation(new Transformation(new Vector3f(-h, -h, -h), new AxisAngle4f(), new Vector3f(size, size, size), new AxisAngle4f()));
            e.setPersistent(false);
            e.setBrightness(new Display.Brightness(15, 15));
        });
    }

    static Interaction hitbox(Location l, float size) {
        return l.getWorld().spawn(l.clone().subtract(0, size / 2, 0), Interaction.class, e -> {
            e.setInteractionWidth(size);
            e.setInteractionHeight(size);
            e.setPersistent(false);
            e.setResponsive(true);
        });
    }

    static void line(Location a, Location b, Color c, double jitter) {
        Vector d = b.toVector().subtract(a.toVector());
        double len = d.length();
        if (len < 0.1) return;
        d.normalize();
        for (double i = 0; i < len; i += 0.45)
            a.getWorld().spawnParticle(Particle.DUST, a.clone().add(d.clone().multiply(i)), 1, jitter, jitter, jitter, 0, new Particle.DustOptions(c, 0.8f));
    }

    // ================================================================ 거미줄 끊기

    static final class WebCut implements Gimmick {
        private final CHPlay plugin;
        private final long start;
        private static final long LAST = 30000;
        private static final int RING = 7, PER = 2;
        private final WitherGimmicks.Blocks blocks = new WitherGimmicks.Blocks();
        private final Location[] node = new Location[RING + 1];
        private final List<int[]> edges = new ArrayList<>();
        private final Set<Integer> poison = new HashSet<>(), cut = new HashSet<>(), anchors = new HashSet<>();
        private final Map<Interaction, Integer> hits = new HashMap<>();
        private final Map<Integer, BlockDisplay> knots = new HashMap<>();
        private final Map<UUID, Integer> used = new HashMap<>();
        private boolean ok;
        private final Random rnd = new Random();

        WebCut(CHPlay plugin, RaidService.Run r) {
            this.plugin = plugin;
            this.start = System.currentTimeMillis();
            Location c = r.def.bossAt;
            int n = Math.max(1, r.alive().size());
            double base = rnd.nextDouble() * Math.PI * 2;
            node[0] = c.clone().add(0, 3, 0);
            for (int i = 1; i <= RING; i++) {
                double a = base + Math.PI * 2 * (i - 1) / RING;
                node[i] = ground(c, Math.cos(a) * 9, Math.sin(a) * 9).getBlock().getLocation().add(0.5, 3, 0.5);
            }
            for (int tries = 0; tries < 300; tries++) {
                edges.clear();
                poison.clear();
                anchors.clear();
                List<Integer> ring = new ArrayList<>();
                for (int i = 1; i <= RING; i++) ring.add(i);
                Collections.shuffle(ring, rnd);
                for (int k = 0; k < 3; k++) edges.add(new int[]{0, ring.get(k)});
                for (int i = 1; i <= RING; i++) edges.add(new int[]{i, i % RING + 1});
                for (int k = 0; k < 2; k++) {
                    int a = 1 + rnd.nextInt(RING), b = 1 + rnd.nextInt(RING);
                    if (Math.abs(a - b) > 1 && Math.abs(a - b) < RING - 1 && !has(a, b)) edges.add(new int[]{a, b});
                }
                anchors.add(ring.get(3));
                anchors.add(ring.get(4 + rnd.nextInt(RING - 4)));
                while (poison.size() < 2) poison.add(rnd.nextInt(edges.size()));
                int f = minCut();
                if (f >= 2 && f <= Math.min(5, n * PER)) break;
                if (tries == 299) poison.clear();
            }
            for (int i = 1; i <= RING; i++) {
                Location g = node[i].getBlock().getLocation().subtract(0, 3, 0);
                blocks.set(g, Material.OBSIDIAN);
                blocks.set(g.clone().add(0, 1, 0), Material.OBSIDIAN);
                blocks.set(g.clone().add(0, 2, 0), anchors.contains(i) ? Material.CRYING_OBSIDIAN : Material.OBSIDIAN);
            }
            for (int e = 0; e < edges.size(); e++) {
                Location mid = mid(e);
                knots.put(e, web(mid, 0.6f));
                hits.put(hitbox(mid, 0.9f), e);
            }
            title(r, "&2거미줄 끊기", "");
            sound(r, Sound.ENTITY_SPIDER_AMBIENT, 0.6f);
        }

        private boolean has(int a, int b) {
            for (int[] e : edges) if ((e[0] == a && e[1] == b) || (e[0] == b && e[1] == a)) return true;
            return false;
        }

        private Location mid(int e) {
            int[] ed = edges.get(e);
            return node[ed[0]].clone().add(node[ed[1]]).multiply(0.5);
        }

        /** 여왕 ↔ 닻 최소 절단 (독줄은 못 끊어요) */
        private int minCut() {
            int V = RING + 2, sink = RING + 1;
            int[][] cap = new int[V][V];
            for (int i = 0; i < edges.size(); i++) {
                int[] e = edges.get(i);
                int w = poison.contains(i) ? 1000 : 1;
                cap[e[0]][e[1]] += w;
                cap[e[1]][e[0]] += w;
            }
            for (int a : anchors) cap[a][sink] = cap[sink][a] = 1000;
            int flow = 0;
            while (true) {
                int[] prev = new int[V];
                Arrays.fill(prev, -1);
                prev[0] = 0;
                Deque<Integer> q = new ArrayDeque<>(List.of(0));
                while (!q.isEmpty() && prev[sink] < 0) {
                    int u = q.poll();
                    for (int v = 0; v < V; v++) if (prev[v] < 0 && cap[u][v] > 0) {
                        prev[v] = u;
                        q.add(v);
                    }
                }
                if (prev[sink] < 0) return flow;
                int f = Integer.MAX_VALUE;
                for (int v = sink; v != 0; v = prev[v]) f = Math.min(f, cap[prev[v]][v]);
                for (int v = sink; v != 0; v = prev[v]) {
                    cap[prev[v]][v] -= f;
                    cap[v][prev[v]] += f;
                }
                flow += f;
                if (flow >= 1000) return flow;
            }
        }

        private boolean isolated() {
            Set<Integer> seen = new HashSet<>(List.of(0));
            Deque<Integer> q = new ArrayDeque<>(List.of(0));
            while (!q.isEmpty()) {
                int u = q.poll();
                for (int i = 0; i < edges.size(); i++) {
                    if (cut.contains(i)) continue;
                    int[] e = edges.get(i);
                    int v = e[0] == u ? e[1] : e[1] == u ? e[0] : -1;
                    if (v >= 0 && seen.add(v)) q.add(v);
                }
            }
            for (int a : anchors) if (seen.contains(a)) return false;
            return true;
        }

        @Override
        public String label() {
            return "거미줄 끊기 · " + Math.max(0, (LAST - (System.currentTimeMillis() - start)) / 1000 + 1) + "초";
        }

        @Override
        public boolean onPreAttack(RaidService.Run r, Player p, Entity target) {
            if (!(target instanceof Interaction it)) return false;
            Integer e = hits.get(it);
            if (e == null) return false;
            if (used.getOrDefault(p.getUniqueId(), 0) >= PER) return true;
            used.merge(p.getUniqueId(), 1, Integer::sum);
            hits.remove(it);
            it.remove();
            BlockDisplay k = knots.remove(e);
            if (k != null) k.remove();
            Location m = mid(e);
            if (poison.contains(e)) {
                m.getWorld().spawnParticle(Particle.ITEM_SLIME, m, 20, 0.3, 0.3, 0.3, 0);
                kill(plugin, p, "");
                return true;
            }
            cut.add(e);
            m.getWorld().playSound(m, Sound.ENTITY_SHEEP_SHEAR, 0.2f, 1.2f);
            if (isolated()) ok = true;
            return true;
        }

        @Override
        public boolean tick(RaidService.Run r, long now) {
            if (ok) return false;
            if (now - start >= LAST) {
                List<Player> a = r.alive();
                if (!a.isEmpty()) kill(plugin, a.get(rnd.nextInt(a.size())), "");
                return false;
            }
            for (int i = 0; i < edges.size(); i++) {
                if (cut.contains(i)) continue;
                int[] e = edges.get(i);
                boolean pz = poison.contains(i);
                line(node[e[0]], node[e[1]], pz ? Color.fromRGB(228, 230, 222) : Color.fromRGB(235, 235, 235), pz ? 0.06 : 0);
            }
            return true;
        }

        @Override
        public void end(RaidService.Run r, boolean cleanup) {
            for (Interaction i : hits.keySet()) i.remove();
            for (BlockDisplay b : knots.values()) b.remove();
            blocks.restoreAll();
            if (cleanup) return;
            if (ok) {
                title(r, "&a여왕이 고립됐어요!", "&e여왕이 쓰러졌어요 · 지금 공격하세요!");
                stun(r, 6000);
            } else title(r, "&7거미줄이 사라졌어요", "");
        }
    }

    // ================================================================ 알 박동

    static final class Pulse implements Gimmick {
        private final CHPlay plugin;
        private static final int EGGS = 8, ROUNDS = 3;
        private static final long LIMIT = 12000;
        private static final int[] LATE = {5, 3, 2}; // 늦는 틱 (판마다 줄어요)
        private final List<BlockDisplay> eggs = new ArrayList<>();
        private final Map<Interaction, Integer> hits = new HashMap<>();
        private final Set<Integer> odd = new HashSet<>();
        private int round, tickN, fails;
        private long roundAt;
        private final BukkitTask task;
        private final Random rnd = new Random();
        private final Location c;

        Pulse(CHPlay plugin, RaidService.Run r) {
            this.plugin = plugin;
            this.c = r.def.bossAt.clone();
            title(r, "&2알 박동", "");
            sound(r, Sound.ENTITY_SPIDER_AMBIENT, 0.8f);
            next(r);
            task = Bukkit.getScheduler().runTaskTimer(plugin, this::beat, 1L, 1L);
        }

        private void clear() {
            for (BlockDisplay b : eggs) b.remove();
            for (Interaction i : hits.keySet()) i.remove();
            eggs.clear();
            hits.clear();
            odd.clear();
        }

        private void next(RaidService.Run r) {
            clear();
            round++;
            roundAt = System.currentTimeMillis();
            double base = rnd.nextDouble() * Math.PI * 2;
            for (int i = 0; i < EGGS; i++) {
                double a = base + Math.PI * 2 * i / EGGS + rnd.nextDouble() * 0.3;
                double rad = 5 + rnd.nextDouble() * 5;
                Location l = ground(c, Math.cos(a) * rad, Math.sin(a) * rad).getBlock().getLocation().add(0.5, 0, 0.5);
                eggs.add(l.getWorld().spawn(l, BlockDisplay.class, e -> {
                    e.setBlock(Material.SNIFFER_EGG.createBlockData());
                    e.setTransformation(size(1f));
                    e.setPersistent(false);
                    e.setInterpolationDuration(2);
                }));
                hits.put(hitbox(l.clone().add(0, 0.6, 0), 1.1f), i);
            }
            int n = round == ROUNDS ? 2 : 1;
            while (odd.size() < n) odd.add(rnd.nextInt(EGGS));
        }

        private static Transformation size(float s) {
            return new Transformation(new Vector3f(-0.5f * s, 0, -0.5f * s), new AxisAngle4f(), new Vector3f(s, s, s), new AxisAngle4f());
        }

        private void beat() {
            tickN++;
            int late = LATE[Math.min(LATE.length - 1, round - 1)];
            for (int i = 0; i < eggs.size(); i++) {
                BlockDisplay b = eggs.get(i);
                if (!b.isValid()) continue;
                int ph = Math.floorMod(tickN - (odd.contains(i) ? late : 0), 20);
                if (ph == 0) {
                    b.setInterpolationDelay(0);
                    b.setTransformation(size(1.35f));
                    b.getWorld().playSound(b.getLocation(), Sound.BLOCK_SNIFFER_EGG_CRACK, 0.2f, 0.6f);
                } else if (ph == 4) {
                    b.setInterpolationDelay(0);
                    b.setTransformation(size(1f));
                }
            }
        }

        @Override
        public String label() {
            return "알 박동 " + round + "/" + ROUNDS + " · " + Math.max(0, (roundAt + LIMIT - System.currentTimeMillis()) / 1000 + 1) + "초";
        }

        @Override
        public boolean onPreAttack(RaidService.Run r, Player p, Entity target) {
            if (!(target instanceof Interaction it)) return false;
            Integer i = hits.remove(it);
            if (i == null) return false;
            it.remove();
            BlockDisplay b = eggs.get(i);
            b.getWorld().spawnParticle(Particle.BLOCK, b.getLocation().add(0, 0.5, 0), 20, 0.3, 0.3, 0.3, 0, Material.SNIFFER_EGG.createBlockData());
            b.getWorld().playSound(b.getLocation(), Sound.BLOCK_SNIFFER_EGG_HATCH, 0.2f, 1f);
            b.remove();
            if (odd.remove(i)) {
                if (odd.isEmpty()) roundAt = -1; // 다음 판으로
            } else {
                kill(plugin, p, "");
            }
            return true;
        }

        @Override
        public boolean tick(RaidService.Run r, long now) {
            if (roundAt == -1 || now - roundAt >= LIMIT) {
                if (roundAt != -1) {
                    fails++;
                    List<Player> a = r.alive();
                    if (!a.isEmpty()) kill(plugin, a.get(rnd.nextInt(a.size())), "");
                }
                if (round >= ROUNDS || r.alive().isEmpty()) return false;
                next(r);
            }
            return true;
        }

        @Override
        public void end(RaidService.Run r, boolean cleanup) {
            task.cancel();
            clear();
            if (cleanup) return;
            if (fails == 0) {
                title(r, "&a늦은 알을 모두 찾았어요!", "&e여왕이 쓰러졌어요 · 지금 공격하세요!");
                stun(r, 6000);
            } else title(r, "&7알이 모두 부화했어요", "");
        }
    }

    // ================================================================ 독 짝맞추기

    static final class Pair implements Gimmick {
        private final CHPlay plugin;
        private static final int ROUNDS = 2;
        private static final long LAST = 13000;
        private static final Color[] COL = {Color.RED, Color.fromRGB(60, 110, 255), Color.LIME, Color.YELLOW, Color.FUCHSIA, Color.ORANGE};
        private static final Material[] CARPET = {Material.RED_CARPET, Material.BLUE_CARPET, Material.LIME_CARPET, Material.YELLOW_CARPET, Material.MAGENTA_CARPET, Material.ORANGE_CARPET};
        private final Map<UUID, Integer> color = new HashMap<>();
        private final WitherGimmicks.Blocks blocks = new WitherGimmicks.Blocks();
        private final Map<org.bukkit.Location, Integer> puddle = new HashMap<>();
        private int round;
        private long roundAt;
        private boolean anyDied;
        private final Random rnd = new Random();

        Pair(CHPlay plugin, RaidService.Run r) {
            this.plugin = plugin;
            title(r, "&2독 짝맞추기", "");
            sound(r, Sound.ENTITY_SPIDER_HURT, 0.6f);
            next(r);
        }

        private void next(RaidService.Run r) {
            round++;
            roundAt = System.currentTimeMillis();
            blocks.restoreAll();
            puddle.clear();
            color.clear();
            List<Player> a = r.alive();
            Collections.shuffle(a, rnd);
            List<Integer> cols = new ArrayList<>(List.of(0, 1, 2, 3, 4, 5));
            Collections.shuffle(cols, rnd);
            int ci = 0;
            List<Integer> pools = new ArrayList<>();
            for (int i = 0; i < a.size(); i += 2) {
                int col = cols.get(ci++);
                color.put(a.get(i).getUniqueId(), col);
                if (i + 1 < a.size()) color.put(a.get(i + 1).getUniqueId(), col);
                else pools.add(col);
            }
            // 가짜 웅덩이 2개 (안 쓰는 색)
            while (pools.size() < 3 && ci < cols.size()) pools.add(cols.get(ci++));
            Collections.shuffle(pools, rnd);
            Location c = r.def.bossAt;
            double base = rnd.nextDouble() * Math.PI * 2;
            for (int k = 0; k < pools.size(); k++) {
                double ang = base + Math.PI * 2 * k / pools.size();
                Location g = ground(c, Math.cos(ang) * 10, Math.sin(ang) * 10).getBlock().getLocation();
                for (int dx = 0; dx < 2; dx++)
                    for (int dz = 0; dz < 2; dz++) {
                        Location l = g.clone().add(dx, 0, dz);
                        if (!l.getBlock().getType().isAir() || !l.clone().subtract(0, 1, 0).getBlock().getType().isSolid()) continue;
                        blocks.set(l, CARPET[pools.get(k)]);
                        puddle.put(l, pools.get(k));
                    }
            }
            sound(r, Sound.BLOCK_BREWING_STAND_BREW, 0.8f);
        }

        @Override
        public String label() {
            return "독 짝맞추기 " + round + "/" + ROUNDS + " · " + Math.max(0, (roundAt + LAST - System.currentTimeMillis()) / 1000 + 1) + "초";
        }

        @Override
        public boolean tick(RaidService.Run r, long now) {
            List<Player> a = r.alive();
            // 내 색은 남에게만 보여요
            for (Player p : a) {
                Integer col = color.get(p.getUniqueId());
                if (col == null) continue;
                Location l = p.getLocation().add(0, 1, 0);
                for (Player v : r.online())
                    if (v != p) v.spawnParticle(Particle.DUST, l, 6, 0.3, 0.5, 0.3, 0, new Particle.DustOptions(COL[col], 1.3f));
            }
            if (now - roundAt < LAST) return true;
            for (Player p : a) {
                Integer col = color.get(p.getUniqueId());
                if (col == null) continue;
                Integer pd = puddle.get(p.getLocation().getBlock().getLocation());
                boolean safe;
                if (pd != null) safe = pd.equals(col);
                else {
                    safe = false;
                    for (Player q : a)
                        if (q != p && col.equals(color.get(q.getUniqueId())) && q.getLocation().distanceSquared(p.getLocation()) < 6.25) safe = true;
                }
                if (!safe) {
                    anyDied = true;
                    kill(plugin, p, "");
                }
            }
            if (round >= ROUNDS || r.alive().isEmpty()) return false;
            next(r);
            return true;
        }

        @Override
        public void end(RaidService.Run r, boolean cleanup) {
            blocks.restoreAll();
            if (cleanup) return;
            if (!anyDied) {
                title(r, "&a독을 모두 중화했어요!", "&e여왕이 쓰러졌어요 · 지금 공격하세요!");
                stun(r, 6000);
            } else title(r, "&7독이 걷혔어요", "");
        }
    }

    // ================================================================ 거미줄 감옥

    static final class Cocoon implements Gimmick {
        private final CHPlay plugin;
        private final long start;
        private static final long LAST = 22000, FLASH = 800, CYCLE = 7000;
        private UUID victim;
        private Location cell;
        private final List<Location> anchor = new ArrayList<>();
        private final List<Integer> order = new ArrayList<>();
        private final Map<Interaction, Integer> hits = new HashMap<>();
        private final List<BlockDisplay> knots = new ArrayList<>();
        private final Set<Integer> cut = new HashSet<>();
        private BlockDisplay shell;
        private int cur;
        private boolean ok, failed;

        Cocoon(CHPlay plugin, RaidService.Run r) {
            this.plugin = plugin;
            this.start = System.currentTimeMillis();
            List<Player> a = r.alive();
            Random rnd = new Random();
            title(r, "&2거미줄 감옥", "");
            sound(r, Sound.ENTITY_SPIDER_AMBIENT, 0.5f);
            if (a.size() < 2) {
                ok = true;
                return;
            }
            Player v = a.get(rnd.nextInt(a.size()));
            victim = v.getUniqueId();
            double ang = rnd.nextDouble() * Math.PI * 2;
            cell = ground(r.def.bossAt, Math.cos(ang) * 7, Math.sin(ang) * 7).getBlock().getLocation().add(0.5, 0, 0.5);
            cell.setDirection(r.def.bossAt.toVector().subtract(cell.toVector()));
            v.teleport(cell);
            shell = web(cell.clone().add(0, 1, 0), 2.2f);
            int n = 4 + Math.min(2, a.size() - 2);
            double b0 = rnd.nextDouble() * Math.PI * 2;
            for (int i = 0; i < n; i++) {
                double t = b0 + Math.PI * 2 * i / n;
                Location an = ground(cell, Math.cos(t) * 4, Math.sin(t) * 4).add(0.5, 0.2, 0.5);
                anchor.add(an);
                Location m = cell.clone().add(0, 1.2, 0).add(an).multiply(0.5);
                knots.add(web(m, 0.55f));
                hits.put(hitbox(m, 0.9f), i);
                order.add(i);
            }
            Collections.shuffle(order, rnd);
        }

        @Override
        public String label() {
            return "거미줄 감옥 · " + Math.max(0, (LAST - (System.currentTimeMillis() - start)) / 1000 + 1) + "초";
        }

        @Override
        public boolean onPreAttack(RaidService.Run r, Player p, Entity target) {
            if (!(target instanceof Interaction it)) return false;
            Integer i = hits.get(it);
            if (i == null) return false;
            if (p.getUniqueId().equals(victim)) return true;
            if (!order.get(cur).equals(i)) {
                kill(plugin, p, "");
                return true;
            }
            hits.remove(it);
            it.remove();
            knots.get(i).remove();
            cut.add(i);
            cur++;
            it.getWorld().playSound(it.getLocation(), Sound.ENTITY_SHEEP_SHEAR, 0.2f, 1f + cur * 0.1f);
            if (cur >= order.size()) ok = true;
            return true;
        }

        @Override
        public boolean tick(RaidService.Run r, long now) {
            if (ok || failed) return false;
            Player v = Bukkit.getPlayer(victim);
            if (v == null || v.isDead() || v.getGameMode() == GameMode.SPECTATOR) {
                failed = true;
                return false;
            }
            if (v.getLocation().distanceSquared(cell) > 0.5) {
                Location back = cell.clone();
                back.setYaw(v.getLocation().getYaw());
                back.setPitch(v.getLocation().getPitch());
                v.teleport(back);
            }
            v.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 10, 10, false, false, false));
            long t = now - start;
            // 끊을 순서대로 줄이 하나씩 반짝여요 (끊은 줄은 건너뛰어요)
            long ph = (t - 1500) % CYCLE;
            int flashing = t >= 1500 && ph < FLASH * order.size() ? order.get((int) (ph / FLASH)) : -1;
            Location top = cell.clone().add(0, 1.2, 0);
            for (int i = 0; i < anchor.size(); i++) {
                if (cut.contains(i)) continue;
                boolean f = i == flashing;
                line(top, anchor.get(i), f ? Color.WHITE : Color.fromRGB(150, 150, 150), 0);
                if (f) dust(anchor.get(i).clone().add(top).multiply(0.5), Color.WHITE, 10);
            }
            if (t >= LAST) {
                kill(plugin, v, "");
                failed = true;
                return false;
            }
            return true;
        }

        @Override
        public void end(RaidService.Run r, boolean cleanup) {
            for (Interaction i : hits.keySet()) i.remove();
            for (BlockDisplay b : knots) b.remove();
            if (shell != null) shell.remove();
            Player v = victim == null ? null : Bukkit.getPlayer(victim);
            if (v != null) v.removePotionEffect(PotionEffectType.SLOWNESS);
            if (cleanup) return;
            if (ok && victim != null) {
                title(r, "&a동료를 구했어요!", "&e여왕이 쓰러졌어요 · 지금 공격하세요!");
                stun(r, 6000);
            } else if (!ok) title(r, "&7고치가 닫혔어요", "");
        }
    }
}
