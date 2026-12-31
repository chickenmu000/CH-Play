package com.ch.discord;

import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.JDABuilder;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.channel.concrete.TextChannel;
import net.dv8tion.jda.api.interactions.components.buttons.Button;
import net.dv8tion.jda.api.requests.GatewayIntent;
import net.dv8tion.jda.api.utils.cache.CacheFlag;
import org.bukkit.ChatColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.concurrent.TimeUnit;

/**
 * CH-Discord: 디스코드 티켓 · !정보 (DiSky 없이, 봇을 직접 켜요)
 */
public final class DiscordPlugin extends JavaPlugin {

    private volatile JDA jda;
    private Tickets tickets;
    private InfoCommand info;
    private Register register;

    public JDA jda() { return jda; }

    @Override
    public void onEnable() {
        saveDefaultConfig();
        tickets = new Tickets(this);
        tickets.load();
        info = new InfoCommand(this);
        register = new Register(this);
        register.load();
        connect();
    }

    @Override
    public void onDisable() {
        disconnect();
        if (tickets != null) tickets.save();
    }

    public String id(String path) {
        String s = getConfig().getString(path, "");
        return s == null ? "" : s.trim();
    }

    public Guild guild() {
        JDA j = jda;
        String g = id("guild");
        return j == null || g.isEmpty() ? null : j.getGuildById(g);
    }

    private void connect() {
        String token = id("token");
        if (token.isEmpty()) {
            getLogger().warning("config.yml 에 봇 토큰(token)이 없어서 디스코드 봇을 켜지 않았어요.");
            return;
        }
        if (id("guild").isEmpty()) {
            getLogger().warning("config.yml 에 guild(디스코드 서버 ID)가 없어요. 봇을 켜지 않았어요.");
            return;
        }
        // 봇 연결은 서버를 멈추지 않게 따로
        getServer().getScheduler().runTaskAsynchronously(this, () -> {
            try {
                JDA j = JDABuilder.createLight(token, GatewayIntent.GUILD_MESSAGES, GatewayIntent.MESSAGE_CONTENT)
                        .disableCache(CacheFlag.VOICE_STATE, CacheFlag.EMOJI, CacheFlag.STICKER, CacheFlag.SCHEDULED_EVENTS)
                        .addEventListeners(tickets, info, register)
                        .build();
                j.awaitReady();
                jda = j;
                if (j.getGuildById(id("guild")) == null)
                    getLogger().warning("봇이 guild " + id("guild") + " 에 없어요. 봇을 그 서버에 초대했는지 확인하세요.");
                getLogger().info("디스코드 봇 연결됨: " + j.getSelfUser().getName());
            } catch (net.dv8tion.jda.api.exceptions.InvalidTokenException e) {
                getLogger().severe("봇 토큰이 올바르지 않아요. config.yml 의 token 을 확인하세요.");
            } catch (IllegalStateException e) {
                getLogger().severe("디스코드 연결 실패: " + e.getMessage()
                        + " (개발자 포털 → Bot → MESSAGE CONTENT INTENT 를 켰는지 확인하세요)");
            } catch (Exception e) {
                getLogger().severe("디스코드 연결 실패: " + e.getClass().getSimpleName());
            }
        });
    }

