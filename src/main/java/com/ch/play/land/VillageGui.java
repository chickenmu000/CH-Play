package com.ch.play.land;

import com.ch.play.CHPlay;
import com.ch.play.Text;
import com.ch.play.station.StationMenu;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;

import java.text.SimpleDateFormat;
import java.util.*;
import java.util.function.BiConsumer;

/**
 * LIST   /마을목록 : 모든 마을 (클릭 → 방문)
 * MANAGE /마을     : 내 마을 (주민 · 권한 · 공개 · 스폰 · 초대 · 나가기/삭제)
 * PERMS  주민 한 명 또는 방문자 권한
 */
public final class VillageGui implements InventoryHolder, StationMenu {

    public enum Page { LIST, MANAGE, PERMS }

    private final CHPlay plugin;
    private final Page page;
    private final Plot village;
    /** PERMS: 대상 (null = 방문자) */
    private final UUID target;
    private final Player viewer;
    private final Inventory inventory;
    private final Map<Integer, BiConsumer<Player, ClickType>> actions = new HashMap<>();
    private int pageNo;
    private UUID kickArmed;
    private long armedAt;

    public VillageGui(CHPlay plugin, Page page, Player viewer, Plot village, UUID target) {
        this.plugin = plugin;
        this.page = page;
        this.viewer = viewer;
        this.village = village;
        this.target = target;
        String title = switch (page) {
            case LIST -> "&8마을 목록";
            case MANAGE -> "&8마을 - " + village.name;
            case PERMS -> "&8권한 - " + (target == null ? "방문자" : name(target));
        };
        this.inventory = Bukkit.createInventory(this, page == Page.PERMS ? 27 : 54, Text.c(title));
        render();
    }

    @Override
    public Inventory getInventory() { return inventory; }

    public void open(Player p) {
        render();
        p.openInventory(inventory);
    }

    @Override
    public void click(Player p, int slot, ClickType click) {
        BiConsumer<Player, ClickType> a = actions.get(slot);
        if (a != null) a.accept(p, click);
    }

    private void set(int slot, ItemStack it, BiConsumer<Player, ClickType> a) {
        inventory.setItem(slot, it);
        if (a != null) actions.put(slot, a);
    }

    private void go(Player p, VillageGui next) {
        Bukkit.getScheduler().runTask(plugin, () -> next.open(p));
    }

    private VillageService vs() { return plugin.villages(); }

    private static String name(UUID id) {
        String n = Bukkit.getOfflinePlayer(id).getName();
        return n == null ? id.toString().substring(0, 8) : n;
    }

    private static ItemStack head(UUID id, String display, List<String> lore) {
        ItemStack it = Text.item(Material.PLAYER_HEAD, display, lore);
        if (it.getItemMeta() instanceof SkullMeta sm) {
            OfflinePlayer op = Bukkit.getOfflinePlayer(id);
            sm.setOwningPlayer(op);
            it.setItemMeta(sm);
        }
        return it;
    }

    private boolean owner() {
        return village != null && viewer.getUniqueId().equals(village.owner);
    }

    private void render() {
        inventory.clear();
        actions.clear();
        switch (page) {
            case LIST -> renderList();
            case MANAGE -> renderManage();
            case PERMS -> renderPerms();
        }
    }

    // ------------------------------------------------------------------ LIST

