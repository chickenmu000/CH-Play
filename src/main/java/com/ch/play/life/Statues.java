package com.ch.play.life;

import com.ch.play.CHPlay;
import com.ch.play.Text;
import com.ch.play.land.Plot;
import com.destroystokyo.paper.profile.PlayerProfile;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 랭킹 동상: 1위의 스킨을 입은 NPC + 머리 위 1 ~ 5위
 *  - 좋아요: 마을 누적 좋아요 · 1위 마을 이장 스킨
 *  - 인기도: 플레이어 인기도 · 1위 스킨
 *  - 전투력: 플레이어 전투력 (레이드 기준, 접속했을 때 기록) · 1위 스킨
 *  /동상 설치 <좋아요|전투력> · 삭제 <종류> · 갱신
 */
public final class Statues implements TabExecutor, Listener {

    public enum Kind {
        LIKES("좋아요", "&d♥ 마을 좋아요 랭킹"), POWER("전투력", "&6⚔ 전투력 랭킹"), POPULAR("인기도", "&e★ 인기도 랭킹");

        final String korean, title;

        Kind(String k, String t) {
            this.korean = k;
            this.title = t;
        }

        static Kind of(String s) {
            for (Kind k : values()) if (k.korean.equals(s) || k.name().equalsIgnoreCase(s)) return k;
            return null;
        }
    }

    /** 순위 한 줄 */
    record Row(UUID skin, String skinName, String label, long value) {}

    private static final String TAG = "ch_statue";

    private final CHPlay plugin;
    private final File file, powerFile;
    private final EnumMap<Kind, Location> spots = new EnumMap<>(Kind.class);
    private final EnumMap<Kind, Mannequin> npcs = new EnumMap<>(Kind.class);
    private final EnumMap<Kind, TextDisplay> boards = new EnumMap<>(Kind.class);
    private final EnumMap<Kind, UUID> skinOf = new EnumMap<>(Kind.class);
    /** 전투력 기록: 사람 → (이름, 전투력) */
    private final Map<UUID, Object[]> power = new HashMap<>();
    private BukkitTask task;
    private int ticks;

