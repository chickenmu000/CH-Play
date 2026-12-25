package com.ch.play.tech;

import com.ch.play.CHPlay;
import com.ch.play.Text;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;

import java.util.List;
import java.util.UUID;

/**
 * 단계형 영구 강화 연구 (ref: perk:<종류>:<단계>)
 * 연구하면 바로 적용돼요. 앞 단계를 먼저 연구해야 다음 단계를 연구할 수 있어요.
 */
public final class Perks {
    public enum Kind {
        SPEED("speed", "작업장 속도", Material.CLOCK, "내 작업장 생산 속도 +5%"),
        CONDITION("condition", "펠 컨디션", Material.GOLDEN_APPLE, "내 작업장 펠 배고픔 · 피로가 쌓이는 속도 -5%"),
        STORAGE("storage", "보관함 확장", Material.BARREL, "내 작업장 보관함 +1칸"),
        STATIONS("stations", "작업장 수 증가", Material.CRAFTING_TABLE, "내 마을 작업장 최대 수 +1"),
        CRYSTAL("crystal", "결정 감응", Material.AMETHYST_SHARD, "내 작업장 펠 결정 확률 +20%"),
        PALBOX("palbox", "펠 상자 확장", Material.CHEST, "펠 보관함 +2칸");

        public final String id, korean, effect;
        public final Material icon;

        Kind(String id, String korean, Material icon, String effect) {
            this.id = id;
            this.korean = korean;
            this.icon = icon;
            this.effect = effect;
        }

        public static Kind of(String id) {
            for (Kind k : values()) if (k.id.equals(id)) return k;
            return null;
        }
    }

    private static final String[] ROMAN = {"", "I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X"};

    private Perks() {
    }

    /** "perk:speed:3" → [kind, 3] (아니면 null) */
    public static Object[] parse(String ref) {
        if (ref == null || !ref.startsWith("perk:")) return null;
        String[] a = ref.split(":");
        if (a.length < 3) return null;
        Kind k = Kind.of(a[1]);
        if (k == null) return null;
        try {
            return new Object[]{k, Integer.parseInt(a[2])};
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public static String ref(Kind k, int tier) {
        return "perk:" + k.id + ":" + tier;
    }

    /** 이 플레이어가 연구한 가장 높은 단계 (0 = 없음) */
    public static int tier(CHPlay plugin, UUID player, Kind k) {
        if (plugin == null || player == null || plugin.tech() == null) return 0;
        TechRegistry reg = plugin.tech();
        TechRegistry.Data d = reg.data(player);
        int best = 0;
        String pre = "perk:" + k.id + ":";
        for (TechEntry e : reg.entries().values()) {
            if (!e.ref.startsWith(pre) || !d.unlocked.contains(e.id)) continue;
            try {
                best = Math.max(best, Integer.parseInt(e.ref.substring(pre.length())));
            } catch (NumberFormatException ignored) {
            }
        }
        return best;
    }

    public static ItemStack icon(Kind k, int tier) {
        ItemStack it = Text.item(k.icon, "&b" + k.korean + " " + (tier < ROMAN.length ? ROMAN[tier] : String.valueOf(tier)),
                List.of("&7" + k.effect + " (" + tier + "단계)", "&8연구하면 바로 적용돼요"));
        it.setAmount(Math.max(1, Math.min(64, tier)));
        return it;
    }

    public static String desc(Kind k, int tier) {
        return k.effect + " · " + tier + "단계 (앞 단계 먼저). 연구하면 바로 적용돼요";
    }
}
