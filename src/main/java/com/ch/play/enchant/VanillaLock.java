package com.ch.play.enchant;

import com.ch.play.CHPlay;
import com.ch.play.Mythic;
import com.ch.play.Text;
import org.bukkit.Material;
import org.bukkit.entity.AbstractVillager;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.PiglinBarterEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.world.LootGenerateEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.MerchantInventory;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.Iterator;
import java.util.List;

/**
 * 야생 인챈트 막기 (인챈트는 인챈트 테이블 소켓으로만)
 *  - 상자 전리품 · 몹 드롭 · 바꾸기 · 주운 아이템: 바닐라 장비의 인챈트를 지우고, 인챈트 책은 없애요
 *  - 주민 · 떠돌이 상인 거래 막기
 *  설정: config.yml enchant.strip-wild-enchants · enchant.block-villager-trade
 *  플러그인 데이터가 붙은 아이템(소켓 장비 · 커스텀 무기 등)은 건드리지 않아요.
 */
public final class VanillaLock implements Listener {

    private final CHPlay plugin;

    public VanillaLock(CHPlay plugin) {
        this.plugin = plugin;
    }

    private boolean strip() { return plugin.getConfig().getBoolean("enchant.strip-wild-enchants", true); }

    /** 인챈트 책이면 true (없애야 해요). 바닐라 장비면 인챈트를 지워요 */
    private boolean clean(ItemStack it) {
        if (it == null || it.getType().isAir()) return false;
        if (it.getType() == Material.ENCHANTED_BOOK) return true;
        if (it.getEnchantments().isEmpty()) return false;
        ItemMeta m = it.getItemMeta();
        if (m == null || !m.getPersistentDataContainer().getKeys().isEmpty()) return false; // 플러그인 아이템
        for (var e : it.getEnchantments().keySet()) it.removeEnchantment(e);
        return false;
    }

    private void cleanList(List<ItemStack> list) {
        Iterator<ItemStack> i = list.iterator();
        while (i.hasNext()) if (clean(i.next())) i.remove();
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onLoot(LootGenerateEvent e) {
        if (strip()) cleanList(e.getLoot());
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onDeath(EntityDeathEvent e) {
        if (!strip() || e.getEntity() instanceof Player) return;
        cleanList(e.getDrops());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBarter(PiglinBarterEvent e) {
        if (strip()) cleanList(e.getOutcome());
    }

    /** 그 밖에 어디서 나왔든 (낚시 · 던져진 아이템 등) 주울 때 */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent e) {
        if (!strip()) return;
        ItemStack it = e.getItem().getItemStack();
        if (clean(it)) {
            e.setCancelled(true);
            e.getItem().remove();
            return;
        }
        e.getItem().setItemStack(it);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onTrade(InventoryOpenEvent e) {
        if (!plugin.getConfig().getBoolean("enchant.block-villager-trade", true)) return;
        if (!(e.getInventory() instanceof MerchantInventory mi)) return;
        if (!(mi.getMerchant() instanceof AbstractVillager v)) return; // 플러그인 상점은 그대로
        if (Mythic.available() && Mythic.type((Entity) v) != null) return; // 미식몹 NPC 는 그대로
        if (e.getPlayer().hasPermission("chplay.admin.bypass") && e.getPlayer().isSneaking()) return;
        e.setCancelled(true);
        e.getPlayer().sendActionBar(Text.c("&c주민 거래는 막혀 있어요."));
    }
}
