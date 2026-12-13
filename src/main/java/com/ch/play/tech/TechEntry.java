package com.ch.play.tech;

import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;

/**
 * 기술 하나 (tech.yml)
 *   ref       무엇을 주는지: station:<작업장 ID> · foodbox · item (item 이면 아래 item 그대로)
 *   level     해금할 수 있는 마인크래프트 레벨
 *   points    해금에 드는 기술 포인트
 *   materials 해금한 뒤 만들 때 드는 재료
 *   gold      만들 때 드는 골드 (0 = 없음)
 */
public final class TechEntry {
    public final String id;
    public String ref = "item";
    public ItemStack item;
    public int level = 1;
    public int points = 1;
    public double gold = 0;
    /** 설명 (비어 있으면 종류에 맞게 자동) */
    public String desc = "";
    public final List<ItemStack> materials = new ArrayList<>();

    public TechEntry(String id) {
        this.id = id;
    }
}
