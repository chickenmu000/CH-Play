package com.ch.play.pal;

import com.ch.play.CHPlay;
import com.ch.play.Mythic;
import com.ch.play.Net;
import com.ch.play.Text;
import net.kyori.adventure.title.Title;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 포획.
 *   확률 = 펠 기본 확률 × 스피어 배율 × (1 + 2 × 잃은 체력 비율)   (최대 100%)
 *   -> 체력이 꽉 차면 기본, 거의 없으면 3배
 * 스피어가 맞으면 3번 흔들리고 결과가 나와요.
 */
public final class CaptureService {

    public static final double RANGE = 25;

    private record Flying(UUID player, String sphere, UUID target) {}

    private final CHPlay plugin;
    private final Map<UUID, Flying> flying = new HashMap<>();
    private final Set<UUID> shaking = new HashSet<>();

    public boolean isShaking(UUID id) { return shaking.contains(id); }
    private final Map<UUID, String> lastWild = new HashMap<>();

    public CaptureService(CHPlay plugin) {
        this.plugin = plugin;
        Bukkit.getScheduler().runTaskTimer(plugin, this::sendWildLists, 40L, 40L);
    }

    private PalRegistry reg() { return plugin.pals(); }

    /** 잡을 수 있는 야생 펠이면 그 종류 */
    public PalType wildType(Entity e) {
        if (!(e instanceof LivingEntity le) || e instanceof Player || le.isDead() || shaking.contains(e.getUniqueId())) return null;
        if (plugin.stations() != null && plugin.stations().isWorker(e)) return null;
        if (plugin.mounts() != null && plugin.mounts().isMount(e)) return null;
        return reg().byMob(Mythic.type(e));
    }

    /**
     * 이 펠에 쓸 스피어 칸: 손에 든 스피어가 등급이 되면 그것,
     * 아니면 인벤토리에서 등급이 되는 것 중 가장 낮은 등급 (-1 = 없음)
     */
    public int sphereSlot(Player p, PalType t) {
        int need = t.requiredTier();
        int hand = p.getInventory().getHeldItemSlot();
        PalRegistry.Sphere hs = reg().sphereOf(p.getInventory().getItem(hand));
        if (hs != null && hs.tier >= need) return hand;
        ItemStack[] inv = p.getInventory().getStorageContents();
        int best = -1, bestTier = Integer.MAX_VALUE;
        for (int i = 0; i < inv.length; i++) {
            PalRegistry.Sphere s = reg().sphereOf(inv[i]);
            if (s != null && s.tier >= need && s.tier < bestTier) {
                best = i;
                bestTier = s.tier;
            }
        }
        return best;
    }

    public PalRegistry.Sphere sphereAt(Player p, int slot) {
        return slot < 0 ? null : reg().sphereOf(p.getInventory().getItem(slot));
    }

    /** 포획하려면 체력을 이 % 이하로 깎아야 해요 (pal.capture-hp-percent, 기본 30) */
    public int hpGate() {
        return Math.max(1, Math.min(100, plugin.getConfig().getInt("pal.capture-hp-percent", 30)));
    }

    /** 체력이 아직 높으면 true */
    public boolean tooHealthy(LivingEntity e) {
        PalType pt = plugin.pals().byMob(Mythic.type(e));
        if (pt != null && plugin.getConfig().getStringList("pal.no-hp-gate").contains(pt.id)) return false;
        double max = e.getAttribute(Attribute.MAX_HEALTH) == null ? e.getHealth() : e.getAttribute(Attribute.MAX_HEALTH).getValue();
        return max > 0 && e.getHealth() / max * 100 > hpGate() + 1e-6;
    }

    /** 등급이 모자라거나 스피어가 없거나 체력이 높으면 0% */
    public double chance(PalType t, LivingEntity e, PalRegistry.Sphere s) {
        if (tooHealthy(e)) return 0;
        return preview(t, e, s);
    }

