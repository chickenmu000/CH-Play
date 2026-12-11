package com.ch.play.pal;

import org.bukkit.inventory.ItemStack;

import java.util.EnumMap;
import java.util.Map;

/**
 * 펠 종류 (pals.yml)
 *   name       이름 (색코드 가능)
 *   mob        야생 펠 MythicMobs 몹 (잡을 수 있는 몹)
 *   workMob    거주구역에서 일할 때 소환할 몹 (비어 있으면 mob)
 *   works      작업 -> 레벨 1~10 (예: 꿀꿀이 = 농사 1)
 *   capture    기본 포획 확률 % (체력이 꽉 찼을 때, 기본 스피어)
 *   icon       펠 상자에 보일 아이템
 */
public final class PalType {

    public final String id;
    public String name;
    public String mob = "";
    public String workMob = "";
    public final Map<WorkType, Integer> works = new EnumMap<>(WorkType.class);
    public double capture = 20;
    public ItemStack icon;

    public PalType(String id) {
        this.id = id;
        this.name = "&f" + id;
    }

    public String workMob() {
        return workMob == null || workMob.isEmpty() ? mob : workMob;
    }

    public String worksText() {
        if (works.isEmpty()) return "작업 없음";
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<WorkType, Integer> e : works.entrySet()) {
            if (sb.length() > 0) sb.append(", ");
            sb.append(e.getKey().korean).append(' ').append(e.getValue());
        }
        return sb.toString();
    }
}
