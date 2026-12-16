package com.ch.play.pal;

import org.bukkit.Material;

/** 펠이 하는 작업 */
public enum WorkType {
    LUMBER("벌목", Material.IRON_AXE),
    MINING("채광", Material.IRON_PICKAXE),
    GATHER("채집", Material.SWEET_BERRIES),
    FARM("농사", Material.WHEAT),
    FISH("낚시", Material.FISHING_ROD),
    CRAFT("제작", Material.CRAFTING_TABLE),
    RANCH("목장", Material.HAY_BLOCK);

    public final String korean;
    public final Material icon;

    WorkType(String korean, Material icon) {
        this.korean = korean;
        this.icon = icon;
    }

    public static WorkType parse(String s) {
        if (s == null) return null;
        for (WorkType w : values()) if (w.korean.equals(s) || w.name().equalsIgnoreCase(s)) return w;
        return null;
    }
}
