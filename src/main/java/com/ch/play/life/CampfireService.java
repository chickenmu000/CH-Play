package com.ch.play.life;

import com.ch.play.CHPlay;
import com.ch.play.Text;
import com.ch.play.station.Materials;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.data.type.Campfire;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ShapelessRecipe;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.event.entity.EntityDismountEvent;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 모닥불 캠핑
 *  - 연구 4레벨 '모닥불' 아이템을 설치해야 캠핑 모닥불이 돼요 (일반 모닥불은 X)
 *  - config campfire.model: ItemsAdder 가구 (ia:네임스페이스:아이디) → 그 모양으로, 비우면 바닐라 모닥불
 *  - 모닥불 4칸 안: 따뜻함 (재생) · 같이 있는 사람 수만큼 더 좋아요
 *      1명 재생 I · 2명+ 재생 I + 행운 · 3명+ 재생 II + 행운 + 서두름
 *  - 모닥불 둘레 통나무 · 계단 · 반블록을 빈손 우클릭 → 앉기 (앉으면 효과가 한 단계 위)
 *  - 마시멜로 (설탕 2 + 달걀 → 4개): 모닥불에 대고 우클릭 → 굽기 (노릇 · 완벽 · 까맣게 탐)
 *  - 업적: camp (친구와 모닥불 곁에 있던 분) · marshmallow (잘 구운 마시멜로)
 */
public final class CampfireService implements Listener {

    private static final int R = 4;
    private final CHPlay plugin;
    private final NamespacedKey seatKey;
    private final Map<UUID, Integer> campSeconds = new HashMap<>();
    private final Map<UUID, Long> roasting = new HashMap<>();
    private final Map<UUID, ArmorStand> seats = new HashMap<>();
    private final NamespacedKey itemKey, modelKey;
    /** 설치된 모닥불: "world,x,y,z" → 주인 */
    private final Map<String, UUID> camps = new HashMap<>();
    private final java.io.File file;
    private BukkitTask task;

