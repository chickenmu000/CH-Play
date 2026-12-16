package com.ch.randombox;

import org.bukkit.inventory.ItemStack;

import java.util.LinkedHashMap;
import java.util.Map;

/** 랜덤박스 한 개 */
final class Box {

    /** 중복 방지 모드 */
    enum Unique {
        OFF("끔"), PLAYER("개인"), SERVER("서버");
        final String label;
        Unique(String label) { this.label = label; }
        static Unique of(String s) {
            if (s == null) return OFF;
            for (Unique u : values()) if (u.label.equals(s) || u.name().equalsIgnoreCase(s)) return u;
            return switch (s) {
                case "켜기", "켬", "on" -> PLAYER;
                default -> OFF;
            };
        }
    }

    record Reward(ItemStack item, double chance) {}

    final String name;
    ItemStack item;
    int next = 1;
    String anim;
    Unique unique = Unique.OFF;
    final Map<Integer, Reward> rewards = new LinkedHashMap<>();

    Box(String name, String anim) {
        this.name = name;
        this.anim = anim;
    }
}
