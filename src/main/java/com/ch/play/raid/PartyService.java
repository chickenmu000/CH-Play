package com.ch.play.raid;

import com.ch.play.CHPlay;
import com.ch.play.Text;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.*;

/**
 * 파티 (최대 4명)
 *  /파티 초대 <이름> · 수락 · 거절 · 나가기 · 추방 <이름> · 위임 <이름> · /파티 (목록)
 *  플레이어 메뉴(휠 클릭) → 파티 초대 · 레이드 밖에서도 파티원 체력 (클라: party_hud|이름~체력%~직업~상태;..)
 *  접속을 끊으면 파티에서 빠져요.
 */
public final class PartyService implements Listener, TabExecutor {

    public static final int MAX = 4;

    public static final class Party {
        UUID leader;
        final List<UUID> members = new ArrayList<>();

        public UUID leader() { return leader; }

        public List<UUID> members() { return Collections.unmodifiableList(members); }

        public List<Player> online() {
            List<Player> l = new ArrayList<>();
            for (UUID u : members) {
                Player p = Bukkit.getPlayer(u);
                if (p != null) l.add(p);
            }
            return l;
        }
    }

    private final CHPlay plugin;
    private final Map<UUID, Party> byPlayer = new HashMap<>();
    /** 초대받은 사람 → (초대한 파티의 파티장, 시각) */
    private final Map<UUID, UUID> invites = new HashMap<>();
    private final Map<UUID, Long> inviteAt = new HashMap<>();

    public PartyService(CHPlay plugin) {
        this.plugin = plugin;
        Bukkit.getScheduler().runTaskTimer(plugin, this::hud, 40L, 10L);
    }

