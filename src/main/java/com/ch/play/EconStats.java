package com.ch.play;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 경제 통계: CH-Play 가 준 골드 · 가져간 골드를 어디서(기능별) 얼마나인지 날짜별로 모아요.
 * (다른 플러그인 · /송금 같은 Vault 직접 거래는 안 잡혀요)  /경제통계 [날짜 수]
 */
public final class EconStats implements TabExecutor {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    /** 날짜 → "+기능" / "-기능" → 금액 */
    private static final Map<String, Map<String, Double>> DATA = new TreeMap<>();
    private static File file;
    private static boolean dirty;

    private static final Map<String, String> NAMES = Map.ofEntries(
            Map.entry("ShopService", "판매소"), Map.entry("RaidService", "레이드"), Map.entry("DailyService", "일일 의뢰"),
            Map.entry("FishService", "낚시"), Map.entry("ExpeditionService", "원정"), Map.entry("GuideService", "가이드"),
            Map.entry("AchievementService", "업적"), Map.entry("PioneerService", "도감"), Map.entry("MiniGames", "미니게임"),
            Map.entry("FishContest", "낚시 대회"), Map.entry("Lottery", "추첨"), Map.entry("HiddenHeads", "이스터에그"),
            Map.entry("FishMedals", "낚시 메달"), Map.entry("CosBoxService", "치장"), Map.entry("VillageUpgrades", "마을 업그레이드"),
            Map.entry("MailService", "우편"), Map.entry("BuskingService", "버스킹"), Map.entry("TradeService", "거래"),
            Map.entry("MerchantService", "떠돌이 상인"), Map.entry("AuctionService", "경매장"), Map.entry("PopularityService", "인기도"),
            Map.entry("ToolSkinService", "도구 스킨"), Map.entry("FurnitureShop", "가구 상점"), Map.entry("VillageService", "마을"));

    EconStats() {
    }

    public static void init(File dataFolder) {
        file = new File(dataFolder, "econ_stats.yml");
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        DATA.clear();
        for (String d : y.getKeys(false)) {
            ConfigurationSection s = y.getConfigurationSection(d);
            if (s == null) continue;
            Map<String, Double> m = new HashMap<>();
            for (String k : s.getKeys(false)) m.put(k, s.getDouble(k));
            DATA.put(d, m);
        }
    }

    public static synchronized void save() {
        if (file == null || !dirty) return;
        YamlConfiguration y = new YamlConfiguration();
        // 최근 30일만
        List<String> days = new ArrayList<>(DATA.keySet());
        while (days.size() > 30) DATA.remove(days.remove(0));
        for (Map.Entry<String, Map<String, Double>> e : DATA.entrySet())
            for (Map.Entry<String, Double> v : e.getValue().entrySet()) y.set(e.getKey() + "." + v.getKey(), Math.round(v.getValue()));
        try {
            y.save(file);
            dirty = false;
        } catch (IOException ignored) {
        }
    }

    /** 누가 불렀는지 보고 기능 이름으로 */
    private static String source() {
        return StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE).walk(st -> st
                .map(f -> f.getDeclaringClass())
                .filter(c -> c != EconStats.class && c != Economy.class && !c.getName().startsWith("com.ch.play.Economy"))
                .filter(c -> c.getName().startsWith("com.ch."))
                .map(c -> {
                    String n = c.getSimpleName();
                    if (n.isEmpty() && c.getEnclosingClass() != null) n = c.getEnclosingClass().getSimpleName();
                    if (c.getEnclosingClass() != null && !NAMES.containsKey(n)) n = c.getEnclosingClass().getSimpleName();
                    return NAMES.getOrDefault(n, n);
                })
                .findFirst().orElse("기타"));
    }

    static synchronized void record(boolean in, double amount) {
        try {
            String day = LocalDate.now(KST).toString();
            String k = (in ? "+" : "-") + source();
            DATA.computeIfAbsent(day, x -> new HashMap<>()).merge(k, amount, Double::sum);
            dirty = true;
        } catch (Throwable ignored) {
        }
    }

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (!s.hasPermission("chplay.admin")) {
            s.sendMessage(Text.c("&c권한이 없어요."));
            return true;
        }
        int days = 1;
        try {
            if (a.length > 0) days = Math.max(1, Math.min(30, Integer.parseInt(a[0])));
        } catch (NumberFormatException ignored) {
        }
        Map<String, Double> sum = new HashMap<>();
        LocalDate today = LocalDate.now(KST);
        for (int i = 0; i < days; i++) {
            Map<String, Double> m = DATA.get(today.minusDays(i).toString());
            if (m != null) m.forEach((k, v) -> sum.merge(k, v, Double::sum));
        }
        double in = 0, out = 0;
        List<Map.Entry<String, Double>> ins = new ArrayList<>(), outs = new ArrayList<>();
        for (Map.Entry<String, Double> e : sum.entrySet()) {
            if (e.getKey().startsWith("+")) {
                ins.add(e);
                in += e.getValue();
            } else {
                outs.add(e);
                out += e.getValue();
            }
        }
        ins.sort((x, y) -> Double.compare(y.getValue(), x.getValue()));
        outs.sort((x, y) -> Double.compare(y.getValue(), x.getValue()));
        s.sendMessage(Text.c("&6[경제통계] &f" + (days == 1 ? "오늘" : "최근 " + days + "일") + " &7(CH-Play 기준)"));
        s.sendMessage(Text.c("&a풀린 골드 &f" + Text.money(Math.round(in)) + "G &7· &c걷힌 골드 &f" + Text.money(Math.round(out)) + "G"));
        for (Map.Entry<String, Double> e : ins)
            s.sendMessage(Text.c(String.format("&a  + %s &f%sG &7(%.0f%%)", e.getKey().substring(1), Text.money(Math.round(e.getValue())), in == 0 ? 0 : e.getValue() * 100 / in)));
        for (Map.Entry<String, Double> e : outs)
            s.sendMessage(Text.c(String.format("&c  - %s &f%sG", e.getKey().substring(1), Text.money(Math.round(e.getValue())))));
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        return a.length == 1 ? List.of("1", "3", "7") : List.of();
    }
}
