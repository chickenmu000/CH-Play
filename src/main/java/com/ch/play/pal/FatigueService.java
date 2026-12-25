package com.ch.play.pal;

import com.ch.play.CHPlay;
import com.ch.play.land.Plot;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.util.HashMap;
import java.util.Map;

/**
 * 펠 피로도 (보이는 값 100 = 쌩쌩 · 0 = 녹초, 속으로는 fatigue 0~100 이 쌓여요)
 *  - 일하면 피로도가 줄고, 낮을수록 작업이 느려져요 (min-speed 까지)
 *  - 피로도가 sleep-at(20) 이하면 잠들어요. 빈 펠 침대가 있으면 가서 자고 (더 빨리 회복), 꽉 차면 일어나요.
 *  - 일하면 올라가요. 80 이상이면 느려지고, 100 이 되면 잠들어요.
 *  - 밤에는 마을의 펠 침대에 하나씩 가서 자요. 아침이 되면 피로가 0 으로 초기화돼요.
 *  - 침대가 모자라 못 잔 펠은 밤새 피로 · 배고픔이 no-bed-multiplier 배로 빨리 줄어요.
 *  - 피로 100 이면 그 자리에서 쓰러져 자고, 0 이 되면 깨요.
 *  - 작업장에 없는 펠은 천천히 쉬어요.
 *  설정: config.yml station.fatigue.*
 */
public final class FatigueService {

    private final CHPlay plugin;
    /** 이번 틱에 침대를 쓴 펠 수 (땅 ID → 수) */
    private final Map<Integer, Integer> bedUsed = new HashMap<>();

    public FatigueService(CHPlay plugin) {
        this.plugin = plugin;
    }

    private ConfigurationSection cfg() {
        ConfigurationSection c = plugin.getConfig().getConfigurationSection("station.fatigue");
        return c != null ? c : new YamlConfiguration();
    }

    public boolean enabled() { return cfg().getBoolean("enabled", true); }

    public double workPerMinute() { return cfg().getDouble("work-per-minute", 1.2); }

    public double sleepPerMinute() { return cfg().getDouble("sleep-per-minute", 4); }

    public double restPerMinute() { return cfg().getDouble("rest-per-minute", 2); }

    public double bedMultiplier() { return cfg().getDouble("bed-multiplier", 2); }

    public double nightSleepAt() { return cfg().getDouble("night-sleep-at", 30); }

    public double tiredAt() { return cfg().getDouble("tired-at", 80); }

    public double tiredSpeed() { return cfg().getDouble("tired-speed", 0.7); }

    public static boolean night(World w) {
        if (w == null) return false;
        long t = w.getTime();
        return t >= 13000 && t <= 23000;
    }

    /** 침대 없이 밤을 새면 피로 · 배고픔이 이 배율로 빨리 줄어요 */
    public double noBedMultiplier() { return cfg().getDouble("no-bed-multiplier", 10); }

    /** 1초마다 처음에 */
    public void newTick() {
        bedUsed.clear();
    }

    /** 밤에 펠이 맡은 침대 (펠 → 침대 키) */
    private final Map<java.util.UUID, String> bedOf = new HashMap<>();

    /** 피로도 (보이는 값): 100 = 쌩쌩, 0 = 녹초. 일하면 줄어요 */
    public static int stamina(OwnedPal p) {
        return p == null ? 100 : (int) Math.floor(Math.max(0, Math.min(100, 100 - p.fatigue)));
    }

    /** 피로도가 이만큼 이하로 떨어지면 잠들어요 */
    public double sleepAt() { return cfg().getDouble("sleep-at", 20); }

    /** 피로도 0 일 때 작업 속도 (100 이면 1배, 사이는 비례) */
    public double minSpeed() { return cfg().getDouble("min-speed", 0.3); }

