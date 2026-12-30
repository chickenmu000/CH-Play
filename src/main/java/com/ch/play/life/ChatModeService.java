package com.ch.play.life;

import com.ch.play.CHPlay;
import com.ch.play.Net;
import com.ch.play.Text;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 채팅 모드 (마을 → 파티 → 전체) · 전체 채팅 확인
 *  /채팅모드 [마을|파티|전체|다음]  (모드 . 키 = 다음)
 *  전체 채팅 확인: 마을이나 파티가 있는 사람이 오랫동안 전체 채팅을 안 했거나,
 *  마지막 채팅이 마을 · 파티 채팅이었으면 한 번 물어봐요. → /채팅확인 전체|마을|파티|취소
 *  서버 → 클라: chm|village/party/all
 */
public final class ChatModeService implements Listener, TabExecutor {

    public enum Mode {
        VILLAGE("마을", "&a"), PARTY("파티", "&6"), ALL("전체", "&f");
        final String korean, color;
        Mode(String k, String c) { korean = k; color = c; }
    }

    private final CHPlay plugin;
    private final Map<UUID, Long> lastGlobal = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastOther = new ConcurrentHashMap<>();
    private final Map<UUID, String> pending = new ConcurrentHashMap<>();
    private final Map<UUID, Long> pendingAt = new ConcurrentHashMap<>();
    private final Set<UUID> bypass = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Mode> sent = new HashMap<>();

    public ChatModeService(CHPlay plugin) {
        this.plugin = plugin;
        Bukkit.getScheduler().runTaskTimer(plugin, this::syncAll, 40L, 20L);
    }

    // ------------------------------------------------------------------ 모드

    public Mode mode(UUID u) {
        if (plugin.villages() != null && plugin.villages().chatMode(u)) return Mode.VILLAGE;
        if (plugin.party() != null && plugin.party().chatMode(u)) return Mode.PARTY;
        return Mode.ALL;
    }

    private boolean available(Player p, Mode m) {
        return switch (m) {
            case VILLAGE -> plugin.villages() != null && plugin.villages().of(p.getUniqueId()) != null;
            case PARTY -> plugin.party() != null && plugin.party().of(p.getUniqueId()) != null;
            case ALL -> true;
        };
    }

