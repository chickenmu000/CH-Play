package com.ch.play.land;

import com.ch.play.CHPlay;
import com.ch.play.Text;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;

import java.util.*;

/**
 * 마을: 하늘 월드(village.world)에 마을마다 size x size 평지 섬을 spacing 간격으로 만들어요.
 *   지면(ground-y)은 못 부수고, 지면에서 height 칸 위까지만 쌓아요.
 *   촌장 + 주민(초대). 주민 · 방문자 권한은 Perm.
 */
public final class VillageService {

    private record Invite(int plot, UUID from, long until) {}

    private final CHPlay plugin;
    private final Map<UUID, Invite> invites = new HashMap<>();

    public VillageService(CHPlay plugin) {
        this.plugin = plugin;
    }

    private FileConfigurationView cfg() { return new FileConfigurationView(plugin); }

    /** config.yml village.* */
    private static final class FileConfigurationView {
        final String world;
        final int size, spacing, ground, height, maxMembers;
        final Material top;

        FileConfigurationView(CHPlay plugin) {
            var c = plugin.getConfig();
            world = c.getString("village.world", "town");
            size = Math.max(16, c.getInt("village.size", 100));
            spacing = Math.max(size + 32, c.getInt("village.spacing", 1000));
            ground = c.getInt("village.ground-y", 64);
            height = c.getInt("village.max-height", 0);
            maxMembers = Math.max(1, c.getInt("village.max-members", 10));
            Material m = Material.matchMaterial(c.getString("village.top-block", "GRASS_BLOCK"));
            top = m != null && m.isBlock() ? m : Material.GRASS_BLOCK;
        }
    }

    public String worldName() { return cfg().world; }
    public int groundY() { return cfg().ground; }

    /** 마을 월드 (없으면 하늘 월드로 만들어요) */
    public World world() {
        String name = worldName();
        World w = Bukkit.getWorld(name);
        if (w != null) return w;
        w = new WorldCreator(name).generator(generator()).environment(World.Environment.NORMAL)
                .generateStructures(false).createWorld();
        if (w != null) {
            w.setGameRule(GameRule.DO_MOB_SPAWNING, false);
            w.setGameRule(GameRule.DO_FIRE_TICK, false);
            w.setGameRule(GameRule.MOB_GRIEFING, false);
            w.setSpawnLocation(0, groundY() + 1, 0);
        }
        return w;
    }

    /** 마을 월드 생성기 (config 값으로) */
    public VoidGenerator generator() {
        FileConfigurationView c = cfg();
        return new VoidGenerator(c.size, c.spacing, c.ground, c.top);
    }

    public boolean isVillageWorld(World w) {
        return w != null && w.getName().equals(worldName());
    }

    // ------------------------------------------------------------------ 찾기

    public List<Plot> all() {
        List<Plot> out = new ArrayList<>();
        for (Plot p : plugin.plots().all()) if (p.village) out.add(p);
        out.sort(Comparator.comparingLong(p -> p.created));
        return out;
    }

    /** 이 사람이 촌장이거나 주민인 마을 */
    public Plot of(UUID id) {
        for (Plot p : plugin.plots().all()) if (p.village && p.member(id)) return p;
        return null;
    }

    public Plot byName(String name) {
        for (Plot p : plugin.plots().all()) if (p.village && p.name.equalsIgnoreCase(name)) return p;
        return null;
    }

    public Plot at(Location l) {
        Plot p = plugin.plots().at(l);
        return p != null && p.village ? p : null;
    }

    public Location spawn(Plot v) {
        if (v.home != null && v.home.getWorld() != null) return v.home.clone();
        World w = Bukkit.getWorld(v.world);
        if (w == null) return null;
        return new Location(w, (v.minX + v.maxX + 1) / 2.0, (v.floor == null ? groundY() : v.floor) + 1, (v.minZ + v.maxZ + 1) / 2.0);
    }

    // ------------------------------------------------------------------ 만들기

