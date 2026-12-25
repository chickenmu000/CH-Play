package com.ch.play.tech;

import com.ch.play.CHPlay;
import com.ch.play.Net;
import com.ch.play.Text;
import com.ch.play.pal.PalType;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 개척 레벨: 마인크래프트 레벨과 따로. 레벨업마다 연구 포인트 (research-points-per-level, 기본 2)
 *   필요 경험치(레벨 n → n+1) = pioneer.base × n^exponent (기본 100 × n², , 최대 pioneer.max-level 50)
 *   5레벨마다 펠 보관함 +1칸
 *
 * 경험치 (config pioneer.exp.*)
 *   펠 포획  희귀도별 10 · 20 · 40 · 80 · 150 · 300, 처음 잡는 종류 ×3
 *   퀘스트   CH-Quest 보상 exp
 *   몬스터   pioneer.kill-worlds 에서 몹 레벨 × 2 (이름의 [Lv.N], 없으면 2)
 *   작업장   생산품 받기 개당 1 (하루 300), 제작대 완성품 개당 2 (하루 200)
 *   기술     처음 만들 때 50
 */
public final class PioneerService implements Listener {

    private static PioneerService instance;
    private static final Pattern LV = Pattern.compile("\\[\\s*lv\\.?\\s*(\\d+)\\s*]", Pattern.CASE_INSENSITIVE);

    private final CHPlay plugin;

    public PioneerService(CHPlay plugin) {
        this.plugin = plugin;
        instance = this;
    }

    /** 다른 플러그인(CH-RPGcore 장비 착용 레벨)용: 개척 레벨 (없으면 -1) */
    public static int level(Player p) {
        if (instance == null || p == null) return -1;
        return instance.reg().data(p).level;
    }

    /** 다른 플러그인(CH-Quest)용: 개척 경험치 주기 (리플렉션으로 불러요) */
    public static boolean give(Player p, int amount) {
        if (instance == null || p == null || amount <= 0) return false;
        instance.addExp(p, amount, "퀘스트");
        return true;
    }

    private TechRegistry reg() { return plugin.tech(); }

    public int maxLevel() {
        return Math.max(1, plugin.getConfig().getInt("pioneer.max-level", 50));
    }

    /** 레벨 n 에서 n+1 로 가는 데 필요한 경험치 */
    public long need(int level) {
        double base = plugin.getConfig().getDouble("pioneer.base", 100);
        double exp = plugin.getConfig().getDouble("pioneer.exponent", 2);
        return Math.max(1, Math.round(base * Math.pow(Math.max(1, level), exp)));
    }

    private int cfg(String key, int def) {
        return plugin.getConfig().getInt("pioneer.exp." + key, def);
    }

    // ------------------------------------------------------------------ 경험치

