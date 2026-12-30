package com.ch.play.raid;

import com.ch.play.CHPlay;
import com.ch.play.Text;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.entity.*;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.*;

/**
 * 레이드 기믹 (보스 체력 줄이 정해진 수가 되면 발동)
 *  raids.yml: gimmicks: ["64:silence", "48:sonic", "32:sensor", "16:lantern"]
 *  실패하면 그 사람만 즉사해요.
 *
 *  silence — 숨죽이기: 어둠 속 10초, 걷기 · 뛰기 · 점프 · 공격하면 즉사 (웅크려 천천히는 OK)
 *  sonic   — 음파 피하기: 표식 대상 뒤(워든 반대쪽)에 숨어야 살아요. 대상을 계속 바꿔 10번
 *  sensor  — 스컬크 센서 부수기: 내 이름이 적힌 센서를 20초 안에 좌클릭으로 부수기
 *  lantern — 영혼 등불 지키기: 내 등불(❤3)을 도깨비불로부터 25초 지키기. 끝나면 워든 8초 쓰러짐
 */
final class RaidGimmicks {

    interface Gimmick {
        String label();

        /** false 를 돌려주면 끝 */
        boolean tick(RaidService.Run r, long now);

        void end(RaidService.Run r, boolean cleanup);

        default void onAttack(RaidService.Run r, Player p, Entity target) {}

        default boolean onClickBlock(RaidService.Run r, Player p, org.bukkit.block.Block b) { return false; }

        /** 생물이 아닌 것(해골 · 수정)을 칠 때. true 면 원래 공격은 막아요 */
        default boolean onPreAttack(RaidService.Run r, Player p, Entity target) { return false; }
    }

    private RaidGimmicks() {}

    static final List<String> NAMES = List.of("silence", "sonic", "sensor", "lantern", "trust", "totem", "chain", "order",
            "eyes", "bomb", "prophet", "circuit", "rollcall", "mirror", "stones", "chess",
            "webcut", "pulse", "pair", "cocoon", "rhythm", "pipes", "cooling", "ores",
            "shell", "scale", "quake", "mosaic",
            "hourglass", "glyphs", "sphinx", "mummies",
            "warmap", "arrows", "anger", "offering",
            "portals", "shadows", "lock", "echo", "bolt", "stars", "thunder", "stairs");

    static Gimmick create(CHPlay plugin, String type, RaidService.Run r) {
        return switch (type.toLowerCase(Locale.ROOT)) {
            case "silence" -> new Silence(plugin, r);
            case "lantern" -> new Lantern(plugin, r);
            case "sonic" -> new Sonic(plugin, r);
            case "sensor" -> new Sensor(plugin, r);
            case "order" -> new WitherGimmicks.Order(plugin, r);
            case "trust" -> new WitherGimmicks.Trust(plugin, r);
            case "totem" -> new WitherGimmicks.Totem(plugin, r);
            case "chain" -> new WitherGimmicks.Chain(plugin, r);
            case "eyes" -> new DragonGimmicks.Eyes(plugin, r);
            case "prophet" -> new DragonGimmicks.Prophet(plugin, r);
            case "bomb" -> new DragonGimmicks.Bomb(plugin, r);
            case "circuit" -> new DragonGimmicks.Circuit(plugin, r);
            case "rollcall" -> new SkeletonGimmicks.Rollcall(plugin, r);
            case "mirror" -> new SkeletonGimmicks.Mirror(plugin, r);
            case "stones" -> new SkeletonGimmicks.Stones(plugin, r);
            case "chess" -> new SkeletonGimmicks.Chess(plugin, r);
            case "webcut" -> new SpiderGimmicks.WebCut(plugin, r);
            case "pulse" -> new SpiderGimmicks.Pulse(plugin, r);
            case "pair" -> new SpiderGimmicks.Pair(plugin, r);
            case "cocoon" -> new SpiderGimmicks.Cocoon(plugin, r);
            case "rhythm" -> new EmberGimmicks.Rhythm(plugin, r);
            case "pipes" -> new EmberGimmicks.Pipes(plugin, r);
            case "cooling" -> new EmberGimmicks.Cooling(plugin, r);
            case "ores" -> new EmberGimmicks.Ores(plugin, r);
            case "shell" -> new RockGimmicks.Shell(plugin, r);
            case "scale" -> new RockGimmicks.Scale(plugin, r);
            case "quake" -> new RockGimmicks.Quake(plugin, r);
            case "mosaic" -> new RockGimmicks.Mosaic(plugin, r);
            case "hourglass" -> new AnubisGimmicks.Hourglass(plugin, r);
            case "glyphs" -> new AnubisGimmicks.Glyphs(plugin, r);
            case "sphinx" -> new AnubisGimmicks.Sphinx(plugin, r);
            case "mummies" -> new AnubisGimmicks.Mummies(plugin, r);
            case "warmap" -> new KraganGimmicks.WarMap(plugin, r);
            case "arrows" -> new KraganGimmicks.Arrows(plugin, r);
            case "anger" -> new KraganGimmicks.Anger(plugin, r);
            case "offering" -> new KraganGimmicks.Offering(plugin, r);
            case "portals" -> new FuracasGimmicks.Portals(plugin, r);
            case "shadows" -> new FuracasGimmicks.Shadows(plugin, r);
            case "lock" -> new FuracasGimmicks.Lock(plugin, r);
            case "echo" -> new FuracasGimmicks.Echo(plugin, r);
            case "bolt" -> new ZeusGimmicks.Bolt(plugin, r);
            case "stars" -> new ZeusGimmicks.Stars(plugin, r);
            case "thunder" -> new ZeusGimmicks.Thunder(plugin, r);
            case "stairs" -> new ZeusGimmicks.Stairs(plugin, r);
            default -> null;
        };
    }

