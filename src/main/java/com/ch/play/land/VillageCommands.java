package com.ch.play.land;

import com.ch.play.CHPlay;
import com.ch.play.Text;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import java.util.*;

/**
 * /마을 [생성 <이름> | 이동 | 초대 <닉> | 수락 | 거절 | 추방 <닉> | 나가기 | 스폰설정 | 공개 | 이름 <새이름> | 정보 | 삭제]
 * /마을목록
 * /마을관리 [이동 <마을> | 삭제 <마을>]
 */
public final class VillageCommands implements TabExecutor {

    private final CHPlay plugin;
    private final Map<UUID, Long> deleteArmed = new HashMap<>();
    private final Map<UUID, Long> transferArmed = new HashMap<>();

    /** 기본 이름(이장, 부이장...) 또는 이장이 바꾼 이름으로 찾기 */
    static VillageRole roleByName(Plot v, String s) {
        for (VillageRole r : VillageRole.values()) if (v.roleName(r).replace(" ", "").equalsIgnoreCase(s.replace(" ", ""))) return r;
        return VillageRole.parse(s);
    }

    public VillageCommands(CHPlay plugin) {
        this.plugin = plugin;
    }

    private VillageService vs() { return plugin.villages(); }

    private static String rest(String[] args, int from) {
        return String.join(" ", Arrays.copyOfRange(args, Math.min(from, args.length), args.length)).trim();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String cmd = command.getName();
        if (cmd.equals("마을관리")) {
            admin(sender, args);
            return true;
        }
        if (!(sender instanceof Player p)) return true;
        if (cmd.equals("마을채팅")) {
            if (args.length == 0) vs().toggleChat(p);
            else if (vs().of(p.getUniqueId()) == null) plugin.msg(p, "&7마을이 없어요.");
            else vs().villageChat(p, String.join(" ", args));
            return true;
        }
        if (cmd.equals("마을목록")) {
            new VillageGui(plugin, VillageGui.Page.LIST, p, null, null).open(p);
            return true;
        }
        Plot mine = vs().of(p.getUniqueId());
        if (args.length == 0) {
            if (mine != null && !plugin.villageNet().open(p)) new VillageGui(plugin, VillageGui.Page.MANAGE, p, mine, null).open(p);
            else help(p);
            return true;
        }
        switch (args[0]) {
            case "생성", "만들기" -> {
                String name = rest(args, 1);
                if (name.isEmpty()) plugin.msg(p, "&7/마을 생성 <이름>");
                else vs().create(p, name);
            }
            case "이동", "집", "홈" -> {
                if (mine == null) plugin.msg(p, "&7마을이 없어요. &f/마을 생성 <이름>");
                else vs().visit(p, mine);
            }
            case "초대" -> {
                if (args.length < 2) plugin.msg(p, "&7/마을 초대 <닉>");
                else vs().invite(p, args[1]);
            }
            case "좋아요", "추천" -> {
                Plot here = vs().at(p.getLocation());
                if (here == null) plugin.msg(p, "&7좋아요를 누를 마을 안에서 입력하세요. &8(/마을목록 에서 우클릭도 돼요)");
                else vs().like(p, here);
            }
            case "수락" -> vs().accept(p, true);
            case "거절" -> vs().accept(p, false);
            case "추방" -> {
                if (args.length < 2) plugin.msg(p, "&7/마을 추방 <닉>");
                else vs().kick(p, args[1]);
            }
            case "나가기" -> vs().leave(p);
            case "직책" -> {
                if (mine == null) {
                    plugin.msg(p, "&7마을이 없어요.");
                } else if (args.length < 3) {
                    StringBuilder sb = new StringBuilder();
                    for (VillageRole r : VillageRole.values()) if (r != VillageRole.CHIEF) sb.append(mine.roleName(r)).append(" ");
                    plugin.msg(p, "&7/마을 직책 <닉> <직책> [알바 일수] &8(" + sb.toString().trim() + ")");
                } else {
                    VillageRole r = roleByName(mine, args[2]);
                    int days = 3;
                    try { if (args.length > 3) days = Integer.parseInt(args[3]); } catch (NumberFormatException ignored) { }
                    String err = r == null ? "그런 직책이 없어요." : vs().setRole(p, mine, vs().memberByName(mine, args[1]), r, days);
                    if (err != null) plugin.msg(p, "&c" + err);
                }
            }
            case "이장넘기기", "위임" -> {
                if (mine == null || !p.getUniqueId().equals(mine.owner)) {
                    plugin.msg(p, "&c이장만 넘길 수 있어요.");
                } else if (args.length < 2) {
                    plugin.msg(p, "&7/마을 이장넘기기 <닉> &8(10초 안에 두 번)");
                } else {
                    UUID t = vs().memberByName(mine, args[1]);
                    Long at = transferArmed.get(p.getUniqueId());
                    if (t != null && (at == null || System.currentTimeMillis() - at > 10_000)) {
                        transferArmed.put(p.getUniqueId(), System.currentTimeMillis());
                        plugin.msg(p, "&e정말 " + args[1] + "님에게 이장을 넘길까요? &f10초 안에 한 번 더 입력하세요.");
                    } else {
                        transferArmed.remove(p.getUniqueId());
                        String err = vs().transfer(p, mine, t);
                        if (err != null) plugin.msg(p, "&c" + err);
                    }
                }
            }
            case "채팅" -> {
                if (args.length < 2) vs().toggleChat(p);
                else if (mine == null) plugin.msg(p, "&7마을이 없어요.");
                else vs().villageChat(p, rest(args, 1));
            }
            case "스폰설정" -> {
                if (mine == null || !mine.duty(p.getUniqueId(), VillageRole.Duty.SETTINGS)) {
                    plugin.msg(p, "&c마을 설정 권한이 없어요.");
                } else if (!mine.contains(p.getLocation())) {
                    plugin.msg(p, "&c마을 안에서 해 주세요.");
                } else {
                    mine.home = p.getLocation().clone();
                    plugin.plots().save();
                    plugin.msg(p, "&a마을 스폰을 바꿨어요.");
                }
            }
            case "공개" -> {
                if (mine == null || !mine.duty(p.getUniqueId(), VillageRole.Duty.SETTINGS)) {
                    plugin.msg(p, "&c마을 설정 권한이 없어요.");
                } else {
                    mine.open = !mine.open;
                    plugin.plots().save();
                    plugin.msg(p, mine.open ? "&a이제 다른 사람이 방문할 수 있어요." : "&c이제 주민만 들어올 수 있어요.");
                }
            }
            case "이름" -> {
                String n = rest(args, 1);
                if (mine == null || !mine.duty(p.getUniqueId(), VillageRole.Duty.SETTINGS)) {
                    plugin.msg(p, "&c마을 설정 권한이 없어요.");
                    return true;
                }
                String bad = VillageService.checkName(n);
                if (bad != null) {
                    plugin.msg(p, "&c" + bad);
                    return true;
                }
                Plot other = vs().byName(n);
                if (other != null && other != mine) {
                    plugin.msg(p, "&c같은 이름의 마을이 있어요.");
                    return true;
                }
                mine.name = n;
                plugin.plots().save();
                plugin.msg(p, "&a마을 이름: &f" + n);
            }
            case "업그레이드", "발전" -> {
                VillageUpgrades up = plugin.villageUpgrades();
                if (mine == null) {
                    plugin.msg(p, "&7마을이 없어요.");
                    return true;
                }
                VillageUpgrades.Kind k = args.length > 1 ? VillageUpgrades.Kind.parse(args[1]) : null;
                if (k == null) {
                    for (VillageUpgrades.Kind kk : VillageUpgrades.Kind.values()) {
                        var st = up.next(mine, kk);
                        int lv = up.level(mine, kk), max = up.steps(kk).size();
                        String cur = kk == VillageUpgrades.Kind.SIZE ? mine.sizeX() + "x" + mine.sizeZ() : up.people(mine) + "명";
                        plugin.msg(p, "&e" + kk.korean + " &f" + lv + "/" + max + "단계 &7(" + cur + ")"
                                + (st == null ? " &a최대" : " &7→ 다음 &f" + (kk == VillageUpgrades.Kind.SIZE ? st.value() + "x" + st.value() : st.value() + "명") + " &7: " + cost(st)));
                    }
                    plugin.msg(p, "&7/마을 업그레이드 땅 &8· &7/마을 업그레이드 인원 &8(10초 안에 두 번)");
                    return true;
                }
                String key = "up" + k;
                Long at = upArmed.get(p.getUniqueId() + key);
                if (at == null || System.currentTimeMillis() - at > 10_000) {
                    var st = up.next(mine, k);
                    if (st == null) {
                        plugin.msg(p, "&7이미 마지막 단계예요.");
                        return true;
                    }
                    upArmed.put(p.getUniqueId() + key, System.currentTimeMillis());
                    plugin.msg(p, "&e" + k.korean + ": " + cost(st) + " &f를 내요. 10초 안에 한 번 더 입력하세요.");
                    return true;
                }
                upArmed.remove(p.getUniqueId() + key);
                String err = up.upgrade(p, mine, k);
                if (err != null) plugin.msg(p, "&c" + err);
            }
            case "꾸미기" -> {
                VillageUpgrades up = plugin.villageUpgrades();
                if (mine == null) {
                    plugin.msg(p, "&7마을이 없어요.");
                    return true;
                }
                if (args.length < 2) {
                    plugin.msg(p, "&d마을 꾸미기 &7(업그레이드 단계 합 " + up.total(mine) + ")");
                    plugin.msg(p, lockLine(mine, "color") + " &f/마을 꾸미기 색 <" + String.join("/", VillageUpgrades.COLORS.values()) + "/끄기>");
                    plugin.msg(p, lockLine(mine, "message") + " &f/마을 꾸미기 입장글 <글/끄기>");
                    plugin.msg(p, lockLine(mine, "effect") + " &f/마을 꾸미기 효과 <" + String.join("/", VillageUpgrades.EFFECTS.values()) + "/끄기>");
                    plugin.msg(p, lockLine(mine, "time") + " &f/마을 꾸미기 시간 <" + String.join("/", VillageUpgrades.TIMES.values()) + "/끄기>");
                    return true;
                }
                String what = switch (args[1]) {
                    case "색", "이름색" -> "color";
                    case "입장글", "글", "메시지" -> "message";
                    case "효과", "입장효과" -> "effect";
                    case "시간" -> "time";
                    default -> "";
                };
                String err = up.decorate(p, mine, what, rest(args, 2));
                if (err != null) plugin.msg(p, "&c" + err);
            }
            case "정보" -> {
                Plot v = vs().at(p.getLocation());
                if (v == null) v = mine;
                if (v == null) {
                    plugin.msg(p, "&7마을이 아니에요.");
                    return true;
                }
                List<String> names = new ArrayList<>();
                List<UUID> sorted = new ArrayList<>(v.trusted);
                Plot vv = v;
                sorted.sort(Comparator.comparingInt(u -> vv.roleOf(u).rank()));
                for (UUID u : sorted) {
                    VillageRole r = v.roleOf(u);
                    names.add(r.color + "[" + v.roleName(r) + "] &f" + Optional.ofNullable(Bukkit.getOfflinePlayer(u).getName()).orElse("?"));
                }
                plugin.msg(p, "&a" + v.name + " &7· " + VillageRole.CHIEF.color + v.roleName(VillageRole.CHIEF) + " &f" + v.ownerName + " &7· " + (v.open ? "&a방문 가능" : "&c방문 막힘"));
                plugin.msg(p, "&7주민: &f" + (names.isEmpty() ? "없음" : String.join(", ", names)));
            }
            case "삭제" -> {
                if (mine == null || !p.getUniqueId().equals(mine.owner)) {
                    plugin.msg(p, "&c이장만 지울 수 있어요.");
                    return true;
                }
                Long at = deleteArmed.get(p.getUniqueId());
                if (at == null || System.currentTimeMillis() - at > 10_000) {
                    deleteArmed.put(p.getUniqueId(), System.currentTimeMillis());
                    plugin.msg(p, "&c정말 " + mine.name + " 마을을 지울까요? 작업장 · 음식통 · 건물이 모두 사라져요. &f10초 안에 /마을 삭제 한 번 더");
                    return true;
                }
                deleteArmed.remove(p.getUniqueId());
                String n = mine.name;
                vs().delete(mine);
                plugin.msg(p, "&7" + n + " 마을을 지웠어요.");
            }
            default -> help(p);
        }
        return true;
    }

