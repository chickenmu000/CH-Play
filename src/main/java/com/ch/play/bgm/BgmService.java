package com.ch.play.bgm;

import com.ch.play.CHPlay;
import org.bukkit.Bukkit;
import org.bukkit.SoundCategory;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.io.File;
import java.io.IOException;
import java.util.*;

/**
 * 월드별 배경음악 (리소스팩 chplay:bgm.<곡>).
 *  - raid → 레이드 · town → 마을 · adventure · 네더 · 엔드 → 야생 · tuto → 튜토리얼 · 나머지 → 스폰 (config bgm.worlds / bgm.default)
 *  - 곡 길이마다 다시 틀어 반복해요. 마크 기본 배경음악은 멈춰요.
 *  - 소리 크기: 설정 → 음악 및 소리 → "BGM 크기"
 *  - /브금 : 켜기 · 끄기
 */
public final class BgmService implements Listener, CommandExecutor {
    private static final class Now {
        String track;
        long next;
    }

    private final CHPlay plugin;
    private final Map<UUID, Now> playing = new HashMap<>();
    private final Set<UUID> off = new HashSet<>();
    private final File file;

    public BgmService(CHPlay plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "bgm-off.yml");
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        for (String s : y.getStringList("off")) {
            try {
                off.add(UUID.fromString(s));
            } catch (IllegalArgumentException ignored) {
            }
        }
        Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, 20L);
        for (Player p : Bukkit.getOnlinePlayers()) Bukkit.getScheduler().runTaskLater(plugin, () -> update(p), 40L);
    }

    private boolean enabled() {
        return plugin.getConfig().getBoolean("bgm.enabled", true);
    }

    /** 이 월드의 곡 (없으면 null) */
    private String trackFor(String world) {
        ConfigurationSection w = plugin.getConfig().getConfigurationSection("bgm.worlds");
        if (w != null && w.contains(world)) return w.getString(world);
        return switch (world) {
            case "raid" -> "raid";
            case "town" -> "town";
            case "adventure", "world_nether", "world_the_end" -> "wild";
            case "tuto" -> "tuto";
            default -> plugin.getConfig().getString("bgm.default", "spawn");
        };
    }

    /** 곡 길이 (초) */
    private double lengthOf(String track) {
        double def = switch (track) {
            case "town" -> 83.48;
            case "raid" -> 65.45;
            case "spawn" -> 91.43;
            case "wild" -> 71.11;
            case "tuto" -> 68.57;
            default -> 90;
        };
        return plugin.getConfig().getDouble("bgm.lengths." + track, def);
    }

    private static String key(String track) {
        return "chplay:bgm." + track;
    }

    private void stopTrack(Player p, String track) {
        if (track != null) p.stopSound(key(track), SoundCategory.RECORDS);
    }

    private void play(Player p, String track) {
        p.stopSound(SoundCategory.MUSIC); // 마크 기본 배경음악 끄기
        p.playSound(p, key(track), SoundCategory.RECORDS, (float) plugin.getConfig().getDouble("bgm.volume", 1.0), 1f);
    }

    /** 월드에 맞게 곡 바꾸기 */
    public void update(Player p) {
        if (!p.isOnline()) return;
        Now n = playing.get(p.getUniqueId());
        String want = enabled() && !off.contains(p.getUniqueId()) ? trackFor(p.getWorld().getName()) : null;
        if (want != null && want.isBlank()) want = null;
        if (n != null && Objects.equals(n.track, want)) return;
        if (n != null) stopTrack(p, n.track);
        if (want == null) {
            playing.remove(p.getUniqueId());
            return;
        }
        Now m = new Now();
        m.track = want;
        m.next = System.currentTimeMillis() + (long) (lengthOf(want) * 1000);
        playing.put(p.getUniqueId(), m);
        play(p, want);
    }

    private void tick() {
        long now = System.currentTimeMillis();
        for (Player p : Bukkit.getOnlinePlayers()) {
            Now n = playing.get(p.getUniqueId());
            if (n == null) continue;
            p.stopSound(SoundCategory.MUSIC); // 기본 배경음악이 끼어들면 바로 멈춰요
            if (now >= n.next) {
                n.next = now + (long) (lengthOf(n.track) * 1000);
                stopTrack(p, n.track);
                play(p, n.track);
            }
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        playing.remove(p.getUniqueId());
        // 리소스팩을 받을 시간을 조금 줘요
        Bukkit.getScheduler().runTaskLater(plugin, () -> update(p), plugin.getConfig().getLong("bgm.join-delay-ticks", 100));
    }

    @EventHandler
    public void onWorld(PlayerChangedWorldEvent e) {
        Bukkit.getScheduler().runTaskLater(plugin, () -> update(e.getPlayer()), 10L);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        playing.remove(e.getPlayer().getUniqueId());
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!(sender instanceof Player p)) return true;
        boolean turnOff = args.length > 0 ? args[0].equals("끄기") || args[0].equalsIgnoreCase("off") : !off.contains(p.getUniqueId());
        if (turnOff) {
            off.add(p.getUniqueId());
            plugin.msg(p, "&7배경음악을 껐어요. &8(/브금 켜기)");
        } else {
            off.remove(p.getUniqueId());
            plugin.msg(p, "&a배경음악을 켰어요. &7소리 크기는 설정 → 음악 및 소리 → 'BGM 크기'");
        }
        Now n = playing.remove(p.getUniqueId());
        if (n != null) stopTrack(p, n.track);
        update(p);
        YamlConfiguration y = new YamlConfiguration();
        List<String> l = new ArrayList<>();
        for (UUID u : off) l.add(u.toString());
        y.set("off", l);
        try {
            y.save(file);
        } catch (IOException ignored) {
        }
        return true;
    }
}
