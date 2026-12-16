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
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.util.Map;

/** 음식통 설치 · 열기 · 부수기 · 보호 */
public final class FoodListener implements Listener {

    private final CHPlay plugin;

    public FoodListener(CHPlay plugin) {
        this.plugin = plugin;
    }

    private FoodService food() { return plugin.food(); }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlaceCheck(BlockPlaceEvent e) {
        if (!food().isItem(e.getItemInHand())) return;
        Player p = e.getPlayer();
        Plot plot = plugin.plots().at(e.getBlockPlaced().getLocation());
        if (plot == null || !plot.owned() || !plot.member(p.getUniqueId())) {
            e.setCancelled(true);
            p.sendActionBar(Text.c("&c음식통은 내 땅 안에만 설치할 수 있어요."));
            return;
        }
        int max = food().perPlot;
        if (max > 0 && food().countIn(plot) >= max) {
            e.setCancelled(true);
            plugin.msg(p, "&c땅 하나에 음식통은 " + max + "개까지예요.");
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        if (!food().isItem(e.getItemInHand())) return;
        food().place(e.getBlockPlaced(), e.getPlayer());
        plugin.msg(e.getPlayer(), "&a음식통을 설치했어요. &7우클릭해서 음식을 넣으면 배고픈 펠이 먹어요.");
    }

    private boolean canBreak(Player p, FoodBox box) {
        Plot plot = plugin.plots().at(box.world, box.x, box.z);
        return p.hasPermission("chplay.admin.bypass") || (plot != null && plot.can(p.getUniqueId(), com.ch.play.land.Perm.BUILD));
    }

    private void dismantle(Player p, FoodBox box) {
        if (!canBreak(p, box)) {
            p.sendActionBar(Text.c("&c음식통을 회수할 권한이 없어요."));
            return;
        }
        food().remove(box, true);
        plugin.msg(p, "&7음식통을 회수했어요.");
    }

    private void open(Player p, FoodBox box) {
        Plot plot = plugin.plots().at(box.world, box.x, box.z);
        if (!p.hasPermission("chplay.admin.bypass") && (plot == null || !plot.can(p.getUniqueId(), com.ch.play.land.Perm.FOODBOX))) {
            p.sendActionBar(Text.c("&c음식통을 쓸 권한이 없어요."));
            return;
        }
        p.openInventory(box.getInventory());
    }

    /** ItemsAdder 가구 우클릭 · 부수기. 음식통 가구면 true */
    public boolean furniture(Player p, org.bukkit.entity.Entity ent, boolean breaking) {
        FoodBox box = food().boxOf(ent);
        if (box == null) return false;
        if (breaking) {
            if (p.isSneaking()) dismantle(p, box);
            else p.sendActionBar(Text.c("&7웅크리고 좌클릭하면 음식통을 회수해요."));
        } else open(p, box);
        return true;
    }

    /** 가구 음식통 (방벽): 웅크리고 좌클릭 = 회수 */
    @EventHandler(priority = EventPriority.HIGH)
    public void onLeftClick(PlayerInteractEvent e) {
        if (e.getAction() != org.bukkit.event.block.Action.LEFT_CLICK_BLOCK || e.getClickedBlock() == null) return;
        FoodBox box = food().at(e.getClickedBlock());
        if (box == null || e.getClickedBlock().getType() != org.bukkit.Material.BARRIER) return;
        e.setCancelled(true);
        if (e.getPlayer().isSneaking()) dismantle(e.getPlayer(), box);
        else e.getPlayer().sendActionBar(Text.c("&7웅크리고 좌클릭하면 음식통을 회수해요."));
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getAction() != org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK || e.getClickedBlock() == null) return;
        FoodBox box = food().at(e.getClickedBlock());
        if (box == null) return;
        Player p = e.getPlayer();
        if (p.isSneaking() && e.getItem() != null && e.getItem().getType().isBlock()) return;
        e.setCancelled(true);
        if (e.getHand() != EquipmentSlot.HAND) return;
        Plot plot = plugin.plots().at(e.getClickedBlock().getLocation());
        if (!p.hasPermission("chplay.admin.bypass") && (plot == null || !plot.can(p.getUniqueId(), com.ch.play.land.Perm.FOODBOX))) {
            p.sendActionBar(Text.c("&c음식통을 쓸 권한이 없어요."));
            return;
        }
        p.openInventory(box.getInventory());
    }

    /** 음식이 아닌 건 돌려줘요 */
    @EventHandler
    public void onClose(InventoryCloseEvent e) {
        if (!(e.getInventory().getHolder() instanceof FoodBox) || !(e.getPlayer() instanceof Player p)) return;
        Inventory inv = e.getInventory();
        boolean returned = false;
        for (int i = 0; i < inv.getSize(); i++) {
            ItemStack it = inv.getItem(i);
            if (it == null || it.getType().isAir() || food().value(it) > 0) continue;
            inv.setItem(i, null);
            Map<Integer, ItemStack> left = p.getInventory().addItem(it);
            left.values().forEach(r -> p.getWorld().dropItemNaturally(p.getLocation(), r));
            returned = true;
        }
        if (returned) plugin.msg(p, "&7음식이 아닌 아이템은 돌려줬어요.");
        food().markDirty();
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        FoodBox box = food().at(e.getBlock());
        if (box == null) return;
        Plot plot = plugin.plots().at(e.getBlock().getLocation());
        Player p = e.getPlayer();
        if (!p.hasPermission("chplay.admin.bypass") && (plot == null || !plot.can(p.getUniqueId(), com.ch.play.land.Perm.BUILD))) {
            e.setCancelled(true);
            return;
        }
        e.setDropItems(false);
        food().remove(box, true);
        plugin.msg(p, "&7음식통을 회수했어요.");
    }

    private boolean isBox(Block b) {
        return food().at(b) != null;
    }

    /** 호퍼가 진짜 통 블록에 넣고 빼지 않게 */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onMove(InventoryMoveItemEvent e) {
        if (isBoxInv(e.getDestination()) || isBoxInv(e.getSource())) e.setCancelled(true);
    }

    private boolean isBoxInv(Inventory inv) {
        var loc = inv.getLocation();
        return loc != null && loc.getWorld() != null && isBox(loc.getBlock());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPiston(BlockPistonExtendEvent e) {
        for (Block b : e.getBlocks()) if (isBox(b)) {
            e.setCancelled(true);
            return;
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPiston(BlockPistonRetractEvent e) {
        for (Block b : e.getBlocks()) if (isBox(b)) {
            e.setCancelled(true);
            return;
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent e) {
        e.blockList().removeIf(this::isBox);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onExplode(BlockExplodeEvent e) {
        e.blockList().removeIf(this::isBox);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBurn(BlockBurnEvent e) {
        if (isBox(e.getBlock())) e.setCancelled(true);
    }
}
