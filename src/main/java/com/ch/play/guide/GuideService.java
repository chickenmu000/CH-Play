package com.ch.play.guide;

import com.ch.play.CHPlay;
import com.ch.play.Mythic;
import com.ch.play.Net;
import com.ch.play.Text;
import net.kyori.adventure.title.Title;
import org.bukkit.*;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.time.Duration;
import java.util.*;

/**
 * 처음 오면 하는 가이드 퀘스트 (14단계)
 *  1 훈련장 펠 잡기 · 2 별명 · 3 마을 · 4 야생 가기 · 5 하급 제작대 · 6 스피어 · 너클 만들기 · 7 야생 펠 잡기 · 8 상점에 팔기
 *  9 장비 끼기 · 10 스킬 쓰기 · 11 작업장 · 음식통 · 12 강화 · 13 감정 · 14 파티 · 레이드 입장
 *  - 8단계를 마치면 칭호. 9단계부터(전투 · 레이드)는 /가이드 포기 로 그만둘 수 있어요 (칭호 · 받은 보상 그대로)
 *  - 단계마다 골드 · 재료 보상 (config guide.rewards.<단계>)
 *  - 단계마다 목표 위치(관리자가 /가이드관리 위치 <단계>)가 있으면 모드 화면에 표시 + 남은 거리
 *  - 다 하면 칭호 [새내기 탈출]
 *  서버 → 클라: gd|제목|단계|전체|설명|목표\u001F현재\u001F필요|...  ·  gd (끄기)
 *              wp|x|y|z|이름  ·  wp (끄기)
 */
public final class GuideService implements Listener, TabExecutor {

    record Step(String title, String desc, String[] goals) {}

    static final Step[] STEPS = {
            new Step("훈련장에서 펠 잡기", "너클로 펠을 때려 체력을 깎고, 스피어를 들고 Q를 꾹 눌러 조준 → Q로 던져요.", new String[]{"펠 1마리 잡기"}),
            new Step("별명 정하기", "/별명 <한글 별명> 으로 나만의 별명을 정해요.", new String[]{"별명 바꾸기"}),
            new Step("마을 만들기 · 들어가기", "/마을 생성 <이름> 으로 만들거나, 친구에게 초대받아 /마을 수락 해요.", new String[]{"마을 만들기 또는 가입하기"}),
            new Step("야생으로 가기", "/스폰 을 입력하고, 앞에 있는 포탈을 타 야생으로 가요.", new String[]{"야생 도착"}),
            new Step("하급 제작대 만들기", "/연구소 에서 하급 제작대를 연구하고 만들어요.", new String[]{"하급 제작대 만들기"}),
            new Step("스피어 · 너클 만들기", "/연구소 에서 펠 스피어 · 타격 너클을 연구하고, 하급 제작대에서 만들어요.", new String[]{"펠 스피어 만들기", "타격 너클 만들기"}),
            new Step("야생에서 펠 잡기", "야생에 돌아다니는 펠을 직접 만든 너클과 스피어로 잡아요.", new String[]{"야생 펠 1마리 잡기"}),
            new Step("상점에 팔아 보기", "/스폰 의 상점가 판매소에서 아무 물건이나 팔아요.", new String[]{"물건 1개 팔기"}),
            new Step("장비 끼기", "G 키로 장비창을 열고 무기를 껴요. 낀 무기에 따라 직업이 정해져요.", new String[]{"장비창에 무기 끼기"}),
            new Step("스킬 써 보기", "스킬창에서 스킬을 확인하고, 스킬 키로 한 번 써 봐요. (평타 제외)", new String[]{"스킬 1번 쓰기"}),
            new Step("작업장에서 펠 일 시키기", "내 땅에 작업장을 놓고 펠을 배치해요. 음식통에 먹이를 넣으면 배고픈 펠이 알아서 먹어요.", new String[]{"작업장에 펠 배치", "음식통에 먹이 넣기"}),
            new Step("장비 강화하기", "/강화 → 강화하기 에서 장비를 한 번 강화해요. (실패해도 괜찮아요)", new String[]{"강화 1번 하기"}),
            new Step("장비 감정하기", "/강화 → 감정하기 에서 장비에 옵션을 붙여요. 심연 조각이 필요해요.", new String[]{"감정 1번 하기"}),
            new Step("첫 레이드 가 보기", "/파티 초대 <이름> 으로 파티를 만들고, 레이드 포탈에서 첫 레이드에 입장해요.", new String[]{"파티 만들기", "레이드 입장"}),
    };

    /** 이 단계(0부터)를 마치면 칭호 */
    static final int TITLE_AFTER = 7;
    /** 이 단계(0부터)부터는 /가이드 포기 가능 */
    static final int OPTIONAL_FROM = 8;

