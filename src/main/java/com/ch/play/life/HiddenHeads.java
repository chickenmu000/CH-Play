package com.ch.play.life;

import com.ch.play.CHPlay;
import com.ch.play.Text;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 숨은 머리 찾기 (hidden_heads.yml)
 *  - 관리자: 머리 블록을 손에 들고 /숨은머리 표시 → 그 머리를 설치하면 자동 등록
 *           (또는 설치된 머리를 바라보고 /숨은머리 등록)
 *  - 플레이어: 등록된 머리를 좌클릭 · 우클릭하면 찾은 것으로 기록 · 보상
 *  - 등록된 머리는 부서지지 않아요 (관리자가 웅크리고 부수면 등록 해제)
 */
public final class HiddenHeads implements TabExecutor, Listener {

    private final CHPlay plugin;
    private final File file;
    private final NamespacedKey markKey;
    /** 등록된 머리 위치 */
    private final LinkedHashSet<String> heads = new LinkedHashSet<>();
    /** 사람 → 찾은 머리 */
    private final Map<UUID, Set<String>> found = new HashMap<>();
    /** 사람 → 받은 단계 보상 (half, all) */
    private final Map<UUID, Set<String>> claimed = new HashMap<>();
    /** 모두 찾은 순서 */
    private final List<UUID> finishers = new ArrayList<>();
    private final Map<UUID, Long> clickCd = new HashMap<>();

