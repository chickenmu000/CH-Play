package com.ch.play.pal;

import com.ch.play.CHPlay;
import com.ch.play.Net;
import com.ch.play.Text;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.entity.Player;

import java.text.SimpleDateFormat;
import java.util.*;

/**
 * 클라 모드 펠 보관함 화면
 *   서버 → 클라: palbox|칸|최대칸|잠긴칸가격,..|펠...
 *     펠 = id~이름~종류~희귀도~희귀도이름~설명~포획일~배고픔~일하는곳~필요스피어~작업(이름:레벨,..)~아이콘~등급~탑승(0/1)~탑승속도~레벨~배고픔감소%
 *   클라 → 서버: palbox_buy · palbox_rename|id · palbox_release|id · palbox_ride|id · palbox_walk|id
 */
public final class PalBoxNet {

    private final CHPlay plugin;

    public PalBoxNet(CHPlay plugin) {
        this.plugin = plugin;
    }

    private static String sec(String amp) {
        return LegacyComponentSerializer.legacySection().serialize(Text.c(amp));
    }

    private static String clean(String s) {
        return s == null ? "" : s.replace('|', '/').replace('~', '-');
    }

    /** /펠: 모드가 있으면 모드 화면, 없으면 상자 창 */
    public void open(Player p) {
        if (Net.modded(p)) send(p);
        else new PalGui(plugin, PalGui.Page.BOX, p, null).open(p);
    }

    public void send(Player p) {
        PalStorage store = plugin.palStorage();
        UUID me = p.getUniqueId();
        List<OwnedPal> pals = store.get(me);
        int cap = store.capacity(me);
        StringBuilder sb = new StringBuilder("palbox|").append(cap).append('|').append(store.max()).append('|');
        StringJoiner prices = new StringJoiner(",");
        for (int i = cap; i < Math.min(store.max(), cap + 16); i++) {
            prices.add(Text.money(store.price(i - store.base())));
        }
        sb.append(prices);
        SimpleDateFormat df = new SimpleDateFormat("yyyy/MM/dd HH:mm:ss");
        for (OwnedPal pal : pals) {
            PalType t = plugin.pals().type(pal.type);
            plugin.stations().fixPal(pal);
            boolean away = plugin.expeditions().away(me, pal.id);
            boolean working = pal.station != null && !pal.station.isEmpty();
            String name = pal.nick.isEmpty() ? (t == null ? "&c" + pal.type : t.name) : "&f" + pal.nick;
            StringJoiner works = new StringJoiner(",");
            for (WorkType w : WorkType.values()) works.add(w.korean + ":" + (t == null ? 0 : t.works.getOrDefault(w, 0)));
            String[] f = {
                    pal.id.toString(),
                    sec(name),
                    t == null ? pal.type : Text.plainName(t.name),
                    String.valueOf(t == null ? 1 : t.rarity),
                    t == null ? "?" : PalType.RARITY[Math.max(1, Math.min(6, t.rarity))],
                    t == null ? "" : sec(t.description),
                    df.format(new Date(pal.caughtAt)),
                    String.valueOf((int) Math.ceil(plugin.stations().hungerOf(pal))),
                    away ? "원정 중" : working ? plugin.stations().stationName(pal.station) : "",
                    t == null ? "" : Text.plainName(plugin.pals().sphereNameForTier(t.requiredTier())),
                    works.toString(),
                    t == null ? "" : CaptureService.iconSpec(t),
                    String.valueOf(t == null ? 1 : t.requiredTier()),
                    t != null && t.mount ? "1" : "0",
                    String.valueOf(t != null && t.mount ? plugin.mounts().speedOf(me, pal) : 0),
                    String.valueOf(pal.level),
                    Text.money(plugin.palStorage().hungerCut(pal.level)),
                    traitField(pal),
                    plugin.companions().walking(me, pal.id) ? "1" : "0",
                    String.valueOf(CompanionService.affinityLevel(pal)),
                    String.valueOf(pal.affinity % 100),
                    String.valueOf(com.ch.play.pal.FatigueService.stamina(pal)),
                    pal.sleeping ? "1" : "0"};
            sb.append('|');
            for (int i = 0; i < f.length; i++) {
                if (i > 0) sb.append('~');
                sb.append(clean(f[i]));
            }
        }
        Net.send(p, sb.toString());
    }

