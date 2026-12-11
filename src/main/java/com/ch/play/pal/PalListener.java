package com.ch.play.pal;

import com.ch.play.CHPlay;
import com.ch.play.Net;
import org.bukkit.Bukkit;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.plugin.messaging.PluginMessageListener;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/** 스피어 던지기(우클릭) · 맞기 · 클라 메시지 · 관리자 몹 연결 */
public final class PalListener implements Listener, PluginMessageListener {

    private final CHPlay plugin;
    private record Link(Consumer<Entity> onPick, long until) {}
    private final Map<UUID, Link> linking = new HashMap<>();

    public PalListener(CHPlay plugin) {
        this.plugin = plugin;
    }

    /** 관리자: 30초 안에 우클릭한 몹 */
    public void startLink(Player p, Consumer<Entity> onPick) {
        linking.put(p.getUniqueId(), new Link(onPick, System.currentTimeMillis() + 30_000));
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onInteractEntity(PlayerInteractEntityEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        Link l = linking.remove(e.getPlayer().getUniqueId());
        if (l != null && System.currentTimeMillis() < l.until()) {
            e.setCancelled(true);
            l.onPick().accept(e.getRightClicked());
        }
    }

    /** 스피어를 들고 우클릭: 바라보는 펠에게 던지기 (모드 없어도 돼요) */
    @EventHandler(priority = EventPriority.LOW)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        if (plugin.pals().sphereOf(e.getItem()) == null) return;
        if (!e.getAction().isRightClick()) return;
        e.setCancelled(true);
        Player p = e.getPlayer();
        LivingEntity target = plugin.capture().lookingAt(p);
        if (target == null) {
            p.sendActionBar(com.ch.play.Text.c("&7잡을 펠을 바라보고 던지세요."));
            return;
        }
        plugin.capture().throwAt(p, target);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onHit(ProjectileHitEvent e) {
        if (plugin.capture().onHit(e.getEntity(), e.getHitEntity())) e.setCancelled(true);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        plugin.palStorage().unload(e.getPlayer().getUniqueId());
        plugin.capture().forget(e.getPlayer().getUniqueId());
        linking.remove(e.getPlayer().getUniqueId());
    }

    @Override
    public void onPluginMessageReceived(String channel, Player player, byte[] message) {
        String text = Net.decode(message);
        if (text == null || !text.startsWith("cap_")) return;
        Runnable r = () -> {
            if (player.isOnline()) plugin.capture().onMessage(player, text);
        };
        if (Bukkit.isPrimaryThread()) r.run();
        else Bukkit.getScheduler().runTask(plugin, r);
    }
}
