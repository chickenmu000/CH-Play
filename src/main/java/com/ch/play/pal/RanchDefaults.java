package com.ch.play.pal;

import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;

/** pals.yml 에 ranch 가 없는 펠의 기본 목장 생산품 (ID 로 정해요) */
final class RanchDefaults {
    private RanchDefaults() {}

    private static void d(PalType t, Material m, int min, int max, double chance) {
        t.ranch.add(new PalType.RanchDrop(new ItemStack(m, min), max, chance));
    }

    static void apply(PalType t) {
        switch (t.id) {
            case "squirrel" -> { d(t, Material.SWEET_BERRIES, 2, 4, 80); d(t, Material.OAK_SAPLING, 1, 1, 10); }
            case "hedgehog" -> { d(t, Material.APPLE, 1, 2, 60); d(t, Material.BROWN_MUSHROOM, 1, 2, 40); }
            case "cat" -> { d(t, Material.STRING, 1, 3, 80); d(t, Material.FEATHER, 1, 1, 20); }
            case "dog" -> { d(t, Material.BONE, 1, 2, 80); d(t, Material.LEATHER, 1, 1, 20); }
            case "penguin" -> { d(t, Material.COD, 1, 2, 70); d(t, Material.SNOWBALL, 2, 4, 50); }
            case "red_panda" -> d(t, Material.BAMBOO, 2, 5, 90);
            case "koala" -> { d(t, Material.OAK_LEAVES, 2, 4, 70); d(t, Material.HONEY_BOTTLE, 1, 1, 10); }
            case "monkey" -> { d(t, Material.COCOA_BEANS, 1, 3, 70); d(t, Material.MELON_SLICE, 1, 3, 30); }
            case "warthog" -> { d(t, Material.POTATO, 1, 3, 60); d(t, Material.BROWN_MUSHROOM, 1, 2, 30); }
            case "reindeer" -> { d(t, Material.LEATHER, 1, 2, 70); d(t, Material.SPRUCE_SAPLING, 1, 1, 15); }
            case "zebra" -> { d(t, Material.LEATHER, 1, 2, 70); d(t, Material.WHITE_WOOL, 1, 1, 30); }
            case "snapping_turtle" -> { d(t, Material.SEAGRASS, 1, 3, 70); d(t, Material.TURTLE_SCUTE, 1, 1, 8); }
            case "bison" -> { d(t, Material.LEATHER, 1, 3, 80); d(t, Material.WHEAT, 1, 2, 30); }
            case "hippo" -> d(t, Material.CLAY_BALL, 2, 4, 80);
            case "grizzly_bear" -> { d(t, Material.HONEY_BOTTLE, 1, 1, 60); d(t, Material.HONEYCOMB, 1, 2, 40); }
            case "turkey" -> { d(t, Material.EGG, 1, 2, 80); d(t, Material.FEATHER, 1, 3, 60); }
            case "rat" -> { d(t, Material.WHEAT_SEEDS, 2, 5, 80); d(t, Material.GOLD_NUGGET, 1, 1, 10); }
            case "duck" -> { d(t, Material.EGG, 1, 1, 70); d(t, Material.FEATHER, 1, 2, 70); }
            case "raven" -> { d(t, Material.FEATHER, 1, 2, 70); d(t, Material.IRON_NUGGET, 1, 2, 20); d(t, Material.GOLD_NUGGET, 1, 1, 5); }
            case "sloth" -> { d(t, Material.VINE, 1, 3, 70); d(t, Material.GLOW_BERRIES, 1, 2, 40); }
            case "orca" -> { d(t, Material.SALMON, 1, 2, 80); d(t, Material.PRISMARINE_SHARD, 1, 1, 10); }
            default -> { }
        }
    }
}
