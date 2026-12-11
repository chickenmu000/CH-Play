package com.ch.play.tech;

import com.ch.play.CHPlay;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;

/**
 * /기술                              기술 창
 * /기술관리                          기술 편집 (같은 창, 클릭 → 편집)
 * /기술관리 포인트 <닉> <+N|-N|N>
 * /기술관리 초기화 <닉>               해금 · 포인트 처음부터 (지금 레벨만큼 다시 받아요)
 * /기술관리 리로드
 */
public final class TechCommands implements TabExecutor {

    private final CHPlay plugin;

    public TechCommands(CHPlay plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (command.getName().equals("기술")) {
            if (sender instanceof Player p) new TechGui(plugin, p, false, 0).open(p);
            return true;
        }
        if (!sender.hasPermission("chplay.admin")) {
            plugin.msg(sender, "&c권한이 없어요.");
            return true;
        }
        if (args.length == 0) {
            if (sender instanceof Player p) new TechGui(plugin, p, true, 0).open(p);
            return true;
        }
        switch (args[0]) {
            case "포인트" -> {
                Player to = args.length >= 3 ? Bukkit.getPlayerExact(args[1]) : null;
                if (to == null) {
                    plugin.msg(sender, "&7/기술관리 포인트 <닉> <+N|-N|N> &8(접속 중인 사람)");
                    return true;
                }
                TechRegistry.Data d = plugin.tech().data(to);
                String v = args[2];
                int n = Integer.parseInt(v.replace("+", ""));
                d.points = Math.max(0, v.startsWith("+") || v.startsWith("-") ? d.points + n : n);
                plugin.tech().save(to.getUniqueId());
                plugin.msg(sender, to.getName() + " 기술 포인트: " + d.points);
            }
            case "초기화" -> {
                Player to = args.length >= 2 ? Bukkit.getPlayerExact(args[1]) : null;
                if (to == null) {
                    plugin.msg(sender, "&7/기술관리 초기화 <닉> &8(접속 중인 사람)");
                    return true;
                }
                TechRegistry.Data d = plugin.tech().data(to);
                d.unlocked.clear();
                d.points = 0;
                d.rewarded = -1;
                plugin.tech().reward(to, to.getLevel());
                plugin.msg(sender, to.getName() + " 기술을 초기화했어요. 포인트 " + d.points);
            }
            case "리로드" -> {
                plugin.tech().load();
                plugin.msg(sender, "기술 목록을 다시 불러왔어요.");
            }
            default -> plugin.msg(sender, "&7/기술관리 [포인트|초기화|리로드]");
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (!command.getName().equals("기술관리")) return out;
        if (args.length == 1) out.addAll(List.of("포인트", "초기화", "리로드"));
        else if (args.length == 2) Bukkit.getOnlinePlayers().forEach(p -> out.add(p.getName()));
        String last = args.length == 0 ? "" : args[args.length - 1];
        out.removeIf(s -> !s.startsWith(last));
        return out;
    }
}
