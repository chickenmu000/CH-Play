package com.ch.play.land;

import com.ch.play.CHPlay;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.server.ServerCommandEvent;
import org.bukkit.scheduler.BukkitTask;

import java.util.*;

/**
 * 채널 월드 (config.yml world-copies)
 *   원본 월드의 땅(범위 · 가격 · 바닥)을 복사 월드에 같은 자리로 만들어요. 주인은 월드마다 따로.
 *   copy-worldguard: true 면 원본 월드의 월드가드 구역도 복사 월드에 똑같이 맞춰요 (/rg 명령 뒤 자동).
 */
public final class WorldCopies implements Listener {

    private final CHPlay plugin;
    private final Map<String, List<String>> copies = new LinkedHashMap<>();
    private boolean worldguard = true;
    private BukkitTask pendingWg;

    public WorldCopies(CHPlay plugin) {
        this.plugin = plugin;
    }

    public void load() {
        copies.clear();
        ConfigurationSection s = plugin.getConfig().getConfigurationSection("world-copies");
        if (s != null) for (String src : s.getKeys(false)) {
            List<String> to = new ArrayList<>(s.getStringList(src));
            to.remove(src);
            if (!to.isEmpty()) copies.put(src, to);
        }
        worldguard = plugin.getConfig().getBoolean("copy-worldguard", true);
    }

    public Map<String, List<String>> all() { return copies; }

    /** 복사 월드면 원본 월드 이름, 아니면 null */
    public String sourceOf(String world) {
        for (Map.Entry<String, List<String>> e : copies.entrySet()) if (e.getValue().contains(world)) return e.getKey();
        return null;
    }

    public boolean isCopy(String world) {
        return sourceOf(world) != null;
    }

    private static String bounds(Plot p) {
        return p.minX + "," + p.minZ + "," + p.maxX + "," + p.maxZ;
    }

    /**
     * 원본 월드 땅 → 복사 월드. 없으면 만들고, 가격 · 바닥은 맞추고,
     * 원본에서 지워진 땅은 주인이 없을 때만 지워요. 바뀐 게 있으면 true
     */
    public boolean syncPlots() {
        if (copies.isEmpty()) return false;
        PlotManager pm = plugin.plots();
        boolean changed = false;
        for (Map.Entry<String, List<String>> e : copies.entrySet()) {
            Map<String, Plot> src = new LinkedHashMap<>();
            for (Plot p : pm.all()) if (p.world.equals(e.getKey())) src.put(bounds(p), p);
            for (String w : e.getValue()) {
                Map<String, Plot> dst = new HashMap<>();
                for (Plot p : new ArrayList<>(pm.all())) if (p.world.equals(w)) dst.put(bounds(p), p);
                for (Map.Entry<String, Plot> sp : src.entrySet()) {
                    Plot s = sp.getValue();
                    Plot d = dst.get(sp.getKey());
                    if (d == null) {
                        if (pm.overlaps(w, s.minX, s.minZ, s.maxX, s.maxZ)) continue;
                        d = pm.create(w, s.minX, s.minZ, s.maxX, s.maxZ, s.price);
                        d.floor = s.floor;
                        changed = true;
                    } else if (d.price != s.price || !Objects.equals(d.floor, s.floor)) {
                        d.price = s.price;
                        d.floor = s.floor;
                        changed = true;
                    }
                }
                for (Map.Entry<String, Plot> dp : dst.entrySet()) {
                    if (src.containsKey(dp.getKey())) continue;
                    if (dp.getValue().owned()) continue; // 누가 산 땅은 남겨요
                    pm.remove(dp.getValue());
                    changed = true;
                }
            }
        }
        return changed;
    }

    // ------------------------------------------------------------------ 월드가드

    public boolean worldguardOn() {
        return worldguard && !copies.isEmpty() && Bukkit.getPluginManager().isPluginEnabled("WorldGuard");
    }

    /** 지금 바로 복사. 복사한 구역 수 (-1 = 월드가드 없음 · 꺼짐) */
    public int syncWorldGuard() {
        if (!worldguardOn()) return -1;
        int total = 0;
        for (Map.Entry<String, List<String>> e : copies.entrySet()) {
            World from = Bukkit.getWorld(e.getKey());
            if (from == null) continue;
            for (String w : e.getValue()) {
                World to = Bukkit.getWorld(w);
                if (to == null) continue;
                try {
                    total += WgBridge.copy(from, to);
                } catch (Throwable t) {
                    plugin.getLogger().warning("월드가드 구역 복사 실패 (" + e.getKey() + " → " + w + "): " + t.getMessage());
                }
            }
        }
        return total;
    }

    /** 잠시 뒤 복사 (여러 명령을 한 번에) */
    public void scheduleWorldGuard() {
        if (!worldguardOn()) return;
        if (pendingWg != null) pendingWg.cancel();
        pendingWg = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            pendingWg = null;
            int n = syncWorldGuard();
            if (n >= 0) plugin.getLogger().info("월드가드 구역을 복사 월드에 맞췄어요 (" + n + "개)");
        }, 40L);
    }

    private static boolean wgCommand(String line) {
        String c = line.startsWith("/") ? line.substring(1) : line;
        c = c.trim().toLowerCase(Locale.ROOT);
        int sp = c.indexOf(' ');
        String label = sp < 0 ? c : c.substring(0, sp);
        if (label.startsWith("worldguard:")) label = label.substring(11);
        return label.equals("rg") || label.equals("region") || label.equals("regions") || label.equals("worldguard") || label.equals("wg");
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent e) {
        if (wgCommand(e.getMessage())) scheduleWorldGuard();
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onConsole(ServerCommandEvent e) {
        if (wgCommand(e.getCommand())) scheduleWorldGuard();
    }
}
