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
 *  raids.yml: gimmicks: ["14:silence", "7:lantern"]
 *
 *  silence  — 숨죽이기: 어둠 속에서 워든이 진동을 들어요. 10초 동안 걷거나 뛰거나 때리면(웅크려 걷기는 OK)
 *             그 사람에게 음파 폭발 (최대 체력의 55%)
 *  lantern  — 영혼 등불 지키기: 경기장에 등불(살아 있는 파티원 수만큼, 최소 2)이 생기고
 *             워든이 영혼 도깨비불을 날려 보내요. 도깨비불을 때려 없애 등불을 지키세요.
 *             등불 하나라도 꺼지면 전원 큰 피해 · 워든 1줄 회복. 버티면 워든이 8초 동안 쓰러져요.
 */
final class RaidGimmicks {

    interface Gimmick {
        String label();

        /** false 를 돌려주면 끝 */
        boolean tick(RaidService.Run r, long now);

        void end(RaidService.Run r, boolean cleanup);

        default void onAttack(RaidService.Run r, Player p, Entity target) {}
    }

    private RaidGimmicks() {}

    static Gimmick create(CHPlay plugin, String type, RaidService.Run r) {
        return switch (type.toLowerCase(Locale.ROOT)) {
            case "silence" -> new Silence(plugin, r);
            case "lantern" -> new Lantern(plugin, r);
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
            title(r, "&3숨죽이기", "&7워든이 진동을 들어요 · &f3초 뒤부터 움직이지 마세요");
            sound(r, Sound.ENTITY_WARDEN_ROAR, 0.8f);
            for (Player p : r.alive())
                p.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS, (int) ((PREP + LISTEN) / 50) + 20, 0, false, false, false));
        }

        @Override
        public String label() {
            long t = System.currentTimeMillis() - start;
            if (t < PREP) return "숨죽이기 준비 " + ((PREP - t) / 1000 + 1);
            return "숨죽이기 · 움직이지 마세요 " + Math.max(0, (PREP + LISTEN - t) / 1000 + 1);
        }

        @Override
        public boolean tick(RaidService.Run r, long now) {
            long t = now - start;
            if (t >= PREP + LISTEN) {
                title(r, "&a잘 버텼어요!", "&7워든이 다시 깨어나요");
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
            hurt(p, 0.55);
            p.setVelocity(d.clone().multiply(1.2).setY(0.5));
            plugin.msg(p, "&3진동을 들켰어요! &7(웅크리고 천천히 움직이면 괜찮아요)");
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
        private long nextWisp;
        private boolean failed;
        private final Random rnd = new Random();

        Lantern(CHPlay plugin, RaidService.Run r) {
            this.plugin = plugin;
            this.start = System.currentTimeMillis();
            this.nextWisp = start + PREP;
            int n = Math.max(2, r.alive().size());
            Location c = r.def.bossAt.clone();
            World w = c.getWorld();
            for (int i = 0; i < n; i++) {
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
            title(r, "&b영혼 등불 지키기", "&7도깨비불을 때려서 등불을 지키세요!");
            sound(r, Sound.ENTITY_WARDEN_EMERGE, 1f);
            if (r.boss != null) r.boss.setAI(false);
        }

        private void refresh() {
            for (int i = 0; i < labels.size(); i++) {
                int lf = life.get(i);
                labels.get(i).text(Text.c(lf <= 0 ? "&8꺼진 등불" : "&b" + "❤".repeat(lf) + "&8" + "❤".repeat(3 - lf)));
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
                    if (life.get(i) <= 0) {
                        failed = true;
                        lamps.get(i).setBlock(Material.LANTERN.createBlockData());
                        lamps.get(i).setGlowing(false);
                        return false;
                    }
                    continue;
                }
                d.normalize().multiply(0.16);
                Location nl = v.getLocation().add(d);
                nl.setDirection(d);
                v.teleport(nl);
                v.getWorld().spawnParticle(Particle.SOUL_FIRE_FLAME, nl, 1, 0.05, 0.05, 0.05, 0);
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
                title(r, "&c등불이 꺼졌어요", "&7워든의 음파가 경기장을 휩쓸어요");
                sound(r, Sound.ENTITY_WARDEN_SONIC_BOOM, 0.7f);
                for (Player p : r.alive()) hurt(p, 0.7);
                if (r.boss != null && r.boss.isValid()) {
                    double line = maxHp(r.boss) / Math.max(1, r.def.lines);
                    r.boss.setHealth(Math.min(maxHp(r.boss), r.boss.getHealth() + line));
                    r.boss.setAI(true);
                }
            } else {
                title(r, "&a등불을 지켰어요!", "&e워든이 쓰러졌어요 · 지금 공격하세요!");
                sound(r, Sound.ENTITY_WARDEN_DEATH, 1.4f);
                r.stunUntil = System.currentTimeMillis() + 8000;
            }
        }
    }
}
