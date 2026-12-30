package com.ch.play.pal;

import com.ch.play.CHPlay;
import com.ch.play.ModelHeight;
import com.ch.play.Mythic;
import com.ch.play.Text;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityTargetEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 펠 동행 산책: 펠 한 마리를 데리고 다녀요.
 *  - 머리 위에 이름(바꾼 이름) · 친밀도
 *  - 같이 걸으면 친밀도가 올라요 (우클릭 쓰다듬기도). 친밀도 레벨마다 작업 속도 +2%
 *  - 가끔 펠이 뭔가 주워 와요 (펠이 잘하는 일에 따라)
 */
public final class CompanionService implements Listener {

    private static final class Comp {
        final UUID owner, pal;
        Entity mob;
        TextDisplay label;
        double height;
        Location last;
        double walked;
        long petReady;

        Comp(UUID owner, UUID pal) {
            this.owner = owner;
            this.pal = pal;
        }
    }

    private final CHPlay plugin;
    private final Map<UUID, Comp> comps = new HashMap<>();
    private final NamespacedKey key;
    private BukkitTask task, labelTask;

    public CompanionService(CHPlay plugin) {
        this.plugin = plugin;
        this.key = new NamespacedKey(plugin, "companion");
    }

    // ------------------------------------------------------------------ 친밀도

    public static int affinityLevel(OwnedPal p) {
        return Math.min(10, p.affinity / 100);
    }

    /** 작업 속도 배율 (친밀도 레벨마다 +2%) */
    public double workBonus(OwnedPal p) {
        if (p == null) return 1;
        return 1 + affinityLevel(p) * plugin.getConfig().getDouble("companion.work-per-level", 2) / 100.0;
    }

    public static String hearts(OwnedPal p) {
        int lv = affinityLevel(p);
        return "&d♥ " + lv + (lv >= 10 ? " &6MAX" : " &7(" + (p.affinity % 100) + "%)");
    }

    private void addAffinity(Player owner, OwnedPal p, int n) {
        int before = affinityLevel(p);
        p.affinity = Math.min(1000, p.affinity + (int) Math.max(1, Math.round(n * plugin.traits().affinity(p))));
        int after = affinityLevel(p);
        if (after > before) {
            owner.playSound(owner.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.6f, 1.6f);
            plugin.msg(owner, "&d" + name(p) + " &f와(과) 더 친해졌어요! &d♥ " + after + " &7(작업 속도 +" + Text.money((workBonus(p) - 1) * 100) + "%)");
        }
    }

    private String name(OwnedPal p) {
        if (p.nick != null && !p.nick.isEmpty()) return p.nick;
        PalType t = plugin.pals().type(p.type);
        return t == null ? p.type : Text.plainName(t.name);
    }

    // ------------------------------------------------------------------ 부르기 · 들여보내기

    public boolean walking(UUID owner, UUID pal) {
        Comp c = comps.get(owner);
        return c != null && c.pal.equals(pal);
    }

    /** 산책 중인 펠 몹 (없으면 null) */
    public Entity mobOf(UUID owner) {
        Comp c = comps.get(owner);
        return c == null || c.mob == null || !c.mob.isValid() ? null : c.mob;
    }

    public UUID walkingPal(UUID owner) {
        Comp c = comps.get(owner);
        return c == null ? null : c.pal;
    }

    /** 산책 켜기/끄기 */
    public void toggle(Player p, OwnedPal pal) {
        if (walking(p.getUniqueId(), pal.id)) {
            dismiss(p.getUniqueId(), true);
            return;
        }
        startWalk(p, pal, null);
    }