    public void addExp(Player p, long amount, String why) {
        if (amount <= 0) return;
        TechRegistry.Data d = reg().data(p);
        if (d.level >= maxLevel()) {
            sendHud(p);
            return;
        }
        d.exp += amount;
        int gained = 0;
        while (d.level < maxLevel() && d.exp >= need(d.level)) {
            d.exp -= need(d.level);
            d.level++;
            gained++;
            d.points += reg().pointsPerLevel;
            if (d.level % 5 == 0) {
                plugin.palStorage().addSlot(p.getUniqueId());
                plugin.msg(p, "&b[개척] &f" + d.level + "레벨 보너스! &a펠 보관함 +1칸");
            }
        }
        if (d.level >= maxLevel()) d.exp = 0;
        reg().save(p.getUniqueId());
        p.sendActionBar(Text.c("&b개척 경험치 +" + amount + (why == null ? "" : " &7(" + why + ")")));
        if (gained > 0) {
            int pts = gained * reg().pointsPerLevel;
            p.showTitle(net.kyori.adventure.title.Title.title(
                    Text.c("&b&l개척 레벨 UP! &f" + d.level),
                    Text.c("&e연구 포인트 " + pts + "포인트 획득!"),
                    net.kyori.adventure.title.Title.Times.times(java.time.Duration.ofMillis(200), java.time.Duration.ofMillis(2200), java.time.Duration.ofMillis(500))));
            p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.7f, 1.0f);
            plugin.msg(p, "&b[개척] &f레벨 " + d.level + " 달성! &e연구 포인트 +" + pts + " &7(지금 " + d.points + ") &8- /연구소");
        }
        sendHud(p);
    }

    /** 하루 상한이 있는 경험치 */
    private void addCapped(Player p, String key, int cap, long amount, String why) {
        TechRegistry.Data d = reg().data(p);
        String today = LocalDate.now(ZoneId.of("Asia/Seoul")).toString();
        if (!today.equals(d.day)) {
            d.day = today;
            d.daily.clear();
        }
        int got = d.daily.getOrDefault(key, 0);
        long give = Math.min(amount, Math.max(0, cap - got));
        if (give <= 0) return;
        d.daily.put(key, (int) (got + give));
        addExp(p, give, why);
    }

    public int captureLimit() {
        return Math.max(1, cfg("capture-limit", 10));
    }

    /**
     * 포획 경험치: 희귀도별 (기본 20 · 40 · 80 · 160 · 300 · 600), 펠 레벨 1당 +3%, 처음 잡는 종류 ×3
     * 같은 종류는 capture-limit (기본 10) 마리까지만 경험치를 줘요.
     */
    public void onCapture(Player p, PalType t, int palLevel) {
        int[] by = {0, cfg("capture.1", 20), cfg("capture.2", 40), cfg("capture.3", 80), cfg("capture.4", 160), cfg("capture.5", 300), cfg("capture.6", 600)};
        int r = Math.max(1, Math.min(6, t.rarity));
        TechRegistry.Data d = reg().data(p);
        boolean first = d.caught.add(t.id);
        int n = d.catches.merge(t.id, 1, Integer::sum);
        plugin.daily().progress(p, "capture", 1);
        if (first) dexCheck(p, d);
        int limit = captureLimit();
        if (n > limit) {
            reg().save(p.getUniqueId());
            p.sendActionBar(Text.c("&7" + Text.plainName(t.name) + " 은(는) 경험치를 다 받았어요. &8(" + limit + "/" + limit + ")"));
            return;
        }
        double exp = by[r] * (1 + Math.max(0, palLevel - 1) * plugin.getConfig().getDouble("pioneer.exp.capture-level-bonus", 3) / 100.0);
        if (first) exp *= Math.max(1, cfg("first-capture-multiplier", 3));
        addExp(p, Math.round(exp), (first ? "처음 잡은 펠!" : "포획") + " " + n + "/" + limit);
    }

    // ------------------------------------------------------------------ 도감 보상

    /** 도감 보상 (종류 수 → 골드 · 경험치): pioneer.dex-rewards.<수>: "골드,경험치" */
    public java.util.TreeMap<Integer, long[]> dexRewards() {
        java.util.TreeMap<Integer, long[]> out = new java.util.TreeMap<>();
        var sec = plugin.getConfig().getConfigurationSection("pioneer.dex-rewards");
        if (sec != null) {
            for (String k : sec.getKeys(false)) {
                try {
                    String[] a = sec.getString(k, "0,0").split(",");
                    out.put(Integer.parseInt(k.trim()), new long[]{Long.parseLong(a[0].trim()), a.length > 1 ? Long.parseLong(a[1].trim()) : 0});
                } catch (RuntimeException ignored) {
                }
            }
        }
        if (out.isEmpty()) {
            out.put(5, new long[]{500, 150});
            out.put(10, new long[]{1500, 400});
            out.put(15, new long[]{3000, 800});
            out.put(20, new long[]{5000, 1500});
            out.put(25, new long[]{10000, 3000});
        }
        return out;
    }

    private void dexCheck(Player p, TechRegistry.Data d) {
        int have = d.caught.size();
        for (var en : dexRewards().entrySet()) {
            if (have < en.getKey() || d.dexClaimed.contains(en.getKey())) continue;
            d.dexClaimed.add(en.getKey());
            long gold = en.getValue()[0], exp = en.getValue()[1];
            if (gold > 0) plugin.economy().deposit(p, gold);
            p.showTitle(net.kyori.adventure.title.Title.title(Text.c("&d&l펠 도감 " + en.getKey() + "종 달성!"),
                    Text.c((gold > 0 ? "&6" + Text.money(gold) + "G " : "") + (exp > 0 ? "&b개척 경험치 " + exp : ""))));
            for (Player o : Bukkit.getOnlinePlayers()) plugin.msg(o, "&d[도감] &f" + p.getName() + "&7 님이 펠 &f" + en.getKey() + "종&7을 모았어요!");
            if (exp > 0) addExp(p, exp, "도감 " + en.getKey() + "종");
        }
        reg().save(p.getUniqueId());
    }

    /** 작업장 보관함에서 받기 */
    public void onCollect(Player p, int amount, boolean craft) {
        if (amount <= 0) return;
        plugin.daily().progress(p, craft ? "craft" : "collect", amount);
        if (craft) addCapped(p, "craft", cfg("craft-daily-cap", 200), (long) amount * cfg("craft-each", 2), "제작대");
        else addCapped(p, "station", cfg("station-daily-cap", 300), (long) amount * cfg("station-each", 1), "작업장");
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onKill(EntityDeathEvent e) {
        LivingEntity dead = e.getEntity();
        Player killer = dead.getKiller();
        if (killer == null || dead instanceof Player) return;
        if (!plugin.getConfig().getStringList("pioneer.kill-worlds").contains(dead.getWorld().getName())) return;
        if (plugin.capture().wildType(dead) != null) return; // 펠은 잡는 거예요
        int lv = 1;
        String name = dead.customName() == null ? "" : Text.plainName(net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer.legacyAmpersand().serialize(dead.customName()));
        Matcher m = LV.matcher(name);
        if (m.find()) {
            try {
                lv = Integer.parseInt(m.group(1));
            } catch (NumberFormatException ignored) {
            }
        }
        addExp(killer, (long) lv * cfg("kill-per-level", 2), "처치");
        // 어빌리티 스톤: (기본 + 몬스터 레벨 × N)% , 최대 M%
        double ch = Math.min(plugin.getConfig().getDouble("ability-stone.drop-max", 3),
                plugin.getConfig().getDouble("ability-stone.drop-base", 1) + lv * plugin.getConfig().getDouble("ability-stone.drop-per-level", 0.02));
        if (ch > 0 && java.util.concurrent.ThreadLocalRandom.current().nextDouble() * 100 < ch) {
            org.bukkit.inventory.ItemStack st = com.ch.play.raid.AbilityStones.item(1);
            if (st != null) {
                e.getDrops().add(st);
                killer.sendActionBar(Text.c("&d어빌리티 스톤이 떨어졌어요!"));
            }
        }
        plugin.daily().progress(killer, "kill", 1);
    }

    // ------------------------------------------------------------------ HUD (모드)

    /** plv|레벨|경험치|필요|연구포인트 */
    public void sendHud(Player p) {
        if (!Net.modded(p)) return;
        TechRegistry.Data d = reg().data(p);
        boolean max = d.level >= maxLevel();
        Net.send(p, "plv|" + d.level + "|" + (max ? 0 : d.exp) + "|" + (max ? 0 : need(d.level)) + "|" + d.points);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline()) sendHud(p);
        }, 60L);
    }
}
