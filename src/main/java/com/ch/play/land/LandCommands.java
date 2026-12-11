package com.ch.play.land;

import com.ch.play.CHPlay;
import com.ch.play.Text;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.*;

/**
 * 관리자 /거주구역
 *   도구 · 생성 [가격] · 나누기 <칸크기> [길폭] [가격] · 삭제 [번호] · 초기화 [번호] · 가격 <골드> [번호]
 *   땅문서 [개수] [닉] · 땅문서모양 · 관리 · 정보 · 리로드
 * 플레이어 /땅
 *   (정보) · 이동 [번호] · 집설정 · 초대 <닉> · 추방 <닉> · 포기
 */
public final class LandCommands implements TabExecutor {

    private final CHPlay plugin;
    private final Map<UUID, Long> giveUpConfirm = new HashMap<>();

    public LandCommands(CHPlay plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        try {
            if (command.getName().equals("거주구역")) admin(sender, args);
            else player(sender, args);
        } catch (NumberFormatException e) {
            plugin.msg(sender, "&c숫자를 확인해 주세요.");
        }
        return true;
    }

    // ------------------------------------------------------------------ 관리자

    private void admin(CommandSender sender, String[] args) {
        if (!sender.hasPermission("chplay.admin")) {
            plugin.msg(sender, "&c권한이 없어요.");
            return;
        }
        Player p = sender instanceof Player pl ? pl : null;
        String sub = args.length == 0 ? "관리" : args[0];
        switch (sub) {
            case "관리" -> {
                if (p != null) p.openInventory(new LandAdminGui(plugin, 0).getInventory());
            }
            case "도구" -> {
                if (p == null) return;
                p.getInventory().addItem(plugin.land().wand());
                plugin.msg(p, "거주구역 도구: &e좌클릭&f 첫 모서리, &e우클릭&f 두 번째 모서리");
            }
            case "생성" -> {
                if (p == null) return;
                LandListener.Selection s = plugin.land().selection(p);
                if (!s.complete()) {
                    plugin.msg(p, "&c먼저 도구로 모서리 두 곳을 찍어 주세요. &7(/거주구역 도구)");
                    return;
                }
                if (plugin.plots().overlaps(s.world, s.x1, s.z1, s.x2, s.z2)) {
                    plugin.msg(p, "&c다른 땅과 겹쳐요.");
                    return;
                }
                double price = args.length >= 2 ? Double.parseDouble(args[1].replace(",", "")) : 0;
                Plot plot = plugin.plots().create(s.world, s.x1, s.z1, s.x2, s.z2, price);
                plot.floor = s.floor();
                plugin.plots().save();
                plugin.msg(p, "&a땅 " + plot.label() + " 을(를) 만들었어요. &7(" + plot.sizeX() + "x" + plot.sizeZ()
                        + (price > 0 ? ", " + Text.money(price) + " 골드" : "") + ")");
            }
            case "나누기" -> {
                if (p == null) return;
                LandListener.Selection s = plugin.land().selection(p);
                if (!s.complete() || args.length < 2) {
                    plugin.msg(p, "&7/거주구역 나누기 <칸크기> [길폭] [가격]  &8(도구로 전체 범위를 먼저 찍어요)");
                    return;
                }
                int size = Math.max(3, Integer.parseInt(args[1]));
                int road = args.length >= 3 ? Math.max(0, Integer.parseInt(args[2])) : 3;
                double price = args.length >= 4 ? Double.parseDouble(args[3].replace(",", "")) : 0;
                int x0 = Math.min(s.x1, s.x2), x9 = Math.max(s.x1, s.x2);
                int z0 = Math.min(s.z1, s.z2), z9 = Math.max(s.z1, s.z2);
                int made = 0, skipped = 0;
                for (int x = x0; x + size - 1 <= x9; x += size + road) {
                    for (int z = z0; z + size - 1 <= z9; z += size + road) {
                        if (plugin.plots().overlaps(s.world, x, z, x + size - 1, z + size - 1)) {
                            skipped++;
                            continue;
                        }
                        plugin.plots().create(s.world, x, z, x + size - 1, z + size - 1, price).floor = s.floor();
                        made++;
                    }
                }
                plugin.plots().save();
                plugin.msg(p, "&a땅 " + made + "개를 만들었어요. &7(" + size + "x" + size + ", 길 " + road + "칸"
                        + (skipped > 0 ? ", 겹쳐서 건너뜀 " + skipped : "") + ")");
            }
            case "삭제", "초기화", "가격" -> {
                Plot plot = target(sender, args, sub.equals("가격") ? 2 : 1);
                if (plot == null) return;
                if (sub.equals("삭제")) {
                    plugin.plots().remove(plot);
                    plugin.msg(sender, "땅 " + plot.label() + " 을(를) 지웠어요.");
                } else if (sub.equals("초기화")) {
                    plot.owner = null;
                    plot.ownerName = "";
                    plot.trusted.clear();
                    plot.home = null;
                    plugin.msg(sender, "땅 " + plot.label() + " 을(를) 다시 판매 상태로 바꿨어요.");
                } else {
                    if (args.length < 2) {
                        plugin.msg(sender, "&7/거주구역 가격 <골드> [번호]");
                        return;
                    }
                    plot.price = Math.max(0, Double.parseDouble(args[1].replace(",", "")));
                    plugin.msg(sender, "땅 " + plot.label() + " 가격: " + Text.money(plot.price) + " 골드");
                }
                plugin.plots().save();
            }
            case "땅문서" -> {
                int amount = args.length >= 2 ? Integer.parseInt(args[1]) : 1;
                Player to = args.length >= 3 ? Bukkit.getPlayerExact(args[2]) : p;
                if (to == null) {
                    plugin.msg(sender, "&c접속 중인 플레이어를 찾지 못했어요.");
                    return;
                }
                for (int left = amount; left > 0; ) {
                    ItemStack d = plugin.deed().create(left);
                    left -= d.getAmount();
                    to.getInventory().addItem(d).values().forEach(r -> to.getWorld().dropItemNaturally(to.getLocation(), r));
                }
                plugin.msg(sender, to.getName() + " 에게 땅문서 " + amount + "장을 줬어요.");
            }
            case "땅문서모양" -> {
                if (p == null) return;
                ItemStack hand = p.getInventory().getItemInMainHand();
                if (hand.getType().isAir()) {
                    plugin.msg(p, "&c땅문서 모양으로 쓸 아이템을 손에 들어 주세요.");
                    return;
                }
                plugin.deed().setTemplate(hand);
                plugin.msg(p, "&a땅문서 모양을 바꿨어요. 앞으로 주는 땅문서부터 적용돼요.");
            }
            case "여기" -> {
                // /거주구역 여기 [크기] [가격] : 서 있는 곳을 가운데로 크기x크기 땅 (바닥 = 발밑 블록)
                if (p == null) return;
                int size = args.length >= 2 ? Math.max(3, Integer.parseInt(args[1])) : 64;
                double price = args.length >= 3 ? Double.parseDouble(args[2].replace(",", "")) : 0;
                int bx = p.getLocation().getBlockX(), bz = p.getLocation().getBlockZ();
                int x1 = bx - size / 2, z1 = bz - size / 2;
                int x2 = x1 + size - 1, z2 = z1 + size - 1;
                String w = p.getWorld().getName();
                if (plugin.plots().overlaps(w, x1, z1, x2, z2)) {
                    plugin.msg(p, "&c다른 땅과 겹쳐요. 조금 옮겨서 다시 해 주세요.");
                    return;
                }
                Plot plot = plugin.plots().create(w, x1, z1, x2, z2, price);
                plot.floor = p.getLocation().getBlockY() - 1;
                plugin.plots().save();
                plugin.msg(p, "&a땅 " + plot.label() + " 을(를) 만들었어요. &7(" + size + "x" + size + ", 가운데 " + bx + "," + bz
                        + ", 바닥 " + plot.floor + (price > 0 ? ", " + Text.money(price) + " 골드" : "") + ")");
            }
            case "바닥" -> {
                // /거주구역 바닥 [높이|-] [번호]  (높이를 안 쓰면 발밑 블록 높이)
                Plot plot = target(sender, args, 2);
                if (plot == null) return;
                if (args.length >= 2 && args[1].equals("-")) plot.floor = null;
                else if (args.length >= 2) plot.floor = Integer.parseInt(args[1]);
                else if (p != null) plot.floor = p.getLocation().getBlockY() - 1;
                else {
                    plugin.msg(sender, "&7/거주구역 바닥 <높이|-> [번호]");
                    return;
                }
                plugin.plots().save();
                plugin.msg(sender, "땅 " + plot.label() + " 바닥: " + (plot.floor == null ? "제한 없음"
                        : plot.floor + " &7(부수기 " + (plot.floor + 1) + "부터, 쌓기 " + (plot.floor + plugin.land().buildHeight()) + "까지)"));
            }
            case "월드복사" -> {
                if (plugin.copies().all().isEmpty()) {
                    plugin.msg(sender, "&7config.yml 의 world-copies 에 원본 월드와 복사 월드를 적어 주세요.");
                    return;
                }
                plugin.reloadConfig();
                plugin.copies().load();
                plugin.plots().save();
                int n = plugin.copies().syncWorldGuard();
                plugin.msg(sender, "&a채널 월드를 맞췄어요. &7" + plugin.copies().all()
                        + (n >= 0 ? " · 월드가드 구역 " + n + "개" : " · 월드가드 복사 안 함"));
            }
            case "정보" -> {
                if (p == null) return;
                Plot plot = plugin.plots().at(p.getLocation());
                if (plot == null) plugin.msg(p, "&7여기는 땅이 아니에요.");
                else info(p, plot);
            }
            case "리로드" -> {
                plugin.reloadConfig();
                plugin.copies().load();
                plugin.plots().load();
                plugin.msg(sender, "다시 불러왔어요.");
            }
            default -> plugin.msg(sender, "&7/거주구역 [관리|도구|생성|여기|나누기|바닥|삭제|초기화|가격|땅문서|땅문서모양|정보|리로드]");
        }
    }