    private void disconnect() {
        JDA j = jda;
        jda = null;
        if (j == null) return;
        j.shutdown();
        try {
            if (!j.awaitShutdown(5, TimeUnit.SECONDS)) j.shutdownNow();
        } catch (InterruptedException e) {
            j.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    private static String c(String s) {
        return ChatColor.translateAlternateColorCodes('&', s);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        switch (command.getName()) {
            case "티켓패널" -> {
                Guild g = guild();
                TextChannel ch = g == null ? null : g.getTextChannelById(id("ticket.panel-channel"));
                if (ch == null) {
                    sender.sendMessage(c("&c[티켓] 봇이 연결되지 않았거나 panel-channel ID 가 틀렸어요."));
                    return true;
                }
                ch.sendMessage("**문의가 있으신가요?**\n아래 버튼을 누르면 관리자와 1:1 채팅방이 만들어집니다.")
                        .setActionRow(Button.primary(Tickets.OPEN, "티켓 열기"))
                        .setAllowedMentions(java.util.List.of())
                        .queue(m -> sender.sendMessage(c("&a[티켓] 패널을 올렸어요.")),
                                e -> sender.sendMessage(c("&c[티켓] 패널을 못 올렸어요: 봇에게 그 채널 메시지 보내기 권한이 있는지 확인하세요.")));
            }
            case "티켓초기화" -> {
                tickets.reset();
                sender.sendMessage(c("&a[티켓] 티켓 기록을 모두 초기화했어요. &7(이미 열린 채널은 그대로예요)"));
            }
            case "디스코드공지" -> {
                String text = String.join(" ", args).trim();
                if (text.isEmpty()) {
                    sender.sendMessage(c("&7/디스코드공지 <글>"));
                    return true;
                }
                Guild g = guild();
                String cid = id("announce.channel");
                TextChannel ch = g == null || cid == null || cid.isEmpty() ? null : g.getTextChannelById(cid);
                if (ch == null) {
                    if (!(sender instanceof org.bukkit.command.ConsoleCommandSender))
                        sender.sendMessage(c("&c[디스코드] 봇이 연결되지 않았거나 announce.channel ID 가 비었거나 틀렸어요."));
                    return true;
                }
                if (text.length() > 1900) text = text.substring(0, 1900);
                ch.sendMessage(text)
                        .setAllowedMentions(java.util.List.of())
                        .queue(m -> { }, e -> getLogger().warning("디스코드 공지 실패: 봇에게 그 채널 메시지 보내기 권한이 있는지 확인하세요."));
            }
            case "등록패널" -> {
                Guild g = guild();
                TextChannel ch = g == null ? null : g.getTextChannelById(id("register.panel-channel"));
                if (ch == null) {
                    sender.sendMessage(c("&c[등록] 봇이 연결되지 않았거나 register.panel-channel ID 가 틀렸어요."));
                    return true;
                }
                ch.sendMessage("**🐔 치킨월드 입장 등록**\n아래 버튼을 누르고 **별명**과 **마인크래프트 닉네임**을 적으면 바로 서버에 들어올 수 있어요.\n"
                                + "디스코드 별명도 `별명 / 마크닉` 으로 바뀌어요. 바꾸고 싶으면 다시 누르면 돼요.")
                        .setActionRow(Button.success(Register.OPEN, "입장 등록하기"))
                        .setAllowedMentions(java.util.List.of())
                        .queue(m -> sender.sendMessage(c("&a[등록] 패널을 올렸어요.")),
                                e -> sender.sendMessage(c("&c[등록] 패널을 못 올렸어요: 봇에게 그 채널 메시지 보내기 권한이 있는지 확인하세요.")));
            }
            case "등록관리" -> {
                if (args.length < 2) {
                    sender.sendMessage(c("&7/등록관리 확인 <마크닉|디스코드ID> · /등록관리 삭제 <마크닉|디스코드ID> &8(화이트리스트에서도 빠져요) · 등록 수 " + register.count()));
                    return true;
                }
                if (args[0].equals("삭제")) {
                    String mc = register.remove(args[1]);
                    sender.sendMessage(c(mc == null ? "&c그런 등록이 없어요." : "&a" + mc + " 등록을 지우고 화이트리스트에서 뺐어요."));
                } else {
                    String r = register.find(args[1]);
                    sender.sendMessage(c(r == null ? "&c그런 등록이 없어요." : "&f" + r));
                }
            }
            case "디코리로드" -> {
                reloadConfig();
                disconnect();
                connect();
                sender.sendMessage(c("&a[디스코드] 설정을 다시 불러오고 봇을 다시 연결해요."));
            }
            default -> { }
        }
        return true;
    }
}
