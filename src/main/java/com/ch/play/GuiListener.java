package com.ch.play;

import com.ch.play.land.BuyGui;
import com.ch.play.land.LandAdminGui;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.InventoryHolder;

/** CH-Play 창 클릭 처리 */
public final class GuiListener implements Listener {

    private final CHPlay plugin;

    public GuiListener(CHPlay plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        InventoryHolder h = e.getView().getTopInventory().getHolder();
        if (h instanceof com.ch.play.pal.PalGui pg) {
            int raw = e.getRawSlot();
            if (raw >= e.getView().getTopInventory().getSize()) {
                // 내 인벤토리: 집기는 되고(아이콘 바꾸기용), 쉬프트로 넣기는 막기
                if (e.isShiftClick()) e.setCancelled(true);
                return;
            }
            e.setCancelled(true);
            if (raw < 0 || !(e.getWhoClicked() instanceof Player p)) return;
            com.ch.play.pal.PalGui.Action a = pg.action(raw);
            if (a == null) return;
            try {
                a.run(p, e.getClick());
            } catch (RuntimeException ex) {
                plugin.msg(p, "&c처리 중 오류: " + ex.getMessage());
            }
            return;
        }
        if (h instanceof com.ch.play.station.StationMenu menu) {
            int raw = e.getRawSlot();
            if (raw >= e.getView().getTopInventory().getSize()) {
                if (e.isShiftClick() || e.getClick() == org.bukkit.event.inventory.ClickType.DOUBLE_CLICK) e.setCancelled(true);
                if (e.isShiftClick() && e.getWhoClicked() instanceof Player sp) {
                    org.bukkit.inventory.ItemStack cur = e.getCurrentItem();
                    if (cur != null && !cur.getType().isAir()) {
                        org.bukkit.inventory.ItemStack rest = menu.shiftIn(sp, cur.clone());
                        if (rest == null) e.setCurrentItem(null);
                        else if (rest.getAmount() != cur.getAmount()) e.setCurrentItem(rest);
                    }
                }
                return;
            }
            e.setCancelled(true);
            if (raw < 0 || !(e.getWhoClicked() instanceof Player p)) return;
            try {
                menu.click(p, raw, e.getClick());
            } catch (RuntimeException ex) {
                plugin.msg(p, "&c처리 중 오류: " + ex.getMessage());
            }
            return;
        }
        if (!(h instanceof BuyGui) && !(h instanceof LandAdminGui)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p)) return;
        int raw = e.getRawSlot();
        if (raw < 0 || raw >= e.getView().getTopInventory().getSize()) return;
        if (h instanceof BuyGui buy) {
            if (raw == BuyGui.YES) buy.buy(p);
            else if (raw == BuyGui.NO) p.closeInventory();
        } else if (h instanceof LandAdminGui admin) {
            admin.click(p, raw, e.getClick());
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        InventoryHolder h = e.getView().getTopInventory().getHolder();
        if (h instanceof BuyGui || h instanceof LandAdminGui || h instanceof com.ch.play.pal.PalGui
                || h instanceof com.ch.play.station.StationMenu) e.setCancelled(true);
    }
}