    public void set(Player p, Mode m) {
        UUID u = p.getUniqueId();
        if (!available(p, m)) {
            plugin.msg(p, m == Mode.VILLAGE ? "&7마을이 없어요." : "&7파티가 없어요.");
            return;
        }
        if (plugin.villages() != null) plugin.villages().setChat(u, m == Mode.VILLAGE);
        if (plugin.party() != null) plugin.party().setChat(u, m == Mode.PARTY);
        if (m == Mode.ALL) lastGlobal.put(u, System.currentTimeMillis()); // 직접 골랐으니 바로 보내져요
        p.sendActionBar(Text.c(m.color + "● " + m.korean + " 채팅"));
        plugin.msg(p, m.color + m.korean + " 채팅" + "&7으로 바꿨어요." + (m == Mode.ALL ? "" : " &8(채팅이 " + m.korean + "에만 가요)"));
        p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 0.2f, m == Mode.ALL ? 1.0f : m == Mode.VILLAGE ? 1.3f : 1.6f);
        sync(p);
    }

    /** 마을 → 파티 → 전체 → 마을 (없는 건 건너뛰어요) */
    public void next(Player p) {
        Mode[] order = {Mode.VILLAGE, Mode.PARTY, Mode.ALL};
        Mode cur = mode(p.getUniqueId());
        int i = Arrays.asList(order).indexOf(cur);
        for (int k = 1; k <= 3; k++) {
            Mode m = order[(i + k) % 3];
            if (available(p, m)) {
                set(p, m);
                return;
            }
        }
    }

    private void sync(Player p) {
        if (!Net.modded(p)) return;
        Mode m = mode(p.getUniqueId());
        if (sent.get(p.getUniqueId()) == m) return;
        sent.put(p.getUniqueId(), m);
        Net.send(p, "chm|" + m.name().toLowerCase(Locale.ROOT));
    }

    private void syncAll() {
        for (Player p : Bukkit.getOnlinePlayers()) sync(p);
        long now = System.currentTimeMillis();
        pendingAt.entrySet().removeIf(en -> {
            if (now - en.getValue() < 60_000) return false;
            pending.remove(en.getKey());
            return true;
        });
    }

    // ------------------------------------------------------------------ 전체 채팅 확인

    private boolean confirmOn() { return plugin.getConfig().getBoolean("chat-confirm.enabled", true); }

    private long idleMs() { return plugin.getConfig().getLong("chat-confirm.idle-minutes", 10) * 60_000L; }

    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    public void onChat(AsyncChatEvent e) {
        Player p = e.getPlayer();
        UUID u = p.getUniqueId();
        if (bypass.remove(u)) return;
        if (!confirmOn()) return;
        if (mode(u) != Mode.ALL) return;
        if (!available(p, Mode.VILLAGE) && !available(p, Mode.PARTY)) return;
        long now = System.currentTimeMillis();
        long lg = lastGlobal.getOrDefault(u, 0L), lo = lastOther.getOrDefault(u, 0L);
        if (now - lg <= idleMs() && lo <= lg) return;
        String msg = PlainTextComponentSerializer.plainText().serialize(e.message());
        e.setCancelled(true);
        pending.put(u, msg);
        pendingAt.put(u, now);
        Bukkit.getScheduler().runTask(plugin, () -> ask(p, msg));
    }

    private void ask(Player p, String msg) {
        if (!p.isOnline()) return;
        boolean v = available(p, Mode.VILLAGE), pt = available(p, Mode.PARTY);
        String shown = msg.length() > 40 ? msg.substring(0, 40) + "…" : msg;
        Component line = Text.c("&e⚠ 전체 채팅으로 보낼까요? &7\"" ).append(Component.text(shown)).append(Text.c("&7\"\n"))
                .append(btn("&f[전체로 보내기]", "/채팅확인 전체", "&7모든 사람에게 보내요"));
        if (v) line = line.append(Text.c(" ")).append(btn("&a[마을로]", "/채팅확인 마을", "&7마을 사람에게만 보내고 마을 채팅으로 바꿔요"));
        if (pt) line = line.append(Text.c(" ")).append(btn("&6[파티로]", "/채팅확인 파티", "&7파티원에게만 보내고 파티 채팅으로 바꿔요"));
        line = line.append(Text.c(" ")).append(btn("&8[취소]", "/채팅확인 취소", "&7보내지 않아요"));
        p.sendMessage(line);
        p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.2f, 1.2f);
    }

    private static Component btn(String label, String cmd, String hover) {
        return Text.c(label).clickEvent(ClickEvent.runCommand(cmd)).hoverEvent(HoverEvent.showText(Text.c(hover)));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onChatDone(AsyncChatEvent e) {
        UUID u = e.getPlayer().getUniqueId();
        if (!e.isCancelled()) lastGlobal.put(u, System.currentTimeMillis());
        else if (mode(u) != Mode.ALL) lastOther.put(u, System.currentTimeMillis());
    }

    /** /마을채팅 <말> · /파티채팅 <말> 로 한 번만 보낸 것도 기억 */
    public void usedOther(UUID u) {
        lastOther.put(u, System.currentTimeMillis());
    }

    private void confirm(Player p, String what) {
        UUID u = p.getUniqueId();
        String msg = pending.remove(u);
        pendingAt.remove(u);
        if (msg == null) {
            plugin.msg(p, "&7보낼 채팅이 없어요. (1분이 지나면 없어져요)");
            return;
        }
        switch (what) {
            case "전체" -> {
                lastGlobal.put(u, System.currentTimeMillis());
                bypass.add(u);
                p.chat(msg);
                bypass.remove(u);
            }
            case "마을" -> {
                if (!available(p, Mode.VILLAGE)) {
                    plugin.msg(p, "&7마을이 없어요.");
                    return;
                }
                set(p, Mode.VILLAGE);
                plugin.villages().villageChat(p, msg);
            }
            case "파티" -> {
                if (!available(p, Mode.PARTY)) {
                    plugin.msg(p, "&7파티가 없어요.");
                    return;
                }
                set(p, Mode.PARTY);
                plugin.party().partyChat(p, msg);
            }
            default -> plugin.msg(p, "&7보내지 않았어요.");
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        sent.remove(e.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID u = e.getPlayer().getUniqueId();
        sent.remove(u);
        pending.remove(u);
        pendingAt.remove(u);
        lastGlobal.remove(u);
        lastOther.remove(u);
    }

    // ------------------------------------------------------------------ 명령어

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (!(s instanceof Player p)) return true;
        String arg = a.length > 0 ? a[0] : "";
        if (cmd.getName().equals("채팅확인")) {
            confirm(p, arg);
            return true;
        }
        switch (arg) {
            case "마을" -> set(p, Mode.VILLAGE);
            case "파티" -> set(p, Mode.PARTY);
            case "전체" -> set(p, Mode.ALL);
            case "", "다음" -> next(p);
            default -> plugin.msg(p, "&7/채팅모드 [마을|파티|전체|다음]");
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        if (a.length != 1) return List.of();
        return cmd.getName().equals("채팅확인") ? List.of("전체", "마을", "파티", "취소") : List.of("마을", "파티", "전체", "다음");
    }
}
