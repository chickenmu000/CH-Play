package com.ch.play;

import io.lumine.mythic.bukkit.BukkitAdapter;
import io.lumine.mythic.bukkit.MythicBukkit;
import io.lumine.mythic.core.mobs.ActiveMob;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Entity;

/** MythicMobs 연결 (없으면 null) */
public final class Mythic {

    private Mythic() {}

    public static boolean available() {
        return Bukkit.getPluginManager().isPluginEnabled("MythicMobs");
    }

    public static String type(Entity e) {
        if (!available() || e == null) return null;
        try {
            return M.type(e);
        } catch (Throwable t) {
            return null;
        }
    }

    /** MythicMobs 몹 레벨 바꾸기 */
    public static void setLevel(Entity e, int level) {
        if (!available() || e == null) return;
        try {
            MythicBukkit.inst().getMobManager().getActiveMob(e.getUniqueId()).ifPresent(am -> am.setLevel(level));
        } catch (Throwable ignored) {
        }
    }

    /** MythicMobs 몹 레벨 (없으면 1) */
    public static int level(Entity e) {
        if (!available() || e == null) return 1;
        try {
            return Math.max(1, (int) Math.floor(MythicBukkit.inst().getMobManager().getActiveMob(e.getUniqueId()).map(ActiveMob::getLevel).orElse(1.0)));
        } catch (Throwable t) {
            return 1;
        }
    }

    public static Entity spawn(String type, Location at) {
        return spawn(type, at, 1);
    }

    public static Entity spawn(String type, Location at, double level) {
        if (!available()) return null;
        try {
            return M.spawn(type, at, level);
        } catch (Throwable t) {
            return null;
        }
    }

    public static boolean exists(String type) {
        if (!available()) return false;
        try {
            return MythicBukkit.inst().getMobManager().getMythicMob(type).isPresent();
        } catch (Throwable t) {
            return false;
        }
    }

    private static final class M {
        static String type(Entity e) {
            ActiveMob am = MythicBukkit.inst().getMobManager().getActiveMob(e.getUniqueId()).orElse(null);
            if (am == null) return null;
            // 몹 설정의 Type 과 실제 엔티티 종류가 다르면 진짜 몹이 아니에요
            // (모델 · 스킬이 만든 보조 엔티티가 같은 몹으로 잡히는 경우: 투명 좀벌레 등)
            try {
                String cfg = am.getType().getConfig().getString("Type");
                if (cfg != null && !cfg.isBlank()) {
                    org.bukkit.entity.EntityType want = null;
                    try {
                        want = org.bukkit.entity.EntityType.valueOf(cfg.trim().toUpperCase(java.util.Locale.ROOT).replace(' ', '_'));
                    } catch (IllegalArgumentException ignored) {
                    }
                    if (want != null && want != e.getType()) return null;
                }
            } catch (Throwable ignored) {
            }
            return am.getMobType();
        }

        static Entity spawn(String type, Location at, double level) {
            var mm = MythicBukkit.inst().getMobManager().getMythicMob(type).orElse(null);
            if (mm == null) return null;
            ActiveMob am = mm.spawn(BukkitAdapter.adapt(at), level);
            return am == null ? null : am.getEntity().getBukkitEntity();
        }
    }
}
