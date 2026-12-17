package com.ch.play.enchant;

import java.util.HashMap;
import java.util.Map;

/** 바닐라 인챈트 한국어 설명 */
final class VanillaDesc {
    private VanillaDesc() {}

    static final Map<String, String> D = new HashMap<>();

    static {
        D.put("protection", "모든 피해를 줄여요");
        D.put("fire_protection", "불 · 용암 피해를 줄이고 불이 빨리 꺼져요");
        D.put("feather_falling", "낙하 피해를 줄여요");
        D.put("blast_protection", "폭발 피해와 밀려남을 줄여요");
        D.put("projectile_protection", "화살 같은 발사체 피해를 줄여요");
        D.put("respiration", "물속에서 숨을 더 오래 참아요");
        D.put("aqua_affinity", "물속에서 블록을 빨리 캐요");
        D.put("thorns", "때린 상대에게 피해를 돌려줘요");
        D.put("depth_strider", "물속에서 빨리 걸어요");
        D.put("frost_walker", "물 위를 얼려서 걸어요");
        D.put("soul_speed", "영혼 모래 · 흙 위에서 빨라져요");
        D.put("swift_sneak", "웅크린 채 빨리 걸어요");
        D.put("sharpness", "모든 몹에게 근접 피해 증가");
        D.put("smite", "언데드(좀비 · 스켈레톤 등)에게 피해 증가");
        D.put("bane_of_arthropods", "거미 · 벌레류에게 피해 증가, 느리게 해요");
        D.put("knockback", "때린 상대를 멀리 밀어내요");
        D.put("fire_aspect", "때린 상대에게 불을 붙여요");
        D.put("looting", "몹이 아이템을 더 많이 떨어뜨려요");
        D.put("sweeping_edge", "휩쓸기 공격 피해 증가");
        D.put("efficiency", "블록을 더 빨리 캐요");
        D.put("silk_touch", "블록을 그대로 얻어요");
        D.put("unbreaking", "내구도가 천천히 닳아요");
        D.put("fortune", "광석 · 작물을 더 많이 얻어요");
        D.put("power", "화살 피해 증가");
        D.put("punch", "화살이 상대를 밀어내요");
        D.put("flame", "화살에 불이 붙어요");
        D.put("infinity", "화살 하나로 계속 쏴요");
        D.put("luck_of_the_sea", "낚시로 보물이 잘 나와요");
        D.put("lure", "물고기가 빨리 물어요");
        D.put("loyalty", "던진 삼지창이 돌아와요");
        D.put("impaling", "물속 몹에게 삼지창 피해 증가");
        D.put("riptide", "물 · 비 속에서 삼지창으로 날아가요");
        D.put("channeling", "뇌우 때 삼지창으로 번개를 불러요");
        D.put("multishot", "화살 3발을 한 번에 쏴요");
        D.put("quick_charge", "쇠뇌를 빨리 장전해요");
        D.put("piercing", "화살이 몹을 뚫고 지나가요");
        D.put("mending", "경험치로 내구도를 고쳐요");
        D.put("density", "철퇴 낙하 공격 피해 증가");
        D.put("breach", "철퇴가 방어력을 무시해요");
        D.put("wind_burst", "철퇴로 때리면 높이 튀어올라요");
        D.put("lunge", "창으로 앞으로 돌진해요");
        D.put("binding_curse", "저주: 벗을 수 없어요");
        D.put("vanishing_curse", "저주: 죽으면 사라져요");
    }

    static String of(String key) {
        return D.getOrDefault(key, "마인크래프트 기본 인챈트");
    }
}