    private void renderList() {
        List<Plot> list = vs().all();
        Plot mine = vs().of(viewer.getUniqueId());
        // 이번 주 좋아요 많은 순 (주간 인기 랭킹)
        list.sort(Comparator.comparingInt((Plot v) -> -vs().weekLikes(v)).thenComparingInt(v -> -v.likes).thenComparingLong(v -> v.created));
        Map<Integer, Integer> rank = new HashMap<>();
        for (int r = 0; r < list.size() && r < 3; r++) if (vs().weekLikes(list.get(r)) > 0) rank.put(list.get(r).id, r + 1);
        int per = 45;
        int pages = Math.max(1, (list.size() + per - 1) / per);
        pageNo = Math.max(0, Math.min(pageNo, pages - 1));
        SimpleDateFormat df = new SimpleDateFormat("yyyy.MM.dd");
        for (int i = 0; i < per; i++) {
            int idx = pageNo * per + i;
            if (idx >= list.size()) break;
            Plot v = list.get(idx);
            boolean member = v.member(viewer.getUniqueId());
            List<String> lore = new ArrayList<>();
            lore.add("&7촌장: &f" + v.ownerName);
            lore.add("&7주민: &f" + (v.trusted.size() + 1) + "명");
            lore.add("&7만든 날: &f" + df.format(new Date(v.created)));
            lore.add("&d♥ &f이번 주 " + vs().weekLikes(v) + " &8· 누적 " + v.likes);
            lore.add(v.open ? "&a방문 가능" : "&c방문 막힘");
            lore.add("");
            lore.add(member ? "&e클릭: 우리 마을로 가기" : v.open ? "&e클릭: 방문하기" : "&8방문할 수 없어요");
            if (!member) lore.add(vs().likedToday(viewer.getUniqueId(), v) ? "&8오늘 좋아요 누름" : "&d우클릭: ♥ 좋아요");
            Integer rk = rank.get(v.id);
            String crown = rk == null ? "" : rk == 1 ? "&6👑1위 " : rk == 2 ? "&f2위 " : "&c3위 ";
            set(i, head(v.owner, crown + (member ? "&a" : "&f") + v.name + (member ? " &7(우리 마을)" : ""), lore), (p, c) -> {
                if (c.isRightClick() && !member) {
                    vs().like(p, v);
                    render();
                    return;
                }
                if (vs().visit(p, v)) p.closeInventory();
            });
        }
        if (list.isEmpty()) inventory.setItem(22, Text.item(Material.MAP, "&7아직 마을이 없어요", List.of("&f/마을 생성 <이름> &7으로 만들어요")));
        if (pageNo > 0) set(45, Text.item(Material.ARROW, "&7◀ 이전", List.of()), (p, c) -> { pageNo--; render(); });
        if (pageNo < pages - 1) set(53, Text.item(Material.ARROW, "&7다음 ▶", List.of()), (p, c) -> { pageNo++; render(); });
        if (mine != null) {
            set(49, Text.item(Material.OAK_DOOR, "&a내 마을 관리", List.of("&7" + mine.name)), (p, c) -> go(p, new VillageGui(plugin, Page.MANAGE, p, mine, null)));
        } else {
            inventory.setItem(49, Text.item(Material.OAK_SAPLING, "&e마을 만들기", List.of("&f/마을 생성 <이름>", "&7" + vs().maxMembers() + "명까지 같이 살 수 있어요")));
        }
    }

    // ------------------------------------------------------------------ MANAGE

