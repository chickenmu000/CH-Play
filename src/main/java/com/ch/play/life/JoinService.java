package com.ch.play.life;

import com.ch.play.CHPlay;
import com.ch.play.Text;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextReplacementConfig;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.lang.reflect.Method;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.*;

/**
 * 입장 · 퇴장 메시지, 사망 메시지 이름 → 별명, 튜토리얼 이동
 *  - 별명 · 칭호는 CH-RPGcore 에서 가져와요 (없으면 마크닉)
 */
public class JoinService implements Listener, CommandExecutor, TabCompleter {

    private final CHPlay plugin;
    private final HttpClient http = HttpClient.newHttpClient();
    private final File file;
    private final Set<UUID> cleared = new HashSet<>();

    public JoinService(CHPlay plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "tutorial.yml");
    }

    public void load() {
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        for (String s : y.getStringList("cleared")) try { cleared.add(UUID.fromString(s)); } catch (Exception ignored) {}
    }

    private void save() {
        YamlConfiguration y = new YamlConfiguration();
        List<String> l = new ArrayList<>();
        for (UUID u : cleared) l.add(u.toString());
        y.set("cleared", l);
        try { y.save(file); } catch (Exception ignored) {}
    }

    // ------------------------------------------------------------ 별명 · 칭호 (CH-RPGcore)

    private Object social() {
        Plugin rpg = Bukkit.getPluginManager().getPlugin("CH-RPGcore");
        if (rpg == null || !rpg.isEnabled()) return null;
        try { return rpg.getClass().getMethod("social").invoke(rpg); } catch (Throwable t) { return null; }
    }

    private String call(String method, UUID id) {
        Object s = social();
        if (s == null) return "";
        try {
            Method m = s.getClass().getMethod(method, UUID.class);
            Object r = m.invoke(s, id);
            return r == null ? "" : r.toString();
        } catch (Throwable t) { return ""; }
    }

    private String nick(UUID id) { return call("nick", id); }
    private String title(UUID id) { return call("titleOf", id); }

    // ------------------------------------------------------------ 입장 · 퇴장

    private String line(Player p, boolean join) {
        String nick = nick(p.getUniqueId());
        String who;
        if (nick.isEmpty()) who = "&f" + p.getName();
        else {
            String t = title(p.getUniqueId());
            who = (t.isEmpty() ? "" : "&f" + t + " ") + "&f" + nick;
        }
        return join ? "&a[입장] " + who + "&7님께서 서버에 입장&o!"
                : "&c[퇴장] " + who + "&7님께서 서버에서 퇴장&o!";
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        e.joinMessage(null);
        // 별명 · 칭호가 준비된 뒤 (5틱)
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!p.isOnline()) return;
            tutorial(p);
            if (plugin.getConfig().getBoolean("join.messages", true)) Bukkit.broadcast(Text.c(line(p, true)));
            embed(p, true);
        }, 5L);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        e.quitMessage(null);
        if (plugin.getConfig().getBoolean("join.messages", true)) Bukkit.broadcast(Text.c(line(p, false)));
        embed(p, false);
    }

    private void embed(Player p, boolean join) {
        String url = plugin.getConfig().getString("join.webhook", "");
        if (url == null || url.isBlank() || !url.startsWith("https://")) return;
        String nick = nick(p.getUniqueId());
        String who = nick.isEmpty() ? "**" + p.getName() + "**" : "**" + nick + "**(" + p.getName() + ")";
        String desc = (join ? "**[JOIN]**\n" : "**[QUIT]**\n") + who + "\n" + (join ? "입장하셨습니다." : "퇴장하셨습니다.");
        String body = "{\"embeds\":[{\"description\":\"" + json(desc) + "\",\"color\":" + (join ? 0x30eb78 : 0xf32d2d) + "}],\"allowed_mentions\":{\"parse\":[]}}";
        try {
            http.sendAsync(HttpRequest.newBuilder(URI.create(url)).header("Content-Type", "application/json")
                    .timeout(Duration.ofSeconds(10)).POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                    HttpResponse.BodyHandlers.discarding());
        } catch (Exception ignored) {}
    }

    private static String json(String s) {
        StringBuilder b = new StringBuilder();
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> b.append("\\\"");
                case '\\' -> b.append("\\\\");
                case '\n' -> b.append("\\n");
                default -> b.append(c < 0x20 ? ' ' : c);
            }
        }
        return b.toString();
    }

    // ------------------------------------------------------------ 사망 메시지

    @EventHandler(priority = EventPriority.HIGH)
    public void onDeath(PlayerDeathEvent e) {
        Component c = e.deathMessage();
        if (c == null) return;
        Player v = e.getEntity();
        c = replace(c, v.getName(), nick(v.getUniqueId()));
        Player k = v.getKiller();
        if (k != null && k != v) c = replace(c, k.getName(), nick(k.getUniqueId()));
        e.deathMessage(c);
    }

    private static Component replace(Component c, String name, String nick) {
        if (nick == null || nick.isEmpty()) return c;
        return c.replaceText(TextReplacementConfig.builder().matchLiteral(name).replacement(nick).build());
    }

    // ------------------------------------------------------------ 튜토리얼

    private void tutorial(Player p) {
        if (!plugin.getConfig().getBoolean("join.tutorial.enabled", true)) return;
        if (cleared.contains(p.getUniqueId()) || skriptCleared(p.getUniqueId())) return;
        World w = Bukkit.getWorld(plugin.getConfig().getString("join.tutorial.world", "tuto"));
        if (w == null) return;
        Location l = new Location(w,
                plugin.getConfig().getDouble("join.tutorial.x", 11.5),
                plugin.getConfig().getDouble("join.tutorial.y", 112),
                plugin.getConfig().getDouble("join.tutorial.z", -272.5),
                (float) plugin.getConfig().getDouble("join.tutorial.yaw", 180),
                (float) plugin.getConfig().getDouble("join.tutorial.pitch", 0));
        p.teleport(l);
    }

    /** 튜토리얼을 Skript 로 만든 경우: {튜토리얼클리어여부::uuid} 가 있으면 완료로 봐요 */
    private boolean skriptCleared(UUID id) {
        Plugin sk = Bukkit.getPluginManager().getPlugin("Skript");
        if (sk == null || !sk.isEnabled()) return false;
        try {
            Class<?> c = sk.getClass().getClassLoader().loadClass("ch.njol.skript.variables.Variables");
            Object v = c.getMethod("getVariable", String.class, org.bukkit.event.Event.class, boolean.class)
                    .invoke(null, "튜토리얼클리어여부::" + id, null, false);
            return v != null && !Boolean.FALSE.equals(v);
        } catch (Throwable t) { return false; }
    }

    public boolean cleared(UUID id) { return cleared.contains(id); }

    public void setCleared(UUID id, boolean on) {
        if (on ? cleared.add(id) : cleared.remove(id)) save();
    }

    /** /튜토리얼완료 <플레이어> [취소] — 콘솔 · NPC · 다른 스크립트에서 불러요 */
    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (a.length == 0) { plugin.msg(s, "&7/튜토리얼완료 <플레이어> [취소]"); return true; }
        UUID id;
        Player on = Bukkit.getPlayerExact(a[0]);
        if (on != null) id = on.getUniqueId();
        else {
            var off = Bukkit.getOfflinePlayerIfCached(a[0]);
            if (off == null) { plugin.msg(s, "&c그런 플레이어가 없어요."); return true; }
            id = off.getUniqueId();
        }
        boolean undo = a.length > 1 && a[1].equals("취소");
        setCleared(id, !undo);
        plugin.msg(s, "&a" + a[0] + " 님 튜토리얼 " + (undo ? "완료를 취소했어요." : "완료 처리했어요."));
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String alias, String[] a) {
        if (a.length == 1) return null;
        if (a.length == 2) return List.of("취소");
        return List.of();
    }
}
