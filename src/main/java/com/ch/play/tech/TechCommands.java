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
        if (command.getName().equals("기술") || command.getName().equals("연구소")) {
            if (sender instanceof Player p) {
                if (args.length > 0 && args[0].equals("창")) new TechGui(plugin, p, false, 0).open(p);
                else plugin.research().open(p);
            }
            return true;
        }
        if (command.getName().equals("개척")) {
            if (sender instanceof Player p) {
                TechRegistry.Data d = plugin.tech().data(p);
                boolean max = d.level >= plugin.pioneer().maxLevel();
                plugin.msg(p, "&b개척 레벨 &f" + d.level + (max ? " &6(MAX)" : " &7(" + d.exp + "/" + plugin.pioneer().need(d.level) + ")")
                        + " &8· &e연구 포인트 " + d.points);
            }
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
                plugin.pioneer().sendHud(to);
                plugin.msg(sender, to.getName() + " 연구 포인트: " + d.points);
            }
            case "초기화" -> {
                Player to = args.length >= 2 ? Bukkit.getPlayerExact(args[1]) : null;
                if (to == null) {
                    plugin.msg(sender, "&7/기술관리 초기화 <닉> &8(접속 중인 사람)");
                    return true;
                }
                TechRegistry.Data d = plugin.tech().data(to);
                d.unlocked.clear();
                d.points = (d.level - 1) * plugin.tech().pointsPerLevel;
                plugin.tech().save(to.getUniqueId());
                plugin.pioneer().sendHud(to);
                plugin.msg(sender, to.getName() + " 연구를 초기화했어요. 포인트 " + d.points + " (개척 레벨 " + d.level + " 기준)");
            }
            case "레벨" -> {
                Player to = args.length >= 3 ? Bukkit.getPlayerExact(args[1]) : null;
                if (to == null) {
                    plugin.msg(sender, "&7/기술관리 레벨 <닉> <레벨> &8(접속 중, 포인트는 안 바뀌어요)");
                    return true;
                }
                TechRegistry.Data d = plugin.tech().data(to);
                d.level = Math.max(1, Math.min(plugin.pioneer().maxLevel(), Integer.parseInt(args[2])));
                d.exp = 0;
                plugin.tech().save(to.getUniqueId());
                plugin.pioneer().sendHud(to);
                plugin.msg(sender, to.getName() + " 개척 레벨: " + d.level);
            }
            case "경험치" -> {
                Player to = args.length >= 3 ? Bukkit.getPlayerExact(args[1]) : null;
                if (to == null) {
                    plugin.msg(sender, "&7/기술관리 경험치 <닉> <양> &8(접속 중)");
                    return true;
                }
                plugin.pioneer().addExp(to, Long.parseLong(args[2].replace("+", "")), "관리자");
                plugin.msg(sender, to.getName() + " 에게 개척 경험치 " + args[2]);
            }
            case "재료" -> {
                Player to = args.length >= 3 ? Bukkit.getPlayerExact(args[1]) : null;
                int n = 1;
                try { if (args.length >= 4) n = Integer.parseInt(args[3]); } catch (NumberFormatException ignored) { }
                org.bukkit.inventory.ItemStack it = args.length >= 3 ? com.ch.play.station.Materials.byId(args[2], Math.min(64, n)) : null;
                if (to == null || it == null) {
                    plugin.msg(sender, "&7/기술관리 재료 <닉> <강철|단단한판자|질긴가죽|섬유|숯덩어리|정제된돌|천|금속판|가공한보석|튼튼한밧줄|펠결정|마력주괴|고대목재|심연조각|심연정수|하급펠먹이|중급펠먹이|고급펠먹이|최고급펠먹이> [개수]");
                    return true;
                }
                to.getInventory().addItem(it).values().forEach(r -> to.getWorld().dropItemNaturally(to.getLocation(), r));
                plugin.msg(sender, to.getName() + " 에게 " + args[2] + " ×" + it.getAmount());
            }
            case "리로드" -> {
                plugin.recipes().load();
                plugin.tech().load();
                plugin.tech().postLoad();
                plugin.msg(sender, "기술 목록을 다시 불러왔어요.");
            }
            default -> plugin.msg(sender, "&7/기술관리 [포인트|레벨|경험치|초기화|재료|리로드]");
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (!command.getName().equals("기술관리")) return out;
        if (args.length == 1) out.addAll(List.of("포인트", "레벨", "경험치", "초기화", "재료", "리로드"));
        else if (args.length == 2) Bukkit.getOnlinePlayers().forEach(p -> out.add(p.getName()));
        else if (args.length == 3 && args[0].equals("재료")) out.addAll(List.of("강철", "단단한판자", "질긴가죽", "섬유", "숯덩어리", "정제된돌", "천", "금속판", "가공한보석", "튼튼한밧줄", "펠결정", "마력주괴", "고대목재", "심연조각", "심연정수", "하급펠먹이", "중급펠먹이", "고급펠먹이", "최고급펠먹이"));
        String last = args.length == 0 ? "" : args[args.length - 1];
        out.removeIf(s -> !s.startsWith(last));
        return out;
    }
}
