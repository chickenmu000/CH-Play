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

    public static Entity spawn(String type, Location at) {
        if (!available()) return null;
        try {
            return M.spawn(type, at);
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
            return MythicBukkit.inst().getMobManager().getActiveMob(e.getUniqueId()).map(ActiveMob::getMobType).orElse(null);
        }

        static Entity spawn(String type, Location at) {
            var mm = MythicBukkit.inst().getMobManager().getMythicMob(type).orElse(null);
            if (mm == null) return null;
            ActiveMob am = mm.spawn(BukkitAdapter.adapt(at), 1);
            return am == null ? null : am.getEntity().getBukkitEntity();
        }
    }
}
