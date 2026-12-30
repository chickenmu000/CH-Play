package com.ch.play.land;

import com.ch.play.CHPlay;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;

/** 마을 채팅을 켠 사람의 채팅은 마을 사람에게만 가요 */
public final class VillageChatListener implements Listener {
    private final CHPlay plugin;

    public VillageChatListener(CHPlay plugin) {
        this.plugin = plugin;
        Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (plugin.villages() != null) plugin.villages().partTick();
        }, 20L * 60, 20L * 60);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onChat(AsyncChatEvent e) {
        Player p = e.getPlayer();
        if (plugin.villages() == null || !plugin.villages().chatMode(p.getUniqueId())) return;
        String msg = PlainTextComponentSerializer.plainText().serialize(e.message());
        e.setCancelled(true);
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (p.isOnline()) plugin.villages().villageChat(p, msg);
        });
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        if (plugin.villages() != null) plugin.villages().quitChat(e.getPlayer().getUniqueId());
        if (plugin.villageNet() != null) plugin.villageNet().close(e.getPlayer().getUniqueId());
    }
}
