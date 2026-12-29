package com.ch.play.life;

import com.ch.play.CHPlay;
import org.bukkit.Material;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.Objects;

/**
 * 모루 제한
 *  - 도구 · 무기 · 방어구끼리 합치기 금지 (내구도 있는 아이템, 마법이 부여된 책을 두 번째 칸에 못 넣어요)
 *  - 이름 바꾸기 금지
 *  - 재료로 고치기(철 주괴 등)는 그대로 돼요
 *  config: anvil.block-combine / anvil.block-rename (기본 true)
 */
public final class AnvilGuard implements Listener {
    private final CHPlay plugin;

    public AnvilGuard(CHPlay plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPrepare(PrepareAnvilEvent e) {
        ItemStack first = e.getInventory().getItem(0);
        ItemStack second = e.getInventory().getItem(1);
        ItemStack result = e.getResult();
        if (first == null || result == null) return;
        if (plugin.getConfig().getBoolean("anvil.block-combine", true) && second != null && !second.getType().isAir()
                && (second.getType().getMaxDurability() > 0 || second.getType() == Material.ENCHANTED_BOOK)) {
            e.setResult(null);
            return;
        }
        if (plugin.getConfig().getBoolean("anvil.block-rename", true)) {
            ItemMeta a = first.getItemMeta(), b = result.getItemMeta();
            Object na = a != null && a.hasDisplayName() ? a.displayName() : null;
            Object nb = b != null && b.hasDisplayName() ? b.displayName() : null;
            if (!Objects.equals(na, nb)) e.setResult(null);
        }
    }
}
