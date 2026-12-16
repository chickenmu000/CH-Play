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
 *   grade      필요 스피어 등급 1~5 (0 = 작업 레벨로 자동: 가장 높은 작업 레벨 1~2 → 1, 3~4 → 2 ... 9~10 → 5)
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
    /** 목장 생산품 (비어 있으면 목장에 못 들어가요) */
    public final java.util.List<RanchDrop> ranch = new java.util.ArrayList<>();

    /** 목장 생산품: item(개수 = 최소) · 최대 · 확률% */
    public record RanchDrop(ItemStack item, int max, double chance, String ref) {
        public RanchDrop(ItemStack item, int max, double chance) {
            this(item, max, chance, null);
        }

        public int min() { return item.getAmount(); }
    }

    public static String refName(String ref) {
        return switch (ref) {
            case "tough_leather" -> "질긴 가죽";
            case "fiber" -> "섬유";
            case "sphere" -> "펠 스피어";
            default -> ref;
        };
    }

    public String ranchText() {
        java.util.StringJoiner j = new java.util.StringJoiner(", ");
        for (RanchDrop d : ranch) j.add(d.ref() != null ? refName(d.ref()) : com.ch.play.tech.TechRegistry.itemName(d.item()));
        return j.toString();
    }
    public int grade = 0;
    /** 희귀도 1~6 (일반 · 고급 · 희귀 · 레어 · 에픽 · 전설) */
    public int rarity = 1;
    /** 펠 설명 (펠 상자에 보여요) */
    public String description = "";
    /** 탑승 가능 */
    public boolean mount;
    /** 탑승할 때 소환할 몹 (비어 있으면 일할 때 몹) */
    public String mountMob = "";
    /** 좌석 높이 (몹 발밑에서 블록 단위) */
    public double seatHeight = 1.2;

    public String mountMob() {
        return mountMob == null || mountMob.isEmpty() ? workMob() : mountMob;
    }

    public static final String[] RARITY = {"", "일반", "고급", "희귀", "레어", "에픽", "전설"};
    public static final String[] RARITY_COLOR = {"&f", "&f", "&a", "&b", "&9", "&d", "&6"};

    public String rarityText() {
        int r = Math.max(1, Math.min(6, rarity));
        return RARITY_COLOR[r] + RARITY[r];
    }

    /** 잡으려면 필요한 스피어 등급 */
    public int requiredTier() {
        if (grade > 0) return Math.min(5, grade);
        int max = 0;
        for (int v : works.values()) max = Math.max(max, v);
        return Math.max(1, Math.min(5, (max + 1) / 2));
    }

    public PalType(String id) {
        this.id = id;
        this.name = "&f" + id;
    }

    /** 야생 몹 목록 (mob 에 쉼표로 여러 개: 색 변형 등) */
    public java.util.List<String> mobs() {
        java.util.List<String> out = new java.util.ArrayList<>();
        if (mob != null) for (String m : mob.split(",")) if (!m.isBlank()) out.add(m.trim());
        return out;
    }

    public String workMob() {
        if (workMob != null && !workMob.isEmpty()) return workMob;
        java.util.List<String> l = mobs();
        return l.isEmpty() ? "" : l.get(0);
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
