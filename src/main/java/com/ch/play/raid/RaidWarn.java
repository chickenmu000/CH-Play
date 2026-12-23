package com.ch.play.raid;

import com.ch.play.CHPlay;
import io.lumine.mythic.api.adapters.AbstractEntity;
import io.lumine.mythic.api.adapters.AbstractLocation;
import io.lumine.mythic.api.config.MythicLineConfig;
import io.lumine.mythic.api.skills.INoTargetSkill;
import io.lumine.mythic.api.skills.ITargetedEntitySkill;
import io.lumine.mythic.api.skills.ITargetedLocationSkill;
import io.lumine.mythic.api.skills.SkillMetadata;
import io.lumine.mythic.api.skills.SkillResult;
import io.lumine.mythic.bukkit.BukkitAdapter;
import io.lumine.mythic.bukkit.events.MythicMechanicLoadEvent;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.AxisAngle4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * 장판 예고 (MythicMobs 메카닉 raidwarn)
 *  바닥에 빨간 장판이 깔리고 안쪽부터 차올라요. 꽉 차는 순간 안에 있는 사람이 피해를 받아요.
 *  피해 = 최대 체력 × pct + flat (flat 은 RPG 체력 숫자 기준)
 *
 *  - raidwarn{shape=circle;r=5;time=30;pct=0.15;flat=100} @target     원형 (대상 위치)
 *  - raidwarn{shape=donut;r=12;inner=5;time=40} @self                 도넛 (안쪽은 안전)
 *  - raidwarn{shape=cone;r=7;angle=100;time=20} @target                부채꼴 (나 → 대상 방향)
 *  - raidwarn{shape=line;r=24;w=3;time=30} @target                     직선 (나 → 대상 방향)
 *  - raidwarn{shape=cross;r=14;w=3;time=35} @self                      십자
 *  - raidwarn{shape=cone;r=4;angle=120;time=0} @target                 time=0 이면 장판 없이 바로 맞는 평타
 *  - raidwarn{shape=multi;count=5;r=3.5;spread=12;time=40} @self       여러 개 원 (무작위 위치)
 *  대상 없이 @self 로 쓰면 보스가 보는 방향을 써요.
 */
public final class RaidWarn implements Listener {

    private static CHPlay PLUGIN;
    private final CHPlay plugin;
    private io.lumine.mythic.core.skills.CustomComponentRegistry registry;

    public RaidWarn(CHPlay plugin) {
        this.plugin = plugin;
        PLUGIN = plugin;
        // MythicMobs 가 다 켜진 다음 메카닉 등록 (5.12+ 방식)
        Bukkit.getScheduler().runTask(plugin, this::register);
    }

    public static CHPlay plugin() {
        return PLUGIN;
    }

    private void register() {
        try {
            if (registry == null) registry = new io.lumine.mythic.core.skills.CustomComponentRegistry(plugin, new ArrayList<>());
            registry.registerCustomComponent(io.lumine.mythic.core.skills.CustomComponentRegistry.MythicComponentType.MECHANIC, "com.ch.play.raid.mythic");
        } catch (Throwable t) {
            plugin.getLogger().warning("[레이드] raidwarn 메카닉 등록 실패: " + t);
        }
    }

    @EventHandler
    public void onMythicReload(io.lumine.mythic.bukkit.events.MythicReloadedEvent e) {
        Bukkit.getScheduler().runTask(plugin, this::register);
    }

    /** 예전 방식 (이벤트) 도 같이 */
    @EventHandler
    public void onLoad(MythicMechanicLoadEvent e) {
        if (e.getMechanicName().equalsIgnoreCase("raidwarn") || e.getMechanicName().equalsIgnoreCase("warn"))
            e.register(new Mech(plugin, e.getConfig()));
    }

    // ------------------------------------------------------------------ 메카닉

    public static final class Mech implements INoTargetSkill, ITargetedEntitySkill, ITargetedLocationSkill {
        final CHPlay plugin;
        final String shape;
        final double r, inner, angle, w, spread, pct, flat, vr;
        final int time, count;

