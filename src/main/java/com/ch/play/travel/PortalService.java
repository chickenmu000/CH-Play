package com.ch.play.travel;

import com.ch.play.CHPlay;
import com.ch.play.Net;
import com.ch.play.Text;
import com.ch.play.land.Plot;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

import java.io.File;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 스폰 포탈: 영역 안에 들어가면 이동 화면
 *  - 야생: 랜덤 이동 (스폰에서 min~max 칸) · 마지막 위치
 *  - 마을: 내 마을 집
 *  관리: /포탈관리 위치1 · 위치2 · 확인 · 삭제 · 리로드   (설정: portal.yml)
 *  모드 화면: portal|열기|마지막있음|마지막설명|마을이름|랜덤쿨초|야생월드|같이갈파티원수
 *  클라: portal_random · portal_last (뒤에 |party 면 파티원과 함께) · portal_town · portal_close
 *  파티장이 "파티원과 함께" 로 야생에 가면 파티원에게 [수락]/[거절] (30초, 레이드 중 제외) → 수락하면 파티장 도착 자리로
 */
public final class PortalService implements Listener, CommandExecutor, TabCompleter {

    private final CHPlay plugin;
    private final File file, lastFile;
    private YamlConfiguration cfg;
    private String world;
    private int[] min, max;
    /** 영역 안에 있는 사람 (나갔다 다시 들어와야 또 열려요) */
    private final Set<UUID> inside = new HashSet<>();
    private final Map<UUID, Location> last = new HashMap<>();
    private final Map<UUID, Long> randomAt = new HashMap<>();
    private final Set<UUID> busy = new HashSet<>();
    private final Map<UUID, Location> pos1 = new HashMap<>(), pos2 = new HashMap<>();
    private boolean lastDirty;
    /** 함께 가기 초대받은 파티원 → (파티장 도착 자리, 파티장, 시각) */
    private final Map<UUID, Location> follow = new HashMap<>();
    private final Map<UUID, UUID> followLeader = new HashMap<>();
    private final Map<UUID, Long> followAt = new HashMap<>();

