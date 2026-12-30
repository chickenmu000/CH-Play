package com.ch.play.land;

import com.ch.play.CHPlay;
import com.ch.play.Net;
import com.ch.play.Text;
import com.ch.play.pal.CaptureService;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.*;

/**
 * 마을 관리 모드 화면
 * 서버 → 클라
 *  vg|열기|마을이름|이장이름|인원|최대|크기|공개(1/0)|이번주♥|누적♥|내 직책|내 관리권한(비트)|방문자 권한(비트)|주민 행...|직책 행...
 *    주민 행: uuid¤이름¤직책¤직책 이름¤색¤접속(1/0)¤알바 남은 시간(분, -1)   (¦ 로 이어요)
 *    직책 행: 직책¤이름¤기본 이름¤인원¤땅 권한(비트)¤관리 권한(비트)¤아이콘 spec    (¦)
 *    + 업그레이드: 땅단계|땅최대|지금크기|다음크기(0=최대)|돈|재료 · 인원단계|인원최대|지금인원|다음인원|돈|재료
 *      |내돈(-1=돈 없음)|단계합|해금(색,글,효과,시간)|이름색|입장글|입장효과|시간|색목록|효과목록|시간목록
 *      재료 행: spec¤이름¤필요¤가진 (¦) · 목록 행: 키¤이름 (¦)
 *  vg_msg|글  ·  vg_close
 * 클라 → 서버
 *  vg_role|uuid|직책|일수 · vg_kick|uuid · vg_transfer|uuid · vg_open · vg_visitor|권한 · vg_rp|직책|권한 · vg_rd|직책|관리권한
 *  vg_rname|직책|이름 · vg_rdefault|직책 · vg_spawn · vg_go · vg_invite|닉 · vg_rename|이름 · vg_leave · vg_close
 *  vg_up|SIZE/MEMBERS (두 번) · vg_deco|color/message/effect/time|값 (빈칸 = 끄기)
 */
public final class VillageNet {

    private static final String L = "¦", F = "¤";
    private final CHPlay plugin;
    private final Set<UUID> open = new HashSet<>();
    private final Map<UUID, Long> armed = new HashMap<>();

    public VillageNet(CHPlay plugin) {
        this.plugin = plugin;
    }

    private VillageService vs() { return plugin.villages(); }

    private static String c(String s) {
        return s == null ? "" : s.replace("|", "/").replace(L, " ").replace(F, " ");
    }

    private static int bits(Collection<? extends Enum<?>> set) {
        int b = 0;
        for (Enum<?> e : set) b |= 1 << e.ordinal();
        return b;
    }

    private static String name(UUID id) {
        String n = Bukkit.getOfflinePlayer(id).getName();
        return n == null ? "?" : n;
    }

    public boolean open(Player p) {
        if (!Net.modded(p)) return false;
        Plot v = vs().of(p.getUniqueId());
        if (v == null) return false;
        open.add(p.getUniqueId());
        send(p, v, true);
        return true;
    }

    public void close(UUID u) {
        open.remove(u);
    }

