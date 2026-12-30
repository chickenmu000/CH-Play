package com.ch.play.shop;

import com.ch.play.CHPlay;
import com.ch.play.station.Materials;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;

/** /상점 기본세팅 : 판매 전용 상점 4개 (자원 · 재료 · 희귀 · 요리) */
final class ShopPresets {
    private ShopPresets() {
    }

    /** [아이템, 판매가, 하루 제한(0 = 없음), 값 내려가기 시작 기준] */
    private static Object[] r(ItemStack it, long sell, int daily, int soft) {
        return new Object[]{it, sell, daily, soft};
    }

    private static Object[] v(Material m, long sell, int soft) {
        return r(new ItemStack(m), sell, 0, soft);
    }

    static int apply(CHPlay plugin, ShopService shop) {
        int total = 0;
        // ── 자원 (바닐라)
        List<Object[]> res = new ArrayList<>();
        for (String log : new String[]{"OAK_LOG", "SPRUCE_LOG", "BIRCH_LOG", "JUNGLE_LOG", "ACACIA_LOG", "DARK_OAK_LOG", "MANGROVE_LOG", "CHERRY_LOG", "PALE_OAK_LOG"}) {
            Material m = Material.matchMaterial(log);
            if (m != null) res.add(v(m, 4, 1024));
        }
        res.add(v(Material.COBBLESTONE, 1, 2048));
        res.add(v(Material.STONE, 1, 2048));
        res.add(v(Material.COBBLED_DEEPSLATE, 1, 2048));
        res.add(v(Material.COAL, 4, 1024));
        res.add(r(new ItemStack(Material.COPPER_INGOT), 8, 500, 512));
        res.add(v(Material.IRON_INGOT, 30, 512));
        res.add(v(Material.GOLD_INGOT, 45, 256));
        res.add(v(Material.REDSTONE, 3, 1024));
        res.add(v(Material.LAPIS_LAZULI, 6, 1024));
        res.add(r(new ItemStack(Material.DIAMOND), 120, 1000, 1000));
        res.add(r(new ItemStack(Material.EMERALD), 70, 1000, 1000));
        res.add(v(Material.WHEAT, 3, 1024));
        res.add(v(Material.POTATO, 3, 1024));
        res.add(v(Material.CARROT, 3, 1024));
        res.add(v(Material.BEETROOT, 3, 1024));
        res.add(v(Material.SUGAR_CANE, 2, 1024));
        res.add(v(Material.PUMPKIN, 6, 512));
        res.add(v(Material.MELON_SLICE, 1, 2048));
        res.add(v(Material.COOKED_BEEF, 8, 512));
        res.add(v(Material.COOKED_PORKCHOP, 8, 512));
        res.add(v(Material.COOKED_CHICKEN, 6, 512));
        res.add(v(Material.COOKED_MUTTON, 7, 512));
        res.add(v(Material.COOKED_COD, 6, 512));
        res.add(v(Material.LEATHER, 8, 512));
        res.add(v(Material.WHITE_WOOL, 4, 512));
        res.add(v(Material.STRING, 2, 1024));
        res.add(v(Material.BONE, 2, 1024));
        res.add(v(Material.GUNPOWDER, 5, 512));
        res.add(v(Material.ROTTEN_FLESH, 1, 2048));
        shop.putShop("자원", "&8자원 판매소", res);
        total += res.size();

        // ── 작업장 재료
        List<Object[]> mat = new ArrayList<>();
        mat.add(r(Materials.goldenWheat(1), 20, 0, 1024));
        mat.add(r(Materials.fiber(1), 15, 0, 1024));
        mat.add(r(Materials.charcoalLump(1), 15, 0, 1024));
        mat.add(r(Materials.refinedStone(1), 15, 0, 1024));
        mat.add(r(Materials.toughLeather(1), 25, 1000, 1000));
        mat.add(r(Materials.hardPlank(1), 25, 1000, 1000));
        mat.add(r(Materials.cloth(1), 25, 1000, 1000));
        mat.add(r(Materials.steel(1), 120, 1000, 1000));
        mat.add(r(Materials.metalPlate(1), 300, 1000, 1000));
        mat.add(r(Materials.sturdyRope(1), 300, 1000, 1000));
        mat.add(r(Materials.cutGem(1), 450, 1000, 1000));
        shop.putShop("재료", "&8재료 판매소", mat);
        total += mat.size();

        // ── 희귀 재료
        List<Object[]> rare = new ArrayList<>();
        rare.add(r(Materials.palCrystal(1), 400, 1000, 1000));
        rare.add(r(Materials.ancientWood(1), 300, 1000, 1000));
        rare.add(r(Materials.manaIngot(1), 1500, 1000, 1000));
        if (plugin.meteor() != null) rare.add(r(plugin.meteor().star(1), 80, 1000, 1000));
        shop.putShop("희귀", "&8희귀 재료 판매소", rare);
        total += rare.size();

        // ── 조리대 요리 (레벨이 높을수록 비싸게 · 30~150)
        List<Object[]> food = new ArrayList<>();
        if (plugin.cooking() != null) {
            var list = new ArrayList<>(plugin.cooking().dishes().values());
            list.sort((a, b) -> Integer.compare(a.level, b.level));
            for (var d : list) {
                long price = Math.min(150, Math.round((30 + d.level * 3.5) / 10.0) * 10);
                food.add(r(plugin.cooking().dishItem(d, 1), price, 1000, 1000));
            }
        }
        shop.putShop("요리", "&8요리 판매소", food);
        total += Math.min(food.size(), ShopService.SLOTS);
        return total;
    }
}
