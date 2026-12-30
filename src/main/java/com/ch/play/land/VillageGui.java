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

    public enum Page { LIST, MANAGE, PERMS, ROLES, ROLE_EDIT, ASSIGN, UPGRADE }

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
    /** ROLE_EDIT: 고치는 직책 */
    private VillageRole editRole;
    private boolean transferArmed;
    private long transferAt;

    public VillageGui role(VillageRole r) {
        this.editRole = r;
        render();
        return this;
    }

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
            case ROLES -> "&8직책 관리 - " + village.name;
            case ROLE_EDIT -> "&8직책 권한";
            case ASSIGN -> "&8직책 주기 - " + name(target);
            case UPGRADE -> "&8마을 발전 - " + village.name;
        };
        this.inventory = Bukkit.createInventory(this, page == Page.PERMS || page == Page.ASSIGN || page == Page.UPGRADE ? 27 : page == Page.ROLES || page == Page.ROLE_EDIT ? 36 : 54, Text.c(title));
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

    private boolean duty(VillageRole.Duty d) {
        return village != null && village.duty(viewer.getUniqueId(), d);
    }

    private VillageRole myRole() {
        return village == null ? null : village.roleOf(viewer.getUniqueId());
    }

    private void render() {
        inventory.clear();
        actions.clear();
        switch (page) {
            case LIST -> renderList();
            case MANAGE -> renderManage();
            case PERMS -> renderPerms();
            case ROLES -> renderRoles();
            case ROLE_EDIT -> renderRoleEdit();
            case ASSIGN -> renderAssign();
            case UPGRADE -> renderUpgrade();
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
            lore.add("&7" + v.roleName(VillageRole.CHIEF) + ": &f" + v.ownerName);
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
            inventory.setItem(49, Text.item(Material.OAK_SAPLING, "&e마을 만들기", List.of("&f/마을 생성 <이름>", "&7" + (vs().maxMembers() + 1) + "명까지 같이 살 수 있어요 &8(업그레이드로 늘려요)")));
        }
    }

    // ------------------------------------------------------------------ MANAGE

    private void renderManage() {
        Plot v = village;
        SimpleDateFormat df = new SimpleDateFormat("yyyy.MM.dd");
        inventory.setItem(4, Text.item(Material.OAK_SAPLING, "&a" + v.name, List.of(
                "&7" + v.roleName(VillageRole.CHIEF) + ": &f" + v.ownerName,
                "&7주민: &f" + (v.trusted.size() + 1) + "/" + (vs().maxMembers(v) + 1) + "명",
                "&7크기: &f" + v.sizeX() + "x" + v.sizeZ() + (plugin.land().buildHeight(v) >= 100000 ? " &7· &f높이 제한 없음" : " &7· 지면에서 &f" + plugin.land().buildHeight(v) + "칸&7까지"),
                "&7만든 날: &f" + df.format(new Date(v.created)))));

        // 주민 (직책 높은 순)
        List<UUID> people = new ArrayList<>();
        people.add(v.owner);
        List<UUID> rest = new ArrayList<>(v.trusted);
        rest.sort(Comparator.comparingInt(u -> v.roleOf(u).rank()));
        people.addAll(rest);
        VillageRole me = myRole();
        for (int i = 0; i < Math.min(18, people.size()); i++) {
            UUID id = people.get(i);
            VillageRole r = v.roleOf(id);
            boolean chief = r == VillageRole.CHIEF;
            boolean lower = me != null && me.above(r);
            List<String> lore = new ArrayList<>();
            lore.add(r.color + v.roleName(r));
            if (r == VillageRole.PARTTIME && v.partUntil.containsKey(id)) {
                long left = Math.max(0, v.partUntil.get(id) - System.currentTimeMillis()) / 3_600_000L;
                lore.add("&7알바 남은 시간: &f" + (left >= 24 ? left / 24 + "일 " + left % 24 + "시간" : left + "시간"));
            }
            EnumSet<Perm> ps = v.permsOf(r);
            for (Perm pr : Perm.values()) lore.add((ps.contains(pr) ? "&a✔ " : "&c✘ ") + pr.korean);
            boolean canRole = !chief && lower && duty(VillageRole.Duty.ROLES);
            boolean canKick = !chief && lower && duty(VillageRole.Duty.KICK);
            if (canRole || canKick || (owner() && !chief)) lore.add("");
            if (canRole || (owner() && !chief)) lore.add("&e클릭: 직책 바꾸기");
            if (canKick) {
                boolean armed = id.equals(kickArmed) && System.currentTimeMillis() - armedAt < 3000;
                lore.add(armed ? "&c&l한 번 더 쉬프트+우클릭하면 추방" : "&c쉬프트+우클릭: 추방");
            }
            set(18 + i, head(id, r.color + (chief ? "👑 " : "") + "[" + v.roleName(r) + "] &f" + name(id), lore), chief ? null : (p, c) -> {
                if (c == ClickType.SHIFT_RIGHT) {
                    if (!canKick) return;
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
                if (canRole || owner()) go(p, new VillageGui(plugin, Page.ASSIGN, p, v, id));
            });
        }

        set(2, Text.item(Material.EXPERIENCE_BOTTLE, "&a마을 발전", List.of("&7땅 넓히기 · 인원 늘리기 · 꾸미기",
                "&7땅 &f" + plugin.villageUpgrades().level(v, VillageUpgrades.Kind.SIZE) + "단계 &7· 인원 &f" + plugin.villageUpgrades().level(v, VillageUpgrades.Kind.MEMBERS) + "단계")),
                (p, c) -> go(p, new VillageGui(plugin, Page.UPGRADE, p, v, null)));
        set(48, Text.item(Material.NAME_TAG, "&e직책 관리", List.of("&7직책별 권한 보기", owner() ? "&e이장: 권한 · 이름 바꾸기" : "")),
                (p, c) -> go(p, new VillageGui(plugin, Page.ROLES, p, v, null)));
        set(45, Text.item(Material.MAP, "&7마을 목록", List.of()), (p, c) -> go(p, new VillageGui(plugin, Page.LIST, p, null, null)));
        List<String> vl = new ArrayList<>();
        for (Perm pr : Perm.values()) vl.add((v.visitor.contains(pr) ? "&a✔ " : "&c✘ ") + pr.korean);
        boolean settings = duty(VillageRole.Duty.SETTINGS);
        if (settings) {
            vl.add("");
            vl.add("&e클릭: 방문자 권한 바꾸기");
        }
        set(46, Text.item(Material.LEATHER_BOOTS, "&f방문자 권한", vl), settings ? (p, c) -> go(p, new VillageGui(plugin, Page.PERMS, p, v, null)) : null);
        set(47, Text.item(v.open ? Material.LIME_DYE : Material.GRAY_DYE, v.open ? "&a방문 가능" : "&c방문 막힘", List.of(
                "&7/마을목록 에서 다른 사람이 올 수 있는지", settings ? "&e클릭: 바꾸기" : "")), settings ? (p, c) -> {
            v.open = !v.open;
            plugin.plots().save();
            render();
        } : null);
        set(49, Text.item(Material.ENDER_PEARL, "&a마을로 가기", List.of()), (p, c) -> {
            if (vs().visit(p, v)) p.closeInventory();
        });
        if (settings) {
            set(50, Text.item(Material.RED_BED, "&e스폰을 여기로", List.of("&7지금 서 있는 곳을 마을 스폰으로 (마을 안에서)")), (p, c) -> {
                if (!v.contains(p.getLocation())) {
                    plugin.msg(p, "&c마을 안에서 눌러 주세요.");
                    return;
                }
                v.home = p.getLocation().clone();
                plugin.plots().save();
                plugin.msg(p, "&a마을 스폰을 바꿨어요.");
            });
        }
        if (duty(VillageRole.Duty.INVITE))
            set(51, Text.item(Material.WRITABLE_BOOK, "&a주민 초대", List.of("&7클릭 후 채팅에 닉네임", "&8또는 /마을 초대 <닉>")), (p, c) ->
                    plugin.chat().ask(p, "&f초대할 플레이어 닉네임을 입력하세요.", text -> vs().invite(p, text.trim()), null));
        if (settings) {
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
        }
        if (owner()) {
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
                    "&7" + pr.desc, "", duty(VillageRole.Duty.SETTINGS) ? "&e클릭: 켜기 · 끄기" : ""));
            set(slot++, it, duty(VillageRole.Duty.SETTINGS) ? (p, c) -> {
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

    // ------------------------------------------------------------------ ROLES (직책 목록)

    private void renderRoles() {
        Plot v = village;
        inventory.setItem(4, Text.item(Material.NAME_TAG, "&e직책 관리", List.of("&7높은 직책부터", owner() ? "&e이장: 클릭해서 권한 · 이름 바꾸기" : "&8권한은 이장만 바꿀 수 있어요")));
        int slot = 10;
        for (VillageRole r : VillageRole.values()) {
            List<String> lore = new ArrayList<>();
            long count = r == VillageRole.CHIEF ? 1 : v.trusted.stream().filter(u -> v.roleOf(u) == r).count();
            lore.add("&7인원: &f" + count + "명");
            if (!v.roleName(r).equals(r.korean)) lore.add("&8기본 이름: " + r.korean);
            lore.add("");
            EnumSet<Perm> ps = v.permsOf(r);
            for (Perm pr : Perm.values()) lore.add((ps.contains(pr) ? "&a✔ " : "&c✘ ") + pr.korean);
            EnumSet<VillageRole.Duty> ds = v.dutiesOf(r);
            for (VillageRole.Duty d : VillageRole.Duty.values()) lore.add((ds.contains(d) ? "&a✔ " : "&c✘ ") + d.korean);
            if (r == VillageRole.PARTTIME) lore.add("&8알바는 정한 날이 지나면 마을에서 빠져요");
            boolean edit = owner() && r != VillageRole.CHIEF;
            if (edit) {
                lore.add("");
                lore.add("&e클릭: 권한 · 이름 바꾸기");
            }
            set(slot++, Text.item(r.icon, r.color + v.roleName(r), lore), edit ? (p, c) -> go(p, new VillageGui(plugin, Page.ROLE_EDIT, p, v, null).role(r)) : null);
        }
        set(27, Text.item(Material.OAK_DOOR, "&7◀ 뒤로", List.of()), (p, c) -> go(p, new VillageGui(plugin, Page.MANAGE, p, v, null)));
    }

    // ------------------------------------------------------------------ ROLE_EDIT (이장만)

    private void renderRoleEdit() {
        Plot v = village;
        VillageRole r = editRole;
        if (r == null || r == VillageRole.CHIEF || !owner()) {
            set(27, Text.item(Material.OAK_DOOR, "&7◀ 뒤로", List.of()), (p, c) -> go(p, new VillageGui(plugin, Page.ROLES, p, v, null)));
            return;
        }
        set(4, Text.item(r.icon, r.color + v.roleName(r), List.of("&e클릭: 이름 바꾸기", "&8(1~8글자 · 비우면 기본 이름)")), (p, c) ->
                plugin.chat().ask(p, "&f새 직책 이름을 입력하세요. &7(기본으로: 기본)", text -> {
                    String n = text.trim();
                    if (n.equals("기본") || n.isEmpty()) v.roleNames.remove(r);
                    else if (n.length() > 8 || !n.matches("[0-9A-Za-z가-힣 ]+")) {
                        plugin.msg(p, "&c1~8글자, 한글 · 영어 · 숫자만 쓸 수 있어요.");
                        return;
                    } else v.roleNames.put(r, n);
                    plugin.plots().save();
                    plugin.msg(p, "&a직책 이름: " + r.color + v.roleName(r));
                    go(p, new VillageGui(plugin, Page.ROLE_EDIT, p, v, null).role(r));
                }, () -> go(p, new VillageGui(plugin, Page.ROLE_EDIT, p, v, null).role(r))));
        EnumSet<Perm> ps = v.permsOf(r);
        int slot = 10;
        for (Perm pr : Perm.values()) {
            boolean on = ps.contains(pr);
            set(slot++, Text.item(on ? pr.icon : Material.GRAY_DYE, (on ? "&a✔ " : "&c✘ ") + pr.korean, List.of("&7" + pr.desc, "", "&e클릭: 켜기 · 끄기")), (p, c) -> {
                if (!ps.remove(pr)) ps.add(pr);
                plugin.plots().save();
                render();
            });
        }
        EnumSet<VillageRole.Duty> ds = v.dutiesOf(r);
        slot = 19;
        for (VillageRole.Duty d : VillageRole.Duty.values()) {
            boolean on = ds.contains(d);
            set(slot++, Text.item(on ? d.icon : Material.GRAY_DYE, (on ? "&a✔ " : "&c✘ ") + d.korean, List.of("&7" + d.desc, "", "&e클릭: 켜기 · 끄기")), (p, c) -> {
                if (!ds.remove(d)) ds.add(d);
                plugin.plots().save();
                render();
            });
        }
        set(31, Text.item(Material.BARRIER, "&7기본값으로", List.of("&7이 직책의 권한을 처음 상태로")), (p, c) -> {
            v.rolePerms.remove(r);
            v.roleDuties.remove(r);
            plugin.plots().save();
            render();
        });
        set(27, Text.item(Material.OAK_DOOR, "&7◀ 뒤로", List.of()), (p, c) -> go(p, new VillageGui(plugin, Page.ROLES, p, v, null)));
    }

    // ------------------------------------------------------------------ ASSIGN (한 사람 직책 주기)

    private void renderAssign() {
        Plot v = village;
        UUID t = target;
        VillageRole cur = v.roleOf(t);
        inventory.setItem(4, head(t, "&f" + name(t), List.of("&7지금: " + cur.color + v.roleName(cur))));
        VillageRole me = myRole();
        int slot = 10;
        for (VillageRole r : VillageRole.values()) {
            if (r == VillageRole.CHIEF) continue;
            boolean can = me != null && me.above(r) && me.above(cur) && duty(VillageRole.Duty.ROLES);
            boolean now = r == cur;
            List<String> lore = new ArrayList<>();
            if (now) lore.add("&a지금 직책");
            else if (!can) lore.add("&8나보다 낮은 직책만 줄 수 있어요");
            else lore.add(r == VillageRole.PARTTIME ? "&e클릭: 알바로 (기간을 물어봐요)" : "&e클릭: 이 직책으로");
            set(slot++, Text.item(r.icon, r.color + v.roleName(r), lore), can && !now ? (p, c) -> {
                if (r == VillageRole.PARTTIME) {
                    plugin.chat().ask(p, "&f알바 기간을 일 수로 적어요. &7(1~30, 기본 3)", text -> {
                        int d;
                        try {
                            d = Integer.parseInt(text.trim());
                        } catch (NumberFormatException e) {
                            d = 3;
                        }
                        String err = vs().setRole(p, v, t, r, d);
                        if (err != null) plugin.msg(p, "&c" + err);
                        go(p, new VillageGui(plugin, Page.MANAGE, p, v, null));
                    }, () -> go(p, new VillageGui(plugin, Page.ASSIGN, p, v, t)));
                    return;
                }
                String err = vs().setRole(p, v, t, r, 0);
                if (err != null) plugin.msg(p, "&c" + err);
                go(p, new VillageGui(plugin, Page.MANAGE, p, v, null));
            } : null);
        }
        if (owner()) {
            boolean armed = transferArmed && System.currentTimeMillis() - transferAt < 3000;
            set(16, Text.item(Material.GOLDEN_HELMET, armed ? "&c&l한 번 더 누르면 이장을 넘겨요" : "&6이장 넘기기",
                    List.of("&7" + name(t) + "님이 이장이 되고", "&7나는 부이장이 돼요", "", "&e쉬프트+우클릭 두 번")), (p, c) -> {
                if (c != ClickType.SHIFT_RIGHT) return;
                if (transferArmed && System.currentTimeMillis() - transferAt < 3000) {
                    String err = vs().transfer(p, v, t);
                    if (err != null) plugin.msg(p, "&c" + err);
                    go(p, new VillageGui(plugin, Page.MANAGE, p, v, null));
                } else {
                    transferArmed = true;
                    transferAt = System.currentTimeMillis();
                    render();
                }
            });
        }
        set(18, Text.item(Material.OAK_DOOR, "&7◀ 뒤로", List.of()), (p, c) -> go(p, new VillageGui(plugin, Page.MANAGE, p, v, null)));
    }

    // ------------------------------------------------------------------ UPGRADE

    private String upArmed;
    private long upArmedAt;

    private void renderUpgrade() {
        Plot v = village;
        VillageUpgrades up = plugin.villageUpgrades();
        boolean can = duty(VillageRole.Duty.SETTINGS);
        int[] slots = {11, 15};
        Material[] icons = {Material.GRASS_BLOCK, Material.PLAYER_HEAD};
        VillageUpgrades.Kind[] kinds = VillageUpgrades.Kind.values();
        for (int i = 0; i < kinds.length; i++) {
            VillageUpgrades.Kind k = kinds[i];
            var st = up.next(v, k);
            int lv = up.level(v, k), max = up.steps(k).size();
            boolean size = k == VillageUpgrades.Kind.SIZE;
            List<String> lore = new ArrayList<>();
            lore.add("&7지금: &f" + (size ? v.sizeX() + "x" + v.sizeZ() : up.people(v) + "명") + " &7(" + lv + "/" + max + "단계)");
            if (st == null) lore.add("&a최대 단계예요!");
            else {
                lore.add("&7다음: &e" + (size ? st.value() + "x" + st.value() : st.value() + "명"));
                lore.add("");
                lore.add("&7비용");
                if (st.money() > 0) {
                    boolean ok = plugin.economy() != null && plugin.economy().ok() && plugin.economy().balance(viewer) >= st.money();
                    lore.add((ok ? "&a✔ " : "&c✘ ") + "&6" + Text.money(st.money()) + "원");
                }
                for (Map.Entry<String, Integer> en : st.items().entrySet()) {
                    int have = VillageUpgrades.count(viewer, en.getKey());
                    lore.add((have >= en.getValue() ? "&a✔ " : "&c✘ ") + "&f" + VillageUpgrades.itemName(en.getKey()) + " &7" + have + "/" + en.getValue());
                }
                lore.add("");
                boolean armed = k.name().equals(upArmed) && System.currentTimeMillis() - upArmedAt < 4000;
                lore.add(!can ? "&8'마을 설정' 권한이 필요해요" : armed ? "&e&l한 번 더 누르면 업그레이드!" : "&e클릭: 업그레이드");
            }
            set(slots[i], Text.item(icons[i], "&a" + k.korean, lore), st == null || !can ? null : (p, c) -> {
                if (k.name().equals(upArmed) && System.currentTimeMillis() - upArmedAt < 4000) {
                    upArmed = null;
                    String err = up.upgrade(p, v, k);
                    if (err != null) plugin.msg(p, "&c" + err);
                } else {
                    upArmed = k.name();
                    upArmedAt = System.currentTimeMillis();
                }
                render();
            });
        }
        List<String> dl = new ArrayList<>();
        dl.add("&7업그레이드 단계 합: &f" + up.total(v));
        for (String d : List.of("color", "message", "effect", "time"))
            dl.add((up.unlocked(v, d) ? "&a✔ " : "&8[잠김] ") + VillageUpgrades.decoName(d) + " &8(" + up.unlockAt(d) + ")");
        dl.add("");
        dl.add("&f/마을 꾸미기 &7로 설정해요");
        set(13, Text.item(Material.PINK_TULIP, "&d마을 꾸미기", dl), null);
        set(18, Text.item(Material.OAK_DOOR, "&7◀ 뒤로", List.of()), (p, c) -> go(p, new VillageGui(plugin, Page.MANAGE, p, v, null)));
    }
}
