package com.ch.discord;

import com.destroystokyo.paper.profile.PlayerProfile;
import net.dv8tion.jda.api.entities.Guild;
import net.dv8tion.jda.api.entities.Member;
import net.dv8tion.jda.api.events.interaction.ModalInteractionEvent;
import net.dv8tion.jda.api.events.interaction.component.ButtonInteractionEvent;
import net.dv8tion.jda.api.hooks.ListenerAdapter;
import net.dv8tion.jda.api.interactions.components.ActionRow;
import net.dv8tion.jda.api.interactions.components.text.TextInput;
import net.dv8tion.jda.api.interactions.components.text.TextInputStyle;
import net.dv8tion.jda.api.interactions.modals.Modal;
import net.dv8tion.jda.api.interactions.modals.ModalMapping;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.io.IOException;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * 디스코드 입장 등록
 *  - 등록 버튼 → 별명 · 마인크래프트 닉네임 입력 → 화이트리스트 추가 + 디스코드 별명 "별명 / 마크닉" + 게임 별명(CH-RPGcore)
 *  - 다시 등록하면 바뀐 내용으로 (예전 마크닉은 화이트리스트에서 빠져요). 디스코드 1명 = 마크 계정 1개
 *  - registrations.yml: 디스코드ID → mc 이름 · uuid · 별명
 */
public final class Register extends ListenerAdapter {

    public static final String OPEN = "ch_register_open";
    private static final String MODAL = "ch_register_modal";
    private static final Pattern MC = Pattern.compile("[A-Za-z0-9_]{3,16}");

    record Reg(String mc, UUID uuid, String nick) {}

    private final DiscordPlugin plugin;
    private final File file;
    private final Map<String, Reg> regs = new ConcurrentHashMap<>();
    /** 처리 중인 디스코드 ID (두 번 눌러서 겹치는 것 막기) */
    private final Set<String> busy = ConcurrentHashMap.newKeySet();

