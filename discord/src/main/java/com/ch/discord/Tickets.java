package com.ch.discord;

import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.Permission;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.entities.Message;
import net.dv8tion.jda.api.entities.Role;
import net.dv8tion.jda.api.entities.channel.concrete.Category;
import net.dv8tion.jda.api.entities.channel.concrete.TextChannel;
import net.dv8tion.jda.api.events.interaction.component.ButtonInteractionEvent;
import net.dv8tion.jda.api.events.message.MessageReceivedEvent;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import net.dv8tion.jda.api.interactions.components.buttons.Button;
import net.dv8tion.jda.api.utils.FileUpload;
import net.dv8tion.jda.api.utils.MarkdownSanitizer;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * 디스코드 티켓
 *  - 패널의 "티켓 열기" → 그 사람 + 관리자 역할만 보이는 채널을 만들어요 (만들 때부터 권한을 걸어서 잠깐이라도 다른 사람에게 안 보여요)
 *  - 티켓 채널 대화는 파일에 기록, "티켓 닫기"(관리자만) → 기록을 .txt 로 로그 채널에 올리고 채널 삭제
 */
public final class Tickets extends ListenerAdapter {

    static final String OPEN = "ticket_open", CLOSE = "ticket_close";

    private final DiscordPlugin plugin;
    /** 유저 ID → 채널 ID */
    private final Map<Long, Long> byUser = new ConcurrentHashMap<>();
    /** 채널 ID → 연 사람 ID · 이름 · 시각 */
    private final Map<Long, String[]> byChannel = new ConcurrentHashMap<>();
    /** 만드는 중 (버튼 연타 막기) */
    private final Set<Long> creating = ConcurrentHashMap.newKeySet();
    /** 닫은 뒤 다시 열기 대기 */
    private final Map<Long, Long> cooldown = new ConcurrentHashMap<>();
    private final File dir;

    public Tickets(DiscordPlugin plugin) {
        this.plugin = plugin;
        this.dir = new File(plugin.getDataFolder(), "tickets");
    }

