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

    /** 황금 밀: 농장에서 나와요. 펠은 이것만 먹어요 */
    public static ItemStack goldenWheat(int n) {
        return make(Material.WHEAT, "golden_wheat", "&6황금 밀", List.of(
                "&7금빛으로 반짝이는 특별한 밀.",
                "&7음식통에 넣으면 펠들이 먹어요.",
                "&8펠 먹이 · 농장"), n);
    }

    /** 펠먹이 등급 1 하급 · 2 중급 · 3 고급 · 4 최고급 */
    public static final String[] FEED_ID = {"", "pal_feed_low", "pal_feed_mid", "pal_feed_high", "pal_feed_best"};
    public static final String[] FEED_NAME = {"", "하급", "중급", "고급", "최고급"};
    public static final String[] FEED_COLOR = {"", "&f", "&a", "&d", "&6"};
    public static final double[] FEED_HUNGER = {0, 35, 50, 70, 100};
    public static final double FEED_LOW = 35;

    public static ItemStack palFeed(int tier, int n) {
        tier = Math.max(1, Math.min(4, tier));
        return make(Material.WHEAT_SEEDS, FEED_ID[tier], FEED_COLOR[tier] + FEED_NAME[tier] + " 펠먹이", List.of(
                "&7펠들이 좋아하는 바삭한 사료.",
                "&7음식통에 넣으면 펠 배고픔 &a+" + (int) FEED_HUNGER[tier],
                "&7등급이 높은 펠은 좋은 먹이만 먹어요.",
                "&8펠 먹이 · " + tier + "등급"), n);
    }

    public static ItemStack palFeedLow(int n) {
        return palFeed(1, n);
    }

    /** 펠먹이 등급 (아니면 0) */
    public static int feedTier(ItemStack it) {
        String id = idOf(it);
        if (id == null) return 0;
        for (int i = 1; i < FEED_ID.length; i++) if (FEED_ID[i].equals(id)) return i;
        return 0;
    }

    /** 제작 재료가 맞는지 (CH 재료 · IA 아이템은 ID로, 그냥 아이템은 종류로) */
    public static boolean matches(ItemStack it, ItemStack ing) {
        if (it == null || ing == null || it.getType().isAir()) return false;
        if (it.isSimilar(ing)) return true;
        String a = idOf(ing);
        if (a != null) return a.equals(idOf(it));
        if (idOf(it) != null) return false;
        String ia = com.ch.play.IA.idOf(ing);
        if (ia != null) return ia.equals(com.ch.play.IA.idOf(it));
        if (com.ch.play.IA.idOf(it) != null) return false;
        if (it.getType() != ing.getType()) return false;
        // 레시피 재료가 그냥 아이템이면 이름 · 설명이 달라도 같은 종류면 OK
        return !ing.hasItemMeta() || !ing.getItemMeta().hasDisplayName();
    }

    /** CH 재료 ID (아니면 null) */
    public static String idOf(ItemStack it) {
        if (it == null || !it.hasItemMeta()) return null;
        return it.getItemMeta().getPersistentDataContainer().get(KEY, PersistentDataType.STRING);
    }

    public static ItemStack byId(String id, int n) {
        return switch (id) {
            case "pal_feed_low", "하급펠먹이", "펠먹이" -> palFeed(1, n);
            case "pal_feed_mid", "중급펠먹이" -> palFeed(2, n);
            case "pal_feed_high", "고급펠먹이" -> palFeed(3, n);
            case "pal_feed_best", "최고급펠먹이" -> palFeed(4, n);
            case "tough_leather", "질긴가죽", "질긴_가죽" -> toughLeather(n);
            case "fiber", "섬유" -> fiber(n);
            case "steel", "강철" -> steel(n);
            case "golden_wheat", "황금밀", "황금_밀" -> goldenWheat(n);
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