    /** 특성: 이름^색^효과 , 로 이어요 */
    private String traitField(OwnedPal pal) {
        StringJoiner j = new StringJoiner(",");
        for (String id : pal.traits) {
            Traits.Trait t = plugin.traits().get(id);
            if (t == null) continue;
            String eff = t.effects() + (t.desc.isEmpty() ? "" : " / " + t.desc);
            j.add(strip(t.name) + "^" + Integer.toHexString(t.rgb()) + "^" + strip(eff));
        }
        long left = plugin.cooking().buffLeft(pal.id);
        if (left > 0) j.add("요리 효과^ffb347^" + strip("작업 속도 x" + Text.money(plugin.cooking().buff(pal.id)) + " (" + Text.time(left) + " 남음)"));
        return j.toString();
    }

    private static String strip(String s) {
        return s.replace(",", " ").replace("^", " ").replace("~", " ").replace("|", " ");
    }

    private OwnedPal find(Player p, String id) {
        for (OwnedPal o : plugin.palStorage().get(p.getUniqueId())) if (o.id.toString().equals(id)) return o;
        return null;
    }

    public void onMessage(Player p, String msg) {
        String[] a = msg.split("\\|", -1);
        switch (a[0]) {
            case "palbox_buy" -> {
                PalStorage store = plugin.palStorage();
                UUID me = p.getUniqueId();
                if (store.capacity(me) >= store.max()) return;
                double price = store.price(store.extra(me));
                if (price > 0) {
                    if (!plugin.economy().ok() || plugin.economy().balance(p) < price || !plugin.economy().withdraw(p, price)) {
                        plugin.msg(p, "&c골드가 부족해요. &7(" + Text.money(price) + " 골드)");
                        return;
                    }
                }
                store.addSlot(me);
                p.playSound(p.getLocation(), org.bukkit.Sound.BLOCK_CHEST_OPEN, 0.6f, 1.2f);
                plugin.msg(p, "&a펠 보관함 칸을 늘렸어요. &7(" + store.capacity(me) + "칸)");
                send(p);
            }
            case "palbox_rename" -> {
                OwnedPal pal = a.length > 1 ? find(p, a[1]) : null;
                if (pal == null) return;
                plugin.chat().ask(p, "&f새 이름을 입력하세요. &7(- = 원래 이름)", text -> {
                    pal.nick = text.trim().equals("-") ? "" : text.trim().replace('|', ' ').replace('~', ' ');
                    plugin.palStorage().save(p.getUniqueId());
                }, () -> send(p));
            }
            case "palbox_walk" -> {
                OwnedPal pal = a.length > 1 ? find(p, a[1]) : null;
                if (pal != null) {
                    plugin.companions().toggle(p, pal);
                    send(p);
                }
            }
            case "palbox_ride" -> {
                OwnedPal pal = a.length > 1 ? find(p, a[1]) : null;
                if (pal != null) plugin.mounts().ride(p, pal);
            }
            case "palbox_release" -> {
                OwnedPal pal = a.length > 1 ? find(p, a[1]) : null;
                if (pal == null) return;
                plugin.stations().fixPal(pal);
                if (pal.station != null && !pal.station.isEmpty()) {
                    plugin.msg(p, "&c일하는 펠은 놓아줄 수 없어요. 작업장에서 먼저 빼 주세요.");
                    return;
                }
                if (plugin.expeditions().away(p.getUniqueId(), pal.id)) {
                    plugin.msg(p, "&c원정 중인 펠은 놓아줄 수 없어요.");
                    return;
                }
                if (plugin.companions().walking(p.getUniqueId(), pal.id)) plugin.companions().dismiss(p.getUniqueId(), false);
                plugin.palStorage().get(p.getUniqueId()).remove(pal);
                plugin.palStorage().save(p.getUniqueId());
                PalType t = plugin.pals().type(pal.type);
                plugin.msg(p, "&7" + (pal.nick.isEmpty() ? (t == null ? pal.type : Text.plainName(t.name)) : pal.nick) + " 을(를) 놓아줬어요.");
                send(p);
            }
            default -> {
            }
        }
    }
}
