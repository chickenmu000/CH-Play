package com.ch.play.pal;

import com.ch.play.CHPlay;
import com.ch.play.land.Plot;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.util.HashMap;
import java.util.Map;

/**
 * 펠 피로도 (0 = 쌩쌩 · 100 = 너무 피곤해요)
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

    /**
     * 밤이면 이 펠이 잘 침대 자리를 정해요 (침대 하나에 펠 하나).
     * 낮이 되면 침대에서 잔 펠은 피로가 0 으로 초기화돼요.
     * @return 누울 자리 (낮이거나 빈 침대가 없으면 null)
     */
    public org.bukkit.Location bed(OwnedPal p, Plot plot, World w) {
        if (p == null) return null;
        String have = bedOf.get(p.id);
        if (!enabled() || plot == null || !night(w)) {
            if (have != null) {
                // 아침: 침대에서 잔 펠은 쌩쌩하게
                bedOf.remove(p.id);
                p.fatigue = 0;
                p.sleeping = false;
            }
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

    /** 밤인데 침대가 없는 펠인지 */
    public boolean bedless(OwnedPal p, World w) {
        return p != null && enabled() && night(w) && !bedOf.containsKey(p.id);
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
        if (p == null || !enabled()) return 1;
        p.fatigueAt = System.currentTimeMillis();
        if (inBed) {
            // 침대에서 자요: 빨리 풀리고, 아침이 되면 0 으로
            p.sleeping = true;
            p.fatigue = Math.max(0, p.fatigue - sleepPerMinute() / 60.0 * bedMultiplier());
            return 0;
        }
        if (p.sleeping) {
            // 너무 피곤해서 그 자리에서 쓰러져 자는 중 (침대보다 느리게 풀려요)
            p.fatigue = Math.max(0, p.fatigue - sleepPerMinute() / 60.0);
            if (p.fatigue <= 0) p.sleeping = false;
            return p.sleeping ? 0 : 1;
        }
        if (working) {
            double mul = bedless(p, w) ? noBedMultiplier() : 1;
            p.fatigue = Math.min(100, p.fatigue + workPerMinute() / 60.0 * (active ? 1 : 0.1) * plugin.traits().fatigue(p) * mul);
        }
        if (p.fatigue >= 100) {
            p.sleeping = true;
            return 0;
        }
        return p.fatigue >= tiredAt() ? tiredSpeed() : 1;
    }

    /** 예전 호출용 */
    public double tick(OwnedPal p, Plot plot, World w, boolean working, boolean active) {
        return tick(p, plot, w, working, active, false);
    }

    /** 머리 위 글씨용 */
    public String text(OwnedPal p) {
        if (p == null) return "";
        int f = (int) Math.ceil(p.fatigue);
        String c = f >= 80 ? "&c" : f >= 50 ? "&e" : "&a";
        return "&7피로 " + c + f;
    }
}
