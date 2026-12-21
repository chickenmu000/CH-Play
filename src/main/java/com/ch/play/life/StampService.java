package com.ch.play.life;

import com.ch.play.CHPlay;
import com.ch.play.Text;
import org.bukkit.*;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.util.*;

/**
 * 스탬프 투어
 *  - 관리자가 명소를 정해 두면, 그 근처에 가는 것만으로 도장이 찍혀요
 *  - 아직 못 찾은 명소는 가까이(16칸) 가면 반짝반짝 힌트가 보여요
 *  - /스탬프: 도장판 (찾은 곳 · 못 찾은 곳 힌트 · 진행도)
 *  - 도장 하나마다 골드, 전부 모으면 완주 보상 (config stamp.*)
 *  - 업적 type: stamp (찍은 도장 수)
 *
 *  관리자: /스탬프관리 추가 <ID> <이름...> · 힌트 <ID> <글...> · 반경 <ID> <칸> · 아이콘 <ID>(손에 든 것)
 *         · 위치 <ID> · 삭제 <ID> · 목록 · 이동 <ID> · 초기화 <플레이어>
 */
public final class StampService implements Listener, TabExecutor {

    static final class Spot {
        final String id;
        String name, hint = "";
        String world;
        double x, y, z;
        int radius = 6;
        Material icon = Material.FILLED_MAP;

        Spot(String id) {
            this.id = id;
        }
    }

    private static final class Board implements InventoryHolder {
        Inventory inv;
        int page;

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }

    private final CHPlay plugin;
    private final File spotFile, dataFile;
    private final LinkedHashMap<String, Spot> spots = new LinkedHashMap<>();
    private final Map<UUID, Set<String>> found = new HashMap<>();
    private final Map<UUID, Long> hintCd = new HashMap<>();
    private final BukkitTask task;
    private boolean dirty;

