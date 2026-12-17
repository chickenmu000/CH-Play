package com.ch.play.pal;

import com.ch.play.CHPlay;
import com.ch.play.Text;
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
 * /펠관리 너클 <ID> [개수] [닉] · 너클모양 <ID> · 스피어모양 <스피어>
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
            case "너클" -> {
                // /펠관리 너클 <ID> [개수] [닉]
                if (args.length < 2) {
                    plugin.msg(sender, "&7/펠관리 너클 <ID> [개수] [닉] &8(" + String.join(", ", plugin.knuckles().all().keySet()) + ")");
                    return true;
                }
                KnuckleService.Knuckle k = plugin.knuckles().all().get(args[1]);
                if (k == null) {
                    plugin.msg(sender, "&c그런 너클이 없어요. (" + String.join(", ", plugin.knuckles().all().keySet()) + ")");
                    return true;
                }
                int amount = args.length >= 3 ? Integer.parseInt(args[2]) : 1;
                Player to = args.length >= 4 ? Bukkit.getPlayerExact(args[3]) : (sender instanceof Player p ? p : null);
                if (to == null) {
                    plugin.msg(sender, "&c플레이어를 찾지 못했어요.");
                    return true;
                }
                for (int i = 0; i < amount; i++) {
                    to.getInventory().addItem(plugin.knuckles().item(k)).values().forEach(r -> to.getWorld().dropItemNaturally(to.getLocation(), r));
                }
                plugin.msg(sender, to.getName() + " 에게 " + k.id + " " + amount + "개를 줬어요.");
            }
            case "스피어모양", "스피어아이콘" -> {
                // /펠관리 스피어모양 <스피어> : 손에 든 아이템 생김새로 (이름 · 설명은 그대로)
                if (!(sender instanceof Player p) || args.length < 2) {
                    plugin.msg(sender, "&7/펠관리 스피어모양 <스피어> &8(손에 든 아이템 생김새로)");
                    return true;
                }
                PalRegistry.Sphere s = plugin.pals().spheres().get(args[1].replace("_", ""));
                ItemStack hand = p.getInventory().getItemInMainHand();
                if (s == null || hand.getType().isAir()) {
                    plugin.msg(sender, "&c스피어 이름을 확인하고, 아이콘으로 쓸 아이템을 손에 드세요. (" + String.join(", ", plugin.pals().spheres().keySet()) + ")");
                    return true;
                }
                plugin.pals().setSphereLook(s, hand);
                plugin.msg(sender, "&a" + s.id + " 아이콘을 바꿨어요. &7(가진 스피어도 바뀌어요)");
            }
            case "너클모양" -> {
                // /펠관리 너클모양 <ID> : 손에 든 아이템으로
                if (!(sender instanceof Player p) || args.length < 2) {
                    plugin.msg(sender, "&7/펠관리 너클모양 <ID> &8(손에 든 아이템)");
                    return true;
                }
                KnuckleService.Knuckle k = plugin.knuckles().all().get(args[1]);
                ItemStack hand = p.getInventory().getItemInMainHand();
                if (k == null || hand.getType().isAir()) {
                    plugin.msg(sender, "&c너클 ID 를 확인하고, 모양으로 쓸 아이템을 손에 드세요.");
                    return true;
                }
                ItemStack proto = hand.clone();
                proto.setAmount(1);
                k.item = proto;
                plugin.knuckles().save();
                plugin.msg(sender, "&a" + k.id + " 모양을 바꿨어요. &7(새로 받는 너클부터)");
            }
            case "목장" -> {
                PalType t = args.length >= 2 ? plugin.pals().type(args[1]) : null;
                if (t == null) {
                    plugin.msg(sender, "&7/펠관리 목장 <펠ID> [추가 <확률%> [최대개수]|비우기] &8(추가: 손에 든 아이템, 개수 = 최소)");
                    return true;
                }
                String sub = args.length >= 3 ? args[2] : "";
                if (sub.equals("추가")) {
                    if (!(sender instanceof org.bukkit.entity.Player p)) return true;
                    org.bukkit.inventory.ItemStack hand = p.getInventory().getItemInMainHand();
                    if (hand.getType().isAir()) {
                        plugin.msg(p, "&c생산품 아이템을 손에 들고 쓰세요.");
                        return true;
                    }
                    double ch = 100;
                    int max = hand.getAmount();
                    try {
                        if (args.length >= 4) ch = Double.parseDouble(args[3]);
                        if (args.length >= 5) max = Integer.parseInt(args[4]);
                    } catch (NumberFormatException ignored) { }
                    t.ranch.add(new PalType.RanchDrop(hand.clone(), Math.max(hand.getAmount(), max), ch));
                    plugin.pals().saveTypes();
                } else if (sub.equals("비우기")) {
                    t.ranch.clear();
                    plugin.pals().saveTypes();
                }
                plugin.msg(sender, "&a" + Text.plainName(t.name) + " 목장 생산품: &f" + (t.ranch.isEmpty() ? "없음 (목장에 못 들어가요)" : ""));
                for (PalType.RanchDrop d : t.ranch)
                    plugin.msg(sender, "&7 - &f" + com.ch.play.tech.TechRegistry.itemName(d.item()) + " " + d.item().getAmount() + "~" + d.max() + "개 &7" + Text.money(d.chance()) + "%");
            }
            case "지급" -> {
                // /펠관리 지급 <펠> [레벨] [플레이어] [마리]
                if (args.length < 2) {
                    plugin.msg(sender, "&7/펠관리 지급 <펠> [레벨] [플레이어] [마리] &8(특성 · 탑승 속도는 랜덤)");
                    return true;
                }
                PalType t = plugin.pals().type(args[1]);
                if (t == null) {
                    for (PalType x : plugin.pals().types().values())
                        if (Text.plainName(x.name).equals(args[1])) t = x;
                }
                if (t == null) {
                    plugin.msg(sender, "&c그런 펠이 없어요: " + args[1]);
                    return true;
                }
                int level = 1;
                if (args.length > 2) try { level = Math.max(1, Math.min(100, Integer.parseInt(args[2]))); } catch (NumberFormatException ignored) {}
                java.util.UUID owner;
                String ownerName;
                Player on = null;
                if (args.length > 3) {
                    on = Bukkit.getPlayerExact(args[3]);
                    if (on != null) {
                        owner = on.getUniqueId();
                        ownerName = on.getName();
                    } else {
                        var off = Bukkit.getOfflinePlayerIfCached(args[3]);
                        if (off == null) {
                            plugin.msg(sender, "&c그런 플레이어가 없어요: " + args[3]);
                            return true;
                        }
                        owner = off.getUniqueId();
                        ownerName = off.getName() == null ? args[3] : off.getName();
                    }
                } else if (sender instanceof Player self) {
                    on = self;
                    owner = self.getUniqueId();
                    ownerName = self.getName();
                } else {
                    plugin.msg(sender, "&c콘솔에서는 플레이어를 적어 주세요.");
                    return true;
                }
                int count = 1;
                if (args.length > 4) try { count = Math.max(1, Math.min(20, Integer.parseInt(args[4]))); } catch (NumberFormatException ignored) {}
                for (int i = 0; i < count; i++) {
                    OwnedPal pal = new OwnedPal(java.util.UUID.randomUUID(), t.id, System.currentTimeMillis());
                    pal.speed = plugin.pals().rollSpeed(t);
                    pal.level = level;
                    pal.traits.addAll(plugin.traits().roll());
                    plugin.palStorage().get(owner).add(pal);
                    String tr = pal.traits.isEmpty() ? "&8특성 없음" : plugin.traits().text(pal);
                    plugin.msg(sender, "&a" + ownerName + " &7님에게 &f" + Text.plainName(t.name) + " &7Lv." + level + " &8· " + tr);
                    if (on != null && on != sender) plugin.msg(on, "&a관리자가 &f" + Text.plainName(t.name) + " &7Lv." + level + " &a을(를) 줬어요! &7(/펠 로 확인) &8· " + tr);
                }
                plugin.palStorage().save(owner);
                if (on != null) on.playSound(on.getLocation(), org.bukkit.Sound.ENTITY_PLAYER_LEVELUP, 0.5f, 1.6f);
            }
            case "리로드" -> {
                plugin.knuckles().load();
                plugin.pals().load();
                plugin.traits().load();
                plugin.msg(sender, "펠 · 스피어 · 특성을 다시 불러왔어요.");
            }
            default -> plugin.msg(sender, "&7/펠관리 [지급|스피어|스피어모양|너클|너클모양|목장|리로드]");
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (!command.getName().equals("펠관리")) return out;
        if (args.length == 1) out.addAll(List.of("지급", "스피어", "스피어모양", "너클", "너클모양", "목장", "리로드"));
        else if (args.length == 2 && args[0].equals("지급")) out.addAll(plugin.pals().types().keySet());
        else if (args.length == 3 && args[0].equals("지급")) out.addAll(List.of("1", "10", "20", "30"));
        else if (args.length == 4 && args[0].equals("지급")) Bukkit.getOnlinePlayers().forEach(p -> out.add(p.getName()));
        else if (args.length == 2 && (args[0].equals("스피어") || args[0].equals("스피어모양"))) out.addAll(plugin.pals().spheres().keySet());
        else if (args.length == 2 && args[0].startsWith("너클")) out.addAll(plugin.knuckles().all().keySet());
        else if (args.length == 2 && args[0].equals("목장")) out.addAll(plugin.pals().types().keySet());
        else if (args.length == 3 && args[0].equals("목장")) out.addAll(List.of("추가", "비우기"));
        else if (args.length == 4) Bukkit.getOnlinePlayers().forEach(p -> out.add(p.getName()));
        String last = args.length == 0 ? "" : args[args.length - 1];
        out.removeIf(s -> !s.startsWith(last));
        return out;
    }
}
