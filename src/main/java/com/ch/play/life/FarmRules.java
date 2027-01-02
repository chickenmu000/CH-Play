package com.ch.play.life;

import com.ch.play.CHPlay;
import com.ch.play.station.Materials;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.ItemStack;

import java.util.EnumSet;
import java.util.Set;

/**
 * 농사 규칙
 *  - 괭이로 경작지 만들기: 기본은 가능 (config farm.no-tilling: true 면 막아요)
 *  - 황금 밀은 빵 · 동물 먹이 · 퇴비로 못 써요 (펠 먹이 전용)
 */
public final class FarmRules implements Listener {

    private static final Set<Material> TILLABLE = EnumSet.of(Material.DIRT, Material.GRASS_BLOCK, Material.DIRT_PATH,
            Material.COARSE_DIRT, Material.ROOTED_DIRT);

    private final CHPlay plugin;

    public FarmRules(CHPlay plugin) {
        this.plugin = plugin;
    }

    private static boolean golden(ItemStack it) {
        return "golden_wheat".equals(Materials.idOf(it));
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onHoe(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getItem() == null) return;
        Block b = e.getClickedBlock();
        if (b == null) return;
        ItemStack it = e.getItem();
        if (golden(it) && b.getType() == Material.COMPOSTER) {
            e.setCancelled(true);
            return;
        }
        if (!Tag.ITEMS_HOES.isTagged(it.getType()) || !TILLABLE.contains(b.getType())) return;
        if (!plugin.getConfig().getBoolean("farm.no-tilling", false)) return;
        e.setCancelled(true);
        e.getPlayer().sendActionBar(com.ch.play.Text.c("&c이 서버에서는 경작지를 만들 수 없어요"));
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onFeed(PlayerInteractEntityEvent e) {
        if (golden(e.getPlayer().getInventory().getItem(e.getHand()))) e.setCancelled(true);
    }

    @EventHandler
    public void onCraft(PrepareItemCraftEvent e) {
        for (ItemStack it : e.getInventory().getMatrix()) if (golden(it)) {
            e.getInventory().setResult(null);
            return;
        }
    }
}