    /** 체력 조건 없이 계산한 확률 (체력이 높으면 30% 일 때 기준) - 조준 화면에 미리 보여주기용 */
    public double preview(PalType t, LivingEntity e, PalRegistry.Sphere s) {
        if (s == null || s.tier < t.requiredTier()) return 0;
        double max = e.getAttribute(Attribute.MAX_HEALTH) == null ? e.getHealth() : e.getAttribute(Attribute.MAX_HEALTH).getValue();
        var cfg = plugin.getConfig();
        // 체력 보너스: 포획 가능 선(30%)에서 x1 → 체력이 0에 가까울수록 x(1 + low-hp-bonus)
        double hpPct = max <= 0 ? 0 : Math.max(0, Math.min(1, e.getHealth() / max)) * 100;
        double gate = hpGate();
        double hpBonus = 1 + cfg.getDouble("pal.capture-low-hp-bonus", 1.0) * Math.max(0, Math.min(1, (gate - hpPct) / gate));
        // 레벨이 높을수록 어려워요 (1레벨당 level-penalty %, 최대 50%)
        int lv = Mythic.level(e);
        double lvMul = 1 - Math.min(0.5, Math.max(0, lv - 1) * cfg.getDouble("pal.capture-level-penalty", 1.5) / 100.0);
        double c = t.capture * (s == null ? 1 : s.power) * cfg.getDouble("pal.capture-multiplier", 0.5) * hpBonus * lvMul;
        return Math.max(0.5, Math.min(100, c));
    }

    /** 바라보는 야생 펠 (25칸) */
    public LivingEntity lookingAt(Player p) {
        RayTraceResult r = p.getWorld().rayTraceEntities(p.getEyeLocation(), p.getEyeLocation().getDirection(), RANGE, 0.6,
                e -> e != p && wildType(e) != null);
        if (r == null || !(r.getHitEntity() instanceof LivingEntity le)) return null;
        if (!p.hasLineOfSight(le)) return null;
        return le;
    }

    public LivingEntity byId(Player p, int id) {
        for (Entity e : p.getNearbyEntities(RANGE + 5, RANGE + 5, RANGE + 5)) {
            if (e.getEntityId() == id && e instanceof LivingEntity le) return le;
        }
        return null;
    }

    // ------------------------------------------------------------------ 던지기