    public HiddenHeads(CHPlay plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "hidden_heads.yml");
        this.markKey = new NamespacedKey(plugin, "hidden_head");
    }

    // ------------------------------------------------------------------ 저장

    public void load() {
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        heads.clear();
        heads.addAll(y.getStringList("heads"));
        found.clear();
        claimed.clear();
        finishers.clear();
        ConfigurationSection f = y.getConfigurationSection("found");
        if (f != null) for (String k : f.getKeys(false)) {
            try {
                found.put(UUID.fromString(k), new HashSet<>(f.getStringList(k)));
            } catch (IllegalArgumentException ignored) {
            }
        }
        ConfigurationSection c = y.getConfigurationSection("claimed");
        if (c != null) for (String k : c.getKeys(false)) {
            try {
                claimed.put(UUID.fromString(k), new HashSet<>(c.getStringList(k)));
            } catch (IllegalArgumentException ignored) {
            }
        }
        for (String s : y.getStringList("finishers")) {
            try {
                finishers.add(UUID.fromString(s));
            } catch (IllegalArgumentException ignored) {
            }
        }
    }

    private void save() {
        YamlConfiguration y = new YamlConfiguration();
        y.set("heads", new ArrayList<>(heads));
        for (Map.Entry<UUID, Set<String>> e : found.entrySet()) y.set("found." + e.getKey(), new ArrayList<>(e.getValue()));
        for (Map.Entry<UUID, Set<String>> e : claimed.entrySet()) y.set("claimed." + e.getKey(), new ArrayList<>(e.getValue()));
        y.set("finishers", finishers.stream().map(UUID::toString).toList());
        try {
            y.save(file);
        } catch (IOException ex) {
            plugin.getLogger().warning("hidden_heads.yml 저장 실패: " + ex.getMessage());
        }
    }

    // ------------------------------------------------------------------ 계산

    static String key(Block b) {
        return b.getWorld().getName() + "," + b.getX() + "," + b.getY() + "," + b.getZ();
    }

    static boolean isHead(Material m) {
        String n = m.name();
        return n.endsWith("_HEAD") || n.endsWith("_SKULL") || n.endsWith("_WALL_HEAD") || n.endsWith("_WALL_SKULL");
    }

    /** 지금 등록된 머리 중 찾은 개수 */
    int count(UUID id) {
        Set<String> f = found.get(id);
        if (f == null) return 0;
        int n = 0;
        for (String h : heads) if (f.contains(h)) n++;
        return n;
    }

    /** 절반 보상 기준 (올림) */
    static int half(int total) {
        return (total + 1) / 2;
    }

    // ------------------------------------------------------------------ 설정값

    private long perHeadGold() {
        return Math.max(0, plugin.getConfig().getLong("hidden-heads.per-head-gold", 500));
    }

    private long halfFlyMin() {
        return Math.max(0, plugin.getConfig().getLong("hidden-heads.half-fly-minutes", 30));
    }

    private long allGold() {
        return Math.max(0, plugin.getConfig().getLong("hidden-heads.complete-gold", 20000));
    }

    // ------------------------------------------------------------------ 관리자: 표시한 머리 설치 → 등록

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        ItemStack it = e.getItemInHand();
        if (!it.hasItemMeta() || !it.getItemMeta().getPersistentDataContainer().has(markKey, PersistentDataType.BYTE)) return;
        Block b = e.getBlockPlaced();
        if (!isHead(b.getType())) return;
        if (heads.add(key(b))) {
            save();
            plugin.msg(e.getPlayer(), "&6[이스터에그] &a등록했어요! &7(지금 " + heads.size() + "개)");
            e.getPlayer().playSound(b.getLocation(), Sound.BLOCK_NOTE_BLOCK_BELL, 0.2f, 1.6f);
        }
    }

    /** 등록된 머리는 안 부서져요. 관리자가 웅크리고 부수면 등록 해제 */
    @EventHandler(priority = EventPriority.HIGH)
    public void onBreak(BlockBreakEvent e) {
        String k = key(e.getBlock());
        if (!heads.contains(k)) return;
        Player p = e.getPlayer();
        if (p.hasPermission("chplay.admin") && p.isSneaking()) {
            heads.remove(k);
            save();
            plugin.msg(p, "&6[이스터에그] &c등록을 풀고 부쉈어요. &7(남은 " + heads.size() + "개)");
            return;
        }
        e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent e) {
        e.blockList().removeIf(b -> heads.contains(key(b)));
    }

    @EventHandler(ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent e) {
        e.blockList().removeIf(b -> heads.contains(key(b)));
    }

    // ------------------------------------------------------------------ 찾기

    @EventHandler(priority = EventPriority.LOW)
    public void onClick(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        if (e.getAction() != Action.LEFT_CLICK_BLOCK && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Block b = e.getClickedBlock();
        if (b == null || !isHead(b.getType())) return;
        String k = key(b);
        if (!heads.contains(k)) return;
        Player p = e.getPlayer();
        // 관리자가 웅크리고 좌클릭 = 부수기 (등록 해제)
        if (e.getAction() == Action.LEFT_CLICK_BLOCK && p.isSneaking() && p.hasPermission("chplay.admin")) return;
        e.setCancelled(true);
        find(p, b, k);
    }

    /** 모험 모드 등에서 좌클릭이 블록 이벤트로 안 올 때: 팔 휘두름 + 바라보는 블록 */
    @EventHandler
    public void onSwing(org.bukkit.event.player.PlayerAnimationEvent e) {
        Player p = e.getPlayer();
        if (heads.isEmpty()) return;
        Block b = p.getTargetBlockExact(5);
        if (b == null || !isHead(b.getType())) return;
        String k = key(b);
        if (!heads.contains(k)) return;
        if (p.isSneaking() && p.hasPermission("chplay.admin")) return;
        find(p, b, k);
    }

    private void find(Player p, Block b, String k) {
        long now = System.currentTimeMillis();
        Long cd = clickCd.get(p.getUniqueId());
        if (cd != null && now - cd < 400) return;
        clickCd.put(p.getUniqueId(), now);
        Set<String> f = found.computeIfAbsent(p.getUniqueId(), x -> new HashSet<>());
        int total = heads.size();
        if (!f.add(k)) {
            p.sendActionBar(Text.c("&7이미 찾은 머리예요 &8(" + count(p.getUniqueId()) + "/" + total + ")"));
            return;
        }
        int n = count(p.getUniqueId());
        Location c = b.getLocation().add(0.5, 0.4, 0.5);
        p.spawnParticle(Particle.HAPPY_VILLAGER, c, 20, 0.35, 0.35, 0.35, 0);
        p.spawnParticle(Particle.FIREWORK, c, 12, 0.2, 0.3, 0.2, 0.05);
        p.playSound(c, Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.2f, 1.4f);
        p.playSound(c, Sound.BLOCK_NOTE_BLOCK_CHIME, 0.2f, 1.2f + 0.8f * n / Math.max(1, total));
        p.showTitle(net.kyori.adventure.title.Title.title(Text.c("&6이스터에그 발견!"), Text.c("&f" + n + " / " + total),
                net.kyori.adventure.title.Title.Times.times(java.time.Duration.ofMillis(100), java.time.Duration.ofMillis(1500),
                        java.time.Duration.ofMillis(300))));
        long g = perHeadGold();
        if (g > 0) plugin.economy().deposit(p, g);
        plugin.msg(p, "&6[이스터에그] &f이스터에그 발견! &e" + n + "/" + total + (g > 0 ? " &6+" + Text.money(g) + "G" : ""));
        rewards(p, n, total);
        save();
    }

    /** 단계 보상 (한 번씩만) */
    private void rewards(Player p, int n, int total) {
        Set<String> c = claimed.computeIfAbsent(p.getUniqueId(), x -> new HashSet<>());
        if (total >= 2 && n >= half(total) && n < total && c.add("half")) {
            long min = halfFlyMin();
            if (min > 0 && plugin.fly() != null) {
                com.ch.play.mail.MailService.give(p, "이스터에그 절반 보상", plugin.fly().coupon(min * 60));
                plugin.msg(p, "&6[이스터에그] &f절반을 찾았어요! &b플라이 이용권 " + min + "분");
            }
        }
        if (n >= total && total > 0 && c.add("all")) {
            c.add("half");
            finishers.add(p.getUniqueId());
            int order = finishers.size();
            long g = allGold();
            if (g > 0) plugin.economy().deposit(p, g);
            if (plugin.getConfig().getBoolean("hidden-heads.complete-coupon", true) && plugin.cosBox() != null)
                com.ch.play.mail.MailService.give(p, "이스터에그 완주 보상", plugin.cosBox().coupon(1));
            grant(p, "hidden_all", plugin.getConfig().getString("hidden-heads.title", "&6[보물 사냥꾼]"));
            if (order <= 3) grant(p, "hidden_first", plugin.getConfig().getString("hidden-heads.first-title", "&d[전설의 탐험가]"));
            p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.2f, 1f);
            p.showTitle(net.kyori.adventure.title.Title.title(Text.c("&6&l모두 찾았어요!"), Text.c("&f서버 " + order + "번째 완주")));
            for (Player o : Bukkit.getOnlinePlayers())
                plugin.msg(o, "&6[이스터에그] &e" + p.getName() + "&f님이 이스터에그 " + total + "개를 모두 찾았어요! &7(서버 " + order + "번째)");
            plugin.msg(p, "&6[이스터에그] &a완주 보상: &6" + Text.money(g) + "G &f+ 칭호 + 치장 선택쿠폰 &7(우편함 확인)");
        }
    }

    private void grant(Player p, String id, String disp) {
        if (disp == null || disp.isBlank()) return;
        try {
            com.ch.rpgcore.CHRPGCore core = com.ch.rpgcore.CHRPGCore.get();
            if (core != null && core.social() != null && core.social().grant(p.getUniqueId(), id, disp, "이스터에그 찾기"))
                plugin.msg(p, "&6[이스터에그] &f칭호 " + disp + " &f을(를) 얻었어요!");
        } catch (Throwable t) {
            plugin.getLogger().warning("[이스터에그] 칭호 지급 실패: " + t);
        }
    }

    // ------------------------------------------------------------------ 명령어

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        String sub = a.length > 0 ? a[0] : "";
        boolean admin = s.hasPermission("chplay.admin");
        if (!admin || sub.isEmpty()) {
            if (s instanceof Player p) {
                int n = count(p.getUniqueId()), total = heads.size();
                plugin.msg(p, "&6[이스터에그] &f스폰 곳곳에 숨은 이스터에그를 찾아 눌러 보세요! &e" + n + "/" + total + " 찾음");
                plugin.msg(p, "&7머리 하나마다 " + Text.money(perHeadGold()) + "G · 절반 찾으면 플라이 " + halfFlyMin()
                        + "분 · 모두 찾으면 " + Text.money(allGold()) + "G + 칭호 + 치장 선택쿠폰");
            }
            if (admin) plugin.msg(s, "&8관리자: /숨은머리 표시 · 등록 · 삭제 · 목록 · 위치보기 · 초기화 <닉>");
            return true;
        }
        Player p = s instanceof Player pp ? pp : null;
        switch (sub) {
            case "표시" -> {
                if (p == null) return true;
                ItemStack it = p.getInventory().getItemInMainHand();
                if (!isHead(it.getType())) {
                    plugin.msg(p, "&c머리 블록을 손에 들고 써 주세요.");
                    return true;
                }
                ItemMeta m = it.getItemMeta();
                m.getPersistentDataContainer().set(markKey, PersistentDataType.BYTE, (byte) 1);
                List<net.kyori.adventure.text.Component> lore = m.lore() == null ? new ArrayList<>() : new ArrayList<>(m.lore());
                lore.add(Text.c("&6[이스터에그] &7설치하면 자동 등록"));
                m.lore(lore);
                it.setItemMeta(m);
                plugin.msg(p, "&6[이스터에그] &a표시했어요. &7이 머리를 설치하면 바로 등록돼요. (" + it.getAmount() + "개)");
            }
            case "등록", "삭제" -> {
                if (p == null) return true;
                Block b = p.getTargetBlockExact(6);
                if (b == null || !isHead(b.getType())) {
                    plugin.msg(p, "&c머리 블록을 바라보고 써 주세요.");
                    return true;
                }
                String k = key(b);
                if (sub.equals("등록")) plugin.msg(p, heads.add(k) ? "&a등록했어요. &7(" + heads.size() + "개)" : "&7이미 등록된 머리예요.");
                else plugin.msg(p, heads.remove(k) ? "&c등록을 풀었어요. &7(" + heads.size() + "개)" : "&7등록되지 않은 머리예요.");
                save();
            }
            case "목록" -> {
                plugin.msg(s, "&6[이스터에그] &f" + heads.size() + "개 · 모두 찾은 사람 " + finishers.size() + "명");
                int i = 1;
                for (String h : heads) plugin.msg(s, "&7" + (i++) + ". &f" + h.replace(",", " "));
            }
            case "위치보기" -> {
                if (p == null) return true;
                // 관리자에게만 10초 동안 빛 기둥
                final int[] t = {0};
                Bukkit.getScheduler().runTaskTimer(plugin, task -> {
                    if (++t[0] > 10 || !p.isOnline()) {
                        task.cancel();
                        return;
                    }
                    for (String h : heads) {
                        String[] q = h.split(",");
                        var w = Bukkit.getWorld(q[0]);
                        if (w == null || !w.equals(p.getWorld())) continue;
                        Location l = new Location(w, Integer.parseInt(q[1]) + 0.5, Integer.parseInt(q[2]) + 0.5, Integer.parseInt(q[3]) + 0.5);
                        if (l.distanceSquared(p.getLocation()) > 120 * 120) continue;
                        for (int yy = 0; yy < 6; yy++) p.spawnParticle(Particle.END_ROD, l.clone().add(0, yy * 0.6, 0), 1, 0, 0, 0, 0);
                    }
                }, 0L, 20L);
                plugin.msg(p, "&6[이스터에그] &710초 동안 나한테만 위치가 빛나요.");
            }
            case "초기화" -> {
                if (a.length < 2) {
                    plugin.msg(s, "&7/숨은머리 초기화 <닉>");
                    return true;
                }
                OfflinePlayer t = Bukkit.getOfflinePlayer(a[1]);
                found.remove(t.getUniqueId());
                claimed.remove(t.getUniqueId());
                save();
                plugin.msg(s, "&a" + a[1] + " 님의 이스터에그 기록을 지웠어요. &7(완주 순서 기록은 남아요)");
            }
            default -> plugin.msg(s, "&8/숨은머리 표시 · 등록 · 삭제 · 목록 · 위치보기 · 초기화 <닉>");
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        if (!s.hasPermission("chplay.admin")) return List.of();
        if (a.length == 1) return List.of("표시", "등록", "삭제", "목록", "위치보기", "초기화").stream().filter(x -> x.startsWith(a[0])).toList();
        if (a.length == 2 && a[0].equals("초기화")) return Bukkit.getOnlinePlayers().stream().map(Player::getName).filter(x -> x.startsWith(a[1])).toList();
        return List.of();
    }
}