    static void title(RaidService.Run r, String t, String s) {
        for (Player p : r.alive()) p.showTitle(net.kyori.adventure.title.Title.title(Text.c(t), Text.c(s),
                net.kyori.adventure.title.Title.Times.times(java.time.Duration.ofMillis(150), java.time.Duration.ofMillis(2200), java.time.Duration.ofMillis(400))));
    }

    static void sound(RaidService.Run r, Sound s, float pitch) {
        for (Player p : r.online()) p.playSound(p.getLocation(), s, 0.2f, pitch);
    }

    static double maxHp(LivingEntity e) {
        AttributeInstance a = e.getAttribute(Attribute.MAX_HEALTH);
        return a == null ? 20 : a.getValue();
    }

    static void kill(CHPlay plugin, Player p, String why) {
        if (p.isDead() || p.getGameMode() == GameMode.SPECTATOR) return;
        plugin.msg(p, "&c☠ 쓰러졌어요"); // 이유는 알려주지 않아요 (힌트 없음)
        p.getWorld().spawnParticle(Particle.SCULK_SOUL, p.getLocation().add(0, 1, 0), 20, 0.4, 0.6, 0.4, 0.03);
        p.setHealth(0);
    }

    static Location ground(Location c, double x, double z) {
        Location l = c.clone().add(x, 0, z);
        World w = l.getWorld();
        int top = w.getHighestBlockYAt(l.getBlockX(), l.getBlockZ());
        l.setY(top + 1 > c.getY() + 6 ? c.getBlockY() : top + 1);
        return l;
    }

    static void hurt(Player p, double ratio) {
        double dmg = maxHp(p) * ratio;
        if (p.getHealth() - dmg <= 0) p.setHealth(0);
        else p.setHealth(p.getHealth() - dmg);
        p.playHurtAnimation(0);
    }

    // ------------------------------------------------------------------ 숨죽이기

    static final class Silence implements Gimmick {
        private final CHPlay plugin;
        private final long start;
        private final Map<UUID, Location> last = new HashMap<>();
        private final Map<UUID, Long> hitAt = new HashMap<>();
        private static final long PREP = 3000, LISTEN = 10000;

