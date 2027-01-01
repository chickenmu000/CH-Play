package com.ch.play.station;

import com.ch.play.CHPlay;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

/**
 * 펠먹이는 없앴어요 (펠은 황금 밀만 먹어요).
 * 남아 있는 펠먹이는 보이는 대로 같은 개수의 황금 밀로 바꿔요: 접속할 때 가방 · 엔더상자, 상자를 열 때, 주울 때.
 */
public final class FeedCleanup implements Listener {

    private final CHPlay plugin;

    public FeedCleanup(CHPlay plugin) {
        this.plugin = plugin;
    }

    /** 바꾼 개수 */
    static int convert(Inventory inv) {
        if (inv == null) return 0;
        int n = 0;
        ItemStack[] c = inv.getContents();
        for (int i = 0; i < c.length; i++) {
            if (Materials.feedTier(c[i]) <= 0) continue;
            n += c[i].getAmount();
            inv.setItem(i, Materials.goldenWheat(c[i].getAmount()));
        }
        return n;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        int n = convert(p.getInventory()) + convert(p.getEnderChest());
        if (n > 0) plugin.msg(p, "&6[안내] &f펠먹이가 없어져서 가지고 있던 펠먹이 " + n + "개를 &6황금 밀&f로 바꿨어요.");
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onOpen(InventoryOpenEvent e) {
        convert(e.getInventory());
        if (e.getPlayer() instanceof Player p) convert(p.getInventory());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent e) {
        ItemStack it = e.getItem().getItemStack();
        if (Materials.feedTier(it) > 0) e.getItem().setItemStack(Materials.goldenWheat(it.getAmount()));
    }
}
