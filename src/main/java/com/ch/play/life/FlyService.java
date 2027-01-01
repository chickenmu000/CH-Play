package com.ch.play.life;

import com.ch.play.CHPlay;
import com.ch.play.Text;
import com.ch.play.land.Plot;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerToggleFlightEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 플라이 (예전 fly.sk 를 플러그인으로)
 *  - 내 마을 땅 + 둘레 margin 칸 안에서만 날 수 있어요
 *  - 남은 시간은 실제로 날고 있을 때만 1초씩 줄어요
 *  - 플라이 이용권(종이 · 시간이 담긴 아이템)을 우클릭하면 시간이 늘어요
 *  - 자동 플라이: 켜 두면 내 마을 땅에 들어올 때 저절로 켜져요
 *  - 무제한 권한: chplay.fly.unlimited
 */
public final class FlyService implements TabExecutor, Listener {

    private final CHPlay plugin;
    private final File file;
    private final NamespacedKey couponKey;
    /** 남은 초 */
    private final Map<UUID, Long> left = new HashMap<>();
    /** 자동 플라이 켠 사람 */
    private final Set<UUID> auto = new HashSet<>();
    /** /플라이 로 켜 둔 사람 (구역을 나가면 꺼지고, 돌아오면 자동 플라이일 때만 다시) */
    private final Set<UUID> on = new HashSet<>();
    private BukkitTask task;
    private boolean dirty;

