package com.ch.play.tech;

import com.ch.play.CHPlay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;

/** 연구 데이터 정리 (포인트는 개척 레벨에서 받아요 - PioneerService) */
public final class TechListener implements Listener {

    private final CHPlay plugin;

    public TechListener(CHPlay plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        plugin.tech().unload(e.getPlayer().getUniqueId());
    }
}