    /** 번호가 있으면 그 땅, 없으면 서 있는 땅 */
    private Plot target(CommandSender sender, String[] args, int idIndex) {
        Plot plot = null;
        if (args.length > idIndex) {
            plot = plugin.plots().get(Integer.parseInt(args[idIndex].replace("#", "")));
        } else if (sender instanceof Player p) {
            plot = plugin.plots().at(p.getLocation());
        }
        if (plot == null) plugin.msg(sender, "&c땅을 찾지 못했어요. (땅 안에 서 있거나 번호를 적어 주세요)");
        return plot;
    }

    private void info(Player p, Plot plot) {
        plugin.msg(p, "&e땅 " + plot.label() + " &7- " + plot.sizeX() + "x" + plot.sizeZ() + " (" + plot.world + " "
                + plot.minX + "," + plot.minZ + " ~ " + plot.maxX + "," + plot.maxZ + ")");
        plugin.msg(p, "&7주인: &f" + (plot.owned() ? plot.ownerName : "없음 (땅문서로 구매)")
                + (plot.price > 0 ? "  &7가격: &6" + Text.money(plot.price) + " 골드" : ""));
        plugin.msg(p, "&7높이: &f" + (plot.floor == null ? "제한 없음"
                : "바닥 " + plot.floor + " (부술 수 없음) ~ " + (plot.floor + plugin.land().buildHeight()) + " 까지 쌓기"));
        if (!plot.trusted.isEmpty()) {
            List<String> names = new ArrayList<>();
            for (UUID u : plot.trusted) {
                OfflinePlayer op = Bukkit.getOfflinePlayer(u);
                names.add(op.getName() == null ? u.toString().substring(0, 8) : op.getName());
            }
            plugin.msg(p, "&7함께 쓰는 사람: &f" + String.join(", ", names));
        }
    }