        public Mech(CHPlay plugin, MythicLineConfig c) {
            this.plugin = plugin;
            shape = c.getString(new String[]{"shape", "s"}, "circle").toLowerCase();
            r = c.getDouble(new String[]{"radius", "r", "length", "l"}, 5);
            inner = c.getDouble(new String[]{"inner", "ir"}, r * 0.45);
            angle = Math.min(180, c.getDouble(new String[]{"angle", "a"}, 90));
            w = c.getDouble(new String[]{"width", "w"}, 3);
            spread = c.getDouble(new String[]{"spread", "sp"}, 10);
            count = c.getInteger(new String[]{"count", "c", "amount"}, 4);
            int tt = c.getInteger(new String[]{"time", "t", "ticks"}, 30);
            time = tt <= 0 ? 0 : Math.max(5, tt); // 0 = 장판 없이 바로 때리는 평타
            pct = c.getDouble(new String[]{"pct", "percent", "p"}, 0.15);
            flat = c.getDouble(new String[]{"flat", "f"}, 100);
            vr = c.getDouble(new String[]{"vradius", "vr"}, 3);
        }

        private Entity caster(SkillMetadata d) {
            return d.getCaster().getEntity().getBukkitEntity();
        }

        @Override
        public SkillResult cast(SkillMetadata d) {
            Entity c = caster(d);
            Location at = c.getLocation();
            go(c, at, at.getDirection());
            return SkillResult.SUCCESS;
        }

        @Override
        public SkillResult castAtEntity(SkillMetadata d, AbstractEntity t) {
            Entity c = caster(d);
            Location tl = BukkitAdapter.adapt(t).getLocation();
            aimed(c, tl);
            return SkillResult.SUCCESS;
        }

        @Override
        public SkillResult castAtLocation(SkillMetadata d, AbstractLocation t) {
            aimed(caster(d), BukkitAdapter.adapt(t));
            return SkillResult.SUCCESS;
        }

        private void aimed(Entity c, Location tl) {
            Vector dir = tl.toVector().subtract(c.getLocation().toVector());
            if (dir.lengthSquared() < 0.01) dir = c.getLocation().getDirection();
            boolean fromCaster = shape.equals("cone") || shape.equals("line");
            go(c, fromCaster ? c.getLocation() : tl, dir);
        }

        private void go(Entity c, Location center, Vector dir) {
            // MythicMobs 타이머 스킬은 비동기로 돌아서, 엔티티 소환은 메인 스레드로 넘겨요
            if (!org.bukkit.Bukkit.isPrimaryThread()) {
                org.bukkit.Bukkit.getScheduler().runTask(plugin, () -> go(c, center, dir));
                return;
            }
            Vector d = dir.clone().setY(0);
            if (d.lengthSquared() < 1e-4) d = new Vector(0, 0, 1);
            d.normalize();
            Location base = ground(center);
            if (shape.equals("multi")) {
                Random rnd = new Random();
                for (int i = 0; i < count; i++) {
                    double a = rnd.nextDouble() * Math.PI * 2, rr = Math.sqrt(rnd.nextDouble()) * spread;
                    Location l = ground(base.clone().add(Math.cos(a) * rr, 0, Math.sin(a) * rr));
                    new Warn(plugin, c, "circle", l, d, r, 0, 0, 0, time + i * 4, pct, flat, vr).start();
                }
                return;
            }
            new Warn(plugin, c, shape, base, d, r, inner, angle, w, time, pct, flat, vr).start();
        }
    }

    static Location ground(Location l) {
        Location g = l.clone();
        World w = g.getWorld();
        for (int i = 0; i < 6; i++) {
            if (!g.getBlock().isPassable()) {
                g.setY(g.getBlockY() + 1);
                return g;
            }
            if (!g.clone().add(0, -1, 0).getBlock().isPassable()) {
                g.setY(g.getBlockY());
                return g;
            }
            g.add(0, -1, 0);
        }
        g.setY(l.getBlockY());
        return g;
    }

    // ------------------------------------------------------------------ 장판 하나

    static final class Warn {
        final CHPlay plugin;
        final Entity caster;
        final String shape;
        final Location c;
        final Vector fwd, right;
        final double r, inner, angle, w, pct, flat, vr;
        final int time;
        final float yaw;
        final List<BlockDisplay> parts = new ArrayList<>();
        final List<BlockDisplay> fills = new ArrayList<>();

