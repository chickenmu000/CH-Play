package com.ch.play.raid;

import com.ch.play.CHPlay;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.entity.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.*;

import static com.ch.play.raid.AnubisGimmicks.soft;
import static com.ch.play.raid.EmberGimmicks.under;
import static com.ch.play.raid.RaidGimmicks.*;
import static com.ch.play.raid.WitherGimmicks.stun;

/**
 * 심연의 군주 푸라카스 기믹 (글자 힌트 없음)
 *  portals — 심연의 문: 포탈을 타 보며 연결을 알아내 높은 제단까지. 끝날 때 제단 위가 아니면 즉사
 *  shadows — 과거의 그림자: 5초 전 내 자리를 따라오는 그림자 (누구 것이든 닿으면 즉사)
 *  lock    — 심연의 자물쇠: 기둥 4개 색을 맞추고 천연 자석석을 쳐서 제출. 초록 = 자리·색, 노랑 = 색만
 *  echo    — 심연의 메아리: 앞 보스 기믹 하나가 무작위로 다시
 */
final class FuracasGimmicks {

    private FuracasGimmicks() {}

    static final Color[] PORTAL = {Color.RED, Color.fromRGB(60, 110, 255), Color.LIME, Color.YELLOW, Color.ORANGE, Color.AQUA};

    // ================================================================ 심연의 문

    static final class Portals implements Gimmick {
        private final CHPlay plugin;
        private final long start;
        private static final long LAST = 40000, COOL = 1500;
        private static final int N = 6;
        private final WitherGimmicks.Blocks blocks = new WitherGimmicks.Blocks();
        private final Location c;
        private final List<Location> gate = new ArrayList<>();
        private final int[] to;
        private final Location key, ledgeArrive, altarArrive;
        private final Set<Location> altar = new HashSet<>();
        private final Map<UUID, Long> lastTp = new HashMap<>();
        private boolean anyDied;
        private final Random rnd = new Random();

        Portals(CHPlay plugin, RaidService.Run r) {
            this.plugin = plugin;
            this.start = System.currentTimeMillis();
            c = r.def.bossAt.clone();
            World w = c.getWorld();
            int y = c.getBlockY() - 1;
            double base = rnd.nextDouble() * Math.PI * 2;
            for (int i = 0; i < N; i++) {
                double a = base + Math.PI * 2 * i / N;
                gate.add(ground(c, Math.cos(a) * 9, Math.sin(a) * 9).getBlock().getLocation().add(0.5, 0, 0.5));
            }
            to = AbyssLogic.portals(rnd, N);
            // 발판 (3×3, 높이 3) · 제단 (5×5, 높이 5) — 위쪽은 비워요
            double la = base + Math.PI / N, aa = la + Math.PI;
            int lx = (int) Math.floor(c.getX() + Math.cos(la) * 5), lz = (int) Math.floor(c.getZ() + Math.sin(la) * 5);
            int ax = (int) Math.floor(c.getX() + Math.cos(aa) * 5), az = (int) Math.floor(c.getZ() + Math.sin(aa) * 5);
            for (int dx = -1; dx <= 1; dx++)
                for (int dz = -1; dz <= 1; dz++) {
                    blocks.set(new Location(w, lx + dx, y + 3, lz + dz), Material.PURPUR_BLOCK);
                    for (int h = 4; h <= 6; h++) clear(new Location(w, lx + dx, y + h, lz + dz));
                }
            for (int dx = -2; dx <= 2; dx++)
                for (int dz = -2; dz <= 2; dz++) {
                    Location l = new Location(w, ax + dx, y + 5, az + dz);
                    blocks.set(l, Material.CRYING_OBSIDIAN);
                    altar.add(l);
                    for (int h = 6; h <= 8; h++) clear(new Location(w, ax + dx, y + h, az + dz));
                }
            key = new Location(w, lx + 0.5, y + 4, lz + 0.5);
            ledgeArrive = key.clone().add(1.1, 0, 1.1);
            altarArrive = new Location(w, ax + 0.5, y + 6, az + 0.5);
            title(r, "&5심연의 문", "");
            sound(r, Sound.BLOCK_PORTAL_TRIGGER, 0.8f);
        }