    public Register(DiscordPlugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "registrations.yml");
    }

    public void load() {
        regs.clear();
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        for (String id : y.getKeys(false)) {
            ConfigurationSection s = y.getConfigurationSection(id);
            if (s == null) continue;
            try {
                regs.put(id, new Reg(s.getString("mc", ""), UUID.fromString(s.getString("uuid", "")), s.getString("nick", "")));
            } catch (IllegalArgumentException ignored) {
            }
        }
    }

    private synchronized void save() {
        YamlConfiguration y = new YamlConfiguration();
        for (Map.Entry<String, Reg> e : regs.entrySet()) {
            y.set(e.getKey() + ".mc", e.getValue().mc());
            y.set(e.getKey() + ".uuid", e.getValue().uuid().toString());
            y.set(e.getKey() + ".nick", e.getValue().nick());
        }
        try {
            y.save(file);
        } catch (IOException ex) {
            plugin.getLogger().warning("registrations.yml 저장 실패: " + ex.getMessage());
        }
    }

    public int count() {
        return regs.size();
    }

    /** 디스코드 별명: "별명 / 마크닉" (32자 넘으면 별명을 줄여요) */
    static String discordName(String nick, String mc) {
        String tail = " / " + mc;
        int room = 32 - tail.length();
        String n = nick.length() > room ? nick.substring(0, Math.max(1, room)) : nick;
        return n + tail;
    }

    // ------------------------------------------------------------------ 버튼 · 입력창

    @Override
    public void onButtonInteraction(ButtonInteractionEvent e) {
        if (!e.getComponentId().equals(OPEN)) return;
        Guild g = plugin.guild();
        if (g == null || e.getGuild() == null || !g.getId().equals(e.getGuild().getId())) {
            e.reply("이 서버에서는 쓸 수 없어요.").setEphemeral(true).queue();
            return;
        }
        Reg old = regs.get(e.getUser().getId());
        TextInput nick = TextInput.create("nick", "별명 (한글 2~8글자, 게임 · 디스코드에 보여요)", TextInputStyle.SHORT)
                .setMinLength(1).setMaxLength(16).setRequired(true)
                .setPlaceholder("예: 치킨무")
                .setValue(old == null || old.nick().isEmpty() ? null : old.nick())
                .build();
        TextInput mc = TextInput.create("mc", "마인크래프트 닉네임 (영어 · 숫자 · _)", TextInputStyle.SHORT)
                .setMinLength(3).setMaxLength(16).setRequired(true)
                .setPlaceholder("예: chickenmu")
                .setValue(old == null ? null : old.mc())
                .build();
        e.replyModal(Modal.create(MODAL, old == null ? "치킨월드 입장 등록" : "입장 등록 바꾸기")
                .addComponents(ActionRow.of(nick), ActionRow.of(mc)).build()).queue();
    }

    @Override
    public void onModalInteraction(ModalInteractionEvent e) {
        if (!e.getModalId().equals(MODAL)) return;
        Member member = e.getMember();
        if (member == null || e.getGuild() == null) {
            e.reply("서버 안에서 해 주세요.").setEphemeral(true).queue();
            return;
        }
        String did = e.getUser().getId();
        ModalMapping mn = e.getValue("nick"), mm = e.getValue("mc");
        String nick = mn == null ? "" : mn.getAsString().trim();
        String mc = mm == null ? "" : mm.getAsString().trim();
        if (!MC.matcher(mc).matches()) {
            e.reply("❌ 마인크래프트 닉네임은 영어 · 숫자 · _ 로 3~16글자예요.").setEphemeral(true).queue();
            return;
        }
        for (Map.Entry<String, Reg> en : regs.entrySet()) {
            if (!en.getKey().equals(did) && en.getValue().mc().equalsIgnoreCase(mc)) {
                e.reply("❌ **" + mc + "** 은(는) 이미 다른 사람이 등록했어요. 본인 계정이면 관리자에게 티켓으로 문의해 주세요.").setEphemeral(true).queue();
                return;
            }
        }
        if (!busy.add(did)) {
            e.reply("처리 중이에요. 잠시만 기다려 주세요.").setEphemeral(true).queue();
            return;
        }
        e.deferReply(true).queue();
        if (!nick.matches("[가-힣]{1,16}")) {
            busy.remove(did);
            e.getHook().sendMessage("❌ 별명은 한글만 쓸 수 있어요. (띄어쓰기 · 숫자 · 영어 · 특수문자 X)").setEphemeral(true).queue();
            return;
        }
        // 1) 마크 계정 찾기 (느릴 수 있어서 따로) → 2) 서버 스레드에서 별명 검사 · 화이트리스트
        CompletableFuture.supplyAsync(() -> {
            PlayerProfile pr = Bukkit.createProfile(mc);
            if (!pr.complete(false) || pr.getId() == null) throw new Fail("❌ **" + mc + "** 마인크래프트 계정을 못 찾았어요. 철자를 확인해 주세요.");
            return pr;
        }).thenCompose(pr -> call(() -> {
            // 3) 서버 스레드: 화이트리스트 · 게임 별명
            UUID uuid = pr.getId();
            String name = pr.getName() == null ? mc : pr.getName();
            for (Map.Entry<String, Reg> en : regs.entrySet()) {
                if (!en.getKey().equals(did) && en.getValue().uuid().equals(uuid))
                    throw new Fail("❌ **" + name + "** 은(는) 이미 다른 사람이 등록했어요.");
            }
            String err = nickError(nick, uuid);
            if (err != null) throw new Fail("❌ " + err);
            Reg old = regs.get(did);
            if (old != null && !old.uuid().equals(uuid)) {
                OfflinePlayer op = Bukkit.getOfflinePlayer(old.uuid());
                if (!op.isOp()) op.setWhitelisted(false);
            }
            Bukkit.getOfflinePlayer(uuid).setWhitelisted(true);
            boolean nickOk = setGameNick(uuid, name, nick);
            regs.put(did, new Reg(name, uuid, nick));
            save();
            plugin.getLogger().info("[등록] " + e.getUser().getName() + " → " + name + " (" + nick + ")" + (old != null ? " (다시 등록, 예전 " + old.mc() + ")" : ""));
            return new Object[]{name, nickOk, old};
        })).whenComplete((res, ex) -> {
            busy.remove(did);
            if (ex != null) {
                Throwable c = ex instanceof java.util.concurrent.CompletionException && ex.getCause() != null ? ex.getCause() : ex;
                String msg = c instanceof Fail f ? f.getMessage() : "❌ 등록 중 오류가 났어요. 잠시 뒤 다시 해 주세요.";
                if (!(c instanceof Fail)) plugin.getLogger().warning("[등록] 오류: " + c);
                e.getHook().sendMessage(msg).setEphemeral(true).queue();
                return;
            }
            String name = (String) res[0];
            boolean nickOk = (Boolean) res[1];
            Reg old = (Reg) res[2];
            String dn = discordName(nick, name);
            String addr = plugin.getConfig().getString("register.address", "chickenmuu.kro.kr");
            StringBuilder sb = new StringBuilder();
            sb.append(old == null ? "✅ 등록 완료! 이제 서버에 들어올 수 있어요.\n" : "✅ 등록을 바꿨어요.\n");
            sb.append("> 마인크래프트: **").append(name).append("**\n> 별명: **").append(nick).append("**\n");
            if (!addr.isBlank()) sb.append("> 서버 주소: `").append(addr).append("`\n");
            if (old != null && !old.mc().equalsIgnoreCase(name)) sb.append("예전 계정 **").append(old.mc()).append("** 은(는) 화이트리스트에서 뺐어요.\n");
            if (!nickOk) sb.append("⚠️ 게임 별명은 못 넣었어요. 게임에서 `/별명 ").append(nick).append("` 으로 정해 주세요.\n");
            // 4) 디스코드 별명
            Guild g = e.getGuild();
            boolean owner = member.isOwner();
            if (owner || !g.getSelfMember().canInteract(member)) {
                sb.append("⚠️ 디스코드 별명은 봇이 바꿀 수 없어요 (서버 주인이거나 봇보다 높은 역할). 직접 `").append(dn).append("` 으로 바꿔 주세요.");
                e.getHook().sendMessage(sb.toString()).setEphemeral(true).queue();
                return;
            }
            g.modifyNickname(member, dn).queue(
                    ok -> e.getHook().sendMessage(sb + "디스코드 별명도 `" + dn + "` 으로 바꿨어요.").setEphemeral(true).queue(),
                    fail -> e.getHook().sendMessage(sb + "⚠️ 디스코드 별명을 못 바꿨어요. 봇에게 '별명 관리' 권한이 있는지 관리자에게 알려 주세요.").setEphemeral(true).queue());
        });
    }

    private static final class Fail extends RuntimeException {
        Fail(String m) {
            super(m, null, false, false);
        }
    }

    /** 서버 스레드에서 실행하고 결과 받기 */
    private <T> CompletableFuture<T> call(java.util.concurrent.Callable<T> c) {
        CompletableFuture<T> f = new CompletableFuture<>();
        Bukkit.getScheduler().runTask(plugin, () -> {
            try {
                f.complete(c.call());
            } catch (Throwable t) {
                f.completeExceptionally(t);
            }
        });
        return f;
    }

    // ------------------------------------------------------------------ CH-RPGcore 별명

    private Object social() {
        Plugin rpg = Bukkit.getPluginManager().getPlugin("CH-RPGcore");
        if (rpg == null || !rpg.isEnabled()) return null;
        try {
            return rpg.getClass().getMethod("social").invoke(rpg);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 별명 규칙 검사 (CH-RPGcore 없으면 한글 2~8글자만 확인). 문제 없으면 null */
    private String nickError(String nick, UUID self) {
        Object s = social();
        if (s != null) {
            try {
                Object r = s.getClass().getMethod("validateNick", String.class, UUID.class).invoke(s, nick, self);
                return r == null ? null : org.bukkit.ChatColor.stripColor(org.bukkit.ChatColor.translateAlternateColorCodes('&', (String) r));
            } catch (NoSuchMethodException ignored) {
            } catch (Throwable t) {
                plugin.getLogger().warning("[등록] 별명 검사 실패: " + t);
            }
        }
        if (!nick.matches("[가-힣]{2,8}")) return "별명은 한글 2~8글자예요. (띄어쓰기 · 숫자 · 영어 X)";
        return null;
    }

    private boolean setGameNick(UUID uuid, String name, String nick) {
        Object s = social();
        if (s == null) return false;
        try {
            Object r = s.getClass().getMethod("setNick", UUID.class, String.class, String.class).invoke(s, uuid, name, nick);
            return r == null;
        } catch (Throwable t) {
            plugin.getLogger().warning("[등록] 게임 별명 넣기 실패: " + t);
            return false;
        }
    }

    /** 관리자: 디스코드 ID 또는 마크닉으로 등록 지우기 (화이트리스트에서도 빼요). 지웠으면 그 마크닉 */
    public String remove(String key) {
        for (Map.Entry<String, Reg> en : regs.entrySet()) {
            if (en.getKey().equals(key) || en.getValue().mc().equalsIgnoreCase(key)) {
                regs.remove(en.getKey());
                save();
                OfflinePlayer op = Bukkit.getOfflinePlayer(en.getValue().uuid());
                if (!op.isOp()) op.setWhitelisted(false);
                return en.getValue().mc();
            }
        }
        return null;
    }

    /** 관리자: 마크닉 → 디스코드 ID */
    public String find(String key) {
        for (Map.Entry<String, Reg> en : regs.entrySet()) {
            if (en.getKey().equals(key) || en.getValue().mc().equalsIgnoreCase(key))
                return "디스코드 " + en.getKey() + " · 마크 " + en.getValue().mc() + " · 별명 " + en.getValue().nick();
        }
        return null;
    }
}