    /** 산책 시작. msg 가 null 이면 기본 안내 */
    public boolean startWalk(Player p, OwnedPal pal, String msg) {
        plugin.stations().fixPal(pal);
        if (pal.station != null && !pal.station.isEmpty()) {
            plugin.msg(p, "&c일하는 펠은 산책할 수 없어요. 작업장에서 먼저 빼 주세요.");
            return false;
        }
        if (plugin.expeditions().away(p.getUniqueId(), pal.id)) {
            plugin.msg(p, "&c원정 중인 펠이에요.");
            return false;
        }
        PalType t = plugin.pals().type(pal.type);
        if (t == null || t.mobs().isEmpty()) {
            plugin.msg(p, "&c이 펠은 데리고 다닐 수 없어요.");
            return false;
        }
        dismiss(p.getUniqueId(), false);
        Comp c = new Comp(p.getUniqueId(), pal.id);
        comps.put(p.getUniqueId(), c);
        if (!spawn(p, c, pal)) {
            comps.remove(p.getUniqueId());
            plugin.msg(p, "&c펠을 부르지 못했어요.");
            return false;
        }
        boolean rideable = t.mount;
        if (msg != null) p.sendActionBar(Text.c(msg));
        else plugin.msg(p, "&d" + name(pal) + " &f와(과) 산책을 시작했어요! &7(같이 걸으면 친해져요 · "
                + (rideable ? "우클릭: 타기 · 웅크리고 우클릭: 쓰다듬기)" : "우클릭: 쓰다듬기)"));
        p.playSound(p.getLocation(), Sound.ENTITY_CAT_AMBIENT, 0.6f, 1.4f);
        return true;
    }

    public void dismiss(UUID owner, boolean say) {
        Comp c = comps.remove(owner);
        if (c == null) return;
        if (c.mob != null && c.mob.isValid()) {
            c.mob.getWorld().spawnParticle(Particle.CLOUD, c.mob.getLocation().add(0, 0.5, 0), 8, 0.2, 0.2, 0.2, 0.02);
            c.mob.remove();
        }
        if (c.label != null && c.label.isValid()) c.label.remove();
        plugin.palStorage().save(owner);
        Player p = Bukkit.getPlayer(owner);
        if (say && p != null) plugin.msg(p, "&7펠이 보관함으로 돌아갔어요.");
    }

    private boolean spawn(Player p, Comp c, OwnedPal pal) {
        PalType t = plugin.pals().type(pal.type);
        if (t == null || t.mobs().isEmpty()) return false;
        Location at = behind(p);
        Entity m = Mythic.spawn(t.mobs().get(0), at);
        if (m == null) return false;
        m.setPersistent(false);
        m.setInvulnerable(true);
        m.getPersistentDataContainer().set(key, PersistentDataType.STRING, p.getUniqueId() + "|" + pal.id);
        plugin.stations().tagWorker(m);
        if (m instanceof LivingEntity le) {
            le.setRemoveWhenFarAway(false);
            le.setCollidable(false);
        }
        if (m instanceof Mob mob) mob.setTarget(null);
        c.mob = m;
        c.height = ModelHeight.of(m);
        c.last = p.getLocation();
        m.getWorld().spawnParticle(Particle.HEART, m.getLocation().add(0, c.height + 0.2, 0), 4, 0.3, 0.2, 0.3, 0);
        return true;
    }

    private static Location behind(Player p) {
        Location l = p.getLocation();
        org.bukkit.util.Vector back = l.getDirection().setY(0);
        if (back.lengthSquared() < 0.01) back = new org.bukkit.util.Vector(0, 0, 1);
        back.normalize().multiply(-1.5);
        Location at = l.clone().add(back);
        if (!at.getBlock().isPassable()) at = l.clone();
        return at;
    }

    // ------------------------------------------------------------------ 따라다니기