        private void clear(Location l) {
            if (!l.getBlock().getType().isAir()) blocks.set(l, Material.AIR);
        }

        private boolean near(Location p, Location g) {
            if (p.getWorld() != g.getWorld()) return false;
            double dx = p.getX() - g.getX(), dz = p.getZ() - g.getZ();
            return dx * dx + dz * dz < 1.0 && Math.abs(p.getY() - g.getY()) < 1.5;
        }

        private void tp(Player p, Location to) {
            Location d = to.clone();
            d.setDirection(c.toVector().subtract(d.toVector()).setY(0).add(new Vector(0.01, 0, 0)));
            p.teleport(d);
            p.getWorld().spawnParticle(Particle.REVERSE_PORTAL, d.clone().add(0, 1, 0), 30, 0.4, 0.8, 0.4, 0.05);
            p.getWorld().playSound(d, Sound.ENTITY_ENDERMAN_TELEPORT, 0.2f, 0.8f);
        }

        @Override
        public String label() {
            return "심연의 문 · " + Math.max(0, (LAST - (System.currentTimeMillis() - start)) / 1000 + 1) + "초";
        }

        @Override
        public boolean tick(RaidService.Run r, long now) {
            World w = c.getWorld();
            for (int i = 0; i < N; i++) {
                Location g = gate.get(i);
                for (int k = 0; k < 8; k++) {
                    double a = Math.PI / 4 * k + now / 400.0;
                    w.spawnParticle(Particle.DUST, g.clone().add(Math.cos(a) * 0.8, 0.2 + (k % 4) * 0.5, Math.sin(a) * 0.8), 1, 0, 0, 0, 0, new Particle.DustOptions(PORTAL[i], 1.3f));
                }
            }
            for (int k = 0; k < 8; k++) {
                double a = Math.PI / 4 * k + now / 400.0;
                w.spawnParticle(Particle.DUST, key.clone().add(Math.cos(a) * 0.8, 0.2 + (k % 4) * 0.5, Math.sin(a) * 0.8), 1, 0, 0, 0, 0, new Particle.DustOptions(Color.WHITE, 1.3f));
            }
            for (Player p : r.alive()) {
                Long lt = lastTp.get(p.getUniqueId());
                if (lt != null && now - lt < COOL) continue;
                Location pl = p.getLocation();
                if (near(pl, key)) {
                    lastTp.put(p.getUniqueId(), now);
                    tp(p, altarArrive);
                    continue;
                }
                for (int i = 0; i < N; i++) {
                    if (!near(pl, gate.get(i))) continue;
                    lastTp.put(p.getUniqueId(), now);
                    if (to[i] == AbyssLogic.TO_LEDGE) tp(p, ledgeArrive);
                    else if (to[i] == AbyssLogic.TO_PIT) {
                        double a = rnd.nextDouble() * Math.PI * 2;
                        tp(p, ground(c, Math.cos(a) * 11, Math.sin(a) * 11).getBlock().getLocation().add(0.5, 0, 0.5));
                        soft(p, 0.2);
                    } else {
                        Location g = gate.get(to[i]);
                        Vector out = g.toVector().subtract(c.toVector()).setY(0);
                        if (out.lengthSquared() < 0.01) out = new Vector(1, 0, 0);
                        tp(p, g.clone().add(out.normalize().multiply(2.2)));
                    }
                    break;
                }
            }
            if (now - start < LAST) return true;
            for (Player p : r.alive())
                if (!altar.contains(under(p).getLocation())) {
                    anyDied = true;
                    kill(plugin, p, "");
                }
            return false;
        }

