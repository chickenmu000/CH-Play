package com.ch.play.station;

import com.ch.play.CHPlay;
import com.ch.play.Text;
import com.ch.play.land.Plot;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;

/** 작업장 설치 · 우클릭 · 부수기 · 보호 */
public final class StationListener implements Listener {

    private final CHPlay plugin;

    public StationListener(CHPlay plugin) {
        this.plugin = plugin;
    }

    private StationService svc() { return plugin.stations(); }

    private boolean member(Player p, Block b) {
        if (p.hasPermission("chplay.admin.bypass")) return true;
        Plot plot = plugin.plots().at(b.getLocation());
        return plot != null && plot.can(p.getUniqueId(), com.ch.play.land.Perm.STATION);
    }

    // ------------------------------------------------------------------ 설치

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlaceCheck(BlockPlaceEvent e) {
        StationType t = plugin.stationTypes().typeOf(e.getItemInHand());
        if (t == null) return;
        Player p = e.getPlayer();
        Block b = e.getBlockPlaced();
        Plot plot = plugin.plots().at(b.getLocation());
        if (plot == null || !plot.owned() || !plot.member(p.getUniqueId())) {
            e.setCancelled(true);
            p.sendActionBar(Text.c("&c작업장은 내 땅 안에만 설치할 수 있어요."));
            return;
        }
        int max = stationLimit(plot);
        if (max > 0 && svc().countIn(plot) >= max) {
            e.setCancelled(true);
            plugin.msg(p, "&c이 땅에는 작업장을 " + max + "개까지 설치할 수 있어요. &7(땅 주인 개척 레벨 "
                    + plugin.getConfig().getInt("station-limit.every-levels", 5) + "마다 +"
                    + plugin.getConfig().getInt("station-limit.add", 2) + "개)");
        }
    }

    /** 땅(마을)마다 작업장 최대 수 = 기본 + (주인 개척 레벨 / N) × 추가 */
    private int stationLimit(Plot plot) {
        int base = plugin.getConfig().getInt("station-limit.base", 5);
        if (base <= 0) return 0;
        int every = Math.max(1, plugin.getConfig().getInt("station-limit.every-levels", 5));
        int add = plugin.getConfig().getInt("station-limit.add", 2);
        int lv = plot.owner == null ? 1 : Math.max(1, plugin.tech().data(plot.owner).level);
        int perk = plot.owner == null ? 0 : com.ch.play.tech.Perks.tier(plugin, plot.owner, com.ch.play.tech.Perks.Kind.STATIONS);
        return base + (lv / every) * add + perk;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        StationType t = plugin.stationTypes().typeOf(e.getItemInHand());
        if (t == null) return;
        Block b = e.getBlockPlaced();
        if (b.getType() != t.placed()) b.setType(t.placed());
        svc().place(t, b, e.getPlayer());
        plugin.msg(e.getPlayer(), "&a" + Text.plainName(t.name) + " 을(를) 설치했어요. &7우클릭해서 펠을 배치하세요.");
    }

    // ------------------------------------------------------------------ 우클릭

    /** 웅크리고 좌클릭 = 회수 (모델 작업장은 방벽이라 그냥 못 부숴요) */
    private void dismantle(Player p, Station st) {
        Block b = p.getWorld().getBlockAt(st.x, st.y, st.z);
        if (!member(p, b) || !plugin.land().allowed(p, b.getLocation())) {
            p.sendActionBar(Text.c("&c작업장을 회수할 권한이 없어요."));
            return;
        }
        StationType t = plugin.stationTypes().type(st.typeId);
        if (t == null || b.getType() == t.placed() || b.getType() == t.block) b.setType(org.bukkit.Material.AIR);
        svc().remove(st, true);
        plugin.msg(p, "&7작업장을 회수했어요. 배치된 펠은 펠 보관함으로 돌아갔어요.");
    }