    private void send(Player p, Plot v, boolean first) {
        UUID me = p.getUniqueId();
        VillageRole my = v.roleOf(me);
        StringJoiner mem = new StringJoiner(L);
        List<UUID> people = new ArrayList<>();
        people.add(v.owner);
        List<UUID> rest = new ArrayList<>(v.trusted);
        rest.sort(Comparator.comparingInt(u -> v.roleOf(u).rank()));
        people.addAll(rest);
        long now = System.currentTimeMillis();
        for (UUID u : people) {
            VillageRole r = v.roleOf(u);
            Long until = v.partUntil.get(u);
            long left = r == VillageRole.PARTTIME && until != null ? Math.max(0, (until - now) / 60000L) : -1;
            mem.add(String.join(F, u.toString(), c(name(u)), r.name(), c(v.roleName(r)), r.color.replace("&", ""),
                    Bukkit.getPlayer(u) != null ? "1" : "0", String.valueOf(left)));
        }
        StringJoiner roles = new StringJoiner(L);
        for (VillageRole r : VillageRole.values()) {
            long count = r == VillageRole.CHIEF ? 1 : v.trusted.stream().filter(u -> v.roleOf(u) == r).count();
            roles.add(String.join(F, r.name(), c(v.roleName(r)), r.korean, String.valueOf(count),
                    String.valueOf(bits(v.permsOf(r))), String.valueOf(bits(v.dutiesOf(r))), c(CaptureService.spec(new ItemStack(r.icon))), r.color.replace("&", "")));
        }
        String size = v.sizeX() + "x" + v.sizeZ();
        Net.send(p, String.join("|", "vg", first ? "1" : "0", c(v.name), c(v.ownerName), String.valueOf(v.trusted.size() + 1),
                String.valueOf(vs().maxMembers(v) + 1), size, v.open ? "1" : "0", String.valueOf(vs().weekLikes(v)), String.valueOf(v.likes),
                my.name(), String.valueOf(bits(v.dutiesOf(my))), String.valueOf(bits(v.visitor)), mem.toString(), roles.toString(),
                upgradeFields(p, v)));
    }

    private String upgradeFields(Player p, Plot v) {
        VillageUpgrades up = plugin.villageUpgrades();
        List<String> f = new ArrayList<>();
        for (VillageUpgrades.Kind k : VillageUpgrades.Kind.values()) {
            var st = up.next(v, k);
            f.add(String.valueOf(up.level(v, k)));
            f.add(String.valueOf(up.steps(k).size()));
            f.add(String.valueOf(k == VillageUpgrades.Kind.SIZE ? v.sizeX() : up.people(v)));
            f.add(String.valueOf(st == null ? 0 : st.value()));
            f.add(String.valueOf(st == null ? 0 : st.money()));
            StringJoiner items = new StringJoiner(L);
            if (st != null) for (Map.Entry<String, Integer> en : st.items().entrySet())
                items.add(String.join(F, c(CaptureService.spec(VillageUpgrades.itemOf(en.getKey()))), c(VillageUpgrades.itemName(en.getKey())),
                        String.valueOf(en.getValue()), String.valueOf(VillageUpgrades.count(p, en.getKey()))));
            f.add(items.toString());
        }
        boolean eco = plugin.economy() != null && plugin.economy().ok();
        f.add(eco ? String.valueOf((long) Math.floor(plugin.economy().balance(p))) : "-1");
        f.add(String.valueOf(up.total(v)));
        f.add(up.unlockAt("color") + "," + up.unlockAt("message") + "," + up.unlockAt("effect") + "," + up.unlockAt("time"));
        f.add(c(v.nameColor));
        f.add(c(v.enterMsg));
        f.add(c(v.enterFx));
        f.add(c(v.timeLock));
        for (Map<String, String> m : List.of(VillageUpgrades.COLORS, VillageUpgrades.EFFECTS, VillageUpgrades.TIMES)) {
            StringJoiner j = new StringJoiner(L);
            for (Map.Entry<String, String> en : m.entrySet()) j.add(en.getKey() + F + en.getValue());
            f.add(j.toString());
        }
        return String.join("|", f);
    }

    private void tell(Player p, String m) {
        Net.send(p, "vg_msg|" + c(m));
    }

    /** 다른 마을 사람 화면도 새로 (직책 · 인원이 바뀌었을 때) */
    private void refreshAll(Plot v) {
        for (UUID u : new ArrayList<>(open)) {
            Player o = Bukkit.getPlayer(u);
            if (o == null) {
                open.remove(u);
                continue;
            }
            Plot ov = vs().of(u);
            if (ov == v) send(o, v, false);
            else if (ov == null) {
                open.remove(u);
                Net.send(o, "vg_close");
            }
        }
    }

    private boolean confirm(Player p, String key) {
        Long at = armed.get(p.getUniqueId());
        String k = key.hashCode() + "";
        if (at != null && System.currentTimeMillis() - at < 4000 && k.equals(armedKey.get(p.getUniqueId()))) {
            armed.remove(p.getUniqueId());
            return true;
        }
        armed.put(p.getUniqueId(), System.currentTimeMillis());
        armedKey.put(p.getUniqueId(), k);
        return false;
    }

