package com.ch.play.raid;

import com.ch.play.CHPlay;
import com.ch.rpgcore.CHRPGCore;
import com.ch.rpgcore.equip.EquipSlot;
import com.ch.rpgcore.item.RpgItems;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

import java.util.List;

/**
 * 레이드 권장 장비 점수.
 * 장비 5개(무기 + 모자 · 상의 · 하의 · 신발) 점수 평균.
 * 점수 = 등급 순서 × 20 + 강화 단계 (도전자 0 · 숙련자 20 · 장인 40 · 초월자 60). 빈 칸은 0점.
 */
final class GearCheck {
    private static final EquipSlot[] SLOTS = {EquipSlot.WEAPON, EquipSlot.HAT, EquipSlot.TOP, EquipSlot.BOTTOM, EquipSlot.SHOES};
    private static final NamespacedKey TIER = NamespacedKey.fromString("ch-upgrade:tier");
    private final CHPlay plugin;

    GearCheck(CHPlay plugin) {
        this.plugin = plugin;
    }

    List<String> tiers() {
        List<String> l = plugin.getConfig().getStringList("raid.gear-tiers");
        return l.isEmpty() ? List.of("도전자", "숙련자", "장인", "초월자") : l;
    }

    /** 점수 하나 당 감소 % */
    double perPoint() {
        return plugin.getConfig().getDouble("raid.gear-penalty-per-point", 3);
    }

    double maxPenalty() {
        return plugin.getConfig().getDouble("raid.gear-penalty-max", 90);
    }

    double score(Player p) {
        List<String> tiers = tiers();
        double sum = 0;
        for (EquipSlot s : SLOTS) {
            ItemStack it = CHRPGCore.get().equipment().get(p.getUniqueId(), s);
            if (it == null || it.getType().isAir() || !it.hasItemMeta()) continue;
            String t = it.getItemMeta().getPersistentDataContainer().get(TIER, PersistentDataType.STRING);
            int idx = t == null ? -1 : tiers.indexOf(t);
            if (idx < 0) continue;
            sum += idx * 20 + RpgItems.getEnhance(it);
        }
        return sum / SLOTS.length;
    }

    /** 점수 → "숙련자 +10" */
    String text(double score) {
        List<String> tiers = tiers();
        int s = (int) Math.floor(score + 1e-6);
        int idx = Math.max(0, Math.min(s / 20, tiers.size() - 1));
        return tiers.get(idx) + " +" + Math.max(0, s - idx * 20);
    }

    /** 감소 % (0 ~ 최대) */
    double penalty(double mine, int rec) {
        if (rec <= 0) return 0;
        double gap = rec - mine;
        if (gap <= 1e-6) return 0;
        return Math.min(maxPenalty(), gap * perPoint());
    }

    /** "숙련자 10" / "숙련자 +10" / "30" → 점수 (못 읽으면 -1) */
    int parse(String text) {
        text = text.trim().replace("+", " ").replaceAll("\\s+", " ");
        try {
            return Math.max(0, Integer.parseInt(text));
        } catch (NumberFormatException ignored) {
        }
        String[] a = text.split(" ");
        int idx = tiers().indexOf(a[0]);
        if (idx < 0) return -1;
        int lv = 0;
        if (a.length > 1) {
            try {
                lv = Integer.parseInt(a[1]);
            } catch (NumberFormatException e) {
                return -1;
            }
        }
        return idx * 20 + Math.max(0, Math.min(20, lv));
    }
}
