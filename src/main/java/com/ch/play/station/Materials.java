package com.ch.play.station;

import com.ch.play.Text;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.List;

/** CH-Play 재료 아이템 (강철 · 단단한 판자). 모양은 리소스팩 chplay:steel · chplay:hard_plank */
public final class Materials {
    private Materials() {}

    public static final NamespacedKey KEY = new NamespacedKey("ch-play", "material");

    public static ItemStack steel(int n) {
        return make(Material.IRON_INGOT, "steel", "&f강철", List.of("&7단단하게 다듬은 쇠.", "&8재료"), n);
    }

    public static ItemStack hardPlank(int n) {
        return make(Material.OAK_PLANKS, "hard_plank", "&f단단한 판자", List.of("&7튼튼하게 다듬은 나무 판자.", "&8재료"), n);
    }

    public static ItemStack toughLeather(int n) {
        return make(Material.LEATHER, "tough_leather", "&f질긴 가죽", List.of("&7목장 펠에게서 얻은 튼튼한 가죽.", "&8재료"), n);
    }

    public static ItemStack fiber(int n) {
        return make(Material.STRING, "fiber", "&f섬유", List.of("&7목장 펠의 털을 모아 꼰 섬유.", "&8재료"), n);
    }

    public static ItemStack byId(String id, int n) {
        return switch (id) {
            case "tough_leather", "질긴가죽", "질긴_가죽" -> toughLeather(n);
            case "fiber", "섬유" -> fiber(n);
            case "steel", "강철" -> steel(n);
            case "hard_plank", "단단한판자", "단단한_판자" -> hardPlank(n);
            default -> null;
        };
    }

    private static ItemStack make(Material base, String id, String name, List<String> lore, int n) {
        ItemStack it = Text.item(base, name, lore);
        ItemMeta m = it.getItemMeta();
        m.setItemModel(new NamespacedKey("chplay", id));
        m.getPersistentDataContainer().set(KEY, PersistentDataType.STRING, id);
        it.setItemMeta(m);
        it.setAmount(Math.max(1, n));
        return it;
    }
}