        Warn(CHPlay plugin, Entity caster, String shape, Location c, Vector fwd, double r, double inner, double angle, double w,
             int time, double pct, double flat, double vr) {
            this.plugin = plugin;
            this.caster = caster;
            this.shape = shape;
            this.c = c.clone(); this.c.setYaw(0); this.c.setPitch(0); // 엔티티 각도가 장판을 기울이지 않게
            this.fwd = fwd;
            this.right = new Vector(fwd.getZ(), 0, -fwd.getX());
            this.r = r;
            this.inner = inner;
            this.angle = angle;
            this.w = w;
            this.time = time;
            this.pct = pct;
            this.flat = flat;
            this.vr = vr;
            this.yaw = (float) Math.atan2(-fwd.getX(), fwd.getZ());
        }

        /** 로컬 좌표(x 오른쪽, z 앞) 사각형들 */
        private List<double[]> rects() {
            List<double[]> l = new ArrayList<>();
            switch (shape) {
                case "line" -> l.add(new double[]{-w / 2, 0, w, r});
                case "cross" -> {
                    l.add(new double[]{-w / 2, -r, w, r * 2});
                    l.add(new double[]{-r, -w / 2, r - w / 2, w});
                    l.add(new double[]{w / 2, -w / 2, r - w / 2, w});
                }
                case "cone" -> {
                    double step = Math.max(0.35, r / 16);
                    double t = Math.tan(Math.toRadians(angle / 2));
                    for (double z = 0; z < r; z += step) {
                        double zm = z + step / 2;
                        double hw = Math.min(Math.sqrt(Math.max(0, r * r - zm * zm)), angle >= 179 ? r : zm * t);
                        if (hw > 0.05) l.add(new double[]{-hw, z, hw * 2, Math.min(step, r - z)});
                    }
                }
                case "donut" -> {
                    double step = Math.max(0.35, r / 16);
                    for (double z = -r; z < r; z += step) {
                        double zm = z + step / 2;
                        double ho = Math.sqrt(Math.max(0, r * r - zm * zm));
                        double hi = Math.abs(zm) < inner ? Math.sqrt(inner * inner - zm * zm) : 0;
                        double h = Math.min(step, r - z);
                        if (hi <= 0) l.add(new double[]{-ho, z, ho * 2, h});
                        else {
                            if (ho - hi > 0.05) {
                                l.add(new double[]{-ho, z, ho - hi, h});
                                l.add(new double[]{hi, z, ho - hi, h});
                            }
                        }
                    }
                }
                default -> { // circle
                    double step = Math.max(0.3, r / 14);
                    for (double z = -r; z < r; z += step) {
                        double zm = z + step / 2;
                        double hw = Math.sqrt(Math.max(0, r * r - zm * zm));
                        if (hw > 0.05) l.add(new double[]{-hw, z, hw * 2, Math.min(step, r - z)});
                    }
                }
            }
            return l;
        }

        /** 차오르기 시작점 (로컬): 원 · 도넛 · 십자 · 여러 원 = 가운데, 부채꼴 · 직선 = 보스 쪽 */
        private Vector3f local(double x, double z) {
            // 로컬 → 월드 (yaw 회전)
            Vector v = right.clone().multiply(x).add(fwd.clone().multiply(z));
            return new Vector3f((float) v.getX(), 0, (float) v.getZ());
        }

        private BlockDisplay spawn(BlockData bd, double[] rc, float y, boolean fill) {
            Quaternionf q = new Quaternionf().rotateY(-yaw);
            Vector3f corner = local(rc[0], rc[1]);
            corner.y = y;
            Vector3f scale = new Vector3f((float) rc[2], 0.012f, (float) rc[3]);
            BlockDisplay e = c.getWorld().spawn(c, BlockDisplay.class, b -> {
                b.setBlock(bd);
                b.setPersistent(false);
                b.setBrightness(new Display.Brightness(15, 15));
                b.setViewRange(1.2f);
                if (fill) b.setTransformation(new Transformation(new Vector3f(0, y, 0), q, new Vector3f(0, 0.012f, 0), new Quaternionf()));
                else b.setTransformation(new Transformation(corner, q, scale, new Quaternionf()));
            });
            if (fill) {
                // 다음 틱에 목표 크기로 (클라이언트가 time 동안 부드럽게 키워요)
                Bukkit.getScheduler().runTaskLater(plugin, () -> {
                    if (!e.isValid()) return;
                    e.setInterpolationDelay(0);
                    e.setInterpolationDuration(time - 1);
                    e.setTransformation(new Transformation(corner, q, scale, new Quaternionf()));
                }, 1L);
            }
            return e;
        }

