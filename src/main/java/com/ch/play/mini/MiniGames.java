package com.ch.play.mini;

import com.ch.play.CHPlay;
import com.ch.play.Ko;
import com.ch.play.Text;
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.entity.Snowball;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerToggleFlightEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.io.File;
import java.io.IOException;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 미니게임: 눈싸움(팀전 5분) · 블럭 숨바꼭질(숨기 30초 + 찾기 4분, 들키면 술래).
 * /미니게임 에서 대기열에 들어가고, 정해진 인원이 모이면 30초 뒤 시작해요.
 * 들어갈 때 가방 · 위치 · 게임모드를 파일에 저장했다가 끝나면(튕겨도 다음 접속 때) 그대로 돌려줘요.
 */
public final class MiniGames implements TabExecutor, Listener {

    /** 숨바꼭질: 숨는 시간 (초) */
    static final int HIDE_SEC = 30;

    enum Kind {
        SNOW("눈싸움", Material.SNOWBALL, 300), TAG("숨바꼭질", Material.BRICKS, HIDE_SEC + 240);

        final String korean;
        final Material icon;
        final int seconds;

        Kind(String k, Material icon, int seconds) {
            this.korean = k;
            this.icon = icon;
            this.seconds = seconds;
        }

        static Kind of(String s) {
            for (Kind k : values()) if (k.korean.equals(s) || k.name().equalsIgnoreCase(s)) return k;
            if (s != null && (s.equals("블럭숨바꼭질") || s.equals("술래잡기"))) return TAG;
            return null;
        }
    }

    /** 경기장 설정 */
    static final class Arena {
        Location a, b; // 빨강 / 파랑 (눈싸움) · 숨는 사람 / 술래 (숨바꼭질)
        Location min, max;

        boolean ready() {
            return a != null && b != null && min != null && max != null && a.getWorld() != null && b.getWorld() != null;
        }

        boolean inside(Location l) {
            if (min == null || max == null || l.getWorld() == null || !l.getWorld().equals(min.getWorld())) return false;
            return l.getX() >= Math.min(min.getX(), max.getX()) && l.getX() <= Math.max(min.getX(), max.getX()) + 1
                    && l.getY() >= Math.min(min.getY(), max.getY()) - 1 && l.getY() <= Math.max(min.getY(), max.getY()) + 2
                    && l.getZ() >= Math.min(min.getZ(), max.getZ()) && l.getZ() <= Math.max(min.getZ(), max.getZ()) + 1;
        }
    }

    /** 한 사람 */
    static final class Pl {
        final UUID id;
        final String name;
        int team; // 눈싸움: 1 빨강 · 2 파랑 / 숨바꼭질: 1 숨는 사람 · 2 술래
        int hits, hitTaken, catches;
        long outUntil;
        long caughtAt; // 잡힌 시각 (0 = 안 잡힘)
        boolean firstTagger;
        // 숨바꼭질: 변신
        org.bukkit.block.data.BlockData disguise;
        org.bukkit.entity.BlockDisplay display;
        Location solidAt;
        org.bukkit.block.data.BlockData origData;
        long stillSince;
        String lastBlock = "";
        int changes = 3, taunts;
        long tauntCd, penaltyCd;

        Pl(Player p) {
            this.id = p.getUniqueId();
            this.name = p.getName();
        }
    }

    /** 진행 중인 판 */
    final class Game {
        final Kind kind;
        final Arena arena;
        final Map<UUID, Pl> players = new LinkedHashMap<>();
        long startAt, endAt, seekAt;
        int red, blue;
        final List<org.bukkit.block.data.BlockData> pool = new ArrayList<>();
        BukkitTask fast;
        long nextChime;
        BossBar bar;
        BukkitTask task;
        boolean over;

        Room room;
        String mapKey = "";

        Game(Kind k, Arena a) {
            this.kind = k;
            this.arena = a;
        }

        Location spawn(Pl p) {
            return (p.team == 1 ? arena.a : arena.b).clone();
        }
    }

    /** 방: 방장이 게임 · 맵을 고르고 시작해요. 공개(채팅으로 홍보) · 비공개(초대만) */
    static final class Room {
        final int id;
        UUID host;
        Kind kind = Kind.SNOW;
        String map = "";
        boolean open = true;
        final LinkedHashSet<UUID> members = new LinkedHashSet<>();
        final Set<UUID> invited = new HashSet<>();
        Game game;
        long lastAd;

        Room(int id, UUID host) {
            this.id = id;
            this.host = host;
            members.add(host);
        }
    }

    private final CHPlay plugin;
    private final File arenaFile, saveFile, dayFile;
    /** 게임별 맵: 이름 → 경기장 */
    private final EnumMap<Kind, LinkedHashMap<String, Arena>> maps = new EnumMap<>(Kind.class);
    /** 쓰는 중인 맵 ("KIND:이름") */
    private final Map<String, Game> busy = new HashMap<>();
    private final Map<Integer, Room> rooms = new LinkedHashMap<>();
    private final Map<UUID, Room> roomOf = new HashMap<>();
    private int nextRoom = 1;
    /** 게임 중인 사람 → 판 */
    private final Map<UUID, Game> byPlayer = new HashMap<>();
    /** 오늘 보상 받은 판 수 */
    private final Map<UUID, Integer> today = new HashMap<>();
    private String todayKey = "";
    private BukkitTask ticker;

    public MiniGames(CHPlay plugin) {
        this.plugin = plugin;
        this.arenaFile = new File(plugin.getDataFolder(), "minigames.yml");
        this.saveFile = new File(plugin.getDataFolder(), "minigame_saves.yml");
        this.dayFile = new File(plugin.getDataFolder(), "minigame_daily.yml");
        for (Kind k : Kind.values()) maps.put(k, new LinkedHashMap<>());
    }

    // ------------------------------------------------------------------ 설정값

    private int minPlayers() {
        return Math.max(2, plugin.getConfig().getInt("minigame.min-players", 2));
    }

    private int maxPlayers() {
        return Math.max(minPlayers(), plugin.getConfig().getInt("minigame.max-players", 12));
    }


    private long winGold() {
        return Math.max(0, plugin.getConfig().getLong("minigame.win-gold", 3000));
    }

    private long joinGold() {
        return Math.max(0, plugin.getConfig().getLong("minigame.join-gold", 1000));
    }

    private int mvpFly() {
        return Math.max(0, plugin.getConfig().getInt("minigame.mvp-fly-minutes", 10));
    }

    private int dailyLimit() {
        return plugin.getConfig().getInt("minigame.daily-reward-limit", 5);
    }

    // ------------------------------------------------------------------ 저장

    public void load() {
        YamlConfiguration y = YamlConfiguration.loadConfiguration(arenaFile);
        for (Kind k : Kind.values()) {
            LinkedHashMap<String, Arena> m = new LinkedHashMap<>();
            ConfigurationSection s = y.getConfigurationSection(k.name());
            if (s != null) {
                ConfigurationSection ms = s.getConfigurationSection("maps");
                if (ms != null) {
                    for (String name : ms.getKeys(false)) m.put(name, readArena(ms.getConfigurationSection(name)));
                } else if (s.contains("a") || s.contains("min")) {
                    m.put("기본", readArena(s)); // 예전 한 개짜리 경기장
                }
            }
            maps.put(k, m);
        }
        YamlConfiguration d = YamlConfiguration.loadConfiguration(dayFile);
        todayKey = d.getString("day", "");
        today.clear();
        ConfigurationSection c = d.getConfigurationSection("count");
        if (c != null) for (String k : c.getKeys(false)) {
            try {
                today.put(UUID.fromString(k), c.getInt(k));
            } catch (IllegalArgumentException ignored) {
            }
        }
    }

    private static Arena readArena(ConfigurationSection s) {
        Arena a = new Arena();
        if (s == null) return a;
        a.a = s.getLocation("a");
        a.b = s.getLocation("b");
        a.min = s.getLocation("min");
        a.max = s.getLocation("max");
        return a;
    }

    private void saveArenas() {
        YamlConfiguration y = new YamlConfiguration();
        for (Map.Entry<Kind, LinkedHashMap<String, Arena>> e : maps.entrySet())
            for (Map.Entry<String, Arena> m : e.getValue().entrySet()) {
                String k = e.getKey().name() + ".maps." + m.getKey();
                y.set(k + ".a", m.getValue().a);
                y.set(k + ".b", m.getValue().b);
                y.set(k + ".min", m.getValue().min);
                y.set(k + ".max", m.getValue().max);
            }
        try {
            y.save(arenaFile);
        } catch (IOException ex) {
            plugin.getLogger().warning("minigames.yml 저장 실패: " + ex.getMessage());
        }
    }

    private void saveDaily() {
        YamlConfiguration y = new YamlConfiguration();
        y.set("day", todayKey);
        for (Map.Entry<UUID, Integer> e : today.entrySet()) y.set("count." + e.getKey(), e.getValue());
        try {
            y.save(dayFile);
        } catch (IOException ex) {
            plugin.getLogger().warning("minigame_daily.yml 저장 실패: " + ex.getMessage());
        }
    }

    private int playedToday(UUID id) {
        String d = LocalDate.now(FishContest.KST).toString();
        if (!d.equals(todayKey)) {
            todayKey = d;
            today.clear();
        }
        return today.getOrDefault(id, 0);
    }

    public void start() {
        restoreBarriers();
        // 서버가 꺼졌을 때 게임 중이던 사람 (접속해 있으면 바로 돌려줘요)
        for (Player p : Bukkit.getOnlinePlayers()) restoreIfSaved(p);
    }

    public void shutdown() {
        for (Game g : new ArrayList<>(busy.values())) end(g, true);
    }

    public boolean playing(Player p) {
        return byPlayer.containsKey(p.getUniqueId());
    }

    // ------------------------------------------------------------------ 가방 저장 · 돌려주기

