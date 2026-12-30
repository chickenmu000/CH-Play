package com.ch.play.land;

import com.ch.play.CHPlay;
import com.ch.play.Text;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.hanging.HangingBreakByEntityEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.*;

/**
 * 거주구역: 관리자 범위 지정(도구), 땅문서로 구매, 땅 보호, 들어가고 나갈 때 알림, 테두리 표시.
 */
public final class LandListener implements Listener {

    /** 관리자가 고른 범위 */
    public static final class Selection {
        public String world;
        public Integer x1, z1, x2, z2;
        public Integer y1, y2;

        /** 찍은 두 블록 중 높은 쪽 = 땅 바닥 */
        public Integer floor() {
            if (y1 == null && y2 == null) return null;
            if (y1 == null) return y2;
            if (y2 == null) return y1;
            return Math.max(y1, y2);
        }

        public boolean complete() {
            return world != null && x1 != null && x2 != null;
        }
    }

    private final CHPlay plugin;
    private final NamespacedKey wandKey;
    private final Map<UUID, Selection> selections = new HashMap<>();
    private final Map<UUID, Integer> lastPlot = new HashMap<>();

    public LandListener(CHPlay plugin) {
        this.plugin = plugin;
        this.wandKey = new NamespacedKey(plugin, "land_wand");
        Bukkit.getScheduler().runTaskTimer(plugin, this::drawBorders, 20L, 10L);
    }

    private PlotManager plots() { return plugin.plots(); }

    public Selection selection(Player p) {
        return selections.computeIfAbsent(p.getUniqueId(), k -> new Selection());
    }

    public ItemStack wand() {
        ItemStack it = Text.item(Material.GOLDEN_AXE, "&6거주구역 도구", List.of(
                "&e좌클릭: 첫 번째 모서리",
                "&e우클릭: 두 번째 모서리",
                "",
                "&7그다음 /거주구역 생성 [가격]",
                "&7또는 /거주구역 나누기 <칸크기> [길폭] [가격]"));
        ItemMeta meta = it.getItemMeta();
        meta.getPersistentDataContainer().set(wandKey, PersistentDataType.BYTE, (byte) 1);
        it.setItemMeta(meta);
        return it;
    }

    private boolean isWand(ItemStack it) {
        return it != null && it.hasItemMeta() && it.getItemMeta().getPersistentDataContainer().has(wandKey, PersistentDataType.BYTE);
    }

    // ------------------------------------------------------------------ 권한

    /** 이 자리에서 블록을 부수고 놓고 쓸 수 있는지 */
    public boolean allowed(Player p, Location l) {
        return allowed(p, l, Perm.BUILD);
    }

    /** 이 자리에서 이 권한으로 할 수 있는지 (마을 권한 · 방문자 권한) */
    public boolean allowed(Player p, Location l, Perm perm) {
        if (p.hasPermission("chplay.admin.bypass")) return true;
        Plot plot = plots().at(l);
        if (plot != null) return plot.can(p.getUniqueId(), perm);
        return !plugin.protectedWorld(l.getWorld());
    }

    /** 블록을 우클릭할 때 필요한 권한 */
    public static Perm permFor(Block b) {
        Material m = b.getType();
        String n = m.name();
        if (n.endsWith("_DOOR") || n.endsWith("_TRAPDOOR") || n.endsWith("_FENCE_GATE") || n.endsWith("_BUTTON")
                || m == Material.LEVER || m == Material.BELL || n.endsWith("_PRESSURE_PLATE")) return Perm.DOOR;
        if (b.getState() instanceof org.bukkit.inventory.InventoryHolder) return Perm.CONTAINER;
        return Perm.BUILD;
    }

    public int buildHeight() {
        return Math.max(0, plugin.getConfig().getInt("build-height", 10));
    }

    public int buildHeight(Plot plot) {
        // 마을: village.height 가 0 이하면 제한 없음 (월드 꼭대기까지)
        if (plot != null && plot.village && plugin.getConfig().getInt("village.max-height", 0) <= 0) return 100000;
        return plot != null && plot.height != null ? plot.height : buildHeight();
    }

