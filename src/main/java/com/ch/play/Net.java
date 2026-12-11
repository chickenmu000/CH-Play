package com.ch.play;

import com.ch.rpgcore.CHRPGCore;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

/** CH-RPGcore 클라 모드 통신 (없으면 조용히 빠져요) */
public final class Net {

    private Net() {}

    public static boolean available() {
        return Bukkit.getPluginManager().isPluginEnabled("CH-RPGcore");
    }

    public static boolean modded(Player p) {
        if (!available()) return false;
        try {
            return R.modded(p);
        } catch (Throwable t) {
            return false;
        }
    }

    public static void send(Player p, String msg) {
        if (!available()) return;
        try {
            R.send(p, msg);
        } catch (Throwable ignored) {
        }
    }

    public static String channel() {
        if (!available()) return null;
        try {
            return R.channel();
        } catch (Throwable t) {
            return null;
        }
    }

    /** VarInt 길이 + UTF-8 */
    public static String decode(byte[] bytes) {
        int pos = 0, len = 0, shift = 0;
        while (true) {
            if (pos >= bytes.length || shift > 28) return null;
            int b = bytes[pos++] & 0xFF;
            len |= (b & 0x7F) << shift;
            if ((b & 0x80) == 0) break;
            shift += 7;
        }
        if (len < 0 || len > 256 || pos + len > bytes.length) return null;
        return new String(bytes, pos, len, java.nio.charset.StandardCharsets.UTF_8);
    }

    private static final class R {
        static boolean modded(Player p) {
            CHRPGCore c = CHRPGCore.get();
            return c != null && c.clientChannel().isModded(p);
        }

        static void send(Player p, String msg) {
            CHRPGCore c = CHRPGCore.get();
            if (c != null) c.clientChannel().send(p, msg);
        }

        static String channel() {
            CHRPGCore c = CHRPGCore.get();
            return c == null ? null : c.channelName();
        }
    }
}
