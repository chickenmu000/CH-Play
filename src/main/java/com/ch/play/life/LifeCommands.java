package com.ch.play.life;

import com.ch.play.CHPlay;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;

/** /상인 · /상인관리 · /요리관리 */
public final class LifeCommands implements TabExecutor {

    private final CHPlay plugin;

    public LifeCommands(CHPlay plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String n = command.getName();
        if (n.equals("상인")) {
            if (sender instanceof Player p) plugin.merchant().go(p);
            return true;
        }
        if (!sender.hasPermission("chplay.admin")) {
            plugin.msg(sender, "&c권한이 없어요.");
            return true;
        }
        if (n.equals("상인관리")) {
            if (args.length == 0) {
                if (sender instanceof Player p) plugin.merchant().openAdmin(p);
                else plugin.msg(sender, plugin.merchant().status());
                return true;
            }
            switch (args[0]) {
                case "부르기" -> plugin.msg(sender, plugin.merchant().come(null) ? "&a상인을 불렀어요." : "&c부를 마을이 없어요.");
                case "보내기" -> plugin.merchant().leave(true);
                case "리로드" -> {
                    plugin.merchant().load();
                    plugin.msg(sender, "merchant.yml 을 다시 불러왔어요.");
                }
                default -> plugin.msg(sender, "&7/상인관리 [부르기|보내기|리로드] &8(그냥 /상인관리 = 관리 창)");
            }
            return true;
        }
        if (n.equals("요리관리")) {
            String sub = args.length == 0 ? "" : args[0];
            switch (sub) {
                case "리로드" -> {
                    plugin.cooking().load();
                    plugin.msg(sender, "cooking.yml 을 다시 불러왔어요. &7(요리 " + plugin.cooking().dishes().size() + "개)");
                }
                case "조리대" -> {
                    Player to = args.length >= 2 ? Bukkit.getPlayerExact(args[1]) : sender instanceof Player p ? p : null;
                    if (to == null) return true;
                    to.getInventory().addItem(plugin.cooking().item(1));
                    plugin.msg(sender, to.getName() + " 에게 조리대를 줬어요.");
                }
                case "지급" -> {
                    Player to = args.length >= 3 ? Bukkit.getPlayerExact(args[1]) : null;
                    CookingService.Dish d = args.length >= 3 ? plugin.cooking().dishes().get(args[2]) : null;
                    if (to == null || d == null) {
                        plugin.msg(sender, "&7/요리관리 지급 <닉> <요리ID> [개수] &8(ID: " + String.join(", ", plugin.cooking().dishes().keySet()) + ")");
                        return true;
                    }
                    int c = 1;
                    try { if (args.length >= 4) c = Integer.parseInt(args[3]); } catch (NumberFormatException ignored) { }
                    to.getInventory().addItem(plugin.cooking().dishItem(d, Math.max(1, Math.min(64, c))));
                    plugin.msg(sender, to.getName() + " 에게 " + d.name + " ×" + c);
                }
                default -> plugin.msg(sender, "&7/요리관리 [리로드|조리대 [닉]|지급 <닉> <요리ID> [개수]]");
            }
            return true;
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        String n = command.getName();
        if (n.equals("상인관리") && args.length == 1) out.addAll(List.of("부르기", "보내기", "리로드"));
        if (n.equals("요리관리")) {
            if (args.length == 1) out.addAll(List.of("리로드", "조리대", "지급"));
            else if (args.length == 2) Bukkit.getOnlinePlayers().forEach(p -> out.add(p.getName()));
            else if (args.length == 3 && args[0].equals("지급")) out.addAll(plugin.cooking().dishes().keySet());
        }
        String last = args.length == 0 ? "" : args[args.length - 1];
        out.removeIf(s -> !s.startsWith(last));
        return out;
    }
}