    private boolean unlimited(Plot plot) {
        return buildHeight(plot) >= 100000;
    }

    /** 높이 제한에 걸리면 이유, 아니면 null. place = 놓기 (false = 부수기) */
    public String heightDeny(Player p, Location l, boolean place) {
        if (p.hasPermission("chplay.admin.bypass")) return null;
        Plot plot = plots().at(l);
        if (plot == null || plot.floor == null) return null;
        int y = l.getBlockY();
        if (y <= plot.floor) return place ? "&c바닥 아래에는 놓을 수 없어요." : "&c바닥은 부술 수 없어요.";
        if (place && y > plot.floor + buildHeight(plot)) return "&c바닥에서 " + buildHeight(plot) + "칸 위까지만 쌓을 수 있어요.";
        return null;
    }

    private boolean height(Player p, Location l, boolean place) {
        String why = heightDeny(p, l, place);
        if (why == null) return true;
        p.sendActionBar(Text.c(why));
        return false;
    }

    private boolean protectedLoc(Location l) {
        return plots().at(l) != null || plugin.protectedWorld(l.getWorld());
    }

    private void deny(Player p, Location l) {
        Plot plot = plots().at(l);
        String msg = plot == null ? "&c여기는 건드릴 수 없어요." : !plot.owned() ? "&c빈 땅이에요. 땅문서로 사면 쓸 수 있어요."
                : plot.member(p.getUniqueId()) ? "&c마을 권한이 없어요. &7(촌장에게 부탁하세요)"
                : plot.village ? "&c" + plot.name + " 마을이에요." : "&c" + plot.ownerName + "님의 땅이에요.";
        p.sendActionBar(Text.c(msg));
    }

    // ------------------------------------------------------------------ 도구 · 땅문서

    @EventHandler(priority = EventPriority.LOWEST)
    public void onInteract(PlayerInteractEvent e) {
        Player p = e.getPlayer();
        ItemStack hand = e.getItem();

        // 관리자 도구
        if (isWand(hand) && p.hasPermission("chplay.admin")) {
            if (e.getHand() != EquipmentSlot.HAND || e.getClickedBlock() == null) return;
            e.setCancelled(true);
            Block b = e.getClickedBlock();
            Selection s = selection(p);
            if (s.world != null && !s.world.equals(b.getWorld().getName())) {
                s.x1 = s.z1 = s.x2 = s.z2 = null;
            }
            s.world = b.getWorld().getName();
            if (e.getAction() == org.bukkit.event.block.Action.LEFT_CLICK_BLOCK) {
                s.x1 = b.getX();
                s.z1 = b.getZ();
                s.y1 = b.getY();
                plugin.msg(p, "첫 번째 모서리: &f" + b.getX() + ", " + b.getZ() + " &7(높이 " + b.getY() + ")");
            } else if (e.getAction() == org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK) {
                s.x2 = b.getX();
                s.z2 = b.getZ();
                s.y2 = b.getY();
                plugin.msg(p, "두 번째 모서리: &f" + b.getX() + ", " + b.getZ() + " &7(높이 " + b.getY() + ")");
            }
            if (s.complete()) {
                int sx = Math.abs(s.x1 - s.x2) + 1, sz = Math.abs(s.z1 - s.z2) + 1;
                plugin.msg(p, "&7범위 " + sx + " x " + sz + ", 바닥 높이 " + s.floor() + " &8(/거주구역 생성 [가격] 또는 /거주구역 나누기 <칸크기>)");
            }
            return;
        }

        // 땅문서 우클릭 -> 구매
        if (plugin.deed().is(hand) && (e.getAction() == org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK
                || e.getAction() == org.bukkit.event.block.Action.RIGHT_CLICK_AIR)) {
            if (e.getHand() != EquipmentSlot.HAND) return;
            e.setCancelled(true);
            Location at = e.getClickedBlock() != null ? e.getClickedBlock().getLocation() : p.getLocation();
            Plot plot = plots().at(at);
            if (plot == null) plot = plots().at(p.getLocation());
            if (plot == null) {
                plugin.msg(p, "&c거주구역 땅이 아니에요. 살 땅 안에서 우클릭하세요.");
                return;
            }
            if (plot.owned()) {
                plugin.msg(p, plot.owner.equals(p.getUniqueId()) ? "&7이미 내 땅이에요." : "&c" + plot.ownerName + "님의 땅이에요.");
                return;
            }
            new BuyGui(plugin, plot).open(p);
            return;
        }

        // 보호
        if (e.getAction() == org.bukkit.event.block.Action.PHYSICAL) {
            if (e.getClickedBlock() == null) return;
            Material m = e.getClickedBlock().getType();
            Perm need = m == Material.FARMLAND || m == Material.TURTLE_EGG ? Perm.BUILD : Perm.DOOR;
            if (!allowed(p, e.getClickedBlock().getLocation(), need)) e.setCancelled(true);
            return;
        }
        if (e.getAction() != org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK || e.getClickedBlock() == null) return;
        Location l = e.getClickedBlock().getLocation();
        // 방명록 · 의뢰 게시판은 누구나
        if (plugin.guestbooks().at(e.getClickedBlock()) != null || plugin.daily().isBoard(e.getClickedBlock())
                || plugin.expeditions().isBoard(e.getClickedBlock())) return;
        if (e.getClickedBlock().getType().isInteractable() && !allowed(p, l, permFor(e.getClickedBlock()))) {
            e.setUseInteractedBlock(org.bukkit.event.Event.Result.DENY);
            deny(p, l);
        }
        if (hand != null && usesOnBlock(hand.getType()) && !allowed(p, l, Perm.BUILD)) {
            e.setUseItemInHand(org.bukkit.event.Event.Result.DENY);
            deny(p, l);
        }
    }

