package com.ch.play.life;

import com.ch.play.CHPlay;
import com.destroystokyo.paper.event.server.ServerTickEndEvent;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * /tpsbar: 보스바에 TPS · MSPT · 핑 (Purpur 의 tpsbar 와 같은 모양)
 *  - 최근 5초(100틱) 기준 · 1초마다 갱신
 *  - 막대 길이 = MSPT ÷ 50 (꽉 차면 서버가 버거운 거예요)
 *  - 켜 둔 사람은 다시 접속해도 켜져 있어요
 */
public final class TpsBar implements TabExecutor, Listener {

    private static final int WINDOW = 100;

    private final CHPlay plugin;
    private final File file;
    private final Set<UUID> on = new HashSet<>();
    private final Map<UUID, BossBar> bars = new HashMap<>();
    /** 최근 틱 끝난 시각 (나노초) · 틱 걸린 시간 (ms) */
    private final long[] ends = new long[WINDOW];
    private final double[] durs = new double[WINDOW];
    private int idx, filled;
    private BukkitTask task;

    public TpsBar(CHPlay plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "tpsbar.yml");
    }

    public void load() {
        on.clear();
        for (String s : YamlConfiguration.loadConfiguration(file).getStringList("on")) {
            try {
                on.add(UUID.fromString(s));
            } catch (IllegalArgumentException ignored) {
            }
        }
    }

    private void save() {
        YamlConfiguration y = new YamlConfiguration();
        y.set("on", on.stream().map(UUID::toString).toList());
        try {
            y.save(file);
        } catch (IOException e) {
            plugin.getLogger().warning("tpsbar.yml 저장 실패: " + e.getMessage());
        }
    }

    public void start() {
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::update, 20L, 20L);
        for (Player p : Bukkit.getOnlinePlayers()) if (on.contains(p.getUniqueId())) show(p);
    }

    public void shutdown() {
        if (task != null) task.cancel();
        for (Map.Entry<UUID, BossBar> e : bars.entrySet()) {
            Player p = Bukkit.getPlayer(e.getKey());
            if (p != null) p.hideBossBar(e.getValue());
        }
        bars.clear();
    }

    // ------------------------------------------------------------------ 측정

    @EventHandler
    public void onTick(ServerTickEndEvent e) {
        ends[idx] = System.nanoTime();
        durs[idx] = e.getTickDuration();
        idx = (idx + 1) % WINDOW;
        if (filled < WINDOW) filled++;
    }

    /** 최근 5초 TPS */
    double tps() {
        if (filled < 2) return 20.0;
        int newest = (idx - 1 + WINDOW) % WINDOW;
        int oldest = filled < WINDOW ? 0 : idx;
        double sec = (ends[newest] - ends[oldest]) / 1e9;
        if (sec <= 0) return 20.0;
        return Math.min(20.0, (filled - 1) / sec);
    }

    /** 최근 5초 평균 MSPT */
    double mspt() {
        if (filled == 0) return 0;
        double s = 0;
        for (int i = 0; i < filled; i++) s += durs[i];
        return s / filled;
    }

    // ------------------------------------------------------------------ 표시

    static String tpsColor(double tps) {
        return tps >= 19 ? "<gradient:#55ff55:#00aa00>" : tps >= 15 ? "<gradient:#ffff55:#ffaa00>" : "<gradient:#ff5555:#aa0000>";
    }

    static String msptColor(double mspt) {
        return mspt < 40 ? "<gradient:#55ff55:#00aa00>" : mspt < 50 ? "<gradient:#ffff55:#ffaa00>" : "<gradient:#ff5555:#aa0000>";
    }

    static String pingColor(int ping) {
        return ping < 100 ? "<gradient:#55ff55:#00aa00>" : ping < 200 ? "<gradient:#ffff55:#ffaa00>" : "<gradient:#ff5555:#aa0000>";
    }

    /** 0 좋음 · 1 보통 · 2 나쁨 */
    static int health(double tps, double mspt, int ping) {
        if (tps >= 19 && mspt < 40 && ping < 100) return 0;
        if (tps >= 15 && mspt < 50 && ping < 200) return 1;
        return 2;
    }

    private void update() {
        if (bars.isEmpty()) return;
        double tps = tps(), mspt = mspt();
        for (Map.Entry<UUID, BossBar> e : bars.entrySet()) {
            Player p = Bukkit.getPlayer(e.getKey());
            if (p == null) continue;
            int ping = p.getPing();
            BossBar b = e.getValue();
            String title = "<gray>TPS<yellow>:</yellow> " + tpsColor(tps) + String.format("%.1f", tps) + "</gradient>"
                    + " MSPT<yellow>:</yellow> " + msptColor(mspt) + String.format("%.1f", mspt) + "</gradient>"
                    + " Ping<yellow>:</yellow> " + pingColor(ping) + ping + "</gradient>ms";
            b.name(MiniMessage.miniMessage().deserialize(title));
            b.progress((float) Math.max(0, Math.min(1, mspt / 50.0)));
            int h = health(tps, mspt, ping);
            b.color(h == 0 ? BossBar.Color.GREEN : h == 1 ? BossBar.Color.YELLOW : BossBar.Color.RED);
        }
    }

    private void show(Player p) {
        BossBar b = bars.computeIfAbsent(p.getUniqueId(),
                k -> BossBar.bossBar(Component.empty(), 0f, BossBar.Color.GREEN, BossBar.Overlay.NOTCHED_20));
        p.showBossBar(b);
        update();
    }

    private void hide(Player p) {
        BossBar b = bars.remove(p.getUniqueId());
        if (b != null) p.hideBossBar(b);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        if (on.contains(p.getUniqueId()) && p.hasPermission("chplay.tpsbar")) show(p);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        bars.remove(e.getPlayer().getUniqueId());
    }

    // ------------------------------------------------------------------ 명령어

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (!(s instanceof Player p)) {
            s.sendMessage(String.format("TPS %.1f · MSPT %.1f", tps(), mspt()));
            return true;
        }
        if (!p.hasPermission("chplay.tpsbar")) {
            plugin.msg(p, "&c권한이 없어요.");
            return true;
        }
        if (on.remove(p.getUniqueId())) {
            hide(p);
            plugin.msg(p, "&7TPS 바를 껐어요.");
        } else {
            on.add(p.getUniqueId());
            show(p);
            plugin.msg(p, "&aTPS 바를 켰어요. &7(다시 치면 꺼져요)");
        }
        save();
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        return List.of();
    }
}