        Silence(CHPlay plugin, RaidService.Run r) {
            this.plugin = plugin;
            this.start = System.currentTimeMillis();
            title(r, "&3숨죽이기", "");
            sound(r, Sound.ENTITY_WARDEN_ROAR, 0.8f);
            for (Player p : r.alive())
                p.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS, (int) ((PREP + LISTEN) / 50) + 20, 0, false, false, false));
        }

        @Override
        public String label() {
            long t = System.currentTimeMillis() - start;
            if (t < PREP) return "숨죽이기 준비 " + ((PREP - t) / 1000 + 1);
            return "숨죽이기 " + Math.max(0, (PREP + LISTEN - t) / 1000 + 1);
        }

        @Override
        public boolean tick(RaidService.Run r, long now) {
            long t = now - start;
            if (t >= PREP + LISTEN) {
                title(r, "&a잘 버텼어요!", "");
                return false;
            }
            for (Player p : r.alive()) {
                Location l = p.getLocation();
                Location prev = last.put(p.getUniqueId(), l);
                if (t < PREP || prev == null || prev.getWorld() != l.getWorld()) continue;
                double dx = l.getX() - prev.getX(), dz = l.getZ() - prev.getZ(), dy = l.getY() - prev.getY();
                double moved = Math.sqrt(dx * dx + dz * dz);
                boolean noisy = (moved > 0.12 && !p.isSneaking()) || dy > 0.2 || p.isSprinting();
                if (noisy) vibrate(r, p, now);
                else if (now % 1000 < 60) p.spawnParticle(Particle.SCULK_CHARGE_POP, l.clone().add(0, 0.2, 0), 2, 0.3, 0, 0.3, 0);
            }
            return true;
        }

        private void vibrate(RaidService.Run r, Player p, long now) {
            Long h = hitAt.get(p.getUniqueId());
            if (h != null && now - h < 1500) return;
            hitAt.put(p.getUniqueId(), now);
            Location from = r.boss != null && r.boss.isValid() ? r.boss.getEyeLocation() : p.getLocation();
            Vector d = p.getEyeLocation().toVector().subtract(from.toVector());
            double len = d.length();
            d.normalize();
            for (double i = 0; i < len; i += 0.7)
                p.getWorld().spawnParticle(Particle.SONIC_BOOM, from.clone().add(d.clone().multiply(i)), 1, 0, 0, 0, 0);
            p.getWorld().playSound(p.getLocation(), Sound.ENTITY_WARDEN_SONIC_BOOM, 0.2f, 1f);
            kill(plugin, p, "진동을 들켰어요!");
        }

        @Override
        public void onAttack(RaidService.Run r, Player p, Entity target) {
            if (System.currentTimeMillis() - start >= PREP) vibrate(r, p, System.currentTimeMillis());
        }

        @Override
        public void end(RaidService.Run r, boolean cleanup) {
            for (Player p : r.online()) p.removePotionEffect(PotionEffectType.DARKNESS);
        }
    }

    // ------------------------------------------------------------------ 영혼 등불

    static final class Lantern implements Gimmick {
        private final CHPlay plugin;
        private final long start;
        private static final long PREP = 3000, LAST = 25000;
        private final List<Location> spots = new ArrayList<>();
        private final List<Integer> life = new ArrayList<>();
        private final List<BlockDisplay> lamps = new ArrayList<>();
        private final List<TextDisplay> labels = new ArrayList<>();
        private final Map<Vex, Integer> wisps = new HashMap<>();
        private final List<UUID> owner = new ArrayList<>();
        private final List<String> ownerName = new ArrayList<>();
        private long nextWisp;
        private boolean failed;
        private final Random rnd = new Random();

        Lantern(CHPlay plugin, RaidService.Run r) {
            this.plugin = plugin;
            this.start = System.currentTimeMillis();
            this.nextWisp = start + PREP;
            List<Player> who = r.alive();
            int n = who.size();
            Location c = r.def.bossAt.clone();
            World w = c.getWorld();
            for (int i = 0; i < n; i++) {
                owner.add(who.get(i).getUniqueId());
                ownerName.add(who.get(i).getName());
                double a = Math.PI * 2 * i / n + Math.PI / 4;
                Location l = c.clone().add(Math.cos(a) * 9, 0, Math.sin(a) * 9);
                Block top = w.getHighestBlockAt(l.getBlockX(), l.getBlockZ());
                double y = top.getY() + 1 > c.getY() + 6 ? c.getY() : top.getY() + 1;
                l.setY(y);
                spots.add(l.clone().add(0, 0, 0));
                life.add(3);
                BlockDisplay bd = w.spawn(l.clone().add(-0.5, 0, -0.5), BlockDisplay.class, e -> {
                    e.setBlock(Material.SOUL_LANTERN.createBlockData());
                    e.setTransformation(new Transformation(new Vector3f(-0.5f, 0, -0.5f), new AxisAngle4f(), new Vector3f(2f, 2f, 2f), new AxisAngle4f()));
                    e.setBrightness(new Display.Brightness(15, 15));
                    e.setPersistent(false);
                    e.setGlowing(true);
                    e.setGlowColorOverride(Color.AQUA);
                });
                lamps.add(bd);
                TextDisplay td = w.spawn(l.clone().add(0, 2.8, 0), TextDisplay.class, e -> {
                    e.setBillboard(Display.Billboard.CENTER);
                    e.setPersistent(false);
                    e.setBackgroundColor(Color.fromARGB(110, 0, 0, 0));
                });
                labels.add(td);
            }
            refresh();
            title(r, "&b영혼 등불 지키기", "");
            sound(r, Sound.ENTITY_WARDEN_EMERGE, 1f);
            if (r.boss != null) r.boss.setAI(false);
        }

        private void refresh() {
            for (int i = 0; i < labels.size(); i++) {
                int lf = life.get(i);
                labels.get(i).text(Text.c("&f" + ownerName.get(i) + "의 등불\n" + (lf <= 0 ? "&8꺼짐" : "&b" + "❤".repeat(lf) + "&8" + "❤".repeat(3 - lf))));
            }
        }

        @Override
        public String label() {
            long t = System.currentTimeMillis() - start;
            return "영혼 등불 지키기 " + Math.max(0, (PREP + LAST - t) / 1000 + 1) + "초";
        }

        @Override
        public boolean tick(RaidService.Run r, long now) {
            long t = now - start;
            Location from = r.def.bossAt.clone().add(0, 3, 0);
            // 도깨비불 날리기
            if (t >= PREP && t < PREP + LAST - 2000 && now >= nextWisp) {
                nextWisp = now + Math.max(500, 1300 - (t / 6000) * 150);
                List<Integer> lit = new ArrayList<>();
                for (int i = 0; i < life.size(); i++) if (life.get(i) > 0) lit.add(i);
                if (!lit.isEmpty()) {
                    int target = lit.get(rnd.nextInt(lit.size()));
                    Vex v = from.getWorld().spawn(from, Vex.class, e -> {
                        e.setAI(false);
                        e.setPersistent(false);
                        e.setSilent(true);
                        e.setGlowing(true);
                        AttributeInstance a = e.getAttribute(Attribute.MAX_HEALTH);
                        if (a != null) a.setBaseValue(1);
                        e.setHealth(1);
                        e.customName(Text.c("&b도깨비불"));
                    });
                    wisps.put(v, target);
                }
            }
            // 이동 · 등불 닿기
            for (Iterator<Map.Entry<Vex, Integer>> it = wisps.entrySet().iterator(); it.hasNext(); ) {
                Map.Entry<Vex, Integer> e = it.next();
                Vex v = e.getKey();
                if (!v.isValid() || v.isDead()) {
                    if (v.isDead()) v.getWorld().spawnParticle(Particle.SOUL, v.getLocation(), 8, 0.2, 0.2, 0.2, 0.02);
                    it.remove();
                    continue;
                }
                Location goal = spots.get(e.getValue()).clone().add(0, 1.2, 0);
                Vector d = goal.toVector().subtract(v.getLocation().toVector());
                if (d.lengthSquared() < 0.8) {
                    v.remove();
                    it.remove();
                    int i = e.getValue();
                    life.set(i, life.get(i) - 1);
                    goal.getWorld().spawnParticle(Particle.SOUL_FIRE_FLAME, goal, 20, 0.4, 0.4, 0.4, 0.03);
                    goal.getWorld().playSound(goal, Sound.BLOCK_SCULK_SHRIEKER_SHRIEK, 0.2f, 1.4f);
                    refresh();
                    if (life.get(i) == 0) {
                        lamps.get(i).setBlock(Material.LANTERN.createBlockData());
                        lamps.get(i).setGlowing(false);
                        Player o = Bukkit.getPlayer(owner.get(i));
                        if (o != null) kill(plugin, o, "내 등불이 꺼졌어요...");
                    }
                    continue;
                }
                d.normalize().multiply(0.16);
                Location nl = v.getLocation().add(d);
                nl.setDirection(d);
                v.teleport(nl);
                v.getWorld().spawnParticle(Particle.SOUL_FIRE_FLAME, nl, 1, 0.05, 0.05, 0.05, 0);
            }
            boolean anyLit = false;
            for (int lf : life) if (lf > 0) anyLit = true;
            if (!anyLit) {
                failed = true;
                return false;
            }
            if (t >= PREP + LAST && wisps.isEmpty()) return false;
            if (t >= PREP + LAST + 4000) return false;
            return true;
        }

        @Override
        public void end(RaidService.Run r, boolean cleanup) {
            for (Vex v : wisps.keySet()) v.remove();
            wisps.clear();
            for (BlockDisplay b : lamps) b.remove();
            for (TextDisplay t : labels) t.remove();
            if (cleanup) return;
            if (failed) {
                title(r, "&c등불이 모두 꺼졌어요", "");
            } else {
                title(r, "&a등불을 지켰어요!", "&e워든이 쓰러졌어요 · 지금 공격하세요!");
                sound(r, Sound.ENTITY_WARDEN_DEATH, 1.4f);
                r.stunUntil = System.currentTimeMillis() + 8000;
            }
        }
    }

    // ------------------------------------------------------------------ 음파 피하기

    static final class Sonic implements Gimmick {
        private final CHPlay plugin;
        private static final int ROUNDS = 10;
        private static final long CHARGE = 4000, GAP = 2500;
        private int round;
        private long roundAt;
        private Player target;
        private final Set<UUID> used = new HashSet<>();
        private UUID lastTarget;
        private final Random rnd = new Random();

        Sonic(CHPlay plugin, RaidService.Run r) {
            this.plugin = plugin;
            title(r, "&3음파 피하기", "");
            sound(r, Sound.ENTITY_WARDEN_ANGRY, 0.8f);
            next(r);
        }

        private void next(RaidService.Run r) {
            round++;
            roundAt = System.currentTimeMillis();
            List<Player> a = r.alive();
            // 모두 한 번씩 찍힐 때까지 안 겹치고, 바로 전 사람은 다시 안 걸려요
            List<Player> fresh = new ArrayList<>();
            for (Player p : a) if (!used.contains(p.getUniqueId())) fresh.add(p);
            if (fresh.isEmpty()) {
                used.clear();
                for (Player p : a) if (!p.getUniqueId().equals(lastTarget)) fresh.add(p);
                if (fresh.isEmpty()) fresh.addAll(a);
            }
            target = fresh.isEmpty() ? null : fresh.get(rnd.nextInt(fresh.size()));
            if (target == null) return;
            used.add(target.getUniqueId());
            lastTarget = target.getUniqueId();
            target.setGlowing(true);
            sound(r, Sound.ENTITY_WARDEN_SONIC_CHARGE, 1f);
        }

        @Override
        public String label() {
            long t = System.currentTimeMillis() - roundAt;
            return "음파 피하기 " + round + "/" + ROUNDS + (t < CHARGE ? " · " + ((CHARGE - t) / 1000 + 1) : "");
        }

        @Override
        public boolean tick(RaidService.Run r, long now) {
            if (r.boss == null || !r.boss.isValid()) return false;
            long t = now - roundAt;
            Location from = r.boss.getLocation().add(0, 1.2, 0);
            if (target != null && t < CHARGE) {
                // 표식 · 모으는 빛
                target.getWorld().spawnParticle(Particle.SCULK_CHARGE_POP, target.getLocation().add(0, 2.4, 0), 4, 0.3, 0.1, 0.3, 0);
                from.getWorld().spawnParticle(Particle.SCULK_SOUL, from, 3, 0.4, 0.4, 0.4, 0.01);
                if (target.isDead() || !target.isOnline() || target.getGameMode() == GameMode.SPECTATOR) {
                    target.setGlowing(false);
                    next(r);
                }
                return true;
            }
            if (target != null && t >= CHARGE) fire(r, from);
            if (t >= CHARGE + GAP) {
                if (round >= ROUNDS || r.alive().isEmpty()) return false;
                next(r);
            }
            return true;
        }

        private void fire(RaidService.Run r, Location from) {
            Player tg = target;
            target = null;
            tg.setGlowing(false);
            Vector dir = tg.getLocation().toVector().subtract(from.toVector()).setY(0);
            if (dir.lengthSquared() < 0.01) dir = new Vector(0, 0, 1);
            dir.normalize();
            double dist = tg.getLocation().toVector().subtract(from.toVector()).setY(0).length();
            for (double i = 0; i < dist; i += 0.8)
                from.getWorld().spawnParticle(Particle.SONIC_BOOM, from.clone().add(dir.clone().multiply(i)), 1, 0, 0, 0, 0);
            sound(r, Sound.ENTITY_WARDEN_SONIC_BOOM, 1f);
            for (Player p : r.alive()) {
                if (p == tg) continue;
                Vector rel = p.getLocation().toVector().subtract(tg.getLocation().toVector()).setY(0);
                double along = rel.dot(dir);
                double side = rel.clone().subtract(dir.clone().multiply(along)).length();
                boolean safe = along > 0.2 && along < 6 && side < 1.3;
                if (!safe) kill(plugin, p, "음파에 맞았어요!");
            }
            tg.setVelocity(dir.clone().multiply(0.6).setY(0.3));
        }

        @Override
        public void end(RaidService.Run r, boolean cleanup) {
            if (target != null) target.setGlowing(false);
            if (!cleanup) title(r, "&a음파를 버텼어요!", "");
        }
    }

    // ------------------------------------------------------------------ 스컬크 센서 부수기

    static final class Sensor implements Gimmick {
        private final CHPlay plugin;
        private final long start;
        private static final long LAST = 20000;
        private final Map<Location, UUID> owner = new LinkedHashMap<>();
        private final Map<Location, org.bukkit.block.data.BlockData> before = new HashMap<>();
        private final Map<Location, TextDisplay> labels = new HashMap<>();
        private final Set<Location> broken = new HashSet<>();
        private final Random rnd = new Random();

        Sensor(CHPlay plugin, RaidService.Run r) {
            this.plugin = plugin;
            this.start = System.currentTimeMillis();
            List<Player> who = r.alive();
            Location c = r.def.bossAt;
            int n = who.size();
            double base = rnd.nextDouble() * Math.PI * 2;
            for (int i = 0; i < n; i++) {
                double a = base + Math.PI * 2 * i / n;
                double rad = 7 + rnd.nextDouble() * 5;
                Location l = ground(c, Math.cos(a) * rad, Math.sin(a) * rad).getBlock().getLocation();
                Block b = l.getBlock();
                before.put(l, b.getBlockData());
                b.setType(Material.SCULK_SENSOR, false);
                owner.put(l, who.get(i).getUniqueId());
                String nm = who.get(i).getName();
                labels.put(l, l.getWorld().spawn(l.clone().add(0.5, 1.6, 0.5), TextDisplay.class, e -> {
                    e.setBillboard(Display.Billboard.CENTER);
                    e.setPersistent(false);
                    e.setBackgroundColor(Color.fromARGB(110, 0, 0, 0));
                    e.text(Text.c("&b" + nm + ""));
                }));
            }
            title(r, "&3스컬크 센서", "");
            sound(r, Sound.BLOCK_SCULK_SENSOR_CLICKING, 0.8f);
        }

        @Override
        public String label() {
            long left = Math.max(0, (LAST - (System.currentTimeMillis() - start)) / 1000 + 1);
            return "스컬크 센서 부수기 " + broken.size() + "/" + owner.size() + " · " + left + "초";
        }

        @Override
        public boolean onClickBlock(RaidService.Run r, Player p, Block b) {
            Location l = b.getLocation();
            UUID o = owner.get(l);
            if (o == null) return false;
            if (broken.contains(l)) return true;
            if (!o.equals(p.getUniqueId())) {
                return true;
            }
            broken.add(l);
            restore(l);
            l.getWorld().spawnParticle(Particle.SCULK_CHARGE_POP, l.clone().add(0.5, 0.5, 0.5), 20, 0.3, 0.3, 0.3, 0.05);
            l.getWorld().playSound(l, Sound.BLOCK_SCULK_SENSOR_BREAK, 0.2f, 1f);
            return true;
        }

        private void restore(Location l) {
            org.bukkit.block.data.BlockData d = before.get(l);
            if (d != null) l.getBlock().setBlockData(d, false);
            TextDisplay t = labels.remove(l);
            if (t != null) t.remove();
        }

        @Override
        public boolean tick(RaidService.Run r, long now) {
            if (broken.size() >= owner.size()) return false;
            if (now - start >= LAST) {
                for (Map.Entry<Location, UUID> e : owner.entrySet()) {
                    if (broken.contains(e.getKey())) continue;
                    Player p = Bukkit.getPlayer(e.getValue());
                    if (p != null) kill(plugin, p, "센서가 울렸어요!");
                }
                return false;
            }
            if (now % 1000 < 260)
                for (Location l : owner.keySet())
                    if (!broken.contains(l)) l.getWorld().spawnParticle(Particle.SCULK_SOUL, l.clone().add(0.5, 1, 0.5), 2, 0.2, 0.3, 0.2, 0);
            return true;
        }

        @Override
        public void end(RaidService.Run r, boolean cleanup) {
            for (Location l : new ArrayList<>(owner.keySet())) restore(l);
            if (!cleanup) title(r, "&a센서 정리 끝!", "");
        }
    }
}
