package com.ch.play.life;

import com.ch.play.CHPlay;
import com.ch.play.Net;
import com.ch.play.Text;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import org.bukkit.*;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Display;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;

import java.io.File;
import java.util.*;

/**
 * 버스킹: 관리자가 정한 무대에서 악기 공연. 여러 명이 같이 할 수 있어요.
 *  /버스킹 시작 · 참여 · 나가기 · 끝 · 내보내기 <닉> · 박수 · 팁 <금액> · 구경 <무대>
 *  /버스킹관리 무대추가 <이름> · 무대삭제 <이름> · 무대목록
 *  - 최대 10분. 공연자 모두 30초 동안 연주를 안 하면 끝나요.
 *  - 관객: 무대 근처에서 30초 이상 들으면 박수 1번 (무료). 팁은 공연자끼리 나눠 받아요.
 *  - 끝나면 박수 10개마다 공연자 인기도 +1 (공연 한 번에 최대 +5)
 *  서버 → 클라: bk|무대|공연자들|남은초|관객|박수|팁|역할(0 관객 · 1 공연자 · 2 리더)|박수(0 아직 · 1 가능 · 2 침)|박수까지 남은초 · bk_off · bk_msg|글
 *  클라 → 서버: bk_clap · bk_tip|금액 · bk_end · bk_leave
 */
public final class BuskingService implements Listener, TabExecutor {

    record Stage(String name, Location at) {}

    final class Show {
        final Stage stage;
        UUID leader;
        final LinkedHashSet<UUID> members = new LinkedHashSet<>();
        final long started = System.currentTimeMillis();
        final long ends;
        final Set<UUID> clapped = new HashSet<>();
        final Map<UUID, Long> listenSince = new HashMap<>();
        final Set<UUID> buttonsSent = new HashSet<>();
        int claps;
        long tips;
        int maxAudience;
        TextDisplay board;

        Show(Stage stage, Player leader) {
            this.stage = stage;
            this.leader = leader.getUniqueId();
            this.members.add(leader.getUniqueId());
            this.ends = started + maxMinutes() * 60_000L;
        }

        long lastActive() {
            long t = started;
            for (UUID u : members) t = Math.max(t, plugin.music() == null ? 0 : plugin.music().lastPlayed(u));
            return t;
        }
    }

    private final CHPlay plugin;
    private final File file;
    private final Map<String, Stage> stages = new LinkedHashMap<>();
    private final Map<String, Show> shows = new HashMap<>();
    /** 공연 시작 쿨타임 (공지 도배 막기) */
    private final Map<UUID, Long> lastStart = new HashMap<>();
    /** 모드 화면을 받고 있던 사람 */
    private final Set<UUID> hud = new HashSet<>();

