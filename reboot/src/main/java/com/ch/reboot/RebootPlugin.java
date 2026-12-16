package com.ch.reboot;

import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerLoginEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.lang.reflect.Method;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

public final class RebootPlugin extends JavaPlugin implements Listener {

    private static final MiniMessage MM = MiniMessage.miniMessage();
    private static final String VAR_MAINT = "점검::상태";
    private static final String VAR_RAID = "-리붓::레이드차단";

    private final HttpClient http = HttpClient.newHttpClient();

    private ZoneId zone;
    private ZonedDateTime target;       // 다음 리붓 시각
    private boolean manual;             // /리붓 지금 으로 잡은 리붓인지
    private LocalDate skipDate;         // /리붓 취소 로 건너뛴 날

    private final Set<Integer> sent = new HashSet<>();
    private boolean raidBlocked;
    private boolean maintStepDone;
    private boolean maintByUs;          // 이번 리붓 때문에 점검을 켰는지
    private boolean running;

    private boolean maintenance;        // Skript 가 없을 때 쓰는 점검 상태
    private BossBar bar;
    private BukkitTask tickTask;

    private File dataFile;
    private YamlConfiguration data;

    // ---------- lifecycle ----------

    @Override
    public void onEnable() {
        saveDefaultConfig();
        dataFile = new File(getDataFolder(), "data.yml");
        data = YamlConfiguration.loadConfiguration(dataFile);
        maintenance = data.getBoolean("maintenance", false);
        String skip = data.getString("skip-date");
        if (skip != null) try { skipDate = LocalDate.parse(skip); } catch (Exception ignored) {}

        getServer().getPluginManager().registerEvents(this, this);
        loadSettings();
        tickTask = Bukkit.getScheduler().runTaskTimer(this, this::tick, 20L, 20L);

        // 리붓 뒤 다시 열렸을 때
        if (data.getBoolean("reopen-pending", false)) {
            boolean was = data.getBoolean("was-maintenance", false);
            data.set("reopen-pending", null);
            data.set("was-maintenance", null);
            saveData();
            long delay = Math.max(1, getConfig().getLong("reopen-delay-seconds", 10)) * 20L;
            Bukkit.getScheduler().runTaskLater(this, () -> {
                setRaidVar(false);
                if (was) {
                    setMaintenance(true);
                    log("서버가 열렸어요. 리붓 전에 점검이 켜져 있었으므로 점검 **ON** 유지");
                } else {
                    setMaintenance(false);
                    log("서버가 열렸어요. 점검 **OFF**");
                }
            }, delay);
        } else {
            Bukkit.getScheduler().runTaskLater(this, () -> setRaidVar(false), 40L);
        }
    }

    @Override
    public void onDisable() {
        if (tickTask != null) tickTask.cancel();
        hideBar();
        saveData();
    }

    private void loadSettings() {
        reloadConfig();
        try { zone = ZoneId.of(getConfig().getString("timezone", "Asia/Seoul")); }
        catch (Exception e) { zone = ZoneId.systemDefault(); }
        if (!manual) recompute();
    }

    private ZonedDateTime nextScheduled(ZonedDateTime from) {
        int h = Math.max(0, Math.min(23, getConfig().getInt("hour", 5)));
        int m = Math.max(0, Math.min(59, getConfig().getInt("minute", 0)));
        ZonedDateTime t = from.withHour(h).withMinute(m).withSecond(0).withNano(0);
        if (!t.isAfter(from)) t = t.plusDays(1);
        while (skipDate != null && t.toLocalDate().equals(skipDate)) t = t.plusDays(1);
        return t;
    }

    private void recompute() {
        manual = false;
        target = nextScheduled(ZonedDateTime.now(zone));
        resetCountdown();
    }

    private void resetCountdown() {
        sent.clear();
        if (raidBlocked) { raidBlocked = false; setRaidVar(false); }
        if (maintStepDone && maintByUs) setMaintenance(false);
        maintStepDone = false;
        maintByUs = false;
        hideBar();
    }

    // ---------- every second ----------

