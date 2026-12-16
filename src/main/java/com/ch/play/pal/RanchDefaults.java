package com.ch.play.pal;

import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;

/** 기본 목장 생산품: 질긴 가죽 · 섬유 · 펠 스피어 (펠 ID 로 정해요) */
final class RanchDefaults {
    private RanchDefaults() {}

    private static void d(PalType t, String ref, int min, int max, double chance) {
        t.ranch.add(new PalType.RanchDrop(new ItemStack(Material.LEATHER, min), max, chance, ref));
    }

    private static void fiber(PalType t, double ch) { d(t, "fiber", 1, 3, ch); }
    private static void leather(PalType t, double ch) { d(t, "tough_leather", 1, 2, ch); }
    private static void sphere(PalType t, double ch) { d(t, "sphere", 1, 1, ch); }

    static void apply(PalType t) {
        switch (t.id) {
            // 털 · 깃털 → 섬유
            case "squirrel", "cat", "red_panda", "koala", "sloth", "penguin", "duck", "turkey", "hedgehog" -> { fiber(t, 80); sphere(t, 3); }
            case "monkey" -> { fiber(t, 80); sphere(t, 6); }
            case "rat" -> { fiber(t, 70); sphere(t, 8); }
            case "raven" -> { fiber(t, 70); sphere(t, 10); }
            // 두꺼운 가죽 → 질긴 가죽
            case "warthog", "zebra", "bison", "hippo", "snapping_turtle", "orca" -> { leather(t, 70); sphere(t, 3); }
            // 둘 다
            case "dog", "reindeer", "grizzly_bear" -> { fiber(t, 50); leather(t, 50); sphere(t, 3); }
            default -> { }
        }
    }
}
