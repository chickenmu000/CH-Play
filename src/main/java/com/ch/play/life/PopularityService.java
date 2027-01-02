package com.ch.play.life;

import com.ch.play.CHPlay;
import com.ch.play.Net;
import com.ch.play.Text;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.Sound;
import org.bukkit.Statistic;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;

import java.io.File;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

/**
 * 인기도: 플레이어 메뉴(모드 · 휠 클릭)에서 ▲ 올리기 / ▼ 내리기
 *  - 하루 N번 (기본 3, 한국 자정 초기화), 같은 사람에게 몰아줘도 돼요. 자기 자신은 안 돼요.
 *  - 마이너스까지 내려가요. 받는 사람에게는 누가 했는지 안 알려줘요.
 *  - 구간별 칭호: 구간에 들어가면 받고, 벗어나면 없어져요.
 *  클라 → 서버: pm_pop|uuid|up/down · 서버 → 클라: pm_pop|uuid|점수|남은횟수|하루횟수
 *  /인기도 · /인기도 랭킹 · /인기도 설정 <닉> <값> (관리자)
 */
public final class PopularityService implements Listener, TabExecutor {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");

    private final CHPlay plugin;
    private final File file;
    private final Map<UUID, Integer> score = new HashMap<>();
    private final Map<UUID, String> names = new HashMap<>();
    private final Map<UUID, Integer> used = new HashMap<>();
    /** 칭호를 준 구간 (중복 지급 막기) */
    private final Map<UUID, Set<String>> granted = new HashMap<>();
    private String day = "";
    private boolean dirty;
    private final Map<UUID, Long> lastClick = new HashMap<>();

    record Tier(String id, int at, String display) {
        boolean has(int s) { return at >= 0 ? s >= at : s <= at; }
    }

