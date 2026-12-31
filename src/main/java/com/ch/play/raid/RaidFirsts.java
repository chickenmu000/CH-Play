package com.ch.play.raid;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * 보스별 서버 1 · 2 · 3등 클리어 기록 (raid_firsts.yml)
 *  - 이미 순위에 든 사람이 한 명이라도 있는 파티는 다음 순위에 못 들어요 (같은 파티가 1 · 2 · 3등 다 먹기 막기)
 */
public final class RaidFirsts {

    public record Entry(int rank, List<UUID> ids, List<String> names, long seconds, String date) {}

    public static final int MAX = 3;

    private final File file;
    private final Logger log;
    private final Map<String, List<Entry>> map = new LinkedHashMap<>();

    public RaidFirsts(File file, Logger log) {
        this.file = file;
        this.log = log;
        load();
    }

    /** 순수 판정: 이번 파티가 몇 등이 되는지 (못 들면 0) */
    public static int nextRank(List<Entry> list, Collection<UUID> party) {
        if (list.size() >= MAX || party.isEmpty()) return 0;
        Set<UUID> used = new HashSet<>();
        for (Entry e : list) used.addAll(e.ids());
        for (UUID u : party) if (used.contains(u)) return 0;
        return list.size() + 1;
    }

    public List<Entry> of(String boss) {
        return map.getOrDefault(boss, List.of());
    }

    /** 기록하고 등수 돌려주기 (못 들면 0) */
    public int record(String boss, List<UUID> ids, List<String> names, long seconds) {
        List<Entry> list = map.computeIfAbsent(boss, k -> new ArrayList<>());
        int rank = nextRank(list, ids);
        if (rank == 0) return 0;
        list.add(new Entry(rank, List.copyOf(ids), List.copyOf(names), seconds, LocalDate.now(ZoneId.of("Asia/Seoul")).toString()));
        save();
        return rank;
    }

    /** boss 가 null 이면 전부 */
    public void clear(String boss) {
        if (boss == null) map.clear();
        else map.remove(boss);
        save();
    }

    private void load() {
        map.clear();
        if (!file.exists()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        for (String boss : y.getKeys(false)) {
            ConfigurationSection b = y.getConfigurationSection(boss);
            if (b == null) continue;
            List<Entry> list = new ArrayList<>();
            for (int r = 1; r <= MAX; r++) {
                ConfigurationSection e = b.getConfigurationSection(String.valueOf(r));
                if (e == null) break;
                List<UUID> ids = new ArrayList<>();
                for (String s : e.getStringList("ids")) {
                    try {
                        ids.add(UUID.fromString(s));
                    } catch (IllegalArgumentException ignored) {
                    }
                }
                list.add(new Entry(r, ids, e.getStringList("names"), e.getLong("seconds"), e.getString("date", "")));
            }
            if (!list.isEmpty()) map.put(boss, list);
        }
    }

    private void save() {
        YamlConfiguration y = new YamlConfiguration();
        for (Map.Entry<String, List<Entry>> en : map.entrySet()) {
            for (Entry e : en.getValue()) {
                String b = en.getKey() + "." + e.rank() + ".";
                y.set(b + "names", e.names());
                y.set(b + "ids", e.ids().stream().map(UUID::toString).toList());
                y.set(b + "seconds", e.seconds());
                y.set(b + "date", e.date());
            }
        }
        try {
            y.save(file);
        } catch (IOException ex) {
            log.warning("raid_firsts.yml 저장 실패: " + ex.getMessage());
        }
    }
}
