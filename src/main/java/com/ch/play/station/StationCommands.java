package com.ch.play.station;

import com.ch.play.CHPlay;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;

/**
 * /작업장관리                          작업장 종류 GUI
 * /작업장관리 지급 <ID> [개수] [닉]
 * /작업장관리 음식통 [개수] [닉]
 * /작업장관리 리로드
 */
public final class StationCommands implements TabExecutor {

    private final CHPlay plugin;

    public StationCommands(CHPlay plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("chplay.admin")) {
            plugin.msg(sender, "&c권한이 없어요.");
            return true;
        }
        if (args.length == 0) {
            if (sender instanceof Player p) new StationAdminGui(plugin, StationAdminGui.Page.LIST, null).open(p);
            return true;
        }
        switch (args[0]) {
            case "지급" -> {
                if (args.length < 2) {
                    plugin.msg(sender, "&7/작업장관리 지급 <ID> [개수] [닉]");
                    return true;
                }
                StationType t = plugin.stationTypes().type(args[1]);
                if (t == null) {
                    plugin.msg(sender, "&c그런 작업장이 없어요. (" + String.join(", ", plugin.stationTypes().types().keySet()) + ")");
                    return true;
                }
                int amount = args.length >= 3 ? Integer.parseInt(args[2]) : 1;
                Player to = args.length >= 4 ? Bukkit.getPlayerExact(args[3]) : (sender instanceof Player p ? p : null);
                if (to == null) {
                    plugin.msg(sender, "&c플레이어를 찾지 못했어요.");
                    return true;
                }
                for (int left = amount; left > 0; ) {
                    ItemStack it = plugin.stationTypes().item(t, left);
                    left -= it.getAmount();
                    to.getInventory().addItem(it).values().forEach(r -> to.getWorld().dropItemNaturally(to.getLocation(), r));
                }
                plugin.msg(sender, to.getName() + " 에게 " + t.id + " 작업장 " + amount + "개를 줬어요.");
            }
            case "음식통" -> {
                int amount = args.length >= 2 ? Integer.parseInt(args[1]) : 1;
                Player to = args.length >= 3 ? Bukkit.getPlayerExact(args[2]) : (sender instanceof Player p ? p : null);
                if (to == null) {
                    plugin.msg(sender, "&c플레이어를 찾지 못했어요.");
                    return true;
                }
                for (int left = amount; left > 0; ) {
                    ItemStack it = plugin.food().item(left);
                    left -= it.getAmount();
                    to.getInventory().addItem(it).values().forEach(r -> to.getWorld().dropItemNaturally(to.getLocation(), r));
                }
                plugin.msg(sender, to.getName() + " 에게 음식통 " + amount + "개를 줬어요.");
            }
            case "리로드" -> {
                plugin.stationTypes().load();
                plugin.recipes().load();
                plugin.food().save();
                plugin.food().load();
                plugin.msg(sender, "작업장 · 레시피 · 음식 설정을 다시 불러왔어요.");
            }
            default -> plugin.msg(sender, "&7/작업장관리 [지급|음식통|리로드]");
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) out.addAll(List.of("지급", "음식통", "리로드"));
        else if (args.length == 2 && args[0].equals("지급")) out.addAll(plugin.stationTypes().types().keySet());
        else if (args.length == 4) Bukkit.getOnlinePlayers().forEach(p -> out.add(p.getName()));
        String last = args.length == 0 ? "" : args[args.length - 1];
        out.removeIf(s -> !s.startsWith(last));
        return out;
    }
}
