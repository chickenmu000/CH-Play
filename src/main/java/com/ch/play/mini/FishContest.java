package com.ch.play.mini;

import com.ch.play.CHPlay;
import com.ch.play.Text;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 낚시 대회: 매일 정해진 시간(기본 21:00)부터 30분.
 * 대회 중에 낚은 물고기 중 가장 긴 한 마리로 순위. 같은 길이면 먼저 낚은 사람이 앞.
 */
public final class FishContest implements TabExecutor, Listener {

    public static final ZoneId KST = ZoneId.of("Asia/Seoul");

    /** 한 사람의 최고 기록 */
    public static final class Rec {
        public final UUID id;
        public String name;
        public String fish;
        public int length;
        public long at;
        public int count;

        Rec(UUID id, String name) {
            this.id = id;
            this.name = name;
        }
    }

    private final CHPlay plugin;
    private final File file;
    private final Map<UUID, Rec> recs = new HashMap<>();
    /** 진행 중이면 끝나는 시각 (epoch ms), 아니면 0 */
    private long endAt;
    /** 이 날짜 대회는 이미 열렸어요 */
    private String doneDay = "";
    private String warnedDay = "";
    private BossBar bar;
    private BukkitTask task;
    private UUID leader;

    public FishContest(CHPlay plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "fish_contest.yml");
    }

    // ------------------------------------------------------------------ 설정

    private LocalTime startTime() {
        try {
            return LocalTime.parse(plugin.getConfig().getString("fish-contest.time", "21:00"));
        } catch (Exception e) {
            return LocalTime.of(21, 0);
        }
    }

    private int minutes() {
        return Math.max(1, plugin.getConfig().getInt("fish-contest.minutes", 30));
    }

    private boolean enabled() {
        return plugin.getConfig().getBoolean("fish-contest.enabled", true);
    }

    private long prize(int rank) {
        long[] def = {30000, 15000, 8000};
        return Math.max(0, plugin.getConfig().getLong("fish-contest.prize." + rank, def[rank - 1]));
    }

    // ------------------------------------------------------------------ 저장 (중간에 재시작해도 이어서)

    public void load() {
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        doneDay = y.getString("done-day", "");
        endAt = y.getLong("end-at", 0);
        recs.clear();
        var s = y.getConfigurationSection("recs");
        if (s != null) for (String k : s.getKeys(false)) {
            try {
                Rec r = new Rec(UUID.fromString(k), s.getString(k + ".name", "?"));
                r.fish = s.getString(k + ".fish", "");
                r.length = s.getInt(k + ".length");
                r.at = s.getLong(k + ".at");
                r.count = s.getInt(k + ".count");
                recs.put(r.id, r);
            } catch (IllegalArgumentException ignored) {
            }
        }
        if (endAt > 0) {
            List<Rec> top = ranking();
            leader = top.isEmpty() ? null : top.get(0).id;
        }
    }

    private void save() {
        YamlConfiguration y = new YamlConfiguration();
        y.set("done-day", doneDay);
        y.set("end-at", endAt);
        for (Rec r : recs.values()) {
            String k = "recs." + r.id;
            y.set(k + ".name", r.name);
            y.set(k + ".fish", r.fish);
            y.set(k + ".length", r.length);
            y.set(k + ".at", r.at);
            y.set(k + ".count", r.count);
        }
        try {
            y.save(file);
        } catch (IOException e) {
            plugin.getLogger().warning("fish_contest.yml 저장 실패: " + e.getMessage());
        }
    }

    public void start() {
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 40L, 20L);
    }

    public void shutdown() {
        if (task != null) task.cancel();
        hideBar();
        save();
    }

    // ------------------------------------------------------------------ 시간표

    public boolean running() {
        return endAt > 0;
    }

    private void tick() {
        if (running()) {
            if (System.currentTimeMillis() >= endAt) finish();
            else updateBar();
            return;
        }
        if (!enabled()) return;
        LocalDateTime now = LocalDateTime.now(KST);
        String day = now.toLocalDate().toString();
        LocalDateTime st = LocalDateTime.of(now.toLocalDate(), startTime());
        LocalDateTime en = st.plusMinutes(minutes());
        if (!day.equals(warnedDay) && !day.equals(doneDay) && !now.isBefore(st.minusMinutes(5)) && now.isBefore(st)) {
            warnedDay = day;
            broadcast("&b[낚시 대회] &f5분 뒤 시작해요! &7낚싯대를 챙겨 주세요.");
        }
        if (!day.equals(doneDay) && !now.isBefore(st) && now.isBefore(en)) {
            begin(en.atZone(KST).toInstant().toEpochMilli(), day);
        }
    }

    private void begin(long end, String day) {
        recs.clear();
        leader = null;
        endAt = end;
        doneDay = day;
        save();
        long left = Math.max(1, (end - System.currentTimeMillis()) / 60000);
        broadcast("&b[낚시 대회] &f시작! &e" + left + "분 &f동안 가장 긴 물고기를 낚은 사람이 1등이에요.");
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.showTitle(Title.title(Text.c("&b&l낚시 대회 시작!"), Text.c("&f가장 긴 물고기를 낚아 보세요"),
                    Title.Times.times(Duration.ofMillis(300), Duration.ofSeconds(3), Duration.ofMillis(500))));
            p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.2f, 1.2f);
        }
        discord("🎣 **낚시 대회**가 시작됐어요! (" + left + "분)");
        updateBar();
    }

    /** 관리자 /낚시대회 시작 [분] */
    private void forceStart(int min) {
        begin(System.currentTimeMillis() + min * 60000L, LocalDate.now(KST).toString());
    }

    // ------------------------------------------------------------------ 기록

    /** FishService 에서 낚을 때마다 */
    public void onCatch(Player p, String fish, int length) {
        if (!running()) return;
        Rec r = recs.computeIfAbsent(p.getUniqueId(), k -> new Rec(k, p.getName()));
        r.name = p.getName();
        r.count++;
        if (length > r.length) {
            r.length = length;
            r.fish = fish;
            r.at = System.currentTimeMillis();
            plugin.msg(p, "&b[낚시 대회] &f내 최고 기록 &e" + fish + " " + length + "cm &7(현재 " + rankOf(p.getUniqueId()) + "등)");
            List<Rec> top = ranking();
            UUID first = top.get(0).id;
            if (!first.equals(leader)) {
                leader = first;
                Rec t = top.get(0);
                broadcast("&b[낚시 대회] &e" + t.name + "&f님이 &e" + t.fish + " " + t.length + "cm&f로 1등이 됐어요!");
            }
        }
        save();
        updateBar();
    }

    /** 길이 큰 순, 같으면 먼저 낚은 순 */
    public List<Rec> ranking() {
        return rank(new ArrayList<>(recs.values()));
    }

    static List<Rec> rank(List<Rec> l) {
        l.removeIf(r -> r.length <= 0);
        l.sort((a, b) -> a.length != b.length ? Integer.compare(b.length, a.length) : Long.compare(a.at, b.at));
        return l;
    }

    private int rankOf(UUID id) {
        List<Rec> l = ranking();
        for (int i = 0; i < l.size(); i++) if (l.get(i).id.equals(id)) return i + 1;
        return 0;
    }

    // ------------------------------------------------------------------ 끝

    private void finish() {
        List<Rec> top = ranking();
        endAt = 0;
        hideBar();
        broadcast("&b[낚시 대회] &f끝! &7결과를 발표할게요.");
        StringBuilder disc = new StringBuilder("🎣 **낚시 대회 결과**");
        String[] medal = {"&6🥇 1등", "&f🥈 2등", "&c🥉 3등"};
        String[] dmedal = {"🥇", "🥈", "🥉"};
        if (top.isEmpty()) {
            broadcast("&7이번 대회는 참가자가 없었어요.");
            disc.append(" — 참가자 없음");
        }
        for (int i = 0; i < Math.min(3, top.size()); i++) {
            Rec r = top.get(i);
            long g = prize(i + 1);
            broadcast(medal[i] + " &e" + r.name + " &f" + r.fish + " " + r.length + "cm" + (g > 0 ? " &6+" + Text.money(g) + "G" : ""));
            disc.append(" / ").append(dmedal[i]).append(' ').append(r.name).append(' ').append(r.fish).append(' ').append(r.length).append("cm");
            if (g > 0) plugin.economy().deposit(Bukkit.getOfflinePlayer(r.id), g);
            if (i == 0) grantTitle(r.id);
        }
        long part = Math.max(0, plugin.getConfig().getLong("fish-contest.participation-gold", 1000));
        long flyMin = Math.max(0, plugin.getConfig().getLong("fish-contest.participation-fly-minutes", 10));
        for (Rec r : top) {
            if (part > 0) plugin.economy().deposit(Bukkit.getOfflinePlayer(r.id), part);
            if (flyMin > 0 && plugin.fly() != null) plugin.fly().add(r.id, flyMin * 60);
            Player p = Bukkit.getPlayer(r.id);
            if (p != null) {
                int rk = rankOf(r.id, top);
                plugin.msg(p, "&b[낚시 대회] &f내 순위 &e" + rk + "등 &7(" + r.fish + " " + r.length + "cm) &a참가 보상: "
                        + (part > 0 ? "&6" + Text.money(part) + "G " : "") + (flyMin > 0 ? "&b플라이 " + flyMin + "분" : ""));
            }
        }
        for (Player p : Bukkit.getOnlinePlayers()) p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.2f, 1f);
        discord(disc.toString());
        if (plugin.fly() != null) plugin.fly().save();
        save();
    }

    private static int rankOf(UUID id, List<Rec> top) {
        for (int i = 0; i < top.size(); i++) if (top.get(i).id.equals(id)) return i + 1;
        return 0;
    }

    private void grantTitle(UUID id) {
        String disp = plugin.getConfig().getString("fish-contest.title", "&b[낚시왕]");
        if (disp == null || disp.isBlank()) return;
        try {
            com.ch.rpgcore.CHRPGCore core = com.ch.rpgcore.CHRPGCore.get();
            if (core != null && core.social() != null && core.social().grant(id, "fish_king", disp, "낚시 대회 1등"))
                Bukkit.getScheduler().runTask(plugin, () -> {
                    Player p = Bukkit.getPlayer(id);
                    if (p != null) plugin.msg(p, "&b[낚시 대회] &f칭호 " + disp + " &f을(를) 얻었어요!");
                });
        } catch (Throwable t) {
            plugin.getLogger().warning("[낚시 대회] 칭호 지급 실패: " + t);
        }
    }

    // ------------------------------------------------------------------ 표시

    private void updateBar() {
        long left = Math.max(0, endAt - System.currentTimeMillis());
        float prog = (float) Math.max(0, Math.min(1, left / (minutes() * 60000.0)));
        List<Rec> top = ranking();
        String first = top.isEmpty() ? "&7아직 기록 없음" : "&e1등 " + top.get(0).name + " &f" + top.get(0).length + "cm";
        String time = String.format("%d:%02d", left / 60000, left / 1000 % 60);
        if (bar == null) {
            bar = BossBar.bossBar(Text.c(""), prog, BossBar.Color.BLUE, BossBar.Overlay.PROGRESS);
        }
        bar.progress(prog);
        for (Player p : Bukkit.getOnlinePlayers()) {
            Rec me = recs.get(p.getUniqueId());
            String mine = me == null || me.length <= 0 ? "" : " &8| &f내 기록 " + me.length + "cm (" + rankOf(p.getUniqueId()) + "등)";
            p.showBossBar(bar);
            p.sendActionBar(Text.c("&b🎣 " + first + mine));
        }
        bar.name(Text.c("&b낚시 대회 &f" + time + " 남음"));
    }

    private void hideBar() {
        if (bar == null) return;
        for (Player p : Bukkit.getOnlinePlayers()) p.hideBossBar(bar);
        bar = null;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        if (running() && bar != null) e.getPlayer().showBossBar(bar);
    }

    private void broadcast(String s) {
        for (Player p : Bukkit.getOnlinePlayers()) plugin.msg(p, s);
        Bukkit.getConsoleSender().sendMessage(Text.c(s));
    }

    static void discord(String text) {
        if (Bukkit.getPluginCommand("디스코드공지") == null) return;
        try {
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "디스코드공지 " + text.replace("\n", " "));
        } catch (Throwable ignored) {
        }
    }

    // ------------------------------------------------------------------ 명령어

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (a.length > 0 && s.hasPermission("chplay.admin")) {
            switch (a[0]) {
                case "시작" -> {
                    if (running()) plugin.msg(s, "&c이미 진행 중이에요.");
                    else {
                        int m = 30;
                        try {
                            if (a.length > 1) m = Math.max(1, Integer.parseInt(a[1]));
                        } catch (NumberFormatException ignored) {
                        }
                        forceStart(m);
                    }
                    return true;
                }
                case "종료" -> {
                    if (!running()) plugin.msg(s, "&c진행 중인 대회가 없어요.");
                    else finish();
                    return true;
                }
                case "취소" -> {
                    if (!running()) plugin.msg(s, "&c진행 중인 대회가 없어요.");
                    else {
                        endAt = 0;
                        recs.clear();
                        hideBar();
                        save();
                        broadcast("&b[낚시 대회] &7관리자가 이번 대회를 취소했어요.");
                    }
                    return true;
                }
            }
        }
        LocalTime st = startTime();
        if (!running()) {
            plugin.msg(s, "&b[낚시 대회] &f매일 &e" + st + "&f부터 " + minutes() + "분 동안 열려요. &7가장 긴 물고기가 1등!");
            plugin.msg(s, "&7보상: 1등 " + Text.money(prize(1)) + "G + 칭호 · 2등 " + Text.money(prize(2)) + "G · 3등 "
                    + Text.money(prize(3)) + "G · 참가자 전원 골드와 플라이 시간");
            if (s.hasPermission("chplay.admin")) plugin.msg(s, "&8관리자: /낚시대회 시작 [분] · 종료 · 취소");
            return true;
        }
        List<Rec> top = ranking();
        plugin.msg(s, "&b[낚시 대회] &f진행 중 &7(" + Math.max(0, (endAt - System.currentTimeMillis()) / 60000) + "분 남음)");
        if (top.isEmpty()) plugin.msg(s, "&7아직 기록이 없어요.");
        for (int i = 0; i < Math.min(5, top.size()); i++) {
            Rec r = top.get(i);
            plugin.msg(s, "&e" + (i + 1) + "등 &f" + r.name + " &7- " + r.fish + " &f" + r.length + "cm");
        }
        if (s instanceof Player p && recs.containsKey(p.getUniqueId()) && recs.get(p.getUniqueId()).length > 0) {
            Rec me = recs.get(p.getUniqueId());
            plugin.msg(p, "&b내 기록: &f" + me.fish + " " + me.length + "cm &7(" + rankOf(p.getUniqueId()) + "등)");
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        if (a.length == 1 && s.hasPermission("chplay.admin"))
            return List.of("시작", "종료", "취소").stream().filter(x -> x.startsWith(a[0])).toList();
        return List.of();
    }
}