    // ------------------------------------------------------------------ 플레이어

    private void player(CommandSender sender, String[] args) {
        if (!(sender instanceof Player p)) return;
        List<Plot> mine = plugin.plots().ownedBy(p.getUniqueId());
        String sub = args.length == 0 ? "" : args[0];
        switch (sub) {
            case "" -> {
                Plot here = plugin.plots().at(p.getLocation());
                if (here != null) info(p, here);
                if (mine.isEmpty()) {
                    plugin.msg(p, "&7내 땅이 없어요. 거주구역의 빈 땅에서 &e땅문서&7를 들고 우클릭하면 살 수 있어요.");
                } else {
                    StringJoiner j = new StringJoiner(", ");
                    for (Plot pl : mine) j.add(pl.label());
                    plugin.msg(p, "&a내 땅: &f" + j + " &7(/땅 이동 · 집설정 · 초대 · 추방 · 포기)");
                }
            }
            case "이동" -> {
                Plot plot = pick(p, mine, args, 1, true);
                if (plot == null) return;
                org.bukkit.Location l = plot.spawn();
                if (l != null) p.teleport(l);
            }
            case "집설정" -> {
                Plot plot = plugin.plots().at(p.getLocation());
                if (plot == null || !p.getUniqueId().equals(plot.owner)) {
                    plugin.msg(p, "&c내 땅 안에서 써 주세요.");
                    return;
                }
                plot.home = p.getLocation();
                plugin.plots().save();
                plugin.msg(p, "&a여기를 " + plot.label() + " 의 집으로 정했어요.");
            }
            case "초대", "추방" -> {
                if (args.length < 2) {
                    plugin.msg(p, "&7/땅 " + sub + " <닉네임>");
                    return;
                }
                Plot plot = pick(p, mine, args, 2, false);
                if (plot == null) return;
                OfflinePlayer op = Bukkit.getOfflinePlayer(args[1]);
                if (op.getUniqueId().equals(p.getUniqueId())) return;
                if (sub.equals("초대")) {
                    plot.trusted.add(op.getUniqueId());
                    plugin.msg(p, "&a" + args[1] + " 님이 " + plot.label() + " 을(를) 함께 쓸 수 있어요.");
                    if (op.getPlayer() != null) plugin.msg(op.getPlayer(), "&a" + p.getName() + " 님의 땅 " + plot.label() + " 에 초대됐어요.");
                } else {
                    plot.trusted.remove(op.getUniqueId());
                    plugin.msg(p, "&7" + args[1] + " 님을 " + plot.label() + " 에서 뺐어요.");
                }
                plugin.plots().save();
            }
            case "포기" -> {
                Plot plot = plugin.plots().at(p.getLocation());
                if (plot == null || !p.getUniqueId().equals(plot.owner)) {
                    plugin.msg(p, "&c포기할 내 땅 안에서 써 주세요.");
                    return;
                }
                Long t = giveUpConfirm.get(p.getUniqueId());
                if (t == null || System.currentTimeMillis() - t > 10_000) {
                    giveUpConfirm.put(p.getUniqueId(), System.currentTimeMillis());
                    plugin.msg(p, "&c정말 " + plot.label() + " 을(를) 포기할까요? 땅문서는 돌려받지 못해요. &f10초 안에 /땅 포기 &c를 한 번 더 치세요.");
                    return;
                }
                giveUpConfirm.remove(p.getUniqueId());
                plot.owner = null;
                plot.ownerName = "";
                plot.trusted.clear();
                plot.home = null;
                plugin.plots().save();
                plugin.msg(p, "&7" + plot.label() + " 을(를) 포기했어요.");
            }
            default -> plugin.msg(p, "&7/땅 [이동|집설정|초대|추방|포기]");
        }
    }

