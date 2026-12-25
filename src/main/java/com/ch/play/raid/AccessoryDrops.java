package com.ch.play.raid;

import com.ch.play.CHPlay;
import com.ch.play.IA;
import com.ch.play.Text;
import com.ch.rpgcore.equip.ItemType;
import com.ch.rpgcore.item.Grade;
import com.ch.rpgcore.item.RpgItems;
import com.ch.rpgcore.stat.Stat;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 레이드 장신구 드랍 (목걸이 · 반지).
 *  - 클리어하면 파티원마다 따로 확률 (레이드 관리에서 레이드별로 조절)
 *  - 떨어질 때 랜덤 옵션이 정해지고 바뀌지 않아요 · 장착하면 거래 불가
 *  - 레이드 순서(1~11)가 뒤일수록 기본 스탯 · 등급 · 옵션 범위가 올라가요
 *
 * 기본 스탯: 목걸이 = 공격력 · 마력 (같은 값), 반지 = 체력
 * 랜덤 옵션: 치명타확률 · 치명타피해 · 쿨타임감소 · 이동속도 · 회피 중 겹치지 않게
 */
final class AccessoryDrops {

    /** 레이드 id → {목걸이 그림, 반지 그림, 이름 앞부분} (ItemsAdder trinketsvol1/2) */
    private static final Map<String, String[]> LOOK = new HashMap<>();

    static {
        LOOK.put("warden", new String[]{"trinketsvol1:amulet_9", "trinketsvol2:8", "심층"});
        LOOK.put("wither", new String[]{"trinketsvol2:18", "trinketsvol2:12", "멸망"});
        LOOK.put("ender_dragon", new String[]{"trinketsvol2:14", "trinketsvol1:ring_10", "종말"});
        LOOK.put("skeleton", new String[]{"trinketsvol2:15", "trinketsvol1:ring_6", "망자"});
        LOOK.put("arachne", new String[]{"trinketsvol1:amulet_3", "trinketsvol1:ring_5", "독거미"});
        LOOK.put("ember_claw", new String[]{"trinketsvol1:amulet_4", "trinketsvol1:ring_3", "용암"});
        LOOK.put("rock_dragon", new String[]{"trinketsvol2:13", "trinketsvol1:ring_12", "대지"});
        LOOK.put("anubis", new String[]{"trinketsvol2:24", "trinketsvol2:9", "심판자"});
        LOOK.put("kragan", new String[]{"trinketsvol2:21", "trinketsvol1:ring_9", "피의 분노"});
        LOOK.put("furacas", new String[]{"trinketsvol1:amulet_7", "trinketsvol2:11", "심연"});
        LOOK.put("zeus", new String[]{"trinketsvol1:amulet_12", "trinketsvol1:ring_7", "천공"});
    }

    /** 등급 구간: [치명타확률 최소, 최대, 치명타피해 최소, 최대, 그 외 최소, 최대, 옵션 수 최소, 최대] */
    private record Band(Grade grade, double ccMin, double ccMax, double cdMin, double cdMax,
                        double etcMin, double etcMax, int optMin, int optMax) {}

    private static Band band(int t) {
        if (t <= 3) return new Band(Grade.RARE, 1.5, 3, 4, 8, 1, 2, 2, 2);
        if (t <= 7) return new Band(Grade.EPIC, 2.5, 5, 7, 13, 2, 3, 2, 3);
        if (t <= 10) return new Band(Grade.LEGENDARY, 4, 6.5, 11, 19, 3, 4.5, 3, 3);
        return new Band(Grade.MYTHIC, 5, 8, 15, 25, 4, 6, 3, 3);
    }

    private static final Stat[] POOL = {Stat.CRIT_CHANCE, Stat.CRIT_DAMAGE, Stat.COOLDOWN, Stat.SPEED, Stat.EVASION};

    private final CHPlay plugin;

    AccessoryDrops(CHPlay plugin) {
        this.plugin = plugin;
    }

