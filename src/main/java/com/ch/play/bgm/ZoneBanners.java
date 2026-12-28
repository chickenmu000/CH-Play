package com.ch.play.bgm;

import com.ch.play.CHPlay;
import com.ch.play.Net;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;

import java.util.Map;

/** 월드에 들어가면 모드 화면 위쪽에 엠블럼 + 이름 (config zone-banner.names, 레이드 제외) */
public final class ZoneBanners implements Listener {
    private static final Map<String, String> DEF = Map.of(
            "town", "내 마을", "world", "스폰", "adventure", "모험월드(야생)",
            "world_nether", "지옥월드", "world_the_end", "엔더월드", "tuto", "훈련장");
    private final CHPlay plugin;

    public ZoneBanners(CHPlay plugin) {
        this.plugin = plugin;
    }

    private String nameOf(String world) {
        ConfigurationSection s = plugin.getConfig().getConfigurationSection("zone-banner.names");
        if (s != null && s.contains(world)) return s.getString(world, "");
        return DEF.getOrDefault(world, "");
    }

    private void show(Player p) {
        if (!p.isOnline() || !plugin.getConfig().getBoolean("zone-banner.enabled", true)) return;
        String w = p.getWorld().getName();
        if (plugin.getConfig().getStringList("zone-banner.exclude").contains(w) || w.equals("raid")) return;
        String n = nameOf(w);
        if (n == null || n.isBlank()) return;
        Net.send(p, "zone|" + w + "|" + n.replace("|", "/"));
    }

    @EventHandler
    public void onWorld(PlayerChangedWorldEvent e) {
        Bukkit.getScheduler().runTaskLater(plugin, () -> show(e.getPlayer()), 15L);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Bukkit.getScheduler().runTaskLater(plugin, () -> show(e.getPlayer()), 80L);
    }
}