    /** ItemsAdder 가구 우클릭 · 부수기. 작업장 가구면 true (그 이벤트는 취소) */
    public boolean furniture(Player p, org.bukkit.entity.Entity ent, boolean breaking) {
        Station st = svc().modelStation(ent);
        if (st == null) return false;
        if (breaking) {
            if (p.isSneaking()) dismantle(p, st);
            else p.sendActionBar(Text.c("&7웅크리고 좌클릭하면 작업장을 회수해요."));
            return true;
        }
        Block b = p.getWorld().getBlockAt(st.x, st.y, st.z);
        if (!member(p, b)) {
            p.sendActionBar(Text.c("&c작업장을 쓸 권한이 없어요."));
            return true;
        }
        if (!plugin.stationNet().open(p, st)) new StationGui(plugin, st, p, StationGui.Page.MAIN).open(p);
        return true;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onLeftClick(PlayerInteractEvent e) {
        if (e.getAction() != org.bukkit.event.block.Action.LEFT_CLICK_BLOCK || e.getClickedBlock() == null) return;
        Station st = svc().at(e.getClickedBlock());
        if (st == null) return;
        StationType t = plugin.stationTypes().type(st.typeId);
        if (t == null || !t.hasModel()) return; // 블록 작업장은 그냥 부수면 돼요
        e.setCancelled(true);
        if (e.getPlayer().isSneaking()) dismantle(e.getPlayer(), st);
        else e.getPlayer().sendActionBar(Text.c("&7웅크리고 좌클릭하면 작업장을 회수해요."));
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onModelHit(org.bukkit.event.entity.EntityDamageByEntityEvent e) {
        Station st = svc().modelStation(e.getEntity());
        if (st == null) return;
        e.setCancelled(true);
        if (e.getDamager() instanceof Player p) {
            if (p.isSneaking()) dismantle(p, st);
            else p.sendActionBar(Text.c("&7웅크리고 좌클릭하면 작업장을 회수해요."));
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getAction() != org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK || e.getClickedBlock() == null) return;
        Station st = svc().at(e.getClickedBlock());
        if (st == null) return;
        Player p = e.getPlayer();
        // 웅크리고 블록을 들고 있으면 옆에 블록 놓기
        if (p.isSneaking() && e.getItem() != null && e.getItem().getType().isBlock()) return;
        e.setCancelled(true);
        if (e.getHand() != EquipmentSlot.HAND) return;
        if (!member(p, e.getClickedBlock())) {
            p.sendActionBar(Text.c("&c작업장을 쓸 권한이 없어요."));
            return;
        }
        if (!plugin.stationNet().open(p, st)) new StationGui(plugin, st, p, StationGui.Page.MAIN).open(p);
    }

    // ------------------------------------------------------------------ 부수기

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Station st = svc().at(e.getBlock());
        if (st == null) return;
        if (!member(e.getPlayer(), e.getBlock()) || !plugin.land().allowed(e.getPlayer(), e.getBlock().getLocation())) {
            e.setCancelled(true);
            return;
        }
        e.setDropItems(false);
        e.setExpToDrop(0);
        svc().remove(st, true);
        plugin.msg(e.getPlayer(), "&7작업장을 회수했어요. 배치된 펠은 펠 상자로 돌아갔어요.");
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPiston(BlockPistonExtendEvent e) {
        for (Block b : e.getBlocks()) if (svc().at(b) != null) {
            e.setCancelled(true);
            return;
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPiston(BlockPistonRetractEvent e) {
        for (Block b : e.getBlocks()) if (svc().at(b) != null) {
            e.setCancelled(true);
            return;
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent e) {
        e.blockList().removeIf(b -> svc().at(b) != null);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onExplode(BlockExplodeEvent e) {
        e.blockList().removeIf(b -> svc().at(b) != null);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBurn(BlockBurnEvent e) {
        if (svc().at(e.getBlock()) != null) e.setCancelled(true);
    }

    // ------------------------------------------------------------------ 일하는 펠

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDamage(EntityDamageEvent e) {
        if (svc().isWorker(e.getEntity())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onTouch(PlayerInteractEntityEvent e) {
        Station st = svc().modelStation(e.getRightClicked());
        if (st != null) {
            e.setCancelled(true);
            if (e.getHand() != EquipmentSlot.HAND) return;
            Player p = e.getPlayer();
            if (!member(p, p.getWorld().getBlockAt(st.x, st.y, st.z))) {
                p.sendActionBar(Text.c("&c작업장을 쓸 권한이 없어요."));
                return;
            }
            if (!plugin.stationNet().open(p, st)) new StationGui(plugin, st, p, StationGui.Page.MAIN).open(p);
            return;
        }
        if (svc().isWorker(e.getRightClicked())) e.setCancelled(true);
    }
}
