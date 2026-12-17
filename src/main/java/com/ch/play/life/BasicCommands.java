package com.ch.play.life;

import com.ch.play.CHPlay;
import com.ch.play.Text;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import java.util.*;

/**
 * /스폰 (넴주, spawn): 스폰 월드로 (멀티버스 mvtp)
 * /귓속말 (귓, w) <이름 또는 별명> <메시지>
 */
public final class BasicCommands implements TabExecutor {

    private final CHPlay plugin;

    public BasicCommands(CHPlay plugin) {
        this.plugin = plugin;
    }

    private static String strip(String s) {
        return s == null ? "" : s.replaceAll("(?i)[&§]#[0-9a-f]{6}|[&§][0-9a-fk-orx]|<[^>]*>", "").trim();
    }

    private String nick(Player p) {
        try {
            org.bukkit.plugin.Plugin rpg = Bukkit.getPluginManager().getPlugin("CH-RPGcore");
            if (rpg == null) return "";
            Object soc = rpg.getClass().getMethod("social").invoke(rpg);
            Object n = soc.getClass().getMethod("nick", UUID.class).invoke(soc, p.getUniqueId());
            return n == null ? "" : strip(String.valueOf(n));
        } catch (Throwable t) {
            return "";
        }
    }

    private String label(Player p) {
        String n = nick(p);
        return n.isEmpty() ? p.getName() : n;
    }

    private Player find(String q) {
        Player p = Bukkit.getPlayerExact(q);
        if (p != null) return p;
        String ql = strip(q).toLowerCase(Locale.ROOT);
        for (Player o : Bukkit.getOnlinePlayers()) if (nick(o).toLowerCase(Locale.ROOT).equals(ql)) return o;
        List<Player> hit = new ArrayList<>();
        for (Player o : Bukkit.getOnlinePlayers())
            if (o.getName().toLowerCase(Locale.ROOT).startsWith(ql) || nick(o).toLowerCase(Locale.ROOT).startsWith(ql)) hit.add(o);
        return hit.size() == 1 ? hit.get(0) : null;
    }

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (cmd.getName().equals("스폰")) {
            if (!(s instanceof Player p)) return true;
            String world = plugin.getConfig().getString("spawn.world", "world");
            if (Bukkit.getPluginManager().getPlugin("Multiverse-Core") != null) {
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "mvtp " + p.getName() + " " + world);
            } else {
                World w = Bukkit.getWorld(world);
                if (w == null) {
                    plugin.msg(p, "&c스폰 월드(" + world + ")가 없어요.");
                    return true;
                }
                Location l = w.getSpawnLocation().add(0.5, 0, 0.5);
                p.teleportAsync(l);
            }
            p.playSound(p.getLocation(), Sound.ENTITY_ENDERMAN_TELEPORT, 0.2f, 1.2f);
            return true;
        }
        if (cmd.getName().equals("귓속말")) {
            if (a.length < 2) {
                plugin.msg(s, "&7/귓 <이름 또는 별명> <메시지>");
                return true;
            }
            Player to = find(a[0]);
            if (to == null || (s instanceof Player sp && !sp.canSee(to))) {
                plugin.msg(s, "&c'" + a[0] + "' 은(는) 접속 중이 아니에요.");
                return true;
            }
            if (to.equals(s)) {
                plugin.msg(s, "&7자기 자신에게는 보낼 수 없어요.");
                return true;
            }
            String text = String.join(" ", Arrays.copyOfRange(a, 1, a.length));
            String from = s instanceof Player sp ? label(sp) : "서버";
            s.sendMessage(Text.c("&d[귓속말] &7나 → &f" + label(to) + "&7: &f").append(net.kyori.adventure.text.Component.text(text)));
            to.sendMessage(Text.c("&d[귓속말] &f" + from + " &7→ 나: &f").append(net.kyori.adventure.text.Component.text(text))
                    .clickEvent(net.kyori.adventure.text.event.ClickEvent.suggestCommand("/귓 " + (s instanceof Player sp ? sp.getName() : "") + " "))
                    .hoverEvent(net.kyori.adventure.text.event.HoverEvent.showText(Text.c("&7클릭해서 답장"))));
            to.playSound(to.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.2f, 1.8f);
            return true;
        }
        return false;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        List<String> out = new ArrayList<>();
        if (cmd.getName().equals("귓속말") && a.length == 1) {
            String q = a[0].toLowerCase(Locale.ROOT);
            for (Player o : Bukkit.getOnlinePlayers()) {
                if (s instanceof Player sp && !sp.canSee(o)) continue;
                if (o.getName().toLowerCase(Locale.ROOT).startsWith(q)) out.add(o.getName());
                String n = nick(o);
                if (!n.isEmpty() && !n.contains(" ") && n.toLowerCase(Locale.ROOT).startsWith(q) && !n.equalsIgnoreCase(o.getName())) out.add(n);
            }
        }
        return out;
    }
}
