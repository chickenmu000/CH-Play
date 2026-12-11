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
        if (h instanceof BuyGui || h instanceof LandAdminGui) e.setCancelled(true);
    }
}