    public static String checkName(String name) {
        if (name.length() < 2 || name.length() > 16) return "마을 이름은 2~16글자예요.";
        if (!name.matches("[0-9A-Za-z가-힣_ -]+")) return "마을 이름에는 한글 · 영어 · 숫자 · _ 만 쓸 수 있어요.";
        return null;
    }

    public void create(Player p, String name) {
        name = name.trim();
        String bad = checkName(name);
        if (bad != null) {
            plugin.msg(p, "&c" + bad);
            return;
        }
        if (of(p.getUniqueId()) != null) {
            plugin.msg(p, "&c이미 마을이 있어요. &7(/마을 이동)");
            return;
        }
        if (byName(name) != null) {
            plugin.msg(p, "&c같은 이름의 마을이 있어요.");
            return;
        }
        World w = world();
        if (w == null) {
            plugin.msg(p, "&c마을 월드를 만들지 못했어요. 관리자에게 알려 주세요.");
            return;
        }
        FileConfigurationView c = cfg();
        PlotManager pm = plugin.plots();
        int n = pm.villageNext;
        int x1, z1;
        while (true) {
            int gx = n % 50, gz = n / 50;
            int cx = gx * c.spacing, cz = gz * c.spacing;
            x1 = cx - c.size / 2;
            z1 = cz - c.size / 2;
            if (!pm.overlaps(w.getName(), x1, z1, x1 + c.size - 1, z1 + c.size - 1)) break;
            n++;
        }
        pm.villageNext = n + 1;
        Plot v = pm.create(w.getName(), x1, z1, x1 + c.size - 1, z1 + c.size - 1, 0);
        v.village = true;
        v.name = name;
        v.owner = p.getUniqueId();
        v.ownerName = p.getName();
        v.floor = c.ground;
        v.height = c.height > 0 ? c.height : null;
        v.visitor = EnumSet.of(Perm.DOOR);
        v.created = System.currentTimeMillis();
        pm.save();
        plugin.msg(p, "&a마을 &f" + name + " &a을(를) 만드는 중이에요...");
        Plot made = v;
        Location s = spawn(made);
        if (s == null) return;
        Runnable arrive = () -> {
            if (!p.isOnline()) return;
            p.teleportAsync(s).thenRun(() -> {
                p.showTitle(net.kyori.adventure.title.Title.title(Text.c("&a" + made.name), Text.c("&f마을이 생겼어요!")));
                plugin.msg(p, "&7초대: &f/마을 초대 <닉> &7· 권한: &f/마을 &7· 다른 마을: &f/마을목록");
            });
        };
        if (w.getGenerator() instanceof VoidGenerator) {
            // 섬은 월드 생성기가 청크를 만들 때 같이 생겨요 (메인 스레드 밖)
            w.getChunkAtAsync(s.getBlockX() >> 4, s.getBlockZ() >> 4).thenRun(arrive);
        } else {
            // 다른 생성기로 만든 월드(이미 있던 town 등): 섬을 직접 깔아요 (한 틱에 청크 하나씩)
            buildPlatform(w, made, c, arrive);
        }
    }

    private void buildPlatform(World w, Plot v, FileConfigurationView c, Runnable done) {
        List<int[]> chunks = new ArrayList<>();
        for (int cx = v.minX >> 4; cx <= v.maxX >> 4; cx++)
            for (int cz = v.minZ >> 4; cz <= v.maxZ >> 4; cz++) chunks.add(new int[]{cx, cz});
        Iterator<int[]> it = chunks.iterator();
        Runnable[] step = new Runnable[1];
        step[0] = () -> {
            if (!it.hasNext()) {
                done.run();
                return;
            }
            int[] ch = it.next();
            w.getChunkAtAsync(ch[0], ch[1]).thenAccept(chunk -> {
                int bx0 = Math.max(v.minX, ch[0] << 4), bx1 = Math.min(v.maxX, (ch[0] << 4) + 15);
                int bz0 = Math.max(v.minZ, ch[1] << 4), bz1 = Math.min(v.maxZ, (ch[1] << 4) + 15);
                for (int x = bx0; x <= bx1; x++) {
                    for (int z = bz0; z <= bz1; z++) {
                        w.getBlockAt(x, c.ground - 3, z).setType(Material.BEDROCK, false);
                        w.getBlockAt(x, c.ground - 2, z).setType(Material.DIRT, false);
                        w.getBlockAt(x, c.ground - 1, z).setType(Material.DIRT, false);
                        w.getBlockAt(x, c.ground, z).setType(c.top, false);
                    }
                }
                Bukkit.getScheduler().runTask(plugin, step[0]);
            });
        };
        step[0].run();
    }

