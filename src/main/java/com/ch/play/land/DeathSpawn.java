package com.ch.play.land;

import com.ch.play.CHPlay;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerRespawnEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 죽으면 (침대 · 리스폰 앵커가 있어도) 무조건 스폰 월드의 스폰에서 부활.
 * 레이드는 RaidService 가 더 늦게(HIGHEST) 다시 정해요.
 * 침대를 우클릭하면 안내 메시지.
 */
public final class DeathSpawn implements Listener {
    private final CHPlay plugin;
    private final Map<UUID, Long> told = new HashMap<>();

    public DeathSpawn(CHPlay plugin) {
        this.plugin = plugin;
    }

    private boolean on() {
        return plugin.getConfig().getBoolean("death-spawn.enabled", true);
    }

    private Location spawn() {
        World w = Bukkit.getWorld(plugin.getConfig().getString("death-spawn.world", "world"));
        if (w == null) w = Bukkit.getWorlds().get(0);
        return w.getSpawnLocation().add(0.5, 0, 0.5);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onRespawn(PlayerRespawnEvent e) {
        if (!on()) return;
        e.setRespawnLocation(spawn());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onBed(PlayerInteractEvent e) {
        if (!on() || e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getClickedBlock() == null) return;
        if (!Tag.BEDS.isTagged(e.getClickedBlock().getType())) return;
        long now = System.currentTimeMillis();
        Long last = told.get(e.getPlayer().getUniqueId());
        if (last != null && now - last < 5000) return;
        told.put(e.getPlayer().getUniqueId(), now);
        plugin.msg(e.getPlayer(), "&e침대에서 자도 부활 지점은 바뀌지 않아요. &7죽으면 무조건 스폰에서 부활해요.");
    }
}