    private void help(Player p) {
        plugin.msg(p, "&a마을 &7명령어");
        plugin.msg(p, "&f/마을 생성 <이름> &7- 평지 마을 만들기");
        plugin.msg(p, "&f/마을 &7- 관리 창 (주민 · 권한) &8| &f/마을 이동");
        plugin.msg(p, "&f/마을 초대 <닉> &7· &f추방 <닉> &7· &f수락 &7· &f거절 &7· &f나가기");
        plugin.msg(p, "&f/마을 직책 <닉> <직책> [알바 일수] &7· &f이장넘기기 <닉>");
        plugin.msg(p, "&f/마을채팅 &7- 마을 채팅 켜기 · 끄기 &8| &f/마을채팅 <말> &7- 한 번만");
        plugin.msg(p, "&f/마을 스폰설정 &7· &f공개 &7· &f이름 <새이름> &7· &f정보 &7· &f삭제");
        plugin.msg(p, "&f/마을 업그레이드 [땅|인원] &7- 땅 넓히기 · 인원 늘리기 &8| &f/마을 꾸미기");
        plugin.msg(p, "&f/마을목록 &7- 모든 마을 보기 · 방문 · 우클릭 좋아요");
        plugin.msg(p, "&f/마을 좋아요 &7- 지금 있는 마을에 ♥ (마을마다 하루 한 번)");
    }