    // ------------------------------------------------------------------ 주민

    public int maxMembers() { return cfg().maxMembers; }

    public void invite(Player owner, String targetName) {
        Plot v = of(owner.getUniqueId());
        if (v == null || !owner.getUniqueId().equals(v.owner)) {
            plugin.msg(owner, "&c촌장만 초대할 수 있어요.");
            return;
        }
        Player t = Bukkit.getPlayerExact(targetName);
        if (t == null) {
            plugin.msg(owner, "&c접속 중인 플레이어가 아니에요.");
            return;
        }
        if (t == owner) return;
        if (v.trusted.size() >= maxMembers()) {
            plugin.msg(owner, "&c주민은 " + maxMembers() + "명까지예요.");
            return;
        }
        if (of(t.getUniqueId()) != null) {
            plugin.msg(owner, "&c" + t.getName() + "님은 이미 다른 마을에 있어요.");
            return;
        }
        invites.put(t.getUniqueId(), new Invite(v.id, owner.getUniqueId(), System.currentTimeMillis() + 60_000));
        plugin.msg(owner, "&a" + t.getName() + "님을 초대했어요. &7(1분 안에 수락)");
        plugin.msg(t, "&e" + owner.getName() + "&f님이 &a" + v.name + " &f마을로 초대했어요. &a/마을 수락 &7또는 &c/마을 거절");
        t.playSound(t.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.7f, 1.4f);
    }

    public void accept(Player p, boolean yes) {
        Invite inv = invites.remove(p.getUniqueId());
        if (inv == null || System.currentTimeMillis() > inv.until()) {
            plugin.msg(p, "&7받은 초대가 없어요.");
            return;
        }
        Plot v = plugin.plots().get(inv.plot());
        if (v == null || !v.village) return;
        Player from = Bukkit.getPlayer(inv.from());
        if (!yes) {
            plugin.msg(p, "&7초대를 거절했어요.");
            if (from != null) plugin.msg(from, "&7" + p.getName() + "님이 초대를 거절했어요.");
            return;
        }
        if (of(p.getUniqueId()) != null) {
            plugin.msg(p, "&c이미 다른 마을에 있어요.");
            return;
        }
        if (v.trusted.size() >= maxMembers()) {
            plugin.msg(p, "&c마을 주민이 꽉 찼어요.");
            return;
        }
        v.trusted.add(p.getUniqueId());
        v.permsOf(p.getUniqueId());
        plugin.plots().save();
        plugin.msg(p, "&a" + v.name + " 마을 주민이 됐어요! &7(/마을 이동)");
        if (from != null) plugin.msg(from, "&a" + p.getName() + "님이 마을에 들어왔어요.");
    }

    public void kick(Player owner, String targetName) {
        Plot v = of(owner.getUniqueId());
        if (v == null || !owner.getUniqueId().equals(v.owner)) {
            plugin.msg(owner, "&c촌장만 추방할 수 있어요.");
            return;
        }
        UUID target = null;
        for (UUID u : v.trusted) {
            String n = Bukkit.getOfflinePlayer(u).getName();
            if (n != null && n.equalsIgnoreCase(targetName)) target = u;
        }
        if (target == null) {
            plugin.msg(owner, "&c우리 마을 주민이 아니에요.");
            return;
        }
        removeMember(v, target);
        plugin.msg(owner, "&7" + targetName + "님을 추방했어요.");
        Player t = Bukkit.getPlayer(target);
        if (t != null) plugin.msg(t, "&c" + v.name + " 마을에서 추방됐어요.");
    }

    public void removeMember(Plot v, UUID id) {
        v.trusted.remove(id);
        v.perms.remove(id);
        plugin.plots().save();
    }

