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
        p.showTitle(net.kyori.adventure.title.Title.title(
                Text.c("&e&l레벨 업!"),
                Text.c("&b기술포인트 " + gain + "포인트 획득!"),
                net.kyori.adventure.title.Title.Times.times(java.time.Duration.ofMillis(200), java.time.Duration.ofMillis(2000), java.time.Duration.ofMillis(500))));
        p.sendMessage(Text.c("&b기술포인트 " + gain + "포인트 획득! &7(지금 " + plugin.tech().data(p).points + "포인트) &8- /기술"));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        plugin.tech().unload(e.getPlayer().getUniqueId());
    }
}