    public CampfireService(CHPlay plugin) {
        this.plugin = plugin;
        this.seatKey = new NamespacedKey(plugin, "camp_seat");
        this.itemKey = new NamespacedKey(plugin, "camp_item");
        this.modelKey = new NamespacedKey(plugin, "camp_model");
        this.file = new java.io.File(plugin.getDataFolder(), "campfires.yml");
        load();
        // 남아 있던 의자 정리
        for (World w : Bukkit.getWorlds())
            for (Entity e : w.getEntitiesByClass(ArmorStand.class))
                if (e.getPersistentDataContainer().has(seatKey)) e.remove();
        try {
            NamespacedKey rk = new NamespacedKey(plugin, "marshmallow");
            Bukkit.removeRecipe(rk);
            ShapelessRecipe r = new ShapelessRecipe(rk, marshmallow(4));
            r.addIngredient(2, Material.SUGAR);
            r.addIngredient(Material.EGG);
            Bukkit.addRecipe(r);
        } catch (Throwable t) {
            plugin.getLogger().warning("[캠핑] 마시멜로 조합법 등록 실패: " + t);
        }
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 100L, 100L);
    }

    public void shutdown() {
        if (task != null) task.cancel();
        for (ArmorStand a : seats.values()) a.remove();
        seats.clear();
    }

    private boolean on() {
        return plugin.getConfig().getBoolean("campfire.enabled", true);
    }

    // ------------------------------------------------------------------ 아이템

    public static ItemStack marshmallow(int n) {
        return Materials.make(Material.COOKIE, "marshmallow", "&f마시멜로", List.of(
                "&7말랑말랑 하얀 마시멜로.",
                "&7캠핑 모닥불에 대고 우클릭하면 구워요.",
                "&8캠핑"), n);
    }

    static ItemStack roasted(int quality) {
        return switch (quality) {
            case 2 -> Materials.make(Material.COOKIE, "marshmallow_perfect", "&6완벽하게 구운 마시멜로 &e★", List.of(
                    "&7겉은 바삭, 속은 쫀득!", "&a먹으면: 재생 · 행운 · 점프", "&8캠핑"), 1);
            case 1 -> Materials.make(Material.COOKIE, "marshmallow_roasted", "&e노릇노릇 구운 마시멜로", List.of(
                    "&7달콤한 냄새가 솔솔", "&a먹으면: 재생 · 신속", "&8캠핑"), 1);
            default -> Materials.make(Material.COOKIE, "marshmallow_burnt", "&8까맣게 탄 마시멜로", List.of(
                    "&7앗 뜨거... 너무 오래 구웠어요", "&8먹을 수는 있어요 (아마도)", "&8캠핑"), 1);
        };
    }

    // ------------------------------------------------------------------ 모닥불 찾기

    private String model() {
        return plugin.getConfig().getString("campfire.model", "");
    }

    static String key(Block b) {
        return b.getWorld().getName() + "," + b.getX() + "," + b.getY() + "," + b.getZ();
    }

    private Block block(String k) {
        String[] a = k.split(",");
        World w = Bukkit.getWorld(a[0]);
        return w == null ? null : w.getBlockAt(Integer.parseInt(a[1]), Integer.parseInt(a[2]), Integer.parseInt(a[3]));
    }

    /** 캠핑 모닥불인지 (바닐라 모양이면 불이 붙어 있어야) */
    private boolean lit(Block b) {
        if (b == null || !camps.containsKey(key(b))) return false;
        if (b.getBlockData() instanceof Campfire c) return c.isLit();
        return true;
    }

    private Block nearFire(Location l) {
        Block best = null;
        double bd = Double.MAX_VALUE;
        String w = l.getWorld().getName();
        for (String k : camps.keySet()) {
            if (!k.startsWith(w + ",")) continue;
            String[] a = k.split(",");
            double dx = Integer.parseInt(a[1]) + 0.5 - l.getX(), dy = Integer.parseInt(a[2]) - l.getY(), dz = Integer.parseInt(a[3]) + 0.5 - l.getZ();
            if (Math.abs(dy) > 2.5 || Math.abs(dx) > R + 0.5 || Math.abs(dz) > R + 0.5) continue;
            double d = dx * dx + dy * dy + dz * dz;
            if (d >= bd) continue;
            Block b = block(k);
            if (!b.getChunk().isLoaded() || !lit(b)) continue;
            bd = d;
            best = b;
        }
        return best;
    }

    // ------------------------------------------------------------------ 모닥불 아이템 · 설치

    public ItemStack item(int n) {
        ItemStack it = Text.item(Material.CAMPFIRE, "&6캠핑 모닥불", List.of(
                "&7곁에 있으면 따뜻해져서 체력이 차요.",
                "&7친구랑 같이 있을수록 효과가 좋아요.",
                "&7둘레 통나무 · 계단에 앉고, 마시멜로도 구워요.",
                "",
                "&e설치하세요. &7(웅크리고 좌클릭하면 회수)"));
        org.bukkit.inventory.meta.ItemMeta m = it.getItemMeta();
        m.getPersistentDataContainer().set(itemKey, PersistentDataType.BYTE, (byte) 1);
        it.setItemMeta(m);
        if (com.ch.play.IA.isIa(model())) com.ch.play.IA.skin(it, com.ch.play.IA.id(model()));
        it.setAmount(Math.max(1, Math.min(64, n)));
        return it;
    }

    private boolean isItem(ItemStack it) {
        return it != null && it.hasItemMeta() && it.getItemMeta().getPersistentDataContainer().has(itemKey, PersistentDataType.BYTE);
    }

    private void load() {
        camps.clear();
        org.bukkit.configuration.file.YamlConfiguration y = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(file);
        var sec = y.getConfigurationSection("camps");
        if (sec != null) for (String k : sec.getKeys(false)) {
            try {
                camps.put(k.replace(";", ","), UUID.fromString(sec.getString(k, "")));
            } catch (IllegalArgumentException ignored) {
            }
        }
    }

    private void save() {
        org.bukkit.configuration.file.YamlConfiguration y = new org.bukkit.configuration.file.YamlConfiguration();
        for (Map.Entry<String, UUID> e : camps.entrySet()) y.set("camps." + e.getKey().replace(",", ";").replace(".", "_"), e.getValue().toString());
        try {
            y.save(file);
        } catch (java.io.IOException ex) {
            plugin.getLogger().warning("campfires.yml 저장 실패: " + ex.getMessage());
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlace(org.bukkit.event.block.BlockPlaceEvent e) {
        if (!isItem(e.getItemInHand())) return;
        Block b = e.getBlockPlaced();
        String k = key(b);
        camps.put(k, e.getPlayer().getUniqueId());
        save();
        String mdl = model();
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (com.ch.play.IA.isIa(mdl) && com.ch.play.IA.available()) {
                b.setType(Material.BARRIER);
                Entity f = com.ch.play.IA.spawn(com.ch.play.IA.id(mdl), com.ch.play.Facing.at(b));
                if (f != null) f.getPersistentDataContainer().set(modelKey, PersistentDataType.STRING, k);
                Block up = b.getRelative(0, 1, 0);
                if (up.getType().isAir()) {
                    up.setType(Material.LIGHT);
                    if (up.getBlockData() instanceof org.bukkit.block.data.Levelled lv) {
                        lv.setLevel(14);
                        up.setBlockData(lv);
                    }
                }
            }
        });
        e.getPlayer().sendActionBar(Text.c("&6모닥불을 피웠어요 &7· 곁에 모여 쉬어 보세요"));
    }

    private void dismantle(Player p, String k) {
        UUID owner = camps.get(k);
        if (owner != null && !owner.equals(p.getUniqueId()) && !p.hasPermission("chplay.admin.bypass")) {
            p.sendActionBar(Text.c("&c다른 사람의 모닥불이에요."));
            return;
        }
        camps.remove(k);
        save();
        Block b = block(k);
        if (b != null) {
            for (Entity ent : b.getWorld().getNearbyEntities(b.getLocation().add(0.5, 0.5, 0.5), 1, 1.5, 1))
                if (k.equals(ent.getPersistentDataContainer().get(modelKey, PersistentDataType.STRING))) {
                    if (com.ch.play.IA.available()) com.ch.play.IA.remove(ent);
                    else ent.remove();
                }
            if (b.getRelative(0, 1, 0).getType() == Material.LIGHT) b.getRelative(0, 1, 0).setType(Material.AIR);
            if (b.getType() == Material.BARRIER || b.getType() == Material.CAMPFIRE || b.getType() == Material.SOUL_CAMPFIRE) b.setType(Material.AIR);
            b.getWorld().dropItemNaturally(b.getLocation().add(0.5, 0.5, 0.5), item(1));
        }
        p.sendActionBar(Text.c("&7모닥불을 회수했어요."));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBreakFire(BlockBreakEvent e) {
        String k = key(e.getBlock());
        if (!camps.containsKey(k)) return;
        e.setCancelled(true);
        dismantle(e.getPlayer(), k);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onBarrierHit(PlayerInteractEvent e) {
        if (e.getAction() != Action.LEFT_CLICK_BLOCK || e.getClickedBlock() == null) return;
        if (e.getClickedBlock().getType() != Material.BARRIER) return;
        String k = key(e.getClickedBlock());
        if (!camps.containsKey(k)) return;
        e.setCancelled(true);
        if (e.getPlayer().isSneaking()) dismantle(e.getPlayer(), k);
        else e.getPlayer().sendActionBar(Text.c("&7웅크리고 좌클릭하면 모닥불을 회수해요."));
    }

    /** ItemsAdder 가구 우클릭 · 부수기 */
    public boolean furniture(Player p, Entity ent, boolean breaking) {
        String k = ent.getPersistentDataContainer().get(modelKey, PersistentDataType.STRING);
        if (k == null || !camps.containsKey(k)) return false;
        if (breaking) {
            if (p.isSneaking()) dismantle(p, k);
            else p.sendActionBar(Text.c("&7웅크리고 좌클릭하면 모닥불을 회수해요."));
        } else if ("marshmallow".equals(Materials.idOf(p.getInventory().getItemInMainHand()))) roast(p, block(k));
        else p.sendActionBar(Text.c("&6따뜻한 모닥불 &7· 마시멜로를 들고 우클릭하면 구워요"));
        return true;
    }

    // ------------------------------------------------------------------ 5초마다

    private void tick() {
        if (!on()) return;
        Map<Block, List<Player>> camps = new HashMap<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.isDead() || p.getGameMode() == GameMode.SPECTATOR) continue;
            Block f = nearFire(p.getLocation());
            if (f != null) camps.computeIfAbsent(f, k -> new ArrayList<>()).add(p);
        }
        ThreadLocalRandom r = ThreadLocalRandom.current();
        for (Map.Entry<Block, List<Player>> e : camps.entrySet()) {
            List<Player> ps = e.getValue();
            int n = ps.size();
            Location fire = e.getKey().getLocation().add(0.5, 0.6, 0.5);
            World w = fire.getWorld();
            boolean night = w.getTime() > 13000 && w.getTime() < 23000;
            // 불꽃 · 탁탁
            w.spawnParticle(Particle.LAVA, fire, Math.min(6, 1 + n), 0.2, 0.1, 0.2, 0);
            if (n >= 2) w.spawnParticle(Particle.SMALL_FLAME, fire.clone().add(0, 0.3, 0), 6 + n * 2, 0.25, 0.4, 0.25, 0.01);
            if (r.nextInt(2) == 0) w.playSound(fire, Sound.BLOCK_CAMPFIRE_CRACKLE, 0.2f, 0.8f + r.nextFloat() * 0.4f);
            for (Player p : ps) {
                int lv = Math.min(3, n) + (seats.containsKey(p.getUniqueId()) ? 1 : 0);
                p.addPotionEffect(new PotionEffect(PotionEffectType.REGENERATION, 140, lv >= 3 ? 1 : 0, true, false, true));
                if (lv >= 2) p.addPotionEffect(new PotionEffect(PotionEffectType.LUCK, 140, 0, true, false, true));
                if (lv >= 3) p.addPotionEffect(new PotionEffect(PotionEffectType.HASTE, 140, 0, true, false, true));
                if (p.getFireTicks() > 0) p.setFireTicks(0);
                if (p.getFreezeTicks() > 0) p.setFreezeTicks(0);
                String who = n >= 2 ? " &7· &f" + n + "명이 함께" : "";
                String sit = seats.containsKey(p.getUniqueId()) ? " &7· &a앉아서 쉬는 중" : "";
                p.sendActionBar(Text.c("&6모닥불 곁 &7· &e따뜻해요" + who + sit + (night ? " &7· &b별이 예뻐요" : "")));
                if (n >= 2) {
                    int s = campSeconds.merge(p.getUniqueId(), 5, Integer::sum);
                    if (s >= 60) {
                        campSeconds.put(p.getUniqueId(), s - 60);
                        if (plugin.achievements() != null) plugin.achievements().add(p, "camp", 1);
                    }
                }
            }
            // 밤에 친구들이랑 있으면 가끔 하트 · 반짝
            if (n >= 2 && night && r.nextInt(4) == 0)
                for (Player p : ps) p.spawnParticle(Particle.END_ROD, p.getLocation().add(0, 3.5, 0), 3, 2, 0.5, 2, 0.01);
        }
    }

    // ------------------------------------------------------------------ 앉기

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = false)
    public void onSit(PlayerInteractEvent e) {
        if (!on() || e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getHand() != EquipmentSlot.HAND) return;
        Player p = e.getPlayer();
        Block b = e.getClickedBlock();
        if (b == null || p.isSneaking() || p.isInsideVehicle() || !p.getInventory().getItemInMainHand().getType().isAir()) return;
        String t = b.getType().name();
        boolean seat = Tag.LOGS.isTagged(b.getType()) || t.endsWith("_STAIRS") || t.endsWith("_SLAB");
        if (!seat || nearFire(b.getLocation()) == null) return;
        if (!b.getRelative(0, 1, 0).isPassable()) return;
        e.setCancelled(true);
        double h = t.endsWith("_STAIRS") || t.endsWith("_SLAB") ? 0.5 : 1.0;
        if (t.endsWith("_SLAB") && b.getBlockData() instanceof org.bukkit.block.data.type.Slab s && s.getType() != org.bukkit.block.data.type.Slab.Type.BOTTOM) h = 1.0;
        Location at = b.getLocation().add(0.5, h - 0.05, 0.5);
        Location face = p.getLocation();
        at.setYaw(face.getYaw());
        ArmorStand a = b.getWorld().spawn(at, ArmorStand.class, s -> {
            s.setInvisible(true);
            s.setMarker(true);
            s.setGravity(false);
            s.setInvulnerable(true);
            s.setSmall(true);
            s.setPersistent(false);
            s.getPersistentDataContainer().set(seatKey, PersistentDataType.BYTE, (byte) 1);
        });
        a.addPassenger(p);
        seats.put(p.getUniqueId(), a);
        p.playSound(p.getLocation(), Sound.BLOCK_WOOD_PLACE, 0.2f, 1.2f);
        p.sendActionBar(Text.c("&a앉았어요 &7· 웅크리면 일어나요"));
    }

    @EventHandler
    public void onStand(EntityDismountEvent e) {
        if (!(e.getEntity() instanceof Player p)) return;
        ArmorStand a = seats.remove(p.getUniqueId());
        if (a == null) return;
        a.remove();
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (p.isOnline()) p.teleport(p.getLocation().add(0, 0.6, 0));
        });
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        ArmorStand a = seats.remove(e.getPlayer().getUniqueId());
        if (a != null) a.remove();
        campSeconds.remove(e.getPlayer().getUniqueId());
        roasting.remove(e.getPlayer().getUniqueId());
    }

    @EventHandler(ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Location c = e.getBlock().getLocation().add(0.5, 0, 0.5);
        for (Map.Entry<UUID, ArmorStand> s : new ArrayList<>(seats.entrySet())) {
            if (s.getValue().getLocation().getBlock().equals(e.getBlock()) || s.getValue().getLocation().distanceSquared(c) < 0.6) {
                s.getValue().eject();
            }
        }
    }

    // ------------------------------------------------------------------ 마시멜로 굽기

    @EventHandler(priority = EventPriority.HIGH)
    public void onRoast(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getHand() != EquipmentSlot.HAND) return;
        ItemStack it = e.getItem();
        if (!"marshmallow".equals(Materials.idOf(it))) return;
        Block b = e.getClickedBlock();
        e.setCancelled(true);
        roast(e.getPlayer(), b);
    }

    private void roast(Player p, Block b) {
        if (b == null || !lit(b)) {
            p.sendActionBar(Text.c("&7캠핑 모닥불에 대고 우클릭하세요"));
            return;
        }
        ItemStack it = p.getInventory().getItemInMainHand();
        if (!"marshmallow".equals(Materials.idOf(it))) return;
        if (roasting.containsKey(p.getUniqueId())) return;
        it.setAmount(it.getAmount() - 1);
        p.getInventory().setItemInMainHand(it.getAmount() <= 0 ? null : it);
        roasting.put(p.getUniqueId(), System.currentTimeMillis());
        Location fire = b.getLocation().add(0.5, 1.0, 0.5);
        // 3초 굽기 · 자리를 뜨면 실패
        int[] step = {0};
        Bukkit.getScheduler().runTaskTimer(plugin, t -> {
            if (!p.isOnline() || p.getLocation().distanceSquared(fire) > 25) {
                t.cancel();
                roasting.remove(p.getUniqueId());
                if (p.isOnline()) {
                    p.sendActionBar(Text.c("&c모닥불에서 멀어져서 마시멜로를 떨어뜨렸어요"));
                }
                return;
            }
            step[0]++;
            p.getWorld().spawnParticle(Particle.SMOKE, fire, 2, 0.1, 0.1, 0.1, 0.01);
            String bar = "&6" + "■".repeat(step[0]) + "&8" + "■".repeat(6 - step[0]);
            p.sendActionBar(Text.c("&e마시멜로 굽는 중 " + bar));
            if (step[0] < 6) return;
            t.cancel();
            roasting.remove(p.getUniqueId());
            int roll = ThreadLocalRandom.current().nextInt(100);
            int q = roll < 15 ? 2 : roll < 80 ? 1 : 0;
            p.getInventory().addItem(roasted(q)).values().forEach(l -> p.getWorld().dropItemNaturally(p.getLocation(), l));
            if (q == 2) {
                p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.2f, 1.8f);
                p.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, fire, 8, 0.3, 0.3, 0.3, 0);
                p.sendActionBar(Text.c("&6완벽하게 구웠어요! &e★"));
            } else if (q == 1) {
                p.playSound(p.getLocation(), Sound.BLOCK_FIRE_EXTINGUISH, 0.2f, 1.6f);
                p.sendActionBar(Text.c("&e노릇노릇 잘 구웠어요"));
            } else {
                p.playSound(p.getLocation(), Sound.BLOCK_FIRE_EXTINGUISH, 0.2f, 0.6f);
                p.getWorld().spawnParticle(Particle.LARGE_SMOKE, fire, 6, 0.1, 0.2, 0.1, 0.02);
                p.sendActionBar(Text.c("&8앗... 까맣게 탔어요"));
            }
            if (q >= 1 && plugin.achievements() != null) plugin.achievements().add(p, "marshmallow", 1);
        }, 10L, 10L);
    }

    @EventHandler
    public void onEat(PlayerItemConsumeEvent e) {
        String id = Materials.idOf(e.getItem());
        if (id == null || !id.startsWith("marshmallow")) return;
        Player p = e.getPlayer();
        switch (id) {
            case "marshmallow_perfect" -> {
                p.addPotionEffect(new PotionEffect(PotionEffectType.REGENERATION, 20 * 30, 1));
                p.addPotionEffect(new PotionEffect(PotionEffectType.LUCK, 20 * 300, 0));
                p.addPotionEffect(new PotionEffect(PotionEffectType.JUMP_BOOST, 20 * 120, 0));
                p.getWorld().spawnParticle(Particle.HEART, p.getLocation().add(0, 2, 0), 4, 0.3, 0.2, 0.3, 0);
            }
            case "marshmallow_roasted" -> {
                p.addPotionEffect(new PotionEffect(PotionEffectType.REGENERATION, 20 * 15, 0));
                p.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, 20 * 90, 0));
            }
            case "marshmallow_burnt" -> p.addPotionEffect(new PotionEffect(PotionEffectType.NAUSEA, 20 * 4, 0));
            default -> {
            }
        }
    }
}
