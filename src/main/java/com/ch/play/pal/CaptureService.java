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
        double max = e.getAttribute(Attribute.MAX_HEALTH) == null ? e.getHealth() : e.getAttribute(Attribute.MAX_HEALTH).getValue();
        return max > 0 && e.getHealth() / max * 100 > hpGate() + 1e-6;
    }

    /** 등급이 모자라거나 스피어가 없거나 체력이 높으면 0% */
    public double chance(PalType t, LivingEntity e, PalRegistry.Sphere s) {
        if (s == null || s.tier < t.requiredTier() || tooHealthy(e)) return 0;
        double max = e.getAttribute(Attribute.MAX_HEALTH) == null ? e.getHealth() : e.getAttribute(Attribute.MAX_HEALTH).getValue();
        double lost = max <= 0 ? 0 : Math.max(0, Math.min(1, 1 - e.getHealth() / max));
        double c = t.capture * (s == null ? 1 : s.power) * (1 + 2 * lost);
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
        boolean hadAI = target instanceof Mob m && m.hasAI();
        if (hidden) {
            target.remove();
        } else {
            if (target instanceof Mob m) m.setAI(false);
            target.setInvulnerable(true);
            target.setInvisible(true);
        }

        ItemDisplay ball = target.getWorld().spawn(at, ItemDisplay.class, d -> {
            d.setItemStack(reg().sphereItem(sphere, 1));
            d.setPersistent(false);
        });
        at.getWorld().spawnParticle(Particle.END_ROD, at.clone().add(0, 0.3, 0), 10, 0.2, 0.2, 0.2, 0.05);
        at.getWorld().playSound(at, Sound.BLOCK_AMETHYST_BLOCK_HIT, 0.8f, 1.4f);
        p.sendActionBar(Text.c("&e" + Text.plainName(t.name) + " &7포획 중... &f" + Text.money(Math.round(chance * 10) / 10.0) + "%"));

        // 실패면 1~3번째 흔들림 중 하나에서 깨져요
        int breakAt = success ? 99 : 1 + ThreadLocalRandom.current().nextInt(3);
        new BukkitRunnable() {
            int tick = 0;

            @Override
            public void run() {
                tick++;
                if ((!hidden && !target.isValid()) || !ball.isValid()) {
                    end(false);
                    return;
                }
                int shakeNo = tick / 15; // 15틱마다 한 번
                if (tick % 15 == 0 && shakeNo <= 3) {
                    if (shakeNo >= breakAt) {
                        end(false);
                        return;
                    }
                    if (shakeNo == 3) {
                        end(true);
                        return;
                    }
                    Location l = ball.getLocation();
                    float yaw = (shakeNo % 2 == 0) ? 25 : -25;
                    ball.setRotation(yaw, 0);
                    l.getWorld().playSound(l, Sound.BLOCK_STONE_BUTTON_CLICK_ON, 0.6f, 1.6f);
                    l.getWorld().spawnParticle(Particle.CRIT, l.clone().add(0, 0.3, 0), 6, 0.15, 0.15, 0.15, 0.05);
                } else if (tick % 15 == 7) {
                    ball.setRotation(0, 0);
                }
            }

            void end(boolean caught) {
                cancel();
                shaking.remove(target.getUniqueId());
                Location l = ball.getLocation();
                ball.remove();
                if (caught && (hidden || target.isValid())) {
                    if (!hidden) target.remove();
                    OwnedPal pal = new OwnedPal(UUID.randomUUID(), t.id, System.currentTimeMillis());
                    pal.speed = reg().rollSpeed(t);
                    pal.level = mobLevel;
                    plugin.palStorage().get(p.getUniqueId()).add(pal);
                    plugin.palStorage().save(p.getUniqueId());
                    if (p.isOnline()) plugin.pioneer().onCapture(p, t, mobLevel);
                    l.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, l.clone().add(0, 0.5, 0), 20, 0.4, 0.4, 0.4, 0);
                    l.getWorld().playSound(l, Sound.ENTITY_PLAYER_LEVELUP, 0.6f, 1.6f);
                    if (p.isOnline()) {
                        p.showTitle(Title.title(Text.c("&a포획 성공!"), Text.c("&f" + t.name),
                                Title.Times.times(Duration.ofMillis(150), Duration.ofMillis(1500), Duration.ofMillis(400))));
                        plugin.msg(p, "&a" + Text.plainName(t.name) + " &7Lv." + pal.level + " &f을(를) 잡았어요! &7(/펠 로 확인)"
                                + (t.mount ? " &8· 탑승 속도 &f" + pal.speed : ""));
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
                    l.getWorld().spawnParticle(Particle.CLOUD, l.clone().add(0, 0.4, 0), 12, 0.3, 0.3, 0.3, 0.02);
                    l.getWorld().playSound(l, Sound.ENTITY_ITEM_BREAK, 0.7f, 1.2f);
                    if (p.isOnline()) p.sendActionBar(Text.c("&c" + Text.plainName(t.name) + " 이(가) 빠져나왔어요!"));
                }
            }
        }.runTaskTimer(plugin, 1L, 1L);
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
                String need = tooHealthy(le) ? "체력을 " + hpGate() + "% 이하로 깎아야 해요"
                        : s == null ? reg().sphereNameForTier(t.requiredTier()) + " 이상 필요" : "";
                Net.send(p, "cap_chance|" + id + "|" + Text.money(Math.round(chance(t, le, s) * 10) / 10.0) + "|"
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