    private void admin(CommandSender sender, String[] args) {
        if (!sender.hasPermission("chplay.admin")) {
            plugin.msg(sender, "&c권한이 없어요.");
            return;
        }
        if (args.length < 2) {
            plugin.msg(sender, "&7/마을관리 이동 <마을> · /마을관리 삭제 <마을>");
            return;
        }
        Plot v = vs().byName(rest(args, 1));
        if (v == null) {
            plugin.msg(sender, "&c그런 마을이 없어요.");
            return;
        }
        switch (args[0]) {
            case "이동" -> {
                if (sender instanceof Player p) vs().visit(p, v);
            }
            case "삭제" -> {
                vs().delete(v);
                plugin.msg(sender, v.name + " 마을을 지웠어요.");
            }
            default -> plugin.msg(sender, "&7/마을관리 이동 <마을> · /마을관리 삭제 <마을>");
        }
    }

    @Override
    private final Map<String, Long> upArmed = new HashMap<>();

    public static String cost(VillageUpgrades.Step st) {
        List<String> parts = new ArrayList<>();
        if (st.money() > 0) parts.add("&6" + Text.money(st.money()) + "원");
        for (Map.Entry<String, Integer> en : st.items().entrySet()) parts.add("&f" + VillageUpgrades.itemName(en.getKey()) + " " + en.getValue());
        return parts.isEmpty() ? "&a무료" : String.join(" &7+ ", parts);
    }