    public StampService(CHPlay plugin) {
        this.plugin = plugin;
        this.spotFile = new File(plugin.getDataFolder(), "stamps.yml");
        this.dataFile = new File(plugin.getDataFolder(), "stamp_players.yml");
        load();
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 40L, 20L);
    }

    public void shutdown() {
        task.cancel();
        saveData();
    }

    // ------------------------------------------------------------------ 저장

    private void load() {
        spots.clear();
        YamlConfiguration y = YamlConfiguration.loadConfiguration(spotFile);
        ConfigurationSection s = y.getConfigurationSection("spots");
        if (s != null) for (String id : s.getKeys(false)) {
            ConfigurationSection c = s.getConfigurationSection(id);
            Spot p = new Spot(id);
            p.name = c.getString("name", id);
            p.hint = c.getString("hint", "");
            p.world = c.getString("world", "world");
            p.x = c.getDouble("x");
            p.y = c.getDouble("y");
            p.z = c.getDouble("z");
            p.radius = c.getInt("radius", 6);
            Material m = Material.matchMaterial(c.getString("icon", "FILLED_MAP"));
            if (m != null && m.isItem()) p.icon = m;
            spots.put(id, p);
        }
        YamlConfiguration d = YamlConfiguration.loadConfiguration(dataFile);
        for (String k : d.getKeys(false)) {
            try {
                found.put(UUID.fromString(k), new LinkedHashSet<>(d.getStringList(k)));
            } catch (IllegalArgumentException ignored) {
            }
        }
    }

    private void saveSpots() {
        YamlConfiguration y = new YamlConfiguration();
        y.options().setHeader(List.of("스탬프 투어 명소 (/스탬프관리 로 고치는 걸 추천해요)"));
        for (Spot p : spots.values()) {
            String b = "spots." + p.id + ".";
            y.set(b + "name", p.name);
            y.set(b + "hint", p.hint);
            y.set(b + "world", p.world);
            y.set(b + "x", p.x);
            y.set(b + "y", p.y);
            y.set(b + "z", p.z);
            y.set(b + "radius", p.radius);
            y.set(b + "icon", p.icon.name());
        }
        try {
            y.save(spotFile);
        } catch (IOException e) {
            plugin.getLogger().warning("stamps.yml 저장 실패: " + e.getMessage());
        }
    }

    private void saveData() {
        if (!dirty) return;
        dirty = false;
        YamlConfiguration y = new YamlConfiguration();
        for (Map.Entry<UUID, Set<String>> e : found.entrySet()) y.set(e.getKey().toString(), new ArrayList<>(e.getValue()));
        try {
            y.save(dataFile);
        } catch (IOException e) {
            plugin.getLogger().warning("stamp_players.yml 저장 실패: " + e.getMessage());
        }
    }

    private Set<String> of(UUID id) {
        return found.computeIfAbsent(id, k -> new LinkedHashSet<>());
    }

    // ------------------------------------------------------------------ 1초마다

    private int ticks;

    private void tick() {
        if (spots.isEmpty()) return;
        long now = System.currentTimeMillis();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.getGameMode() == GameMode.SPECTATOR) continue;
            Location l = p.getLocation();
            String w = l.getWorld().getName();
            Set<String> mine = of(p.getUniqueId());
            for (Spot s : spots.values()) {
                if (!s.world.equals(w) || mine.contains(s.id)) continue;
                double dx = s.x - l.getX(), dy = s.y - l.getY(), dz = s.z - l.getZ();
                double d2 = dx * dx + dy * dy + dz * dz;
                if (d2 <= (double) s.radius * s.radius) {
                    stamp(p, s);
                    break;
                }
                // 가까우면 반짝 힌트 (나만 보여요)
                if (d2 <= 16 * 16) {
                    Location at = new Location(l.getWorld(), s.x, s.y + 1.5, s.z);
                    p.spawnParticle(Particle.END_ROD, at, 3, 0.3, 0.6, 0.3, 0.01);
                    Long cd = hintCd.get(p.getUniqueId());
                    if (cd == null || now - cd > 15000) {
                        hintCd.put(p.getUniqueId(), now);
                        p.sendActionBar(Text.c("&e✧ 근처에 명소가 있는 것 같아요..."));
                    }
                }
            }
        }
        if (++ticks % 60 == 0) saveData();
    }

    private void stamp(Player p, Spot s) {
        Set<String> mine = of(p.getUniqueId());
        if (!mine.add(s.id)) return;
        dirty = true;
        int have = (int) mine.stream().filter(spots::containsKey).count();
        int total = spots.size();
        p.showTitle(net.kyori.adventure.title.Title.title(Text.c("&6📍 " + s.name), Text.c("&e도장 쾅! &7(" + have + " / " + total + ")")));
        p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 0.2f, 1.2f);
        Bukkit.getScheduler().runTaskLater(plugin, () -> p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 0.2f, 1.6f), 4L);
        p.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, p.getLocation().add(0, 1.2, 0), 20, 0.6, 0.6, 0.6, 0);
        double gold = plugin.getConfig().getDouble("stamp.gold", 500);
        if (gold > 0 && plugin.economy() != null && plugin.economy().ok()) {
            plugin.economy().deposit(p, gold);
            plugin.msg(p, "&a📍 &f" + s.name + " &a도장을 찍었어요! &e+" + (long) gold + "골드 &7(" + have + "/" + total + ")");
        } else plugin.msg(p, "&a📍 &f" + s.name + " &a도장을 찍었어요! &7(" + have + "/" + total + ")");
        if (plugin.achievements() != null) plugin.achievements().add(p, "stamp", 1);
        if (have >= total && total > 0) complete(p);
    }

    private void complete(Player p) {
        Bukkit.broadcast(Text.c("&6✦ &f" + p.getName() + "&e님이 스탬프 투어를 완주했어요! &6✦"));
        p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.2f, 1f);
        double gold = plugin.getConfig().getDouble("stamp.complete-gold", 20000);
        if (gold > 0 && plugin.economy() != null && plugin.economy().ok()) {
            plugin.economy().deposit(p, gold);
            plugin.msg(p, "&6완주 보상 &e+" + (long) gold + "골드");
        }
        for (String c : plugin.getConfig().getStringList("stamp.complete-commands"))
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), c.replace("%player%", p.getName()));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        hintCd.remove(e.getPlayer().getUniqueId());
    }

    // ------------------------------------------------------------------ 도장판

    private void open(Player p, int page) {
        List<Spot> list = new ArrayList<>(spots.values());
        int pages = Math.max(1, (list.size() + 44) / 45);
        page = Math.max(0, Math.min(pages - 1, page));
        Set<String> mine = of(p.getUniqueId());
        int have = (int) mine.stream().filter(spots::containsKey).count();
        Board b = new Board();
        b.page = page;
        b.inv = Bukkit.createInventory(b, 54, Text.c("&8📍 스탬프 투어 &7(" + have + "/" + list.size() + ")"));
        for (int i = 0; i < 45; i++) {
            int idx = page * 45 + i;
            if (idx >= list.size()) break;
            Spot s = list.get(idx);
            boolean ok = mine.contains(s.id);
            List<String> lore = new ArrayList<>();
            if (ok) {
                lore.add("&a✔ 도장을 찍었어요");
                lore.add("&7" + s.world + " · " + (int) s.x + ", " + (int) s.y + ", " + (int) s.z);
            } else {
                lore.add("&8아직 못 가 봤어요");
                if (!s.hint.isEmpty()) lore.add("&e힌트: &f" + s.hint);
            }
            ItemStack it = Text.item(ok ? s.icon : Material.GRAY_DYE, ok ? "&6📍 " + s.name : "&7??? &8(" + (idx + 1) + "번 명소)", lore);
            if (ok) {
                var m = it.getItemMeta();
                m.setEnchantmentGlintOverride(true);
                it.setItemMeta(m);
            }
            b.inv.setItem(i, it);
        }
        ItemStack glass = Text.item(Material.BLACK_STAINED_GLASS_PANE, " ", List.of());
        for (int i = 45; i < 54; i++) b.inv.setItem(i, glass);
        int pct = list.isEmpty() ? 0 : have * 100 / list.size();
        String bar = "&a" + "■".repeat(pct / 10) + "&8" + "■".repeat(10 - pct / 10);
        b.inv.setItem(49, Text.item(Material.MAP, "&e진행도 &f" + have + " / " + list.size(), List.of(bar + " &7" + pct + "%",
                "&7명소 근처에 가면 도장이 찍혀요.", "&7가까이 가면 반짝이는 게 보여요.",
                "&7모두 모으면 &6완주 보상&7!")));
        if (page > 0) b.inv.setItem(45, Text.item(Material.ARROW, "&f◀ 이전", List.of()));
        if (page < pages - 1) b.inv.setItem(53, Text.item(Material.ARROW, "&f다음 ▶", List.of()));
        p.openInventory(b.inv);
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder() instanceof Board b)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p)) return;
        if (e.getRawSlot() == 45 && b.page > 0) open(p, b.page - 1);
        else if (e.getRawSlot() == 53) open(p, b.page + 1);
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof Board) e.setCancelled(true);
    }

    // ------------------------------------------------------------------ 명령어

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (cmd.getName().equals("스탬프")) {
            if (s instanceof Player p) {
                if (spots.isEmpty()) plugin.msg(p, "&7아직 명소가 없어요.");
                else open(p, 0);
            }
            return true;
        }
        if (!s.hasPermission("chplay.admin")) {
            plugin.msg(s, "&c권한이 없어요.");
            return true;
        }
        if (a.length == 0) {
            plugin.msg(s, "&e/스탬프관리 추가 <ID> <이름> &7· 지금 위치에 명소 만들기");
            plugin.msg(s, "&e/스탬프관리 힌트 <ID> <글> &7· 못 찾은 사람에게 보일 힌트");
            plugin.msg(s, "&e/스탬프관리 반경 <ID> <칸> &7· 도장 찍히는 거리 (기본 6)");
            plugin.msg(s, "&e/스탬프관리 아이콘 <ID> &7· 손에 든 아이템으로");
            plugin.msg(s, "&e/스탬프관리 위치 <ID> &7· 지금 위치로 옮기기");
            plugin.msg(s, "&e/스탬프관리 이름 <ID> <이름> · 삭제 <ID> · 목록 · 이동 <ID> · 초기화 <플레이어>");
            return true;
        }
        Player p = s instanceof Player pp ? pp : null;
        String sub = a[0];
        if (sub.equals("목록")) {
            if (spots.isEmpty()) plugin.msg(s, "&7명소가 없어요.");
            for (Spot sp : spots.values())
                plugin.msg(s, "&e" + sp.id + " &f" + sp.name + " &7(" + sp.world + " " + (int) sp.x + "," + (int) sp.y + "," + (int) sp.z + " · 반경 " + sp.radius + ")");
            return true;
        }
        if (sub.equals("초기화") && a.length >= 2) {
            OfflinePlayer op = Bukkit.getOfflinePlayer(a[1]);
            found.remove(op.getUniqueId());
            dirty = true;
            saveData();
            plugin.msg(s, "&a" + a[1] + "의 도장을 지웠어요.");
            return true;
        }
        if (a.length < 2) {
            plugin.msg(s, "&cID를 적어 주세요.");
            return true;
        }
        String id = a[1];
        String rest = a.length >= 3 ? String.join(" ", Arrays.copyOfRange(a, 2, a.length)) : "";
        Spot sp = spots.get(id);
        switch (sub) {
            case "추가" -> {
                if (p == null) return true;
                if (sp != null) {
                    plugin.msg(s, "&c이미 있는 ID예요.");
                    return true;
                }
                sp = new Spot(id);
                sp.name = rest.isEmpty() ? id : rest;
                place(sp, p.getLocation());
                spots.put(id, sp);
                saveSpots();
                plugin.msg(s, "&a명소 &f" + sp.name + " &a를 만들었어요. &7(반경 " + sp.radius + "칸)");
            }
            case "삭제" -> {
                if (spots.remove(id) == null) plugin.msg(s, "&c그런 명소가 없어요.");
                else {
                    saveSpots();
                    plugin.msg(s, "&7명소를 지웠어요.");
                }
            }
            default -> {
                if (sp == null) {
                    plugin.msg(s, "&c그런 명소가 없어요: " + id);
                    return true;
                }
                switch (sub) {
                    case "힌트" -> sp.hint = rest;
                    case "이름" -> sp.name = rest.isEmpty() ? sp.name : rest;
                    case "반경" -> {
                        try {
                            sp.radius = Math.max(1, Math.min(64, Integer.parseInt(rest.trim())));
                        } catch (NumberFormatException ex) {
                            plugin.msg(s, "&c숫자를 적어 주세요.");
                            return true;
                        }
                    }
                    case "아이콘" -> {
                        if (p == null || p.getInventory().getItemInMainHand().getType().isAir()) {
                            plugin.msg(s, "&c아이콘으로 쓸 아이템을 손에 들어 주세요.");
                            return true;
                        }
                        sp.icon = p.getInventory().getItemInMainHand().getType();
                    }
                    case "위치" -> {
                        if (p == null) return true;
                        place(sp, p.getLocation());
                    }
                    case "이동" -> {
                        if (p == null) return true;
                        World w = Bukkit.getWorld(sp.world);
                        if (w != null) p.teleport(new Location(w, sp.x, sp.y, sp.z));
                        return true;
                    }
                    default -> {
                        plugin.msg(s, "&c모르는 명령이에요. /스탬프관리");
                        return true;
                    }
                }
                saveSpots();
                plugin.msg(s, "&a바꿨어요: &f" + sp.name);
            }
        }
        return true;
    }

    private static void place(Spot sp, Location l) {
        sp.world = l.getWorld().getName();
        sp.x = Math.round(l.getX() * 10) / 10.0;
        sp.y = Math.round(l.getY() * 10) / 10.0;
        sp.z = Math.round(l.getZ() * 10) / 10.0;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        List<String> out = new ArrayList<>();
        if (!cmd.getName().equals("스탬프관리")) return out;
        if (a.length == 1) out.addAll(List.of("추가", "힌트", "반경", "아이콘", "위치", "이름", "삭제", "목록", "이동", "초기화"));
        else if (a.length == 2 && a[0].equals("초기화")) Bukkit.getOnlinePlayers().forEach(p -> out.add(p.getName()));
        else if (a.length == 2 && !a[0].equals("추가")) out.addAll(spots.keySet());
        return out;
    }
}