    private final Map<UUID, String> armedKey = new HashMap<>();

    public void onMessage(Player p, String text) {
        String[] a = text.split("\\|", -1);
        if (a[0].equals("vg_close")) {
            open.remove(p.getUniqueId());
            return;
        }
        Plot v = vs().of(p.getUniqueId());
        if (v == null) {
            tell(p, "&7마을이 없어요.");
            Net.send(p, "vg_close");
            return;
        }
        UUID me = p.getUniqueId();
        boolean chief = me.equals(v.owner);
        String arg1 = a.length > 1 ? a[1] : "";
        String arg2 = a.length > 2 ? a[2] : "";
        switch (a[0]) {
            case "vg_role" -> {
                VillageRole r = VillageRole.parse(arg2);
                int days = 3;
                try { days = Integer.parseInt(a.length > 3 ? a[3] : "3"); } catch (NumberFormatException ignored) { }
                String err = vs().setRole(p, v, uuid(arg1), r, days);
                if (err != null) tell(p, "&c" + err);
            }
            case "vg_kick" -> {
                UUID t = uuid(arg1);
                if (t == null || !v.trusted.contains(t)) tell(p, "&c우리 마을 주민이 아니에요.");
                else if (!v.duty(me, VillageRole.Duty.KICK)) tell(p, "&c추방 권한이 없어요.");
                else if (!v.roleOf(me).above(v.roleOf(t))) tell(p, "&c나보다 낮은 직책만 추방할 수 있어요.");
                else if (!confirm(p, "kick" + t)) tell(p, "&e한 번 더 누르면 " + name(t) + "님을 추방해요.");
                else {
                    vs().removeMember(v, t);
                    tell(p, "&7" + name(t) + "님을 추방했어요.");
                    Player tp = Bukkit.getPlayer(t);
                    if (tp != null) plugin.msg(tp, "&c" + v.name + " 마을에서 추방됐어요.");
                }
            }
            case "vg_transfer" -> {
                UUID t = uuid(arg1);
                if (!chief) tell(p, "&c이장만 넘길 수 있어요.");
                else if (!confirm(p, "tr" + t)) tell(p, "&e한 번 더 누르면 " + (t == null ? "?" : name(t)) + "님에게 이장을 넘겨요.");
                else {
                    String err = vs().transfer(p, v, t);
                    if (err != null) tell(p, "&c" + err);
                }
            }
            case "vg_open" -> {
                if (!v.duty(me, VillageRole.Duty.SETTINGS)) tell(p, "&c마을 설정 권한이 없어요.");
                else {
                    v.open = !v.open;
                    plugin.plots().save();
                    tell(p, v.open ? "&a이제 다른 사람이 방문할 수 있어요." : "&c이제 주민만 들어올 수 있어요.");
                }
            }
            case "vg_visitor" -> {
                Perm pr = perm(arg1);
                if (!v.duty(me, VillageRole.Duty.SETTINGS)) tell(p, "&c마을 설정 권한이 없어요.");
                else if (pr != null) {
                    if (!v.visitor.remove(pr)) v.visitor.add(pr);
                    plugin.plots().save();
                }
            }
            case "vg_rp", "vg_rd", "vg_rname", "vg_rdefault" -> {
                VillageRole r = VillageRole.parse(arg1);
                if (!chief) {
                    tell(p, "&c직책 권한은 이장만 바꿀 수 있어요.");
                    break;
                }
                if (r == null || r == VillageRole.CHIEF) {
                    tell(p, "&c이장 직책은 바꿀 수 없어요.");
                    break;
                }
                switch (a[0]) {
                    case "vg_rp" -> {
                        Perm pr = perm(arg2);
                        if (pr != null && !v.permsOf(r).remove(pr)) v.permsOf(r).add(pr);
                    }
                    case "vg_rd" -> {
                        VillageRole.Duty d = duty(arg2);
                        if (d != null && !v.dutiesOf(r).remove(d)) v.dutiesOf(r).add(d);
                    }
                    case "vg_rname" -> {
                        String n = arg2.trim();
                        if (n.isEmpty() || n.equals("기본")) v.roleNames.remove(r);
                        else if (n.length() > 8 || !n.matches("[0-9A-Za-z가-힣 ]+")) {
                            tell(p, "&c1~8글자, 한글 · 영어 · 숫자만 쓸 수 있어요.");
                            break;
                        } else v.roleNames.put(r, n);
                        tell(p, "&a직책 이름: " + r.color + v.roleName(r));
                    }
                    default -> {
                        v.rolePerms.remove(r);
                        v.roleDuties.remove(r);
                        tell(p, "&a" + v.roleName(r) + " 권한을 기본값으로 돌렸어요.");
                    }
                }
                plugin.plots().save();
            }
            case "vg_spawn" -> {
                if (!v.duty(me, VillageRole.Duty.SETTINGS)) tell(p, "&c마을 설정 권한이 없어요.");
                else if (!v.contains(p.getLocation())) tell(p, "&c마을 안에서 눌러 주세요.");
                else {
                    v.home = p.getLocation().clone();
                    plugin.plots().save();
                    tell(p, "&a마을 스폰을 지금 서 있는 곳으로 바꿨어요.");
                }
            }
            case "vg_go" -> {
                if (vs().visit(p, v)) {
                    open.remove(me);
                    Net.send(p, "vg_close");
                }
                return;
            }
            case "vg_invite" -> vs().invite(p, arg1.trim());
            case "vg_up" -> {
                VillageUpgrades.Kind k = VillageUpgrades.Kind.parse(arg1);
                VillageUpgrades up = plugin.villageUpgrades();
                var st = k == null ? null : up.next(v, k);
                if (k == null || st == null) tell(p, "&7이미 마지막 단계예요.");
                else if (!v.duty(me, VillageRole.Duty.SETTINGS)) tell(p, "&c'마을 설정' 권한이 있어야 해요.");
                else if (!confirm(p, "up" + k)) tell(p, "&e한 번 더 누르면 " + k.korean + "! " + VillageCommands.cost(st));
                else {
                    String err = up.upgrade(p, v, k);
                    tell(p, err == null ? "&a" + k.korean + " 완료!" : "&c" + err);
                }
            }
            case "vg_deco" -> {
                String err = plugin.villageUpgrades().decorate(p, v, arg1, arg2);
                if (err != null) tell(p, "&c" + err);
                else tell(p, "&a꾸미기를 바꿨어요.");
            }
            case "vg_rename" -> {
                String n = arg1.trim();
                String bad = VillageService.checkName(n);
                Plot other = vs().byName(n);
                if (!v.duty(me, VillageRole.Duty.SETTINGS)) tell(p, "&c마을 설정 권한이 없어요.");
                else if (bad != null) tell(p, "&c" + bad);
                else if (other != null && other != v) tell(p, "&c같은 이름의 마을이 있어요.");
                else {
                    v.name = n;
                    plugin.plots().save();
                    tell(p, "&a마을 이름: &f" + n);
                }
            }
            case "vg_leave" -> {
                if (chief) tell(p, "&c이장은 나갈 수 없어요. (이장 넘기기 또는 /마을 삭제)");
                else if (!confirm(p, "leave")) tell(p, "&e한 번 더 누르면 마을에서 나가요.");
                else {
                    vs().leave(p);
                    open.remove(me);
                    Net.send(p, "vg_close");
                    refreshAll(v);
                    return;
                }
            }
            default -> { }
        }
        if (vs().of(me) == v) send(p, v, false);
        refreshAll(v);
    }

    private static UUID uuid(String s) {
        try {
            return UUID.fromString(s);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static Perm perm(String s) {
        try {
            return Perm.valueOf(s);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static VillageRole.Duty duty(String s) {
        try {
            return VillageRole.Duty.valueOf(s);
        } catch (RuntimeException e) {
            return null;
        }
    }
}