    public Statues(CHPlay plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "statues.yml");
        this.powerFile = new File(plugin.getDataFolder(), "power_rank.yml");
    }

    // ------------------------------------------------------------------ 저장

    public void load() {
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        for (Kind k : Kind.values()) {
            Location l = y.getLocation(k.name());
            if (l != null) spots.put(k, l);
        }
        YamlConfiguration p = YamlConfiguration.loadConfiguration(powerFile);
        power.clear();
        for (String k : p.getKeys(false)) {
            try {
                power.put(UUID.fromString(k), new Object[]{p.getString(k + ".name", "?"), p.getLong(k + ".power")});
            } catch (IllegalArgumentException ignored) {
            }
        }
    }

    private void saveSpots() {
        YamlConfiguration y = new YamlConfiguration();
        for (Map.Entry<Kind, Location> e : spots.entrySet()) y.set(e.getKey().name(), e.getValue());
        try {
            y.save(file);
        } catch (IOException ex) {
            plugin.getLogger().warning("statues.yml 저장 실패: " + ex.getMessage());
        }
    }

    private void savePower() {
        YamlConfiguration y = new YamlConfiguration();
        for (Map.Entry<UUID, Object[]> e : power.entrySet()) {
            y.set(e.getKey() + ".name", e.getValue()[0]);
            y.set(e.getKey() + ".power", e.getValue()[1]);
        }
        try {
            y.save(powerFile);
        } catch (IOException ex) {
            plugin.getLogger().warning("power_rank.yml 저장 실패: " + ex.getMessage());
        }
    }

    public void start() {
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 100L, 20L * 60);
    }

    public void shutdown() {
        if (task != null) task.cancel();
        recordAll();
        savePower();
        for (Kind k : Kind.values()) despawn(k);
    }

    // ------------------------------------------------------------------ 전투력 기록

    private void record(Player p) {
        if (p.isOp()) {
            power.remove(p.getUniqueId()); // 운영진은 순위에서 빼요
            return;
        }
        try {
            com.ch.rpgcore.CHRPGCore core = com.ch.rpgcore.CHRPGCore.get();
            if (core == null || core.stats() == null) return;
            long v = core.stats().power(p);
            if (v > 0) power.put(p.getUniqueId(), new Object[]{p.getName(), v});
        } catch (Throwable ignored) {
        }
    }

    private void recordAll() {
        for (Player p : Bukkit.getOnlinePlayers()) record(p);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        record(e.getPlayer());
    }

    // ------------------------------------------------------------------ 순위

    List<Row> rows(Kind k) {
        List<Row> out = new ArrayList<>();
        if (k == Kind.LIKES) {
            if (plugin.villages() == null) return out;
            List<Plot> vs = new ArrayList<>(plugin.villages().all());
            vs.removeIf(v -> v.likes <= 0);
            vs.sort((a, b) -> Integer.compare(b.likes, a.likes));
            for (Plot v : vs) out.add(new Row(v.owner, v.ownerName, v.name, v.likes));
        } else if (k == Kind.POPULAR) {
            if (plugin.popularity() == null) return out;
            for (Object[] o : plugin.popularity().top(5)) out.add(new Row((UUID) o[0], (String) o[1], nick((UUID) o[0], (String) o[1]), (Integer) o[2]));
        } else {
            List<Map.Entry<UUID, Object[]>> l = new ArrayList<>(power.entrySet());
            l.sort((a, b) -> Long.compare((Long) b.getValue()[1], (Long) a.getValue()[1]));
            for (Map.Entry<UUID, Object[]> e : l) out.add(new Row(e.getKey(), (String) e.getValue()[0], (String) e.getValue()[0], (Long) e.getValue()[1]));
        }
        return out.size() > 5 ? new ArrayList<>(out.subList(0, 5)) : out;
    }

    /** 별명이 있으면 별명, 없으면 마크 닉네임 */
    private String nick(UUID id, String fallback) {
        try {
            com.ch.rpgcore.CHRPGCore core = com.ch.rpgcore.CHRPGCore.get();
            if (core != null && core.social() != null) {
                String n = core.social().nick(id);
                if (n != null && !n.isBlank()) return n;
            }
        } catch (Throwable ignored) {
        }
        return fallback;
    }

    /** 머리 위 글씨 */
    String board(Kind k, List<Row> rows) {
        StringBuilder b = new StringBuilder(k.title);
        String[] col = {"&6", "&f", "&c", "&7", "&7"};
        for (int i = 0; i < 5; i++) {
            b.append("\n");
            if (i < rows.size()) {
                Row r = rows.get(i);
                String v = k == Kind.LIKES ? r.value() + "개" : k == Kind.POPULAR ? "♥ " + r.value() : String.format("%,d", r.value());
                b.append(col[i]).append(i + 1).append("위 &7: &f").append(r.label()).append(" &7: &e").append(v);
            } else b.append(col[i]).append(i + 1).append("위 &7: &8-");
        }
        return b.toString();
    }

    // ------------------------------------------------------------------ 동상

    private void tick() {
        ticks++;
        recordAll();
        if (ticks % 5 == 0) savePower();
        for (Kind k : Kind.values()) refresh(k);
    }

    private void refresh(Kind k) {
        Location l = spots.get(k);
        if (l == null || l.getWorld() == null || !l.isChunkLoaded()) return;
        Mannequin m = npcs.get(k);
        TextDisplay t = boards.get(k);
        if (m == null || !m.isValid() || t == null || !t.isValid()) {
            spawn(k);
            m = npcs.get(k);
            t = boards.get(k);
            if (m == null || t == null) return;
        }
        var mh = m.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH);
        if (mh != null && m.getHealth() < mh.getValue()) m.setHealth(mh.getValue());
        List<Row> rows = rows(k);
        t.text(Text.c(board(k, rows)));
        UUID top = rows.isEmpty() ? null : rows.get(0).skin();
        if (top != null && !top.equals(skinOf.get(k))) {
            skinOf.put(k, top);
            applySkin(m, top, rows.get(0).skinName());
        }
    }

    private void applySkin(Mannequin m, UUID id, String name) {
        PlayerProfile prof = Bukkit.createProfile(id, name == null || name.isBlank() ? null : name);
        // 스킨 정보는 모장 서버에서 받아와야 해서 따로 (서버가 멈추지 않게)
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                prof.complete(true);
            } catch (Throwable ignored) {
            }
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (!m.isValid()) return;
                try {
                    m.setProfile(io.papermc.paper.datacomponent.item.ResolvableProfile.resolvableProfile(prof));
                } catch (Throwable t) {
                    plugin.getLogger().warning("[동상] 스킨 적용 실패: " + t);
                }
            });
        });
    }

    private void spawn(Kind k) {
        despawn(k);
        Location l = spots.get(k);
        if (l == null || l.getWorld() == null) return;
        // 남아 있던 동상 지우기 (서버가 갑자기 꺼졌을 때 등)
        for (Entity e : l.getWorld().getNearbyEntities(l, 2, 4, 2))
            if (e.getScoreboardTags().contains(TAG + "_" + k.name())) e.remove();
        Mannequin m = l.getWorld().spawn(l, Mannequin.class, x -> {
            x.setPersistent(false);
            x.setInvulnerable(true);
            x.setGravity(false);
            x.setSilent(true);
            x.setImmovable(true);
            x.setAI(false);
            x.setCollidable(false);
            x.setCustomNameVisible(false);
            x.setDescription(null);
            x.addScoreboardTag(TAG);
            x.addScoreboardTag(TAG + "_" + k.name());
        });
        Location top = l.clone().add(0, 2.35, 0);
        TextDisplay t = l.getWorld().spawn(top, TextDisplay.class, x -> {
            x.setPersistent(false);
            x.setBillboard(Display.Billboard.CENTER);
            x.setAlignment(TextDisplay.TextAlignment.CENTER);
            x.setShadowed(true);
            x.setBackgroundColor(org.bukkit.Color.fromARGB(110, 0, 0, 0));
            x.setLineWidth(300);
            x.text(Text.c(k.title));
            x.addScoreboardTag(TAG);
            x.addScoreboardTag(TAG + "_" + k.name());
        });
        npcs.put(k, m);
        boards.put(k, t);
        skinOf.remove(k);
    }

    private void despawn(Kind k) {
        Mannequin m = npcs.remove(k);
        if (m != null) m.remove();
        TextDisplay t = boards.remove(k);
        if (t != null) t.remove();
    }

    /** 동상은 절대 안 다쳐요 (스킬 · 몹 · 폭발 · 불 등 모두) */
    @EventHandler(priority = org.bukkit.event.EventPriority.LOWEST)
    public void onHurt(org.bukkit.event.entity.EntityDamageEvent e) {
        if (!e.getEntity().getScoreboardTags().contains(TAG)) return;
        e.setCancelled(true);
        if (e.getEntity() instanceof org.bukkit.entity.LivingEntity le) {
            le.setFireTicks(0);
            var mh = le.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH);
            if (mh != null) le.setHealth(mh.getValue());
        }
    }

    /** 혹시 쓰러지면 바로 다시 세워요 */
    @EventHandler
    public void onDeath(org.bukkit.event.entity.EntityDeathEvent e) {
        if (!e.getEntity().getScoreboardTags().contains(TAG)) return;
        e.getDrops().clear();
        e.setDroppedExp(0);
        for (Kind k : Kind.values())
            if (e.getEntity().getScoreboardTags().contains(TAG + "_" + k.name()))
                Bukkit.getScheduler().runTaskLater(plugin, () -> {
                    skinOf.remove(k);
                    refresh(k);
                }, 20L);
    }

    @EventHandler(ignoreCancelled = true)
    public void onTarget(org.bukkit.event.entity.EntityTargetEvent e) {
        if (e.getTarget() != null && e.getTarget().getScoreboardTags().contains(TAG)) e.setCancelled(true);
    }

    @EventHandler
    public void onChunk(ChunkLoadEvent e) {
        for (Kind k : Kind.values()) {
            Location l = spots.get(k);
            if (l == null || l.getWorld() != e.getWorld()) continue;
            if ((l.getBlockX() >> 4) == e.getChunk().getX() && (l.getBlockZ() >> 4) == e.getChunk().getZ())
                Bukkit.getScheduler().runTaskLater(plugin, () -> refresh(k), 5L);
        }
    }

    // ------------------------------------------------------------------ 명령어

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (!s.hasPermission("chplay.admin")) {
            plugin.msg(s, "&c권한이 없어요.");
            return true;
        }
        String sub = a.length > 0 ? a[0] : "";
        Kind k = a.length > 1 ? Kind.of(a[1]) : null;
        switch (sub) {
            case "설치" -> {
                if (!(s instanceof Player p) || k == null) {
                    plugin.msg(s, "&7/동상 설치 <좋아요|전투력|인기도> &8- 서 있는 자리 · 보는 방향으로");
                    return true;
                }
                Location l = p.getLocation().getBlock().getLocation().add(0.5, 0, 0.5);
                l.setYaw(Math.round(p.getLocation().getYaw() / 45f) * 45f);
                l.setPitch(0);
                spots.put(k, l);
                saveSpots();
                recordAll();
                spawn(k);
                refresh(k);
                plugin.msg(s, "&a" + k.korean + " 동상을 세웠어요.");
            }
            case "삭제" -> {
                if (k == null) {
                    plugin.msg(s, "&7/동상 삭제 <좋아요|전투력|인기도>");
                    return true;
                }
                despawn(k);
                spots.remove(k);
                saveSpots();
                plugin.msg(s, "&c" + k.korean + " 동상을 지웠어요.");
            }
            case "갱신" -> {
                recordAll();
                savePower();
                for (Kind x : Kind.values()) {
                    skinOf.remove(x);
                    refresh(x);
                }
                plugin.msg(s, "&a동상을 새로 고쳤어요.");
            }
            default -> {
                plugin.msg(s, "&e[동상] &7/동상 설치 <좋아요|전투력|인기도> · 삭제 <종류> · 갱신");
                plugin.msg(s, "&81분마다 자동으로 새로 고쳐요. 전투력은 접속한 사람만 기록돼요 (운영진 제외).");
            }
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        if (!s.hasPermission("chplay.admin")) return List.of();
        if (a.length == 1) return List.of("설치", "삭제", "갱신").stream().filter(x -> x.startsWith(a[0])).toList();
        if (a.length == 2 && !a[0].equals("갱신")) return List.of("좋아요", "전투력", "인기도").stream().filter(x -> x.startsWith(a[1])).toList();
        return List.of();
    }
}