    private void tick() {
        if (running) return;
        long remain = Duration.between(ZonedDateTime.now(zone), target).toMillis();
        long d = (long) Math.ceil(remain / 1000.0);

        if (d <= 0) { begin(); return; }

        if (d <= getConfig().getLong("raid-block-minutes", 20) * 60 && !raidBlocked) {
            raidBlocked = true;
            setRaidVar(true);
        }

        if (d <= getConfig().getLong("maintenance-seconds", 60) && !maintStepDone) {
            maintStepDone = true;
            if (isMaintenance()) {
                maintByUs = false;
                log("리붓 " + d + "초 전: 이미 점검 **ON** 상태 (리붓 후에도 ON 유지)");
            } else {
                maintByUs = true;
                setMaintenance(true);
                log("리붓 " + d + "초 전: 점검 **ON**");
            }
        }

        for (int a : getConfig().getIntegerList("announce")) {
            if (d <= a && sent.add(a) && a - d <= 2) announce((int) d);
        }

        long barSec = getConfig().getLong("bossbar-seconds", 600);
        if (barSec > 0 && d <= barSec) showBar(d, barSec);
    }

    private String whenText() {
        if (manual) return "잠시 후";
        int h = target.getHour(), m = target.getMinute();
        String s = (h < 12 ? "오전 " : "오후 ") + (h % 12 == 0 ? 12 : h % 12) + "시";
        return m == 0 ? s : s + " " + m + "분";
    }

    private static String left(long d) {
        if (d >= 60) return (d / 60) + "분" + (d % 60 == 0 ? "" : " " + (d % 60) + "초");
        return d + "초";
    }

    private void announce(int d) {
        float vol = (float) getConfig().getDouble("sound-volume", 0.2);
        Title t;
        if (d <= 10) {
            t = Title.title(MM.deserialize("<red>" + d), MM.deserialize("<white>" + whenText() + " 서버 리붓까지 <yellow>" + d + "초"),
                    Title.Times.times(Duration.ZERO, Duration.ofMillis(1100), Duration.ofMillis(200)));
        } else {
            t = Title.title(MM.deserialize("<red>서버 리붓 안내"),
                    MM.deserialize("<yellow>" + left(d) + "</yellow><white> 뒤 " + whenText() + "에 서버가 리붓됩니다"),
                    Title.Times.times(Duration.ofMillis(250), Duration.ofSeconds(4), Duration.ofMillis(500)));
            Bukkit.broadcast(msg("<yellow>" + left(d) + "</yellow><white> 뒤 서버가 리붓됩니다.</white>"
                    + (d <= getConfig().getLong("raid-block-minutes", 20) * 60 ? " <gray>(레이드 입장 불가)</gray>" : "")));
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.showTitle(t);
            p.playSound(p.getLocation(), d <= 10 ? Sound.BLOCK_NOTE_BLOCK_HAT : Sound.BLOCK_NOTE_BLOCK_PLING, vol, 1f);
        }
    }

    private void showBar(long d, long total) {
        float prog = Math.max(0f, Math.min(1f, d / (float) total));
        Component name = MM.deserialize("<red>서버 리붓</red> <white>" + left(d) + " 남음</white>");
        if (bar == null) bar = BossBar.bossBar(name, prog, BossBar.Color.RED, BossBar.Overlay.PROGRESS);
        else { bar.name(name); bar.progress(prog); }
        for (Player p : Bukkit.getOnlinePlayers()) p.showBossBar(bar);
    }

    private void hideBar() {
        if (bar == null) return;
        for (Player p : Bukkit.getOnlinePlayers()) p.hideBossBar(bar);
        bar = null;
    }

    // ---------- reboot ----------

    private void begin() {
        running = true;
        hideBar();
        if (!raidBlocked) { raidBlocked = true; setRaidVar(true); }
        if (!maintStepDone) {
            maintStepDone = true;
            maintByUs = !isMaintenance();
            if (maintByUs) setMaintenance(true);
        }
        data.set("reopen-pending", true);
        data.set("was-maintenance", !maintByUs);
        if (skipDate != null && skipDate.isBefore(LocalDate.now(zone))) data.set("skip-date", null);
        saveData();
        log("리붓을 시작해요. 접속자를 순서대로 내보내요. (" + Bukkit.getOnlinePlayers().size() + "명)");

        Component kick = MM.deserialize(getConfig().getString("kick-message", "서버 리붓 중입니다"));
        long every = Math.max(1, getConfig().getLong("kick-interval-ticks", 20));
        final int[] guard = {0};
        new org.bukkit.scheduler.BukkitRunnable() {
            @Override public void run() {
                Iterator<? extends Player> it = Bukkit.getOnlinePlayers().iterator();
                if (it.hasNext() && guard[0]++ < 300) { it.next().kick(kick); return; }
                cancel();
                finish();
            }
        }.runTaskTimer(this, 0L, every);
    }