        void start() {
            if (time <= 0) {
                hit();
                return;
            }
            BlockData back = Material.RED_STAINED_GLASS.createBlockData();
            BlockData fill = Material.RED_CONCRETE.createBlockData();
            for (double[] rc : rects()) {
                parts.add(spawn(back, rc, 0.03f, false));
                fills.add(spawn(fill, rc, 0.045f, true));
            }
            Bukkit.getScheduler().runTaskLater(plugin, this::hit, time);
        }

        boolean inside(Location p) {
            if (p.getWorld() != c.getWorld() || Math.abs(p.getY() - c.getY()) > vr) return false;
            Vector rel = p.toVector().subtract(c.toVector()).setY(0);
            double x = rel.dot(right), z = rel.dot(fwd), dist = rel.length();
            return switch (shape) {
                case "line" -> z >= -0.5 && z <= r && Math.abs(x) <= w / 2 + 0.3;
                case "cross" -> (Math.abs(x) <= w / 2 + 0.3 && Math.abs(z) <= r) || (Math.abs(z) <= w / 2 + 0.3 && Math.abs(x) <= r);
                case "cone" -> dist <= r + 0.3 && (dist < 0.8 || Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, z / dist)))) <= angle / 2 + 4);
                case "donut" -> dist <= r + 0.3 && dist >= inner - 0.3;
                default -> dist <= r + 0.3;
            };
        }

        void hit() {
            for (BlockDisplay b : fills) if (b.isValid()) b.setBlock(Material.WHITE_CONCRETE.createBlockData());
            World wd = c.getWorld();
            if (time <= 0) wd.playSound(c, Sound.ENTITY_WARDEN_ATTACK_IMPACT, 0.2f, 1f);
            else wd.playSound(c, Sound.ENTITY_GENERIC_EXPLODE, 0.2f, 1.3f);
            for (double[] rc : rects()) {
                Vector3f m = local(rc[0] + rc[2] / 2, rc[1] + rc[3] / 2);
                if (Math.random() < 0.5) wd.spawnParticle(Particle.CRIT, c.clone().add(m.x, 0.2, m.z), 2, rc[2] / 4, 0.05, rc[3] / 4, 0.02);
            }
            for (Player p : wd.getPlayers()) {
                if (p.getGameMode() == GameMode.SPECTATOR || p.getGameMode() == GameMode.CREATIVE || p.isDead()) continue;
                if (!inside(p.getLocation())) continue;
                double k = 1;
                try {
                    com.ch.rpgcore.CHRPGCore core = com.ch.rpgcore.CHRPGCore.get();
                    if (core != null) k = Math.max(1e-6, core.stats().hpScale(p));
                } catch (Throwable ignored) {
                }
                AttributeInstance a = p.getAttribute(Attribute.MAX_HEALTH);
                double max = a == null ? 20 : a.getValue();
                double dmg = max * pct + flat / k;
                // 무적 · 보호막 스킬(마나 배리어, 정화의 종 등)이 막을 수 있게 피해 이벤트를 먼저 보내요 (막히면 안 맞아요, 양은 그대로)
                @SuppressWarnings({"deprecation", "removal"})
                org.bukkit.event.entity.EntityDamageEvent ev = new org.bukkit.event.entity.EntityDamageEvent(p,
                        org.bukkit.event.entity.EntityDamageEvent.DamageCause.CUSTOM, dmg);
                Bukkit.getPluginManager().callEvent(ev);
                if (ev.isCancelled()) continue;
                p.playHurtAnimation(0);
                p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_HURT, 0.2f, 1f);
                if (p.getHealth() - dmg <= 0) p.setHealth(0);
                else p.setHealth(p.getHealth() - dmg);
            }
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                parts.forEach(Entity::remove);
                fills.forEach(Entity::remove);
            }, 4L);
        }
    }
}