    /**
     * 지쳐서 자는 펠이 쓸 침대 (침대 하나에 펠 하나). 빈 침대가 없으면 그 자리에서 자요.
     * @return 누울 자리 (자는 중이 아니거나 빈 침대가 없으면 null)
     */
    public org.bukkit.Location bed(OwnedPal p, Plot plot, World w) {
        if (p == null) return null;
        String have = bedOf.get(p.id);
        if (!enabled() || plot == null || !p.sleeping) {
            if (have != null) bedOf.remove(p.id);
            return null;
        }
        Map<String, org.bukkit.Location> beds = plugin.beds().in(plot);
        if (have != null && beds.containsKey(have)) return beds.get(have);
        if (have != null) bedOf.remove(p.id); // 침대가 없어졌어요
        java.util.Set<String> used = new java.util.HashSet<>(bedOf.values());
        for (Map.Entry<String, org.bukkit.Location> e : beds.entrySet()) {
            if (used.contains(e.getKey())) continue;
            bedOf.put(p.id, e.getKey());
            return e.getValue();
        }
        return null;
    }

    /** (밤 수면 없앴어요) */
    public boolean bedless(OwnedPal p, World w) {
        return false;
    }

    /** 작업장을 떠난 펠: 침대를 비워요 */
    public void leaveBed(java.util.UUID pal) {
        bedOf.remove(pal);
    }

    /** 작업장에 없는 펠: 지난 시간만큼 쉬어요 */
    public void settle(OwnedPal p) {
        if (p == null) return;
        long now = System.currentTimeMillis();
        if (p.fatigueAt <= 0) {
            p.fatigueAt = now;
            return;
        }
        boolean working = p.station != null && !p.station.isEmpty();
        if (!working) {
            double min = (now - p.fatigueAt) / 60000.0;
            p.fatigue = Math.max(0, p.fatigue - min * restPerMinute());
            p.sleeping = false;
            bedOf.remove(p.id);
        }
        p.fatigueAt = now;
    }

    /**
     * 일하는 펠 1초. 돌려주는 값: 작업 속도 배율 (0 = 자는 중)
     * @param working 작업장이 일하는 중인지
     * @param active  근처에 사람이 있는지 (없으면 1/10 속도)
     * @param inBed   밤에 침대에서 자는 중인지
     */
    public double tick(OwnedPal p, Plot plot, World w, boolean working, boolean active, boolean inBed) {
        return tick(p, plot, w, working, active, inBed, 1);
    }

    /** gainMul: 피로가 쌓이는 배율 (연구 '펠 컨디션') */
    public double tick(OwnedPal p, Plot plot, World w, boolean working, boolean active, boolean inBed, double gainMul) {
        if (p == null || !enabled()) return 1;
        p.fatigueAt = System.currentTimeMillis();
        if (p.sleeping) {
            // 자는 중: 피로도가 다시 꽉 차면 일어나요 (침대에서 자면 더 빨리)
            p.fatigue = Math.max(0, p.fatigue - sleepPerMinute() / 60.0 * (inBed ? bedMultiplier() : 1));
            if (p.fatigue <= 0) p.sleeping = false;
            return p.sleeping ? 0 : 1;
        }
        if (working) {
            p.fatigue = Math.min(100, p.fatigue + workPerMinute() / 60.0 * (active ? 1 : 0.1) * plugin.traits().fatigue(p) * gainMul);
        }
        double st = 100 - p.fatigue;
        if (st <= sleepAt()) {
            p.sleeping = true;
            return 0;
        }
        // 피로도가 낮을수록 느려져요
        double min = Math.max(0, Math.min(1, minSpeed()));
        return min + (1 - min) * (st / 100.0);
    }

    /** 예전 호출용 */
    public double tick(OwnedPal p, Plot plot, World w, boolean working, boolean active) {
        return tick(p, plot, w, working, active, false);
    }

    /** 머리 위 글씨용 */
    public String text(OwnedPal p) {
        if (p == null) return "";
        int f = stamina(p);
        String c = f <= 30 ? "&c" : f <= 60 ? "&e" : "&a";
        return "&7피로도 " + c + f;
    }
}