    /** 기본 보상: 단계(1부터) → {골드, 재료...} ("재료ID:개수", 바닐라는 "OAK_LOG:16") */
    static final Object[][] DEFAULT_REWARDS = {
            {1, 1000, "펠먹이:8"},
            {2, 1000},
            {3, 2000},
            {4, 2000, "섬유:8"},
            {5, 3000, "단단한판자:8"},
            {6, 3000, "강철:4"},
            {7, 5000, "펠먹이:16"},
            {8, 5000},
            {9, 5000},
            {10, 5000},
            {11, 5000, "펠먹이:16"},
            {12, 20000, "심연조각:1"},
            {13, 10000},
            {14, 30000, "심연조각:2"},
    };

    static final class Prog {
        int step;          // 0부터. STEPS.length = 끝
        boolean skipped;
        boolean kit;
        final int[] cur = new int[2];
        String nickBase;
        int sphereMin = -1, knuckleMin = -1;
        /** 단계 끝 → 다음 단계 시작 사이 (2초) : 이때는 확인 · 표시를 쉬어요 */
        transient boolean waiting;
        /** 9단계부터 그만둔 사람 (/가이드 다시 로 이어서) */
        boolean gaveUp;
    }

    private final CHPlay plugin;
    private final File file;
    private final Map<UUID, Prog> data = new HashMap<>();
    private final Map<Integer, Location> waypoints = new HashMap<>();
    private final Map<UUID, UUID> guidePal = new HashMap<>();
    private final Map<UUID, String> lastSent = new HashMap<>();
    private final Set<UUID> skipAsk = new HashSet<>();
    private boolean dirty;
    private final BukkitTask task;

