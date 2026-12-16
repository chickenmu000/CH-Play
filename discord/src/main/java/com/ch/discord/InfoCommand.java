package com.ch.discord;

import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.events.message.MessageReceivedEvent;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import net.dv8tion.jda.api.utils.MarkdownSanitizer;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.plugin.Plugin;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * 디스코드 !정보 <닉네임 또는 별명>
 *  치킨월드 데이터: 별명 · 칭호 · 마을 · 개척 레벨 · 업적 · 펠 · 도감 · 대표 펠 · 커플
 */
public final class InfoCommand extends ListenerAdapter {

    private static final Pattern MC_NAME = Pattern.compile("^[A-Za-z0-9_]{3,16}$");
    private static final Pattern NICK = Pattern.compile("^[가-힣]{2,8}$");

    private final DiscordPlugin plugin;
    private final Map<Long, Long> cooldown = new ConcurrentHashMap<>();

    public InfoCommand(DiscordPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public void onMessageReceived(MessageReceivedEvent e) {
        if (!e.isFromGuild() || e.getAuthor().isBot() || e.isWebhookMessage()) return;
        if (e.getGuild().getIdLong() != parse(plugin.id("guild"))) return;
        String cmd = plugin.getConfig().getString("info.command", "!정보");
        String msg = e.getMessage().getContentRaw().trim();
        if (!(msg.equals(cmd) || msg.startsWith(cmd + " "))) return;
        String only = plugin.id("info.channel");
        if (!only.isEmpty() && !only.equals(e.getChannel().getId())) return;
        long uid = e.getAuthor().getIdLong();
        long now = System.currentTimeMillis();
        Long until = cooldown.get(uid);
        if (until != null && until > now) return; // 연타는 조용히 무시
        cooldown.put(uid, now + plugin.getConfig().getLong("info.cooldown-seconds", 3) * 1000L);
        if (cooldown.size() > 5000) cooldown.values().removeIf(v -> v < now);

        String arg = msg.substring(cmd.length()).trim();
        if (arg.isEmpty()) {
            e.getMessage().reply("사용법: `" + cmd + " [닉네임 또는 별명]`").setAllowedMentions(List.of()).mentionRepliedUser(false).queue();
            return;
        }
        if (!MC_NAME.matcher(arg).matches() && !NICK.matcher(arg).matches()) {
            e.getMessage().reply("닉네임은 영어·숫자·_ 3~16글자, 별명은 한글 2~8글자로 적어 주세요.").setAllowedMentions(List.of()).mentionRepliedUser(false).queue();
            return;
        }
        // 서버 데이터는 메인 스레드에서 읽어요 (5초 넘으면 포기)
        Map<String, String> data;
        try {
            Future<Map<String, String>> f = Bukkit.getScheduler().callSyncMethod(plugin, () -> collect(arg));
            data = f.get(5, TimeUnit.SECONDS);
        } catch (Exception ex) {
            e.getMessage().reply("지금은 정보를 가져올 수 없어요. 잠시 뒤에 다시 시도해 주세요.").setAllowedMentions(List.of()).mentionRepliedUser(false).queue();
            return;
        }
        if (data == null) {
            e.getMessage().reply("**" + MarkdownSanitizer.escape(arg) + "** 님의 정보를 찾을 수 없어요.").setAllowedMentions(List.of()).mentionRepliedUser(false).queue();
            return;
        }
        String nick = data.getOrDefault("nick", ""), name = data.getOrDefault("name", "?");
        String shown = nick.isEmpty() ? name : nick;
        EmbedBuilder eb = new EmbedBuilder()
                .setTitle("📋 " + MarkdownSanitizer.escape(shown) + " 님의 정보")
                .setColor(0x6C5CE7)
                .setThumbnail("https://mc-heads.net/avatar/" + data.get("uuid") + "/128");
        StringBuilder basic = new StringBuilder();
        basic.append("**별명:** ").append(esc(nick.isEmpty() ? "없음" : nick)).append('\n');
        basic.append("**마크닉:** ").append(esc(name)).append('\n');
        basic.append("**칭호:** ").append(esc(data.getOrDefault("title", "").isEmpty() ? "없음" : data.get("title"))).append('\n');
        String village = data.getOrDefault("village", "");
        basic.append("**마을:** ").append(village.isEmpty() ? "없음" : esc(village) + " (" + esc(data.getOrDefault("role", "")) + ")").append('\n');
        basic.append(data.getOrDefault("online", "false").equals("true") ? "🟢 접속 중" : "⚫ 오프라인");
        eb.addField("👤 기본", basic.toString(), false);
        if (data.containsKey("level")) {
            String grow = "**개척 레벨:** Lv." + data.get("level") + "\n"
                    + "**업적:** " + data.getOrDefault("achievements", "0") + "\n"
                    + "**펠:** " + data.getOrDefault("pals", "0") + "마리 · 도감 " + data.getOrDefault("dex", "0") + "/" + data.getOrDefault("dex_total", "?");
            eb.addField("🌱 성장", grow, true);
            String best = data.getOrDefault("best_pal", "");
            eb.addField("🐾 대표 펠", best.isEmpty() ? "없음" : esc(best), true);
            String partner = data.getOrDefault("partner", "");
            if (!partner.isEmpty())
                eb.addField(data.getOrDefault("married", "false").equals("true") ? "💍 결혼" : "💕 커플",
                        esc(partner) + " · D+" + data.getOrDefault("couple_days", "1"), false);
        }
        e.getMessage().replyEmbeds(eb.build()).setAllowedMentions(List.of()).mentionRepliedUser(false).queue();
    }

    private static String esc(String s) {
        return MarkdownSanitizer.escape(s == null ? "" : s.replaceAll("(?i)[&§](#[0-9a-f]{6}|[0-9a-fk-or])", "")).replace("@", "@​");
    }

    private static long parse(String s) {
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** 메인 스레드. 못 찾으면 null */
    @SuppressWarnings("unchecked")
    private Map<String, String> collect(String arg) {
        UUID id = null;
        Plugin core = Bukkit.getPluginManager().getPlugin("CH-RPGcore");
        Object social = null;
        if (core != null && core.isEnabled()) {
            try {
                social = core.getClass().getMethod("social").invoke(core);
                if (social != null) {
                    id = (UUID) social.getClass().getMethod("byNick", String.class).invoke(social, arg);
                    if (id == null) id = (UUID) social.getClass().getMethod("byName", String.class).invoke(social, arg);
                }
            } catch (Throwable ignored) {
            }
        }
        if (id == null && MC_NAME.matcher(arg).matches()) {
            // 모장 서버에 묻지 않아요 (이 서버에 와 본 사람만)
            OfflinePlayer op = Bukkit.getOfflinePlayerIfCached(arg);
            if (op != null && (op.hasPlayedBefore() || op.isOnline())) id = op.getUniqueId();
        }
        if (id == null) return null;
        OfflinePlayer op = Bukkit.getOfflinePlayer(id);
        Map<String, String> m = new LinkedHashMap<>();
        m.put("uuid", id.toString());
        m.put("name", op.getName() == null ? arg : op.getName());
        m.put("online", op.isOnline() ? "true" : "false");
        if (social != null) {
            try {
                m.put("nick", String.valueOf(social.getClass().getMethod("nick", UUID.class).invoke(social, id)));
                m.put("title", String.valueOf(social.getClass().getMethod("titleOf", UUID.class).invoke(social, id)));
            } catch (Throwable ignored) {
            }
        }
        Plugin play = Bukkit.getPluginManager().getPlugin("CH-Play");
        if (play != null && play.isEnabled()) {
            try {
                m.putAll((Map<String, String>) play.getClass().getMethod("profile", UUID.class).invoke(play, id));
            } catch (Throwable ignored) {
            }
        }
        return m;
    }
}
