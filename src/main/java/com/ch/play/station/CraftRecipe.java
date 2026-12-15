package com.ch.play.station;

import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;

/** 제작대 레시피 (recipes.yml): 재료 → 결과, 시간, 필요한 제작대 등급 */
public final class CraftRecipe {
    public final String id;
    public ItemStack result;
    public final List<ItemStack> ingredients = new ArrayList<>();
    public int seconds = 20;
    public int tier = 1;
    /** 이 레시피를 열어 주는 연구 (기술 ref, 예: station:벌목_하급 · foodbox). 없으면 null */
    public String research;

    public CraftRecipe(String id, ItemStack result) {
        this.id = id;
        this.result = result;
    }

    public int seconds() {
        return Math.max(1, seconds);
    }
}
