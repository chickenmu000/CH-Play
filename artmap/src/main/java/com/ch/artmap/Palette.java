package com.ch.artmap;

import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.bukkit.map.MapPalette;

import java.util.EnumMap;
import java.util.Map;

/**
 * 지도 색. 지도 색 바이트 = 기본색 * 4 + 밝기 (밝기 3 → 0 → 1 → 2 순서로 밝아져요)
 *  - 염료 16색 + 블록 아이템은 그 블록의 지도 색
 */
@SuppressWarnings({"deprecation", "removal"})
public final class Palette {
    private Palette() {}

    /** 밝기: 어두운 것 → 밝은 것 */
    private static final int[] ORDER = {3, 0, 1, 2};

    private static final Map<Material, Integer> DYE = new EnumMap<>(Material.class);

    static {
        DYE.put(Material.WHITE_DYE, 8);
        DYE.put(Material.ORANGE_DYE, 15);
        DYE.put(Material.MAGENTA_DYE, 16);
        DYE.put(Material.LIGHT_BLUE_DYE, 17);
        DYE.put(Material.YELLOW_DYE, 18);
        DYE.put(Material.LIME_DYE, 19);
        DYE.put(Material.PINK_DYE, 20);
        DYE.put(Material.GRAY_DYE, 21);
        DYE.put(Material.LIGHT_GRAY_DYE, 22);
        DYE.put(Material.CYAN_DYE, 23);
        DYE.put(Material.PURPLE_DYE, 24);
        DYE.put(Material.BLUE_DYE, 25);
        DYE.put(Material.BROWN_DYE, 26);
        DYE.put(Material.GREEN_DYE, 27);
        DYE.put(Material.RED_DYE, 28);
        DYE.put(Material.BLACK_DYE, 29);
        // 염료 말고도 자주 쓰는 것
        DYE.put(Material.INK_SAC, 29);
        DYE.put(Material.BONE_MEAL, 8);
        DYE.put(Material.COCOA_BEANS, 26);
        DYE.put(Material.LAPIS_LAZULI, 32);
        DYE.put(Material.GOLD_INGOT, 30);
        DYE.put(Material.DIAMOND, 31);
        DYE.put(Material.EMERALD, 33);
        DYE.put(Material.REDSTONE, 4);
        DYE.put(Material.GLOW_INK_SAC, 61);
    }

    /** 캔버스 바탕 (흰색) */
    public static final byte BLANK = (byte) (8 * 4 + 2);

    /** 이 아이템으로 칠하는 색 바이트 (못 칠하면 -1) */
    public static int colorOf(ItemStack it) {
        if (it == null || it.getType().isAir()) return -1;
        Integer base = DYE.get(it.getType());
        if (base != null) return base * 4 + 2;
        Material m = it.getType();
        if (!m.isBlock()) return -1;
        try {
            org.bukkit.Color c = m.createBlockData().getMapColor();
            if (c == null || c.getAlpha() == 0) return -1;
            byte b = MapPalette.matchColor(new java.awt.Color(c.getRed(), c.getGreen(), c.getBlue()));
            int baseId = (b & 0xFF) / 4;
            if (baseId <= 0) return -1;
            return baseId * 4 + 2;
        } catch (Throwable t) {
            return -1;
        }
    }

    public static boolean isDye(ItemStack it) {
        return colorOf(it) >= 0;
    }

    /** 한 단계 밝게 (가장 밝으면 그대로) */
    public static byte lighter(byte b) {
        int base = (b & 0xFF) / 4, shade = (b & 0xFF) % 4;
        if (base == 0) return b;
        int i = indexOf(shade);
        return (byte) (base * 4 + ORDER[Math.min(3, i + 1)]);
    }

    /** 한 단계 어둡게 */
    public static byte darker(byte b) {
        int base = (b & 0xFF) / 4, shade = (b & 0xFF) % 4;
        if (base == 0) return b;
        int i = indexOf(shade);
        return (byte) (base * 4 + ORDER[Math.max(0, i - 1)]);
    }

    private static int indexOf(int shade) {
        for (int i = 0; i < ORDER.length; i++) if (ORDER[i] == shade) return i;
        return 3;
    }

    /** 채팅용 색 미리보기 (#RRGGBB) */
    public static String hex(byte b) {
        try {
            java.awt.Color c = MapPalette.getColor(b);
            return String.format("#%02X%02X%02X", c.getRed(), c.getGreen(), c.getBlue());
        } catch (Throwable t) {
            return "#FFFFFF";
        }
    }
}
