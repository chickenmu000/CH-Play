package com.ch.play.tech;

import com.ch.play.CHPlay;
import com.ch.play.Text;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerLevelChangeEvent;
import org.bukkit.event.player.PlayerQuitEvent;

/** 레벨이 오르면 기술 포인트 (가장 높았던 레벨 기준) */
public final class TechListener implements Listener {

    private final CHPlay plugin;

    public TechListener(CHPlay plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void onLevel(PlayerLevelChangeEvent e) {
        give(e.getPlayer(), e.getNewLevel());
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline()) give(p, p.getLevel());
        }, 40);
    }

    private void give(Player p, int level) {
        int gain = plugin.tech().reward(p, level);
        if (gain <= 0) return;
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.5f, 1.5f);
        p.sendMessage(Text.c("&b[기술] &f기술 포인트 &b+" + gain + " &7(지금 " + plugin.tech().data(p).points + ") &8- /기술"));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        plugin.tech().unload(e.getPlayer().getUniqueId());
    }
}