    private void finish() {
        Bukkit.savePlayers();
        for (World w : Bukkit.getWorlds()) w.save();
        Bukkit.getScheduler().runTaskLater(this, Bukkit::shutdown, 60L);
    }

    // ---------- maintenance ----------

    private boolean isMaintenance() {
        if (getConfig().getBoolean("skript-bridge", true)) {
            Object v = skriptGet(VAR_MAINT);
            if (v != SKRIPT_MISSING) return Boolean.TRUE.equals(v);
        }
        return maintenance;
    }

    private void setMaintenance(boolean on) {
        maintenance = on;
        data.set("maintenance", on);
        saveData();
        if (getConfig().getBoolean("skript-bridge", true)) skriptSet(VAR_MAINT, on ? Boolean.TRUE : null);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onLogin(PlayerLoginEvent e) {
        Player p = e.getPlayer();
        if (running) {
            e.disallow(PlayerLoginEvent.Result.KICK_OTHER, MM.deserialize(getConfig().getString("kick-message", "")));
            return;
        }
        if (isMaintenance() && !p.hasPermission("chreboot.bypass") && !p.isOp()) {
            e.disallow(PlayerLoginEvent.Result.KICK_OTHER, MM.deserialize(getConfig().getString("maintenance-message", "")));
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        if (bar != null) e.getPlayer().showBossBar(bar);
    }

    // ---------- Skript bridge (reflection) ----------

    private static final Object SKRIPT_MISSING = new Object();
    private Method sGet, sSet;
    private boolean sTried;

    private boolean skriptReady() {
        if (sGet != null) return true;
        Plugin sk = Bukkit.getPluginManager().getPlugin("Skript");
        if (sk == null || !sk.isEnabled()) return false;
        if (sTried) return false;
        sTried = true;
        try {
            Class<?> c = sk.getClass().getClassLoader().loadClass("ch.njol.skript.variables.Variables");
            Class<?> ev = org.bukkit.event.Event.class;
            sGet = c.getMethod("getVariable", String.class, ev, boolean.class);
            sSet = c.getMethod("setVariable", String.class, Object.class, ev, boolean.class);
            return true;
        } catch (Throwable t) {
            getLogger().warning("Skript 변수 연동 실패: " + t);
            return false;
        }
    }

    private Object skriptGet(String name) {
        if (!skriptReady()) return SKRIPT_MISSING;
        try { return sGet.invoke(null, name, null, false); } catch (Throwable t) { return SKRIPT_MISSING; }
    }

    private void skriptSet(String name, Object value) {
        if (!skriptReady()) return;
        try { sSet.invoke(null, name, value, null, false); } catch (Throwable ignored) {}
    }

    private void setRaidVar(boolean on) {
        if (getConfig().getBoolean("skript-bridge", true)) skriptSet(VAR_RAID, on ? Boolean.TRUE : null);
    }

    /** 다른 플러그인용: 레이드 입장 차단 중인지 */
    public boolean raidBlocked() { return raidBlocked || running; }

    // ---------- discord ----------

    private void log(String text) {
        getLogger().info(text.replace("**", ""));
        String url = getConfig().getString("discord-webhook", "");
        if (url == null || url.isBlank()) return;
        String body = "{\"username\":\"자동 리붓\",\"embeds\":[{\"title\":\"자동 리붓\",\"description\":\""
                + json(text) + "\",\"color\":16766785,\"timestamp\":\"" + Instant.now() + "\"}]}";
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .header("Content-Type", "application/json")
                    .timeout(Duration.ofSeconds(10))
                    .POST(HttpRequest.BodyPublishers.ofString(body)).build();
            http.sendAsync(req, HttpResponse.BodyHandlers.discarding());
        } catch (Exception e) {
            getLogger().warning("디스코드 웹후크 전송 실패: " + e.getMessage());
        }
    }

    private static String json(String s) {
        StringBuilder b = new StringBuilder();
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> b.append("\\\"");
                case '\\' -> b.append("\\\\");
                case '\n' -> b.append("\\n");
                default -> { if (c < 0x20) b.append(' '); else b.append(c); }
            }
        }
        return b.toString();
    }

    // ---------- commands ----------

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] args) {
        String sub = args.length == 0 ? "정보" : args[0];
        switch (sub) {
            case "지금" -> {
                if (running) { send(s, "<red>이미 리붓 중이에요.</red>"); break; }
                int sec = 60;
                if (args.length > 1) try { sec = Integer.parseInt(args[1]); } catch (NumberFormatException ignored) {}
                sec = Math.max(10, sec);
                resetCountdown();
                manual = true;
                target = ZonedDateTime.now(zone).plusSeconds(sec);
                send(s, "<green>" + left(sec) + " 뒤에 리붓해요.</green>");
                log(s.getName() + " 님이 수동 리붓을 예약했어요 (" + left(sec) + " 뒤)");
            }
            case "취소" -> {
                if (running) { send(s, "<red>이미 퇴장이 시작돼서 취소할 수 없어요.</red>"); break; }
                boolean wasCounting = !sent.isEmpty() || raidBlocked || maintStepDone;
                if (manual) {
                    recompute();
                    send(s, "<yellow>수동 리붓을 취소했어요.</yellow>");
                } else {
                    skipDate = target.toLocalDate();
                    data.set("skip-date", skipDate.toString());
                    saveData();
                    recompute();
                    send(s, "<yellow>" + skipDate + " 리붓을 건너뛰어요.</yellow>");
                }
                if (wasCounting) Bukkit.broadcast(msg("<yellow>예정된 서버 리붓이 취소됐어요.</yellow>"));
                log(s.getName() + " 님이 리붓을 취소했어요. 다음 리붓: " + fmt(target));
            }
            case "시간" -> {
                if (args.length < 2) { send(s, "<gray>/리붓 시간 \\<시> [분]</gray>"); break; }
                try {
                    int h = Integer.parseInt(args[1]);
                    int m = args.length > 2 ? Integer.parseInt(args[2]) : 0;
                    if (h < 0 || h > 23 || m < 0 || m > 59) throw new NumberFormatException();
                    getConfig().set("hour", h);
                    getConfig().set("minute", m);
                    saveConfig();
                    skipDate = null;
                    data.set("skip-date", null);
                    saveData();
                    recompute();
                    send(s, "<green>매일 " + whenText() + "에 리붓해요.</green>");
                } catch (NumberFormatException e) {
                    send(s, "<red>시는 0~23, 분은 0~59 로 적어 주세요.</red>");
                }
            }
            case "점검" -> {
                boolean on = args.length > 1 ? args[1].equals("켜기") : !isMaintenance();
                setMaintenance(on);
                send(s, "<white>서버 점검 " + (on ? "<red>ON" : "<green>OFF") + "</white>");
                log(s.getName() + " 님이 점검을 " + (on ? "**ON**" : "**OFF**") + " 했어요");
            }
            case "리로드" -> {
                loadSettings();
                send(s, "<green>설정을 다시 불러왔어요. 다음 리붓: " + fmt(target) + "</green>");
            }
            default -> {
                long d = Duration.between(ZonedDateTime.now(zone), target).getSeconds();
                send(s, "<yellow>자동 리붓</yellow>");
                send(s, " <gray>다음 리붓:</gray> <white>" + fmt(target) + (manual ? " (수동)" : "") + "</white>");
                send(s, " <gray>남은 시간:</gray> <white>" + (d >= 3600 ? (d / 3600) + "시간 " : "") + left(d % 3600) + "</white>");
                send(s, " <gray>점검:</gray> " + (isMaintenance() ? "<red>ON" : "<green>OFF")
                        + " <gray>/ 레이드 차단:</gray> " + (raidBlocked ? "<red>ON" : "<green>OFF"));
                send(s, "<gray>/리붓 지금 [초] · 취소 · 시간 \\<시> [분] · 점검 [켜기|끄기] · 리로드</gray>");
            }
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String alias, String[] args) {
        if (args.length == 1) {
            List<String> out = new ArrayList<>();
            for (String o : List.of("정보", "지금", "취소", "시간", "점검", "리로드")) if (o.startsWith(args[0])) out.add(o);
            return out;
        }
        if (args.length == 2 && args[0].equals("점검")) return List.of("켜기", "끄기");
        return List.of();
    }

    private static final DateTimeFormatter F = DateTimeFormatter.ofPattern("M월 d일 HH:mm:ss");
    private static String fmt(ZonedDateTime t) { return t.format(F); }

    private Component msg(String body) { return MM.deserialize(getConfig().getString("prefix", "") + body); }
    private void send(CommandSender s, String body) { s.sendMessage(msg(body)); }

    private void saveData() {
        try { data.save(dataFile); } catch (Exception e) { getLogger().warning("data.yml 저장 실패: " + e.getMessage()); }
    }
}
