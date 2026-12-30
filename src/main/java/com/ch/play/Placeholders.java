package com.ch.play;

import com.ch.play.land.Plot;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

/**
 * PlaceholderAPI (이름표 · 탭 · 채팅 플러그인용)
 *   %chplay_village%          내 마을 이름 (없으면 빈칸)
 *   %chplay_has_village%      마을이 있으면 true
 *   %chplay_village_role%     촌장 / 주민 (없으면 빈칸)
 *   %chplay_level%            개척 레벨
 *   %chplay_points%           연구 포인트
 *   %chplay_pals%             잡은 펠 수
 *   %chplay_dex%              도감 종류 수
 *   %chplay_pop%              인기도 (숫자)
 *   %chplay_pop_tag%          인기도 (색 + ♥, 이름표용)
 *   %chplay_pop_rank%         인기도 순위
 */
public final class Placeholders extends PlaceholderExpansion {

    private final CHPlay plugin;

    public Placeholders(CHPlay plugin) {
        this.plugin = plugin;
    }

    @Override public String getIdentifier() { return "chplay"; }
    @Override public String getAuthor() { return "chickenmu"; }
    @Override public String getVersion() { return plugin.getPluginMeta().getVersion(); }
    @Override public boolean persist() { return true; }

    @Override
    public String onRequest(OfflinePlayer op, String id) {
        if (op == null) return "";
        Plot v = plugin.villages().of(op.getUniqueId());
        switch (id) {
            case "village": return v == null ? "" : (v.nameColor == null || v.nameColor.isEmpty() ? "" : "&" + v.nameColor) + Text.plainName(v.name);
            case "has_village": return v == null ? "false" : "true";
            case "pop": return plugin.popularity() == null ? "0" : String.valueOf(plugin.popularity().score(op.getUniqueId()));
            case "pop_tag": return plugin.popularity() == null ? "" : plugin.popularity().tag(op.getUniqueId());
            case "pop_rank": return plugin.popularity() == null ? "" : String.valueOf(plugin.popularity().rank(op.getUniqueId()));
            case "village_role": return v == null ? "" : op.getUniqueId().equals(v.owner) ? "촌장" : "주민";
            default: break;
        }
        if (!(op instanceof Player p) || !p.isOnline()) return "";
        return switch (id) {
            case "level" -> String.valueOf(plugin.tech().data(p).level);
            case "points" -> String.valueOf(plugin.tech().data(p).points);
            case "pals" -> String.valueOf(plugin.palStorage().get(p.getUniqueId()).size());
            case "dex" -> String.valueOf(plugin.tech().data(p).caught.size());
            case "partner" -> {
                var c = plugin.couples().of(p.getUniqueId());
                yield c == null ? "" : c.otherName(p.getUniqueId());
            }
            case "couple_days" -> {
                var c = plugin.couples().of(p.getUniqueId());
                yield c == null ? "" : String.valueOf(c.days());
            }
            case "couple" -> {
                var c = plugin.couples().of(p.getUniqueId());
                yield c == null ? "" : c.married ? "💍" : "♥";
            }
            default -> null;
        };
    }
}
