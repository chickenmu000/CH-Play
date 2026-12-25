package com.ch.play.raid;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/** CH-RPGcore 어빌리티 스톤 (스킬 강화 재료). RPGcore 가 없으면 아무것도 안 해요. */
public final class AbilityStones {
    private AbilityStones() {
    }

    public static ItemStack item(int n) {
        if (!Bukkit.getPluginManager().isPluginEnabled("CH-RPGcore")) return null;
        try {
            var js = com.ch.rpgcore.CHRPGCore.get().jobSkills();
            return js == null ? null : js.stone(n);
        } catch (Throwable t) {
            return null;
        }
    }

    public static boolean give(Player p, int n) {
        ItemStack it = item(n);
        if (it == null) return false;
        p.getInventory().addItem(it).values().forEach(l -> p.getWorld().dropItemNaturally(p.getLocation(), l));
        return true;
    }
}
