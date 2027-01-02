package com.ch.play.raid;

import com.ch.play.CHPlay;
import com.ch.play.Net;
import com.ch.play.Text;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

/**
 * 레이드
 *  - 입장 포탈에 들어가면 입장 화면(클라 모드): 보스 · 기대 보상 · 권장 장비 레벨 · 파티원 · [입장하기]
 *  - 파티 4명 필수, 파티장이 입장. 살아 있는 사람이 2명 이하가 되면 실패
 *  - 화면 위: 여러 줄 보스 체력바 + 남은 시간 · 오른쪽: 파티원 목록
 *  - 죽으면 살아 있는 파티원 관전, 모두 죽으면 실패
 *  - 보상: 골드 + 장비(관리자가 확률로 등록)
 *
 *  클라 ← raid_open|ID|단계|보스|권장레벨|파티장?|오늘횟수|최대|파티원(이름~uuid~상태;..)|보상(모양~이름~확률¦..)|안내
 *         raid_msg|글 · raid_close · raid_hud|단계|보스|체력|최대|줄|남은초|파티원(이름~체력%~직업~상태;..) · raid_end
 *  클라 → raid_enter|ID · raid_close · raid_leave
 */
public final class RaidService implements Listener, TabExecutor {

    static final class Reward {
        final ItemStack item;
        final double chance;

        Reward(ItemStack item, double chance) {
            this.item = item;
            this.chance = chance;
        }
    }

    /** 레이드 장신구 (CH-RPGcore 가 있을 때만) */
    AccessoryDrops accessories;

    static final class Def {
        final String id;
        int order;
        String stage, mob, boss;
        double hp = 100000;
        int lines = 10, level = 0, time = 900;
        double gold = 10000;
        /** 장신구 드랍 확률 % (파티원마다 따로) */
        double neckChance = 15, ringChance = 25;
        /** 권장 장비 점수 (0 = 없음). 예) 숙련자 +10 = 30 */
        int gear = 0;
        Location arena, bossAt;
        String portalWorld;
        int[] p1, p2;
        final List<Reward> rewards = new ArrayList<>();
        /** "남은줄:기믹" 예) 14:silence */
        final List<String> gimmicks = new ArrayList<>();

        Def(String id) {
            this.id = id;
        }

        boolean inPortal(Location l) {
            if (portalWorld == null || p1 == null || p2 == null || !l.getWorld().getName().equals(portalWorld)) return false;
            int x = l.getBlockX(), y = l.getBlockY(), z = l.getBlockZ();
            return x >= Math.min(p1[0], p2[0]) && x <= Math.max(p1[0], p2[0])
                    && y >= Math.min(p1[1], p2[1]) - 1 && y <= Math.max(p1[1], p2[1]) + 1
                    && z >= Math.min(p1[2], p2[2]) && z <= Math.max(p1[2], p2[2]);
        }
    }

    static final class Member {
        final UUID id;
        final String name;
        Location back;
        GameMode mode;
        boolean dead, left;
        /** 권장 장비 미달 배율 (피해량 · 치유량) */
        double mul = 1;
        /** 결과 화면: 준 피해 · 치유량 */
        double dealt, healed;

        Member(Player p) {
            this.id = p.getUniqueId();
            this.name = p.getName();
            this.back = p.getLocation();
            this.mode = p.getGameMode() == GameMode.SPECTATOR ? GameMode.SURVIVAL : p.getGameMode();
        }
    }

    final class Run {
        final Def def;
        final LinkedHashMap<UUID, Member> members = new LinkedHashMap<>();
        LivingEntity boss;
        long startAt, endAt;
        int phase; // 0 준비 · 1 전투 · 2 끝
        boolean moving;
        /** 입장 컷씬 끝나는 시각 (그 전엔 제자리) */
        long introUntil;
        double lastHp = -1, maxSet = -1;
        final Set<Integer> fired = new HashSet<>();
        RaidGimmicks.Gimmick gimmick;
        boolean test;
        long stunUntil;

        Run(Def def) {
            this.def = def;
        }

        List<Player> online() {
            List<Player> l = new ArrayList<>();
            for (Member m : members.values()) {
                if (m.left) continue;
                Player p = Bukkit.getPlayer(m.id);
                if (p != null) l.add(p);
            }
            return l;
        }

        Player aliveOther(UUID not) {
            for (Member m : members.values()) {
                if (m.dead || m.left || m.id.equals(not)) continue;
                Player p = Bukkit.getPlayer(m.id);
                if (p != null && !p.isDead()) return p;
            }
            return null;
        }

        /** 살아서 싸우는 사람 */
        List<Player> alive() {
            List<Player> l = new ArrayList<>();
            for (Member m : members.values()) {
                if (m.dead || m.left) continue;
                Player p = Bukkit.getPlayer(m.id);
                if (p != null && !p.isDead() && p.getGameMode() != GameMode.SPECTATOR) l.add(p);
            }
            return l;
        }

        boolean anyAlive() {
            for (Member m : members.values()) if (!m.dead && !m.left && Bukkit.getPlayer(m.id) != null) return true;
            return false;
        }
    }

    private final CHPlay plugin;
    private final File defFile, dataFile;
    final LinkedHashMap<String, Def> defs = new LinkedHashMap<>();
    final Map<String, Run> runs = new HashMap<>();
    private final Map<UUID, Run> byPlayer = new HashMap<>();
    /** 입장 화면을 보고 있는 사람 → 레이드 ID */
    private final Map<UUID, String> viewing = new HashMap<>();
    private final Map<UUID, Long> closedAt = new HashMap<>();
    private final Set<UUID> insidePortal = new HashSet<>();
    YamlConfiguration data;
    /** 통합 입장 포탈 (하나) */
    String portalWorld;
    int[] portal1, portal2;

    boolean inGlobalPortal(Location l) {
        if (portalWorld == null || portal1 == null || portal2 == null || !l.getWorld().getName().equals(portalWorld)) return false;
        int x = l.getBlockX(), y = l.getBlockY(), z = l.getBlockZ();
        return x >= Math.min(portal1[0], portal2[0]) && x <= Math.max(portal1[0], portal2[0])
                && y >= Math.min(portal1[1], portal2[1]) - 1 && y <= Math.max(portal1[1], portal2[1]) + 1
                && z >= Math.min(portal1[2], portal2[2]) && z <= Math.max(portal1[2], portal2[2]);
    }

    boolean portalReady() {
        return portalWorld != null && portal1 != null && portal2 != null;
    }
    private final BukkitTask task;