    private void saveState(Player p) {
        YamlConfiguration y = YamlConfiguration.loadConfiguration(saveFile);
        String k = p.getUniqueId().toString();
        y.set(k + ".loc", p.getLocation());
        y.set(k + ".gm", p.getGameMode().name());
        y.set(k + ".inv", null);
        ItemStack[] inv = p.getInventory().getContents();
        for (int i = 0; i < inv.length; i++) if (inv[i] != null && !inv[i].getType().isAir()) y.set(k + ".inv." + i, inv[i]);
        y.set(k + ".level", p.getLevel());
        y.set(k + ".exp", (double) p.getExp());
        y.set(k + ".food", p.getFoodLevel());
        try {
            y.save(saveFile);
        } catch (IOException ex) {
            plugin.getLogger().warning("minigame_saves.yml 저장 실패: " + ex.getMessage());
        }
    }

    /** 저장된 게 있으면 돌려주고 true */
    private boolean restoreIfSaved(Player p) {
        YamlConfiguration y = YamlConfiguration.loadConfiguration(saveFile);
        String k = p.getUniqueId().toString();
        if (!y.contains(k)) return false;
        clearGameStuff(p);
        ItemStack[] c = new ItemStack[p.getInventory().getSize()];
        ConfigurationSection is = y.getConfigurationSection(k + ".inv");
        if (is != null) for (String slot : is.getKeys(false)) {
            try {
                int i = Integer.parseInt(slot);
                if (i >= 0 && i < c.length) c[i] = is.getItemStack(slot);
            } catch (NumberFormatException ignored) {
            }
        }
        p.getInventory().setContents(c);
        try {
            p.setGameMode(GameMode.valueOf(y.getString(k + ".gm", "SURVIVAL")));
        } catch (IllegalArgumentException ex) {
            p.setGameMode(GameMode.SURVIVAL);
        }
        p.setLevel(y.getInt(k + ".level"));
        p.setExp((float) Math.max(0, Math.min(0.999, y.getDouble(k + ".exp"))));
        p.setFoodLevel(y.getInt(k + ".food", 20));
        Location l = y.getLocation(k + ".loc");
        if (l != null && l.getWorld() != null) p.teleport(l, PlayerTeleportEvent.TeleportCause.PLUGIN);
        y.set(k, null);
        try {
            y.save(saveFile);
        } catch (IOException ex) {
            plugin.getLogger().warning("minigame_saves.yml 저장 실패: " + ex.getMessage());
        }
        return true;
    }

    // ------------------------------------------------------------------ 숨바꼭질 배리어 (꺼져도 남지 않게 기록)

    private File barrierFile() {
        return new File(plugin.getDataFolder(), "minigame_barriers.yml");
    }

    private void rememberBarrier(Location l, org.bukkit.block.data.BlockData orig, boolean add) {
        YamlConfiguration y = YamlConfiguration.loadConfiguration(barrierFile());
        String k = l.getWorld().getName() + "," + l.getBlockX() + "," + l.getBlockY() + "," + l.getBlockZ();
        y.set(k.replace('.', '_'), add ? orig.getAsString() : null);
        try {
            y.save(barrierFile());
        } catch (IOException ex) {
            plugin.getLogger().warning("minigame_barriers.yml 저장 실패: " + ex.getMessage());
        }
    }

