package com.ch.play.station;

import com.ch.play.pal.WorkType;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;

/**
 * 작업장 종류 (station-types.yml)
 *   name     이름
 *   work     작업 (벌목 · 채광 · 채집 · 농사 · 낚시)
 *   tier     1 하급 · 2 중급 · 3 상급
 *   block    설치되는 나무 블록
 *   slots    펠 칸 수
 *   level    배치할 수 있는 펠의 작업 레벨 (이상)
 *   seconds  한 번 생산하는 데 걸리는 시간 (속도 ×1 기준)
 *   products 생산품 (아이템 · 개수 · 확률 %)
 */
public final class StationType {

    public static final class Product {
        public ItemStack item;
        public double chance;

        public Product(ItemStack item, double chance) {
            this.item = item;
            this.chance = chance;
        }
    }

    public final String id;
    public String name;
    public WorkType work = WorkType.LUMBER;
    public int tier = 1;
    public Material block = Material.OAK_PLANKS;
    public int slots = 1;
    public int level = 1;
    public int seconds = 60;
    public final List<Product> products = new ArrayList<>();
    /** 모양: MythicMobs 몹 이름 (ModelEngine 모델). 있으면 블록 대신 이 모델이 보이고, 자리엔 보이지 않는 방벽 */
    public String model = "";

    public boolean hasModel() {
        return model != null && !model.isEmpty();
    }

    /** 실제로 놓이는 블록 */
    public Material placed() {
        return hasModel() ? Material.BARRIER : block;
    }

    public StationType(String id) {
        this.id = id;
        this.name = "&f" + id;
    }

    public static String tierName(int tier) {
        return switch (tier) {
            case 2 -> "중급";
            case 3 -> "상급";
            default -> "하급";
        };
    }

    public static String tierColor(int tier) {
        return switch (tier) {
            case 2 -> "&b";
            case 3 -> "&d";
            default -> "&f";
        };
    }

    public int seconds() {
        return Math.max(1, seconds);
    }

    /** 아이콘: 블록, ItemsAdder 가구면 가구 모양 */
    public org.bukkit.inventory.ItemStack icon(String name, java.util.List<String> lore) {
        org.bukkit.inventory.ItemStack it = com.ch.play.Text.item(block, name, lore);
        if (com.ch.play.IA.isIa(model)) com.ch.play.IA.skin(it, com.ch.play.IA.id(model));
        return it;
    }
}