    public RaidService(CHPlay plugin) {
        this.plugin = plugin;
        this.defFile = new File(plugin.getDataFolder(), "raids.yml");
        this.dataFile = new File(plugin.getDataFolder(), "raid_players.yml");
        this.firsts = new RaidFirsts(new File(plugin.getDataFolder(), "raid_firsts.yml"), plugin.getLogger());
        load();
        if (Bukkit.getPluginManager().isPluginEnabled("CH-RPGcore")) {
            try {
                accessories = new AccessoryDrops(plugin);
            } catch (Throwable t) {
                plugin.getLogger().warning("레이드 장신구 드랍을 켜지 못했어요: " + t);
            }
            try {
                gearCheck = new GearCheck(plugin);
                com.ch.rpgcore.api.HealHook.multiplier = (c, t) -> mulOf(c) * mulOf(t) * overMul(c);
                try {
                    com.ch.rpgcore.api.HealHook.onHealed = (c, t, amount) -> {
                        Run r = byPlayer.get(c.getUniqueId());
                        if (r == null || r.phase == 2 || byPlayer.get(t.getUniqueId()) != r) return;
                        Member m = r.members.get(c.getUniqueId());
                        if (m != null) m.healed += amount;
                    };
                } catch (Throwable ignored) {
                    // CH-RPGcore 1.35.0 미만: 치유량은 0 으로 보여요
                }
            } catch (Throwable t) {
                plugin.getLogger().warning("레이드 권장 장비 치유 감소를 켜지 못했어요 (CH-RPGcore 1.26.0 이상 필요): " + t);
            }
        }
        data = YamlConfiguration.loadConfiguration(dataFile);
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, 5L);
        blockJournal = new File(plugin.getDataFolder(), "raid-blocks.yml");
        // 서버가 갑자기 꺼져서 기믹 블록이 남아 있으면 되돌려요 (월드가 다 열린 뒤)
        Bukkit.getScheduler().runTask(plugin, () -> {
            int n = WitherGimmicks.Blocks.recover(blockJournal);
            if (n > 0) plugin.getLogger().info("[레이드] 지난번 기믹 블록 " + n + "개를 원래대로 돌렸어요");
        });
    }

    private File blockJournal;

    GearCheck gearCheck;

    /** 레이드 중 권장 장비 미달이면 1 보다 작아요 */
    double mulOf(Player p) {
        if (p == null) return 1;
        Run r = byPlayer.get(p.getUniqueId());
        Member m = r == null ? null : r.members.get(p.getUniqueId());
        return m == null ? 1 : m.mul;
    }

    private final Map<UUID, double[]> overCache = new HashMap<>();

    /** 레이드 중 오버밸런스(무기 · 방어구 강화 차이)면 1 보다 작아요. 1초 동안 기억해요 */
    double overMul(Player p) {
        if (p == null || !byPlayer.containsKey(p.getUniqueId())) return 1;
        long now = System.currentTimeMillis();
        double[] c = overCache.get(p.getUniqueId());
        if (c != null && now - c[0] < 1000) return c[1];
        double v = 1;
        try {
            v = 1 - com.ch.rpgcore.stat.Overbalance.penalty(p) / 100.0;
        } catch (Throwable ignored) {
        }
        overCache.put(p.getUniqueId(), new double[]{now, v});
        return v;
    }

    /** 권장 장비 미달 · 오버밸런스면 피해량 감소 (다른 플러그인이 피해를 다 정한 뒤) */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onGearDamage(org.bukkit.event.entity.EntityDamageByEntityEvent e) {
        if (e.getEntity() instanceof Player) return;
        Player p = e.getDamager() instanceof Player pp ? pp
                : e.getDamager() instanceof org.bukkit.entity.Projectile pr && pr.getShooter() instanceof Player ps ? ps : null;
        double mul = mulOf(p) * overMul(p);
        if (p != null) {
            Run r = byPlayer.get(p.getUniqueId());
            if (r != null && r.boss != null && r.boss == e.getEntity()) mul *= 1 + statOf(p, "BOSS_DAMAGE") / 100.0;
        }
        if (mul != 1) e.setDamage(e.getDamage() * mul);
    }

    /** 감정 옵션 값 (%) — RPGcore 가 옛 버전이면 0 */
    public static double statOf(Player p, String name) {
        try {
            com.ch.rpgcore.CHRPGCore core = com.ch.rpgcore.CHRPGCore.get();
            if (core == null) return 0;
            return Math.max(0, core.stats().get(p, com.ch.rpgcore.stat.Stat.valueOf(name)));
        } catch (Throwable t) {
            return 0;
        }
    }

    public void shutdown() {
        task.cancel();
        if (gearCheck != null) {
            try {
                com.ch.rpgcore.api.HealHook.multiplier = null;
                try {
                    com.ch.rpgcore.api.HealHook.onHealed = null;
                } catch (Throwable ignored) {
                }
            } catch (Throwable ignored) {
            }
        }
        for (Run r : new ArrayList<>(runs.values())) {
            try {
                finish(r, false, "서버가 꺼져요", true);
            } catch (Throwable t) {
                plugin.getLogger().warning("[레이드] 끝내기 오류: " + t);
            }
        }
        if (blockJournal != null) WitherGimmicks.Blocks.flush(blockJournal);
        saveData();
    }

    // ------------------------------------------------------------------ 설정 값

    /** 심연 조각 (재료): 1인 확률 · 1~3단계 1개 / 4~7단계 2개 / 8단계~ 3개 */
    /** 어빌리티 스톤 (1인 100%): 기본 + (단계-1) × N, 1단계 3개 ~ 11단계 15개 */
    int stoneCount(Def d) {
        double base = plugin.getConfig().getDouble("ability-stone.raid-base", 3);
        double per = plugin.getConfig().getDouble("ability-stone.raid-per-stage", 1.2);
        return (int) Math.max(0, Math.round(base + (Math.max(1, d.order) - 1) * per));
    }

    /** 클리어 골드 (1인, 보스 1~11) */
    static final double[] GOLD_V7 = {10000, 15000, 20000, 30000, 40000, 55000, 70000, 90000, 110000, 135000, 160000};
    /** 심연 조각 (1인 100%, 보스 1~11) */
    static final int[] SHARDS = {2, 2, 3, 3, 3, 4, 4, 5, 5, 6, 6};

    /** 클리어마다 심연 정수 확률 (%): 보스 1 5% ~ 보스 11 30% */
    double essenceChance(Def d) {
        int o = Math.max(1, Math.min(11, d.order));
        return 5 + (o - 1) * 2.5;
    }

    /** 하루 횟수 제한 (config raid.daily-limit, 기본 꺼짐) */
    boolean limited() {
        return plugin.getConfig().getBoolean("raid.daily-limit", false);
    }

    boolean outOfClears(UUID id) {
        return limited() && todayCount(id) >= dailyMax();
    }

    int shardCount(Def d) {
        int i = Math.max(1, Math.min(SHARDS.length, d.order)) - 1;
        return SHARDS[i];
    }

    int dailyMax() {
        return plugin.getConfig().getInt("raid.daily-clears", 5);
    }

    int minParty() {
        return plugin.getConfig().getInt("raid.min-party", 4);
    }

    private String today() {
        String tz = plugin.getConfig().getString("raid.timezone", "Asia/Seoul");
        try {
            return LocalDate.now(ZoneId.of(tz)).toString();
        } catch (Exception e) {
            return LocalDate.now().toString();
        }
    }

    // ------------------------------------------------------------------ 저장

    private void load() {
        defs.clear();
        if (!defFile.exists()) {
            defaults();
            save();
            return;
        }
        YamlConfiguration y = YamlConfiguration.loadConfiguration(defFile);
        portalWorld = y.getString("portal.world");
        List<Integer> g1 = y.getIntegerList("portal.pos1"), g2 = y.getIntegerList("portal.pos2");
        portal1 = g1.size() == 3 ? new int[]{g1.get(0), g1.get(1), g1.get(2)} : null;
        portal2 = g2.size() == 3 ? new int[]{g2.get(0), g2.get(1), g2.get(2)} : null;
        ConfigurationSection root = y.getConfigurationSection("raids");
        if (root == null) return;
        for (String id : root.getKeys(false)) {
            ConfigurationSection c = root.getConfigurationSection(id);
            Def d = new Def(id);
            d.order = c.getInt("order", defs.size() + 1);
            d.stage = c.getString("stage", id);
            d.mob = c.getString("mythic-mob", "");
            d.boss = c.getString("boss-name", d.mob);
            d.hp = c.getDouble("health", 100000);
            d.lines = Math.max(1, c.getInt("hp-lines", 10));
            d.level = c.getInt("recommended-level", 0);
            d.time = Math.max(60, c.getInt("time-limit", 900));
            d.gold = c.getDouble("gold", 10000);
            d.neckChance = c.getDouble("accessory.necklace-chance", 15);
            d.ringChance = c.getDouble("accessory.ring-chance", 25);
            d.gear = Math.max(0, c.getInt("recommended-gear", 0));
            d.arena = c.getLocation("arena");
            d.bossAt = c.getLocation("boss-spawn");
            d.portalWorld = c.getString("portal.world");
            List<Integer> a = c.getIntegerList("portal.pos1"), b = c.getIntegerList("portal.pos2");
            if (a.size() == 3) d.p1 = new int[]{a.get(0), a.get(1), a.get(2)};
            if (b.size() == 3) d.p2 = new int[]{b.get(0), b.get(1), b.get(2)};
            d.gimmicks.addAll(c.getStringList("gimmicks"));
            ConfigurationSection rw = c.getConfigurationSection("rewards");
            if (rw != null) for (String k : rw.getKeys(false)) {
                ItemStack it = rw.getItemStack(k + ".item");
                if (it != null) d.rewards.add(new Reward(it, rw.getDouble(k + ".chance", 100)));
            }
            defs.put(id, d);
        }
        sort();
        if (!y.getBoolean("_gear-v1", false)) {
            for (Def d : defs.values()) if (d.gear <= 0) d.gear = defaultGear(d);
            save();
        }
        Def w = defs.get("warden");
        if (w != null && !y.getBoolean("_gimmick-v2", false)) {
            w.gimmicks.clear();
            w.gimmicks.addAll(List.of("64:silence", "48:sonic", "32:sensor", "16:lantern"));
            if (w.hp == 200000) {
                w.hp = 771534;
                w.lines = 80;
            }
            save();
        }
        if (!y.getBoolean("_hp-v5", false)) {
            for (Def d : defs.values()) {
                long[] h = HP_V5.get(d.id);
                if (h == null) continue;
                // 바꾸지 않은 기본값일 때만 새 값으로 (직접 바꾼 값은 그대로)
                if ((long) d.hp == h[0] || (d.id.equals("warden") && (long) d.hp == 771534)) {
                    d.hp = h[1];
                    d.lines = 80;
                }
                List<String> og = OLD_GIMMICKS.get(d.id);
                if (og != null && d.gimmicks.equals(og)) {
                    d.gimmicks.clear();
                    d.gimmicks.addAll(DEFAULT_GIMMICKS.get(d.id));
                }
            }
            save();
        }
        if (!y.getBoolean("_gold-v7", false)) {
            for (Def d : defs.values()) {
                if (d.order < 1 || d.order > GOLD_V7.length) continue;
                if (d.gold == 5000 + (d.order - 1) * 2500) d.gold = GOLD_V7[d.order - 1]; // 직접 바꾼 골드는 그대로
            }
            save();
        }
        if (!y.getBoolean("_hp-v6", false)) {
            for (Def d : defs.values()) {
                long[] h = HP_V6.get(d.id);
                if (h != null && (long) d.hp == h[0]) d.hp = h[1]; // 직접 바꾼 체력은 그대로
                Integer t = TIME.get(d.id);
                if (t != null && d.time == 900) d.time = t;       // 직접 바꾼 시간은 그대로
            }
            save();
        }
        if (!y.getBoolean("_lines-v6", false)) {
            for (Def d : defs.values()) {
                Integer l = LINES.get(d.id);
                if (l != null && d.lines == 80) d.lines = l;
            }
            Def sk = defs.get("skeleton");
            if (sk != null && sk.gimmicks.equals(List.of("64:rollcall", "48:mirror", "32:stones", "16:chess"))) {
                sk.gimmicks.clear();
                sk.gimmicks.addAll(DEFAULT_GIMMICKS.get("skeleton"));
            }
            save();
        }
        if (!y.getBoolean("_gimmick-v11", false)) {
            for (Map.Entry<String, List<String>> en : DEFAULT_GIMMICKS.entrySet()) {
                Def d = defs.get(en.getKey());
                if (d != null && d.gimmicks.isEmpty()) d.gimmicks.addAll(en.getValue());
            }
            save();
        }
        if (!y.getBoolean("_gimmick-v4", false)) {
            for (Map.Entry<String, List<String>> en : DEFAULT_GIMMICKS.entrySet()) {
                Def d = defs.get(en.getKey());
                if (d != null && d.gimmicks.isEmpty()) d.gimmicks.addAll(en.getValue());
            }
            save();
        }
    }

    /** 기본 기믹 (체력 줄 기준 5등분 지점) */
    private static final Map<String, List<String>> DEFAULT_GIMMICKS = Map.of(
            "wither", List.of("64:trust", "48:totem", "32:chain", "16:order"),
            "ender_dragon", List.of("64:eyes", "48:bomb", "32:prophet", "16:circuit"),
            "skeleton", List.of("160:rollcall", "120:mirror", "80:stones", "40:chess"),
            "arachne", List.of("192:webcut", "144:pulse", "96:pair", "48:cocoon"),
            "ember_claw", List.of("232:rhythm", "174:pipes", "116:cooling", "58:ores"),
            "rock_dragon", List.of("264:shell", "198:scale", "132:quake", "66:mosaic"),
            "anubis", List.of("296:hourglass", "222:glyphs", "148:sphinx", "74:mummies"),
            "kragan", List.of("328:warmap", "246:arrows", "164:anger", "82:offering"),
            "furacas", List.of("368:portals", "276:shadows", "184:lock", "92:echo"),
            "zeus", List.of("400:bolt", "300:stars", "200:thunder", "100:stairs"));
    /** 망자의 장군부터 체력 줄 수 (200줄 → 마지막 500줄) */
    private static final Map<String, Integer> LINES = Map.of(
            "skeleton", 200, "arachne", 240, "ember_claw", 290, "rock_dragon", 330,
            "anubis", 370, "kragan", 410, "furacas", 460, "zeus", 500);
    /** 보스별 제한 시간 (초) · 후반일수록 길게 (최대 40분) */
    private static final Map<String, Integer> TIME = Map.ofEntries(
            Map.entry("warden", 900), Map.entry("wither", 1020), Map.entry("ender_dragon", 1200), Map.entry("skeleton", 1320),
            Map.entry("arachne", 1500), Map.entry("ember_claw", 1620), Map.entry("rock_dragon", 1800), Map.entry("anubis", 1920),
            Map.entry("kragan", 2100), Map.entry("furacas", 2280), Map.entry("zeus", 2400));
    /** 감정(약 1.4배)을 넣고 시간 안에 잡히게 줄인 후반 체력: 예전 기본값 → 새 값 */
    private static final Map<String, long[]> HP_V6 = Map.ofEntries(
            Map.entry("skeleton", new long[]{4200000, 4040000}),
            Map.entry("arachne", new long[]{7400000, 6070000}),
            Map.entry("ember_claw", new long[]{13000000, 8230000}),
            Map.entry("rock_dragon", new long[]{22700000, 12240000}),
            Map.entry("anubis", new long[]{40000000, 18260000}),
            Map.entry("kragan", new long[]{70000000, 31530000}),
            Map.entry("furacas", new long[]{122000000, 47910000}),
            Map.entry("zeus", new long[]{214000000, 72020000}));

    /** 예전 기본 체력 → 새 기본 체력 (모든 보스 80줄) */
    private static final Map<String, long[]> HP_V5 = Map.ofEntries(
            Map.entry("warden", new long[]{200000, 771534}),
            Map.entry("wither", new long[]{300000, 1340000}),
            Map.entry("ender_dragon", new long[]{450000, 2400000}),
            Map.entry("skeleton", new long[]{600000, 4200000}),
            Map.entry("arachne", new long[]{750000, 7400000}),
            Map.entry("ember_claw", new long[]{900000, 13000000}),
            Map.entry("rock_dragon", new long[]{1100000, 22700000}),
            Map.entry("anubis", new long[]{1300000, 40000000}),
            Map.entry("kragan", new long[]{1500000, 70000000}),
            Map.entry("furacas", new long[]{1800000, 122000000}),
            Map.entry("zeus", new long[]{2200000, 214000000}));
    private static final Map<String, List<String>> OLD_GIMMICKS = Map.of(
            "wither", List.of("24:trust", "18:totem", "12:chain", "6:order"),
            "ender_dragon", List.of("36:eyes", "27:bomb", "18:prophet", "9:circuit"),
            "skeleton", List.of("48:rollcall", "36:mirror", "24:stones", "12:chess"));

    /** 이 엔티티가 레이드 보스이고, 기믹 중이거나 쓰러져 있으면 true (장판 멈춤) */
    public boolean busy(org.bukkit.entity.Entity e) {
        long now = System.currentTimeMillis();
        for (Run r : runs.values()) {
            if (r.boss == null) continue;
            boolean near = r.boss == e || (e.getWorld() == r.boss.getWorld() && e.getLocation().distanceSquared(r.boss.getLocation()) < 4 && !(e instanceof org.bukkit.entity.Player));
            if (near && (r.gimmick != null || r.stunUntil > now)) return true;
        }
        return false;
    }

    /** 기본 권장 장비 (점수 = 등급 × 20 + 강화) */
    private static final Map<String, Integer> GEAR = Map.ofEntries(
            Map.entry("warden", 5),        // 도전자 +5
            Map.entry("wither", 10),       // 도전자 +10
            Map.entry("ender_dragon", 15), // 도전자 +15
            Map.entry("skeleton", 20),     // 숙련자 +0
            Map.entry("arachne", 28),      // 숙련자 +8
            Map.entry("ember_claw", 35),   // 숙련자 +15
            Map.entry("rock_dragon", 40),  // 장인 +0
            Map.entry("anubis", 50),       // 장인 +10
            Map.entry("kragan", 60),       // 초월자 +0
            Map.entry("furacas", 70),      // 초월자 +10
            Map.entry("zeus", 80));        // 초월자 +20

    private static int defaultGear(Def d) {
        Integer g = GEAR.get(d.id);
        if (g != null) return g;
        int[] byOrder = {5, 10, 15, 20, 28, 35, 40, 50, 60, 70, 80};
        return byOrder[Math.max(0, Math.min(byOrder.length - 1, d.order - 1))];
    }

    private void sort() {
        List<Def> l = new ArrayList<>(defs.values());
        l.sort(Comparator.comparingInt(d -> d.order));
        defs.clear();
        for (Def d : l) defs.put(d.id, d);
    }

    void save() {
        YamlConfiguration y = new YamlConfiguration();
        y.set("_gimmick-v2", true);
        y.set("_gimmick-v3", true);
        y.set("_gimmick-v4", true);
        y.set("_hp-v5", true);
        y.set("_lines-v6", true);
        y.set("_hp-v6", true);
        y.set("_gold-v7", true);
        y.set("_gimmick-v7", true);
        y.set("_gimmick-v8", true);
        y.set("_gimmick-v9", true);
        y.set("_gimmick-v10", true);
        y.set("_gimmick-v11", true);
        y.set("_gear-v1", true);
        if (portalWorld != null) y.set("portal.world", portalWorld);
        if (portal1 != null) y.set("portal.pos1", List.of(portal1[0], portal1[1], portal1[2]));
        if (portal2 != null) y.set("portal.pos2", List.of(portal2[0], portal2[1], portal2[2]));
        y.options().setHeader(List.of(
                "레이드 (/레이드관리 로 고치는 걸 추천해요)",
                "health 는 보스 실제 체력이에요. spigot.yml 의 attribute.maxHealth.max 를 이보다 크게 해 주세요.",
                "hp-lines: 체력바 줄 수 · time-limit: 초 · gold: 클리어 골드(1인)",
                "gimmicks: [\"남은줄:기믹\"] silence 숨죽이기 · sonic 음파 피하기 · sensor 스컬크 센서 부수기 · lantern 영혼 등불 지키기",
                "  · order 세 머리의 명령 · trust 거짓 해골 · totem 토템 숫자 · chain 얽힌 사슬 · eyes 눈 색깔 규칙 · prophet 예언자의 지도 · bomb 숨결 폭탄 · circuit 수정 회로",
                "  · rollcall 망자의 점호 · mirror 거울 무덤 · stones 봉인 비석 · chess 장군의 체스판",
                "  · webcut 거미줄 끊기 · pulse 알 박동 · pair 독 짝맞추기 · cocoon 거미줄 감옥",
                "  · rhythm 분출 리듬 · pipes 냉각 파이프 · cooling 식는 돌다리 · ores 광석 녹이기",
                "  · shell 땅굴 야바위 · scale 돌 저울 · quake 지진 예측 · mosaic 암석 모자이크",
                "  · hourglass 모래시계 · glyphs 상형문자 · sphinx 스핑크스 수열 · mummies 미라 행렬",
                "  · warmap 전쟁 지도 · arrows 화살비 · anger 분노 조절 · offering 피의 제물",
                "  · portals 심연의 문 · shadows 과거의 그림자 · lock 심연의 자물쇠 · echo 심연의 메아리",
                "  · bolt 번개 사슬 · stars 신탁의 별자리 · thunder 천둥 세기 · stairs 올림포스의 계단"));
        for (Def d : defs.values()) {
            String b = "raids." + d.id + ".";
            y.set(b + "order", d.order);
            y.set(b + "stage", d.stage);
            y.set(b + "mythic-mob", d.mob);
            y.set(b + "boss-name", d.boss);
            y.set(b + "health", d.hp);
            y.set(b + "hp-lines", d.lines);
            y.set(b + "recommended-level", d.level);
            y.set(b + "time-limit", d.time);
            y.set(b + "gold", d.gold);
            y.set(b + "arena", d.arena);
            y.set(b + "boss-spawn", d.bossAt);
            y.set(b + "gimmicks", d.gimmicks);
            y.set(b + "accessory.necklace-chance", d.neckChance);
            y.set(b + "accessory.ring-chance", d.ringChance);
            y.set(b + "recommended-gear", d.gear);
            if (d.portalWorld != null) y.set(b + "portal.world", d.portalWorld);
            if (d.p1 != null) y.set(b + "portal.pos1", List.of(d.p1[0], d.p1[1], d.p1[2]));
            if (d.p2 != null) y.set(b + "portal.pos2", List.of(d.p2[0], d.p2[1], d.p2[2]));
            for (int i = 0; i < d.rewards.size(); i++) {
                y.set(b + "rewards." + i + ".item", d.rewards.get(i).item);
                y.set(b + "rewards." + i + ".chance", d.rewards.get(i).chance);
            }
        }
        try {
            y.save(defFile);
        } catch (IOException e) {
            plugin.getLogger().warning("raids.yml 저장 실패: " + e.getMessage());
        }
    }

    void saveData() {
        try {
            data.save(dataFile);
        } catch (IOException e) {
            plugin.getLogger().warning("raid_players.yml 저장 실패: " + e.getMessage());
        }
    }

    private void defaults() {
        Object[][] l = {
                {"warden", "깊은 어둠", "mega_warden", "심층의 거신 메가 워든", 771534},
                {"wither", "멸망의 탑", "toro_wither", "멸망의 위더", 1340000},
                {"ender_dragon", "종말의 둥지", "toro_enderdragon", "종말의 날개 엔더 드래곤", 2400000},
                {"skeleton", "망자의 묘역", "skeleton_boss", "망자의 장군", 4040000},
                {"arachne", "독거미 둥지", "Spider_Queen", "독거미 여왕 아라크네", 6070000},
                {"ember_claw", "불타는 협곡", "mf_ember_claw", "용암 발톱 엠버클로", 8230000},
                {"rock_dragon", "무너진 대지", "rock_dragon", "대지를 삼킨 암석룡", 12240000},
                {"anubis", "심판의 사막", "lr_anubis", "사막의 심판자 아누비스", 18260000},
                {"kragan", "피의 전장", "warlord_kragan_the_bloodfury", "피의 분노 전쟁군주 크라간", 31530000},
                {"furacas", "심연의 문", "furacas", "심연의 군주 푸라카스", 47910000},
                {"zeus", "천공의 신전", "MSO_Zeus", "천공의 뇌신 제우스", 72020000},
        };
        int i = 1;
        for (Object[] r : l) {
            Def d = new Def((String) r[0]);
            d.order = i;
            d.gear = GEAR.getOrDefault(d.id, 0);
            d.stage = (String) r[1];
            d.mob = (String) r[2];
            d.boss = (String) r[3];
            d.hp = (Integer) r[4];
            d.lines = LINES.getOrDefault(d.id, 80);
            d.level = i * 10;
            d.time = TIME.getOrDefault(d.id, 900);
            d.gold = GOLD_V7[i - 1];
            if (d.id.equals("warden")) {
                d.hp = 771534;
                d.lines = 80;
                d.gimmicks.addAll(List.of("64:silence", "48:sonic", "32:sensor", "16:lantern"));
            }
            List<String> g = DEFAULT_GIMMICKS.get(d.id);
            if (g != null && d.gimmicks.isEmpty()) d.gimmicks.addAll(g);
            defs.put(d.id, d);
            i++;
        }
    }

    // 플레이어 기록 ----------------------------------------------------

    int todayCount(UUID id) {
        String b = id.toString() + ".";
        if (!today().equals(data.getString(b + "day"))) return 0;
        return data.getInt(b + "count", 0);
    }

    private void addClear(UUID id, String raid) {
        String b = id.toString() + ".";
        int c = todayCount(id) + 1;
        data.set(b + "day", today());
        data.set(b + "count", c);
        List<String> cl = new ArrayList<>(data.getStringList(b + "cleared"));
        if (!cl.contains(raid)) cl.add(raid);
        data.set(b + "cleared", cl);
    }

    /** 클리어한 적 있는 보스 수 (업적) */
    public int clearedBosses(UUID id) {
        int n = 0;
        List<String> cl = data.getStringList(id.toString() + ".cleared");
        for (String k : defs.keySet()) if (cl.contains(k)) n++;
        return n;
    }

    private boolean cleared(UUID id, String raid) {
        return data.getStringList(id.toString() + ".cleared").contains(raid);
    }

    /** 이 레이드 바로 앞 단계 (없으면 null) */
    private Def previous(Def d) {
        Def prev = null;
        for (Def x : defs.values()) {
            if (x == d) return prev;
            prev = x;
        }
        return null;
    }

    // ------------------------------------------------------------------ 상태

    public boolean inRaid(UUID id) {
        Run r = byPlayer.get(id);
        if (r == null) return false;
        Member m = r.members.get(id);
        return m != null && !m.left;
    }

    /** 파티가 바뀌면 입장 화면을 다시 보내요 */
    public void partyChanged(PartyService.Party party) {
        for (UUID u : new ArrayList<>(viewing.keySet())) {
            Player p = Bukkit.getPlayer(u);
            Def d = defs.get(viewing.get(u));
            if (p != null && d != null) open(p, d);
        }
    }

    public void leftParty(UUID id) {
        // 레이드 중에 파티에서 나가는 경우는 없어요 (레이드 중엔 파티를 못 바꿔요)
    }

    // ------------------------------------------------------------------ 입장 화면

    @EventHandler
    public void onMove(PlayerMoveEvent e) {
        if (e.getTo() == null || defs.isEmpty()) return;
        if (e.getFrom().getBlockX() == e.getTo().getBlockX() && e.getFrom().getBlockY() == e.getTo().getBlockY()
                && e.getFrom().getBlockZ() == e.getTo().getBlockZ()) return;
        Player p = e.getPlayer();
        Def in = inGlobalPortal(e.getTo()) ? firstPage(p) : null;
        if (in == null) {
            insidePortal.remove(p.getUniqueId());
            return;
        }
        if (!insidePortal.add(p.getUniqueId()) || inRaid(p.getUniqueId())) return;
        Long c = closedAt.get(p.getUniqueId());
        if (c != null && System.currentTimeMillis() - c < 2000) return;
        if (!Net.modded(p)) {
            plugin.msg(p, "&c레이드는 치킨월드 런처(클라 모드)로 접속해야 들어갈 수 있어요.");
            return;
        }
        open(p, in);
    }

    /** 처음 열 페이지: 파티장(없으면 나)이 아직 안 깬 가장 앞 단계 */
    Def firstPage(Player p) {
        PartyService.Party party = plugin.party().of(p.getUniqueId());
        UUID who = party == null ? p.getUniqueId() : party.leader();
        Def last = null;
        for (Def d : defs.values()) {
            last = d;
            if (!cleared(who, d.id)) return d;
        }
        return last;
    }

    /** 페이지 넘기기 (파티장이 넘기면 파티원 화면도 같이) */
    private void page(Player p, String arg) {
        String cur = viewing.get(p.getUniqueId());
        List<Def> list = new ArrayList<>(defs.values());
        if (list.isEmpty()) return;
        int i = 0;
        for (int k = 0; k < list.size(); k++) if (list.get(k).id.equals(cur)) i = k;
        if (arg.equals("+1")) i = (i + 1) % list.size();
        else if (arg.equals("-1")) i = (i - 1 + list.size()) % list.size();
        else for (int k = 0; k < list.size(); k++) if (list.get(k).id.equals(arg)) i = k;
        Def d = list.get(i);
        PartyService.Party party = plugin.party().of(p.getUniqueId());
        if (party != null && party.leader().equals(p.getUniqueId())) {
            for (Player m : party.online())
                if (m == p || viewing.containsKey(m.getUniqueId())) open(m, d);
        } else open(p, d);
    }

    private String status(UUID id, Def d) {
        Player op = Bukkit.getPlayer(id);
        long pw = op == null ? -1 : com.ch.play.life.PlayerMenuService.power(op);
        String s = statusText(id, d);
        return pw >= 0 ? "&6전투력 " + String.format("%,d", pw) + " &8· " + s : s;
    }

    private String statusText(UUID id, Def d) {
        int n = todayCount(id);
        if (outOfClears(id)) return "&c오늘 횟수 끝 (" + n + "/" + dailyMax() + ")";
        Def prev = previous(d);
        if (prev != null && plugin.getConfig().getBoolean("raid.require-previous", true) && !cleared(id, prev.id))
            return "&c'" + prev.stage + "' 클리어 필요";
        if (byPlayer.containsKey(id) && inRaid(id)) return "&e레이드 중";
        return limited() ? "&7오늘 " + n + "/" + dailyMax() : "&a입장 가능";
    }

    void open(Player p, Def d) {
        PartyService.Party party = plugin.party().of(p.getUniqueId());
        List<UUID> mem = party == null ? List.of(p.getUniqueId()) : party.members();
        boolean leader = party == null || party.leader().equals(p.getUniqueId());
        StringJoiner ms = new StringJoiner(";");
        for (UUID u : mem) {
            String n = Bukkit.getOfflinePlayer(u).getName();
            ms.add(clean(n == null ? "?" : n) + "~" + u + "~" + clean(status(u, d)));
        }
        // 보상 칸: 아이템모양~이름~확률 (¦ 로 구분). 모양 = 아이템ID#아이템모델#커스텀모델숫자#커스텀모델문자
        StringJoiner rw = new StringJoiner("¦");
        rw.add("minecraft:gold_ingot####~골드 " + String.format("%,d", (long) d.gold) + "~100");
        if (accessories != null) {
            for (boolean neck : new boolean[]{true, false}) {
                ItemStack look = accessories.look(d, neck);
                double ch = neck ? d.neckChance : d.ringChance;
                if (ch > 0) rw.add(spec(look) + "~" + clean(accessories.name(d, neck)) + " (장신구 · 랜덤 옵션)~" + pct(ch));
            }
        }
        int sn = stoneCount(d);
        ItemStack stoneLook = sn > 0 ? AbilityStones.item(sn) : null;
        if (stoneLook != null) rw.add(spec(stoneLook) + "~어빌리티 스톤 x" + sn + "~100");
        {
            int n = shardCount(d);
            rw.add(spec(com.ch.play.station.Materials.abyssShard(n)) + "~심연 조각 x" + n + "~100");
            rw.add(spec(com.ch.play.station.Materials.abyssEssence(1)) + "~심연 정수 x1~" + pct(essenceChance(d)));
            if (!cleared(p.getUniqueId(), d.id))
                rw.add(spec(com.ch.play.station.Materials.abyssEssence(1)) + "~첫 클리어: 골드 3배 · 심연 정수 x1~100");
        }
        for (Reward r : d.rewards) {
            if (rw.length() > 1500) break;
            rw.add(spec(r.item) + "~" + clean(com.ch.play.Ko.name(r.item)) + (r.item.getAmount() > 1 ? " x" + r.item.getAmount() : "") + "~" + pct(r.chance));
        }
        // 잠김: 앞 단계를 (파티장이) 안 깼으면
        UUID lead = party == null ? p.getUniqueId() : party.leader();
        Def prev = previous(d);
        boolean locked = prev != null && plugin.getConfig().getBoolean("raid.require-previous", true) && !cleared(lead, prev.id);
        String lockText = locked ? "🔒 '" + prev.stage + "' 클리어 필요" : "";
        List<Def> all = new ArrayList<>(defs.values());
        int page = all.indexOf(d) + 1;
        String note;
        Run busy = runs.get(d.id);
        int myPos = queuePos(lead, d.id);
        int qn = queueOf(d.id).size();
        if (locked) note = "앞 단계 '" + prev.stage + "'를 먼저 클리어해야 해요";
        else if (myPos == 0) note = "대기열: 곧 자동으로 입장해요";
        else if (myPos > 0) note = "대기열 " + myPos + "번째예요 · 차례가 되면 자동으로 입장해요 (/레이드 대기취소)";
        else if (busy != null || reserved.containsKey(d.id) || qn > 0)
            note = "다른 파티가 도전 중이에요" + (busy != null ? " (" + (Math.max(0, busy.endAt - System.currentTimeMillis()) / 60000 + 1) + "분 이내)" : "")
                    + " · 누르면 대기열에 등록돼요" + (qn > 0 ? " (대기 " + qn + "팀)" : "");
        else if (d.arena == null || d.bossAt == null) note = "아직 준비 중인 레이드예요";
        else if (mem.size() < minParty()) note = "파티원이 " + minParty() + "명 이상이어야 해요 · /파티 초대 <이름>";
        else if (bards(mem) > 1) note = "바드는 파티에 한 명만 입장할 수 있어요";
        else if (!leader) note = "파티장만 입장할 수 있어요";
        else note = "";
        Net.send(p, "raid_open|" + d.id + "|" + clean(d.stage) + "|" + clean(d.boss) + "|" + d.level + "|" + (leader ? 1 : 0)
                + "|" + todayCount(p.getUniqueId()) + "|" + (limited() ? dailyMax() : 0) + "|" + ms + "|" + rw + "|" + clean(note) + "|" + d.time
                + "|" + page + "|" + all.size() + "|" + (locked ? 1 : 0) + "|" + clean(lockText) + gearFields(p, d));
        viewing.put(p.getUniqueId(), d.id);
    }

    /** 파티에서 바드(힐링 스태프를 낀 사람) 수 */
    private int bards(List<UUID> members) {
        int n = 0;
        try {
            com.ch.rpgcore.CHRPGCore core = com.ch.rpgcore.CHRPGCore.get();
            if (core == null) return 0;
            for (UUID u : members) {
                Player m = Bukkit.getPlayer(u);
                if (m != null && core.job(m) == com.ch.rpgcore.equip.WeaponType.HARP) n++;
            }
        } catch (Throwable ignored) {
        }
        return n;
    }

    private String gearFields(Player p, Def d) {
        if (gearCheck == null) return "";
        try {
            double mine = gearCheck.score(p);
            long over = 0;
            try {
                over = Math.round(com.ch.rpgcore.stat.Overbalance.penalty(p));
            } catch (Throwable ignored) {
            }
            return "|" + clean(d.gear <= 0 ? "없음" : gearCheck.text(d.gear)) + "|" + clean(gearCheck.text(mine)) + "|" + Math.round(gearCheck.penalty(mine, d.gear)) + "|" + over;
        } catch (Throwable t) {
            return "";
        }
    }

    private static String clean(String s) {
        return s == null ? "" : s.replace("|", "/").replace(";", ",").replace("~", "-");
    }

    public void onMessage(Player p, String text) {
        String[] a = text.split("\\|", -1);
        switch (a[0]) {
            case "raid_close" -> {
                viewing.remove(p.getUniqueId());
                closedAt.put(p.getUniqueId(), System.currentTimeMillis());
            }
            case "raid_leave" -> leave(p);
            case "raid_page" -> {
                if (a.length > 1 && viewing.containsKey(p.getUniqueId())) page(p, a[1]);
            }
            case "raid_enter" -> {
                Def d = a.length > 1 ? defs.get(a[1]) : null;
                if (d != null) tryEnter(p, d);
            }
            default -> {
            }
        }
    }

    private void deny(Player p, String msg) {
        Net.send(p, "raid_msg|" + clean(msg));
    }

    private void tryEnter(Player p, Def d) {
        if (inRaid(p.getUniqueId())) return;
        if (d.arena == null || d.bossAt == null || d.arena.getWorld() == null) {
            deny(p, "아직 준비 중인 레이드예요.");
            return;
        }
        PartyService.Party party = plugin.party().of(p.getUniqueId());
        if (party == null || party.members().size() < minParty()) {
            deny(p, "파티원이 " + minParty() + "명 이상이어야 해요.");
            return;
        }
        if (!party.leader().equals(p.getUniqueId())) {
            deny(p, "파티장만 입장할 수 있어요.");
            return;
        }
        if (bards(party.members()) > 1) {
            deny(p, "바드는 파티에 한 명만 입장할 수 있어요.");
            return;
        }
        // 이미 줄 서 있으면
        String queued = queuedFor(p.getUniqueId());
        if (queued != null) {
            Def qd = defs.get(queued);
            deny(p, "이미 '" + (qd == null ? queued : qd.stage) + "' 대기열 " + queuePos(p.getUniqueId(), queued) + "번째예요. (/레이드 대기취소)");
            return;
        }
        // 다른 파티가 도전 중이거나 줄이 있으면 → 대기열
        if (runs.containsKey(d.id) || reserved.containsKey(d.id) || !queueOf(d.id).isEmpty()) {
            for (UUID u : party.members()) {
                if (inRaid(u)) {
                    deny(p, Bukkit.getOfflinePlayer(u).getName() + "님은 이미 레이드 중이에요.");
                    return;
                }
                Def prev = previous(d);
                if (prev != null && plugin.getConfig().getBoolean("raid.require-previous", true) && !cleared(u, prev.id)) {
                    deny(p, Bukkit.getOfflinePlayer(u).getName() + "님은 '" + prev.stage + "'를 먼저 클리어해야 해요.");
                    return;
                }
            }
            queueOf(d.id).addLast(p.getUniqueId());
            int pos = queueOf(d.id).size();
            for (Player m : party.online()) {
                plugin.msg(m, "&6[레이드] &f'" + d.stage + "' &e대기열 " + pos + "번째&f로 등록했어요. &7차례가 되면 어디에 있든 자동으로 입장해요. &8(파티장: /레이드 대기취소)");
                m.playSound(m.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.2f, 1.4f);
            }
            open(p, d);
            return;
        }
        List<Player> ps = new ArrayList<>();
        for (UUID u : party.members()) {
            Player m = Bukkit.getPlayer(u);
            String n = Bukkit.getOfflinePlayer(u).getName();
            if (m == null) {
                deny(p, n + "님이 접속해 있지 않아요.");
                return;
            }
            if (m.getWorld() != p.getWorld() || m.getLocation().distanceSquared(p.getLocation()) > 20 * 20) {
                deny(p, m.getName() + "님이 포탈 근처에 없어요.");
                return;
            }
            if (inRaid(u)) {
                deny(p, m.getName() + "님은 이미 레이드 중이에요.");
                return;
            }
            if (outOfClears(u)) {
                deny(p, m.getName() + "님은 오늘 클리어 횟수를 다 썼어요.");
                return;
            }
            Def prev = previous(d);
            if (prev != null && plugin.getConfig().getBoolean("raid.require-previous", true) && !cleared(u, prev.id)) {
                deny(p, m.getName() + "님은 '" + prev.stage + "'를 먼저 클리어해야 해요.");
                return;
            }
            if (m.isDead()) {
                deny(p, m.getName() + "님이 쓰러져 있어요.");
                return;
            }
            ps.add(m);
        }
        start(d, ps);
    }

    // ------------------------------------------------------------------ 진행

    void start(Def d, List<Player> ps) {
        start(d, ps, false);
    }

    void start(Def d, List<Player> ps, boolean test) {
        Run r = new Run(d);
        r.test = test;
        runs.put(d.id, r);
        r.moving = true;
        int i = 0;
        for (Player m : ps) {
            Member mem = new Member(m);
            r.members.put(m.getUniqueId(), mem);
            if (gearCheck != null && d.gear > 0) {
                try {
                    double mine = gearCheck.score(m);
                    double pen = gearCheck.penalty(mine, d.gear);
                    mem.mul = 1 - pen / 100.0;
                    if (pen > 0) plugin.msg(m, "&c⚠ 장비가 권장보다 낮아요 &7(내 장비 &f" + gearCheck.text(mine) + " &7/ 권장 &f"
                            + gearCheck.text(d.gear) + "&7) &c→ 피해량 · 치유량 -" + Math.round(pen) + "%");
                } catch (Throwable ignored) {
                }
            }
            try {
                String ob = com.ch.rpgcore.stat.Overbalance.line(m);
                if (ob != null) plugin.msg(m, ob + " &c→ 피해량 · 치유량 감소");
            } catch (Throwable ignored) {
            }
            byPlayer.put(m.getUniqueId(), r);
            viewing.remove(m.getUniqueId());
            if (plugin.guide() != null) plugin.guide().onRaidEnter(m);
            Net.send(m, "raid_close");
            Location at = d.arena.clone().add((i % 2) * 1.5 - 0.75, 0, (i / 2) * 1.5 - 0.75);
            m.teleport(at);
            m.setHealth(Math.max(1, m.getAttribute(Attribute.MAX_HEALTH) == null ? 20 : m.getAttribute(Attribute.MAX_HEALTH).getValue()));
            i++;
        }
        r.moving = false;
        r.startAt = System.currentTimeMillis();
        r.endAt = r.startAt + 5000 + d.time * 1000L;
        // ── 입장 컷씬 (5초): 보스를 미리 (멈춘 채) 소환 → 모드는 카메라가 보스를 비춰요 ──
        spawnBoss(r, true);
        if (r.phase == 2) return;
        r.introUntil = System.currentTimeMillis() + 5000;
        double h = r.boss == null ? 3 : Math.max(2, r.boss.getHeight());
        Location ba = r.boss == null ? d.bossAt : r.boss.getLocation();
        for (Player m : r.online()) {
            Net.send(m, "raid_cut|" + ba.getX() + "|" + ba.getY() + "|" + ba.getZ() + "|" + h + "|5000");
            m.playSound(m.getLocation(), Sound.AMBIENT_CAVE, 0.6f, 0.6f);
            m.playSound(m.getLocation(), Sound.BLOCK_BELL_RESONATE, 0.5f, 0.5f);
        }
        int[] tick = {0};
        Bukkit.getScheduler().runTaskTimer(plugin, t -> {
            if (r.phase != 0) {
                t.cancel();
                return;
            }
            tick[0] += 5;
            int k = tick[0];
            for (Player m : r.online()) {
                Location at = m.getLocation();
                if (k == 15 || k == 35) m.playSound(at, Sound.ENTITY_WARDEN_HEARTBEAT, 0.8f, 0.8f);
                if (k == 20 || k == 40) m.playSound(at, Sound.BLOCK_NOTE_BLOCK_BASEDRUM, 0.8f, 0.5f);
                if (k == 50) {
                    // 보스 포효 + 화면 흔들림
                    for (Object[] snd : roar(d)) m.playSound(at, (Sound) snd[0], (Float) snd[1], (Float) snd[2]);
                    Net.send(m, "raid_shake|1400|1.3");
                }
                if (k == 80) m.playSound(at, Sound.BLOCK_NOTE_BLOCK_BASEDRUM, 0.8f, 0.6f);
                if (k >= 100) {
                    m.playSound(at, Sound.ENTITY_ENDER_DRAGON_GROWL, 0.4f, 0.8f);
                    m.playSound(at, Sound.EVENT_RAID_HORN, 0.6f, 1f);
                }
            }
            if (k < 100) return;
            t.cancel();
            beginFight(r);
        }, 5L, 5L);
    }

    /** 보스마다 포효 소리 [소리, 볼륨, 높낮이] */
    private static List<Object[]> roar(Def d) {
        String id = d.id == null ? "" : d.id;
        List<Object[]> l = new ArrayList<>();
        switch (id) {
            case "warden" -> l.add(new Object[]{Sound.ENTITY_WARDEN_ROAR, 1f, 0.9f});
            case "wither" -> l.add(new Object[]{Sound.ENTITY_WITHER_SPAWN, 0.7f, 1f});
            case "ender_dragon", "furacas" -> l.add(new Object[]{Sound.ENTITY_ENDER_DRAGON_GROWL, 1f, 0.7f});
            case "skeleton" -> {
                l.add(new Object[]{Sound.ENTITY_WITHER_SKELETON_AMBIENT, 1f, 0.5f});
                l.add(new Object[]{Sound.ENTITY_SKELETON_HORSE_DEATH, 0.8f, 0.6f});
            }
            case "arachne" -> {
                l.add(new Object[]{Sound.ENTITY_SPIDER_AMBIENT, 1f, 0.4f});
                l.add(new Object[]{Sound.ENTITY_RAVAGER_ROAR, 0.6f, 1.3f});
            }
            case "ember_claw" -> {
                l.add(new Object[]{Sound.ENTITY_RAVAGER_ROAR, 1f, 0.8f});
                l.add(new Object[]{Sound.ENTITY_BLAZE_SHOOT, 0.8f, 0.6f});
            }
            case "anubis" -> l.add(new Object[]{Sound.ENTITY_ELDER_GUARDIAN_CURSE, 1f, 0.7f});
            case "zeus" -> {
                l.add(new Object[]{Sound.ENTITY_LIGHTNING_BOLT_THUNDER, 0.8f, 0.8f});
                l.add(new Object[]{Sound.ENTITY_RAVAGER_ROAR, 0.7f, 0.6f});
            }
            default -> l.add(new Object[]{Sound.ENTITY_RAVAGER_ROAR, 1f, 0.6f});
        }
        return l;
    }

    /** 컷씬이 끝나면 보스가 움직이기 시작해요 */
    private void beginFight(Run r) {
        r.introUntil = 0;
        if (r.boss == null || !r.boss.isValid()) {
            spawnBoss(r, false);
            return;
        }
        freeze(r.boss, false); // 예전 버전에서 남았을 수 있는 이동 막기 지우기
        r.phase = 1;
        r.endAt = System.currentTimeMillis() + r.def.time * 1000L;
    }

    private static final org.bukkit.NamespacedKey INTRO_FREEZE = new org.bukkit.NamespacedKey("ch-play", "raid_intro");

    /** 컷씬 동안 보스 이동 속도 0 */
    private static void freeze(LivingEntity le, boolean on) {
        for (Attribute at : new Attribute[]{Attribute.MOVEMENT_SPEED, Attribute.FLYING_SPEED}) {
            AttributeInstance a = le.getAttribute(at);
            if (a == null) continue;
            a.removeModifier(INTRO_FREEZE);
            if (on) a.addModifier(new org.bukkit.attribute.AttributeModifier(INTRO_FREEZE, -1,
                    org.bukkit.attribute.AttributeModifier.Operation.MULTIPLY_SCALAR_1));
        }
    }

    /** 컷씬 동안 파티원은 제자리 (고개는 돌릴 수 있어요) */
    @EventHandler(ignoreCancelled = true)
    public void onIntroMove(org.bukkit.event.player.PlayerMoveEvent e) {
        Run r = byPlayer.get(e.getPlayer().getUniqueId());
        if (r == null || r.introUntil <= System.currentTimeMillis()) return;
        Location f = e.getFrom(), to = e.getTo();
        if (f.getX() != to.getX() || f.getY() != to.getY() || f.getZ() != to.getZ()) {
            Location keep = f.clone();
            keep.setYaw(to.getYaw());
            keep.setPitch(to.getPitch());
            e.setTo(keep);
        }
    }

    /** 컷씬 동안 파티원은 다치지도 공격하지도 않아요 */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onIntroDamage(org.bukkit.event.entity.EntityDamageEvent e) {
        Player p = e.getEntity() instanceof Player pp ? pp : null;
        if (p == null && e instanceof org.bukkit.event.entity.EntityDamageByEntityEvent be) {
            if (be.getDamager() instanceof Player dp) p = dp;
            else if (be.getDamager() instanceof org.bukkit.entity.Projectile pr && pr.getShooter() instanceof Player sp) p = sp;
        }
        if (p == null) return;
        Run r = byPlayer.get(p.getUniqueId());
        if (r != null && r.introUntil > System.currentTimeMillis()) e.setCancelled(true);
    }

    private void spawnBoss(Run r) {
        spawnBoss(r, false);
    }

    /** intro: 컷씬용으로 멈춘 채 (무적 · AI 끔) 소환, 전투는 beginFight 에서 */
    private void spawnBoss(Run r, boolean intro) {
        Def d = r.def;
        Entity e = null;
        try {
            e = io.lumine.mythic.bukkit.MythicBukkit.inst().getAPIHelper().spawnMythicMob(d.mob, d.bossAt);
        } catch (Throwable ex) {
            plugin.getLogger().warning("[레이드] 보스 소환 실패 (" + d.mob + "): " + ex);
        }
        if (!(e instanceof LivingEntity le)) {
            finish(r, false, "보스를 소환하지 못했어요 (관리자에게 알려 주세요)", false);
            return;
        }
        applyHp(le, d);
        le.setMaximumNoDamageTicks(0);
        le.setNoDamageTicks(0);
        le.addScoreboardTag("ch_raidboss"); // 직업 스킬이 보스는 얼리지 않게 (MythicMobs hastag)
        le.setFireTicks(0);
        le.setVisualFire(false);
        // MythicMobs 가 소환 직후 체력을 다시 덮어쓸 수 있어서 몇 번 더 맞춰요
        for (long t : new long[]{1, 5, 20, 40}) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (le.isValid() && r.phase != 2 && le.getHealth() >= maxHp(le) * 0.99) applyHp(le, d);
            }, t);
        }
        le.setRemoveWhenFarAway(false);
        r.boss = le;
        if (intro) {
            // 보스는 건드리지 않아요 (MythicMobs 등장 스킬 · 모델이 그대로 나오게).
            // 컷씬 동안 서로 주고받는 피해는 onIntroDamage 가 막아요
            return;
        }
        r.phase = 1;
        r.endAt = System.currentTimeMillis() + d.time * 1000L;
    }

    private void applyHp(LivingEntity le, Def d) {
        AttributeInstance a = le.getAttribute(Attribute.MAX_HEALTH);
        if (a == null) return;
        for (var m : new ArrayList<>(a.getModifiers())) a.removeModifier(m);
        a.setBaseValue(d.hp);
        if (a.getValue() < d.hp - 1)
            plugin.getLogger().warning("[레이드] 보스 체력이 " + (long) a.getValue() + " 에서 막혀요. spigot.yml 의 attribute.maxHealth.max 를 "
                    + (long) d.hp + " 이상으로 올리고 재시작해 주세요.");
        le.setHealth(Math.min(d.hp, a.getValue()));
    }

    /** 싸우는 도중에 MythicMobs(리로드 등)가 최대 체력을 바꾸면 원래대로 돌리고, 깎인 체력도 유지 */
    private void guardHp(Run r) {
        if (r.phase != 1 || r.boss == null || !r.boss.isValid()) return;
        AttributeInstance a = r.boss.getAttribute(Attribute.MAX_HEALTH);
        if (a == null) return;
        if (r.maxSet < 0) r.maxSet = a.getValue();
        if (Math.abs(a.getValue() - r.maxSet) > 0.5 || !a.getModifiers().isEmpty()) {
            for (var m : new ArrayList<>(a.getModifiers())) a.removeModifier(m);
            a.setBaseValue(r.def.hp);
            double keep = r.lastHp > 0 ? r.lastHp : a.getValue();
            r.boss.setHealth(Math.max(1, Math.min(keep, a.getValue())));
        }
        r.lastHp = r.boss.getHealth();
        // 여러 명이 동시에 때려도 피해가 씹히지 않게 무적 시간을 항상 0으로
        if (r.boss.getMaximumNoDamageTicks() != 0) r.boss.setMaximumNoDamageTicks(0);
        r.boss.setNoDamageTicks(0);
    }

    private void tick() {
        long now = System.currentTimeMillis();
        try {
            tickQueue(now);
        } catch (Throwable t) {
            plugin.getLogger().warning("[레이드] 대기열 오류: " + t);
        }
        if (blockJournal != null) WitherGimmicks.Blocks.flush(blockJournal);
        for (Run r : new ArrayList<>(runs.values())) {
            if (r.phase == 2) continue;
            if (r.phase == 1) {
                if (r.boss == null || !r.boss.isValid()) {
                    if (r.boss != null && r.boss.isDead()) win(r);
                    else finish(r, false, "보스가 사라졌어요", false);
                    continue;
                }
                if (now >= r.endAt) {
                    finish(r, false, "시간 초과", false);
                    continue;
                }
                gimmicks(r, now);
            }
            if (!r.anyAlive()) {
                finish(r, false, "파티가 전멸했어요", false);
                continue;
            }
            // 살아 있는 사람이 fail-alive 명 이하면 실패 (일부러 죽어서 기믹을 쉽게 만드는 것 막기 · 테스트 입장은 제외)
            int failAt = plugin.getConfig().getInt("raid.fail-alive", 2);
            if (!r.test && failAt > 0 && r.members.size() > failAt && r.alive().size() <= failAt) {
                finish(r, false, "살아 있는 파티원이 " + failAt + "명 이하예요", false);
                continue;
            }
            // 관전: 살아 있는 사람에게 붙기
            for (Member m : r.members.values()) {
                if (!m.dead || m.left) continue;
                Player p = Bukkit.getPlayer(m.id);
                if (p == null || p.isDead()) continue;
                if (p.getGameMode() != GameMode.SPECTATOR) p.setGameMode(GameMode.SPECTATOR);
                Entity tg = p.getSpectatorTarget();
                if (!(tg instanceof Player tp) || !r.members.containsKey(tp.getUniqueId()) || r.members.get(tp.getUniqueId()).dead) {
                    Player alive = r.aliveOther(m.id);
                    if (alive != null) {
                        if (p.getWorld() != alive.getWorld() || p.getLocation().distanceSquared(alive.getLocation()) > 64) p.teleport(alive.getLocation());
                        p.setSpectatorTarget(alive);
                    }
                }
            }
            hud(r, now);
        }
    }

    private void gimmicks(Run r, long now) {
        LivingEntity b = r.boss;
        if (r.gimmick != null) {
            boolean go;
            try {
                go = r.gimmick.tick(r, now);
            } catch (Throwable t) {
                plugin.getLogger().warning("[레이드] 기믹 오류: " + t);
                go = false;
            }
            if (!go) {
                RaidGimmicks.Gimmick g = r.gimmick;
                r.gimmick = null;
                try {
                    g.end(r, false);
                } catch (Throwable t) {
                    plugin.getLogger().warning("[레이드] 기믹 마무리 오류: " + t);
                    try {
                        g.end(r, true);
                    } catch (Throwable ignored) {
                    }
                }
                b.setInvulnerable(false);
                if (r.stunUntil <= now) b.setAI(true);
            }
            return;
        }
        if (r.stunUntil > now) {
            b.setAI(false);
            if (now % 1000 < 260) b.getWorld().spawnParticle(Particle.SCULK_SOUL, b.getLocation().add(0, b.getHeight() + 0.3, 0), 6, 0.5, 0.2, 0.5, 0.01);
            return;
        }
        if (r.stunUntil != 0) {
            r.stunUntil = 0;
            b.setAI(true);
        }
        double per = maxHp(b) / Math.max(1, r.def.lines);
        int rem = (int) Math.ceil(b.getHealth() / per);
        for (int i = 0; i < r.def.gimmicks.size(); i++) {
            if (r.fired.contains(i)) continue;
            String[] s = r.def.gimmicks.get(i).split(":", 2);
            if (s.length < 2) continue;
            int at;
            try {
                at = Integer.parseInt(s[0].trim());
            } catch (NumberFormatException e) {
                continue;
            }
            if (rem > at) continue;
            r.fired.add(i);
            RaidGimmicks.Gimmick g;
            try {
                g = RaidGimmicks.create(plugin, s[1].trim(), r);
            } catch (Throwable t) {
                plugin.getLogger().warning("[레이드] 기믹 시작 오류 (" + s[1].trim() + "): " + t);
                g = null;
            }
            if (g == null) continue;
            b.setInvulnerable(true);
            b.setAI(false);
            r.gimmick = g;
            return;
        }
    }

    private static double maxHp(LivingEntity e) {
        AttributeInstance a = e.getAttribute(Attribute.MAX_HEALTH);
        return a == null ? 20 : a.getValue();
    }

    /** 레이드 보스에는 불이 안 붙어요 */
    @EventHandler(ignoreCancelled = true)
    public void onBossCombust(org.bukkit.event.entity.EntityCombustEvent e) {
        if (e.getEntity().getScoreboardTags().contains("ch_raidboss") || e.getEntity().getScoreboardTags().contains("ch_gimmick")) e.setCancelled(true);
    }

    /** 보스가 맞은 직후 무적 시간을 바로 풀어서 다음 사람의 공격도 다 들어가게 */
    @EventHandler(priority = org.bukkit.event.EventPriority.MONITOR, ignoreCancelled = true)
    public void onBossHurt(org.bukkit.event.entity.EntityDamageEvent e) {
        for (Run r : runs.values()) {
            if (r.boss == null || r.boss != e.getEntity()) continue;
            LivingEntity b = r.boss;
            b.setMaximumNoDamageTicks(0);
            Bukkit.getScheduler().runTask(plugin, () -> { if (b.isValid()) b.setNoDamageTicks(0); });
            return;
        }
    }

    /** 기믹 중 공격하면 (숨죽이기 등) */
    @EventHandler(ignoreCancelled = true)
    public void onHit(org.bukkit.event.entity.EntityDamageByEntityEvent e) {
        Player p = e.getDamager() instanceof Player pp ? pp
                : e.getDamager() instanceof org.bukkit.entity.Projectile pr && pr.getShooter() instanceof Player ps ? ps : null;
        if (p == null) return;
        Run r = byPlayer.get(p.getUniqueId());
        if (r == null || r.gimmick == null) return;
        try {
            r.gimmick.onAttack(r, p, e.getEntity());
        } catch (Throwable t) {
            plugin.getLogger().warning("[레이드] 기믹 공격 오류: " + t);
        }
    }

    /** 기믹 물체 치기 (해골 · 수정 등 생물이 아닌 것) */
    @EventHandler(priority = EventPriority.HIGH)
    public void onPreAttack(io.papermc.paper.event.player.PrePlayerAttackEntityEvent e) {
        Run r = byPlayer.get(e.getPlayer().getUniqueId());
        if (r == null || r.gimmick == null) return;
        try {
            if (r.gimmick.onPreAttack(r, e.getPlayer(), e.getAttacked())) e.setCancelled(true);
        } catch (Throwable t) {
            plugin.getLogger().warning("[레이드] 기믹 공격 오류: " + t);
            e.setCancelled(true);
        }
    }

    /** 기믹이 바꾼 블록은 캐거나 부술 수 없어요 (끝나면 원래대로 돌아가요) */
    @EventHandler(priority = EventPriority.HIGH)
    public void onGimmickBlockBreak(org.bukkit.event.block.BlockBreakEvent e) {
        if (!WitherGimmicks.Blocks.JOURNAL.isEmpty() && WitherGimmicks.Blocks.JOURNAL.containsKey(WitherGimmicks.Blocks.key(e.getBlock().getLocation())))
            e.setCancelled(true);
    }

    /** 기믹 블록 좌클릭 (스컬크 센서 등) */
    @EventHandler(priority = EventPriority.HIGH)
    public void onClickBlock(PlayerInteractEvent e) {
        if (e.getAction() != org.bukkit.event.block.Action.LEFT_CLICK_BLOCK || e.getClickedBlock() == null) return;
        Run r = byPlayer.get(e.getPlayer().getUniqueId());
        if (r == null || r.gimmick == null) return;
        try {
            if (r.gimmick.onClickBlock(r, e.getPlayer(), e.getClickedBlock())) e.setCancelled(true);
        } catch (Throwable t) {
            plugin.getLogger().warning("[레이드] 기믹 클릭 오류: " + t);
            e.setCancelled(true);
        }
    }

    public static String job(Player p) {
        try {
            com.ch.rpgcore.CHRPGCore c = com.ch.rpgcore.CHRPGCore.get();
            if (c == null) return "";
            ItemStack w = c.equipment().get(p.getUniqueId(), com.ch.rpgcore.equip.EquipSlot.WEAPON);
            if (w == null) return "";
            var t = com.ch.rpgcore.item.RpgItems.getWeaponType(w);
            return t == null ? "" : t.name();
        } catch (Throwable t) {
            return "";
        }
    }

    private void hud(Run r, long now) {
        guardHp(r);
        double hp = 0, max = r.def.hp;
        if (r.boss != null && r.boss.isValid()) {
            hp = r.boss.getHealth();
            AttributeInstance a = r.boss.getAttribute(Attribute.MAX_HEALTH);
            if (a != null) max = a.getValue();
        } else if (r.phase == 0) hp = max;
        long left = Math.max(0, (r.endAt - now) / 1000);
        StringJoiner ms = new StringJoiner(";");
        for (Member m : r.members.values()) {
            Player p = Bukkit.getPlayer(m.id);
            int pct = 0;
            String jb = "";
            if (p != null && !m.dead && !m.left) {
                AttributeInstance a = p.getAttribute(Attribute.MAX_HEALTH);
                pct = (int) Math.round(p.getHealth() * 100 / (a == null ? 20 : a.getValue()));
            }
            if (p != null) jb = job(p);
            ms.add(clean(m.name) + "~" + pct + "~" + jb + "~" + (m.left ? 2 : m.dead ? 1 : 0));
        }
        String gl = r.gimmick != null ? r.gimmick.label() : r.stunUntil > now ? "무력화! 지금 공격하세요" : "";
        String msg = "raid_hud|" + clean(r.def.stage) + "|" + clean(r.def.boss) + "|" + (long) Math.ceil(hp) + "|" + (long) max
                + "|" + r.def.lines + "|" + left + "|" + ms + "|" + clean(gl);
        for (Player p : r.online()) Net.send(p, msg);
    }

    // ------------------------------------------------------------------ 죽음 · 관전

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDeath(PlayerDeathEvent e) {
        Player p = e.getPlayer();
        Run r = byPlayer.get(p.getUniqueId());
        if (r == null || r.phase == 2) return;
        Member m = r.members.get(p.getUniqueId());
        if (m == null || m.left) return;
        e.setKeepInventory(true);
        e.getDrops().clear();
        e.setKeepLevel(true);
        e.setDroppedExp(0);
        e.deathMessage(null);
        m.dead = true;
        for (Player o : r.online()) plugin.msg(o, "&c☠ &f" + m.name + "&7님이 쓰러졌어요.");
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline() && p.isDead()) p.spigot().respawn();
        }, 2L);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onRespawn(PlayerRespawnEvent e) {
        Player p = e.getPlayer();
        Run r = byPlayer.get(p.getUniqueId());
        if (r == null || r.phase == 2) return;
        Member m = r.members.get(p.getUniqueId());
        if (m == null || !m.dead || m.left) return;
        Player alive = r.aliveOther(p.getUniqueId());
        e.setRespawnLocation(alive != null ? alive.getLocation() : r.def.arena);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!p.isOnline() || r.phase == 2) return;
            p.setGameMode(GameMode.SPECTATOR);
            Player a = r.aliveOther(p.getUniqueId());
            if (a != null) p.setSpectatorTarget(a);
            p.showTitle(net.kyori.adventure.title.Title.title(Text.c("&7관전 중"), Text.c("&8파티원이 이기면 보상을 같이 받아요")));
        }, 2L);
    }

    /** 관전자가 관전 메뉴로 다른 곳에 가는 것 막기 */
    @EventHandler(ignoreCancelled = true)
    public void onSpectateTp(PlayerTeleportEvent e) {
        if (e.getCause() != PlayerTeleportEvent.TeleportCause.SPECTATE) return;
        Run r = byPlayer.get(e.getPlayer().getUniqueId());
        if (r != null && r.phase != 2) e.setCancelled(true);
    }

    /** 레이드 중에 /스폰 같은 걸로 월드를 떠나면 포기 */
    @EventHandler
    public void onWorld(PlayerChangedWorldEvent e) {
        Player p = e.getPlayer();
        Run r = byPlayer.get(p.getUniqueId());
        if (r == null || r.moving || r.phase == 2) return;
        Member m = r.members.get(p.getUniqueId());
        if (m == null || m.left) return;
        if (r.def.arena != null && p.getWorld() == r.def.arena.getWorld()) return;
        m.left = true;
        byPlayer.remove(p.getUniqueId());
        if (p.getGameMode() == GameMode.SPECTATOR) p.setGameMode(m.mode);
        Net.send(p, "raid_end");
        failByLeave(r, m.name + "님이 레이드를 떠났어요");
    }

    /** 한 명이라도 나가면 레이드 실패 → 5초 뒤 모두 입장했던 곳으로 */
    private void failByLeave(Run r, String why) {
        for (Player o : r.online()) plugin.msg(o, "&c" + why + " &7→ 레이드 실패");
        finish(r, false, why, false);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        viewing.remove(p.getUniqueId());
        insidePortal.remove(p.getUniqueId());
        Run r = byPlayer.remove(p.getUniqueId());
        if (r == null) return;
        Member m = r.members.get(p.getUniqueId());
        if (m == null || m.left) return;
        m.left = true;
        pending(p.getUniqueId(), m);
        plugin.party().leave(p.getUniqueId());
        failByLeave(r, m.name + "님이 접속을 끊었어요");
    }

    private void pending(UUID id, Member m) {
        String b = id + ".pending.";
        data.set(b + "back", m.back);
        data.set(b + "mode", m.mode.name());
        saveData();
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        String b = p.getUniqueId() + ".pending.";
        Location back = data.getLocation(b + "back");
        if (back == null) return;
        String mode = data.getString(b + "mode", "SURVIVAL");
        data.set(p.getUniqueId() + ".pending", null);
        saveData();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!p.isOnline()) return;
            try {
                p.setGameMode(GameMode.valueOf(mode));
            } catch (IllegalArgumentException ignored) {
                p.setGameMode(GameMode.SURVIVAL);
            }
            if (back.getWorld() != null) p.teleport(back);
            plugin.msg(p, "&7레이드 도중에 나가서 입장했던 곳으로 돌아왔어요.");
        }, 10L);
    }

    @EventHandler
    public void onBossDeath(EntityDeathEvent e) {
        for (Run r : new ArrayList<>(runs.values()))
            if (r.phase == 1 && r.boss != null && r.boss.getUniqueId().equals(e.getEntity().getUniqueId())) win(r);
    }

    private void leave(Player p) {
        Run r = byPlayer.get(p.getUniqueId());
        if (r == null || r.phase == 2) return;
        Member m = r.members.get(p.getUniqueId());
        if (m == null || m.left) return;
        m.left = true;
        byPlayer.remove(p.getUniqueId());
        restore(p, m);
        plugin.msg(p, "&7레이드를 떠났어요. &c(레이드 실패)");
        failByLeave(r, m.name + "님이 레이드를 떠났어요");
    }

    private void restore(Player p, Member m) {
        if (p.getGameMode() == GameMode.SPECTATOR) p.setSpectatorTarget(null);
        p.setGameMode(m.mode);
        AttributeInstance a = p.getAttribute(Attribute.MAX_HEALTH);
        if (a != null && !p.isDead()) p.setHealth(a.getValue());
        Net.send(p, "raid_end");
        Location to = exitFor(m);
        if (to == null) return;
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!p.isOnline()) return;
            p.teleportAsync(to).thenAccept(ok -> {
                if (!ok) Bukkit.getScheduler().runTaskLater(plugin, () -> { if (p.isOnline()) p.teleport(to); }, 5L);
            });
        }, 2L);
    }

    /** 돌아갈 곳: 통합 포탈 바로 앞 (포탈 안이면 밖으로 밀어내요) */
    private Location exitFor(Member m) {
        Location b = m.back == null ? null : m.back.clone();
        if (portalReady()) {
            World w = Bukkit.getWorld(portalWorld);
            if (w != null && (b == null || b.getWorld() != w)) {
                double cx = (portal1[0] + portal2[0]) / 2.0 + 0.5, cz = (portal1[2] + portal2[2]) / 2.0 + 0.5;
                int y = Math.min(portal1[1], portal2[1]);
                boolean alongX = Math.abs(portal1[0] - portal2[0]) >= Math.abs(portal1[2] - portal2[2]);
                b = alongX ? new Location(w, cx, y, Math.max(portal1[2], portal2[2]) + 2.5, 0, 0)
                           : new Location(w, Math.max(portal1[0], portal2[0]) + 2.5, y, cz, -90, 0);
            }
            if (b != null && inGlobalPortal(b)) {
                org.bukkit.util.Vector back = b.getDirection().setY(0);
                if (back.lengthSquared() < 1e-4) back = new org.bukkit.util.Vector(0, 0, 1);
                back.normalize().multiply(-0.5);
                for (int i = 0; i < 24 && inGlobalPortal(b); i++) b.add(back);
                b.add(back.clone().multiply(2));
                b.setYaw(b.getYaw() + 180);
            }
        }
        if (b == null || b.getWorld() == null) return null;
        b.setPitch(0);
        return b;
    }

    private void r_moving(Player p, boolean v) {
        Run r = byPlayer.get(p.getUniqueId());
        if (r != null) r.moving = v;
    }

    // ------------------------------------------------------------------ 끝

    private void win(Run r) {
        if (r.phase == 2) return;
        r.phase = 2;
        long took = (System.currentTimeMillis() - (r.endAt - r.def.time * 1000L)) / 1000;
        String time = String.format("%d:%02d", took / 60, took % 60);
        sendResult(r, time);
        if (r.test) {
            for (Player p : r.online()) {
                p.showTitle(net.kyori.adventure.title.Title.title(Text.c("&6&l테스트 클리어!"), Text.c("&f" + r.def.stage + " &7· " + time)));
                plugin.msg(p, "&7테스트라서 횟수 · 보상은 없어요. 10초 뒤에 돌아가요.");
            }
            hud(r, System.currentTimeMillis());
            Bukkit.getScheduler().runTaskLater(plugin, () -> close(r), 200L);
            return;
        }
        for (Member m : r.members.values()) {
            if (m.left) continue;
            Player p = Bukkit.getPlayer(m.id);
            boolean firstTime = !cleared(m.id, r.def.id);
            addClear(m.id, r.def.id);
            if (p == null) continue;
            if (firstTime) {
                double bonus = r.def.gold * 2; // 골드 3배 (기본 1배 + 보너스 2배)
                if (bonus > 0 && plugin.economy() != null && plugin.economy().ok()) plugin.economy().deposit(p, bonus);
                com.ch.play.mail.MailService.give(p, "레이드 첫 클리어 보너스", com.ch.play.station.Materials.abyssEssence(1));
                plugin.msg(p, "&6[레이드] &e첫 클리어 보너스! &6+" + (long) bonus + "골드 &7· &5심연 정수 x1 &8(우편함)");
            }
            p.showTitle(net.kyori.adventure.title.Title.title(Text.c("&6&l클리어!"), Text.c("&f" + r.def.stage + " &7· " + time)));
            p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.2f, 1f);
            if (r.def.gold > 0 && plugin.economy() != null && plugin.economy().ok()) {
                plugin.economy().deposit(p, r.def.gold);
                plugin.msg(p, "&6[레이드] &e+" + (long) r.def.gold + "골드");
            }
            for (Reward rw : r.def.rewards) {
                if (Math.random() * 100 >= rw.chance) continue;
                ItemStack it = rw.item.clone();
                com.ch.play.mail.MailService.give(p, "레이드 보상", it);
                p.sendMessage(Text.c("&6[레이드] &f보상: ").append(it.effectiveName()).append(Text.c(" &7x" + it.getAmount())));
            }
            if (accessories != null) accessories.roll(p, r.def);
            int stones = stoneCount(r.def);
            if (stones > 0 && AbilityStones.give(p, stones)) plugin.msg(p, "&6[레이드] &f보상: &d어빌리티 스톤 &7x" + stones);
            {
                ItemStack sh = com.ch.play.station.Materials.abyssShard(shardCount(r.def));
                com.ch.play.mail.MailService.give(p, "레이드 보상 (심연 조각)", sh);
                plugin.msg(p, "&6[레이드] &f보상: &5심연 조각 &7x" + sh.getAmount());
            }
            if (Math.random() * 100 < essenceChance(r.def)) {
                com.ch.play.mail.MailService.give(p, "레이드 보상 (심연 정수)", com.ch.play.station.Materials.abyssEssence(1));
                plugin.msg(p, "&6[레이드] &f보상: &5&l심연 정수 &7x1 &d(행운!)");
            }
            plugin.msg(p, (limited() ? "&7오늘 클리어 " + todayCount(m.id) + "/" + dailyMax() + " · " : "&7") + "10초 뒤에 돌아가요.");
            if (plugin.achievements() != null) {
                plugin.achievements().add(p, "raid", 1);
                plugin.achievements().check(p, "raid_bosses");
            }
        }
        saveData();
        List<Member> present = r.members.values().stream().filter(m -> !m.left).toList();
        int rank = firsts.record(r.def.id, present.stream().map(m -> m.id).toList(), present.stream().map(m -> m.name).toList(), took);
        if (rank > 0) announceFirst(r.def, rank, present, time);
        else Bukkit.broadcast(Text.c("&6[레이드] &f" + String.join(", ", present.stream().map(m -> m.name).toList())
                + "&e 파티가 &6" + r.def.stage + "&e 를 클리어했어요! &7(" + time + ")"));
        hud(r, System.currentTimeMillis());
        Bukkit.getScheduler().runTaskLater(plugin, () -> close(r), 200L);
    }

    final RaidFirsts firsts;

    /** 클리어 결과 화면 (모드): 파티원별 피해 · 치유량, MVP = 피해 + 치유 가장 높은 사람 */
    private void sendResult(Run r, String time) {
        List<Member> ms = r.members.values().stream().filter(m -> !m.left).toList();
        if (ms.isEmpty()) return;
        Member mvp = null;
        for (Member m : ms) if (mvp == null || m.dealt + m.healed > mvp.dealt + mvp.healed) mvp = m;
        StringBuilder sb = new StringBuilder();
        for (Member m : ms) {
            if (sb.length() > 0) sb.append(';');
            String job = "";
            try {
                Player p = Bukkit.getPlayer(m.id);
                var w = p == null || com.ch.rpgcore.CHRPGCore.get() == null ? null : com.ch.rpgcore.CHRPGCore.get().job(p);
                job = w == null ? "" : switch (w.name()) {
                    case "PISTOL", "BOW" -> "보우마스터";
                    case "SWORD" -> "소드마스터";
                    case "STAFF" -> "메지션";
                    case "HARP" -> "바드";
                    default -> w.korean();
                };
            } catch (Throwable ignored) {
            }
            sb.append(clean(m.name)).append('~').append(m.id).append('~').append(job).append('~')
                    .append(String.format(java.util.Locale.ROOT, "%.1f", m.dealt)).append('~')
                    .append(String.format(java.util.Locale.ROOT, "%.1f", m.healed)).append('~').append(m == mvp ? "1" : "0");
        }
        String msg = "raid_result|" + clean(r.def.stage) + "|" + clean(r.def.boss) + "|" + time + "|10|" + sb;
        for (Member m : ms) {
            Player p = Bukkit.getPlayer(m.id);
            if (p != null) Net.send(p, msg);
        }
    }

    /** 결과 화면용: 레이드 안에서 준 피해 기록 (보스 · 레이드 몹) */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onRecordDamage(EntityDamageByEntityEvent e) {
        if (!(e.getEntity() instanceof LivingEntity victim) || victim instanceof Player) return;
        Player p = null;
        if (e.getDamager() instanceof Player dp) p = dp;
        else if (e.getDamager() instanceof org.bukkit.entity.Projectile pr && pr.getShooter() instanceof Player sp) p = sp;
        if (p == null) return;
        Run r = byPlayer.get(p.getUniqueId());
        if (r == null || r.phase != 1) return;
        Member m = r.members.get(p.getUniqueId());
        if (m == null) return;
        double hp = victim.getHealth() + victim.getAbsorptionAmount();
        m.dealt += Math.max(0, Math.min(e.getFinalDamage(), hp));
    }

    private static final String[] RANK_NAME = {"", "최초", "두 번째", "세 번째"};
    private static final String[] RANK_COLOR = {"", "&6", "&f", "&#CD7F32"};

    /** 서버 1 · 2 · 3등 클리어: 전체 채팅 · 화면 · 디스코드, 1등 파티는 칭호 */
    private void announceFirst(Def d, int rank, List<Member> present, String time) {
        String names = String.join(", ", present.stream().map(m -> m.name).toList());
        String c = RANK_COLOR[rank];
        String head = c + "&l🏆 " + d.stage + " 서버 " + RANK_NAME[rank] + " 클리어!";
        Bukkit.broadcast(Text.c(" "));
        Bukkit.broadcast(Text.c(head));
        Bukkit.broadcast(Text.c("&f  " + names + " &7파티 · " + d.boss + " · " + time));
        Bukkit.broadcast(Text.c(" "));
        for (Player o : Bukkit.getOnlinePlayers()) {
            o.showTitle(net.kyori.adventure.title.Title.title(Text.c(c + "&l" + d.stage + " " + rank + "등!"), Text.c("&f" + names + " &7파티 · " + time),
                    net.kyori.adventure.title.Title.Times.times(java.time.Duration.ofMillis(300), java.time.Duration.ofMillis(3500), java.time.Duration.ofMillis(800))));
            o.playSound(o.getLocation(), rank == 1 ? Sound.UI_TOAST_CHALLENGE_COMPLETE : Sound.ENTITY_PLAYER_LEVELUP, 0.2f, 1f);
        }
        String medal = rank == 1 ? "🥇" : rank == 2 ? "🥈" : "🥉";
        discord(medal + " **" + d.stage + "** 서버 " + RANK_NAME[rank] + " 클리어! — " + names + " 파티 (" + d.boss + " · " + time + ")");
        if (rank == 1) {
            String tid = "raid_first_" + d.id;
            String disp = "&6[" + d.stage + " 퍼스트]";
            for (Member m : present) {
                boolean got = grantTitle(m.id, tid, disp, d.stage + " 서버 최초 클리어 파티");
                Player p = Bukkit.getPlayer(m.id);
                if (p != null && got) plugin.msg(p, "&6[레이드] &f칭호 " + disp + " &f를 받았어요! &7(/칭호 에서 달아요)");
            }
        }
    }

    private boolean grantTitle(UUID id, String tid, String disp, String desc) {
        try {
            com.ch.rpgcore.CHRPGCore core = com.ch.rpgcore.CHRPGCore.get();
            return core != null && core.social() != null && core.social().grant(id, tid, disp, desc);
        } catch (Throwable t) {
            plugin.getLogger().warning("[레이드] 칭호 지급 실패: " + t);
            return false;
        }
    }

    /** CH-Discord 가 있으면 공지 채널로 */
    void discord(String text) {
        if (Bukkit.getPluginCommand("디스코드공지") == null) return;
        String safe = text.replace("\n", " ").replace("\r", " ");
        try {
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "디스코드공지 " + safe);
        } catch (Throwable t) {
            plugin.getLogger().warning("[레이드] 디스코드 공지 실패: " + t);
        }
    }

    private void showFirsts(Player p) {
        plugin.msg(p, "&6[레이드] &f서버 클리어 기록 &7(보스별 1 · 2 · 3등)");
        for (Def d : defs.values()) {
            List<RaidFirsts.Entry> l = firsts.of(d.id);
            if (l.isEmpty()) {
                plugin.msg(p, " &7" + d.order + ". &f" + d.stage + " &8- 아직 아무도 못 깼어요");
                continue;
            }
            plugin.msg(p, " &7" + d.order + ". &f" + d.stage);
            for (RaidFirsts.Entry e : l) {
                long t = e.seconds();
                plugin.msg(p, "   " + RANK_COLOR[e.rank()] + e.rank() + "등 &f" + String.join(", ", e.names())
                        + " &7(" + String.format("%d:%02d", t / 60, t % 60) + " · " + e.date() + ")");
            }
        }
    }

    private static String pct(double v) {
        return v == Math.rint(v) ? String.valueOf((long) v) : String.valueOf(Math.round(v * 100) / 100.0);
    }

    /** 클라가 아이템 모양을 똑같이 그리게 (ItemsAdder 모델 포함) */
    static String spec(ItemStack it) {
        String id = it.getType().getKey().toString(), model = "", floats = "", strings = "";
        if (it.hasItemMeta()) {
            var meta = it.getItemMeta();
            try {
                if (meta.hasItemModel() && meta.getItemModel() != null) model = meta.getItemModel().toString();
            } catch (Throwable ignored) {
            }
            try {
                if (meta.hasCustomModelData()) {
                    var cmd = meta.getCustomModelDataComponent();
                    StringJoiner f = new StringJoiner(",");
                    for (Float x : cmd.getFloats()) f.add(String.valueOf(x));
                    floats = f.toString();
                    StringJoiner st = new StringJoiner(",");
                    for (String x : cmd.getStrings()) st.add(x.replaceAll("[#,|~¦]", ""));
                    strings = st.toString();
                }
            } catch (Throwable ignored) {
            }
        }
        return id + "#" + model + "#" + floats + "#" + strings;
    }

    void finish(Run r, boolean success, String reason, boolean now) {
        if (r.phase == 2) return;
        r.phase = 2;
        for (Player p : r.online()) {
            p.showTitle(net.kyori.adventure.title.Title.title(Text.c("&c&l실패"), Text.c("&7" + reason)));
            p.playSound(p.getLocation(), Sound.ENTITY_WITHER_DEATH, 0.2f, 0.6f);
        }
        if (now) close(r);
        else Bukkit.getScheduler().runTaskLater(plugin, () -> close(r), 100L);
    }

    private void close(Run r) {
        runs.remove(r.def.id);
        for (Member m : r.members.values()) {
            if (byPlayer.get(m.id) == r) byPlayer.remove(m.id);
            if (m.left) continue;
            Player p = Bukkit.getPlayer(m.id);
            if (p != null) {
                p.clearTitle();
                restore(p, m);
            }
        }
        cleanup(r);
        // 경기장 정리 시간을 두고 다음 팀 (tick 에서 불러요)
        reserved.put(r.def.id, System.currentTimeMillis() + 3000);
        reservedTeam.remove(r.def.id);
    }

    private void cleanup(Run r) {
        if (r.gimmick != null) {
            try {
                r.gimmick.end(r, true);
            } catch (Throwable t) {
                plugin.getLogger().warning("[레이드] 기믹 정리 오류: " + t);
            }
            r.gimmick = null;
        }
        if (r.boss != null && r.boss.isValid()) r.boss.remove();
        Location c = r.def.bossAt;
        if (c == null || c.getWorld() == null) return;
        try {
            var mm = io.lumine.mythic.bukkit.MythicBukkit.inst().getMobManager();
            for (Entity e : c.getWorld().getNearbyEntities(c, 100, 60, 100))
                if (!(e instanceof Player) && mm.isMythicMob(e)) e.remove();
        } catch (Throwable ignored) {
        }
        // 바닥에 떨어진 아이템 · 화살 · 경험치 정리 (다음 팀을 위해)
        try {
            for (Entity e : c.getWorld().getNearbyEntities(c, 100, 60, 100))
                if (e instanceof org.bukkit.entity.Item || e instanceof org.bukkit.entity.AbstractArrow || e instanceof org.bukkit.entity.ExperienceOrb)
                    e.remove();
        } catch (Throwable ignored) {
        }
    }

    // ------------------------------------------------------------------ 대기열

    /** 보스 ID → 줄 선 파티장 (순서대로) */
    private final Map<String, java.util.ArrayDeque<UUID>> queues = new HashMap<>();
    /** 보스 ID → 이 시간까지 경기장 예약 (정리 · 다음 팀 카운트다운) */
    private final Map<String, Long> reserved = new HashMap<>();
    /** 보스 ID → 카운트다운 중인 파티장 */
    private final Map<String, UUID> reservedTeam = new HashMap<>();
    private long lastQueueBar;

    java.util.ArrayDeque<UUID> queueOf(String id) {
        return queues.computeIfAbsent(id, k -> new java.util.ArrayDeque<>());
    }

    /** 파티장이 줄 선 보스 (없으면 null) */
    String queuedFor(UUID leader) {
        for (Map.Entry<String, java.util.ArrayDeque<UUID>> e : queues.entrySet())
            if (e.getValue().contains(leader)) return e.getKey();
        for (Map.Entry<String, UUID> e : reservedTeam.entrySet())
            if (e.getValue().equals(leader)) return e.getKey();
        return null;
    }

    /** 1부터 (카운트다운 중이면 0, 없으면 -1) */
    int queuePos(UUID leader, String id) {
        if (leader.equals(reservedTeam.get(id))) return 0;
        int i = 1;
        for (UUID u : queueOf(id)) {
            if (u.equals(leader)) return i;
            i++;
        }
        return -1;
    }

    /** tick 에서: 빈 경기장에 다음 팀 · 대기 표시 */
    private void tickQueue(long now) {
        for (Def d : defs.values()) {
            if (runs.containsKey(d.id)) continue;
            Long until = reserved.get(d.id);
            UUID team = reservedTeam.get(d.id);
            if (until != null && now < until) continue;
            if (team != null) {
                // 카운트다운 끝 → 입장
                reserved.remove(d.id);
                reservedTeam.remove(d.id);
                List<Player> ps = readyMembers(d, team, true);
                if (ps != null) start(d, ps);
                continue;
            }
            reserved.remove(d.id);
            callNext(d);
        }
        if (now - lastQueueBar >= 2000) {
            lastQueueBar = now;
            for (Map.Entry<String, java.util.ArrayDeque<UUID>> e : queues.entrySet()) {
                Def d = defs.get(e.getKey());
                if (d == null) continue;
                int i = 1;
                for (UUID lead : new ArrayList<>(e.getValue())) {
                    PartyService.Party pt = plugin.party().of(lead);
                    if (pt == null || !pt.leader().equals(lead)) {
                        e.getValue().remove(lead);
                        continue;
                    }
                    for (Player m : pt.online())
                        if (!inRaid(m.getUniqueId())) m.sendActionBar(Text.c("&e" + d.stage + " 대기 " + i + "번째"));
                    i++;
                }
            }
        }
    }

    /** 줄 맨 앞 팀을 불러요: 10초 카운트다운 (안 되는 팀은 건너뛰고 다음) */
    private void callNext(Def d) {
        java.util.ArrayDeque<UUID> q = queues.get(d.id);
        while (q != null && !q.isEmpty()) {
            UUID lead = q.pollFirst();
            if (readyMembers(d, lead, false) == null) continue;
            PartyService.Party pt = plugin.party().of(lead);
            reservedTeam.put(d.id, lead);
            reserved.put(d.id, System.currentTimeMillis() + 10_000);
            for (Player m : pt.online()) {
                plugin.msg(m, "&6[레이드] &e차례가 됐어요! &f10초 뒤 '" + d.stage + "' 에 자동으로 입장해요.");
                m.showTitle(net.kyori.adventure.title.Title.title(Text.c("&6레이드 차례!"), Text.c("&f10초 뒤 " + d.stage + " 입장"),
                        net.kyori.adventure.title.Title.Times.times(java.time.Duration.ofMillis(200), java.time.Duration.ofMillis(3000), java.time.Duration.ofMillis(500))));
                m.playSound(m.getLocation(), Sound.BLOCK_NOTE_BLOCK_BELL, 0.2f, 1.2f);
            }
            // 뒤에 선 팀들 순서 알림
            int i = 1;
            for (UUID other : q) {
                PartyService.Party op = plugin.party().of(other);
                if (op != null) for (Player m : op.online()) plugin.msg(m, "&6[레이드] &7'" + d.stage + "' 대기 &e" + i + "번째&7가 됐어요.");
                i++;
            }
            return;
        }
    }

    /**
     * 차례가 온 팀에서 들어갈 수 있는 사람들 (접속 · 레이드 중 아님 · 앞 단계 클리어 · 살아 있음).
     * 안 되면 파티에 이유를 알리고 null
     */
    private List<Player> readyMembers(Def d, UUID lead, boolean last) {
        PartyService.Party pt = plugin.party().of(lead);
        if (pt == null || !pt.leader().equals(lead)) return null;
        if (d.arena == null || d.bossAt == null || d.arena.getWorld() == null) return null;
        List<Player> ps = new ArrayList<>();
        Def prev = previous(d);
        for (UUID u : pt.members()) {
            Player m = Bukkit.getPlayer(u);
            if (m == null || inRaid(u) || outOfClears(u)) continue;
            if (prev != null && plugin.getConfig().getBoolean("raid.require-previous", true) && !cleared(u, prev.id)) continue;
            if (m.isDead()) continue;
            ps.add(m);
        }
        String why = null;
        if (ps.size() < minParty()) why = "들어갈 수 있는 파티원이 " + minParty() + "명보다 적어요 (접속 · 레이드 중 확인)";
        else if (bards(ps.stream().map(Player::getUniqueId).toList()) > 1) why = "바드가 두 명 이상이에요";
        if (why != null) {
            for (Player m : pt.online()) plugin.msg(m, "&6[레이드] &c'" + d.stage + "' 차례였는데 " + why + ". &7대기열에서 빠졌어요.");
            return null;
        }
        return ps;
    }

    // ------------------------------------------------------------------ 명령어

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (cmd.getName().equals("레이드")) {
            if (!(s instanceof Player p)) return true;
            if (a.length > 0 && a[0].equals("기록")) {
                showFirsts(p);
                return true;
            }
            if (a.length > 0 && a[0].equals("떠나기")) {
                if (inRaid(p.getUniqueId())) leave(p);
                else plugin.msg(p, "&7레이드 중이 아니에요.");
                return true;
            }
            if (a.length > 0 && a[0].equals("대기취소")) {
                String q = queuedFor(p.getUniqueId());
                if (q == null) {
                    PartyService.Party pt = plugin.party().of(p.getUniqueId());
                    plugin.msg(p, pt != null && queuedFor(pt.leader()) != null ? "&7파티장만 대기를 취소할 수 있어요." : "&7대기 중인 레이드가 없어요.");
                    return true;
                }
                queueOf(q).remove(p.getUniqueId());
                if (p.getUniqueId().equals(reservedTeam.get(q))) {
                    reservedTeam.remove(q);
                    reserved.remove(q);
                }
                PartyService.Party pt = plugin.party().of(p.getUniqueId());
                for (Player m : pt == null ? List.of(p) : pt.online()) plugin.msg(m, "&6[레이드] &7대기열에서 빠졌어요.");
                return true;
            }
            plugin.msg(p, "&6[레이드] " + (limited() ? "&7오늘 클리어 &f" + todayCount(p.getUniqueId()) + "/" + dailyMax() : "&7진행도"));
            {
                String q = queuedFor(p.getUniqueId());
                if (q == null) {
                    PartyService.Party pt = plugin.party().of(p.getUniqueId());
                    if (pt != null) q = queuedFor(pt.leader());
                    if (q != null) plugin.msg(p, "&e대기: '" + defs.get(q).stage + "' 대기열 " + queuePos(pt.leader(), q) + "번째");
                } else plugin.msg(p, "&e대기: '" + defs.get(q).stage + "' 대기열 " + queuePos(p.getUniqueId(), q) + "번째 &8(/레이드 대기취소)");
            }
            for (Def d : defs.values())
                plugin.msg(p, " &7" + d.order + ". " + (cleared(p.getUniqueId(), d.id) ? "&a✔ " : "&8· ") + "&f" + d.stage + " &7- " + d.boss);
            plugin.msg(p, "&8서버 1 · 2 · 3등: /레이드 기록 · 대기 취소: /레이드 대기취소 · 레이드 중 나가기: /레이드 떠나기");
            return true;
        }
        if (!s.hasPermission("chplay.admin")) {
            plugin.msg(s, "&c권한이 없어요.");
            return true;
        }
        if (a.length == 0 && s instanceof Player gp) {
            plugin.raidAdmin().openMain(gp);
            return true;
        }
        if (a.length == 0) {
            plugin.msg(s, "&6/레이드관리 &7명령어");
            plugin.msg(s, "&e목록 · 생성 <ID> <MM몹> <단계이름> · 삭제 <ID>");
            plugin.msg(s, "&e경기장 <ID> &7(내 위치 = 파티 시작 자리) · &e보스위치 <ID>");
            plugin.msg(s, "&e포탈 <ID> 1 &7/ &e포탈 <ID> 2 &7(입장 포탈 두 모서리, 발밑 블록)");
            plugin.msg(s, "&e체력 · 줄 · 레벨 · 골드 · 시간 · 순서 <ID> <숫자>");
            plugin.msg(s, "&e이름 <ID> <보스이름> · 단계 <ID> <단계이름> · 몹 <ID> <MM몹>");
            plugin.msg(s, "&e보상추가 <ID> <확률%> &7(손에 든 장비) · &e보상목록 <ID> · 보상삭제 <ID> <번호>");
            plugin.msg(s, "&e종료 <ID> &7(강제 실패) · &e횟수초기화 <플레이어> · &e기믹 <ID> <기믹> &7(시험 발동)");
            plugin.msg(s, "&e기록초기화 <ID|전체> &7(서버 1 · 2 · 3등 기록 지우기 · 준 칭호는 그대로)");
            return true;
        }
        Player p = s instanceof Player pp ? pp : null;
        String sub = a[0];
        if (sub.equals("기록초기화")) {
            if (a.length < 2) {
                plugin.msg(s, "&7/레이드관리 기록초기화 <ID|전체>");
                return true;
            }
            if (a[1].equals("전체")) firsts.clear(null);
            else if (defs.containsKey(a[1])) firsts.clear(a[1]);
            else {
                plugin.msg(s, "&c그런 레이드가 없어요.");
                return true;
            }
            plugin.msg(s, "&a서버 클리어 기록을 지웠어요.");
            return true;
        }
        if (sub.equals("목록")) {
            for (Def d : defs.values()) {
                String st = (d.arena == null ? "&c경기장X " : "") + (d.bossAt == null ? "&c보스위치X " : "") + (!portalReady() ? "&c통합포탈X " : "");
                plugin.msg(s, "&e" + d.order + ". " + d.id + " &f" + d.stage + " &7(" + d.mob + ", 체력 " + (long) d.hp + ", " + d.lines + "줄) "
                        + (st.isEmpty() ? "&a준비 완료" : st) + (runs.containsKey(d.id) ? " &6[진행 중]" : ""));
            }
            return true;
        }
        if (sub.equals("횟수초기화") && a.length >= 2) {
            OfflinePlayer op = Bukkit.getOfflinePlayer(a[1]);
            data.set(op.getUniqueId() + ".count", 0);
            saveData();
            plugin.msg(s, "&a" + a[1] + "의 오늘 횟수를 초기화했어요.");
            return true;
        }
        if (a.length < 2) {
            plugin.msg(s, "&cID를 적어 주세요.");
            return true;
        }
        String id = a[1];
        String rest = a.length >= 3 ? String.join(" ", Arrays.copyOfRange(a, 2, a.length)) : "";
        Def d = defs.get(id);
        if (sub.equals("생성")) {
            if (d != null || a.length < 4) {
                plugin.msg(s, d != null ? "&c이미 있는 ID예요." : "&7/레이드관리 생성 <ID> <MM몹> <단계이름>");
                return true;
            }
            d = new Def(id);
            d.mob = a[2];
            d.stage = String.join(" ", Arrays.copyOfRange(a, 3, a.length));
            d.boss = d.mob;
            d.order = defs.size() + 1;
            defs.put(id, d);
            save();
            plugin.msg(s, "&a레이드 &f" + d.stage + " &a를 만들었어요. 경기장 · 보스위치 · 포탈을 정해 주세요.");
            return true;
        }
        if (d == null) {
            plugin.msg(s, "&c그런 레이드가 없어요: " + id);
            return true;
        }
        try {
            switch (sub) {
                case "삭제" -> {
                    defs.remove(id);
                    plugin.msg(s, "&7레이드를 지웠어요.");
                }
                case "경기장" -> d.arena = p.getLocation();
                case "보스위치" -> d.bossAt = p.getLocation();
                case "포탈" -> {
                    Location l = p.getLocation();
                    int[] pos = {l.getBlockX(), l.getBlockY(), l.getBlockZ()};
                    portalWorld = l.getWorld().getName();
                    if (rest.trim().equals("2")) portal2 = pos;
                    else portal1 = pos;
                    plugin.msg(s, "&7(입장 포탈은 모든 레이드가 같이 써요)");
                }
                case "체력" -> d.hp = Math.max(1, Double.parseDouble(rest.trim()));
                case "줄" -> d.lines = Math.max(1, Integer.parseInt(rest.trim()));
                case "레벨" -> d.level = Integer.parseInt(rest.trim());
                case "골드" -> d.gold = Double.parseDouble(rest.trim());
                case "시간" -> d.time = Math.max(60, Integer.parseInt(rest.trim()));
                case "순서" -> {
                    d.order = Integer.parseInt(rest.trim());
                    sort();
                }
                case "이름" -> d.boss = rest;
                case "단계" -> d.stage = rest;
                case "몹" -> d.mob = rest.trim();
                case "보상추가" -> {
                    ItemStack hand = p.getInventory().getItemInMainHand();
                    if (hand.getType().isAir()) {
                        plugin.msg(s, "&c보상으로 줄 아이템을 손에 들어 주세요.");
                        return true;
                    }
                    double ch = rest.isBlank() ? 100 : Double.parseDouble(rest.trim().replace("%", ""));
                    d.rewards.add(new Reward(hand.clone(), Math.max(0.01, Math.min(100, ch))));
                }
                case "보상목록" -> {
                    if (d.rewards.isEmpty()) plugin.msg(s, "&7보상 아이템이 없어요. (골드만)");
                    for (int i = 0; i < d.rewards.size(); i++)
                        s.sendMessage(Text.c("&e" + (i + 1) + ". &f").append(d.rewards.get(i).item.effectiveName())
                                .append(Text.c(" &7x" + d.rewards.get(i).item.getAmount() + " · " + d.rewards.get(i).chance + "%")));
                    return true;
                }
                case "보상삭제" -> {
                    int n = Integer.parseInt(rest.trim()) - 1;
                    if (n < 0 || n >= d.rewards.size()) {
                        plugin.msg(s, "&c번호가 없어요.");
                        return true;
                    }
                    d.rewards.remove(n);
                }
                case "기믹" -> {
                    // 시험용: 진행 중인 레이드에서 기믹 하나를 바로 발동
                    Run r = runs.get(id);
                    String g = rest.trim().toLowerCase(java.util.Locale.ROOT);
                    if (r == null || r.phase != 1 || r.boss == null || !r.boss.isValid()) plugin.msg(s, "&7전투 중인 레이드가 아니에요.");
                    else if (r.gimmick != null) plugin.msg(s, "&7이미 기믹이 진행 중이에요.");
                    else {
                        RaidGimmicks.Gimmick gm = null;
                        try {
                            gm = RaidGimmicks.create(plugin, g, r);
                        } catch (Throwable t) {
                            plugin.getLogger().warning("[레이드] 기믹 시작 오류 (" + g + "): " + t);
                        }
                        if (gm == null) plugin.msg(s, "&c모르는 기믹이에요: &f" + g + " &7(" + String.join(", ", RaidGimmicks.NAMES) + ")");
                        else {
                            r.boss.setInvulnerable(true);
                            r.boss.setAI(false);
                            r.gimmick = gm;
                            plugin.msg(s, "&a기믹을 발동했어요: &f" + g);
                        }
                    }
                    return true;
                }
                case "종료" -> {
                    Run r = runs.get(id);
                    if (r == null) plugin.msg(s, "&7진행 중이 아니에요.");
                    else finish(r, false, "관리자가 종료했어요", false);
                    return true;
                }
                default -> {
                    plugin.msg(s, "&c모르는 명령이에요. /레이드관리");
                    return true;
                }
            }
        } catch (NumberFormatException ex) {
            plugin.msg(s, "&c숫자를 적어 주세요.");
            return true;
        } catch (NullPointerException ex) {
            plugin.msg(s, "&c게임 안에서 써 주세요.");
            return true;
        }
        save();
        plugin.msg(s, "&a저장했어요: &f" + d.stage + " &7(" + sub + ")");
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        List<String> out = new ArrayList<>();
        if (cmd.getName().equals("레이드")) {
            if (a.length == 1) out.add("떠나기");
            return out;
        }
        if (a.length == 1) out.addAll(List.of("목록", "생성", "삭제", "경기장", "보스위치", "포탈", "체력", "줄", "레벨", "골드", "시간", "순서",
                "이름", "단계", "몹", "보상추가", "보상목록", "보상삭제", "종료", "횟수초기화"));
        else if (a.length == 2 && a[0].equals("횟수초기화")) Bukkit.getOnlinePlayers().forEach(p -> out.add(p.getName()));
        else if (a.length == 2 && !a[0].equals("생성")) out.addAll(defs.keySet());
        else if (a.length == 3 && a[0].equals("포탈")) out.addAll(List.of("1", "2"));
        return out;
    }
}