    private long idOf(String path) {
        try {
            return Long.parseLong(plugin.id(path));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private boolean ourGuild(Guild g) {
        return g != null && g.getIdLong() == idOf("guild");
    }

    /** 채널 이름: 디스코드 이름에서 글자 · 숫자만 */
    private static String safeName(String name) {
        String s = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9가-힣_-]", "");
        if (s.isEmpty()) s = "user";
        if (s.length() > 20) s = s.substring(0, 20);
        return "ticket-" + s;
    }

    private boolean isAdmin(Member m) {
        if (m == null) return false;
        if (m.hasPermission(Permission.ADMINISTRATOR)) return true;
        long role = idOf("ticket.admin-role");
        for (Role r : m.getRoles()) if (r.getIdLong() == role) return true;
        return false;
    }

    // ------------------------------------------------------------------ 버튼

    @Override
    public void onButtonInteraction(ButtonInteractionEvent e) {
        String id = e.getComponentId();
        if (!id.equals(OPEN) && !id.equals(CLOSE)) return;
        if (!ourGuild(e.getGuild())) {
            e.reply("이 서버에서는 쓸 수 없어요.").setEphemeral(true).queue();
            return;
        }
        if (id.equals(OPEN)) open(e);
        else close(e);
    }

    private void open(ButtonInteractionEvent e) {
        Guild g = e.getGuild();
        Member m = e.getMember();
        long uid = e.getUser().getIdLong();
        if (m == null || e.getUser().isBot()) return;
        Long cd = cooldown.get(uid);
        if (cd != null && cd > System.currentTimeMillis()) {
            e.reply("방금 티켓이 닫혔어요. " + ((cd - System.currentTimeMillis()) / 1000 + 1) + "초 뒤에 다시 열 수 있어요.").setEphemeral(true).queue();
            return;
        }
        Long old = byUser.get(uid);
        if (old != null) {
            if (g.getTextChannelById(old) != null) {
                e.reply("이미 열린 티켓이 있어요: <#" + old + ">").setEphemeral(true).queue();
                return;
            }
            forget(old); // 채널이 손으로 지워진 경우
        }
        if (byChannel.size() >= plugin.getConfig().getInt("ticket.max-open", 50)) {
            e.reply("지금은 열린 티켓이 너무 많아요. 잠시 뒤에 다시 시도해 주세요.").setEphemeral(true).queue();
            return;
        }
        if (!creating.add(uid)) {
            e.reply("티켓을 만드는 중이에요. 잠시만 기다려 주세요.").setEphemeral(true).queue();
            return;
        }
        Category cat = g.getCategoryById(idOf("ticket.category"));
        long adminRole = idOf("ticket.admin-role");
        if (cat == null || g.getRoleById(adminRole) == null) {
            creating.remove(uid);
            e.reply("티켓 설정이 아직 안 됐어요. 관리자에게 알려 주세요.").setEphemeral(true).queue();
            plugin.getLogger().warning("[티켓] category 또는 admin-role ID 가 틀렸어요.");
            return;
        }
        e.deferReply(true).queue();
        EnumSet<Permission> userAllow = EnumSet.of(Permission.VIEW_CHANNEL, Permission.MESSAGE_SEND, Permission.MESSAGE_HISTORY,
                Permission.MESSAGE_ATTACH_FILES, Permission.MESSAGE_EMBED_LINKS);
        EnumSet<Permission> staffAllow = EnumSet.of(Permission.VIEW_CHANNEL, Permission.MESSAGE_SEND, Permission.MESSAGE_HISTORY,
                Permission.MESSAGE_ATTACH_FILES, Permission.MESSAGE_EMBED_LINKS);
        EnumSet<Permission> botAllow = EnumSet.of(Permission.VIEW_CHANNEL, Permission.MESSAGE_SEND, Permission.MESSAGE_HISTORY,
                Permission.MANAGE_CHANNEL, Permission.MESSAGE_EMBED_LINKS);
        g.createTextChannel(safeName(e.getUser().getName()), cat)
                .setTopic("티켓 · 연 사람 ID " + uid)
                // 만들 때부터: 모두 안 보임 · 연 사람 · 관리자 · 봇만 보임
                .addPermissionOverride(g.getPublicRole(), null, EnumSet.of(Permission.VIEW_CHANNEL))
                .addMemberPermissionOverride(uid, userAllow, null)
                .addRolePermissionOverride(adminRole, staffAllow, null)
                .addMemberPermissionOverride(g.getSelfMember().getIdLong(), botAllow, null)
                .queue(ch -> {
                    creating.remove(uid);
                    byUser.put(uid, ch.getIdLong());
                    byChannel.put(ch.getIdLong(), new String[]{String.valueOf(uid), e.getUser().getName(), String.valueOf(System.currentTimeMillis())});
                    save();
                    ch.sendMessage("<@&" + adminRole + "> <@" + uid + "> 문의 내용을 적어주세요. 관리자가 곧 답변드립니다.")
                            .setActionRow(Button.danger(CLOSE, "티켓 닫기 (관리자 전용)"))
                            // 이 두 멘션만 울려요 (@everyone 등은 안 울려요)
                            .setAllowedMentions(EnumSet.noneOf(Message.MentionType.class))
                            .mentionRoles(adminRole).mentionUsers(uid)
                            .queue();
                    e.getHook().sendMessage("티켓을 만들었어요: " + ch.getAsMention()).queue();
                }, err -> {
                    creating.remove(uid);
                    e.getHook().sendMessage("티켓을 만들지 못했어요. 관리자에게 알려 주세요.").queue();
                    plugin.getLogger().warning("[티켓] 채널 만들기 실패 (봇에게 채널 관리 · 권한 관리 권한이 있는지 확인): " + err.getMessage());
                });
    }

    private void close(ButtonInteractionEvent e) {
        if (!isAdmin(e.getMember())) {
            e.reply("관리자만 티켓을 닫을 수 있어요.").setEphemeral(true).queue();
            return;
        }
        if (!(e.getChannel() instanceof TextChannel ch)) return;
        long cid = ch.getIdLong();
        // 티켓 채널이 맞는지 (기록에 있거나, 티켓 카테고리 안의 ticket- 채널)
        boolean ticket = byChannel.containsKey(cid)
                || (ch.getParentCategoryIdLong() == idOf("ticket.category") && ch.getName().startsWith("ticket-"));
        if (!ticket) {
            e.reply("티켓 채널이 아니에요.").setEphemeral(true).queue();
            return;
        }
        e.reply("티켓을 닫는 중이에요. 대화 기록을 저장하고 있어요...").setEphemeral(true).queue();
        String[] info = byChannel.get(cid);
        String opener = info == null ? "알 수 없음" : info[1] + " (" + info[0] + ")";
        Guild g = e.getGuild();
        TextChannel log = g.getTextChannelById(idOf("ticket.log-channel"));
        byte[] body = transcript(cid);
        Runnable finish = () -> {
            if (info != null) {
                try {
                    cooldown.put(Long.parseLong(info[0]), System.currentTimeMillis() + plugin.getConfig().getLong("ticket.cooldown-seconds", 60) * 1000L);
                } catch (NumberFormatException ignored) { }
            }
            forget(cid);
            ch.delete().queueAfter(2, TimeUnit.SECONDS, null, err -> plugin.getLogger().warning("[티켓] 채널 삭제 실패: " + err.getMessage()));
        };
        if (log == null) {
            plugin.getLogger().warning("[티켓] log-channel 을 찾지 못해 기록을 못 올렸어요. 기록 파일은 tickets 폴더에 남겨 둘게요.");
            keepFile(cid);
            finish.run();
            return;
        }
        EmbedBuilder eb = new EmbedBuilder()
                .setTitle("📁 티켓 기록")
                .setColor(0x6C5CE7)
                .addField("채널", MarkdownSanitizer.escape(ch.getName()), true)
                .addField("연 사람", MarkdownSanitizer.escape(opener), true)
                .addField("닫은 사람", MarkdownSanitizer.escape(e.getUser().getName()), true)
                .addField("닫은 시간", new SimpleDateFormat("yyyy-MM-dd HH:mm").format(new Date()), true);
        if (body.length == 0) eb.setDescription("(대화 내용 없음)");
        var action = log.sendMessageEmbeds(eb.build()).setAllowedMentions(List.of());
        if (body.length > 0) action = action.addFiles(FileUpload.fromData(body, ch.getName() + ".txt"));
        action.queue(ok -> finish.run(), err -> {
            plugin.getLogger().warning("[티켓] 로그 채널에 못 올렸어요: " + err.getMessage() + " · 기록 파일은 tickets 폴더에 남겨 둘게요.");
            keepFile(cid);
            finish.run();
        });
    }

    // ------------------------------------------------------------------ 대화 기록

    @Override
    public void onMessageReceived(MessageReceivedEvent e) {
        if (!e.isFromGuild() || !ourGuild(e.getGuild())) return;
        long cid = e.getChannel().getIdLong();
        if (!byChannel.containsKey(cid)) return;
        Message m = e.getMessage();
        String text = m.getContentRaw();
        if (text.length() > 1500) text = text.substring(0, 1500) + " ...(생략)";
        StringBuilder line = new StringBuilder();
        line.append('[').append(new SimpleDateFormat("MM-dd HH:mm").format(new Date())).append("] ")
                .append(e.getAuthor().getName()).append(e.getAuthor().isBot() ? " [봇]" : "").append(": ")
                .append(text.replace("\r", "").replace("\n", "\n    "));
        if (!m.getAttachments().isEmpty()) {
            line.append(" [첨부 ").append(m.getAttachments().size()).append("개]");
            for (Message.Attachment a : m.getAttachments()) line.append("\n    - ").append(a.getFileName()).append(" ").append(a.getUrl());
        }
        append(cid, line.append('\n').toString());
    }

    private File file(long cid) {
        return new File(dir, cid + ".log");
    }

    private synchronized void append(long cid, String line) {
        try {
            dir.mkdirs();
            File f = file(cid);
            int max = plugin.getConfig().getInt("ticket.max-log-lines", 3000);
            if (f.exists() && f.length() > (long) max * 200) return; // 너무 크면 그만 적어요
            Files.writeString(f.toPath(), line, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException ex) {
            plugin.getLogger().warning("[티켓] 기록 실패: " + ex.getMessage());
        }
    }

    private synchronized byte[] transcript(long cid) {
        try {
            File f = file(cid);
            return f.exists() ? Files.readAllBytes(f.toPath()) : new byte[0];
        } catch (IOException ex) {
            return new byte[0];
        }
    }

    private synchronized void keepFile(long cid) {
        File f = file(cid);
        if (f.exists()) f.renameTo(new File(dir, cid + "-closed-" + System.currentTimeMillis() + ".log"));
    }

    private void forget(long cid) {
        String[] info = byChannel.remove(cid);
        if (info != null) {
            try {
                byUser.remove(Long.parseLong(info[0]));
            } catch (NumberFormatException ignored) { }
        }
        byUser.values().removeIf(v -> v == cid);
        synchronized (this) {
            file(cid).delete();
        }
        save();
    }

    public void reset() {
        byUser.clear();
        byChannel.clear();
        cooldown.clear();
        save();
    }

    // ------------------------------------------------------------------ 저장

    public synchronized void load() {
        YamlConfiguration y = YamlConfiguration.loadConfiguration(new File(plugin.getDataFolder(), "tickets.yml"));
        ConfigurationSection s = y.getConfigurationSection("open");
        if (s == null) return;
        for (String k : s.getKeys(false)) {
            try {
                long cid = Long.parseLong(k);
                String uid = s.getString(k + ".user", "");
                byChannel.put(cid, new String[]{uid, s.getString(k + ".name", "?"), s.getString(k + ".at", "0")});
                byUser.put(Long.parseLong(uid), cid);
            } catch (NumberFormatException ignored) {
            }
        }
    }

    public synchronized void save() {
        YamlConfiguration y = new YamlConfiguration();
        for (Map.Entry<Long, String[]> en : byChannel.entrySet()) {
            String b = "open." + en.getKey() + ".";
            y.set(b + "user", en.getValue()[0]);
            y.set(b + "name", en.getValue()[1]);
            y.set(b + "at", en.getValue()[2]);
        }
        try {
            plugin.getDataFolder().mkdirs();
            y.save(new File(plugin.getDataFolder(), "tickets.yml"));
        } catch (IOException ex) {
            plugin.getLogger().warning("tickets.yml 저장 실패: " + ex.getMessage());
        }
    }
}