    public void throwAt(Player p, LivingEntity target) {
        PalType t = wildType(target);
        if (t == null) {
            p.sendActionBar(Text.c("&7잡을 수 있는 펠이 아니에요."));
            return;
        }
        if (target.getLocation().distanceSquared(p.getLocation()) > RANGE * RANGE || !p.hasLineOfSight(target)) {
            p.sendActionBar(Text.c("&7너무 멀거나 가려져 있어요."));
            return;
        }
        if (tooHealthy(target)) {
            p.sendActionBar(Text.c("&c체력을 " + hpGate() + "% 이하로 깎아야 잡을 수 있어요. &7(펠 타격 너클)"));
            p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.5f, 1f);
            return;
        }
        if (plugin.palStorage().full(p.getUniqueId())) {
            p.sendActionBar(Text.c("&c펠 보관함이 가득 찼어요. &7(/펠 에서 골드로 칸을 늘릴 수 있어요)"));
            p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.5f, 1f);
            return;
        }
        // 등급이 되는 스피어 1개 쓰기
        int slot = sphereSlot(p, t);
        PalRegistry.Sphere sphere = sphereAt(p, slot);
        if (sphere == null) {
            p.sendActionBar(Text.c("&c" + reg().sphereNameForTier(t.requiredTier()) + " 이상이 있어야 잡을 수 있어요."));
            p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.5f, 1f);
            return;
        }
        ItemStack used = p.getInventory().getItem(slot);
        used.setAmount(used.getAmount() - 1);
        p.getInventory().setItem(slot, used.getAmount() <= 0 ? null : used);
        Location eye = p.getEyeLocation();
        Location aim = target.getLocation().add(0, target.getHeight() * 0.55, 0);
        Vector dir = aim.toVector().subtract(eye.toVector());
        double dist = dir.length();
        dir.normalize().multiply(Math.min(2.2, 1.0 + dist * 0.06)).add(new Vector(0, dist * 0.012, 0));
        Snowball ball = p.launchProjectile(Snowball.class, dir);
        ball.setItem(reg().sphereItem(sphere, 1));
        flying.put(ball.getUniqueId(), new Flying(p.getUniqueId(), sphere.id, target.getUniqueId()));
        p.playSound(p.getLocation(), Sound.ENTITY_SNOWBALL_THROW, 0.6f, 0.8f);
        p.playSound(p.getLocation(), Sound.ENTITY_BREEZE_WIND_BURST, 0.25f, 1.6f);
        // 날아가는 동안 반짝이는 꼬리
        new BukkitRunnable() {
            int n;

            @Override
            public void run() {
                if (!ball.isValid() || ++n > 60) {
                    cancel();
                    return;
                }
                Location l = ball.getLocation();
                l.getWorld().spawnParticle(Particle.END_ROD, l, 1, 0.02, 0.02, 0.02, 0.005);
                if (n % 2 == 0) l.getWorld().spawnParticle(Particle.WAX_OFF, l, 1, 0.05, 0.05, 0.05, 0);
            }
        }.runTaskTimer(plugin, 1L, 1L);
        // 3초 안에 안 맞으면 사라져요 (돌려받지 않아요)
        UUID ballId = ball.getUniqueId();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (flying.remove(ballId) != null) ball.remove();
        }, 60L);
    }

    /** 스피어가 뭔가에 맞았을 때 (PalListener 가 불러요). true = 우리 스피어 */
    public boolean onHit(Projectile proj, Entity hit) {
        Flying f = flying.remove(proj.getUniqueId());
        if (f == null) return false;
        proj.remove();
        Player p = Bukkit.getPlayer(f.player());
        if (p == null) return true;
        PalRegistry.Sphere sphere = reg().spheres().get(f.sphere());
        PalType t = hit == null ? null : wildType(hit);
        if (t == null || !(hit instanceof LivingEntity le)) {
            p.sendActionBar(Text.c("&7빗나갔어요."));
            return true;
        }
        shake(p, le, t, sphere);
        return true;
    }

    // ------------------------------------------------------------------ 흔들기

    private void shake(Player p, LivingEntity target, PalType t, PalRegistry.Sphere sphere) {
        double chance = chance(t, target, sphere);
        boolean success = ThreadLocalRandom.current().nextDouble() * 100 < chance;
        shaking.add(target.getUniqueId());
        Location at = target.getLocation().add(0, 0.25, 0);
        // 볼에 들어가면 펠을 숨겨요: 몹을 잠깐 없애고, 빠져나오면 같은 자리에 다시 (체력 · 소멸 시간 그대로)
        Location home = target.getLocation();
        String mobType = Mythic.type(target);
        double hp = target.getHealth();
        int mobLevel = Mythic.level(target);
        var maxAttr = target.getAttribute(Attribute.MAX_HEALTH);
        double maxBase = maxAttr == null ? 0 : maxAttr.getBaseValue();
        var pdc = target.getPersistentDataContainer();
        NamespacedKey despawnKey = new NamespacedKey(plugin, "despawn_at");
        Long despawnAt = pdc.get(despawnKey, PersistentDataType.LONG);
        boolean hidden = mobType != null && Mythic.exists(mobType);
        org.bukkit.util.BoundingBox box = target.getBoundingBox().clone();
        double palH = Math.max(0.6, target.getHeight());
        boolean hadAI = target instanceof Mob m && m.hasAI();
        if (hidden) {
            target.remove();
        } else {
            if (target instanceof Mob m) m.setAI(false);
            target.setInvulnerable(true);
            target.setInvisible(true);
        }

        // ---- 연출: 빨려 들어가기 → 땅에 떨어지기 → 3번 흔들기 → 딸깍! ----
        Location mid = home.clone().add(0, palH * 0.55, 0);
        Location ground = home.clone();
        var hitDown = home.getWorld().rayTraceBlocks(home.clone().add(0, 0.5, 0), new Vector(0, -1, 0), 6,
                org.bukkit.FluidCollisionMode.NEVER, true);
        if (hitDown != null) ground.setY(hitDown.getHitPosition().getY());
        ground.add(0, 0.2, 0);
        final float S = 0.55f;
        ItemDisplay ball = target.getWorld().spawn(mid, ItemDisplay.class, d -> {
            d.setItemStack(reg().sphereItem(sphere, 1));
            d.setPersistent(false);
            d.setBrightness(new org.bukkit.entity.Display.Brightness(15, 15));
            d.setTeleportDuration(0);
            d.setTransformation(new org.bukkit.util.Transformation(new org.joml.Vector3f(), new org.joml.Quaternionf(),
                    new org.joml.Vector3f(0.05f, 0.05f, 0.05f), new org.joml.Quaternionf()));
        });
        Bukkit.getScheduler().runTaskLater(plugin, () -> pose(ball, 0, 0, S * 1.25f, 4), 1L);
        World w = mid.getWorld();
        w.spawnParticle(Particle.END_ROD, mid, 12, 0.05, 0.05, 0.05, 0.25);
        w.spawnParticle(Particle.END_ROD, mid, 25, 0.25, 0.25, 0.25, 0.12);
        w.playSound(mid, Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 0.8f, 1.6f);
        w.playSound(mid, Sound.ENTITY_ILLUSIONER_MIRROR_MOVE, 0.4f, 1.8f);
        p.sendActionBar(Text.c("&e" + Text.plainName(t.name) + " &7포획 중... &f" + Text.money(Math.round(chance * 10) / 10.0) + "%"));

        // 실패면 1~3번째 흔들림 중 하나에서 깨져요
        int breakAt = success ? 99 : 1 + ThreadLocalRandom.current().nextInt(3);
        final int SHAKE0 = 30, GAP = 22;
        new BukkitRunnable() {
            int tick = 0;
            float spin = 0;

            @Override
            public void run() {
                tick++;
                if ((!hidden && !target.isValid()) || !ball.isValid()) {
                    end(false);
                    return;
                }
                Location bl = ball.getLocation();
                // 1) 0~12틱: 펠이 빛이 되어 빨려 들어가요 + 볼이 빙글빙글
                if (tick <= 12) {
                    ThreadLocalRandom r = ThreadLocalRandom.current();
                    for (int k = 0; k < 5; k++) {
                        Location from = new Location(w, r.nextDouble(box.getMinX(), box.getMaxX() + 1e-3),
                                r.nextDouble(box.getMinY(), box.getMaxY() + 1e-3), r.nextDouble(box.getMinZ(), box.getMaxZ() + 1e-3));
                        Vector v = mid.toVector().subtract(from.toVector());
                        w.spawnParticle(Particle.END_ROD, from, 0, v.getX(), v.getY(), v.getZ(), 0.12);
                    }
                    if (tick % 3 == 0) w.spawnParticle(Particle.ELECTRIC_SPARK, mid, 4, 0.2, 0.2, 0.2, 0.05);
                    spin += 70;
                    if (tick % 2 == 0) pose(ball, spin, 0, S * (tick < 8 ? 1.25f : 1.0f), 2);
                    if (tick == 12) w.playSound(mid, Sound.BLOCK_BEACON_DEACTIVATE, 0.35f, 2.0f);
                    return;
                }
                // 2) 13틱: 툭 떨어지기 → 19틱 착지 · 통통 튀기
                if (tick == 13) {
                    pose(ball, 0, 0, S, 4);
                    ball.setTeleportDuration(6);
                    ball.teleport(ground);
                    return;
                }
                if (tick == 19) {
                    w.playSound(ground, Sound.BLOCK_NOTE_BLOCK_HAT, 0.6f, 0.8f);
                    w.spawnParticle(Particle.DUST_PLUME, ground, 6, 0.15, 0.02, 0.15, 0.01);
                    ball.setTeleportDuration(3);
                    ball.teleport(ground.clone().add(0, 0.28, 0));
                    return;
                }
                if (tick == 22) {
                    ball.teleport(ground);
                    return;
                }
                if (tick == 25) {
                    w.playSound(ground, Sound.BLOCK_NOTE_BLOCK_HAT, 0.4f, 1.1f);
                    ball.setTeleportDuration(0);
                    return;
                }
                // 3) 흔들기 (한 번에 22틱): 왼쪽 → 오른쪽 → 가운데
                if (tick < SHAKE0) return;
                int k = (tick - SHAKE0) / GAP + 1; // 몇 번째 흔들림
                int at2 = (tick - SHAKE0) % GAP;
                if (k > 3) {
                    end(true);
                    return;
                }
                if (at2 == 0) {
                    pose(ball, 0, -28, S, 3);
                    w.playSound(bl, Sound.BLOCK_WOODEN_BUTTON_CLICK_ON, 0.8f, 1.2f + 0.15f * k);
                    w.spawnParticle(Particle.CRIT, bl.clone().add(0, 0.2, 0), 5, 0.12, 0.1, 0.12, 0.05);
                } else if (at2 == 4) {
                    pose(ball, 0, 28, S, 5);
                    w.playSound(bl, Sound.BLOCK_WOODEN_BUTTON_CLICK_OFF, 0.6f, 1.3f + 0.15f * k);
                } else if (at2 == 9) {
                    pose(ball, 0, 0, S, 3);
                } else if (at2 == 13) {
                    if (k >= breakAt) {
                        end(false);
                        return;
                    }
                    // 흔들림이 끝날 때마다 작은 별 하나씩 (1 · 2 · 3)
                    w.spawnParticle(Particle.WAX_ON, bl.clone().add(0, 0.45, 0), 3 * k, 0.12, 0.05, 0.12, 0);
                }
            }

            void end(boolean caught) {
                cancel();
                shaking.remove(target.getUniqueId());
                Location l = ball.getLocation();
                if (caught) {
                    // 반짝이며 작아져서 사라지기
                    ball.setGlowing(true);
                    ball.setGlowColorOverride(org.bukkit.Color.fromRGB(0xFFE066));
                    pose(ball, 0, 0, S * 1.2f, 3);
                    Bukkit.getScheduler().runTaskLater(plugin, () -> pose(ball, 360, 0, 0.01f, 10), 6L);
                    Bukkit.getScheduler().runTaskLater(plugin, ball::remove, 17L);
                } else {
                    ball.remove();
                }
                if (caught && (hidden || target.isValid())) {
                    if (!hidden) target.remove();
                    OwnedPal pal = new OwnedPal(UUID.randomUUID(), t.id, System.currentTimeMillis());
                    pal.speed = reg().rollSpeed(t);
                    pal.level = mobLevel;
                    pal.traits.addAll(plugin.traits().roll());
                    plugin.palStorage().get(p.getUniqueId()).add(pal);
                    plugin.palStorage().save(p.getUniqueId());
                    if (p.isOnline()) plugin.pioneer().onCapture(p, t, mobLevel);
                    if (p.isOnline() && plugin.guide() != null) plugin.guide().onCapture(p, w);
                    // 딸깍! → 별이 팡 터져요
                    w.playSound(l, Sound.BLOCK_IRON_TRAPDOOR_CLOSE, 0.7f, 1.8f);
                    w.playSound(l, Sound.ENTITY_PLAYER_LEVELUP, 0.5f, 1.7f);
                    w.playSound(l, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1.0f, 1.2f);
                    w.spawnParticle(Particle.FIREWORK, l.clone().add(0, 0.4, 0), 30, 0.1, 0.1, 0.1, 0.15);
                    w.spawnParticle(Particle.HAPPY_VILLAGER, l.clone().add(0, 0.5, 0), 18, 0.45, 0.35, 0.45, 0);
                    w.spawnParticle(Particle.TOTEM_OF_UNDYING, l.clone().add(0, 0.5, 0), 25, 0.2, 0.3, 0.2, 0.35);
                    if (p.isOnline()) {
                        p.showTitle(Title.title(Text.c("&a포획 성공!"), Text.c("&f" + t.name),
                                Title.Times.times(Duration.ofMillis(150), Duration.ofMillis(1500), Duration.ofMillis(400))));
                        plugin.msg(p, "&a" + Text.plainName(t.name) + " &7Lv." + pal.level + " &f을(를) 잡았어요! &7(/펠 로 확인)"
                                + (t.mount ? " &8· 탑승 속도 &f" + pal.speed : ""));
                        if (!pal.traits.isEmpty()) {
                            plugin.msg(p, "&7특성: " + plugin.traits().text(pal));
                            boolean rare = false;
                            for (String id : pal.traits) {
                                var tr = plugin.traits().get(id);
                                if (tr != null && tr.grade >= 4) rare = true;
                            }
                            if (rare) w.playSound(l, Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.6f, 1.3f);
                        }
                    }
                } else {
                    if (hidden) {
                        Entity back = Mythic.spawn(mobType, home, mobLevel);
                        if (back instanceof LivingEntity nl) {
                            if (despawnAt != null) nl.getPersistentDataContainer().set(despawnKey, PersistentDataType.LONG, despawnAt);
                            var na = nl.getAttribute(Attribute.MAX_HEALTH);
                            if (na != null && maxBase > 0) na.setBaseValue(maxBase);
                            double max = na == null ? nl.getHealth() : na.getValue();
                            nl.setHealth(Math.max(1, Math.min(max, hp)));
                        }
                    } else if (target.isValid()) {
                        target.setInvisible(false);
                        target.setInvulnerable(false);
                        if (target instanceof Mob m) m.setAI(hadAI);
                    }
                    // 펑! 볼이 열리면서 튀어나와요
                    w.spawnParticle(Particle.EXPLOSION, l.clone().add(0, 0.3, 0), 1, 0, 0, 0, 0);
                    w.spawnParticle(Particle.POOF, l.clone().add(0, 0.4, 0), 20, 0.3, 0.3, 0.3, 0.06);
                    w.spawnParticle(Particle.END_ROD, l.clone().add(0, 0.4, 0), 15, 0.1, 0.1, 0.1, 0.2);
                    w.playSound(l, Sound.ENTITY_ITEM_BREAK, 0.7f, 1.2f);
                    w.playSound(l, Sound.ENTITY_BREEZE_WIND_BURST, 0.4f, 1.2f);
                    if (p.isOnline()) p.sendActionBar(Text.c("&c" + Text.plainName(t.name) + " 이(가) 빠져나왔어요!"));
                }
            }
        }.runTaskTimer(plugin, 1L, 1L);
    }

    /** 볼 모양 바꾸기 (yaw = 빙글, roll = 좌우 기울기, scale, 부드럽게 ticks) */
    private static void pose(ItemDisplay d, float yawDeg, float rollDeg, float scale, int ticks) {
        if (!d.isValid()) return;
        org.joml.Quaternionf q = new org.joml.Quaternionf().rotateY((float) Math.toRadians(yawDeg)).rotateZ((float) Math.toRadians(rollDeg));
        d.setInterpolationDelay(0);
        d.setInterpolationDuration(ticks);
        d.setTransformation(new org.bukkit.util.Transformation(new org.joml.Vector3f(0, 0, 0), q,
                new org.joml.Vector3f(scale, scale, scale), new org.joml.Quaternionf()));
    }

    // ------------------------------------------------------------------ 클라 모드

    /** 모드 사용자: 근처 야생 펠 목록 (Q 로 조준할 수 있는 대상)  palw|id,id,... */
    private void sendWildLists() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (!Net.modded(p)) continue;
            StringJoiner j = new StringJoiner(",");
            for (Entity e : p.getNearbyEntities(32, 24, 32)) if (wildType(e) != null) j.add(String.valueOf(e.getEntityId()));
            String msg = "palw|" + j;
            if (msg.equals(lastWild.get(p.getUniqueId()))) continue;
            lastWild.put(p.getUniqueId(), msg);
            Net.send(p, msg);
        }
    }

    /** 클라 -> 서버: cap_aim|id  /  cap_throw|id */
    public void onMessage(Player p, String msg) {
        String[] a = msg.split("\\|");
        if (a.length < 2) return;
        int id;
        try {
            id = Integer.parseInt(a[1]);
        } catch (NumberFormatException e) {
            return;
        }
        LivingEntity le = byId(p, id);
        if (a[0].equals("cap_aim")) {
            PalType t = le == null ? null : wildType(le);
            if (t == null) {
                Net.send(p, "cap_chance|" + id + "|-1|");
            } else {
                PalRegistry.Sphere s = sphereAt(p, sphereSlot(p, t));
                String need = tooHealthy(le) ? "체력을 " + hpGate() + "% 이하로 깎으면 잡을 수 있어요"
                        : s == null ? reg().sphereNameForTier(t.requiredTier()) + " 이상 필요" : "";
                Net.send(p, "cap_chance|" + id + "|" + Text.money(Math.round(preview(t, le, s) * 10) / 10.0) + "|"
                        + Text.plainName(t.name).replace('|', ' ') + "|" + (s == null ? 0 : 1) + "|" + iconSpec(t)
                        + "|" + need.replace('|', ' '));
            }
        } else if (a[0].equals("cap_throw") && le != null) {
            throwAt(p, le);
        }
    }

    /** 클라 모드 아이콘: 아이템ID#아이템모델#커스텀모델숫자#문자열 */
    public static String iconSpec(PalType t) {
        return spec(t.icon);
    }

    /** 아이템 → 클라 모드 아이콘 (재료#item_model#floats#strings) */
    public static String spec(ItemStack it) {
        if (it == null) return "";
        StringBuilder sb = new StringBuilder(it.getType().getKey().toString());
        String model = "", floats = "", strings = "";
        if (it.hasItemMeta()) {
            org.bukkit.inventory.meta.ItemMeta meta = it.getItemMeta();
            try {
                if (meta.hasItemModel() && meta.getItemModel() != null) model = meta.getItemModel().toString();
            } catch (Throwable ignored) {
            }
            try {
                if (meta.hasCustomModelData()) {
                    var cmd = meta.getCustomModelDataComponent();
                    StringJoiner f = new StringJoiner(",");
                    for (Float x : cmd.getFloats()) f.add(String.valueOf(x));
                    floats = f.toString();
                    StringJoiner st = new StringJoiner(",");
                    for (String x : cmd.getStrings()) st.add(x.replaceAll("[#,|]", ""));
                    strings = st.toString();
                }
            } catch (Throwable ignored) {
            }
        }
        return sb.append('#').append(model).append('#').append(floats).append('#').append(strings).toString();
    }

    public void forget(UUID player) {
        lastWild.remove(player);
    }
}
