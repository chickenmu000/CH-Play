package com.ch.play.life;

import com.ch.play.CHPlay;
import com.ch.play.Text;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextReplacementConfig;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.*;

/**
 * 입장 · 퇴장 메시지, 사망 메시지 이름 → 별명
 *  - 별명 · 칭호는 CH-RPGcore 에서 가져와요 (없으면 마크닉)
 */
public class JoinService implements Listener {

    private final CHPlay plugin;
    private final HttpClient http = HttpClient.newHttpClient();

    public JoinService(CHPlay plugin) {
        this.plugin = plugin;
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
}