    private String lockLine(Plot v, String d) {
        VillageUpgrades up = plugin.villageUpgrades();
        return up.unlocked(v, d) ? "&a✔ " + VillageUpgrades.decoName(d) : "&8[잠김] " + VillageUpgrades.decoName(d) + " (" + up.unlockAt(d) + ")";
    }

    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        switch (command.getName()) {
            case "마을" -> {
                if (args.length == 1) out.addAll(List.of("생성", "이동", "좋아요", "초대", "수락", "거절", "추방", "나가기", "직책", "이장넘기기", "채팅", "스폰설정", "공개", "이름", "정보", "삭제", "업그레이드", "꾸미기"));
                else if (args.length == 2 && args[0].equals("업그레이드")) out.addAll(List.of("땅", "인원"));
                else if (args.length == 2 && args[0].equals("꾸미기")) out.addAll(List.of("색", "입장글", "효과", "시간"));
                else if (args.length == 3 && args[0].equals("꾸미기")) {
                    switch (args[1]) {
                        case "색" -> out.addAll(VillageUpgrades.COLORS.values());
                        case "효과" -> out.addAll(VillageUpgrades.EFFECTS.values());
                        case "시간" -> out.addAll(VillageUpgrades.TIMES.values());
                        default -> { }
                    }
                    out.add("끄기");
                }
                else if (args.length == 2 && List.of("초대", "추방", "직책", "이장넘기기").contains(args[0])) Bukkit.getOnlinePlayers().forEach(p -> out.add(p.getName()));
                else if (args.length == 3 && args[0].equals("직책") && sender instanceof Player pp) {
                    Plot mv = vs().of(pp.getUniqueId());
                    for (VillageRole r : VillageRole.values()) if (r != VillageRole.CHIEF) out.add(mv == null ? r.korean : mv.roleName(r).replace(" ", ""));
                }
            }
            case "마을관리" -> {
                if (args.length == 1) out.addAll(List.of("이동", "삭제"));
                else if (args.length == 2) for (Plot v : vs().all()) out.add(v.name);
            }
            default -> {
            }
        }
        String last = args.length == 0 ? "" : args[args.length - 1];
        out.removeIf(s -> !s.startsWith(last));
        return out;
    }
}