    /** 레이드 밖 파티원 체력바: 0 보통 · 1 쓰러짐 · 3 다른 월드 */
    private void hud() {
        Set<Party> seen = new HashSet<>(byPlayer.values());
        for (Party party : seen) {
            List<Player> on = party.online();
            if (party.members.size() < 2) continue;
            for (Player viewer : on) {
                if (plugin.raids() != null && plugin.raids().inRaid(viewer.getUniqueId())) continue;
                if (!com.ch.play.Net.modded(viewer)) continue;
                StringJoiner ms = new StringJoiner(";");
                for (UUID u : party.members) {
                    Player m = Bukkit.getPlayer(u);
                    if (m == null) continue;
                    int state = m.isDead() ? 1 : m.getWorld() != viewer.getWorld() ? 3 : 0;
                    int pct = 0;
                    if (state != 1) {
                        var a = m.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH);
                        pct = (int) Math.round(m.getHealth() * 100 / (a == null ? 20 : a.getValue()));
                    }
                    String nm = m.getName().replace("|", "/").replace(";", "").replace("~", "");
                    ms.add(nm + "~" + pct + "~" + RaidService.job(m) + "~" + state);
                }
                com.ch.play.Net.send(viewer, "party_hud|" + ms);
            }
        }
    }

    public Party of(UUID id) {
        return byPlayer.get(id);
    }

    private void changed(Party p) {
        if (plugin.raids() != null) plugin.raids().partyChanged(p);
        sync(p);
    }

    /** 클라 모드에 파티원 목록 (스킬 이펙트 설정 "파티원은 항상 보이기"용): party|uuid,uuid */
    private void sync(Party p) {
        StringJoiner j = new StringJoiner(",");
        for (UUID u : p.members) j.add(u.toString());
        for (UUID u : p.members) {
            Player pl = Bukkit.getPlayer(u);
            if (pl != null) com.ch.play.Net.send(pl, "party|" + j);
        }
    }

    private void tell(Party party, String msg) {
        for (Player p : party.online()) plugin.msg(p, msg);
    }

    private static String name(UUID id) {
        String n = Bukkit.getOfflinePlayer(id).getName();
        return n == null ? "?" : n;
    }

    // ------------------------------------------------------------------ 파티 채팅

    private final Set<UUID> chatOn = java.util.concurrent.ConcurrentHashMap.newKeySet();

    public void quitChat(UUID u) {
        chatOn.remove(u);
    }

    public boolean chatMode(UUID u) {
        return chatOn.contains(u);
    }

    /** 채팅 모드 켜기 (단축키 · /채팅모드) */
    public void setChat(UUID u, boolean on) {
        if (on) chatOn.add(u);
        else chatOn.remove(u);
    }

    public void toggleChat(Player p) {
        if (byPlayer.get(p.getUniqueId()) == null) {
            plugin.msg(p, "&7파티가 없어요. &f/파티 초대 <닉>");
            return;
        }
        if (chatOn.remove(p.getUniqueId())) plugin.msg(p, "&7파티 채팅을 껐어요. 이제 전체 채팅이에요.");
        else {
            chatOn.add(p.getUniqueId());
            if (plugin.villages() != null) plugin.villages().quitChat(p.getUniqueId());
            plugin.msg(p, "&6파티 채팅을 켰어요. &7이제 채팅이 파티원에게만 가요. (끄기: /파티채팅)");
        }
    }

    /** 파티원에게만 보내기 (메인 스레드) */
    public void partyChat(Player p, String msg) {
        Party party = byPlayer.get(p.getUniqueId());
        if (party == null) {
            chatOn.remove(p.getUniqueId());
            plugin.msg(p, "&7파티가 없어서 파티 채팅을 껐어요.");
            return;
        }
        Component line = Text.c("&6[파티] " + (party.leader.equals(p.getUniqueId()) ? "&e★ " : ""))
                .append(plugin.playerMenu().chatName(p, "&f"))
                .append(Text.c("&7: "))
                .append(Component.text(msg, net.kyori.adventure.text.format.NamedTextColor.WHITE));
        for (Player o : party.online()) o.sendMessage(line);
        if (plugin.chatMode() != null) plugin.chatMode().usedOther(p.getUniqueId());
        Bukkit.getConsoleSender().sendMessage(line);
    }

    @EventHandler(priority = org.bukkit.event.EventPriority.LOW, ignoreCancelled = true)
    public void onChat(io.papermc.paper.event.player.AsyncChatEvent e) {
        Player p = e.getPlayer();
        if (!chatOn.contains(p.getUniqueId())) return;
        String msg = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(e.message());
        e.setCancelled(true);
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (p.isOnline()) partyChat(p, msg);
        });
    }

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (!(s instanceof Player p)) return true;
        UUID me = p.getUniqueId();
        Party party = byPlayer.get(me);
        if (cmd.getName().equals("파티채팅")) {
            if (a.length == 0) toggleChat(p);
            else if (party == null) plugin.msg(p, "&7파티가 없어요.");
            else partyChat(p, String.join(" ", a));
            return true;
        }
        String sub = a.length == 0 ? "" : a[0];
        switch (sub) {
            case "채팅" -> {
                if (a.length < 2) toggleChat(p);
                else if (party == null) plugin.msg(p, "&7파티가 없어요.");
                else partyChat(p, String.join(" ", Arrays.copyOfRange(a, 1, a.length)));
            }
            case "초대" -> {
                if (a.length < 2) {
                    plugin.msg(p, "&7/파티 초대 <이름>");
                    return true;
                }
                invite(p, Bukkit.getPlayer(a[1]));
            }
            case "이동수락" -> {
                if (plugin.portal() != null) plugin.portal().acceptFollow(p);
            }
            case "이동거절" -> {
                if (plugin.portal() != null) plugin.portal().declineFollow(p);
            }
            case "수락" -> {
                UUID from = invites.remove(me);
                Long at = inviteAt.remove(me);
                if (from == null || at == null || System.currentTimeMillis() - at > 60000) {
                    plugin.msg(p, "&c받은 초대가 없어요.");
                    return true;
                }
                if (party != null) {
                    plugin.msg(p, "&c이미 파티에 있어요. 먼저 /파티 나가기");
                    return true;
                }
                Party target = byPlayer.get(from);
                if (target == null || target.members.size() >= MAX) {
                    plugin.msg(p, "&c그 파티에 들어갈 수 없어요.");
                    return true;
                }
                if (plugin.raids() != null && plugin.raids().inRaid(from)) {
                    plugin.msg(p, "&c그 파티는 지금 레이드 중이에요.");
                    return true;
                }
                target.members.add(me);
                byPlayer.put(me, target);
                tell(target, "&6[파티] &f" + p.getName() + "&a님이 들어왔어요. &7(" + target.members.size() + "/" + MAX + ")");
                changed(target);
            }
            case "거절" -> {
                UUID from = invites.remove(me);
                inviteAt.remove(me);
                if (from != null) {
                    Player f = Bukkit.getPlayer(from);
                    if (f != null) plugin.msg(f, "&7" + p.getName() + "님이 초대를 거절했어요.");
                }
                plugin.msg(p, "&7초대를 거절했어요.");
            }
            case "나가기" -> {
                if (party == null) {
                    plugin.msg(p, "&7파티에 있지 않아요.");
                    return true;
                }
                leave(p.getUniqueId());
                plugin.msg(p, "&7파티에서 나왔어요.");
            }
            case "추방" -> {
                if (party == null || !party.leader.equals(me) || a.length < 2) {
                    plugin.msg(p, "&c파티장만 추방할 수 있어요. /파티 추방 <이름>");
                    return true;
                }
                UUID t = null;
                for (UUID u : party.members) if (name(u).equalsIgnoreCase(a[1])) t = u;
                if (t == null || t.equals(me)) {
                    plugin.msg(p, "&c파티에 그런 사람이 없어요.");
                    return true;
                }
                if (plugin.raids() != null && plugin.raids().inRaid(me)) {
                    plugin.msg(p, "&c레이드 중에는 추방할 수 없어요.");
                    return true;
                }
                Player tp = Bukkit.getPlayer(t);
                leave(t);
                if (tp != null) plugin.msg(tp, "&c파티에서 추방됐어요.");
            }
            case "위임" -> {
                if (party == null || !party.leader.equals(me) || a.length < 2) {
                    plugin.msg(p, "&c파티장만 넘길 수 있어요. /파티 위임 <이름>");
                    return true;
                }
                for (UUID u : party.members)
                    if (name(u).equalsIgnoreCase(a[1])) {
                        party.leader = u;
                        tell(party, "&6[파티] &f" + name(u) + "&e님이 파티장이 됐어요.");
                        changed(party);
                        return true;
                    }
                plugin.msg(p, "&c파티에 그런 사람이 없어요.");
            }
            default -> {
                if (party == null) {
                    plugin.msg(p, "&7파티가 없어요. &e/파티 초대 <이름> &7으로 만들어요.");
                    plugin.msg(p, "&7/파티 수락 · 거절 · 나가기 · 추방 <이름> · 위임 <이름>");
                    return true;
                }
                plugin.msg(p, "&6[파티] &7(" + party.members.size() + "/" + MAX + ")");
                for (UUID u : party.members)
                    plugin.msg(p, (party.leader.equals(u) ? " &e★ " : " &7· ") + "&f" + name(u) + (Bukkit.getPlayer(u) == null ? " &8(오프라인)" : ""));
            }
        }
        return true;
    }

    /** 파티 초대 (/파티 초대 · 플레이어 메뉴 휠 클릭). 보냈으면 true */
    public boolean invite(Player p, Player t) {
        UUID me = p.getUniqueId();
        Party party = byPlayer.get(me);
        if (t == null || t == p) {
            plugin.msg(p, "&c그 사람을 찾을 수 없어요.");
            return false;
        }
        if (party != null && !party.leader.equals(me)) {
            plugin.msg(p, "&c파티장만 초대할 수 있어요.");
            return false;
        }
        if (party != null && party.members.size() >= MAX) {
            plugin.msg(p, "&c파티는 최대 " + MAX + "명이에요.");
            return false;
        }
        if (byPlayer.containsKey(t.getUniqueId())) {
            plugin.msg(p, "&c" + t.getName() + "님은 이미 다른 파티에 있어요.");
            return false;
        }
        if (plugin.raids() != null && plugin.raids().inRaid(me)) {
            plugin.msg(p, "&c레이드 중에는 초대할 수 없어요.");
            return false;
        }
        if (party == null) {
            party = new Party();
            party.leader = me;
            party.members.add(me);
            byPlayer.put(me, party);
        }
        invites.put(t.getUniqueId(), me);
        inviteAt.put(t.getUniqueId(), System.currentTimeMillis());
        plugin.msg(p, "&a" + t.getName() + "님을 파티에 초대했어요.");
        t.sendMessage(Text.c("&6[파티] &f" + p.getName() + "&e님이 파티에 초대했어요. ")
                .append(Text.c("&a&l[수락]").clickEvent(ClickEvent.runCommand("/파티 수락")))
                .append(Component.text(" "))
                .append(Text.c("&c&l[거절]").clickEvent(ClickEvent.runCommand("/파티 거절"))));
        t.playSound(t.getLocation(), org.bukkit.Sound.BLOCK_NOTE_BLOCK_PLING, 0.2f, 1.5f);
        return true;
    }

    /** 파티에서 빼기 (파티장이 나가면 다음 사람이 파티장, 1명 남으면 해산) */
    public void leave(UUID id) {
        chatOn.remove(id);
        Party party = byPlayer.remove(id);
        if (party == null) return;
        party.members.remove(id);
        Player gone = Bukkit.getPlayer(id);
        if (gone != null) com.ch.play.Net.send(gone, "party|");
        if (plugin.raids() != null) plugin.raids().leftParty(id);
        if (party.members.size() <= 1) {
            for (UUID u : party.members) {
                byPlayer.remove(u);
                chatOn.remove(u);
                Player p = Bukkit.getPlayer(u);
                if (p != null) {
                    plugin.msg(p, "&7파티원이 없어서 파티가 해산됐어요.");
                    com.ch.play.Net.send(p, "party|");
                }
            }
            party.members.clear();
            changed(party);
            return;
        }
        if (party.leader.equals(id)) party.leader = party.members.get(0);
        tell(party, "&6[파티] &f" + name(id) + "&7님이 나갔어요. &7(" + party.members.size() + "/" + MAX + ")");
        changed(party);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        invites.remove(id);
        inviteAt.remove(id);
        // 레이드 중이면 레이드가 먼저 처리해요
        if (plugin.raids() != null && plugin.raids().inRaid(id)) return;
        leave(id);
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        List<String> out = new ArrayList<>();
        if (a.length == 1) out.addAll(List.of("초대", "수락", "거절", "나가기", "추방", "위임", "채팅"));
        else if (a.length == 2) Bukkit.getOnlinePlayers().forEach(p -> out.add(p.getName()));
        return out;
    }
}
