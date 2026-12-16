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
 *  - 밤에는 피로가 night-sleep-at 이상인 펠이 잠들어요 (zZ).
 *  - 자면 피로가 내려가고, 0 이 되면 깨요. 마을에 펠 침대가 있으면 침대 수만큼 2배로 빨리 풀려요.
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

    /** 1초마다 처음에 */
    public void newTick() {
        bedUsed.clear();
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
        }
        p.fatigueAt = now;
    }

    /**
     * 일하는 펠 1초. 돌려주는 값: 작업 속도 배율 (0 = 자는 중)
     * @param working 작업장이 일하는 중인지
     * @param active  근처에 사람이 있는지 (없으면 1/10 속도)
     */
    public double tick(OwnedPal p, Plot plot, World w, boolean working, boolean active) {
        if (p == null || !enabled()) return 1;
        p.fatigueAt = System.currentTimeMillis();
        boolean night = night(w);
        if (p.sleeping) {
            double mul = 1;
            int beds = plot == null ? 0 : plugin.beds().count(plot);
            if (plot != null && beds > 0) {
                int used = bedUsed.getOrDefault(plot.id, 0);
                if (used < beds) {
                    bedUsed.put(plot.id, used + 1);
                    mul = bedMultiplier();
                }
            }
            p.fatigue = Math.max(0, p.fatigue - sleepPerMinute() / 60.0 * mul);
            if (p.fatigue <= 0) p.sleeping = false;
            return p.sleeping ? 0 : 1;
        }
        if (working) {
            p.fatigue = Math.min(100, p.fatigue + workPerMinute() / 60.0 * (active ? 1 : 0.1) * plugin.traits().fatigue(p));
        }
        if (p.fatigue >= 100 || (night && p.fatigue >= nightSleepAt())) {
            p.sleeping = true;
            return 0;
        }
        return p.fatigue >= tiredAt() ? tiredSpeed() : 1;
    }

    /** 머리 위 글씨용 */
    public String text(OwnedPal p) {
        if (p == null) return "";
        int f = (int) Math.ceil(p.fatigue);
        String c = f >= 80 ? "&c" : f >= 50 ? "&e" : "&a";
        return "&7피로 " + c + f;
    }
}
