package com.ch.play.land;

import com.ch.play.CHPlay;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.GameMode;

/** 마을 월드: 섬 밖으로 떨어지면 마을 스폰으로 */
public final class VillageListener implements Listener {

    private final CHPlay plugin;

    public VillageListener(CHPlay plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        Location to = e.getTo();
        VillageService vs = plugin.villages();
        if (!vs.isVillageWorld(to.getWorld()) || to.getY() > vs.groundY() - 12) return;
        rescue(e.getPlayer(), to);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onVoid(EntityDamageEvent e) {
        if (e.getCause() != EntityDamageEvent.DamageCause.VOID || !(e.getEntity() instanceof Player p)) return;
        if (!plugin.villages().isVillageWorld(p.getWorld())) return;
        e.setCancelled(true);
        rescue(p, p.getLocation());
    }

    // ------------------------------------------------------------------ 게임 모드: 마을 = 서바이벌, 다른 월드 = 어드벤처

    /** 관리자가 크리에이티브 · 관전 모드면 그대로 둬요 */
    public void applyMode(Player p) {
        if (!plugin.getConfig().getBoolean("village.auto-gamemode", true)) return;
        GameMode now = p.getGameMode();
        if ((now == GameMode.CREATIVE || now == GameMode.SPECTATOR) && p.hasPermission("chplay.admin")) return;
        GameMode want = plugin.villages().isVillageWorld(p.getWorld()) ? GameMode.SURVIVAL : GameMode.ADVENTURE;
        if (now != want) p.setGameMode(want);
    }

    private void later(Player p) {
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (p.isOnline()) applyMode(p);
        });
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorld(PlayerChangedWorldEvent e) {
        later(e.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent e) {
        later(e.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRespawn(PlayerRespawnEvent e) {
        later(e.getPlayer());
    }

    private void rescue(Player p, Location at) {
        VillageService vs = plugin.villages();
        Plot v = plugin.plots().at(at);
        if (v == null || !v.village) v = vs.of(p.getUniqueId());
        Location s = v == null ? null : vs.spawn(v);
        if (s == null) s = plugin.getServer().getWorlds().get(0).getSpawnLocation();
        p.setFallDistance(0);
        p.teleport(s);
    }
}