    public FlyService(CHPlay plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "fly.yml");
        this.couponKey = new NamespacedKey(plugin, "fly_seconds");
    }

    private int margin() {
        return Math.max(0, plugin.getConfig().getInt("fly.margin", 5));
    }

    // ------------------------------------------------------------------ 저장

    public void load() {
        left.clear();
        auto.clear();
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        var s = y.getConfigurationSection("time");
        if (s != null) for (String k : s.getKeys(false)) {
            try {
                left.put(UUID.fromString(k), Math.max(0, s.getLong(k)));
            } catch (IllegalArgumentException ignored) {
            }
        }
        for (String k : y.getStringList("auto")) {
            try {
                auto.add(UUID.fromString(k));
            } catch (IllegalArgumentException ignored) {
            }
        }
    }

    public void save() {
        YamlConfiguration y = new YamlConfiguration();
        for (Map.Entry<UUID, Long> e : left.entrySet()) if (e.getValue() > 0) y.set("time." + e.getKey(), e.getValue());
        y.set("auto", auto.stream().map(UUID::toString).toList());
        try {
            y.save(file);
            dirty = false;
        } catch (IOException ex) {
            plugin.getLogger().warning("fly.yml 저장 실패: " + ex.getMessage());
        }
    }

    public void start() {
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, 20L);
    }

    public void shutdown() {
        if (task != null) task.cancel();
        for (Player p : Bukkit.getOnlinePlayers()) if (managed(p)) stop(p, false);
        save();
    }

    // ------------------------------------------------------------------ 판정

    private boolean unlimited(Player p) {
        return p.hasPermission("chplay.fly.unlimited");
    }

    /** 플라이를 이 플러그인이 맡아도 되는 사람 (서바이벌 · 어드벤처만) */
    private boolean managed(Player p) {
        return p.getGameMode() == GameMode.SURVIVAL || p.getGameMode() == GameMode.ADVENTURE;
    }

    /** 내 마을 땅 + 둘레 margin 칸 안인지 */
    public boolean inZone(Player p) {
        if (plugin.villages() == null) return false;
        Plot v = plugin.villages().of(p.getUniqueId());
        if (v == null) return false;
        Location l = p.getLocation();
        if (l.getWorld() == null || !l.getWorld().getName().equals(v.world)) return false;
        int m = margin();
        int x = l.getBlockX(), z = l.getBlockZ();
        return x >= v.minX - m && x <= v.maxX + m && z >= v.minZ - m && z <= v.maxZ + m;
    }

    public long seconds(UUID id) {
        return left.getOrDefault(id, 0L);
    }

    public void add(UUID id, long sec) {
        left.merge(id, Math.max(0, sec), Long::sum);
        dirty = true;
    }

    private void startFly(Player p) {
        p.setAllowFlight(true);
        on.add(p.getUniqueId());
    }

    /** 끄기: 날고 있었으면 천천히 내려오게 */
    private void stop(Player p, boolean feather) {
        boolean was = p.isFlying();
        on.remove(p.getUniqueId());
        if (!managed(p)) return;
        p.setFlying(false);
        p.setAllowFlight(false);
        if (was && feather) p.addPotionEffect(new PotionEffect(PotionEffectType.SLOW_FALLING, 100, 0, false, false, true));
    }

    /** 미니게임 등에서 끄기 */
    public void forceOff(Player p) {
        if (on.contains(p.getUniqueId())) stop(p, false);
        else if (managed(p)) {
            p.setFlying(false);
            p.setAllowFlight(false);
        }
    }

    // ------------------------------------------------------------------ 1초마다

    private void tick() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (!managed(p)) continue;
            if (plugin.miniGames() != null && plugin.miniGames().playing(p)) continue;
            UUID id = p.getUniqueId();
            boolean zone = inZone(p);
            if (on.contains(id)) {
                if (!zone) {
                    stop(p, true);
                    p.sendActionBar(Text.c("&c마을 땅을 벗어나서 플라이가 꺼졌어요"));
                    continue;
                }
                if (!p.getAllowFlight()) p.setAllowFlight(true); // 게임모드가 바뀌며 풀린 경우
                if (!unlimited(p) && p.isFlying()) {
                    long s = seconds(id) - 1;
                    if (s <= 0) {
                        left.remove(id);
                        dirty = true;
                        stop(p, true);
                        plugin.msg(p, "&b[플라이] &f시간을 모두 써서 플라이가 &c꺼졌어요.");
                        p.playSound(p.getLocation(), Sound.BLOCK_BEACON_DEACTIVATE, 0.2f, 1.2f);
                        continue;
                    }
                    left.put(id, s);
                    dirty = true;
                    p.sendActionBar(Text.c("&b✈ &f플라이 남은 시간 &b" + format(s)));
                }
            } else if (!p.getAllowFlight() && zone && auto.contains(id) && (unlimited(p) || seconds(id) > 0)) {
                startFly(p);
                p.sendActionBar(Text.c("&a자동 플라이가 켜졌어요"));
            }
        }
        if (dirty && Bukkit.getCurrentTick() % 1200 < 20) save();
    }

    // ------------------------------------------------------------------ 이벤트

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onToggle(PlayerToggleFlightEvent e) {
        Player p = e.getPlayer();
        if (!e.isFlying() || !managed(p) || !on.contains(p.getUniqueId())) return;
        if (!inZone(p) || (!unlimited(p) && seconds(p.getUniqueId()) <= 0)) {
            e.setCancelled(true);
            stop(p, false);
        }
    }

    @EventHandler
    public void onWorld(PlayerChangedWorldEvent e) {
        Player p = e.getPlayer();
        if (on.contains(p.getUniqueId()) && !inZone(p)) stop(p, true);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        on.remove(e.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        if (on.remove(p.getUniqueId()) && managed(p)) {
            p.setFlying(false);
            p.setAllowFlight(false);
        }
    }

    /** 플라이 이용권 우클릭 */
    @EventHandler(priority = EventPriority.HIGH)
    public void onUse(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Player p = e.getPlayer();
        ItemStack it = p.getInventory().getItemInMainHand();
        long sec = couponSeconds(it);
        if (sec <= 0) return;
        e.setCancelled(true);
        it.setAmount(it.getAmount() - 1);
        add(p.getUniqueId(), sec);
        save();
        plugin.msg(p, "&b[플라이] &f플라이 시간이 &b" + format(sec) + "&f 늘었어요. &7(남은 시간 " + format(seconds(p.getUniqueId())) + ")");
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.2f, 1.3f);
        Bukkit.getScheduler().runTaskLater(plugin, () -> p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.2f, 1.8f), 2L);
        plugin.getLogger().info("[플라이] " + p.getName() + " 이용권 +" + format(sec) + " → " + format(seconds(p.getUniqueId())));
    }

    // ------------------------------------------------------------------ 이용권

    public ItemStack coupon(long sec) {
        ItemStack it = new ItemStack(Material.PAPER);
        ItemMeta m = it.getItemMeta();
        m.displayName(Text.c("&b[쿠폰] &f플라이 이용권 &7(" + format(sec) + ")"));
        m.lore(List.of(Text.c(""), Text.c("&7  ✦ &f우클릭하면 플라이 시간이 늘어요."), Text.c("&7  ✦ &f추가 시간: &b" + format(sec)),
                Text.c(""), Text.c("&7  내 마을 땅에서 &f/플라이 &7로 날아 보세요."), Text.c("")));
        m.getPersistentDataContainer().set(couponKey, PersistentDataType.LONG, sec);
        m.setEnchantmentGlintOverride(true);
        it.setItemMeta(m);
        return it;
    }

    private static final Pattern OLD = Pattern.compile("(\\d+)\\s*(일|시간|분|초)");

    /** 이용권이면 초, 아니면 0 (예전 스크립트 이용권도 읽어요) */
    public long couponSeconds(ItemStack it) {
        if (it == null || it.getType() != Material.PAPER || !it.hasItemMeta()) return 0;
        ItemMeta m = it.getItemMeta();
        Long v = m.getPersistentDataContainer().get(couponKey, PersistentDataType.LONG);
        if (v != null) return Math.max(0, v);
        String name = m.hasDisplayName() ? plain(m.displayName()) : "";
        if (!name.contains("플라이 이용권") || m.lore() == null) return 0;
        for (var line : m.lore()) {
            String s = plain(line);
            if (!s.contains("플라이 추가 시간")) continue;
            long sec = 0;
            Matcher mt = OLD.matcher(s.substring(s.indexOf("플라이 추가 시간")));
            while (mt.find()) {
                long n = Long.parseLong(mt.group(1));
                sec += switch (mt.group(2)) {
                    case "일" -> n * 86400;
                    case "시간" -> n * 3600;
                    case "분" -> n * 60;
                    default -> n;
                };
            }
            return sec;
        }
        return 0;
    }

    private static String plain(net.kyori.adventure.text.Component c) {
        return c == null ? "" : net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(c);
    }

    public static String format(long s) {
        if (s <= 0) return "0초";
        long d = s / 86400, h = s % 86400 / 3600, m = s % 3600 / 60, sec = s % 60;
        StringBuilder b = new StringBuilder();
        if (d > 0) b.append(d).append("일 ");
        if (h > 0) b.append(h).append("시간 ");
        if (m > 0) b.append(m).append("분 ");
        if (sec > 0) b.append(sec).append("초");
        return b.toString().trim();
    }

    /** "1시간30분", "90m", "2h", "1d", "45" (분) → 초 (모르면 -1) */
    public static long parse(String s) {
        if (s == null || s.isBlank()) return -1;
        String t = s.trim().toLowerCase();
        if (t.matches("\\d+")) return Long.parseLong(t) * 60;
        long sec = 0;
        Matcher m = Pattern.compile("(\\d+)\\s*(일|d|시간|h|분|m|초|s)").matcher(t);
        int found = 0, end = 0;
        while (m.find()) {
            if (m.start() != end && !t.substring(end, m.start()).isBlank()) return -1;
            long n = Long.parseLong(m.group(1));
            sec += switch (m.group(2)) {
                case "일", "d" -> n * 86400;
                case "시간", "h" -> n * 3600;
                case "분", "m" -> n * 60;
                default -> n;
            };
            found++;
            end = m.end();
        }
        if (found == 0 || !t.substring(end).isBlank()) return -1;
        return sec;
    }

    // ------------------------------------------------------------------ 명령어

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        String n = cmd.getName();
        if (n.equals("플라이쿠폰")) {
            if (!s.hasPermission("chplay.admin")) return deny(s);
            long sec = a.length > 0 ? parse(String.join("", a)) : -1;
            if (sec <= 0 || !(s instanceof Player p)) {
                plugin.msg(s, "&b[플라이] &7/플라이쿠폰 <시간> &8(예: 30분 · 1시간 · 1일2시간 · 90m)");
                return true;
            }
            p.getInventory().addItem(coupon(sec)).values().forEach(x -> p.getWorld().dropItemNaturally(p.getLocation(), x));
            plugin.msg(p, "&b[플라이] &f" + format(sec) + " 이용권을 받았어요. &7판매소에 올리려면 손에 들고 상점 관리에서 등록하세요.");
            return true;
        }
        if (n.equals("플라이초기화")) {
            if (!s.hasPermission("chplay.admin")) return deny(s);
            if (a.length < 1) {
                plugin.msg(s, "&b[플라이] &7/플라이초기화 <플레이어> &8- 남은 플라이 시간을 모두 지워요");
                return true;
            }
            OfflinePlayer t = Bukkit.getOfflinePlayer(a[0]);
            left.remove(t.getUniqueId());
            save();
            Player tp = t.getPlayer();
            if (tp != null && on.contains(tp.getUniqueId())) stop(tp, true);
            plugin.msg(s, "&b[플라이] &f" + a[0] + " 님의 플라이 시간을 모두 지웠어요.");
            return true;
        }
        if (n.equals("플라이시간추가")) {
            if (!s.hasPermission("chplay.admin")) return deny(s);
            long sec = a.length > 1 ? parse(String.join("", java.util.Arrays.copyOfRange(a, 1, a.length))) : -1;
            if (sec <= 0) {
                plugin.msg(s, "&b[플라이] &7/플라이시간추가 <플레이어> <시간>");
                return true;
            }
            OfflinePlayer t = Bukkit.getOfflinePlayer(a[0]);
            add(t.getUniqueId(), sec);
            save();
            plugin.msg(s, "&b[플라이] &f" + a[0] + " 님에게 " + format(sec) + " 을 줬어요.");
            return true;
        }
        // /플라이
        if (!(s instanceof Player p)) return true;
        UUID id = p.getUniqueId();
        if (a.length > 0 && a[0].equals("자동")) {
            if (auto.remove(id)) plugin.msg(p, "&b[플라이] &f자동 플라이를 &c껐어요.");
            else {
                auto.add(id);
                plugin.msg(p, "&b[플라이] &f자동 플라이를 &a켰어요. &7내 마을 땅에 들어오면 저절로 켜져요.");
            }
            save();
            return true;
        }
        if (a.length > 0 && a[0].equals("시간")) {
            plugin.msg(p, "&b[플라이] &f남은 시간: &b" + (unlimited(p) ? "무제한" : format(seconds(id))));
            return true;
        }
        if (!managed(p)) {
            plugin.msg(p, "&b[플라이] &7서바이벌 · 어드벤처에서만 쓸 수 있어요.");
            return true;
        }
        if (on.contains(id)) {
            stop(p, true);
            plugin.msg(p, "&b[플라이] &f플라이를 &c껐어요.");
            return true;
        }
        if (plugin.villages() == null || plugin.villages().of(id) == null) {
            plugin.msg(p, "&b[플라이] &c마을에 들어가 있어야 쓸 수 있어요.");
            return true;
        }
        if (!inZone(p)) {
            plugin.msg(p, "&b[플라이] &c내 마을 땅(둘레 " + margin() + "칸 포함)에서만 날 수 있어요.");
            return true;
        }
        if (!unlimited(p) && seconds(id) <= 0) {
            plugin.msg(p, "&b[플라이] &c플라이 시간이 없어요. &7플라이 이용권을 우클릭해서 채워 주세요.");
            return true;
        }
        startFly(p);
        plugin.msg(p, "&b[플라이] &f플라이를 &a켰어요. &7(남은 시간 " + (unlimited(p) ? "무제한" : format(seconds(id))) + " · 날고 있을 때만 줄어요)");
        p.playSound(p.getLocation(), Sound.ENTITY_PHANTOM_FLAP, 0.2f, 1.4f);
        return true;
    }

    private boolean deny(CommandSender s) {
        plugin.msg(s, "&c권한이 없어요.");
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        List<String> out = new ArrayList<>();
        String n = cmd.getName();
        if (n.equals("플라이") && a.length == 1) out.addAll(List.of("자동", "시간"));
        else if (n.equals("플라이쿠폰") && a.length == 1) out.addAll(List.of("10분", "30분", "1시간", "3시간", "1일"));
        else if ((n.equals("플라이초기화") || n.equals("플라이시간추가")) && a.length == 1)
            for (Player p : Bukkit.getOnlinePlayers()) out.add(p.getName());
        else if (n.equals("플라이시간추가") && a.length == 2) out.addAll(List.of("10분", "30분", "1시간"));
        String cur = a.length == 0 ? "" : a[a.length - 1];
        out.removeIf(o -> !o.startsWith(cur));
        return out;
    }
}