    public GuideService(CHPlay plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "guide.yml");
        load();
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 40L, 20L);
        actionListener = (p, kind) -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (!p.isOnline()) return;
            onAction(p, kind);
            var ach = plugin.achievements();
            if (ach == null) return;
            if (kind.equals("upgrade")) {
                ach.add(p, "upgrade", 1);
                ach.check(p, "upgrade_max");
            } else if (kind.equals("appraise")) {
                ach.add(p, "appraise", 1);
                ach.check(p, "lines_max");
            }
        });
        try {
            com.ch.rpgcore.api.ActionHook.listen(actionListener);
        } catch (Throwable t) {
            plugin.getLogger().warning("[가이드] CH-RPGcore 가 옛 버전이라 스킬 · 강화 · 감정 단계를 확인할 수 없어요. (CH-RPGcore 1.32.0 이상 필요)");
        }
    }

    private java.util.function.BiConsumer<Player, String> actionListener;

    public void shutdown() {
        task.cancel();
        try {
            com.ch.rpgcore.api.ActionHook.unlisten(actionListener);
        } catch (Throwable ignored) {
        }
        for (UUID id : guidePal.values()) {
            Entity e = Bukkit.getEntity(id);
            if (e != null) e.remove();
        }
        save();
    }

    // ------------------------------------------------------------------ 저장

    private void load() {
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection w = y.getConfigurationSection("waypoints");
        if (w != null) for (String k : w.getKeys(false)) {
            try {
                Location l = w.getLocation(k);
                if (l != null) waypoints.put(Integer.parseInt(k), l);
            } catch (Exception ignored) {
            }
        }
        ConfigurationSection ps = y.getConfigurationSection("players");
        if (ps != null) for (String k : ps.getKeys(false)) {
            ConfigurationSection c = ps.getConfigurationSection(k);
            if (c == null) continue;
            Prog g = new Prog();
            g.step = c.getInt("step");
            g.skipped = c.getBoolean("skipped");
            g.kit = c.getBoolean("kit");
            g.cur[0] = c.getInt("c0");
            g.cur[1] = c.getInt("c1");
            g.nickBase = c.getString("nick");
            g.sphereMin = c.getInt("smin", -1);
            g.knuckleMin = c.getInt("kmin", -1);
            g.gaveUp = c.getBoolean("gaveup");
            try {
                data.put(UUID.fromString(k), g);
            } catch (IllegalArgumentException ignored) {
            }
        }
    }

    public void save() {
        YamlConfiguration y = new YamlConfiguration();
        for (var e : waypoints.entrySet()) y.set("waypoints." + e.getKey(), e.getValue());
        for (var e : data.entrySet()) {
            String k = "players." + e.getKey();
            Prog g = e.getValue();
            y.set(k + ".step", g.step);
            if (g.skipped) y.set(k + ".skipped", true);
            if (g.kit) y.set(k + ".kit", true);
            if (g.cur[0] != 0) y.set(k + ".c0", g.cur[0]);
            if (g.cur[1] != 0) y.set(k + ".c1", g.cur[1]);
            if (g.nickBase != null) y.set(k + ".nick", g.nickBase);
            if (g.sphereMin >= 0) y.set(k + ".smin", g.sphereMin);
            if (g.knuckleMin >= 0) y.set(k + ".kmin", g.knuckleMin);
            if (g.gaveUp) y.set(k + ".gaveup", true);
        }
        try {
            y.save(file);
        } catch (Exception ex) {
            plugin.getLogger().warning("guide.yml 저장 실패: " + ex);
        }
        dirty = false;
    }

    // ------------------------------------------------------------------ 진행

    private boolean active(Prog g) {
        return g != null && !g.skipped && !g.gaveUp && g.step < STEPS.length && !g.waiting;
    }

    private Prog prog(Player p) {
        return data.get(p.getUniqueId());
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!p.isOnline()) return;
            Prog g = prog(p);
            if (g == null) {
                if (!plugin.getConfig().getBoolean("guide.enabled", true)) return;
                g = new Prog();
                data.put(p.getUniqueId(), g);
                dirty = true;
                say(p, "&e✦ 치킨월드에 오신 걸 환영해요! &f가이드를 따라 하나씩 해 보세요. &8(/가이드 · 건너뛰기: /가이드 건너뛰기)");
                beginStep(p, g);
            } else if (active(g)) {
                lastSent.remove(p.getUniqueId());
                say(p, "&e✦ 가이드 " + (g.step + 1) + "/" + STEPS.length + " &f" + STEPS[g.step].title + " &7- " + STEPS[g.step].desc);
                if (g.step >= OPTIONAL_FROM) say(p, "&8  전투 · 레이드 가이드는 안 해도 돼요: /가이드 포기");
            }
        }, 60L);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        lastSent.remove(id);
        skipAsk.remove(id);
        UUID pal = guidePal.remove(id);
        if (pal != null) {
            Entity ent = Bukkit.getEntity(pal);
            if (ent != null) ent.remove();
        }
    }

    /** 단계 시작: 기준값 기억 · 지급 · 바로 끝난 단계면 넘기기 */
    private void beginStep(Player p, Prog g) {
        g.cur[0] = 0;
        g.cur[1] = 0;
        g.sphereMin = -1;
        g.knuckleMin = -1;
        g.nickBase = null;
        lastSent.remove(p.getUniqueId());
        dirty = true;
        if (!active(g)) return;
        Step s = STEPS[g.step];
        switch (g.step) {
            case 0 -> giveKit(p, g);
            case 1 -> g.nickBase = nick(p.getUniqueId());
            case 5 -> {
                g.sphereMin = sphereCount(p);
                g.knuckleMin = knuckleCount(p);
            }
            default -> {
            }
        }
        p.showTitle(Title.title(Text.c("&e가이드 " + (g.step + 1) + "/" + STEPS.length), Text.c("&f" + s.title),
                Title.Times.times(Duration.ofMillis(200), Duration.ofMillis(2200), Duration.ofMillis(500))));
        p.playSound(p.getLocation(), Sound.UI_TOAST_IN, 0.8f, 1.2f);
        say(p, "&e✦ 가이드 " + (g.step + 1) + "/" + STEPS.length + " &f" + s.title);
        say(p, "&7  " + s.desc + (waypoints.containsKey(g.step + 1) ? " &8(목표 위치가 표시돼요)" : ""));
        if (g.step == OPTIONAL_FROM) say(p, "&8  여기부터는 전투 · 레이드 가이드예요. 안 하려면 /가이드 포기 (칭호 · 보상은 그대로)");
        // 이미 해 둔 것이면 바로 다음
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline()) check(p);
        }, 20L);
    }

    private void giveKit(Player p, Prog g) {
        if (g.kit) return;
        g.kit = true;
        List<ItemStack> items = new ArrayList<>();
        var sp = plugin.pals() == null ? null : plugin.pals().spheres().values().stream()
                .min(Comparator.comparingInt((com.ch.play.pal.PalRegistry.Sphere s) -> s.tier).thenComparingDouble(s -> s.power)).orElse(null);
        if (sp != null) items.add(plugin.pals().sphereItem(sp, plugin.getConfig().getInt("guide.kit-spheres", 5)));
        var k = plugin.knuckles() == null ? null : plugin.knuckles().all().values().stream()
                .min(Comparator.comparingInt(x -> x.grade)).orElse(null);
        if (k != null) items.add(plugin.knuckles().item(k));
        for (ItemStack it : items)
            p.getInventory().addItem(it).values().forEach(x -> p.getWorld().dropItemNaturally(p.getLocation(), x));
        if (!items.isEmpty()) say(p, "&a연습용 스피어와 너클을 받았어요!");
    }

    private void complete(Player p, Prog g) {
        if (g.waiting) return;
        int done = g.step;
        g.step++;
        g.waiting = true;
        dirty = true;
        removePal(p);
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.7f, 1.3f);
        say(p, "&a✔ 가이드 " + (done + 1) + "/" + STEPS.length + " 완료! &f" + STEPS[done].title);
        int rp = plugin.getConfig().getInt("guide.research-points-per-step", 1);
        if (rp > 0 && plugin.tech() != null) {
            var d = plugin.tech().data(p);
            d.points += rp;
            plugin.tech().save(p.getUniqueId());
            if (plugin.pioneer() != null) plugin.pioneer().sendHud(p);
            say(p, "&e연구 포인트 +" + rp + " &7(지금 " + d.points + ") &8- /연구소");
        }
        giveReward(p, done + 1);
        if (done == TITLE_AFTER) giveTitle(p);
        if (g.step >= STEPS.length) {
            g.waiting = false;
            finish(p);
            return;
        }
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            g.waiting = false;
            if (p.isOnline()) beginStep(p, g);
        }, 40L);
    }

    /** 8단계를 마치면: 칭호 (이미 있으면 조용히) */
    private void giveTitle(Player p) {
        String id = plugin.getConfig().getString("guide.title-id", "guide_rookie");
        String disp = plugin.getConfig().getString("guide.title", "&a[새내기 탈출]");
        if (!grantTitle(p, id, disp)) return;
        p.showTitle(Title.title(Text.c("&6새내기 탈출!"), Text.c("&f칭호 " + disp + " &f을(를) 받았어요"),
                Title.Times.times(Duration.ofMillis(300), Duration.ofMillis(3000), Duration.ofMillis(700))));
        p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.8f, 1f);
        p.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING, p.getLocation().add(0, 1, 0), 60, 0.5, 0.8, 0.5, 0.4);
        say(p, "&6✦ 칭호 " + disp + " &6를 받았어요! &7(/칭호 에서 달아요)");
    }

    /** 단계(1부터) 보상: config guide.rewards.<단계>.gold / items, 없으면 기본값 */
    private void giveReward(Player p, int stepNo) {
        long gold = 0;
        List<String> items = new ArrayList<>();
        ConfigurationSection c = plugin.getConfig().getConfigurationSection("guide.rewards." + stepNo);
        if (c != null) {
            gold = c.getLong("gold", 0);
            items.addAll(c.getStringList("items"));
        } else {
            for (Object[] r : DEFAULT_REWARDS) {
                if ((int) r[0] != stepNo) continue;
                gold = ((Number) r[1]).longValue();
                for (int i = 2; i < r.length; i++) items.add((String) r[i]);
            }
        }
        List<String> got = new ArrayList<>();
        if (gold > 0 && plugin.economy() != null && plugin.economy().ok() && plugin.economy().deposit(p, gold))
            got.add("&6" + String.format("%,d", gold) + "G");
        for (String spec : items) {
            ItemStack it = rewardItem(spec);
            if (it == null) {
                plugin.getLogger().warning("[가이드] 보상 아이템을 모르겠어요: " + spec);
                continue;
            }
            p.getInventory().addItem(it).values().forEach(x -> p.getWorld().dropItemNaturally(p.getLocation(), x));
            got.add("&f" + com.ch.play.Ko.name(it) + " x" + it.getAmount());
        }
        if (!got.isEmpty()) say(p, "&e보상: " + String.join("&7, ", got));
    }

    /** "재료ID:개수" (CH 재료) 또는 "OAK_LOG:16" (바닐라) */
    static ItemStack rewardItem(String spec) {
        if (spec == null || spec.isBlank()) return null;
        String id = spec.trim();
        int n = 1;
        int i = id.lastIndexOf(':');
        if (i > 0) {
            try {
                n = Math.max(1, Math.min(64, Integer.parseInt(id.substring(i + 1).trim())));
                id = id.substring(0, i).trim();
            } catch (NumberFormatException ignored) {
            }
        }
        ItemStack it = com.ch.play.station.Materials.byId(id, n);
        if (it != null) return it;
        Material m = Material.matchMaterial(id);
        return m == null || !m.isItem() || m.isAir() ? null : new ItemStack(m, n);
    }

    private void finish(Player p) {
        clearHud(p);
        giveTitle(p); // 관리자가 단계를 건너뛰게 한 경우를 위해 (이미 있으면 조용히)
        p.showTitle(Title.title(Text.c("&6가이드 완료!"), Text.c("&f이제 치킨월드를 마음껏 즐겨요"),
                Title.Times.times(Duration.ofMillis(300), Duration.ofMillis(3000), Duration.ofMillis(700))));
        p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.8f, 1f);
        say(p, "&6✦ 가이드를 모두 마쳤어요!");
        if (plugin.achievements() != null) plugin.achievements().add(p, "guide", 1);
    }

    // ------------------------------------------------------------------ 이벤트 (다른 기능이 불러요)

    /** 펠을 잡았을 때 */
    public void onCapture(Player p, World w) {
        Prog g = prog(p);
        if (!active(g)) return;
        boolean tuto = w.getName().equals(plugin.getConfig().getString("guide.tutorial-world", "tuto"));
        if (g.step == 0 || (g.step == 6 && !tuto)) {
            g.cur[0] = 1;
            complete(p, g);
        }
    }

    /** 연구소에서 만들었을 때 (ref = 기술 ref) */
    public void onBuild(Player p, String ref) {
        Prog g = prog(p);
        if (active(g) && g.step == 4 && ref.equals(plugin.getConfig().getString("guide.bench-ref", "station:제작_하급"))) {
            g.cur[0] = 1;
            complete(p, g);
        }
    }

    /** 상점에 팔았을 때 */
    public void onSell(Player p) {
        Prog g = prog(p);
        if (active(g) && g.step == 7) {
            g.cur[0] = 1;
            complete(p, g);
        }
    }

    /** CH-RPGcore 알림 (스킬 · 강화 · 감정) */
    public void onAction(Player p, String kind) {
        Prog g = prog(p);
        if (!active(g)) return;
        if ((g.step == 9 && kind.equals("skill")) || (g.step == 11 && kind.equals("upgrade")) || (g.step == 12 && kind.equals("appraise"))) {
            g.cur[0] = 1;
            complete(p, g);
        }
    }

    /** 레이드에 들어갔을 때 */
    public void onRaidEnter(Player p) {
        Prog g = prog(p);
        if (active(g) && g.step == 13) {
            g.cur[0] = 1;
            g.cur[1] = 1;
            complete(p, g);
        }
    }

    // ------------------------------------------------------------------ 1초마다

    private void tick() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            Prog g = prog(p);
            if (!active(g)) continue;
            check(p);
            if (!active(g)) continue;
            guidePalTick(p, g);
            sendHud(p, g);
        }
        if (dirty) save();
    }

    /** 지켜보는 단계 확인 */
    private void check(Player p) {
        Prog g = prog(p);
        if (!active(g)) return;
        switch (g.step) {
            case 1 -> {
                String n = nick(p.getUniqueId());
                if (!n.isEmpty() && !n.equals(g.nickBase == null ? "" : g.nickBase)) complete(p, g);
            }
            case 2 -> {
                if (plugin.villages() != null && plugin.villages().of(p.getUniqueId()) != null) complete(p, g);
            }
            case 3 -> {
                if (p.getWorld().getName().equals(plugin.getConfig().getString("guide.wild-world", "adventure"))) complete(p, g);
            }
            case 4 -> {
                if (builtBench(p)) complete(p, g);
            }
            case 8 -> {
                if (hasWeapon(p)) complete(p, g);
            }
            case 10 -> {
                if (g.cur[0] == 0 && hasWorker(p)) {
                    g.cur[0] = 1;
                    dirty = true;
                    say(p, "&a✔ 작업장에 펠을 배치했어요!");
                }
                if (g.cur[1] == 0 && hasFood(p)) {
                    g.cur[1] = 1;
                    dirty = true;
                    say(p, "&a✔ 음식통에 먹이를 넣었어요!");
                }
                if (g.cur[0] > 0 && g.cur[1] > 0) complete(p, g);
            }
            case 13 -> {
                int v = plugin.party() != null && plugin.party().of(p.getUniqueId()) != null ? 1 : 0;
                if (v != g.cur[0]) {
                    g.cur[0] = v;
                    dirty = true;
                }
            }
            case 5 -> {
                int s = sphereCount(p), k = knuckleCount(p);
                if (g.sphereMin < 0 || s < g.sphereMin) g.sphereMin = s;
                if (g.knuckleMin < 0 || k < g.knuckleMin) g.knuckleMin = k;
                if (s > g.sphereMin && g.cur[0] == 0) {
                    g.cur[0] = 1;
                    dirty = true;
                    say(p, "&a✔ 펠 스피어를 만들었어요!");
                }
                if (k > g.knuckleMin && g.cur[1] == 0) {
                    g.cur[1] = 1;
                    dirty = true;
                    say(p, "&a✔ 타격 너클을 만들었어요!");
                }
                if (g.cur[0] > 0 && g.cur[1] > 0) complete(p, g);
            }
            default -> {
            }
        }
    }

    private boolean builtBench(Player p) {
        if (plugin.tech() == null) return false;
        String ref = plugin.getConfig().getString("guide.bench-ref", "station:제작_하급");
        var d = plugin.tech().data(p);
        for (var e : plugin.tech().entries().values())
            if (e.ref.equals(ref) && d.built.contains(e.id)) return true;
        return false;
    }

    private boolean hasWeapon(Player p) {
        try {
            com.ch.rpgcore.CHRPGCore core = com.ch.rpgcore.CHRPGCore.get();
            return core != null && core.job(p) != null;
        } catch (Throwable t) {
            return false;
        }
    }

    private boolean hasWorker(Player p) {
        if (plugin.stations() == null) return false;
        UUID me = p.getUniqueId();
        for (var st : plugin.stations().all()) {
            for (var w : st.workers) if (me.equals(w.owner())) return true;
        }
        return false;
    }

    private boolean hasFood(Player p) {
        if (plugin.food() == null) return false;
        UUID me = p.getUniqueId();
        for (var b : plugin.food().all()) {
            if (!me.equals(b.owner)) continue;
            for (ItemStack it : b.getInventory().getContents()) if (it != null && !it.getType().isAir()) return true;
        }
        return false;
    }

    private int sphereCount(Player p) {
        if (plugin.pals() == null) return 0;
        int n = 0;
        for (ItemStack it : p.getInventory().getContents()) if (plugin.pals().sphereOf(it) != null) n += it.getAmount();
        return n;
    }

    private int knuckleCount(Player p) {
        if (plugin.knuckles() == null) return 0;
        int n = 0;
        for (ItemStack it : p.getInventory().getContents()) if (plugin.knuckles().of(it) != null) n += it.getAmount();
        return n;
    }

    // ------------------------------------------------------------------ 가이드 펠 (1단계)

    private void guidePalTick(Player p, Prog g) {
        if (g.step != 0) return;
        Location at = waypoints.get(1);
        if (at == null || at.getWorld() != p.getWorld() || at.distanceSquared(p.getLocation()) > 40 * 40) return;
        UUID cur = guidePal.get(p.getUniqueId());
        Entity e = cur == null ? null : Bukkit.getEntity(cur);
        if (e != null && e.isValid() && !e.isDead()) return;
        String mob = guideMob();
        if (mob == null || !Mythic.available()) return;
        Entity spawned = Mythic.spawn(mob, at.clone().add(0, 0.2, 0), 1);
        if (spawned != null) {
            guidePal.put(p.getUniqueId(), spawned.getUniqueId());
            spawned.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, spawned.getLocation().add(0, 0.6, 0), 20, 0.4, 0.4, 0.4, 0);
        }
    }

    private String guideMob() {
        if (plugin.pals() == null) return null;
        String id = plugin.getConfig().getString("guide.pal", "training_squirrel");
        com.ch.play.pal.PalType t = id.isEmpty() ? null : plugin.pals().type(id);
        if (t == null) t = plugin.pals().types().values().stream()
                .filter(x -> !x.mobs().isEmpty())
                .min(Comparator.comparingInt(com.ch.play.pal.PalType::requiredTier).thenComparingInt(x -> x.rarity)).orElse(null);
        if (t == null) return null;
        for (String m : t.mobs()) if (Mythic.exists(m)) return m;
        return null;
    }

    private void removePal(Player p) {
        UUID id = guidePal.remove(p.getUniqueId());
        if (id == null) return;
        Entity e = Bukkit.getEntity(id);
        if (e != null && e.isValid()) e.remove();
    }

    // ------------------------------------------------------------------ 화면

    private static String c(String s) {
        return s.replace("|", "/").replace("\u001F", " ").replace("\u001E", " ");
    }

    private void sendHud(Player p, Prog g) {
        Step s = STEPS[g.step];
        Location wp = waypoints.get(g.step + 1);
        boolean here = wp != null && wp.getWorld() == p.getWorld();
        if (Net.modded(p)) {
            StringJoiner j = new StringJoiner("|");
            j.add("gd").add(c(s.title)).add(String.valueOf(g.step + 1)).add(String.valueOf(STEPS.length)).add(c(s.desc));
            for (int i = 0; i < s.goals.length; i++) j.add(c(s.goals[i]) + "\u001F" + g.cur[i] + "\u001F1");
            String msg = j + (here ? "\n" + wpMsg(wp, s) : "\nwp");
            if (!msg.equals(lastSent.get(p.getUniqueId()))) {
                lastSent.put(p.getUniqueId(), msg);
                Net.send(p, j.toString());
                Net.send(p, here ? wpMsg(wp, s) : "wp");
            }
        } else if (here) {
            double d = wp.distance(p.getLocation());
            if (d > 3) p.sendActionBar(Text.c("&e가이드 &f" + s.title + " &7· 목표까지 &e" + Math.round(d) + "m " + arrow(p, wp)));
        }
    }

    private static String wpMsg(Location wp, Step s) {
        return "wp|" + String.format(Locale.ROOT, "%.1f|%.1f|%.1f", wp.getX(), wp.getY() + 1.2, wp.getZ()) + "|" + c(s.title);
    }

    private void clearHud(Player p) {
        lastSent.remove(p.getUniqueId());
        if (Net.modded(p)) {
            Net.send(p, "gd");
            Net.send(p, "wp");
        }
    }

    /** 바라보는 방향 기준 화살표 */
    private static String arrow(Player p, Location to) {
        double dx = to.getX() - p.getLocation().getX(), dz = to.getZ() - p.getLocation().getZ();
        double target = Math.toDegrees(Math.atan2(-dx, dz));
        double rel = ((target - p.getLocation().getYaw()) % 360 + 540) % 360 - 180;
        String[] a = {"↑", "↗", "→", "↘", "↓", "↙", "←", "↖"};
        return a[(int) Math.round(((rel + 360) % 360) / 45.0) % 8];
    }

    // ------------------------------------------------------------------ CH-RPGcore (별명 · 칭호)

    private Object social() {
        Plugin rpg = Bukkit.getPluginManager().getPlugin("CH-RPGcore");
        if (rpg == null || !rpg.isEnabled()) return null;
        try {
            return rpg.getClass().getMethod("social").invoke(rpg);
        } catch (Throwable t) {
            return null;
        }
    }

    private String nick(UUID id) {
        Object s = social();
        if (s == null) return "";
        try {
            Object r = s.getClass().getMethod("nick", UUID.class).invoke(s, id);
            return r == null ? "" : r.toString();
        } catch (Throwable t) {
            return "";
        }
    }

    private boolean grantTitle(Player p, String id, String disp) {
        Object s = social();
        if (s == null) return false;
        try {
            Object r = s.getClass().getMethod("grant", UUID.class, String.class, String.class, String.class)
                    .invoke(s, p.getUniqueId(), id, disp, "가이드 퀘스트를 모두 마쳤어요");
            return Boolean.TRUE.equals(r);
        } catch (Throwable e) {
            plugin.getLogger().warning("가이드 칭호 지급 실패: " + e);
            return false;
        }
    }

    // ------------------------------------------------------------------ 명령어

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (cmd.getName().equals("가이드관리")) return admin(s, a);
        if (!(s instanceof Player p)) return true;
        Prog g = prog(p);
        String sub = a.length > 0 ? a[0] : "";
        switch (sub) {
            case "포기" -> {
                if (!active(g)) {
                    say(p, "&7진행 중인 가이드가 없어요.");
                    return true;
                }
                if (g.step < OPTIONAL_FROM) {
                    say(p, "&7" + OPTIONAL_FROM + "단계까지는 꼭 해 주세요. &8(그래도 그만두려면 /가이드 건너뛰기 · 칭호 없음)");
                    return true;
                }
                giveUp(p, g);
            }
            case "건너뛰기" -> {
                if (!active(g)) {
                    say(p, "&7진행 중인 가이드가 없어요.");
                    return true;
                }
                if (g.step >= OPTIONAL_FROM) {
                    giveUp(p, g);
                    return true;
                }
                if (skipAsk.add(p.getUniqueId())) {
                    say(p, "&e정말 건너뛸까요? &7건너뛰면 칭호를 못 받아요. 한 번 더 &f/가이드 건너뛰기");
                    Bukkit.getScheduler().runTaskLater(plugin, () -> skipAsk.remove(p.getUniqueId()), 20L * 15);
                    return true;
                }
                skipAsk.remove(p.getUniqueId());
                g.skipped = true;
                dirty = true;
                removePal(p);
                clearHud(p);
                say(p, "&7가이드를 건너뛰었어요. 다시 하려면 &f/가이드 다시");
            }
            case "다시" -> {
                if (g != null && !g.skipped && g.step >= STEPS.length) {
                    say(p, "&7가이드를 이미 다 마쳤어요.");
                    return true;
                }
                if (g == null) {
                    g = new Prog();
                    data.put(p.getUniqueId(), g);
                }
                if (g.waiting) return true;
                g.skipped = false;
                g.gaveUp = false;
                beginStep(p, g);
            }
            default -> {
                if (g == null || g.skipped || g.gaveUp) {
                    say(p, "&7가이드가 꺼져 있어요. &f/가이드 다시 &7로 이어서 할 수 있어요.");
                } else if (g.step >= STEPS.length) {
                    say(p, "&a가이드를 모두 마쳤어요!");
                } else {
                    Step st = STEPS[g.step];
                    say(p, "&e✦ 가이드 " + (g.step + 1) + "/" + STEPS.length + " &f" + st.title);
                    say(p, "&7  " + st.desc);
                    for (int i = 0; i < st.goals.length; i++)
                        say(p, (g.cur[i] > 0 ? "&a  ✔ " : "&7  · ") + st.goals[i]);
                    say(p, g.step >= OPTIONAL_FROM ? "&8  /가이드 포기 : 전투 · 레이드 가이드 그만두기 (칭호 · 보상 그대로)"
                            : "&8  /가이드 건너뛰기 : 건너뛰기 (칭호 없음)");
                }
            }
        }
        return true;
    }

    private boolean admin(CommandSender s, String[] a) {
        if (!s.hasPermission("chplay.admin")) {
            plugin.msg(s, "&c권한이 없어요.");
            return true;
        }
        String sub = a.length > 0 ? a[0] : "";
        switch (sub) {
            case "위치" -> {
                if (!(s instanceof Player p) || a.length < 2) {
                    plugin.msg(s, "&7/가이드관리 위치 <단계 1~" + STEPS.length + "> &8(지금 서 있는 곳)");
                    return true;
                }
                int n = num(a[1]);
                if (n < 1 || n > STEPS.length) {
                    plugin.msg(s, "&c단계는 1~" + STEPS.length + " 이에요.");
                    return true;
                }
                waypoints.put(n, p.getLocation().toBlockLocation().add(0.5, 0, 0.5));
                save();
                lastSent.clear();
                plugin.msg(s, "&a" + n + "단계(" + STEPS[n - 1].title + ") 목표 위치를 여기로 정했어요." + (n == 1 ? " &7(가이드 펠이 여기 나와요)" : ""));
            }
            case "위치삭제" -> {
                int n = a.length > 1 ? num(a[1]) : -1;
                if (waypoints.remove(n) != null) {
                    save();
                    lastSent.clear();
                    for (Player p : Bukkit.getOnlinePlayers()) if (Net.modded(p)) Net.send(p, "wp");
                    plugin.msg(s, "&a" + n + "단계 목표 위치를 지웠어요.");
                } else plugin.msg(s, "&7/가이드관리 위치삭제 <단계>");
            }
            case "목록" -> {
                for (int i = 0; i < STEPS.length; i++) {
                    Location l = waypoints.get(i + 1);
                    plugin.msg(s, "&e" + (i + 1) + ". &f" + STEPS[i].title + " &7" + (l == null ? "&8(위치 없음)"
                            : l.getWorld().getName() + " " + l.getBlockX() + " " + l.getBlockY() + " " + l.getBlockZ()));
                }
            }
            case "단계" -> {
                if (a.length < 3) {
                    plugin.msg(s, "&7/가이드관리 단계 <닉> <1~" + (STEPS.length + 1) + "> &8(" + (STEPS.length + 1) + " = 완료)");
                    return true;
                }
                Player t = Bukkit.getPlayerExact(a[1]);
                int n = num(a[2]);
                if (t == null || n < 1 || n > STEPS.length + 1) {
                    plugin.msg(s, "&c접속한 플레이어와 1~" + (STEPS.length + 1) + " 단계를 적어 주세요.");
                    return true;
                }
                Prog g = data.computeIfAbsent(t.getUniqueId(), k -> new Prog());
                g.skipped = false;
                g.gaveUp = false;
                removePal(t);
                if (n == STEPS.length + 1) {
                    g.step = STEPS.length;
                    dirty = true;
                    finish(t);
                } else {
                    g.step = n - 1;
                    beginStep(t, g);
                }
                plugin.msg(s, "&a" + t.getName() + " 가이드를 " + n + "단계로 옮겼어요.");
            }
            case "초기화" -> {
                if (a.length < 2) {
                    plugin.msg(s, "&7/가이드관리 초기화 <닉> &8(처음부터 다시 · 연습 도구도 다시 줘요)");
                    return true;
                }
                OfflinePlayer op = Bukkit.getOfflinePlayer(a[1]);
                data.remove(op.getUniqueId());
                dirty = true;
                Player t = op.getPlayer();
                if (t != null) {
                    removePal(t);
                    Prog g = new Prog();
                    data.put(t.getUniqueId(), g);
                    beginStep(t, g);
                }
                plugin.msg(s, "&a" + a[1] + " 의 가이드를 처음으로 돌렸어요.");
            }
            default -> {
                plugin.msg(s, "&e/가이드관리 위치 <단계> &7- 지금 서 있는 곳을 그 단계 목표로 (1단계 = 가이드 펠 나오는 곳)");
                plugin.msg(s, "&e/가이드관리 위치삭제 <단계> · 목록");
                plugin.msg(s, "&e/가이드관리 단계 <닉> <단계> · 초기화 <닉>");
            }
        }
        return true;
    }

    private void giveUp(Player p, Prog g) {
        g.gaveUp = true;
        dirty = true;
        removePal(p);
        clearHud(p);
        say(p, "&7전투 · 레이드 가이드를 그만뒀어요. 칭호와 받은 보상은 그대로예요. &8(다시 하려면 /가이드 다시)");
    }

    /** 가이드 말머리로 보내기 */
    private static void say(org.bukkit.command.CommandSender p, String m) {
        p.sendMessage(Text.c("&6[가이드] &f" + m.replaceFirst("^&e✦ 가이드 ", "&e")));
    }

    private static int num(String s) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        List<String> out = new ArrayList<>();
        if (cmd.getName().equals("가이드관리")) {
            if (a.length == 1) out.addAll(List.of("위치", "위치삭제", "목록", "단계", "초기화"));
            else if (a.length == 2 && (a[0].equals("위치") || a[0].equals("위치삭제")))
                for (int i = 1; i <= STEPS.length; i++) out.add(String.valueOf(i));
            else if (a.length == 2) for (Player p : Bukkit.getOnlinePlayers()) out.add(p.getName());
        } else if (a.length == 1) out.addAll(List.of("포기", "건너뛰기", "다시"));
        String last = a.length == 0 ? "" : a[a.length - 1];
        out.removeIf(x -> !x.startsWith(last));
        return out;
    }
}