    private void renderManage() {
        Plot v = village;
        SimpleDateFormat df = new SimpleDateFormat("yyyy.MM.dd");
        inventory.setItem(4, Text.item(Material.OAK_SAPLING, "&a" + v.name, List.of(
                "&7촌장: &f" + v.ownerName,
                "&7주민: &f" + (v.trusted.size() + 1) + "/" + (vs().maxMembers() + 1) + "명",
                "&7크기: &f" + v.sizeX() + "x" + v.sizeZ() + (plugin.land().buildHeight(v) >= 100000 ? " &7· &f높이 제한 없음" : " &7· 지면에서 &f" + plugin.land().buildHeight(v) + "칸&7까지"),
                "&7만든 날: &f" + df.format(new Date(v.created)))));

        // 주민 (촌장 먼저)
        List<UUID> people = new ArrayList<>();
        people.add(v.owner);
        people.addAll(v.trusted);
        for (int i = 0; i < Math.min(18, people.size()); i++) {
            UUID id = people.get(i);
            boolean chief = id.equals(v.owner);
            List<String> lore = new ArrayList<>();
            if (chief) {
                lore.add("&6촌장 &7(모든 권한)");
            } else {
                EnumSet<Perm> ps = v.permsOf(id);
                for (Perm pr : Perm.values()) lore.add((ps.contains(pr) ? "&a✔ " : "&c✘ ") + pr.korean);
                lore.add("");
                if (owner()) {
                    lore.add("&e클릭: 권한 바꾸기");
                    boolean armed = id.equals(kickArmed) && System.currentTimeMillis() - armedAt < 3000;
                    lore.add(armed ? "&c&l한 번 더 쉬프트+우클릭하면 추방" : "&c쉬프트+우클릭: 추방");
                }
            }
            set(18 + i, head(id, (chief ? "&6👑 " : "&f") + name(id), lore), chief || !owner() ? null : (p, c) -> {
                if (c == ClickType.SHIFT_RIGHT) {
                    if (id.equals(kickArmed) && System.currentTimeMillis() - armedAt < 3000) {
                        vs().removeMember(v, id);
                        plugin.msg(p, "&7" + name(id) + "님을 추방했어요.");
                        Player t = Bukkit.getPlayer(id);
                        if (t != null) plugin.msg(t, "&c" + v.name + " 마을에서 추방됐어요.");
                        kickArmed = null;
                    } else {
                        kickArmed = id;
                        armedAt = System.currentTimeMillis();
                    }
                    render();
                    return;
                }
                go(p, new VillageGui(plugin, Page.PERMS, p, v, id));
            });
        }

        set(45, Text.item(Material.MAP, "&7마을 목록", List.of()), (p, c) -> go(p, new VillageGui(plugin, Page.LIST, p, null, null)));
        List<String> vl = new ArrayList<>();
        for (Perm pr : Perm.values()) vl.add((v.visitor.contains(pr) ? "&a✔ " : "&c✘ ") + pr.korean);
        if (owner()) {
            vl.add("");
            vl.add("&e클릭: 방문자 권한 바꾸기");
        }
        set(46, Text.item(Material.LEATHER_BOOTS, "&f방문자 권한", vl), owner() ? (p, c) -> go(p, new VillageGui(plugin, Page.PERMS, p, v, null)) : null);
        set(47, Text.item(v.open ? Material.LIME_DYE : Material.GRAY_DYE, v.open ? "&a방문 가능" : "&c방문 막힘", List.of(
                "&7/마을목록 에서 다른 사람이 올 수 있는지", owner() ? "&e클릭: 바꾸기" : "")), owner() ? (p, c) -> {
            v.open = !v.open;
            plugin.plots().save();
            render();
        } : null);
        set(49, Text.item(Material.ENDER_PEARL, "&a마을로 가기", List.of()), (p, c) -> {
            if (vs().visit(p, v)) p.closeInventory();
        });
        if (owner()) {
            set(50, Text.item(Material.RED_BED, "&e스폰을 여기로", List.of("&7지금 서 있는 곳을 마을 스폰으로 (마을 안에서)")), (p, c) -> {
                if (!v.contains(p.getLocation())) {
                    plugin.msg(p, "&c마을 안에서 눌러 주세요.");
                    return;
                }
                v.home = p.getLocation().clone();
                plugin.plots().save();
                plugin.msg(p, "&a마을 스폰을 바꿨어요.");
            });
            set(51, Text.item(Material.WRITABLE_BOOK, "&a주민 초대", List.of("&7클릭 후 채팅에 닉네임", "&8또는 /마을 초대 <닉>")), (p, c) ->
                    plugin.chat().ask(p, "&f초대할 플레이어 닉네임을 입력하세요.", text -> vs().invite(p, text.trim()), null));
            set(52, Text.item(Material.NAME_TAG, "&e마을 이름 바꾸기", List.of("&7지금: &f" + v.name)), (p, c) ->
                    plugin.chat().ask(p, "&f새 마을 이름을 입력하세요.", text -> {
                        String n = text.trim();
                        String bad = VillageService.checkName(n);
                        if (bad != null) {
                            plugin.msg(p, "&c" + bad);
                            return;
                        }
                        Plot other = vs().byName(n);
                        if (other != null && other != v) {
                            plugin.msg(p, "&c같은 이름의 마을이 있어요.");
                            return;
                        }
                        v.name = n;
                        plugin.plots().save();
                        plugin.msg(p, "&a마을 이름: &f" + n);
                    }, () -> open(p)));
            set(53, Text.item(Material.TNT, "&c마을 삭제", List.of("&7/마을 삭제 &8(두 번 입력해야 지워져요)")), null);
        } else if (v.member(viewer.getUniqueId())) {
            set(53, Text.item(Material.IRON_DOOR, "&c마을 나가기", List.of("&7쉬프트+우클릭")), (p, c) -> {
                if (c != ClickType.SHIFT_RIGHT) return;
                vs().leave(p);
                p.closeInventory();
            });
        }
    }

    // ------------------------------------------------------------------ PERMS

    private void renderPerms() {
        Plot v = village;
        EnumSet<Perm> ps = target == null ? v.visitor : v.permsOf(target);
        int slot = 11;
        for (Perm pr : Perm.values()) {
            boolean on = ps.contains(pr);
            ItemStack it = Text.item(on ? pr.icon : Material.GRAY_DYE, (on ? "&a✔ " : "&c✘ ") + pr.korean, List.of(
                    "&7" + pr.desc, "", owner() ? "&e클릭: 켜기 · 끄기" : ""));
            set(slot++, it, owner() ? (p, c) -> {
                if (ps.contains(pr)) ps.remove(pr);
                else ps.add(pr);
                plugin.plots().save();
                render();
            } : null);
        }
        inventory.setItem(4, target == null
                ? Text.item(Material.LEATHER_BOOTS, "&f방문자", List.of("&7주민이 아닌 사람 모두"))
                : head(target, "&f" + name(target), List.of("&7주민")));
        set(18, Text.item(Material.OAK_DOOR, "&7◀ 뒤로", List.of()), (p, c) -> go(p, new VillageGui(plugin, Page.MANAGE, p, v, null)));
    }
}
