package com.ch.play.tech;

import com.ch.play.CHPlay;
import com.ch.play.Net;
import com.ch.play.Text;
import com.ch.play.pal.CaptureService;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.List;
import java.util.Map;
import java.util.StringJoiner;

/**
 * 클라 모드 연구소 화면
 *   서버 → 클라: res|레벨|경험치|필요|연구포인트|최대레벨
 *                    |id~이름(§)~필요레벨~포인트~상태(0 레벨부족 · 1 연구가능 · 2 연구함)~아이콘~재료(이름^필요^가진;..)~골드~설명~만든적(0/1)
 *                res_msg|글 (화면 아래에 띄울 안내)
 *   클라 → 서버: res_unlock|id · res_build|id
 */
public final class ResearchNet {

    private final CHPlay plugin;

    public ResearchNet(CHPlay plugin) {
        this.plugin = plugin;
    }

    private static String clean(String s) {
        return s == null ? "" : s.replace('|', '/').replace('~', '-').replace('^', ' ').replace(';', ',');
    }

    private static String sec(String amp) {
        return LegacyComponentSerializer.legacySection().serialize(Text.c(amp));
    }

    /** /연구소 · /기술: 모드가 있으면 모드 화면, 없으면 상자 창 */
    public void open(Player p) {
        if (Net.modded(p)) send(p);
        else new TechGui(plugin, p, false, 0).open(p);
    }

    public void send(Player p) {
        TechRegistry reg = plugin.tech();
        PioneerService pio = plugin.pioneer();
        TechRegistry.Data d = reg.data(p);
        boolean max = d.level >= pio.maxLevel();
        StringBuilder sb = new StringBuilder("res|").append(d.level).append('|').append(max ? 0 : d.exp).append('|')
                .append(max ? 0 : pio.need(d.level)).append('|').append(d.points).append('|').append(pio.maxLevel());
        for (Map.Entry<Integer, List<TechEntry>> row : reg.rows()) {
            for (TechEntry e : row.getValue()) {
                ItemStack result = reg.result(e);
                if (result == null) continue;
                int state = d.unlocked.contains(e.id) ? 2 : d.level >= e.level ? 1 : 0;
                StringJoiner mats = new StringJoiner(";");
                for (ItemStack m : e.materials) {
                    mats.add(clean(TechRegistry.itemName(m)) + "^" + m.getAmount() + "^" + TechRegistry.count(p, m));
                }
                String[] f = {
                        e.id, sec(reg.name(e)), String.valueOf(e.level), String.valueOf(e.points), String.valueOf(state),
                        CaptureService.spec(result), mats.toString(), Text.money(e.gold), reg.description(e),
                        d.built.contains(e.id) ? "1" : "0"};
                sb.append('|');
                for (int i = 0; i < f.length; i++) {
                    if (i > 0) sb.append('~');
                    sb.append(i == 6 ? f[i].replace('|', '/').replace('~', '-') : clean(f[i]));
                }
            }
        }
        Net.send(p, sb.toString());
    }

    public void onMessage(Player p, String msg) {
        String[] a = msg.split("\\|", -1);
        if (a.length < 2) return;
        TechEntry e = plugin.tech().get(a[1]);
        if (e == null) return;
        String err = switch (a[0]) {
            case "res_unlock" -> plugin.tech().unlock(p, e);
            case "res_build" -> plugin.tech().build(p, e);
            default -> "";
        };
        if (err != null && !err.isEmpty()) Net.send(p, "res_msg|" + clean(sec(err)));
        send(p);
    }
}