    /** 입장 화면 보상 칸에 보여 줄 모양 (옵션 없음) */
    ItemStack look(RaidService.Def d, boolean necklace) {
        String[] look = LOOK.getOrDefault(d.id, new String[]{"trinketsvol1:amulet_5", "trinketsvol1:ring_1", d.stage});
        ItemStack it = IA.stack(necklace ? look[0] : look[1]);
        return it != null ? it : new ItemStack(necklace ? Material.AMETHYST_SHARD : Material.GOLD_NUGGET);
    }

    String name(RaidService.Def d, boolean necklace) {
        String[] look = LOOK.getOrDefault(d.id, new String[]{"", "", d.stage});
        return look[2] + "의 " + (necklace ? "목걸이" : "반지");
    }

    /** 클리어 보상: 목걸이 · 반지 각각 확률 */
    void roll(Player p, RaidService.Def d) {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        if (r.nextDouble() * 100 < d.neckChance) give(p, make(d, true));
        if (r.nextDouble() * 100 < d.ringChance) give(p, make(d, false));
    }

    private void give(Player p, ItemStack it) {
        if (it == null) return;
        p.getInventory().addItem(it).values().forEach(l -> p.getWorld().dropItemNaturally(p.getLocation(), l));
        p.sendMessage(Text.c("&6[레이드] &d장신구 획득! ").append(it.effectiveName()));
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.2f, 1.6f);
    }

    /** 장신구 하나 만들기 (랜덤 옵션 고정 · 장착하면 거래 불가) */
    ItemStack make(RaidService.Def d, boolean necklace) {
        int t = Math.max(1, Math.min(11, d.order));
        Band b = band(t);
        String[] look = LOOK.getOrDefault(d.id, new String[]{"trinketsvol1:amulet_5", "trinketsvol1:ring_1", d.stage});
        ItemStack it = IA.stack(necklace ? look[0] : look[1]);
        if (it == null) it = new ItemStack(necklace ? Material.AMETHYST_SHARD : Material.GOLD_NUGGET);
        it = it.clone();
        it.setAmount(1);

        RpgItems.setType(it, necklace ? ItemType.NECKLACE : ItemType.RING);
        RpgItems.setGrade(it, b.grade());
        if (necklace) {
            double v = 30 + 30 * (t - 1);
            RpgItems.setStat(it, Stat.ATTACK, v);
            RpgItems.setStat(it, Stat.MAGIC, v);
        } else {
            RpgItems.setStat(it, Stat.HEALTH, Math.round(120 + 78.0 * (t - 1)));
        }

        ThreadLocalRandom r = ThreadLocalRandom.current();
        List<Stat> pool = new ArrayList<>(Arrays.asList(POOL));
        Collections.shuffle(pool, r);
        int n = b.optMin() + (b.optMax() > b.optMin() ? r.nextInt(b.optMax() - b.optMin() + 1) : 0);
        double q = 0;
        for (int i = 0; i < n; i++) {
            Stat s = pool.get(i);
            double lo, hi;
            if (s == Stat.CRIT_CHANCE) { lo = b.ccMin(); hi = b.ccMax(); }
            else if (s == Stat.CRIT_DAMAGE) { lo = b.cdMin(); hi = b.cdMax(); }
            else { lo = b.etcMin(); hi = b.etcMax(); }
            double k = r.nextDouble();
            q += k;
            RpgItems.setStat(it, s, Math.round((lo + (hi - lo) * k) * 10) / 10.0);
        }
        int stars = 1 + (int) Math.round(q / Math.max(1, n) * 4);
        RpgItems.setBindOnEquip(it, true); // 장비창에 장착하면 거래 불가
        RpgItems.rename(it, look[2] + "의 " + (necklace ? "목걸이" : "반지"));
        RpgItems.setDescription(it, List.of(
                "&7" + d.stage + " 레이드에서 얻은 장신구",
                "&7옵션 품질 &e" + "★".repeat(stars) + "&8" + "☆".repeat(5 - stars),
                "&8옵션은 바뀌지 않아요"));
        RpgItems.refresh(it);
        return it;
    }
}