    public void start() {
        stop();
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 10, 10);
        labelTask = Bukkit.getScheduler().runTaskTimer(plugin, this::moveLabels, 2, 2);
    }

    public void stop() {
        if (task != null) task.cancel();
        if (labelTask != null) labelTask.cancel();
        task = labelTask = null;
        for (UUID id : new ArrayList<>(comps.keySet())) dismiss(id, false);
    }

    private void tick() {
        for (Comp c : new ArrayList<>(comps.values())) {
            Player p = Bukkit.getPlayer(c.owner);
            OwnedPal pal = p == null ? null : plugin.palStorage().find(c.owner, c.pal);
            if (p == null || pal == null) {
                dismiss(c.owner, false);
                continue;
            }
            if ((pal.station != null && !pal.station.isEmpty()) || plugin.expeditions().away(c.owner, c.pal) || plugin.mounts().riding(c.owner, c.pal)) {
                dismiss(c.owner, true);
                continue;
            }
            if (c.mob == null || !c.mob.isValid()) {
                if (!spawn(p, c, pal)) {
                    dismiss(c.owner, false);
                    continue;
                }
            }
            Location pl = p.getLocation(), ml = c.mob.getLocation();
            if (ml.getWorld() != pl.getWorld() || ml.distanceSquared(pl) > 20 * 20) {
                c.mob.teleport(behind(p));
            } else if (c.mob instanceof Mob mob) {
                mob.setTarget(null);
                double d = ml.distance(pl);
                if (d > 3.2) mob.getPathfinder().moveTo(pl, d > 8 ? 1.6 : 1.15);
                else mob.getPathfinder().stopPathfinding();
            } else if (ml.distanceSquared(pl) > 3 * 3) {
                c.mob.teleport(behind(p));
            }
            if (c.mob.getFireTicks() > 0) c.mob.setFireTicks(0);

            // 같이 걷기 → 친밀도
            if (c.last != null && c.last.getWorld() == pl.getWorld() && c.mob.getLocation().distanceSquared(pl) < 8 * 8) {
                double moved = c.last.distance(pl);
                if (moved < 6) c.walked += moved;
            }
            c.last = pl;
            int per = Math.max(5, plugin.getConfig().getInt("companion.blocks-per-affinity", 20));
            while (c.walked >= per) {
                c.walked -= per;
                addAffinity(p, pal, 1);
                plugin.daily().progress(p, "walk", per);
                if (ThreadLocalRandom.current().nextDouble() < giftChance(pal)) gift(p, c, pal);
            }
            if (ThreadLocalRandom.current().nextInt(12) == 0) {
                c.mob.getWorld().spawnParticle(Particle.HEART, c.mob.getLocation().add(0, c.height + 0.2, 0), 1, 0.2, 0.1, 0.2, 0);
            }
        }
    }

    private double giftChance(OwnedPal pal) {
        return plugin.getConfig().getDouble("companion.gift-chance", 4) / 100.0 * (1 + affinityLevel(pal) * 0.15) * (1 + plugin.traits().luck(pal));
    }

    /** 펠이 잘하는 일에 따라 뭔가 주워 와요 */
    private void gift(Player p, Comp c, OwnedPal pal) {
        PalType t = plugin.pals().type(pal.type);
        WorkType best = null;
        int bl = 0;
        if (t != null) for (Map.Entry<WorkType, Integer> e : t.works.entrySet()) if (e.getValue() > bl) {
            bl = e.getValue();
            best = e.getKey();
        }
        ThreadLocalRandom r = ThreadLocalRandom.current();
        Material[] pool = switch (best == null ? WorkType.GATHER : best) {
            case LUMBER -> new Material[]{Material.OAK_LOG, Material.BIRCH_LOG, Material.STICK, Material.APPLE};
            case MINING -> new Material[]{Material.COAL, Material.IRON_NUGGET, Material.COPPER_INGOT, Material.FLINT};
            case GATHER -> new Material[]{Material.SWEET_BERRIES, Material.APPLE, Material.DANDELION, Material.POPPY};
            case FARM -> new Material[]{Material.WHEAT, Material.CARROT, Material.POTATO, Material.BEETROOT_SEEDS};
            case FISH -> new Material[]{Material.COD, Material.SALMON, Material.KELP, Material.NAUTILUS_SHELL};
            case CRAFT -> new Material[]{Material.STICK, Material.STRING, Material.PAPER, Material.LEATHER};
            case RANCH -> new Material[]{Material.EGG, Material.FEATHER, Material.WHITE_WOOL, Material.LEATHER};
        };
        Material m = pool[r.nextInt(pool.length)];
        int n = m == Material.NAUTILUS_SHELL ? 1 : 1 + r.nextInt(2 + bl / 2);
        ItemStack it = new ItemStack(m, n);
        p.getInventory().addItem(it).values().forEach(x -> p.getWorld().dropItemNaturally(p.getLocation(), x));
        p.playSound(p.getLocation(), Sound.ENTITY_ITEM_PICKUP, 0.6f, 1.3f);
        c.mob.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, c.mob.getLocation().add(0, c.height, 0), 6, 0.3, 0.2, 0.3, 0);
        plugin.msg(p, "&d" + name(pal) + " &f이(가) 뭔가 주워 왔어요! &7(" + com.ch.play.tech.TechRegistry.itemName(it) + " ×" + n + ")");
    }

    private void moveLabels() {
        for (Comp c : comps.values()) {
            if (c.mob == null || !c.mob.isValid()) continue;
            OwnedPal pal = plugin.palStorage().find(c.owner, c.pal);
            if (pal == null) continue;
            Location at = c.mob.getLocation().add(0, c.height + 0.25, 0);
            String text = "&f" + name(pal) + "\n" + hearts(pal);
            if (c.label == null || !c.label.isValid() || c.label.getWorld() != at.getWorld()) {
                if (c.label != null && c.label.isValid()) c.label.remove();
                c.label = at.getWorld().spawn(at, TextDisplay.class, d -> {
                    d.setPersistent(false);
                    d.setBillboard(Display.Billboard.CENTER);
                    d.setAlignment(TextDisplay.TextAlignment.CENTER);
                    d.setShadowed(true);
                    d.setViewRange(0.4f);
                    d.setBackgroundColor(Color.fromARGB(0x40, 0, 0, 0));
                    d.setTeleportDuration(2);
                    plugin.stations().tagWorker(d);
                });
            } else if (c.label.getLocation().distanceSquared(at) > 0.0004) {
                c.label.teleport(at);
            }
            c.label.text(Text.c(text));
        }
    }

    // ------------------------------------------------------------------ 이벤트

    private Comp of(Entity e) {
        String v = e.getPersistentDataContainer().get(key, PersistentDataType.STRING);
        if (v == null) return null;
        Comp c = comps.get(UUID.fromString(v.split("\\|")[0]));
        return c != null && c.mob == e ? c : null;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onTouch(PlayerInteractEntityEvent e) {
        if (!e.getRightClicked().getPersistentDataContainer().has(key, PersistentDataType.STRING)) return;
        e.setCancelled(true);
        if (e.getHand() != EquipmentSlot.HAND) return;
        Comp c = of(e.getRightClicked());
        if (c == null) {
            e.getRightClicked().remove();
            return;
        }
        Player p = e.getPlayer();
        OwnedPal pal = plugin.palStorage().find(c.owner, c.pal);
        if (pal == null) return;
        Location l = c.mob.getLocation().add(0, c.height + 0.2, 0);
        c.mob.getWorld().spawnParticle(Particle.HEART, l, 3, 0.3, 0.2, 0.3, 0);
        p.playSound(c.mob.getLocation(), Sound.ENTITY_CAT_PURR, 0.8f, 1.2f);
        if (!p.getUniqueId().equals(c.owner)) {
            p.sendActionBar(Text.c("&d" + name(pal) + " &7: 기분이 좋아 보여요"));
            return;
        }
        // 주인이 우클릭 → 바로 타기 (웅크리고 우클릭은 쓰다듬기)
        PalType pt = plugin.pals().type(pal.type);
        if (!p.isSneaking() && pt != null && pt.mount && plugin.mounts().canRide(p, pal) == null) {
            plugin.mounts().ride(p, pal);
            return;
        }
        long now = System.currentTimeMillis();
        if (now < c.petReady) {
            p.sendActionBar(Text.c("&d" + name(pal) + " " + hearts(pal)));
            return;
        }
        c.petReady = now + 60_000;
        addAffinity(p, pal, plugin.getConfig().getInt("companion.pet-affinity", 3));
        p.sendActionBar(Text.c("&d" + name(pal) + " &f을(를) 쓰다듬었어요! " + hearts(pal)));
    }

    @EventHandler(ignoreCancelled = true)
    public void onTarget(EntityTargetEvent e) {
        if (e.getEntity().getPersistentDataContainer().has(key, PersistentDataType.STRING)) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent e) {
        if (e.getDamager().getPersistentDataContainer().has(key, PersistentDataType.STRING)) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        if (e.getEntity().getPersistentDataContainer().has(key, PersistentDataType.STRING)) e.setCancelled(true);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        dismiss(e.getPlayer().getUniqueId(), false);
    }

    @EventHandler
    public void onWorld(PlayerChangedWorldEvent e) {
        Comp c = comps.get(e.getPlayer().getUniqueId());
        if (c != null && c.mob != null && c.mob.isValid()) {
            c.mob.remove();
            if (c.label != null && c.label.isValid()) c.label.remove();
        }
    }
}