        @Override
        public void end(RaidService.Run r, boolean cleanup) {
            // 제단 위 사람은 블록이 사라지기 전에 땅으로 내려줘요
            for (Player p : r.online())
                if (p.getWorld() == c.getWorld() && (p.getLocation().distanceSquared(altarArrive) < 25 || p.getLocation().distanceSquared(key) < 9))
                    p.teleport(ground(c, p.getLocation().getX() - c.getX(), p.getLocation().getZ() - c.getZ()).add(0.5, 0, 0.5));
            blocks.restoreAll();
            if (cleanup) return;
            if (!anyDied) {
                title(r, "&a모두 제단에 닿았어요!", "&e푸라카스가 쓰러졌어요 · 지금 공격하세요!");
                stun(r, 6000);
            } else title(r, "&7문이 닫혔어요", "");
        }
    }

    // ================================================================ 과거의 그림자

    static final class Shadows implements Gimmick {
        private final CHPlay plugin;
        private final long start;
        private static final long LAST = 25000;
        private static final int DELAY = 20; // 20틱 = 5초
        private static final double R = 14;
        private final Map<UUID, Deque<Location>> trail = new HashMap<>();
        private final Map<UUID, ArmorStand> shadow = new HashMap<>();
        private final Location c;
        private boolean anyDied;

        Shadows(CHPlay plugin, RaidService.Run r) {
            this.plugin = plugin;
            this.start = System.currentTimeMillis();
            c = r.def.bossAt.clone();
            title(r, "&5과거의 그림자", "");
            sound(r, Sound.ENTITY_WARDEN_AMBIENT, 0.6f);
        }