    public PortalService(CHPlay plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "portal.yml");
        this.lastFile = new File(plugin.getDataFolder(), "portal_last.yml");
        load();
        loadLast();
        Bukkit.getScheduler().runTaskTimer(plugin, this::saveLast, 20 * 60, 20 * 60);
    }

    // ------------------------------------------------------------------ 설정

    private void load() {
        if (!file.exists()) {
            YamlConfiguration y = new YamlConfiguration();
            y.set("wild-worlds", List.of("adventure", "adventure_nether", "adventure_the_end"));
            y.set("random.world", "adventure");
            y.set("random.min", 500);
            y.set("random.max", 3000);
            y.set("random.cooldown-seconds", 30);
            y.set("open-cooldown-seconds", 2);
            y.setComments("wild-worlds", List.of("마지막 위치를 기억할 야생 월드들"));
            y.setComments("random", List.of("야생 랜덤 이동: 그 월드 스폰에서 min~max 칸"));
            try {
                plugin.getDataFolder().mkdirs();
                y.save(file);
            } catch (Exception ignored) {
            }
        }
        cfg = YamlConfiguration.loadConfiguration(file);
        world = cfg.getString("area.world", null);
        List<Integer> a = cfg.getIntegerList("area.min"), b = cfg.getIntegerList("area.max");
        min = a.size() == 3 ? new int[]{a.get(0), a.get(1), a.get(2)} : null;
        max = b.size() == 3 ? new int[]{b.get(0), b.get(1), b.get(2)} : null;
    }

    private void saveArea() {
        cfg.set("area.world", world);
        cfg.set("area.min", min == null ? null : List.of(min[0], min[1], min[2]));
        cfg.set("area.max", max == null ? null : List.of(max[0], max[1], max[2]));
        try {
            cfg.save(file);
        } catch (Exception e) {
            plugin.getLogger().warning("portal.yml 저장 실패: " + e.getMessage());
        }
    }

    private List<String> wildWorlds() {
        return cfg.getStringList("wild-worlds");
    }

    private boolean inArea(Location l) {
        if (world == null || min == null || max == null || l.getWorld() == null || !l.getWorld().getName().equals(world)) return false;
        int x = l.getBlockX(), y = l.getBlockY(), z = l.getBlockZ();
        return x >= min[0] && x <= max[0] && y >= min[1] && y <= max[1] && z >= min[2] && z <= max[2];
    }

    // ------------------------------------------------------------------ 마지막 위치

    private void loadLast() {
        YamlConfiguration y = YamlConfiguration.loadConfiguration(lastFile);
        for (String k : y.getKeys(false)) {
            try {
                Location l = y.getLocation(k);
                if (l != null) last.put(UUID.fromString(k), l);
            } catch (Exception ignored) {
            }
        }
    }

    public void saveLast() {
        if (!lastDirty) return;
        lastDirty = false;
        YamlConfiguration y = new YamlConfiguration();
        for (Map.Entry<UUID, Location> e : last.entrySet()) y.set(e.getKey().toString(), e.getValue());
        try {
            y.save(lastFile);
        } catch (Exception e) {
            plugin.getLogger().warning("portal_last.yml 저장 실패: " + e.getMessage());
        }
    }

    private boolean wild(World w) {
        return w != null && wildWorlds().contains(w.getName());
    }

    private void remember(Player p, Location l) {
        if (l == null || !wild(l.getWorld())) return;
        last.put(p.getUniqueId(), l.clone());
        lastDirty = true;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent e) {
        // 야생에서 다른 월드로 나갈 때 그 자리를 기억해요
        if (e.getTo() == null || e.getFrom().getWorld() == e.getTo().getWorld()) return;
        if (wild(e.getFrom().getWorld()) && !wild(e.getTo().getWorld())) remember(e.getPlayer(), e.getFrom());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        remember(e.getPlayer(), e.getPlayer().getLocation());
        inside.remove(e.getPlayer().getUniqueId());
        busy.remove(e.getPlayer().getUniqueId());
        follow.remove(e.getPlayer().getUniqueId());
        followLeader.remove(e.getPlayer().getUniqueId());
        followAt.remove(e.getPlayer().getUniqueId());
    }

    // ------------------------------------------------------------------ 영역 들어가기

    private final Map<UUID, Long> closedAt = new HashMap<>();

    @EventHandler(ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        if (e.getTo() == null) return;
        if (e.getFrom().getBlockX() == e.getTo().getBlockX() && e.getFrom().getBlockY() == e.getTo().getBlockY()
                && e.getFrom().getBlockZ() == e.getTo().getBlockZ()) return;
        Player p = e.getPlayer();
        boolean in = inArea(e.getTo());
        if (!in) {
            inside.remove(p.getUniqueId());
            return;
        }
        if (!inside.add(p.getUniqueId())) return; // 이미 안에 있었어요
        long cd = cfg.getLong("open-cooldown-seconds", 2) * 1000L;
        Long c = closedAt.get(p.getUniqueId());
        if (c != null && System.currentTimeMillis() - c < cd) return;
        open(p);
    }

    /** 포탈 안에서 지옥문 · 엔드 이동은 막아요 (꾸미기용 지옥문 OK) */
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onPortal(PlayerPortalEvent e) {
        if (inArea(e.getFrom())) e.setCancelled(true);
    }

    // ------------------------------------------------------------------ 화면

    public void open(Player p) {
        Location l = last.get(p.getUniqueId());
        Plot v = plugin.villages() == null ? null : plugin.villages().of(p.getUniqueId());
        long cdLeft = randomLeft(p);
        p.playSound(p.getLocation(), Sound.BLOCK_PORTAL_TRIGGER, 0.2f, 1.6f);
        if (Net.modded(p)) {
            Net.send(p, String.join("|", "portal", "1",
                    l == null ? "0" : "1",
                    l == null ? "" : clean(where(l)),
                    v == null ? "" : clean(v.name),
                    String.valueOf(cdLeft),
                    clean(cfg.getString("random.world", "adventure")),
                    String.valueOf(mates(p).size())));
            return;
        }
        p.openInventory(new Gui(p, l, v, cdLeft, mates(p).size()).inv);
    }

    private static String clean(String s) {
        return s == null ? "" : s.replace("|", "/");
    }

    private static String where(Location l) {
        return (l.getWorld() == null ? "?" : l.getWorld().getName()) + " " + l.getBlockX() + ", " + l.getBlockY() + ", " + l.getBlockZ();
    }

    private long randomLeft(Player p) {
        Long at = randomAt.get(p.getUniqueId());
        if (at == null) return 0;
        long left = cfg.getLong("random.cooldown-seconds", 30) * 1000L - (System.currentTimeMillis() - at);
        return Math.max(0, (left + 999) / 1000);
    }

    private final class Gui implements InventoryHolder {
        final Inventory inv;
        Gui(Player p, Location l, Plot v, long cd, int mates) {
            inv = Bukkit.createInventory(this, 27, Text.c("&5✦ 차원 포탈 ✦"));
            ItemStack glass = Text.item(Material.PURPLE_STAINED_GLASS_PANE, " ", List.of());
            for (int i = 0; i < 27; i++) inv.setItem(i, glass);
            inv.setItem(10, Text.item(Material.GRASS_BLOCK, "&a야생 · 랜덤 이동", List.of(
                    "&7야생 아무 곳으로 떠나요",
                    "&8스폰에서 " + cfg.getInt("random.min", 500) + "~" + cfg.getInt("random.max", 3000) + "칸",
                    cd > 0 ? "&c" + cd + "초 뒤에 다시 쓸 수 있어요" : "&e클릭해서 이동",
                    mates > 0 ? "&d쉬프트 클릭: 파티원과 함께 (" + mates + "명)" : "")));
            inv.setItem(12, l == null
                    ? Text.item(Material.GRAY_DYE, "&7야생 · 마지막 위치", List.of("&8아직 기록이 없어요"))
                    : Text.item(Material.RECOVERY_COMPASS, "&b야생 · 마지막 위치", List.of("&7" + where(l), "&e클릭해서 이동",
                            mates > 0 ? "&d쉬프트 클릭: 파티원과 함께 (" + mates + "명)" : "")));
            inv.setItem(16, v == null
                    ? Text.item(Material.GRAY_DYE, "&7마을 이동", List.of("&8마을이 없어요", "&7/마을 생성 <이름>"))
                    : Text.item(Material.BELL, "&6마을 이동", List.of("&7" + v.name, "&e클릭해서 이동")));
        }
        @Override public Inventory getInventory() { return inv; }
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder() instanceof Gui)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p)) return;
        switch (e.getRawSlot()) {
            case 10 -> act(p, e.isShiftClick() ? "portal_random|party" : "portal_random");
            case 12 -> act(p, e.isShiftClick() ? "portal_last|party" : "portal_last");
            case 16 -> act(p, "portal_town");
            default -> {
            }
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof Gui) e.setCancelled(true);
    }

    @EventHandler
    public void onClose(org.bukkit.event.inventory.InventoryCloseEvent e) {
        if (e.getInventory().getHolder() instanceof Gui) closedAt.put(e.getPlayer().getUniqueId(), System.currentTimeMillis());
    }

    /** 모드 화면 · 상자 화면에서 고른 것 */
    public void act(Player p, String what) {
        boolean withParty = what.endsWith("|party");
        if (withParty) what = what.substring(0, what.length() - "|party".length());
        switch (what) {
            case "portal_random" -> random(p, withParty);
            case "portal_last" -> {
                Location l = last.get(p.getUniqueId());
                if (l == null || l.getWorld() == null) {
                    tell(p, "&7아직 야생에 남긴 위치가 없어요.");
                    return;
                }
                Location dest = l.clone();
                go(p, l, "&a마지막 위치로 이동해요");
                if (withParty) callParty(p, dest);
            }
            case "portal_town" -> {
                Plot v = plugin.villages() == null ? null : plugin.villages().of(p.getUniqueId());
                if (v == null) {
                    tell(p, "&7마을이 없어요. &f/마을 생성 <이름>");
                    return;
                }
                close(p);
                plugin.villages().visit(p, v);
                fx(p);
            }
            case "portal_close" -> closedAt.put(p.getUniqueId(), System.currentTimeMillis());
            default -> {
            }
        }
    }

    private void tell(Player p, String m) {
        if (Net.modded(p)) Net.send(p, "portal_msg|" + clean(m));
        else plugin.msg(p, m);
    }

    private void close(Player p) {
        if (Net.modded(p)) Net.send(p, "portal_close");
        else p.closeInventory();
        closedAt.put(p.getUniqueId(), System.currentTimeMillis());
    }

    private void fx(Player p) {
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!p.isOnline()) return;
            p.playSound(p.getLocation(), Sound.ENTITY_ENDERMAN_TELEPORT, 0.2f, 1.1f);
            p.getWorld().spawnParticle(Particle.PORTAL, p.getLocation().add(0, 1, 0), 60, 0.4, 0.8, 0.4, 0.5);
        }, 2L);
    }

    private void go(Player p, Location l, String text) {
        close(p);
        p.teleportAsync(l).thenAccept(ok -> {
            if (ok) {
                fx(p);
                p.sendActionBar(Text.c(text));
            }
        });
    }

    // ------------------------------------------------------------------ 랜덤 이동

    // ------------------------------------------------------------------ 파티원과 함께

    /** 같이 데려갈 수 있는 파티원 (내가 파티장일 때만, 레이드 중 제외) */
    private List<Player> mates(Player p) {
        List<Player> out = new ArrayList<>();
        if (plugin.party() == null) return out;
        var party = plugin.party().of(p.getUniqueId());
        if (party == null || !p.getUniqueId().equals(party.leader())) return out;
        for (Player m : party.online()) {
            if (m == p) continue;
            if (plugin.raids() != null && plugin.raids().inRaid(m.getUniqueId())) continue;
            out.add(m);
        }
        return out;
    }

    private void callParty(Player leader, Location dest) {
        List<Player> ms = mates(leader);
        if (ms.isEmpty()) return;
        long now = System.currentTimeMillis();
        for (Player m : ms) {
            follow.put(m.getUniqueId(), dest.clone());
            followLeader.put(m.getUniqueId(), leader.getUniqueId());
            followAt.put(m.getUniqueId(), now);
            m.sendMessage(Text.c("&6[파티] &f" + leader.getName() + "&e님이 야생으로 같이 가자고 해요. ")
                    .append(Text.c("&a&l[수락]").clickEvent(net.kyori.adventure.text.event.ClickEvent.runCommand("/파티 이동수락")))
                    .append(net.kyori.adventure.text.Component.text(" "))
                    .append(Text.c("&c&l[거절]").clickEvent(net.kyori.adventure.text.event.ClickEvent.runCommand("/파티 이동거절")))
                    .append(Text.c(" &7(30초)")));
            m.playSound(m.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.2f, 1.5f);
        }
        plugin.msg(leader, "&6[파티] &e파티원 " + ms.size() + "명에게 같이 가자고 했어요.");
    }

    /** /파티 이동수락 */
    public void acceptFollow(Player p) {
        UUID id = p.getUniqueId();
        Location dest = follow.remove(id);
        UUID leaderId = followLeader.remove(id);
        Long at = followAt.remove(id);
        if (dest == null || at == null || System.currentTimeMillis() - at > 30000 || dest.getWorld() == null) {
            plugin.msg(p, "&c받은 이동 요청이 없어요.");
            return;
        }
        if (plugin.raids() != null && plugin.raids().inRaid(id)) {
            plugin.msg(p, "&c레이드 중에는 이동할 수 없어요.");
            return;
        }
        var party = plugin.party() == null ? null : plugin.party().of(id);
        if (party == null || !party.members().contains(leaderId)) {
            plugin.msg(p, "&c이제 같은 파티가 아니에요.");
            return;
        }
        if (busy.contains(id)) return;
        Player leader = Bukkit.getPlayer(leaderId);
        go(p, dest, "&a" + (leader == null ? "파티장" : leader.getName()) + "님 옆으로 이동해요");
        if (leader != null) plugin.msg(leader, "&6[파티] &f" + p.getName() + "&a님이 따라왔어요.");
    }

    /** /파티 이동거절 */
    public void declineFollow(Player p) {
        UUID id = p.getUniqueId();
        follow.remove(id);
        followAt.remove(id);
        UUID leaderId = followLeader.remove(id);
        Player leader = leaderId == null ? null : Bukkit.getPlayer(leaderId);
        if (leader != null) plugin.msg(leader, "&7" + p.getName() + "님은 이번엔 같이 안 간대요.");
        plugin.msg(p, "&7이동 요청을 거절했어요.");
    }

    private void random(Player p, boolean withParty) {
        long left = randomLeft(p);
        if (left > 0) {
            tell(p, "&c랜덤 이동은 " + left + "초 뒤에 다시 쓸 수 있어요.");
            return;
        }
        World w = Bukkit.getWorld(cfg.getString("random.world", "adventure"));
        if (w == null) {
            tell(p, "&c야생 월드(" + cfg.getString("random.world", "adventure") + ")가 없어요.");
            return;
        }
        if (!busy.add(p.getUniqueId())) return;
        close(p);
        p.sendActionBar(Text.c("&e안전한 자리를 찾는 중..."));
        tryRandom(p, w, 0, withParty);
    }

    private void tryRandom(Player p, World w, int attempt, boolean withParty) {
        if (!p.isOnline()) {
            busy.remove(p.getUniqueId());
            return;
        }
        if (attempt >= 12) {
            busy.remove(p.getUniqueId());
            plugin.msg(p, "&c안전한 자리를 못 찾았어요. 다시 해 보세요.");
            return;
        }
        ThreadLocalRandom r = ThreadLocalRandom.current();
        int minD = cfg.getInt("random.min", 500), maxD = Math.max(minD + 1, cfg.getInt("random.max", 3000));
        double ang = r.nextDouble() * Math.PI * 2;
        double dist = minD + r.nextDouble() * (maxD - minD);
        Location sp = w.getSpawnLocation();
        int x = sp.getBlockX() + (int) (Math.cos(ang) * dist);
        int z = sp.getBlockZ() + (int) (Math.sin(ang) * dist);
        WorldBorder wb = w.getWorldBorder();
        if (!wb.isInside(new Location(w, x, 64, z))) {
            Bukkit.getScheduler().runTask(plugin, () -> tryRandom(p, w, attempt + 1, withParty));
            return;
        }
        w.getChunkAtAsync(x >> 4, z >> 4).thenAccept(ch -> {
            Location safe = safe(w, x, z);
            if (safe == null) {
                tryRandom(p, w, attempt + 1, withParty);
                return;
            }
            p.teleportAsync(safe).thenAccept(ok -> {
                busy.remove(p.getUniqueId());
                if (!ok) return;
                randomAt.put(p.getUniqueId(), System.currentTimeMillis());
                fx(p);
                p.showTitle(net.kyori.adventure.title.Title.title(Text.c("&a야생"), Text.c("&7" + safe.getBlockX() + ", " + safe.getBlockZ())));
                if (withParty) Bukkit.getScheduler().runTask(plugin, () -> callParty(p, safe));
            });
        });
    }

    private static Location safe(World w, int x, int z) {
        if (w.getEnvironment() == World.Environment.NETHER) {
            for (int y = 32; y < 118; y++) {
                Block b = w.getBlockAt(x, y, z);
                if (b.getType().isSolid() && b.getType() != Material.BEDROCK && b.getRelative(0, 1, 0).isPassable()
                        && b.getRelative(0, 2, 0).isPassable() && !b.getRelative(0, 1, 0).isLiquid())
                    return new Location(w, x + 0.5, y + 1, z + 0.5);
            }
            return null;
        }
        Block top = w.getHighestBlockAt(x, z, HeightMap.MOTION_BLOCKING_NO_LEAVES);
        Material m = top.getType();
        if (top.isLiquid() || m == Material.MAGMA_BLOCK || m == Material.CACTUS || m == Material.POWDER_SNOW
                || m.name().endsWith("_LEAVES") || m == Material.CAMPFIRE || m == Material.SWEET_BERRY_BUSH) return null;
        if (!m.isSolid()) return null;
        if (!top.getRelative(0, 1, 0).isPassable() || !top.getRelative(0, 2, 0).isPassable()) return null;
        return new Location(w, x + 0.5, top.getY() + 1, z + 0.5);
    }

    // ------------------------------------------------------------------ 관리 명령어

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (!s.hasPermission("chplay.admin")) {
            plugin.msg(s, "&c권한이 없어요.");
            return true;
        }
        String sub = a.length == 0 ? "" : a[0];
        switch (sub) {
            case "위치1", "위치2" -> {
                if (!(s instanceof Player p)) return true;
                Location l = p.getLocation().getBlock().getLocation();
                (sub.equals("위치1") ? pos1 : pos2).put(p.getUniqueId(), l);
                plugin.msg(p, "&a" + sub + " &7= " + where(l));
                Location o = (sub.equals("위치1") ? pos2 : pos1).get(p.getUniqueId());
                if (o != null && o.getWorld() == l.getWorld()) {
                    world = l.getWorld().getName();
                    min = new int[]{Math.min(l.getBlockX(), o.getBlockX()), Math.min(l.getBlockY(), o.getBlockY()), Math.min(l.getBlockZ(), o.getBlockZ())};
                    max = new int[]{Math.max(l.getBlockX(), o.getBlockX()), Math.max(l.getBlockY(), o.getBlockY()), Math.max(l.getBlockZ(), o.getBlockZ())};
                    saveArea();
                    plugin.msg(p, "&a포탈 영역을 정했어요: &f" + world + " " + Arrays.toString(min) + " ~ " + Arrays.toString(max));
                }
            }
            case "확인" -> {
                if (min == null) plugin.msg(s, "&7포탈 영역이 없어요. &f/포탈관리 위치1 &7· &f위치2");
                else plugin.msg(s, "&7포탈 영역: &f" + world + " " + Arrays.toString(min) + " ~ " + Arrays.toString(max));
                if (s instanceof Player p && min != null) showArea(p);
            }
            case "삭제" -> {
                world = null;
                min = max = null;
                saveArea();
                plugin.msg(s, "&7포탈 영역을 지웠어요.");
            }
            case "열기" -> {
                if (s instanceof Player p) open(p);
            }
            case "리로드" -> {
                load();
                plugin.msg(s, "&aportal.yml 을 다시 읽었어요.");
            }
            default -> {
                plugin.msg(s, "&d/포탈관리 위치1 &7· &d위치2 &8- 서 있는 블록으로 영역 꼭짓점");
                plugin.msg(s, "&d/포탈관리 확인 &8- 영역 보기 (파티클)");
                plugin.msg(s, "&d/포탈관리 삭제 &7· &d열기 &7· &d리로드");
            }
        }
        return true;
    }

    private void showArea(Player p) {
        World w = Bukkit.getWorld(world);
        if (w == null || w != p.getWorld()) return;
        for (int i = 0; i < 10; i++) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                for (int x = min[0]; x <= max[0] + 1; x++) for (int y = min[1]; y <= max[1] + 1; y++) for (int z = min[2]; z <= max[2] + 1; z++) {
                    int edges = (x == min[0] || x == max[0] + 1 ? 1 : 0) + (y == min[1] || y == max[1] + 1 ? 1 : 0) + (z == min[2] || z == max[2] + 1 ? 1 : 0);
                    if (edges >= 2) p.spawnParticle(Particle.END_ROD, x, y, z, 1, 0, 0, 0, 0);
                }
            }, i * 10L);
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        if (a.length == 1) return List.of("위치1", "위치2", "확인", "삭제", "열기", "리로드");
        return List.of();
    }
}
