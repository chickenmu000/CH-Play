package com.ch.play.land;

import org.bukkit.Material;

import java.util.EnumSet;

/** 마을(땅) 권한 */
public enum Perm {
    BUILD("건축", "블록 놓기 · 부수기 · 아이템 쓰기", Material.BRICKS),
    CONTAINER("상자", "상자 · 통 · 화로 등 열기", Material.CHEST),
    DOOR("문 · 버튼", "문 · 다락문 · 울타리 문 · 버튼 · 레버 · 발판", Material.OAK_DOOR),
    STATION("작업장 · 펠", "작업장 열기 · 펠 배치 · 생산품 받기", Material.CRAFTING_TABLE),
    FOODBOX("음식통", "음식통 열기", Material.BARREL);

    public final String korean;
    public final String desc;
    public final Material icon;

    Perm(String korean, String desc, Material icon) {
        this.korean = korean;
        this.desc = desc;
        this.icon = icon;
    }

    public static EnumSet<Perm> all() {
        return EnumSet.allOf(Perm.class);
    }

    public static EnumSet<Perm> parse(java.util.List<String> list) {
        EnumSet<Perm> out = EnumSet.noneOf(Perm.class);
        for (String s : list) {
            try {
                out.add(Perm.valueOf(s));
            } catch (IllegalArgumentException ignored) {
            }
        }
        return out;
    }
}
