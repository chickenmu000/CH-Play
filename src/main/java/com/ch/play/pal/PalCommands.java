package com.ch.play.pal;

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
 * /펠                         내 펠 상자
 * /펠관리                     펠 종류 · 스피어 GUI
 * /펠관리 스피어 <이름> [개수] [닉]
 * /펠관리 리로드
 */
public final class PalCommands implements TabExecutor {

    private final CHPlay plugin;

    public PalCommands(CHPlay plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (command.getName().equals("펠")) {
            if (sender instanceof Player p) {
                if (args.length > 0 && args[0].equals("창")) new PalGui(plugin, PalGui.Page.BOX, p, null).open(p);
                else plugin.palBox().open(p);
            }
            return true;
        }
        if (!sender.hasPermission("chplay.admin")) {
            plugin.msg(sender, "&c권한이 없어요.");
            return true;
        }
        if (args.length == 0) {
            if (sender instanceof Player p) new PalGui(plugin, PalGui.Page.TYPES, p, null).open(p);
            return true;
        }
        switch (args[0]) {
            case "스피어" -> {
                if (args.length < 2) {
                    plugin.msg(sender, "&7/펠관리 스피어 <이름> [개수] [닉]");
                    return true;
                }
                PalRegistry.Sphere s = plugin.pals().spheres().get(args[1].replace("_", ""));
                if (s == null) {
                    plugin.msg(sender, "&c그런 스피어가 없어요. (" + String.join(", ", plugin.pals().spheres().keySet()) + ")");
                    return true;
                }
                int amount = args.length >= 3 ? Integer.parseInt(args[2]) : 16;
                Player to = args.length >= 4 ? Bukkit.getPlayerExact(args[3]) : (sender instanceof Player p ? p : null);
                if (to == null) {
                    plugin.msg(sender, "&c플레이어를 찾지 못했어요.");
                    return true;
                }
                for (int left = amount; left > 0; ) {
                    ItemStack it = plugin.pals().sphereItem(s, left);
                    left -= it.getAmount();
                    to.getInventory().addItem(it).values().forEach(r -> to.getWorld().dropItemNaturally(to.getLocation(), r));
                }
                plugin.msg(sender, to.getName() + " 에게 " + s.id + " 스피어 " + amount + "개를 줬어요.");
            }
            case "리로드" -> {
                plugin.pals().load();
                plugin.msg(sender, "펠 · 스피어를 다시 불러왔어요.");
            }
            default -> plugin.msg(sender, "&7/펠관리 [스피어|리로드]");
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (!command.getName().equals("펠관리")) return out;
        if (args.length == 1) out.addAll(List.of("스피어", "리로드"));
        else if (args.length == 2 && args[0].equals("스피어")) out.addAll(plugin.pals().spheres().keySet());
        else if (args.length == 4) Bukkit.getOnlinePlayers().forEach(p -> out.add(p.getName()));
        String last = args.length == 0 ? "" : args[args.length - 1];
        out.removeIf(s -> !s.startsWith(last));
        return out;
    }
}