    public BuskingService(CHPlay plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "busking.yml");
        load();
        // 남아 있던 공연판 지우기
        for (World w : Bukkit.getWorlds())
            for (TextDisplay td : w.getEntitiesByClass(TextDisplay.class))
                if (td.getScoreboardTags().contains("ch_busking")) td.remove();
        Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, 20L);
    }

    private ConfigurationSection cfg() {
        ConfigurationSection c = plugin.getConfig().getConfigurationSection("busking");
        return c != null ? c : new YamlConfiguration();
    }

    private int maxMinutes() { return Math.max(1, cfg().getInt("max-minutes", 10)); }
    private int idleSeconds() { return Math.max(10, cfg().getInt("idle-seconds", 30)); }
    private double stageRadius() { return cfg().getDouble("stage-radius", 8); }
    private double audienceRadius() { return cfg().getDouble("audience-radius", 16); }
    private int maxMembers() { return Math.max(1, cfg().getInt("max-members", 4)); }
    private int listenSeconds() { return Math.max(0, cfg().getInt("listen-seconds", 30)); }
    private int clapsPerPop() { return Math.max(1, cfg().getInt("claps-per-popularity", 10)); }
    private int maxPop() { return Math.max(0, cfg().getInt("max-popularity", 5)); }

    // ------------------------------------------------------------------ 찾기

    private static boolean near(Location a, Location b, double r) {
        return a.getWorld() == b.getWorld() && a.distanceSquared(b) <= r * r;
    }

    private Stage stageAt(Location l) {
        Stage best = null;
        double bd = Double.MAX_VALUE;
        for (Stage s : stages.values()) {
            if (!near(l, s.at, stageRadius())) continue;
            double d = l.distanceSquared(s.at);
            if (d < bd) {
                bd = d;
                best = s;
            }
        }
        return best;
    }

    private Show showOf(UUID id) {
        for (Show s : shows.values()) if (s.members.contains(id)) return s;
        return null;
    }

    /** 관객으로 보고 있는 공연 (가장 가까운) */
    private Show watching(Player p) {
        Show best = null;
        double bd = Double.MAX_VALUE;
        for (Show s : shows.values()) {
            if (s.members.contains(p.getUniqueId()) || !near(p.getLocation(), s.stage.at, audienceRadius())) continue;
            double d = p.getLocation().distanceSquared(s.stage.at);
            if (d < bd) {
                bd = d;
                best = s;
            }
        }
        return best;
    }

    private String label(UUID id) {
        Player p = Bukkit.getPlayer(id);
        if (p != null && plugin.playerMenu() != null) return plugin.playerMenu().label(p);
        String n = Bukkit.getOfflinePlayer(id).getName();
        return n == null ? "?" : n;
    }

    private String names(Show s) {
        StringJoiner j = new StringJoiner(", ");
        for (UUID u : s.members) j.add(label(u));
        return j.toString();
    }

    private void tellMembers(Show s, String msg) {
        for (UUID u : s.members) {
            Player m = Bukkit.getPlayer(u);
            if (m != null) plugin.msg(m, msg);
        }
    }

    private void toast(Player p, String m) {
        if (Net.modded(p)) Net.send(p, "bk_msg|" + m.replace("|", "/"));
    }

    // ------------------------------------------------------------------ 시작 · 참여 · 끝

    public void start(Player p) {
        if (showOf(p.getUniqueId()) != null) {
            plugin.msg(p, "&7이미 공연 중이에요. &f/버스킹 끝");
            return;
        }
        Stage st = stageAt(p.getLocation());
        if (st == null) {
            plugin.msg(p, "&c버스킹 무대 위에서만 할 수 있어요. &7(/버스킹 무대)");
            return;
        }
        Show cur = shows.get(st.name);
        if (cur != null) {
            plugin.msg(p, "&7" + names(cur) + "님이 공연 중이에요. 같이 하려면 &f/버스킹 참여");
            return;
        }
        if (!MusicService.isInstrument(p.getInventory().getItemInMainHand())) {
            plugin.msg(p, "&c악기를 손에 들고 시작해 주세요.");
            return;
        }
        long cd = cfg().getLong("start-cooldown-minutes", 5) * 60_000L;
        Long last = lastStart.get(p.getUniqueId());
        if (last != null && System.currentTimeMillis() - last < cd) {
            long left = (cd - (System.currentTimeMillis() - last)) / 1000;
            plugin.msg(p, "&7다음 공연은 " + (left / 60) + "분 " + (left % 60) + "초 뒤에 할 수 있어요.");
            return;
        }
        lastStart.put(p.getUniqueId(), System.currentTimeMillis());
        Show s = new Show(st, p);
        shows.put(st.name, s);
        spawnBoard(s);
        plugin.msg(p, "&d♪ 버스킹을 시작했어요! &7최대 " + maxMinutes() + "분 · " + idleSeconds() + "초 동안 연주가 없으면 끝나요. 다른 사람은 &f/버스킹 참여&7로 같이 할 수 있어요.");
        Component line = Text.c("&d♪ &f" + label(p.getUniqueId()) + "&d님이 &f" + st.name + "&d에서 버스킹을 시작했어요! ")
                .append(Text.c("&a[구경 가기]").clickEvent(ClickEvent.runCommand("/버스킹 구경 " + st.name))
                        .hoverEvent(HoverEvent.showText(Text.c("&7무대 앞으로 가요"))));
        for (Player o : Bukkit.getOnlinePlayers()) if (o != p) o.sendMessage(line);
        p.getWorld().playSound(st.at, Sound.BLOCK_NOTE_BLOCK_CHIME, 0.2f, 1.4f);
        plugin.getLogger().info("[버스킹] " + p.getName() + " 시작 @ " + st.name);
    }

    public void join(Player p) {
        if (showOf(p.getUniqueId()) != null) {
            plugin.msg(p, "&7이미 공연 중이에요.");
            return;
        }
        Stage st = stageAt(p.getLocation());
        Show s = st == null ? null : shows.get(st.name);
        if (s == null) {
            plugin.msg(p, "&c공연 중인 무대 위에서 입력해 주세요.");
            return;
        }
        if (s.members.size() >= maxMembers()) {
            plugin.msg(p, "&c한 공연은 " + maxMembers() + "명까지예요.");
            return;
        }
        if (!MusicService.isInstrument(p.getInventory().getItemInMainHand())) {
            plugin.msg(p, "&c악기를 손에 들고 참여해 주세요.");
            return;
        }
        s.members.add(p.getUniqueId());
        s.listenSince.remove(p.getUniqueId());
        tellMembers(s, "&d♪ " + label(p.getUniqueId()) + "님이 공연에 함께해요! &7(" + s.members.size() + "명)");
    }

    public void leave(Player p) {
        Show s = showOf(p.getUniqueId());
        if (s == null) {
            plugin.msg(p, "&7공연 중이 아니에요.");
            return;
        }
        removeMember(s, p.getUniqueId(), "&7공연에서 빠졌어요.");
    }

    private void removeMember(Show s, UUID id, String why) {
        Player p = Bukkit.getPlayer(id);
        if (s.members.size() <= 1) {
            end(s, plain(why));
            return;
        }
        s.members.remove(id);
        if (p != null) {
            plugin.msg(p, why);
            off(p);
        }
        if (id.equals(s.leader)) {
            s.leader = s.members.iterator().next();
            tellMembers(s, "&7" + label(id) + "님이 빠져서 &f" + label(s.leader) + "&7님이 리더가 됐어요.");
        } else tellMembers(s, "&7" + label(id) + "님이 공연에서 빠졌어요.");
    }

    private static String plain(String s) {
        return s.replaceAll("(?i)&[0-9a-fk-or]", "").replace(".", "").trim();
    }

    public void kick(Player p, String name) {
        Show s = showOf(p.getUniqueId());
        if (s == null || !s.leader.equals(p.getUniqueId())) {
            plugin.msg(p, "&c공연 리더만 할 수 있어요.");
            return;
        }
        for (UUID u : new ArrayList<>(s.members)) {
            if (u.equals(p.getUniqueId())) continue;
            if (label(u).equalsIgnoreCase(name) || name.equalsIgnoreCase(Bukkit.getOfflinePlayer(u).getName())) {
                removeMember(s, u, "&c공연에서 빠지게 됐어요.");
                return;
            }
        }
        plugin.msg(p, "&c공연자 중에 그런 사람이 없어요.");
    }

    public void stop(Player p) {
        Show s = showOf(p.getUniqueId());
        if (s == null) {
            plugin.msg(p, "&7공연 중이 아니에요.");
            return;
        }
        if (!s.leader.equals(p.getUniqueId())) {
            leave(p);
            return;
        }
        end(s, null);
    }

    private void end(Show s, String reason) {
        if (shows.remove(s.stage.name) == null) return;
        if (s.board != null && s.board.isValid()) s.board.remove();
        long mins = Math.max(0, (System.currentTimeMillis() - s.started) / 60000);
        int pop = Math.min(maxPop(), s.claps / clapsPerPop());
        for (UUID u : s.members) {
            Player m = Bukkit.getPlayer(u);
            if (pop > 0 && plugin.popularity() != null) plugin.popularity().add(u, m == null ? null : m.getName(), pop);
            if (m == null) continue;
            plugin.msg(m, "&d♪ 공연 끝! " + (reason == null ? "" : "&7(" + reason + ") "));
            plugin.msg(m, "&7공연 시간 &f" + mins + "분 &7· 최대 관객 &f" + s.maxAudience + "명 &7· 박수 &f" + s.claps + "번 &7· 팁 &6" + Text.money(s.tips) + "원");
            if (pop > 0) plugin.msg(m, "&d♥ 인기도 +" + pop + " &7(박수 " + clapsPerPop() + "개마다 +1)");
            m.playSound(m.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.2f, 1.2f);
            off(m);
        }
        for (UUID u : new ArrayList<>(hud)) {
            Player o = Bukkit.getPlayer(u);
            if (o != null && watching(o) == null && showOf(u) == null) off(o);
        }
        if (s.claps > 0) {
            Component line = Text.c("&d♪ &f" + names(s) + "&d님의 버스킹이 끝났어요! &7박수 &f" + s.claps + "번");
            for (Player o : Bukkit.getOnlinePlayers()) if (near(o.getLocation(), s.stage.at, 64)) o.sendMessage(line);
        }
        plugin.getLogger().info("[버스킹] 끝 @ " + s.stage.name + " 박수 " + s.claps + " 팁 " + s.tips + " 공연자 " + names(s));
    }

    private void off(Player p) {
        if (hud.remove(p.getUniqueId()) && Net.modded(p)) Net.send(p, "bk_off");
    }

    // ------------------------------------------------------------------ 관객

    private boolean playedEnough(Player p) {
        int min = plugin.popularity() == null ? 30 : plugin.popularity().minPlayMinutes();
        return min <= 0 || p.getStatistic(Statistic.PLAY_ONE_MINUTE) / 20 / 60 >= min;
    }

    private long listened(Show s, Player p) {
        Long since = s.listenSince.get(p.getUniqueId());
        return since == null ? 0 : (System.currentTimeMillis() - since) / 1000;
    }

    public void clap(Player p) {
        Show s = watching(p);
        if (s == null) {
            if (showOf(p.getUniqueId()) != null) plugin.msg(p, "&7공연자는 박수를 칠 수 없어요.");
            else plugin.msg(p, "&7근처에 공연이 없어요.");
            return;
        }
        if (s.clapped.contains(p.getUniqueId())) {
            say(p, "&7이 공연에는 이미 박수를 쳤어요.");
            return;
        }
        long need = listenSeconds() - listened(s, p);
        if (need > 0) {
            say(p, "&7조금 더 들어 주세요. &f" + need + "초 &7뒤에 박수를 칠 수 있어요.");
            return;
        }
        if (!playedEnough(p)) {
            say(p, "&c서버에서 " + plugin.popularity().minPlayMinutes() + "분 이상 놀아야 박수를 칠 수 있어요.");
            return;
        }
        s.clapped.add(p.getUniqueId());
        s.claps++;
        say(p, "&d✋ 박수를 쳤어요!");
        World w = s.stage.at.getWorld();
        w.spawnParticle(Particle.HEART, s.stage.at.clone().add(0, 2.2, 0), 4, 0.8, 0.3, 0.8, 0);
        p.getWorld().playSound(p.getLocation(), Sound.ENTITY_PLAYER_ATTACK_WEAK, 0.2f, 1.6f);
        for (UUID u : s.members) {
            Player m = Bukkit.getPlayer(u);
            if (m != null) m.sendActionBar(Text.c("&d✋ " + label(p.getUniqueId()) + "님이 박수를 쳤어요! &7(" + s.claps + ")"));
        }
        updateBoard(s);
    }

    public void tip(Player p, long amount) {
        Show s = watching(p);
        if (s == null) {
            say(p, "&7근처에 공연이 없어요.");
            return;
        }
        long min = cfg().getLong("tip-min", 100), max = cfg().getLong("tip-max", 1_000_000);
        if (amount < min || amount > max) {
            say(p, "&c팁은 " + Text.money(min) + "~" + Text.money(max) + "원이에요.");
            return;
        }
        if (plugin.economy() == null || !plugin.economy().ok()) {
            say(p, "&c돈 기능이 꺼져 있어요.");
            return;
        }
        if (plugin.economy().balance(p) < amount) {
            say(p, "&c돈이 모자라요.");
            return;
        }
        List<Player> on = new ArrayList<>();
        for (UUID u : s.members) {
            Player m = Bukkit.getPlayer(u);
            if (m != null) on.add(m);
        }
        if (on.isEmpty()) return;
        if (!plugin.economy().withdraw(p, amount)) {
            say(p, "&c팁을 주지 못했어요.");
            return;
        }
        long each = amount / on.size(), rest = amount - each * on.size();
        for (int i = 0; i < on.size(); i++) {
            Player m = on.get(i);
            long give = each + (i == 0 ? rest : 0);
            if (give > 0) plugin.economy().deposit(m, give);
            plugin.msg(m, "&6✦ " + label(p.getUniqueId()) + "님이 팁을 줬어요! &f+" + Text.money(give) + "원"
                    + (on.size() > 1 ? " &7(" + Text.money(amount) + "원을 " + on.size() + "명이 나눠요)" : ""));
            m.playSound(m.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.2f, 1.4f);
        }
        s.tips += amount;
        say(p, "&6✦ " + Text.money(amount) + "원 팁을 줬어요!");
        s.stage.at.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, s.stage.at.clone().add(0, 2, 0), 10, 0.8, 0.4, 0.8, 0);
        plugin.getLogger().info("[버스킹 팁] " + p.getName() + " -> " + names(s) + " " + amount);
        updateBoard(s);
    }

    private void say(Player p, String m) {
        plugin.msg(p, m);
        toast(p, m);
    }

    /** 모드 없는 관객에게 채팅 버튼 */
    private void sendButtons(Player p, Show s) {
        Component c = Text.c("&d♪ " + names(s) + "님의 공연 ")
                .append(Text.c("&d[✋ 박수]").clickEvent(ClickEvent.runCommand("/버스킹 박수")).hoverEvent(HoverEvent.showText(Text.c("&7공연마다 1번 · 무료"))))
                .append(Text.c(" "))
                .append(Text.c("&6[✦ 1,000]").clickEvent(ClickEvent.runCommand("/버스킹 팁 1000")))
                .append(Text.c(" "))
                .append(Text.c("&6[✦ 10,000]").clickEvent(ClickEvent.runCommand("/버스킹 팁 10000")))
                .append(Text.c(" "))
                .append(Text.c("&6[✦ 직접]").clickEvent(ClickEvent.suggestCommand("/버스킹 팁 ")));
        p.sendMessage(c);
    }

    // ------------------------------------------------------------------ 1초마다

    private void tick() {
        long now = System.currentTimeMillis();
        for (Show s : new ArrayList<>(shows.values())) {
            if (s.stage.at.getWorld() == null) {
                end(s, null);
                continue;
            }
            // 공연자: 나갔거나 무대에서 멀어지면 빼요
            for (UUID u : new ArrayList<>(s.members)) {
                Player m = Bukkit.getPlayer(u);
                if (m == null) {
                    removeMember(s, u, "&7공연자가 나갔어요.");
                    continue;
                }
                if (!near(m.getLocation(), s.stage.at, stageRadius() + 4)) removeMember(s, u, "&7무대에서 멀어져서 공연에서 빠졌어요.");
            }
            if (!shows.containsValue(s)) continue;
            if (now >= s.ends) {
                end(s, maxMinutes() + "분이 다 됐어요");
                continue;
            }
            if (now - s.lastActive() > idleSeconds() * 1000L) {
                end(s, idleSeconds() + "초 동안 연주가 없었어요");
                continue;
            }
            // 관객
            Set<UUID> here = new HashSet<>();
            for (Player o : s.stage.at.getWorld().getPlayers()) {
                if (s.members.contains(o.getUniqueId()) || !near(o.getLocation(), s.stage.at, audienceRadius())) continue;
                if (o.getGameMode() == GameMode.SPECTATOR) continue;
                here.add(o.getUniqueId());
                s.listenSince.putIfAbsent(o.getUniqueId(), now);
                if (!Net.modded(o) && !s.clapped.contains(o.getUniqueId()) && listened(s, o) >= listenSeconds()
                        && s.buttonsSent.add(o.getUniqueId())) sendButtons(o, s);
            }
            s.listenSince.keySet().retainAll(here);
            s.maxAudience = Math.max(s.maxAudience, here.size());
            updateBoard(s);
            // 모드 화면
            long left = Math.max(0, (s.ends - now) / 1000);
            String base = String.join("|", "bk", s.stage.name.replace("|", "/"), names(s).replace("|", "/"), String.valueOf(left),
                    String.valueOf(here.size()), String.valueOf(s.claps), String.valueOf(s.tips));
            for (UUID u : s.members) {
                Player m = Bukkit.getPlayer(u);
                if (m == null || !Net.modded(m)) continue;
                hud.add(u);
                Net.send(m, base + "|" + (u.equals(s.leader) ? 2 : 1) + "|0|0");
            }
            for (UUID u : here) {
                Player o = Bukkit.getPlayer(u);
                if (o == null || !Net.modded(o) || watching(o) != s) continue;
                hud.add(u);
                long need = Math.max(0, listenSeconds() - listened(s, o));
                int clap = s.clapped.contains(u) ? 2 : need == 0 ? 1 : 0;
                Net.send(o, base + "|0|" + clap + "|" + need);
            }
        }
        // 공연을 벗어난 사람 화면 끄기
        for (UUID u : new ArrayList<>(hud)) {
            Player o = Bukkit.getPlayer(u);
            if (o == null) {
                hud.remove(u);
                continue;
            }
            if (showOf(u) == null && watching(o) == null) off(o);
        }
    }

    // ------------------------------------------------------------------ 공연판

    private void spawnBoard(Show s) {
        Location at = s.stage.at.clone().add(0, 3.2, 0);
        s.board = at.getWorld().spawn(at, TextDisplay.class, d -> {
            d.setBillboard(Display.Billboard.CENTER);
            d.setAlignment(TextDisplay.TextAlignment.CENTER);
            d.setBackgroundColor(Color.fromARGB(0x90, 0x14, 0x10, 0x20));
            d.setShadowed(true);
            d.setPersistent(false);
            d.addScoreboardTag("ch_busking");
        });
        updateBoard(s);
    }

    private void updateBoard(Show s) {
        if (s.board == null || !s.board.isValid()) return;
        long left = Math.max(0, (s.ends - System.currentTimeMillis()) / 1000);
        s.board.text(Text.c("&d♪ 버스킹 ♪\n&f" + names(s) + "\n&7남은 시간 &f" + (left / 60) + ":" + String.format("%02d", left % 60)
                + " &7· 관객 &f" + s.listenSince.size() + "\n&d✋ " + s.claps + "  &6✦ " + Text.money(s.tips) + "원"));
    }

    // ------------------------------------------------------------------ 모드

    public void onMessage(Player p, String text) {
        String[] a = text.split("\\|");
        switch (a[0]) {
            case "bk_clap" -> clap(p);
            case "bk_tip" -> {
                long amt = 0;
                try { amt = Long.parseLong(a.length > 1 ? a[1].trim() : "0"); } catch (NumberFormatException ignored) { }
                tip(p, amt);
            }
            case "bk_end" -> stop(p);
            case "bk_leave" -> leave(p);
            default -> { }
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        hud.remove(e.getPlayer().getUniqueId());
    }

    public void shutdown() {
        for (Show s : new ArrayList<>(shows.values())) end(s, "서버가 꺼져요");
        save();
    }

    // ------------------------------------------------------------------ 명령어

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] a) {
        if (cmd.getName().equals("버스킹관리")) {
            admin(sender, a);
            return true;
        }
        if (!(sender instanceof Player p)) return true;
        String sub = a.length > 0 ? a[0] : "";
        switch (sub) {
            case "시작" -> start(p);
            case "참여", "같이" -> join(p);
            case "나가기" -> leave(p);
            case "끝", "그만" -> stop(p);
            case "내보내기" -> {
                if (a.length < 2) plugin.msg(p, "&7/버스킹 내보내기 <닉>");
                else kick(p, a[1]);
            }
            case "박수" -> clap(p);
            case "팁" -> {
                if (a.length < 2) {
                    plugin.msg(p, "&7/버스킹 팁 <금액>");
                    return true;
                }
                try {
                    tip(p, Long.parseLong(a[1].replace(",", "")));
                } catch (NumberFormatException e) {
                    plugin.msg(p, "&c금액은 숫자로 써 주세요.");
                }
            }
            case "구경" -> {
                Stage st = a.length > 1 ? stages.get(String.join(" ", Arrays.copyOfRange(a, 1, a.length))) : null;
                if (st == null) {
                    plugin.msg(p, "&c그런 무대가 없어요.");
                    return true;
                }
                if (!shows.containsKey(st.name)) {
                    plugin.msg(p, "&7지금은 공연이 없어요.");
                    return true;
                }
                if (showOf(p.getUniqueId()) != null) {
                    plugin.msg(p, "&7공연 중에는 갈 수 없어요.");
                    return true;
                }
                Location to = st.at.clone().add(st.at.getDirection().setY(0).normalize().multiply(Math.min(10, audienceRadius() - 3)));
                to.setDirection(st.at.toVector().subtract(to.toVector()));
                p.teleportAsync(to);
            }
            case "무대" -> {
                if (stages.isEmpty()) plugin.msg(p, "&7아직 무대가 없어요.");
                for (Stage st : stages.values()) {
                    Show s = shows.get(st.name);
                    plugin.msg(p, "&d♪ &f" + st.name + " &7(" + st.at.getWorld().getName() + ") " + (s == null ? "&a비어 있어요" : "&e" + names(s) + " 공연 중"));
                }
            }
            default -> {
                plugin.msg(p, "&d♪ 버스킹 &7(무대 위에서 악기를 들고)");
                plugin.msg(p, "&f/버스킹 시작 &7· &f참여 &7(같이 하기, 최대 " + maxMembers() + "명) &7· &f나가기 &7· &f끝");
                plugin.msg(p, "&f/버스킹 박수 &7· &f팁 <금액> &7· &f무대 &7(무대 목록) &7· &f내보내기 <닉> &8(리더)");
                plugin.msg(p, "&7최대 " + maxMinutes() + "분 · 박수 " + clapsPerPop() + "개마다 공연자 인기도 +1");
            }
        }
        return true;
    }

    private void admin(CommandSender sender, String[] a) {
        if (!sender.hasPermission("chplay.admin")) {
            plugin.msg(sender, "&c권한이 없어요.");
            return;
        }
        String sub = a.length > 0 ? a[0] : "";
        String name = a.length > 1 ? String.join(" ", Arrays.copyOfRange(a, 1, a.length)) : "";
        switch (sub) {
            case "무대추가" -> {
                if (!(sender instanceof Player p) || name.isEmpty()) {
                    plugin.msg(sender, "&7/버스킹관리 무대추가 <이름> &8(무대 가운데에서, 관객 쪽을 보고)");
                    return;
                }
                stages.put(name, new Stage(name, p.getLocation().clone()));
                save();
                plugin.msg(p, "&a무대 &f" + name + " &a를 만들었어요. &7(반경 " + (int) stageRadius() + "칸 · 바라보는 쪽이 관객석)");
            }
            case "무대삭제" -> {
                Show s = shows.get(name);
                if (s != null) end(s, "무대가 없어졌어요");
                if (stages.remove(name) == null) plugin.msg(sender, "&c그런 무대가 없어요.");
                else {
                    save();
                    plugin.msg(sender, "&7무대 " + name + " 을(를) 지웠어요.");
                }
            }
            case "무대목록" -> {
                if (stages.isEmpty()) plugin.msg(sender, "&7무대가 없어요.");
                for (Stage st : stages.values()) {
                    Location l = st.at;
                    plugin.msg(sender, "&f" + st.name + " &7" + l.getWorld().getName() + " " + l.getBlockX() + " " + l.getBlockY() + " " + l.getBlockZ());
                }
            }
            case "끝내기" -> {
                Show s = shows.get(name);
                if (s == null) plugin.msg(sender, "&7그 무대에는 공연이 없어요.");
                else end(s, "관리자가 끝냈어요");
            }
            default -> plugin.msg(sender, "&7/버스킹관리 무대추가 <이름> · 무대삭제 <이름> · 무대목록 · 끝내기 <무대>");
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        List<String> out = new ArrayList<>();
        if (cmd.getName().equals("버스킹관리")) {
            if (a.length == 1) out.addAll(List.of("무대추가", "무대삭제", "무대목록", "끝내기"));
            else if (a.length == 2 && !a[0].equals("무대추가")) out.addAll(stages.keySet());
        } else {
            if (a.length == 1) out.addAll(List.of("시작", "참여", "나가기", "끝", "박수", "팁", "무대", "내보내기"));
            else if (a.length == 2 && a[0].equals("팁")) out.addAll(List.of("1000", "10000"));
            else if (a.length == 2 && a[0].equals("구경")) out.addAll(stages.keySet());
        }
        String last = a.length == 0 ? "" : a[a.length - 1];
        out.removeIf(x -> !x.startsWith(last));
        return out;
    }

    // ------------------------------------------------------------------ 저장

    private void load() {
        if (!file.exists()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection st = y.getConfigurationSection("stages");
        if (st == null) return;
        for (String k : st.getKeys(false)) {
            Location l = st.getLocation(k);
            if (l != null) stages.put(k, new Stage(k, l));
        }
    }

    private void save() {
        YamlConfiguration y = new YamlConfiguration();
        for (Stage s : stages.values()) y.set("stages." + s.name, s.at);
        try {
            y.save(file);
        } catch (Exception e) {
            plugin.getLogger().warning("busking.yml 저장 실패: " + e);
        }
    }
}