    public void leave(Player p) {
        Plot v = of(p.getUniqueId());
        if (v == null) {
            plugin.msg(p, "&7마을이 없어요.");
            return;
        }
        if (p.getUniqueId().equals(v.owner)) {
            plugin.msg(p, "&c촌장은 나갈 수 없어요. &7(/마을 삭제)");
            return;
        }
        removeMember(v, p.getUniqueId());
        plugin.msg(p, "&7" + v.name + " 마을에서 나왔어요.");
    }

    /** 마을 지우기: 안에 있는 사람은 기본 월드로 보내요. 블록은 남고, 그 자리는 다시 안 써요. */
    public void delete(Plot v) {
        World main = Bukkit.getWorlds().get(0);
        for (Player p : Bukkit.getOnlinePlayers()) if (v.contains(p.getLocation())) p.teleport(main.getSpawnLocation());
        plugin.plots().remove(v);
        plugin.plots().save();
    }

    public boolean visit(Player p, Plot v) {
        if (!v.open && !v.member(p.getUniqueId()) && !p.hasPermission("chplay.admin")) {
            plugin.msg(p, "&c" + v.name + " 마을은 방문을 막아 뒀어요.");
            return false;
        }
        Location s = spawn(v);
        if (s == null) return false;
        p.teleportAsync(s);
        return true;
    }

    // ------------------------------------------------------------------ 좋아요

    private static final java.time.ZoneId KST = java.time.ZoneId.of("Asia/Seoul");
    /** 오늘 누른 좋아요: 플레이어 → 마을 id */
    private final Map<UUID, Set<Integer>> likedToday = new HashMap<>();
    private String likeDay = "";

    public static String weekKey() {
        java.time.LocalDate d = java.time.LocalDate.now(KST);
        return d.getYear() + "-W" + d.get(java.time.temporal.IsoFields.WEEK_OF_WEEK_BASED_YEAR);
    }

    /** 이번 주 좋아요 (주가 바뀌었으면 0) */
    public int weekLikes(Plot v) {
        return weekKey().equals(v.week) ? v.weekLikes : 0;
    }

    public boolean likedToday(UUID player, Plot v) {
        String d = java.time.LocalDate.now(KST).toString();
        if (!d.equals(likeDay)) {
            likeDay = d;
            likedToday.clear();
        }
        return likedToday.getOrDefault(player, Set.of()).contains(v.id);
    }

    /** 좋아요 누르기 (마을마다 하루 한 번, 내 마을은 안 돼요) */
    public void like(Player p, Plot v) {
        if (v.member(p.getUniqueId())) {
            p.sendActionBar(Text.c("&7우리 마을에는 좋아요를 누를 수 없어요."));
            return;
        }
        if (likedToday(p.getUniqueId(), v)) {
            p.sendActionBar(Text.c("&7오늘은 이미 좋아요를 눌렀어요. &8(내일 다시)"));
            return;
        }
        likedToday.computeIfAbsent(p.getUniqueId(), k -> new HashSet<>()).add(v.id);
        String wk = weekKey();
        if (!wk.equals(v.week)) {
            v.week = wk;
            v.weekLikes = 0;
        }
        v.likes++;
        v.weekLikes++;
        plugin.plots().save();
        p.playSound(p.getLocation(), org.bukkit.Sound.ENTITY_PLAYER_LEVELUP, 0.2f, 1.8f);
        p.getWorld().spawnParticle(org.bukkit.Particle.HEART, p.getLocation().add(0, 2.2, 0), 5, 0.4, 0.2, 0.4, 0);
        plugin.msg(p, "&d♥ &f" + v.name + " &7마을에 좋아요를 눌렀어요! &8(이번 주 " + v.weekLikes + "개)");
        plugin.daily().progress(p, "like", 1);
        Player owner = Bukkit.getPlayer(v.owner);
        if (owner != null) plugin.msg(owner, "&d♥ &f" + p.getName() + "&7 님이 우리 마을에 좋아요를 눌렀어요!");
    }
}
