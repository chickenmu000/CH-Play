package com.ch.play.pal;

import com.ch.play.CHPlay;
import com.ch.play.Net;
import org.bukkit.Bukkit;
import org.bukkit.entity.Entity;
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

    /** 스피어 우클릭은 아무 일도 없어요 (던지기는 Q 로) */
    @EventHandler(priority = EventPriority.LOW)
    public void onInteract(PlayerInteractEvent e) {
        if (plugin.pals().sphereOf(e.getItem()) == null || !e.getAction().isRightClick()) return;
        e.setCancelled(true);
        if (e.getHand() == EquipmentSlot.HAND) {
            e.getPlayer().sendActionBar(com.ch.play.Text.c("&7펠을 보고 &fQ 꾹&7 → 확률, &fQ 한 번 더&7 → 던지기"));
        }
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
        if (text != null && text.startsWith("shop_")) {
            String t2 = text;
            org.bukkit.Bukkit.getScheduler().runTask(plugin, () -> {
                if (player.isOnline() && plugin.shop() != null) plugin.shop().onMessage(player, t2);
            });
            return;
        }
        if (text != null && text.startsWith("ts_")) {
            String t6 = text;
            org.bukkit.Bukkit.getScheduler().runTask(plugin, () -> {
                if (player.isOnline() && plugin.toolSkins() != null) plugin.toolSkins().onMessage(player, t6);
            });
            return;
        }
        if (text != null && text.startsWith("vg_")) {
            String t12 = text;
            org.bukkit.Bukkit.getScheduler().runTask(plugin, () -> {
                if (player.isOnline() && plugin.villageNet() != null) plugin.villageNet().onMessage(player, t12);
            });
            return;
        }
        if (text != null && text.startsWith("br_")) {
            String t11 = text;
            org.bukkit.Bukkit.getScheduler().runTask(plugin, () -> {
                if (player.isOnline() && plugin.breeding() != null) plugin.breeding().onMessage(player, t11);
            });
            return;
        }
        if (text != null && text.startsWith("idb_")) {
            String t9 = text;
            org.bukkit.Bukkit.getScheduler().runTask(plugin, () -> {
                if (player.isOnline() && plugin.itemDb() != null) plugin.itemDb().onMessage(player, t9);
            });
            return;
        }
        if (text != null && text.startsWith("fs_")) {
            String t7 = text;
            org.bukkit.Bukkit.getScheduler().runTask(plugin, () -> {
                if (player.isOnline() && plugin.furniture() != null) plugin.furniture().onMessage(player, t7);
            });
            return;
        }
        if (text != null && text.startsWith("mail_")) {
            String t8 = text;
            org.bukkit.Bukkit.getScheduler().runTask(plugin, () -> {
                if (player.isOnline() && plugin.mail() != null) plugin.mail().onMessage(player, t8);
            });
            return;
        }
        if (text != null && text.startsWith("cb_")) {
            String t9 = text;
            org.bukkit.Bukkit.getScheduler().runTask(plugin, () -> {
                if (player.isOnline() && plugin.cosBox() != null) plugin.cosBox().onMessage(player, t9);
            });
            return;
        }
        if (text != null && text.startsWith("raid_")) {
            String t5 = text;
            org.bukkit.Bukkit.getScheduler().runTask(plugin, () -> {
                if (player.isOnline() && plugin.raids() != null) plugin.raids().onMessage(player, t5);
            });
            return;
        }
        if (text != null && text.startsWith("bk_")) {
            String tb = text;
            org.bukkit.Bukkit.getScheduler().runTask(plugin, () -> {
                if (player.isOnline() && plugin.busking() != null) plugin.busking().onMessage(player, tb);
            });
            return;
        }
        if (text != null && text.startsWith("pm_")) {
            String t4 = text;
            org.bukkit.Bukkit.getScheduler().runTask(plugin, () -> {
                if (player.isOnline() && plugin.playerMenu() != null) plugin.playerMenu().onMessage(player, t4);
            });
            return;
        }
        if (text != null && text.startsWith("portal_")) {
            String t3 = text;
            org.bukkit.Bukkit.getScheduler().runTask(plugin, () -> {
                if (player.isOnline() && plugin.portal() != null) plugin.portal().act(player, t3);
            });
            return;
        }
        if (text != null && text.startsWith("ench_")) {
            String t2 = text;
            org.bukkit.Bukkit.getScheduler().runTask(plugin, () -> {
                if (player.isOnline() && plugin.enchants() != null) plugin.enchants().onMessage(player, t2);
            });
            return;
        }
        if (text != null && text.startsWith("st_")) {
            String t2 = text;
            org.bukkit.Bukkit.getScheduler().runTask(plugin, () -> plugin.stationNet().onMessage(player, t2));
            return;
        }
        if (text == null || !(text.startsWith("cap_") || text.startsWith("palbox_") || text.startsWith("res_"))) return;
        Runnable r = () -> {
            if (!player.isOnline()) return;
            if (text.startsWith("res_")) plugin.research().onMessage(player, text);
            else if (text.startsWith("palbox_")) plugin.palBox().onMessage(player, text);
            else plugin.capture().onMessage(player, text);
        };
        if (Bukkit.isPrimaryThread()) r.run();
        else Bukkit.getScheduler().runTask(plugin, r);
    }

    @EventHandler
    public void onJoinSpheres(org.bukkit.event.player.PlayerJoinEvent e) {
        plugin.pals().refresh(e.getPlayer());
    }
}