        private ArmorStand make(Player p, Location at) {
            ItemStack head = new ItemStack(Material.PLAYER_HEAD);
            if (head.getItemMeta() instanceof SkullMeta m) {
                m.setOwningPlayer(p);
                head.setItemMeta(m);
            }
            return at.getWorld().spawn(at, ArmorStand.class, s -> {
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
        }

        @Override
        public String label() {
            return "과거의 그림자 · " + Math.max(0, (LAST - (System.currentTimeMillis() - start)) / 1000 + 1) + "초";
        }

        @Override
        public boolean tick(RaidService.Run r, long now) {
            List<Player> alive = r.alive();
            Set<UUID> live = new HashSet<>();
            for (Player p : alive) {
                live.add(p.getUniqueId());
                Deque<Location> d = trail.computeIfAbsent(p.getUniqueId(), x -> new ArrayDeque<>());
                d.addLast(p.getLocation());
                if (d.size() > DELAY) {
                    Location past = d.pollFirst();
                    ArmorStand a = shadow.get(p.getUniqueId());
                    if (a == null || !a.isValid()) shadow.put(p.getUniqueId(), make(p, past));
                    else a.teleport(past);
                }
            }
            // 쓰러진 사람의 그림자는 사라져요
            for (Iterator<Map.Entry<UUID, ArmorStand>> it = shadow.entrySet().iterator(); it.hasNext(); ) {
                Map.Entry<UUID, ArmorStand> e = it.next();
                if (!live.contains(e.getKey())) {
                    e.getValue().remove();
                    it.remove();
                }
            }
            for (Player p : alive) {
                Location pl = p.getLocation();
                boolean dead = pl.getWorld() != c.getWorld() || Math.hypot(pl.getX() - c.getX(), pl.getZ() - c.getZ()) > R;
                for (ArmorStand a : shadow.values()) {
                    if (dead) break;
                    Location al = a.getLocation();
                    if (al.getWorld() != pl.getWorld()) continue;
                    double dx = al.getX() - pl.getX(), dz = al.getZ() - pl.getZ();
                    if (dx * dx + dz * dz < 0.81 && Math.abs(al.getY() - pl.getY()) < 1.5) dead = true;
                }
                if (dead) {
                    anyDied = true;
                    kill(plugin, p, "");
                }
            }
            return now - start < LAST;
        }

        @Override
        public void end(RaidService.Run r, boolean cleanup) {
            for (ArmorStand a : shadow.values()) a.remove();
            shadow.clear();
            if (cleanup) return;
            if (!anyDied) {
                title(r, "&a과거를 따돌렸어요!", "&e푸라카스가 쓰러졌어요 · 지금 공격하세요!");
                stun(r, 6000);
            } else title(r, "&7그림자가 사라졌어요", "");
        }
    }

    // ================================================================ 심연의 자물쇠

    static final class Lock implements Gimmick {
        private final CHPlay plugin;
        private final long start;
        private static final long LAST = 90000;
        private static final int TRIES = 7;
        private static final Material[] WOOL = {Material.RED_WOOL, Material.BLUE_WOOL, Material.LIME_WOOL, Material.YELLOW_WOOL, Material.PURPLE_WOOL};
        private final WitherGimmicks.Blocks blocks = new WitherGimmicks.Blocks();
        private final int[] secret = AbyssLogic.code(new Random());
        private final int[] guess = {-1, -1, -1, -1};
        private final Map<Location, Integer> slotOf = new HashMap<>();
        private final Location submit;
        private final List<BlockDisplay> board = new ArrayList<>();
        private final Location boardAt;
        private final Vector side;
        private final Map<UUID, Long> cool = new HashMap<>();
        private int tries;
        private boolean ok, out;
        private final Random rnd = new Random();

        Lock(CHPlay plugin, RaidService.Run r) {
            this.plugin = plugin;
            this.start = System.currentTimeMillis();
            Location c = r.def.bossAt;
            int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
            int[] d = dirs[rnd.nextInt(4)];
            side = new Vector(-d[1], 0, d[0]);
            for (int k = 0; k < 4; k++) {
                double off = k * 2.5 - 3.75;
                Location l = ground(c, d[0] * 6 + side.getX() * off, d[1] * 6 + side.getZ() * off).getBlock().getLocation();
                blocks.set(l, Material.LIGHT_GRAY_WOOL);
                slotOf.put(l, k);
            }
            submit = ground(c, d[0] * 3.5, d[1] * 3.5).getBlock().getLocation();
            blocks.set(submit, Material.LODESTONE);
            boardAt = ground(c, d[0] * 10, d[1] * 10).getBlock().getLocation().add(0.5, 0, 0.5);
            title(r, "&5심연의 자물쇠", "");
            sound(r, Sound.BLOCK_IRON_DOOR_CLOSE, 0.6f);
        }

        private void peg(double along, double up, Material m, float size) {
            Location l = boardAt.clone().add(side.clone().multiply(along)).add(0, up, 0);
            board.add(l.getWorld().spawn(l, BlockDisplay.class, e -> {
                e.setBlock(m.createBlockData());
                e.setTransformation(new Transformation(new Vector3f(-size / 2, 0, -size / 2), new AxisAngle4f(), new Vector3f(size, size, size), new AxisAngle4f()));
                e.setBrightness(new Display.Brightness(15, 15));
                e.setPersistent(false);
            }));
        }

        @Override
        public String label() {
            return "심연의 자물쇠 " + tries + "/" + TRIES + " · " + Math.max(0, (LAST - (System.currentTimeMillis() - start)) / 1000 + 1) + "초";
        }

        @Override
        public boolean onClickBlock(RaidService.Run r, Player p, Block b) {
            Location l = b.getLocation();
            Integer k = slotOf.get(l);
            boolean isSubmit = l.equals(submit);
            if (k == null && !isSubmit) return false;
            if (ok || out) return true;
            long now = System.currentTimeMillis();
            Long last = cool.get(p.getUniqueId());
            if (last != null && now - last < 200) return true;
            cool.put(p.getUniqueId(), now);
            if (k != null) {
                guess[k] = (guess[k] + 1) % WOOL.length;
                blocks.set(l, WOOL[guess[k]]);
                l.getWorld().playSound(l, Sound.BLOCK_WOOL_PLACE, 0.2f, 1f + guess[k] * 0.1f);
                return true;
            }
            for (int g : guess) if (g < 0) {
                l.getWorld().playSound(l, Sound.BLOCK_NOTE_BLOCK_BASS, 0.2f, 0.5f);
                return true;
            }
            int[] s = AbyssLogic.score(secret, guess);
            double up = 0.6 + tries * 0.55;
            for (int i = 0; i < 4; i++) peg(i * 0.55 - 2.4, up, WOOL[guess[i]], 0.45f);
            int n = 0;
            for (int i = 0; i < s[0]; i++) peg(0.4 + 0.35 * n++, up + 0.1, Material.LIME_CONCRETE, 0.25f);
            for (int i = 0; i < s[1]; i++) peg(0.4 + 0.35 * n++, up + 0.1, Material.YELLOW_CONCRETE, 0.25f);
            tries++;
            if (s[0] == 4) {
                ok = true;
                l.getWorld().playSound(l, Sound.BLOCK_IRON_DOOR_OPEN, 0.2f, 1f);
            } else {
                soft(p, 0.2);
                l.getWorld().playSound(l, Sound.BLOCK_CHAIN_BREAK, 0.2f, 0.7f);
                if (tries >= TRIES) out = true;
            }
            return true;
        }

        @Override
        public boolean tick(RaidService.Run r, long now) {
            if (ok) return false;
            if (out || now - start >= LAST) {
                List<Player> a = r.alive();
                if (!a.isEmpty()) kill(plugin, a.get(rnd.nextInt(a.size())), "");
                return false;
            }
            return true;
        }

        @Override
        public void end(RaidService.Run r, boolean cleanup) {
            for (BlockDisplay b : board) b.remove();
            blocks.restoreAll();
            if (cleanup) return;
            if (ok) {
                title(r, "&a자물쇠가 열렸어요!", "&e푸라카스가 쓰러졌어요 · 지금 공격하세요!");
                stun(r, 7000);
            } else title(r, "&7자물쇠가 잠겼어요", "");
        }
    }

    // ================================================================ 심연의 메아리

    static final class Echo implements Gimmick {
        private static final List<String> POOL = List.of("sonic", "lantern", "trust", "totem", "eyes", "circuit", "rollcall", "stones",
                "pulse", "cocoon", "rhythm", "ores", "shell", "quake", "hourglass", "sphinx");
        private final Gimmick inner;

        Echo(CHPlay plugin, RaidService.Run r) {
            List<String> l = new ArrayList<>(POOL);
            Collections.shuffle(l);
            Gimmick g = null;
            for (String s : l) {
                try {
                    g = RaidGimmicks.create(plugin, s, r);
                } catch (Throwable t) {
                    g = null;
                }
                if (g != null) break;
            }
            inner = g;
            Location c = r.def.bossAt;
            c.getWorld().spawnParticle(Particle.REVERSE_PORTAL, c.clone().add(0, 2, 0), 200, 3, 2, 3, 0.1);
            sound(r, Sound.ENTITY_WARDEN_SONIC_CHARGE, 0.5f);
        }

        @Override
        public String label() {
            return inner == null ? "심연의 메아리" : "메아리 · " + inner.label();
        }

        @Override
        public boolean tick(RaidService.Run r, long now) {
            return inner != null && inner.tick(r, now);
        }

        @Override
        public void end(RaidService.Run r, boolean cleanup) {
            if (inner != null) inner.end(r, cleanup);
        }

        @Override
        public void onAttack(RaidService.Run r, Player p, Entity target) {
            if (inner != null) inner.onAttack(r, p, target);
        }

        @Override
        public boolean onClickBlock(RaidService.Run r, Player p, Block b) {
            return inner != null && inner.onClickBlock(r, p, b);
        }

        @Override
        public boolean onPreAttack(RaidService.Run r, Player p, Entity target) {
            return inner != null && inner.onPreAttack(r, p, target);
        }
    }
}