    /** 서버가 게임 도중 꺼졌으면 남은 배리어를 원래 블럭으로 */
    private void restoreBarriers() {
        File f = barrierFile();
        if (!f.exists()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(f);
        int n = 0;
        for (String k : y.getKeys(false)) {
            String[] a = k.split(",");
            if (a.length != 4) continue;
            org.bukkit.World w = Bukkit.getWorld(a[0]);
            if (w == null) continue;
            try {
                org.bukkit.block.Block b = w.getBlockAt(Integer.parseInt(a[1]), Integer.parseInt(a[2]), Integer.parseInt(a[3]));
                if (b.getType() == Material.BARRIER) {
                    b.setBlockData(Bukkit.createBlockData(y.getString(k, "minecraft:air")), false);
                    n++;
                }
            } catch (RuntimeException ignored) {
            }
        }
        f.delete();
        if (n > 0) plugin.getLogger().info("[미니게임] 숨바꼭질 배리어 " + n + "개를 원래대로 돌렸어요.");
    }

    // ------------------------------------------------------------------ 밀치기 없음 팀

    private static final String MG_TEAM = "ch_minigame";
    private final Map<UUID, String> prevTeam = new HashMap<>();

    /** 게임 중: 서로 밀리지 않고 · 이름표 숨김 · 같은 팀 투명 비침 없음 */
    private void joinNoPushTeam(Player p) {
        try {
            org.bukkit.scoreboard.Scoreboard sb = Bukkit.getScoreboardManager().getMainScoreboard();
            org.bukkit.scoreboard.Team t = sb.getTeam(MG_TEAM);
            if (t == null) {
                t = sb.registerNewTeam(MG_TEAM);
                t.setOption(org.bukkit.scoreboard.Team.Option.COLLISION_RULE, org.bukkit.scoreboard.Team.OptionStatus.NEVER);
                t.setOption(org.bukkit.scoreboard.Team.Option.NAME_TAG_VISIBILITY, org.bukkit.scoreboard.Team.OptionStatus.NEVER);
                t.setCanSeeFriendlyInvisibles(false);
            }
            org.bukkit.scoreboard.Team old = sb.getEntryTeam(p.getName());
            if (old != null && !old.getName().equals(MG_TEAM)) prevTeam.put(p.getUniqueId(), old.getName());
            t.addEntry(p.getName());
            p.setCollidable(false);
        } catch (Throwable ignored) {
        }
    }

    private void leaveNoPushTeam(Player p) {
        try {
            p.setCollidable(true);
            org.bukkit.scoreboard.Scoreboard sb = Bukkit.getScoreboardManager().getMainScoreboard();
            org.bukkit.scoreboard.Team t = sb.getTeam(MG_TEAM);
            if (t == null || !t.hasEntry(p.getName())) return;
            t.removeEntry(p.getName());
            String prev = prevTeam.remove(p.getUniqueId());
            org.bukkit.scoreboard.Team back = sb.getTeam(prev != null ? prev : "chrpg_nt");
            if (back != null) back.addEntry(p.getName());
        } catch (Throwable ignored) {
        }
    }

    private void clearGameStuff(Player p) {
        leaveNoPushTeam(p);
        p.removePotionEffect(PotionEffectType.SPEED);
        p.removePotionEffect(PotionEffectType.GLOWING);
        p.removePotionEffect(PotionEffectType.BLINDNESS);
        p.removePotionEffect(PotionEffectType.SLOWNESS);
        p.setGlowing(false);
        p.removePotionEffect(PotionEffectType.INVISIBILITY);
        p.setInvisible(false);
        p.getInventory().clear();
        refreshStats(p);
    }

    private static void refreshStats(Player p) {
        try {
            com.ch.rpgcore.api.Suppress.refresh(p);
        } catch (Throwable ignored) {
        }
    }

    // ------------------------------------------------------------------ 방

    private String canPlay(Player p) {
        if (playing(p)) return "이미 게임 중이에요.";
        if (plugin.raids() != null && plugin.raids().inRaid(p.getUniqueId())) return "레이드 중에는 할 수 없어요.";
        if (p.getGameMode() == GameMode.SPECTATOR || p.isDead()) return "지금은 할 수 없어요.";
        return null;
    }

    private List<String> readyMaps(Kind k) {
        List<String> l = new ArrayList<>();
        for (Map.Entry<String, Arena> e : maps.get(k).entrySet()) if (e.getValue().ready()) l.add(e.getKey());
        return l;
    }

    private static String mapKey(Kind k, String map) {
        return k.name() + ":" + map;
    }

    public void createRoom(Player p) {
        String why = canPlay(p);
        if (why != null) {
            plugin.msg(p, "&b[미니게임] &c" + why);
            return;
        }
        leaveRoom(p, false);
        Room r = new Room(nextRoom++, p.getUniqueId());
        List<String> ms = readyMaps(Kind.SNOW);
        if (ms.isEmpty() && !readyMaps(Kind.TAG).isEmpty()) r.kind = Kind.TAG;
        List<String> m2 = readyMaps(r.kind);
        r.map = m2.isEmpty() ? "" : m2.get(0);
        rooms.put(r.id, r);
        roomOf.put(p.getUniqueId(), r);
        plugin.msg(p, "&b[미니게임] &f" + r.id + "번 방을 만들었어요. &7게임 · 맵 · 공개 여부를 고르고 &f시작&7을 누르세요.");
        advertise(r, true);
        openRoom(p, r);
    }

    public void joinRoom(Player p, int id) {
        Room r = rooms.get(id);
        if (r == null) {
            plugin.msg(p, "&b[미니게임] &c없어진 방이에요.");
            return;
        }
        if (r.members.contains(p.getUniqueId())) {
            openRoom(p, r);
            return;
        }
        if (!r.open && !r.invited.contains(p.getUniqueId())) {
            plugin.msg(p, "&b[미니게임] &c비공개 방이에요. 방장에게 초대를 받아야 들어갈 수 있어요.");
            return;
        }
        if (r.game != null) {
            plugin.msg(p, "&b[미니게임] &c지금 게임 중인 방이에요. 끝나고 다시 눌러 주세요.");
            return;
        }
        if (r.members.size() >= maxPlayers()) {
            plugin.msg(p, "&b[미니게임] &c방이 꽉 찼어요. (" + maxPlayers() + "명)");
            return;
        }
        String why = canPlay(p);
        if (why != null) {
            plugin.msg(p, "&b[미니게임] &c" + why);
            return;
        }
        leaveRoom(p, false);
        r.members.add(p.getUniqueId());
        r.invited.remove(p.getUniqueId());
        roomOf.put(p.getUniqueId(), r);
        for (UUID u : r.members) msg(u, "&b[미니게임] &f" + p.getName() + " 님이 " + r.id + "번 방에 들어왔어요. &7(" + r.members.size() + "명)");
        openRoom(p, r);
        refreshRoomViews(r);
    }

    /** 방 나가기 (방장이면 다음 사람이 방장, 아무도 없으면 방 닫기) */
    public void leaveRoom(Player p, boolean tell) {
        Room r = roomOf.remove(p.getUniqueId());
        if (r == null) return;
        if (r.game != null && in(p)) leaveGame(p, false);
        r.members.remove(p.getUniqueId());
        if (tell) plugin.msg(p, "&b[미니게임] &7" + r.id + "번 방에서 나왔어요.");
        if (r.members.isEmpty()) {
            rooms.remove(r.id);
            return;
        }
        if (p.getUniqueId().equals(r.host)) {
            r.host = r.members.iterator().next();
            msg(r.host, "&b[미니게임] &f방장이 나가서 당신이 새 방장이에요.");
        }
        for (UUID u : r.members) msg(u, "&7[미니게임] " + p.getName() + " 님이 방을 나갔어요. (" + r.members.size() + "명)");
        refreshRoomViews(r);
    }

    /** 공개 방: 전체 채팅에 "누르면 참여" 메시지 */
    private void advertise(Room r, boolean quiet) {
        if (!r.open) return;
        long now = System.currentTimeMillis();
        if (now - r.lastAd < 30000) {
            if (!quiet) msg(r.host, "&7홍보는 " + ((30000 - (now - r.lastAd) + 999) / 1000) + "초 뒤에 다시 할 수 있어요.");
            return;
        }
        r.lastAd = now;
        Player h = Bukkit.getPlayer(r.host);
        String host = h == null ? "?" : h.getName();
        net.kyori.adventure.text.Component join = Text.c("&a&l[참여하기]")
                .clickEvent(net.kyori.adventure.text.event.ClickEvent.runCommand("/미니게임 참여 " + r.id))
                .hoverEvent(net.kyori.adventure.text.event.HoverEvent.showText(Text.c("&f눌러서 " + r.id + "번 방 들어가기")));
        net.kyori.adventure.text.Component line = Text.c("&b[미니게임] &f" + host + " 님의 &e" + r.kind.korean + " &f방"
                + (r.map.isEmpty() ? "" : " &7(맵 " + r.map + ")") + " &7" + r.members.size() + "/" + maxPlayers() + "명 ").append(join);
        for (Player p : Bukkit.getOnlinePlayers()) if (!r.members.contains(p.getUniqueId())) p.sendMessage(line);
    }

    private void invite(Player host, String name) {
        Room r = roomOf.get(host.getUniqueId());
        if (r == null || !r.host.equals(host.getUniqueId())) {
            plugin.msg(host, "&b[미니게임] &c방장만 초대할 수 있어요.");
            return;
        }
        Player t = Bukkit.getPlayerExact(name);
        if (t == null) {
            plugin.msg(host, "&b[미니게임] &c" + name + " 님은 접속해 있지 않아요.");
            return;
        }
        if (r.members.contains(t.getUniqueId())) {
            plugin.msg(host, "&b[미니게임] &7이미 방에 있어요.");
            return;
        }
        r.invited.add(t.getUniqueId());
        net.kyori.adventure.text.Component yes = Text.c("&a&l[수락]")
                .clickEvent(net.kyori.adventure.text.event.ClickEvent.runCommand("/미니게임 참여 " + r.id))
                .hoverEvent(net.kyori.adventure.text.event.HoverEvent.showText(Text.c("&f눌러서 들어가기")));
        t.sendMessage(Text.c("&b[미니게임] &f" + host.getName() + " 님이 &e" + r.kind.korean + " &f방에 초대했어요! ").append(yes));
        t.playSound(t.getLocation(), Sound.BLOCK_NOTE_BLOCK_BELL, 0.2f, 1.4f);
        plugin.msg(host, "&b[미니게임] &f" + t.getName() + " 님을 초대했어요.");
    }

    private void kick(Player host, Room r, UUID target) {
        if (!r.host.equals(host.getUniqueId()) || target.equals(r.host) || r.game != null) return;
        if (!r.members.remove(target)) return;
        roomOf.remove(target);
        r.invited.remove(target);
        msg(target, "&b[미니게임] &c" + r.id + "번 방에서 내보내졌어요.");
        for (UUID u : r.members) msg(u, "&7[미니게임] 한 명이 방에서 내보내졌어요. (" + r.members.size() + "명)");
        refreshRoomViews(r);
    }

    /** 방장 시작 */
    private void startRoom(Player host, Room r) {
        if (!r.host.equals(host.getUniqueId())) return;
        if (r.game != null) {
            plugin.msg(host, "&c이미 게임 중이에요.");
            return;
        }
        Arena ar = maps.get(r.kind).get(r.map);
        if (ar == null || !ar.ready()) {
            plugin.msg(host, "&b[미니게임] &c맵을 골라 주세요. &7(준비된 맵이 없으면 관리자에게 말해 주세요)");
            return;
        }
        if (busy.containsKey(mapKey(r.kind, r.map))) {
            plugin.msg(host, "&b[미니게임] &c다른 방이 그 맵에서 게임 중이에요. 다른 맵을 고르거나 잠깐 기다려 주세요.");
            return;
        }
        List<Player> ps = new ArrayList<>();
        for (UUID u : r.members) {
            Player p = Bukkit.getPlayer(u);
            if (p == null) continue;
            String why = canPlay(p);
            if (why != null) {
                plugin.msg(host, "&c" + p.getName() + ": " + why);
                continue;
            }
            ps.add(p);
        }
        if (ps.size() < minPlayers()) {
            plugin.msg(host, "&b[미니게임] &c" + minPlayers() + "명 이상 있어야 시작할 수 있어요. &7(지금 " + ps.size() + "명)");
            return;
        }
        for (Player p : ps) p.closeInventory();
        begin(r, ar, ps);
    }

    // ------------------------------------------------------------------ 시작

    private void begin(Room room, Arena ar, List<Player> ps) {
        Kind k = room.kind;
        Game g = new Game(k, ar);
        g.room = room;
        g.mapKey = mapKey(k, room.map);
        room.game = g;
        busy.put(g.mapKey, g);
        List<Pl> all = new ArrayList<>();
        for (Player p : ps) {
            Pl pl = new Pl(p);
            g.players.put(p.getUniqueId(), pl);
            all.add(pl);
        }
        if (k == Kind.SNOW) {
            List<List<Pl>> t = MiniLogic.teams(all, ThreadLocalRandom.current());
            for (Pl pl : t.get(0)) pl.team = 1;
            for (Pl pl : t.get(1)) pl.team = 2;
        } else {
            g.pool.addAll(samplePool(ar));
            for (Pl pl : all) pl.team = 1;
            List<Pl> sh = new ArrayList<>(all);
            java.util.Collections.shuffle(sh);
            for (int i = 0; i < MiniLogic.taggers(sh.size()); i++) {
                sh.get(i).team = 2;
                sh.get(i).firstTagger = true;
            }
        }
        for (Player p : ps) {
            saveState(p);
            if (plugin.fly() != null) plugin.fly().forceOff(p);
            p.getInventory().clear();
            p.setGameMode(GameMode.ADVENTURE);
            p.setFireTicks(0);
            p.setFoodLevel(20);
            var mh = p.getAttribute(Attribute.MAX_HEALTH);
            if (mh != null) p.setHealth(mh.getValue());
            Pl pl = g.players.get(p.getUniqueId());
            p.teleport(g.spawn(pl), PlayerTeleportEvent.TeleportCause.PLUGIN);
            byPlayer.put(p.getUniqueId(), g);
            joinNoPushTeam(p);
            refreshStats(p);
            gear(p, g, pl);
        }
        g.startAt = System.currentTimeMillis();
        g.endAt = g.startAt + k.seconds * 1000L;
        g.seekAt = k == Kind.TAG ? g.startAt + HIDE_SEC * 1000L : g.startAt;
        g.nextChime = g.seekAt + 30000L;
        if (k == Kind.TAG) {
            for (Pl pl : g.players.values()) {
                Player p = Bukkit.getPlayer(pl.id);
                if (p == null) continue;
                if (pl.team == 2) p.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, HIDE_SEC * 20, 0, false, false, false));
            }
            g.fast = Bukkit.getScheduler().runTaskTimer(plugin, () -> hiderTick(g), 1L, 1L);
        }
        g.bar = BossBar.bossBar(Text.c(""), 1f, k == Kind.SNOW ? BossBar.Color.WHITE : BossBar.Color.RED, BossBar.Overlay.PROGRESS);
        for (Player p : ps) {
            p.showBossBar(g.bar);
            Pl pl = g.players.get(p.getUniqueId());
            String sub = k == Kind.SNOW ? (pl.team == 1 ? "&c빨강 팀" : "&9파랑 팀") + " &f· 눈덩이로 상대를 맞히세요"
                    : pl.team == 2 ? "&c당신은 술래! &f" + HIDE_SEC + "초 뒤 블럭을 때려서 찾으세요" : "&a숨는 사람 &f· " + HIDE_SEC + "초 안에 숨으세요!";
            p.showTitle(Title.title(Text.c("&b&l" + k.korean + " 시작!"), Text.c(sub),
                    Title.Times.times(Duration.ofMillis(200), Duration.ofSeconds(3), Duration.ofMillis(500))));
            p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.2f, 1.2f);
        }
        g.task = Bukkit.getScheduler().runTaskTimer(plugin, () -> tickGame(g), 0L, 10L);
    }

    /** 팀 옷 · 눈덩이 */
    private void gear(Player p, Game g, Pl pl) {
        p.getInventory().clear();
        p.removePotionEffect(PotionEffectType.SPEED);
        if (g.kind == Kind.SNOW) {
            Color c = pl.team == 1 ? Color.fromRGB(0xD83A3A) : Color.fromRGB(0x3A6AD8);
            dress(p, c);
            p.getInventory().setItem(0, snowballs(16));
        } else if (pl.team == 2) {
            undisguise(g, pl, p);
            dress(p, Color.fromRGB(0xD83A3A));
            p.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, 20 * 600, 0, false, false, true));
        } else {
            disguise(g, pl, p, null);
        }
    }

    // ------------------------------------------------------------------ 숨바꼭질: 변신

    /** 경기장 안 블럭을 훑어서 변신할 블럭 목록 (많이 쓰인 블럭일수록 자주) */
    private List<org.bukkit.block.data.BlockData> samplePool(Arena ar) {
        List<org.bukkit.block.data.BlockData> out = new ArrayList<>();
        org.bukkit.World w = ar.min.getWorld();
        int x1 = Math.min(ar.min.getBlockX(), ar.max.getBlockX()), x2 = Math.max(ar.min.getBlockX(), ar.max.getBlockX());
        int y1 = Math.min(ar.min.getBlockY(), ar.max.getBlockY()), y2 = Math.max(ar.min.getBlockY(), ar.max.getBlockY());
        int z1 = Math.min(ar.min.getBlockZ(), ar.max.getBlockZ()), z2 = Math.max(ar.min.getBlockZ(), ar.max.getBlockZ());
        ThreadLocalRandom r = ThreadLocalRandom.current();
        for (int i = 0; i < 3000 && out.size() < 300; i++) {
            org.bukkit.block.Block b = w.getBlockAt(r.nextInt(x1, x2 + 1), r.nextInt(y1, y2 + 1), r.nextInt(z1, z2 + 1));
            Material m = b.getType();
            if (!m.isSolid() || !m.isOccluding() || m == Material.BEDROCK || m == Material.BARRIER || m.name().contains("COMMAND")) continue;
            // 바깥에 드러난 블럭만 (땅속 돌 제외)
            if (!b.getRelative(org.bukkit.block.BlockFace.UP).isPassable()) continue;
            out.add(b.getBlockData());
        }
        if (out.isEmpty())
            for (Material m : new Material[]{Material.OAK_PLANKS, Material.STONE_BRICKS, Material.HAY_BLOCK, Material.BOOKSHELF, Material.CRAFTING_TABLE})
                out.add(m.createBlockData());
        return out;
    }

    private org.bukkit.block.data.BlockData randomBlock(Game g, org.bukkit.block.data.BlockData not) {
        if (g.pool.isEmpty()) return Material.OAK_PLANKS.createBlockData();
        for (int i = 0; i < 20; i++) {
            org.bukkit.block.data.BlockData b = g.pool.get(ThreadLocalRandom.current().nextInt(g.pool.size()));
            if (not == null || b.getMaterial() != not.getMaterial()) return b;
        }
        return g.pool.get(0);
    }

    /** 블럭으로 변신 (몸은 투명, 블럭 모양이 따라다녀요) */
    private void disguise(Game g, Pl pl, Player p, org.bukkit.block.data.BlockData with) {
        unsolid(g, pl);
        if (pl.display != null) pl.display.remove();
        pl.disguise = with != null ? with : randomBlock(g, null);
        p.setInvisible(true);
        p.addPotionEffect(new PotionEffect(PotionEffectType.INVISIBILITY, 20 * 600, 0, false, false, false));
        Location at = p.getLocation().clone();
        at.setX(at.getX() - 0.5);
        at.setZ(at.getZ() - 0.5);
        at.setYaw(0);
        at.setPitch(0);
        org.bukkit.block.data.BlockData bd = pl.disguise;
        pl.display = p.getWorld().spawn(at, org.bukkit.entity.BlockDisplay.class, d -> {
            d.setBlock(bd);
            d.setPersistent(false);
            d.setTeleportDuration(2);
            d.addScoreboardTag("ch_minigame");
        });
        hideBody(g, p);
        // 내 블럭이 뭔지 알 수 있게: 핫바 마지막 칸에 표시 (들 수는 없어요 · 다른 사람한텐 안 보여요)
        ItemStack show = new ItemStack(pl.disguise.getMaterial().isItem() ? pl.disguise.getMaterial() : Material.STONE);
        ItemMeta sm = show.getItemMeta();
        sm.displayName(Text.c("&a내 변신 블럭: &f" + Ko.name(pl.disguise.getMaterial())));
        show.setItemMeta(sm);
        p.getInventory().setItem(8, show);
        p.getInventory().setHeldItemSlot(0);
        pl.stillSince = System.currentTimeMillis();
        pl.lastBlock = blockKey(p.getLocation());
    }

    /** 변신 풀기 */
    private void undisguise(Game g, Pl pl, Player p) {
        unsolid(g, pl);
        if (pl.display != null) {
            pl.display.remove();
            pl.display = null;
        }
        pl.disguise = null;
        if (p != null) {
            p.setInvisible(false);
            p.removePotionEffect(PotionEffectType.INVISIBILITY);
            if (p.isOnline() && cosHidden.remove(p.getUniqueId())) cosmetics(p, false);
        }
    }

    /** HMCCosmetics 로 치장을 숨긴 사람 */
    private final Set<UUID> cosHidden = new HashSet<>();

    /**
     * 투명한 몸이 비쳐 보이지 않게:
     *  - 같은 팀(이름표 숨김용 팀)이면 투명한 사람이 반투명하게 보여요 → 그 팀의 '같은 팀 투명 보기'를 꺼요
     *  - 치장(모자 · 날개 등)은 투명해도 보여요 → 잠깐 숨겨요
     */
    private void hideBody(Game g, Player hider) {
        java.util.Set<org.bukkit.scoreboard.Scoreboard> boards = new java.util.HashSet<>();
        boards.add(Bukkit.getScoreboardManager().getMainScoreboard());
        for (Pl o : g.players.values()) {
            Player op = Bukkit.getPlayer(o.id);
            if (op != null) boards.add(op.getScoreboard());
        }
        for (org.bukkit.scoreboard.Scoreboard sb : boards) {
            try {
                org.bukkit.scoreboard.Team t = sb.getEntryTeam(hider.getName());
                if (t != null && t.canSeeFriendlyInvisibles()) t.setCanSeeFriendlyInvisibles(false);
            } catch (Throwable ignored) {
            }
        }
        if (cosHidden.add(hider.getUniqueId())) cosmetics(hider, true);
    }

    private void cosmetics(Player p, boolean hide) {
        if (!Bukkit.getPluginManager().isPluginEnabled("HMCCosmetics")) return;
        try {
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "cosmetic " + (hide ? "hide " : "show ") + p.getName());
        } catch (Throwable ignored) {
        }
    }

    private static String blockKey(Location l) {
        return l.getBlockX() + "," + l.getBlockY() + "," + l.getBlockZ();
    }

    /** 가만히 있으면: 그 칸에 진짜 블럭처럼 (다른 사람 화면에만) */
    private void setSolid(Game g, Pl pl, Player p) {
        org.bukkit.block.Block feet = p.getLocation().getBlock();
        if (!feet.isPassable() || feet.isLiquid() || feet.getType() == Material.BARRIER) return;
        for (Pl o : g.players.values()) if (o != pl && o.solidAt != null && o.solidAt.equals(feet.getLocation())) return;
        pl.solidAt = feet.getLocation();
        pl.origData = feet.getBlockData();
        // 서버에는 보이지 않는 벽(배리어)을 놓아서 올라서도 밀리지 않게, 다른 사람 화면엔 변신 블럭으로
        rememberBarrier(pl.solidAt, pl.origData, true);
        feet.setType(Material.BARRIER, false);
        for (Pl o : g.players.values()) {
            Player op = Bukkit.getPlayer(o.id);
            if (op == null) continue;
            if (o == pl) op.sendBlockChange(pl.solidAt, pl.origData); // 나는 원래대로 (안 밀려나게)
            else op.sendBlockChange(pl.solidAt, pl.disguise);
        }
        // 변신 블럭 모양은 나한테만 그 칸에 보여요 (다른 사람은 가짜 블럭을 봐요)
        if (pl.display != null) {
            pl.display.teleport(pl.solidAt.clone());
            for (Pl o : g.players.values()) {
                if (o == pl) continue;
                Player op = Bukkit.getPlayer(o.id);
                if (op != null) op.hideEntity(plugin, pl.display);
            }
        }
        p.sendActionBar(Text.c("&a고정됐어요! &7(움직이면 풀려요)"));
        p.playSound(p.getLocation(), Sound.BLOCK_STONE_PLACE, 0.2f, 1.4f);
    }

    private void unsolid(Game g, Pl pl) {
        if (pl.solidAt == null) return;
        Location l = pl.solidAt;
        pl.solidAt = null;
        if (l.getBlock().getType() == Material.BARRIER)
            l.getBlock().setBlockData(pl.origData != null ? pl.origData : Material.AIR.createBlockData(), false);
        rememberBarrier(l, null, false);
        pl.origData = null;
        for (Pl o : g.players.values()) {
            Player op = Bukkit.getPlayer(o.id);
            if (op != null) op.sendBlockChange(l, l.getBlock().getBlockData());
        }
        if (pl.display != null)
            for (Pl o : g.players.values()) {
                Player op = Bukkit.getPlayer(o.id);
                if (op != null && o != pl) op.showEntity(plugin, pl.display);
            }
    }

    /** 매 틱: 블럭 모양 따라가기 · 3초 가만히 → 고정 */
    private void hiderTick(Game g) {
        if (g.over) return;
        long now = System.currentTimeMillis();
        for (Pl pl : g.players.values()) {
            if (pl.team != 1 || pl.disguise == null) continue;
            Player p = Bukkit.getPlayer(pl.id);
            if (p == null) continue;
            String key = blockKey(p.getLocation());
            if (!key.equals(pl.lastBlock)) {
                pl.lastBlock = key;
                pl.stillSince = now;
                if (pl.solidAt != null) unsolid(g, pl);
            }
            if (pl.solidAt == null && pl.display != null && pl.display.isValid()) {
                Location at = p.getLocation().clone();
                at.setX(at.getX() - 0.5);
                at.setZ(at.getZ() - 0.5);
                at.setYaw(0);
                at.setPitch(0);
                pl.display.teleport(at);
                if (now - pl.stillSince >= 3000 && p.isOnGround()) setSolid(g, pl, p);
            }
        }
    }

    /** 숨는 사람을 찾음 → 술래가 돼요 */
    private void found(Game g, Pl hider, Pl seeker) {
        Player v = Bukkit.getPlayer(hider.id), a = Bukkit.getPlayer(seeker.id);
        hider.team = 2;
        hider.caughtAt = System.currentTimeMillis();
        seeker.catches++;
        if (v != null) {
            gear(v, g, hider);
            v.showTitle(Title.title(Text.c("&c들켰어요!"), Text.c("&f이제 당신도 술래예요"),
                    Title.Times.times(Duration.ZERO, Duration.ofMillis(2000), Duration.ofMillis(400))));
            v.playSound(v.getLocation(), Sound.ENTITY_ZOMBIE_INFECT, 0.2f, 1.2f);
            v.getWorld().spawnParticle(org.bukkit.Particle.CLOUD, v.getLocation().add(0, 0.5, 0), 15, 0.3, 0.3, 0.3, 0.02);
        }
        if (a != null) a.playSound(a.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.2f, 1.2f);
        int left = (int) g.players.values().stream().filter(x -> x.team == 1).count();
        for (Pl o : g.players.values())
            msg(o.id, "&c[숨바꼭질] &f" + seeker.name + " &7→ &f" + hider.name + " 찾음! &7(남은 사람 " + left + "명)");
    }

    /** 술래가 팔을 휘두르면: 앞에 숨은 사람이 있는지 봐요 (블럭을 때리든 허공을 때리든) */
    @EventHandler
    public void onSwing(org.bukkit.event.player.PlayerAnimationEvent e) {
        Player a = e.getPlayer();
        Game g = byPlayer.get(a.getUniqueId());
        if (g == null || g.kind != Kind.TAG || g.over) return;
        Pl ap = g.players.get(a.getUniqueId());
        long now = System.currentTimeMillis();
        if (ap == null || ap.team != 2 || now < g.seekAt) return;
        Location eye = a.getEyeLocation();
        Vector dir = eye.getDirection();
        double reach = 4.5;
        var wall = a.getWorld().rayTraceBlocks(eye, dir, reach, org.bukkit.FluidCollisionMode.NEVER, true);
        double wallDist = wall == null ? Double.MAX_VALUE : wall.getHitPosition().distance(eye.toVector());
        Pl best = null;
        double bestD = Double.MAX_VALUE;
        for (Pl h : g.players.values()) {
            if (h.team != 1) continue;
            Player hp = Bukkit.getPlayer(h.id);
            if (hp == null) continue;
            org.bukkit.util.BoundingBox box = h.solidAt != null ? org.bukkit.util.BoundingBox.of(h.solidAt.getBlock())
                    : hp.getBoundingBox().clone().expand(0.2);
            var hit = box.rayTrace(eye.toVector(), dir, reach);
            if (hit == null) continue;
            double d = hit.getHitPosition().distance(eye.toVector());
            if (d <= wallDist + 0.05 && d < bestD) {
                best = h;
                bestD = d;
            }
        }
        if (best != null) {
            found(g, best, ap);
            return;
        }
        // 진짜 블럭을 잘못 때림 → 2초 느려져요
        if (wall != null && wall.getHitBlock() != null && now > ap.penaltyCd) {
            ap.penaltyCd = now + 1000;
            a.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 40, 1, false, false, true));
            a.sendActionBar(Text.c("&7아무것도 없었어요... &8(2초 느려짐)"));
        }
    }

    private void dress(Player p, Color c) {
        Material[] ms = {Material.LEATHER_HELMET, Material.LEATHER_CHESTPLATE, Material.LEATHER_LEGGINGS, Material.LEATHER_BOOTS};
        ItemStack[] armor = new ItemStack[4];
        for (int i = 0; i < 4; i++) {
            ItemStack it = new ItemStack(ms[i]);
            LeatherArmorMeta m = (LeatherArmorMeta) it.getItemMeta();
            m.setColor(c);
            m.setUnbreakable(true);
            m.displayName(Text.c("&7미니게임 옷"));
            it.setItemMeta(m);
            armor[3 - i] = it;
        }
        p.getInventory().setArmorContents(armor);
    }

    private ItemStack snowballs(int n) {
        ItemStack it = new ItemStack(Material.SNOWBALL, n);
        ItemMeta m = it.getItemMeta();
        m.displayName(Text.c("&f눈덩이 &7(무한)"));
        it.setItemMeta(m);
        return it;
    }

    // ------------------------------------------------------------------ 진행

    private void tickGame(Game g) {
        if (g.over) return;
        long now = System.currentTimeMillis();
        // 나간 사람 정리
        for (Pl pl : new ArrayList<>(g.players.values())) {
            Player p = Bukkit.getPlayer(pl.id);
            if (p == null) continue;
            if (!g.arena.inside(p.getLocation())) p.teleport(g.spawn(pl), PlayerTeleportEvent.TeleportCause.PLUGIN);
            if (g.kind == Kind.SNOW) {
                boolean out = pl.outUntil > now;
                ItemStack s = p.getInventory().getItem(0);
                if (!out && (s == null || s.getType() != Material.SNOWBALL || s.getAmount() < 16)) p.getInventory().setItem(0, snowballs(16));
                if (out) p.getInventory().setItem(0, null);
            }
        }
        long left = Math.max(0, g.endAt - now);
        g.bar.progress((float) Math.max(0, Math.min(1, left / (g.kind.seconds * 1000.0))));
        String time = String.format("%d:%02d", left / 60000, left / 1000 % 60);
        if (g.kind == Kind.SNOW) {
            g.bar.name(Text.c("&b눈싸움 &f" + time + "  &c빨강 " + g.red + " &7: &9" + g.blue + " 파랑"));
            for (Pl pl : g.players.values()) {
                Player p = Bukkit.getPlayer(pl.id);
                if (p != null) p.sendActionBar(Text.c((pl.team == 1 ? "&c빨강 팀" : "&9파랑 팀") + " &7· &f맞힌 수 " + pl.hits
                        + (pl.outUntil > now ? " &8(부활까지 " + ((pl.outUntil - now + 999) / 1000) + "초)" : " &7· 맞은 수 " + pl.hitTaken + "/3")));
            }
            if (now >= g.endAt) finish(g);
        } else {
            int runners = (int) g.players.values().stream().filter(pl -> pl.team == 1).count();
            int taggers = g.players.size() - runners;
            boolean hiding = now < g.seekAt;
            String phase = hiding ? "&e숨는 시간 &f" + ((g.seekAt - now + 999) / 1000) + "초" : "&c찾는 시간 &f" + time;
            g.bar.name(Text.c("&b숨바꼭질 " + phase + "  &a숨은 사람 " + runners + " &7· &c술래 " + taggers));
            // 30초마다 숨은 사람한테서 작은 소리
            if (!hiding && now >= g.nextChime) {
                g.nextChime = now + 30000L;
                for (Pl pl : g.players.values()) {
                    if (pl.team != 1) continue;
                    Player p = Bukkit.getPlayer(pl.id);
                    if (p != null) p.getWorld().playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 0.4f, 1.6f);
                }
            }
            for (Pl pl : g.players.values()) {
                Player p = Bukkit.getPlayer(pl.id);
                if (p == null) continue;
                if (pl.team == 2) {
                    p.sendActionBar(Text.c(hiding ? "&7숨는 중... 기다려 주세요" : "&c술래 &7· &f수상한 블럭을 때려 보세요 &7· 찾은 수 " + pl.catches));
                    if (hiding && pl.firstTagger) {
                        Location sp = g.arena.b;
                        if (p.getLocation().distanceSquared(sp) > 4) p.teleport(sp, PlayerTeleportEvent.TeleportCause.PLUGIN);
                    }
                } else if (pl.solidAt != null) {
                    p.sendActionBar(Text.c("&a고정됨 &7· 변신: &f" + (pl.disguise == null ? "?" : Ko.name(pl.disguise.getMaterial()))
                            + " &8| &7F: 블럭 바꾸기(" + pl.changes + ") · 웅크리고 F: 소리내기"));
                } else {
                    long still = now - pl.stillSince;
                    p.sendActionBar(Text.c("&a" + (pl.disguise == null ? "숨는 사람" : Ko.name(pl.disguise.getMaterial())) + " &7· " + (still >= 1000 ? "&f고정까지 " + Math.max(0, (3000 - still + 999) / 1000) + "초"
                            : "&f가만히 3초 → 고정") + " &8| &7F: 블럭 바꾸기(" + pl.changes + ") · 웅크리고 F: 소리내기"));
                }
            }
            int r = MiniLogic.tagResult(runners, now >= g.endAt);
            if (r != 0) finish(g);
        }
    }

    /** 눈덩이 맞음 */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onSnowHit(ProjectileHitEvent e) {
        if (!(e.getEntity() instanceof Snowball sb) || !(sb.getShooter() instanceof Player shooter)) return;
        if (!(e.getHitEntity() instanceof Player victim)) return;
        Game g = byPlayer.get(shooter.getUniqueId());
        if (g == null || g.kind != Kind.SNOW || g.over || byPlayer.get(victim.getUniqueId()) != g) return;
        Pl s = g.players.get(shooter.getUniqueId()), v = g.players.get(victim.getUniqueId());
        long now = System.currentTimeMillis();
        if (s == null || v == null || s.team == v.team || v.outUntil > now || s.outUntil > now) return;
        s.hits++;
        v.hitTaken++;
        if (s.team == 1) g.red++;
        else g.blue++;
        Vector kb = victim.getLocation().toVector().subtract(shooter.getLocation().toVector()).setY(0);
        if (kb.lengthSquared() > 0.01) victim.setVelocity(kb.normalize().multiply(0.35).setY(0.25));
        shooter.playSound(shooter.getLocation(), Sound.ENTITY_ARROW_HIT_PLAYER, 0.2f, 1.4f);
        victim.playSound(victim.getLocation(), Sound.BLOCK_SNOW_BREAK, 0.2f, 1f);
        if (v.hitTaken >= 3) {
            v.hitTaken = 0;
            v.outUntil = now + 3000;
            victim.getInventory().setItem(0, null);
            victim.teleport(g.spawn(v), PlayerTeleportEvent.TeleportCause.PLUGIN);
            victim.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 60, 3, false, false, false));
            victim.showTitle(Title.title(Text.c("&c아웃!"), Text.c("&f3초 뒤 다시 던질 수 있어요"),
                    Title.Times.times(Duration.ZERO, Duration.ofMillis(1500), Duration.ofMillis(300))));
            shooter.sendActionBar(Text.c("&e" + victim.getName() + " 아웃!"));
        }
    }

    /** 아웃 중에는 못 던져요 */
    @EventHandler(ignoreCancelled = true)
    public void onLaunch(ProjectileLaunchEvent e) {
        if (!(e.getEntity().getShooter() instanceof Player p)) return;
        Game g = byPlayer.get(p.getUniqueId());
        if (g == null) return;
        Pl pl = g.players.get(p.getUniqueId());
        if (g.kind != Kind.SNOW || !(e.getEntity() instanceof Snowball) || (pl != null && pl.outUntil > System.currentTimeMillis()))
            e.setCancelled(true);
    }

    /** 술래가 때림 (PvP 가 꺼진 월드에서도 잡혀요) */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onTag(PrePlayerAttackEntityEvent e) {
        Player a = e.getPlayer();
        Game g = byPlayer.get(a.getUniqueId());
        if (g == null) return;
        e.setCancelled(true);
        if (g.kind != Kind.TAG || g.over || !(e.getAttacked() instanceof Player v) || byPlayer.get(v.getUniqueId()) != g) return;
        Pl ap = g.players.get(a.getUniqueId()), vp = g.players.get(v.getUniqueId());
        if (ap == null || vp == null || ap.team != 2 || vp.team != 1) return;
        if (System.currentTimeMillis() < g.seekAt) return;
        found(g, vp, ap);
    }

    // ------------------------------------------------------------------ 끝

    private void finish(Game g) {
        if (g.over) return;
        g.over = true;
        if (g.fast != null) g.fast.cancel();
        for (Pl pl : g.players.values()) undisguise(g, pl, Bukkit.getPlayer(pl.id));
        long now = System.currentTimeMillis();
        Set<UUID> winners = new HashSet<>();
        Set<UUID> mvp = new HashSet<>();
        String head;
        if (g.kind == Kind.SNOW) {
            int w = MiniLogic.snowWinner(g.red, g.blue);
            head = w == 0 ? "&f무승부! &c" + g.red + " &7: &9" + g.blue : (w == 1 ? "&c빨강 팀 승리!" : "&9파랑 팀 승리!") + " &7(" + g.red + " : " + g.blue + ")";
            for (Pl pl : g.players.values()) if (w != 0 && pl.team == w) winners.add(pl.id);
            int best = g.players.values().stream().mapToInt(pl -> pl.hits).max().orElse(0);
            if (best > 0) g.players.values().stream().filter(pl -> pl.hits == best).forEach(pl -> mvp.add(pl.id));
        } else {
            int runners = (int) g.players.values().stream().filter(pl -> pl.team == 1).count();
            int r = MiniLogic.tagResult(runners, true);
            if (r == 1) {
                head = "&a숨는 사람 승리! &7(" + runners + "명 끝까지 안 들킴)";
                for (Pl pl : g.players.values()) if (pl.team == 1) {
                    winners.add(pl.id);
                    mvp.add(pl.id);
                }
            } else {
                head = "&c술래 승리! &7(" + Math.max(0, now - g.seekAt) / 1000 + "초 만에 모두 찾음)";
                for (Pl pl : g.players.values()) winners.add(pl.id);
                int best = g.players.values().stream().mapToInt(pl -> pl.catches).max().orElse(0);
                if (best > 0) g.players.values().stream().filter(pl -> pl.catches == best).forEach(pl -> mvp.add(pl.id));
            }
        }
        String mvpNames = String.join(", ", mvp.stream().map(u -> g.players.get(u).name).toList());
        for (Pl pl : g.players.values()) {
            Player p = Bukkit.getPlayer(pl.id);
            if (p == null) continue;
            boolean win = winners.contains(pl.id);
            p.showTitle(Title.title(Text.c(win ? "&6&l승리!" : "&7&l끝!"), Text.c(head),
                    Title.Times.times(Duration.ofMillis(200), Duration.ofSeconds(3), Duration.ofMillis(500))));
            p.playSound(p.getLocation(), win ? Sound.UI_TOAST_CHALLENGE_COMPLETE : Sound.ENTITY_PLAYER_LEVELUP, 0.2f, 1f);
            plugin.msg(p, "&b[" + g.kind.korean + "] " + head + (mvpNames.isEmpty() ? "" : " &7· &eMVP " + mvpNames));
            reward(p, win, mvp.contains(pl.id), g.kind == Kind.TAG ? tauntGold() * Math.min(pl.taunts, 5) : 0);
        }
        // 3초 뒤 원래 자리로
        Bukkit.getScheduler().runTaskLater(plugin, () -> end(g, false), 60L);
    }

    private void reward(Player p, boolean win, boolean isMvp, long bonus) {
        UUID id = p.getUniqueId();
        int n = playedToday(id);
        if (!MiniLogic.canReward(n, dailyLimit())) {
            plugin.msg(p, "&7오늘 보상은 다 받았어요 (하루 " + dailyLimit() + "판). 재미로 계속 즐겨 주세요!");
            return;
        }
        today.put(id, n + 1);
        saveDaily();
        long gold = joinGold() + (win ? winGold() : 0) + Math.max(0, bonus);
        if (gold > 0) plugin.economy().deposit(p, gold);
        StringBuilder sb = new StringBuilder("&a보상: &6" + Text.money(gold) + "G");
        if (isMvp && mvpFly() > 0 && plugin.fly() != null) {
            com.ch.play.mail.MailService.give(p, "미니게임 MVP", plugin.fly().coupon(mvpFly() * 60L));
            sb.append(" &b+ 플라이 이용권 ").append(mvpFly()).append("분 (MVP)");
        }
        sb.append(" &8(오늘 ").append(n + 1).append("/").append(dailyLimit()).append("판)");
        plugin.msg(p, sb.toString());
    }

    /** 판 정리 · 모두 돌려보내기 */
    private void end(Game g, boolean now) {
        if (g.task != null) g.task.cancel();
        if (g.fast != null) g.fast.cancel();
        for (Pl pl : g.players.values()) undisguise(g, pl, Bukkit.getPlayer(pl.id));
        g.over = true;
        busy.remove(g.mapKey, g);
        if (g.room != null && g.room.game == g) g.room.game = null;
        for (Pl pl : g.players.values()) {
            byPlayer.remove(pl.id);
            Player p = Bukkit.getPlayer(pl.id);
            if (p == null) continue;
            if (g.bar != null) p.hideBossBar(g.bar);
            restoreIfSaved(p);
        }
        if (now) plugin.getLogger().info("[미니게임] " + g.kind.korean + " 판을 정리했어요.");
        else if (g.room != null && rooms.containsKey(g.room.id)) {
            for (UUID u : g.room.members)
                msg(u, "&b[미니게임] &7방으로 돌아왔어요. 한 판 더 하려면 &f/미니게임");
        }
    }

    private void leaveGame(Player p, boolean quit) {
        Game g = byPlayer.remove(p.getUniqueId());
        if (g == null) return;
        Pl pl = g.players.get(p.getUniqueId());
        if (pl != null) undisguise(g, pl, p);
        g.players.remove(p.getUniqueId());
        if (g.bar != null) p.hideBossBar(g.bar);
        if (!quit) restoreIfSaved(p);
        if (pl != null) for (Pl o : g.players.values()) msg(o.id, "&7[" + g.kind.korean + "] " + pl.name + " 님이 나갔어요.");
        if (g.over) return;
        // 남은 사람이 너무 적으면 끝
        if (g.kind == Kind.SNOW) {
            boolean r = g.players.values().stream().anyMatch(x -> x.team == 1), b = g.players.values().stream().anyMatch(x -> x.team == 2);
            if (!r || !b) finish(g);
        } else if (g.players.values().stream().noneMatch(x -> x.team == 2) && !g.players.isEmpty()) {
            // 술래가 다 나갔으면 숨는 사람 중 한 명을 술래로
            Pl nt = g.players.values().iterator().next();
            nt.team = 2;
            Player np = Bukkit.getPlayer(nt.id);
            if (np != null) {
                gear(np, g, nt);
                np.showTitle(Title.title(Text.c("&c당신이 술래!"), Text.c("&f술래가 나가서 새 술래가 됐어요")));
                msg(nt.id, "&c[숨바꼭질] &f술래가 모두 나가서 당신이 새 술래예요.");
            }
        }
        if (g.players.size() < 2 && !g.over) finish(g);
    }

    // ------------------------------------------------------------------ 막기

    private boolean in(Player p) {
        return byPlayer.containsKey(p.getUniqueId());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDamage(EntityDamageEvent e) {
        if (e.getEntity() instanceof Player p && in(p)) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onFood(FoodLevelChangeEvent e) {
        if (e.getEntity() instanceof Player p && in(p)) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        if (in(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        if (in(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent e) {
        if (in(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent e) {
        if (e.getEntity() instanceof Player p && in(p)) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onInvClick(InventoryClickEvent e) {
        if (e.getWhoClicked() instanceof Player p && in(p)) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onInvDrag(InventoryDragEvent e) {
        if (e.getWhoClicked() instanceof Player p && in(p)) e.setCancelled(true);
    }

    /** 변신 블럭 표시 칸은 들 수 없어요 (들면 다른 사람한테 보여요) */
    @EventHandler(ignoreCancelled = true)
    public void onHeld(org.bukkit.event.player.PlayerItemHeldEvent e) {
        Game g = byPlayer.get(e.getPlayer().getUniqueId());
        if (g == null || g.kind != Kind.TAG) return;
        ItemStack it = e.getPlayer().getInventory().getItem(e.getNewSlot());
        if (it != null && !it.getType().isAir()) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onSwap(PlayerSwapHandItemsEvent e) {
        Player p = e.getPlayer();
        Game g = byPlayer.get(p.getUniqueId());
        if (g == null) return;
        e.setCancelled(true);
        if (g.kind != Kind.TAG || g.over) return;
        Pl pl = g.players.get(p.getUniqueId());
        if (pl == null || pl.team != 1) return;
        long now = System.currentTimeMillis();
        if (p.isSneaking()) {
            // 소리내기: 위치가 들킬 수 있지만 보너스 골드
            if (now < pl.tauntCd) {
                p.sendActionBar(Text.c("&7소리내기는 " + ((pl.tauntCd - now + 999) / 1000) + "초 뒤에 다시 할 수 있어요"));
                return;
            }
            if (now < g.seekAt) {
                p.sendActionBar(Text.c("&7찾는 시간에만 소리낼 수 있어요"));
                return;
            }
            pl.tauntCd = now + 15000;
            pl.taunts++;
            p.getWorld().playSound(p.getLocation(), Sound.ENTITY_CHICKEN_AMBIENT, 0.8f, 1.2f);
            p.getWorld().spawnParticle(org.bukkit.Particle.NOTE, p.getLocation().add(0, 1.2, 0), 3, 0.2, 0.2, 0.2, 1);
            p.sendActionBar(Text.c("&e꼬꼬! &7(소리내기 " + pl.taunts + "번 · 보너스 +" + Text.money(tauntGold() * Math.min(pl.taunts, 5)) + "G)"));
            return;
        }
        if (pl.changes <= 0) {
            p.sendActionBar(Text.c("&7블럭 바꾸기를 다 썼어요"));
            return;
        }
        pl.changes--;
        disguise(g, pl, p, randomBlock(g, pl.disguise));
        p.sendActionBar(Text.c("&a" + Ko.name(pl.disguise.getMaterial()) + "&f(으)로 바꿨어요 &7(남은 " + pl.changes + "번)"));
        p.playSound(p.getLocation(), Sound.ENTITY_ITEM_PICKUP, 0.2f, 1f);
    }

    private long tauntGold() {
        return Math.max(0, plugin.getConfig().getLong("minigame.taunt-gold", 200));
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onInteract(PlayerInteractEvent e) {
        if (!in(e.getPlayer())) return;
        // 눈덩이 던지기만 (블록 · 가구 · 문 등은 못 만져요)
        if (e.getItem() != null && e.getItem().getType() == Material.SNOWBALL
                && (e.getAction().isRightClick())) return;
        if (e.getClickedBlock() != null) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onFlight(PlayerToggleFlightEvent e) {
        if (in(e.getPlayer()) && e.isFlying()) {
            e.setCancelled(true);
            e.getPlayer().setAllowFlight(false);
        }
    }

    /** 게임 중 다른 곳으로 순간이동 막기 (명령어 · 다른 플러그인) */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent e) {
        Game g = byPlayer.get(e.getPlayer().getUniqueId());
        if (g == null || g.over) return;
        if (!g.arena.inside(e.getTo())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent e) {
        Player p = e.getPlayer();
        if (!in(p) || p.hasPermission("chplay.admin")) return;
        String c = e.getMessage().toLowerCase();
        if (c.startsWith("/미니게임") || c.startsWith("/귓속말") || c.startsWith("/msg") || c.startsWith("/w ") || c.startsWith("/tell")
                || c.startsWith("/r ") || c.startsWith("/파티채팅")) return;
        e.setCancelled(true);
        plugin.msg(p, "&b[미니게임] &7게임 중에는 쓸 수 없어요. 나가려면 &f/미니게임 나가기");
    }

    @EventHandler(ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        Game g0 = byPlayer.get(e.getPlayer().getUniqueId());
        if (g0 != null && g0.kind == Kind.TAG && !g0.over && System.currentTimeMillis() < g0.seekAt && e.hasChangedPosition()) {
            Pl pl0 = g0.players.get(e.getPlayer().getUniqueId());
            if (pl0 != null && pl0.team == 2) {
                Location to = e.getFrom().clone();
                to.setYaw(e.getTo().getYaw());
                to.setPitch(e.getTo().getPitch());
                e.setTo(to);
                return;
            }
        }
        if (!e.hasChangedBlock()) return;
        Game g = byPlayer.get(e.getPlayer().getUniqueId());
        if (g == null || g.over) return;
        if (!g.arena.inside(e.getTo())) {
            Pl pl = g.players.get(e.getPlayer().getUniqueId());
            if (pl != null) e.setTo(g.spawn(pl));
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        if (in(p)) {
            Game g = byPlayer.get(p.getUniqueId());
            if (g != null && g.bar != null) p.hideBossBar(g.bar);
            // 가방은 저장 파일에 있어요. 게임 옷 · 눈덩이를 비우고 나가요 (다음 접속 때 돌려줘요)
            p.getInventory().clear();
            leaveGame(p, true);
        }
        leaveRoom(p, false);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline() && !in(p) && cosHidden.remove(p.getUniqueId())) cosmetics(p, false);
            if (p.isOnline() && !in(p) && restoreIfSaved(p))
                plugin.msg(p, "&b[미니게임] &f게임 중에 나가서, 가방과 위치를 원래대로 돌려드렸어요.");
        }, 10L);
    }

    // ------------------------------------------------------------------ 화면

    private static final class Holder implements InventoryHolder {
        Inventory inv;
        Room room; // null = 방 목록
        final Map<Integer, UUID> heads = new HashMap<>();
        final Map<Integer, Integer> roomSlots = new HashMap<>();

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }

    /** /미니게임: 내 방이 있으면 내 방, 없으면 방 목록 */
    public void open(Player p) {
        Room mine = roomOf.get(p.getUniqueId());
        if (mine != null) {
            openRoom(p, mine);
            return;
        }
        Holder h = new Holder();
        Inventory inv = Bukkit.createInventory(h, 54, Text.c("&8미니게임 방 목록"));
        h.inv = inv;
        ItemStack pane = Text.item(Material.BLACK_STAINED_GLASS_PANE, " ", List.of());
        for (int i = 45; i < 54; i++) inv.setItem(i, pane);
        int slot = 0;
        for (Room r : rooms.values()) {
            if (slot >= 45) break;
            boolean canSee = r.open || r.invited.contains(p.getUniqueId());
            if (!canSee) continue;
            Player host = Bukkit.getPlayer(r.host);
            List<String> lore = new ArrayList<>();
            lore.add("&7방장: &f" + (host == null ? "?" : host.getName()));
            lore.add("&7맵: &f" + (r.map.isEmpty() ? "없음" : r.map));
            lore.add("&7인원: &f" + r.members.size() + "/" + maxPlayers());
            lore.add(r.open ? "&a공개" : "&e비공개 &7(초대받음)");
            lore.add("");
            lore.add(r.game != null ? "&c게임 중" : "&a클릭해서 들어가기");
            inv.setItem(slot, Text.item(r.kind.icon, "&b" + r.id + "번 방 &7· &f" + r.kind.korean, lore));
            h.roomSlots.put(slot, r.id);
            slot++;
        }
        if (slot == 0) inv.setItem(22, Text.item(Material.GRAY_DYE, "&7열린 방이 없어요", List.of("&7아래에서 방을 만들어 보세요!")));
        inv.setItem(49, Text.item(Material.EMERALD, "&a방 만들기", List.of("&7눈싸움 · 숨바꼭질 중 골라서 방을 만들어요",
                "&6보상: 참가 " + Text.money(joinGold()) + "G · 승리 +" + Text.money(winGold()) + "G · MVP 플라이 " + mvpFly() + "분",
                "&8오늘 보상 " + playedToday(p.getUniqueId()) + "/" + dailyLimit() + "판")));
        p.openInventory(inv);
    }

    private void openRoom(Player p, Room r) {
        Holder h = new Holder();
        h.room = r;
        boolean host = r.host.equals(p.getUniqueId());
        Inventory inv = Bukkit.createInventory(h, 54, Text.c("&8" + r.id + "번 방 · " + r.kind.korean));
        h.inv = inv;
        ItemStack pane = Text.item(Material.BLACK_STAINED_GLASS_PANE, " ", List.of());
        for (int i = 0; i < 9; i++) inv.setItem(i, pane);
        for (int i = 45; i < 54; i++) inv.setItem(i, pane);
        String hostOnly = host ? "&e클릭해서 바꾸기" : "&8방장만 바꿀 수 있어요";
        inv.setItem(1, Text.item(r.kind.icon, "&b게임: &f" + r.kind.korean, List.of(
                r.kind == Kind.SNOW ? "&7팀을 나눠 눈덩이 싸움 (5분)" : "&7블럭으로 변신해서 숨기 (숨기 30초 + 찾기 4분)", "", hostOnly)));
        List<String> ml = new ArrayList<>();
        List<String> ready = readyMaps(r.kind);
        if (ready.isEmpty()) ml.add("&c준비된 맵이 없어요 (관리자 설정 필요)");
        for (String m : ready) ml.add((m.equals(r.map) ? "&a▶ " : "&7  ") + m + (busy.containsKey(mapKey(r.kind, m)) ? " &c(사용 중)" : ""));
        ml.add("");
        ml.add(hostOnly);
        inv.setItem(3, Text.item(Material.FILLED_MAP, "&b맵: &f" + (r.map.isEmpty() ? "없음" : r.map), ml));
        inv.setItem(5, Text.item(r.open ? Material.LIME_DYE : Material.GRAY_DYE, r.open ? "&a공개 방" : "&e비공개 방",
                List.of(r.open ? "&7전체 채팅에 '참여하기'가 올라가요" : "&7초대한 사람만 들어올 수 있어요", "", hostOnly)));
        inv.setItem(7, Text.item(Material.WRITABLE_BOOK, "&b초대하기", List.of("&7닉네임을 입력해서 초대해요", "&8/미니게임 초대 <닉>",
                "", host ? "&e클릭해서 초대" : "&8방장만 초대할 수 있어요")));
        int slot = 9;
        for (UUID u : r.members) {
            if (slot >= 45) break;
            Player m = Bukkit.getPlayer(u);
            String name = m == null ? "?" : m.getName();
            ItemStack head = new ItemStack(Material.PLAYER_HEAD);
            org.bukkit.inventory.meta.SkullMeta sm = (org.bukkit.inventory.meta.SkullMeta) head.getItemMeta();
            if (m != null) sm.setOwningPlayer(m);
            sm.displayName(Text.c((u.equals(r.host) ? "&6★ " : "&f") + name));
            List<net.kyori.adventure.text.Component> lo = new ArrayList<>();
            lo.add(Text.c(u.equals(r.host) ? "&6방장" : "&7참가자"));
            if (host && !u.equals(r.host) && r.game == null) lo.add(Text.c("&c클릭해서 내보내기"));
            sm.lore(lo);
            head.setItemMeta(sm);
            inv.setItem(slot, head);
            h.heads.put(slot, u);
            slot++;
        }
        if (r.game != null) inv.setItem(49, Text.item(Material.CLOCK, "&e게임 중...", List.of("&7끝나면 이 방으로 돌아와요")));
        else if (host) inv.setItem(49, Text.item(Material.LIME_CONCRETE, "&a&l시작", List.of("&7" + minPlayers() + "명 이상이면 시작할 수 있어요",
                "&7지금 " + r.members.size() + "명")));
        else inv.setItem(49, Text.item(Material.YELLOW_CONCRETE, "&e방장이 시작하기를 기다리는 중", List.of("&7지금 " + r.members.size() + "명")));
        if (r.open && host) inv.setItem(47, Text.item(Material.BELL, "&b다시 홍보하기", List.of("&7전체 채팅에 참여 메시지를 다시 올려요", "&830초마다")));
        inv.setItem(51, Text.item(Material.BARRIER, "&c방 나가기", List.of()));
        p.openInventory(inv);
    }

    private void refreshRoomViews(Room r) {
        for (UUID u : r.members) {
            Player p = Bukkit.getPlayer(u);
            if (p != null && p.getOpenInventory().getTopInventory().getHolder() instanceof Holder h && h.room == r) openRoom(p, r);
        }
    }

    @EventHandler
    public void onGuiClick(InventoryClickEvent e) {
        if (!(e.getInventory().getHolder() instanceof Holder h)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p) || e.getClickedInventory() != e.getInventory()) return;
        int slot = e.getRawSlot();
        p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 0.2f, 1f);
        if (h.room == null) {
            if (slot == 49) createRoom(p);
            else if (h.roomSlots.containsKey(slot)) joinRoom(p, h.roomSlots.get(slot));
            return;
        }
        Room r = h.room;
        if (!rooms.containsKey(r.id) || !r.members.contains(p.getUniqueId())) {
            p.closeInventory();
            return;
        }
        boolean host = r.host.equals(p.getUniqueId());
        switch (slot) {
            case 1 -> {
                if (!host || r.game != null) return;
                r.kind = r.kind == Kind.SNOW ? Kind.TAG : Kind.SNOW;
                List<String> ms = readyMaps(r.kind);
                r.map = ms.isEmpty() ? "" : ms.get(0);
                refreshRoomViews(r);
            }
            case 3 -> {
                if (!host || r.game != null) return;
                List<String> ms = readyMaps(r.kind);
                if (ms.isEmpty()) return;
                int i = ms.indexOf(r.map);
                r.map = ms.get((i + 1) % ms.size());
                refreshRoomViews(r);
            }
            case 5 -> {
                if (!host) return;
                r.open = !r.open;
                if (r.open) advertise(r, true);
                refreshRoomViews(r);
            }
            case 7 -> {
                if (!host) return;
                plugin.chat().ask(p, "&b[미니게임] &f초대할 사람의 닉네임을 입력하세요.", name -> invite(p, name.trim()),
                        () -> { if (rooms.containsKey(r.id) && r.members.contains(p.getUniqueId())) openRoom(p, r); });
            }
            case 47 -> {
                if (host) advertise(r, false);
            }
            case 49 -> {
                if (host) startRoom(p, r);
            }
            case 51 -> {
                leaveRoom(p, true);
                p.closeInventory();
            }
            default -> {
                UUID t = h.heads.get(slot);
                if (t != null && host) kick(p, r, t);
            }
        }
    }

    @EventHandler
    public void onGuiDrag(InventoryDragEvent e) {
        if (e.getInventory().getHolder() instanceof Holder) e.setCancelled(true);
    }

    // ------------------------------------------------------------------ 명령어

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (cmd.getName().equals("미니게임관리")) return admin(s, a);
        if (!(s instanceof Player p)) return true;
        String sub = a.length > 0 ? a[0] : "";
        switch (sub) {
            case "나가기" -> {
                if (in(p)) {
                    leaveGame(p, false);
                    plugin.msg(p, "&b[미니게임] &7게임에서 나왔어요. 보상은 없어요.");
                } else leaveRoom(p, true);
            }
            case "참여" -> {
                try {
                    joinRoom(p, Integer.parseInt(a[1]));
                } catch (RuntimeException ex) {
                    plugin.msg(p, "&7/미니게임 참여 <방 번호>");
                }
            }
            case "초대" -> {
                if (a.length < 2) plugin.msg(p, "&7/미니게임 초대 <닉네임>");
                else invite(p, a[1]);
            }
            case "만들기" -> createRoom(p);
            default -> open(p);
        }
        return true;
    }

    private boolean admin(CommandSender s, String[] a) {
        if (!s.hasPermission("chplay.admin")) {
            plugin.msg(s, "&c권한이 없어요.");
            return true;
        }
        Kind k = a.length > 0 ? Kind.of(a[0]) : null;
        if (k == null) {
            plugin.msg(s, "&b[미니게임 관리] &7맵은 게임마다 여러 개 만들 수 있어요");
            plugin.msg(s, "&7/미니게임관리 눈싸움 <맵이름> <빨강시작|파랑시작|범위1|범위2|정보|삭제>");
            plugin.msg(s, "&7/미니게임관리 숨바꼭질 <맵이름> <숨는사람시작|술래시작|범위1|범위2|정보|삭제>");
            plugin.msg(s, "&7/미니게임관리 <게임> 목록 &8- 맵 목록");
            plugin.msg(s, "&8범위1 · 범위2 = 경기장 양쪽 끝 모서리 (밖으로 나가면 시작 위치로 돌아와요)");
            return true;
        }
        LinkedHashMap<String, Arena> ms = maps.get(k);
        if (a.length < 2 || a[1].equals("목록")) {
            plugin.msg(s, "&b[" + k.korean + " 맵] &7" + ms.size() + "개");
            for (Map.Entry<String, Arena> e : ms.entrySet())
                plugin.msg(s, "&7- &f" + e.getKey() + " " + (e.getValue().ready() ? "&a준비 완료" : "&c설정 중")
                        + (busy.containsKey(mapKey(k, e.getKey())) ? " &e(게임 중)" : ""));
            return true;
        }
        String name = a[1];
        if (name.contains(".") || name.contains(":") || name.length() > 16) {
            plugin.msg(s, "&c맵 이름은 16자 이하, 점(.)과 콜론(:) 없이 정해 주세요.");
            return true;
        }
        String sub = a.length > 2 ? a[2] : "정보";
        Player p = s instanceof Player pp ? pp : null;
        if (sub.equals("삭제")) {
            if (busy.containsKey(mapKey(k, name))) plugin.msg(s, "&c지금 게임 중인 맵이에요.");
            else if (ms.remove(name) != null) {
                saveArenas();
                for (Room r : rooms.values()) if (r.kind == k && r.map.equals(name)) r.map = "";
                plugin.msg(s, "&a" + k.korean + " 맵 " + name + " 을(를) 지웠어요.");
            } else plugin.msg(s, "&c그런 맵이 없어요.");
            return true;
        }
        Arena ar = ms.get(name);
        boolean isNew = ar == null;
        if (ar == null) ar = new Arena();
        switch (sub) {
            case "빨강시작", "도망자시작", "숨는사람시작" -> {
                if (p == null) return true;
                ar.a = p.getLocation();
                plugin.msg(s, "&a" + k.korean + " [" + name + "] " + sub + " 위치를 여기로 정했어요.");
            }
            case "파랑시작", "술래시작" -> {
                if (p == null) return true;
                ar.b = p.getLocation();
                plugin.msg(s, "&a" + k.korean + " [" + name + "] " + sub + " 위치를 여기로 정했어요.");
            }
            case "범위1" -> {
                if (p == null) return true;
                ar.min = p.getLocation().getBlock().getLocation();
                plugin.msg(s, "&a" + k.korean + " [" + name + "] 모서리 1을 여기로 정했어요.");
            }
            case "범위2" -> {
                if (p == null) return true;
                ar.max = p.getLocation().getBlock().getLocation();
                plugin.msg(s, "&a" + k.korean + " [" + name + "] 모서리 2를 여기로 정했어요.");
            }
            default -> {
                if (isNew) {
                    plugin.msg(s, "&c그런 맵이 없어요. &7위치를 하나 정하면 새 맵이 만들어져요.");
                    return true;
                }
                plugin.msg(s, "&b[" + k.korean + " 맵: " + name + "]");
                String[] nm = k == Kind.SNOW ? new String[]{"빨강시작", "파랑시작"} : new String[]{"숨는사람시작", "술래시작"};
                plugin.msg(s, "&7" + nm[0] + ": " + loc(ar.a) + " &7· " + nm[1] + ": " + loc(ar.b));
                plugin.msg(s, "&7범위: " + loc(ar.min) + " &7~ " + loc(ar.max));
                if (ar.ready() && (!ar.inside(ar.a) || !ar.inside(ar.b))) plugin.msg(s, "&c시작 위치가 범위 밖에 있어요! 범위를 다시 정해 주세요.");
                plugin.msg(s, ar.ready() ? "&a준비 완료" : "&c아직 준비 안 됨 (위치 4개를 모두 정해 주세요)");
                return true;
            }
        }
        ms.put(name, ar);
        saveArenas();
        if (ar.ready()) plugin.msg(s, ar.inside(ar.a) && ar.inside(ar.b) ? "&a이 맵은 준비 완료예요!" : "&c시작 위치가 범위 밖에 있어요! 확인해 주세요.");
        return true;
    }

    private static String loc(Location l) {
        return l == null || l.getWorld() == null ? "&c없음" : "&f" + l.getWorld().getName() + " " + l.getBlockX() + ", " + l.getBlockY() + ", " + l.getBlockZ();
    }

    private void msg(UUID id, String s) {
        Player p = Bukkit.getPlayer(id);
        if (p != null) plugin.msg(p, s);
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        List<String> out = new ArrayList<>();
        if (cmd.getName().equals("미니게임")) {
            if (a.length == 1) out.addAll(List.of("만들기", "초대", "참여", "나가기"));
            else if (a.length == 2 && a[0].equals("초대")) for (Player p : Bukkit.getOnlinePlayers()) out.add(p.getName());
        } else if (s.hasPermission("chplay.admin")) {
            Kind k = a.length > 0 ? Kind.of(a[0]) : null;
            if (a.length == 1) out.addAll(List.of("눈싸움", "숨바꼭질"));
            else if (a.length == 2 && k != null) {
                out.add("목록");
                out.addAll(maps.get(k).keySet());
            } else if (a.length == 3 && k != null) {
                if (k == Kind.SNOW) out.addAll(List.of("빨강시작", "파랑시작", "범위1", "범위2", "정보", "삭제"));
                else out.addAll(List.of("숨는사람시작", "술래시작", "범위1", "범위2", "정보", "삭제"));
            }
        }
        String cur = a.length == 0 ? "" : a[a.length - 1];
        out.removeIf(o -> !o.startsWith(cur));
        return out;
    }
}
