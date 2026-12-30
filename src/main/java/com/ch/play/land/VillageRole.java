package com.ch.play.land;

import org.bukkit.Material;

import java.util.EnumSet;

/** 마을 직책 (위에서부터 높은 순) */
public enum VillageRole {
    CHIEF("이장", "&6", Material.GOLDEN_HELMET),
    VICE("부이장", "&e", Material.IRON_HELMET),
    HONOR("명예마을원", "&d", Material.AMETHYST_SHARD),
    MEMBER("마을원", "&a", Material.OAK_SAPLING),
    PARTTIME("알바", "&b", Material.CLOCK),
    SERF("노비", "&7", Material.WOODEN_HOE);

    public final String korean;
    public final String color;
    public final Material icon;

    VillageRole(String korean, String color, Material icon) {
        this.korean = korean;
        this.color = color;
        this.icon = icon;
    }

    /** 높을수록 작은 숫자 */
    public int rank() {
        return ordinal();
    }

    public boolean above(VillageRole o) {
        return rank() < o.rank();
    }

    public static VillageRole parse(String s) {
        if (s == null) return null;
        String t = s.replace(" ", "");
        for (VillageRole r : values()) if (r.name().equalsIgnoreCase(t) || r.korean.equals(t)) return r;
        return null;
    }

    /** 기본 땅 권한 */
    public EnumSet<Perm> defaultPerms() {
        return switch (this) {
            case CHIEF, VICE, HONOR, MEMBER -> Perm.all();
            case PARTTIME -> EnumSet.of(Perm.DOOR, Perm.STATION, Perm.FOODBOX);
            case SERF -> EnumSet.of(Perm.DOOR);
        };
    }

    /** 기본 관리 권한 */
    public EnumSet<Duty> defaultDuties() {
        return switch (this) {
            case CHIEF -> EnumSet.allOf(Duty.class);
            case VICE -> EnumSet.of(Duty.INVITE, Duty.KICK, Duty.ROLES);
            case HONOR -> EnumSet.of(Duty.INVITE);
            default -> EnumSet.noneOf(Duty.class);
        };
    }

    /** 마을 관리 권한 */
    public enum Duty {
        INVITE("초대", "주민 초대하기", Material.WRITABLE_BOOK),
        KICK("추방", "나보다 낮은 직책 내보내기", Material.IRON_DOOR),
        ROLES("직책 주기", "나보다 낮은 직책으로 바꾸기", Material.NAME_TAG),
        SETTINGS("마을 설정", "스폰 · 공개 · 이름 · 방문자 권한", Material.COMPARATOR);

        public final String korean, desc;
        public final Material icon;

        Duty(String korean, String desc, Material icon) {
            this.korean = korean;
            this.desc = desc;
            this.icon = icon;
        }

        public static EnumSet<Duty> parse(java.util.List<String> list) {
            EnumSet<Duty> out = EnumSet.noneOf(Duty.class);
            for (String s : list) {
                try {
                    out.add(Duty.valueOf(s));
                } catch (IllegalArgumentException ignored) {
                }
            }
            return out;
        }
    }
}