    /** 땅이 하나면 그것, 여러 개면 번호 (없으면 서 있는 내 땅) */
    private Plot pick(Player p, List<Plot> mine, String[] args, int idIndex, boolean allowTrusted) {
        if (args.length > idIndex) {
            Plot plot = plugin.plots().get(Integer.parseInt(args[idIndex].replace("#", "")));
            if (plot != null && (p.getUniqueId().equals(plot.owner) || (allowTrusted && plot.member(p.getUniqueId())))) return plot;
            plugin.msg(p, "&c내 땅 번호가 아니에요.");
            return null;
        }
        Plot here = plugin.plots().at(p.getLocation());
        if (here != null && p.getUniqueId().equals(here.owner)) return here;
        if (mine.size() == 1) return mine.get(0);
        if (mine.isEmpty()) {
            plugin.msg(p, "&c내 땅이 없어요.");
            return null;
        }
        plugin.msg(p, "&7땅이 여러 개예요. 번호를 붙여 주세요. 예) /땅 " + args[0] + (idIndex == 2 ? " " + args[1] : "") + " " + mine.get(0).id);
        return null;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (command.getName().equals("거주구역")) {
            if (args.length == 1) out.addAll(List.of("관리", "도구", "생성", "나누기", "삭제", "초기화", "가격", "땅문서", "땅문서모양", "여기", "바닥", "월드복사", "정보", "리로드"));
            else if (args.length == 3 && args[0].equals("땅문서")) Bukkit.getOnlinePlayers().forEach(pl -> out.add(pl.getName()));
        } else {
            if (args.length == 1) out.addAll(List.of("이동", "집설정", "초대", "추방", "포기"));
            else if (args.length == 2 && (args[0].equals("초대") || args[0].equals("추방"))) Bukkit.getOnlinePlayers().forEach(pl -> out.add(pl.getName()));
        }
        String last = args.length == 0 ? "" : args[args.length - 1];
        out.removeIf(s -> !s.startsWith(last));
        return out;
    }
}