    public PopularityService(CHPlay plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "popularity.yml");
        load();
        Bukkit.getScheduler().runTaskTimer(plugin, () -> { if (dirty) save(); }, 1200L, 1200L);
    }

    private ConfigurationSection cfg() {
        ConfigurationSection c = plugin.getConfig().getConfigurationSection("popularity");
        return c != null ? c : new YamlConfiguration();
    }

    public int perDay() { return Math.max(1, cfg().getInt("per-day", 3)); }

    private List<Tier> tiers() {
        List<Tier> out = new ArrayList<>();
        ConfigurationSection t = cfg().getConfigurationSection("titles");
        if (t == null) return out;
        for (String id : t.getKeys(false)) {
            ConfigurationSection s = t.getConfigurationSection(id);
            if (s == null || s.getInt("at", 0) == 0) continue;
            out.add(new Tier(id, s.getInt("at"), s.getString("name", "&7[" + id + "]")));
        }
        return out;
    }

    // ------------------------------------------------------------------ 값

    public int score(UUID id) { return score.getOrDefault(id, 0); }

    private void rollDay() {
        String today = LocalDate.now(KST).toString();
        if (!today.equals(day)) {
            day = today;
            used.clear();
            dirty = true;
        }
    }

    public int left(Player p) {
        rollDay();
        return Math.max(0, perDay() - used.getOrDefault(p.getUniqueId(), 0));
    }

    /** 머리 위 · 탭 표시용 (색 포함) */
    public String tag(UUID id) {
        int s = score(id);
        if (s > 0) return "&d♥ " + s;
        if (s < 0) return "&8♥ " + s;
        return "&7♥ 0";
    }

    /** 인기도 높은 순 (0 이하는 빼요): [uuid, 이름, 점수] */
    public java.util.List<Object[]> top(int n) {
        java.util.List<Map.Entry<UUID, Integer>> l = new java.util.ArrayList<>(score.entrySet());
        l.removeIf(e -> e.getValue() <= 0);
        l.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));
        java.util.List<Object[]> out = new java.util.ArrayList<>();
        for (int i = 0; i < Math.min(n, l.size()); i++) {
            UUID id = l.get(i).getKey();
            String nm = names.get(id);
            if (nm == null) nm = org.bukkit.Bukkit.getOfflinePlayer(id).getName();
            out.add(new Object[]{id, nm == null ? "?" : nm, l.get(i).getValue()});
        }
        return out;
    }

    public int rank(UUID id) {
        int s = score(id), r = 1;
        for (int v : score.values()) if (v > s) r++;
        return r;
    }

    // ------------------------------------------------------------------ 올리기 · 내리기

    public void vote(Player p, Player t, boolean up) {
        PlayerMenuService pm = plugin.playerMenu();
        if (t == null || !t.isOnline()) {
            pm.say(p, "&c상대가 없어요.", false);
            return;
        }
        if (t.equals(p)) {
            pm.say(p, "&c자기 인기도는 바꿀 수 없어요.", false);
            return;
        }
        if (!Net.modded(p)) return; // 모드 전용
        Long last = lastClick.get(p.getUniqueId());
        long now = System.currentTimeMillis();
        if (last != null && now - last < 400) return; // 연타 막기
        lastClick.put(p.getUniqueId(), now);
        double range = plugin.getConfig().getDouble("player-menu.range", 8);
        if (p.getWorld() != t.getWorld() || p.getLocation().distanceSquared(t.getLocation()) > range * range) {
            pm.say(p, "&7조금 더 가까이 가 주세요.", false);
            return;
        }
        int minMin = cfg().getInt("min-play-minutes", 30);
        if (minMin > 0 && p.getStatistic(Statistic.PLAY_ONE_MINUTE) / 20 / 60 < minMin) {
            pm.say(p, "&c서버에서 " + minMin + "분 이상 놀아야 인기도를 줄 수 있어요.", false);
            return;
        }
        if (left(p) <= 0) {
            pm.say(p, "&c오늘은 다 썼어요. 자정에 " + perDay() + "번이 다시 생겨요.", false);
            return;
        }
        UUID tid = t.getUniqueId();
        used.merge(p.getUniqueId(), 1, Integer::sum);
        int ns = score(tid) + (up ? 1 : -1);
        score.put(tid, ns);
        names.put(tid, t.getName());
        dirty = true;
        int l = left(p);
        pm.say(p, (up ? "&d" + pm.label(t) + "님의 인기도를 올렸어요! " : "&7" + pm.label(t) + "님의 인기도를 내렸어요. ")
                + "&7(오늘 남은 횟수 " + l + ")", true);
        Net.send(p, "pm_pop|" + tid + "|" + ns + "|" + l + "|" + perDay());
        if (up) {
            plugin.msg(t, "&d♥ 누군가 내 인기도를 올려 줬어요! &7(인기도 " + ns + ")");
            t.playSound(t.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.2f, 1.6f);
            p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BELL, 0.2f, 1.8f);
        } else {
            plugin.msg(t, "&8누군가 내 인기도를 내렸어요. &7(인기도 " + ns + ")");
            t.playSound(t.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.2f, 0.7f);
            p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.2f, 1.0f);
        }
        plugin.getLogger().info("[인기도] " + p.getName() + " -> " + t.getName() + " " + (up ? "+1" : "-1") + " = " + ns);
        syncTitles(tid);
    }

    /** 다른 기능(버스킹 등)에서 인기도 더하기 */
    public void add(UUID id, String name, int n) {
        if (n == 0) return;
        score.merge(id, n, Integer::sum);
        if (name != null) names.put(id, name);
        dirty = true;
        syncTitles(id);
    }

    public int minPlayMinutes() { return cfg().getInt("min-play-minutes", 30); }

    // ------------------------------------------------------------------ 칭호

    private Object social() {
        try {
            org.bukkit.plugin.Plugin rpg = Bukkit.getPluginManager().getPlugin("CH-RPGcore");
            return rpg == null ? null : rpg.getClass().getMethod("social").invoke(rpg);
        } catch (Throwable t) {
            return null;
        }
    }

    private void syncTitles(UUID id) {
        Object s = social();
        if (s == null) return;
        int sc = score(id);
        Set<String> have = granted.computeIfAbsent(id, k -> new HashSet<>());
        for (Tier t : tiers()) {
            boolean want = t.has(sc);
            if (want && !have.contains(t.id())) {
                try {
                    String desc = t.at() > 0 ? "인기도 " + t.at() + " 이상" : "인기도 " + t.at() + " 이하";
                    s.getClass().getMethod("grant", UUID.class, String.class, String.class, String.class)
                            .invoke(s, id, "pop_" + t.id(), t.display(), desc);
                    have.add(t.id());
                    dirty = true;
                } catch (Throwable e) {
                    plugin.getLogger().warning("인기도 칭호 지급 실패: " + e);
                }
            } else if (!want && have.contains(t.id())) {
                try {
                    s.getClass().getMethod("revoke", UUID.class, String.class).invoke(s, id, "pop_" + t.id());
                    have.remove(t.id());
                    dirty = true;
                    Player p = Bukkit.getPlayer(id);
                    if (p != null) plugin.msg(p, "&7인기도 구간을 벗어나서 칭호 " + t.display() + " &7가 없어졌어요.");
                } catch (NoSuchMethodException e) {
                    // 옛 CH-RPGcore: 칭호 빼기 없음
                } catch (Throwable e) {
                    plugin.getLogger().warning("인기도 칭호 회수 실패: " + e);
                }
            }
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        if (!p.getName().equals(names.get(p.getUniqueId())) && score.containsKey(p.getUniqueId())) {
            names.put(p.getUniqueId(), p.getName());
            dirty = true;
        }
        Bukkit.getScheduler().runTaskLater(plugin, () -> { if (p.isOnline()) syncTitles(p.getUniqueId()); }, 40L);
    }

    // ------------------------------------------------------------------ 명령어

    private String nameOf(UUID id) {
        Player on = Bukkit.getPlayer(id);
        if (on != null) return plugin.playerMenu().label(on);
        String n = names.get(id);
        return n == null ? "?" : n;
    }

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (a.length > 0 && (a[0].equals("랭킹") || a[0].equals("순위"))) {
            List<Map.Entry<UUID, Integer>> list = new ArrayList<>(score.entrySet());
            list.sort((x, y) -> Integer.compare(y.getValue(), x.getValue()));
            plugin.msg(s, "&d♥ 인기도 랭킹");
            int n = 0;
            for (Map.Entry<UUID, Integer> en : list) {
                if (en.getValue() <= 0 || ++n > 10) break;
                String medal = n == 1 ? "&6" : n == 2 ? "&f" : n == 3 ? "&c" : "&7";
                plugin.msg(s, medal + n + "위 &f" + nameOf(en.getKey()) + " &d♥ " + en.getValue());
            }
            if (n == 0) plugin.msg(s, "&7아직 아무도 없어요.");
            if (s instanceof Player p) plugin.msg(s, "&7내 인기도 &f" + score(p.getUniqueId()) + " &7(" + rank(p.getUniqueId()) + "위)");
            return true;
        }
        if (a.length > 0 && a[0].equals("설정")) {
            if (!s.hasPermission("chplay.admin")) {
                plugin.msg(s, "&c관리자만 쓸 수 있어요.");
                return true;
            }
            if (a.length < 3) {
                plugin.msg(s, "&7/인기도 설정 <마크닉> <값>");
                return true;
            }
            OfflinePlayer op = Bukkit.getOfflinePlayerIfCached(a[1]);
            if (op == null) {
                plugin.msg(s, "&c그런 플레이어를 못 찾았어요.");
                return true;
            }
            int v;
            try {
                v = Integer.parseInt(a[2]);
            } catch (NumberFormatException e) {
                plugin.msg(s, "&c값은 숫자로 써 주세요.");
                return true;
            }
            score.put(op.getUniqueId(), v);
            if (op.getName() != null) names.put(op.getUniqueId(), op.getName());
            dirty = true;
            syncTitles(op.getUniqueId());
            plugin.msg(s, "&a" + op.getName() + "의 인기도를 " + v + "(으)로 바꿨어요.");
            return true;
        }
        if (!(s instanceof Player p)) return true;
        UUID id = p.getUniqueId();
        plugin.msg(p, "&d♥ 내 인기도 &f" + score(id) + " &7(" + rank(id) + "위)");
        plugin.msg(p, "&7오늘 줄 수 있는 횟수 &f" + left(p) + "/" + perDay() + " &8(자정에 다시 생겨요)");
        plugin.msg(p, "&7다른 플레이어를 &f마우스 휠 클릭&7해서 올리거나 내려요. &8(모드 필요)");
        StringJoiner tj = new StringJoiner("&7, ");
        for (Tier t : tiers()) tj.add(t.display() + " &8" + (t.at() > 0 ? t.at() + "↑" : t.at() + "↓"));
        plugin.msg(p, "&7구간 칭호: " + tj);
        plugin.msg(p, "&7/인기도 랭킹 &8- 상위 10명");
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        if (a.length == 1) {
            List<String> out = new ArrayList<>(List.of("랭킹"));
            if (s.hasPermission("chplay.admin")) out.add("설정");
            return out;
        }
        if (a.length == 2 && a[0].equals("설정")) {
            List<String> out = new ArrayList<>();
            for (Player o : Bukkit.getOnlinePlayers()) out.add(o.getName());
            return out;
        }
        return List.of();
    }

    // ------------------------------------------------------------------ 저장

    private void load() {
        if (!file.exists()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        day = y.getString("day", "");
        ConfigurationSection pl = y.getConfigurationSection("players");
        if (pl == null) return;
        for (String k : pl.getKeys(false)) {
            UUID id;
            try {
                id = UUID.fromString(k);
            } catch (IllegalArgumentException e) {
                continue;
            }
            ConfigurationSection s = pl.getConfigurationSection(k);
            if (s == null) continue;
            if (s.contains("score")) score.put(id, s.getInt("score"));
            if (s.contains("name")) names.put(id, s.getString("name"));
            if (s.getInt("used", 0) > 0) used.put(id, s.getInt("used"));
            List<String> g = s.getStringList("titles");
            if (!g.isEmpty()) granted.put(id, new HashSet<>(g));
        }
    }

    public synchronized void save() {
        dirty = false;
        YamlConfiguration y = new YamlConfiguration();
        y.set("day", day);
        Set<UUID> all = new HashSet<>(score.keySet());
        all.addAll(used.keySet());
        all.addAll(granted.keySet());
        for (UUID id : all) {
            String b = "players." + id + ".";
            if (score.containsKey(id)) y.set(b + "score", score.get(id));
            if (names.containsKey(id)) y.set(b + "name", names.get(id));
            if (used.containsKey(id)) y.set(b + "used", used.get(id));
            Set<String> g = granted.get(id);
            if (g != null && !g.isEmpty()) y.set(b + "titles", new ArrayList<>(g));
        }
        try {
            y.save(file);
        } catch (Exception e) {
            plugin.getLogger().warning("popularity.yml 저장 실패: " + e);
        }
    }
}