    private static boolean usesOnBlock(Material m) {
        if (m.isBlock()) return true;
        String n = m.name();
        return n.endsWith("_BUCKET") || n.endsWith("_SPAWN_EGG") || n.endsWith("_BOAT") || n.endsWith("_MINECART")
                || n.endsWith("_HOE") || n.endsWith("_SHOVEL") || n.endsWith("_AXE")
                || m == Material.FLINT_AND_STEEL || m == Material.FIRE_CHARGE || m == Material.BONE_MEAL
                || m == Material.ARMOR_STAND || m == Material.ITEM_FRAME || m == Material.GLOW_ITEM_FRAME
                || m == Material.PAINTING || m == Material.END_CRYSTAL || m == Material.MINECART;
    }

    // ------------------------------------------------------------------ 보호

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        if (!allowed(e.getPlayer(), e.getBlock().getLocation())) {
            e.setCancelled(true);
            deny(e.getPlayer(), e.getBlock().getLocation());
        } else if (!height(e.getPlayer(), e.getBlock().getLocation(), false)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        if (!allowed(e.getPlayer(), e.getBlock().getLocation())) {
            e.setCancelled(true);
            deny(e.getPlayer(), e.getBlock().getLocation());
        } else if (!height(e.getPlayer(), e.getBlock().getLocation(), true)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBucket(PlayerBucketEmptyEvent e) {
        if (!allowed(e.getPlayer(), e.getBlock().getLocation()) || !height(e.getPlayer(), e.getBlock().getLocation(), true)) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBucket(PlayerBucketFillEvent e) {
        if (!allowed(e.getPlayer(), e.getBlock().getLocation()) || !height(e.getPlayer(), e.getBlock().getLocation(), false)) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHanging(HangingBreakByEntityEvent e) {
        Player p = attacker(e.getRemover());
        if (p != null ? !allowed(p, e.getEntity().getLocation()) : protectedLoc(e.getEntity().getLocation())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamageDeco(EntityDamageByEntityEvent e) {
        Entity v = e.getEntity();
        if (!(v instanceof ArmorStand || v instanceof Hanging)) return;
        if (v instanceof ArmorStand as && as.isMarker()) return;
        Player p = attacker(e.getDamager());
        if (p != null ? !allowed(p, v.getLocation()) : protectedLoc(v.getLocation())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInteractDeco(PlayerInteractEntityEvent e) {
        Entity v = e.getRightClicked();
        if (!(v instanceof ItemFrame)) return;
        if (!allowed(e.getPlayer(), v.getLocation())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onArmorStand(PlayerArmorStandManipulateEvent e) {
        if (!allowed(e.getPlayer(), e.getRightClicked().getLocation())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent e) {
        e.blockList().removeIf(b -> protectedLoc(b.getLocation()));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onExplode(BlockExplodeEvent e) {
        e.blockList().removeIf(b -> protectedLoc(b.getLocation()));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSpread(BlockSpreadEvent e) {
        if (e.getSource().getType() == Material.FIRE && protectedLoc(e.getBlock().getLocation())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBurn(BlockBurnEvent e) {
        if (protectedLoc(e.getBlock().getLocation())) e.setCancelled(true);
    }

    /** 물·용암이 다른 땅으로 흘러들어가지 않게 */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onFlow(BlockFromToEvent e) {
        Plot from = plots().at(e.getBlock().getLocation());
        Plot to = plots().at(e.getToBlock().getLocation());
        if (to != null && from != to) e.setCancelled(true);
    }

    /** 피스톤이 땅 경계를 넘어 블록을 밀지 않게 */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPiston(BlockPistonExtendEvent e) {
        Plot base = plots().at(e.getBlock().getLocation());
        for (Block b : e.getBlocks()) {
            Block dest = b.getRelative(e.getDirection());
            Plot to = plots().at(dest.getLocation());
            if (to != null && to != base) {
                e.setCancelled(true);
                return;
            }
            if (to != null && to.floor != null && (dest.getY() <= to.floor || dest.getY() > to.floor + buildHeight(to)
                    || b.getY() <= to.floor)) {
                e.setCancelled(true);
                return;
            }
        }
    }

    private static Player attacker(Entity e) {
        if (e instanceof Player p) return p;
        if (e instanceof Projectile pr && pr.getShooter() instanceof Player p) return p;
        return null;
    }

    // ------------------------------------------------------------------ 들어가고 나갈 때

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        Location to = e.getTo();
        if (to.getBlockX() == e.getFrom().getBlockX() && to.getBlockZ() == e.getFrom().getBlockZ()
                && to.getWorld() == e.getFrom().getWorld()) return;
        updateArea(e.getPlayer(), to);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent e) {
        updateArea(e.getPlayer(), e.getTo());
    }

    private void updateArea(Player p, Location to) {
        Plot plot = plots().at(to);
        int id = plot == null ? -1 : plot.id;
        Integer prev = lastPlot.put(p.getUniqueId(), id);
        if (prev != null && prev == id) return;
        if (plugin.villageUpgrades() != null) {
            Plot before = prev == null || prev < 0 ? null : plots().get(prev);
            plugin.villageUpgrades().moved(p, plot, before == null || !before.village || before != plot);
        }
        if (plot == null) {
            if (prev != null && prev != -1) p.sendActionBar(Text.c("&7거주구역 땅을 벗어났어요"));
            return;
        }
        if (plot.village) {
            boolean mine = plot.member(p.getUniqueId());
            p.sendActionBar(Text.c(plot.colored(mine ? "&a" : "&f") + " &7마을 &8(촌장 " + plot.ownerName + ")" + (mine ? "" : " &7- 방문 중")));
            return;
        }
        if (!plot.owned()) {
            p.sendActionBar(Text.c("&e빈 땅 " + plot.label() + " &7(" + plot.sizeX() + "x" + plot.sizeZ() + ")"
                    + (plot.price > 0 ? " &6" + Text.money(plot.price) + " 골드" : "") + " &8- 땅문서로 구매"));
        } else if (plot.member(p.getUniqueId())) {
            p.sendActionBar(Text.c("&a" + (plot.owner.equals(p.getUniqueId()) ? "내 땅" : plot.ownerName + "님의 땅 (함께 사용)") + " " + plot.label()));
        } else {
            p.sendActionBar(Text.c("&f" + plot.ownerName + "&7님의 땅 " + plot.label()));
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        lastPlot.remove(e.getPlayer().getUniqueId());
        selections.remove(e.getPlayer().getUniqueId());
    }

    // ------------------------------------------------------------------ 테두리

    /** 땅문서·도구를 들고 있으면 근처 땅 테두리를 파티클로 */
    private void drawBorders() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            ItemStack hand = p.getInventory().getItemInMainHand();
            boolean deed = plugin.deed().is(hand);
            boolean wand = isWand(hand) && p.hasPermission("chplay.admin");
            if (!deed && !wand) continue;
            Location l = p.getLocation();
            int r = 20;
            Set<Plot> near = new HashSet<>();
            for (int dx = -r; dx <= r; dx += 8) {
                for (int dz = -r; dz <= r; dz += 8) {
                    Plot pl = plots().at(l.getWorld().getName(), l.getBlockX() + dx, l.getBlockZ() + dz);
                    if (pl != null) near.add(pl);
                }
            }
            Plot here = plots().at(l);
            if (here != null) near.add(here);
            for (Plot pl : near) {
                if (wand) {
                    // 관리자 도구: 바닥이 정해진 땅 = 초록 (바닥 위 + 쌓기 한계 높이), 안 정해진 땅 = 회색
                    if (pl.floor != null) {
                        outline(p, pl.minX, pl.minZ, pl.maxX + 1, pl.maxZ + 1, Color.fromRGB(0x3DDC5A), pl.floor + 1.1);
                        if (!unlimited(pl)) outline(p, pl.minX, pl.minZ, pl.maxX + 1, pl.maxZ + 1, Color.fromRGB(0xA8F0B4), pl.floor + buildHeight(pl) + 1.0);
                    } else {
                        outline(p, pl.minX, pl.minZ, pl.maxX + 1, pl.maxZ + 1, Color.fromRGB(0x9A9A9A), l.getY() + 0.3);
                    }
                    continue;
                }
                Color c = !pl.owned() ? Color.fromRGB(0xF2C14E) : pl.member(p.getUniqueId()) ? Color.fromRGB(0x5CC46A) : Color.fromRGB(0xE5534B);
                outline(p, pl.minX, pl.minZ, pl.maxX + 1, pl.maxZ + 1, c, pl.floor != null ? pl.floor + 1.1 : l.getY() + 0.3);
            }
            if (wand) {
                Selection s = selections.get(p.getUniqueId());
                if (s != null && s.complete() && s.world.equals(l.getWorld().getName())) {
                    Integer f = s.floor();
                    outline(p, Math.min(s.x1, s.x2), Math.min(s.z1, s.z2), Math.max(s.x1, s.x2) + 1, Math.max(s.z1, s.z2) + 1,
                            Color.fromRGB(0x5BC0EB), f != null ? f + 1.1 : l.getY() + 0.3);
                }
            }
        }
    }

    private static void outline(Player p, int x1, int z1, int x2, int z2, Color color, double y) {
        Particle.DustOptions dust = new Particle.DustOptions(color, 1.2f);
        Location pl = p.getLocation();
        int range = 24;
        for (int x = Math.max(x1, pl.getBlockX() - range); x <= Math.min(x2, pl.getBlockX() + range); x++) {
            p.spawnParticle(Particle.DUST, x, y, z1, 1, 0, 0, 0, 0, dust);
            p.spawnParticle(Particle.DUST, x, y, z2, 1, 0, 0, 0, 0, dust);
        }
        for (int z = Math.max(z1, pl.getBlockZ() - range); z <= Math.min(z2, pl.getBlockZ() + range); z++) {
            p.spawnParticle(Particle.DUST, x1, y, z, 1, 0, 0, 0, 0, dust);
            p.spawnParticle(Particle.DUST, x2, y, z, 1, 0, 0, 0, 0, dust);
        }
    }
}
