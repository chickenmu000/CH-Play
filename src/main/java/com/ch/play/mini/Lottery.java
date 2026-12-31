package com.ch.play.mini;

import com.ch.play.CHPlay;
import com.ch.play.Text;
import com.ch.play.mail.MailService;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 매일 추첨: 정해진 시간(기본 22:00)에 접속 중인 플레이어 중 몇 명을 뽑아 상품을 줘요.
 * 상품은 관리자가 손에 든 아이템을 등록하거나 골드로 등록해요 (가중치로 확률).
 */
public final class Lottery implements TabExecutor {

    /** 상품 하나: 아이템이거나 골드 */
    public static final class Prize {
        public ItemStack item;
        public long gold;
        public int weight;

        public String label() {
            if (item == null) return "&6" + Text.money(gold) + "G";
            String n = item.hasItemMeta() && item.getItemMeta().hasDisplayName()
                    ? net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer.legacyAmpersand().serialize(item.getItemMeta().displayName())
                    : "&f" + com.ch.play.Ko.name(item.getType());
            return n + (item.getAmount() > 1 ? " &7x" + item.getAmount() : "");
        }
    }

    private final CHPlay plugin;
    private final File file;
    private final List<Prize> prizes = new ArrayList<>();
    private String doneDay = "";
    private String warnedDay = "";
    private BukkitTask task;
    private boolean drawing;

    public Lottery(CHPlay plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "lottery.yml");
    }

    private LocalTime time() {
        try {
            return LocalTime.parse(plugin.getConfig().getString("lottery.time", "22:00"));
        } catch (Exception e) {
            return LocalTime.of(22, 0);
        }
    }

    private int winners() {
        return Math.max(1, plugin.getConfig().getInt("lottery.winners", 3));
    }

    // ------------------------------------------------------------------ 저장

    public void load() {
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        doneDay = y.getString("done-day", "");
        prizes.clear();
        ConfigurationSection s = y.getConfigurationSection("prizes");
        if (s != null) for (String k : s.getKeys(false)) {
            Prize p = new Prize();
            p.item = s.getItemStack(k + ".item");
            p.gold = Math.max(0, s.getLong(k + ".gold"));
            p.weight = Math.max(1, s.getInt(k + ".weight", 1));
            if (p.item != null || p.gold > 0) prizes.add(p);
        }
    }

    private void save() {
        YamlConfiguration y = new YamlConfiguration();
        y.set("done-day", doneDay);
        for (int i = 0; i < prizes.size(); i++) {
            Prize p = prizes.get(i);
            if (p.item != null) y.set("prizes." + i + ".item", p.item);
            else y.set("prizes." + i + ".gold", p.gold);
            y.set("prizes." + i + ".weight", p.weight);
        }
        try {
            y.save(file);
        } catch (IOException e) {
            plugin.getLogger().warning("lottery.yml 저장 실패: " + e.getMessage());
        }
    }

    public void start() {
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 60L, 20L);
    }

    public void shutdown() {
        if (task != null) task.cancel();
        save();
    }

    // ------------------------------------------------------------------ 시간표

    private void tick() {
        if (drawing || !plugin.getConfig().getBoolean("lottery.enabled", true)) return;
        LocalDateTime now = LocalDateTime.now(FishContest.KST);
        String day = now.toLocalDate().toString();
        LocalDateTime at = LocalDateTime.of(now.toLocalDate(), time());
        if (!day.equals(warnedDay) && !day.equals(doneDay) && !now.isBefore(at.minusMinutes(5)) && now.isBefore(at)) {
            warnedDay = day;
            broadcast("&d[추첨] &f5분 뒤 접속 중인 플레이어 중 &e" + winners() + "명&f을 뽑아 선물을 줘요!");
        }
        // 정각부터 10분 안에만 (그 사이 재시작해도 한 번은 열려요)
        if (!day.equals(doneDay) && !now.isBefore(at) && now.isBefore(at.plusMinutes(10))) {
            doneDay = day;
            save();
            draw();
        }
    }

    /** 뽑을 수 있는 사람 */
    private List<Player> candidates() {
        List<Player> l = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.getGameMode() == GameMode.SPECTATOR) continue;
            if (p.hasPermission("chplay.lottery.exclude")) continue;
            l.add(p);
        }
        return l;
    }

    // ------------------------------------------------------------------ 추첨

    private void draw() {
        List<Player> pool = candidates();
        if (pool.isEmpty()) {
            plugin.getLogger().info("[추첨] 접속한 사람이 없어서 건너뛰었어요.");
            return;
        }
        drawing = true;
        broadcast("&d[추첨] &f오늘의 추첨을 시작할게요! &7(" + pool.size() + "명 중 " + Math.min(winners(), pool.size()) + "명)");
        // 룰렛처럼 이름이 바뀌다가 멈춰요 (3초)
        final int[] t = {0};
        final List<String> names = pool.stream().map(Player::getName).toList();
        Bukkit.getScheduler().runTaskTimer(plugin, task -> {
            t[0]++;
            if (t[0] <= 15) {
                String n = names.get(ThreadLocalRandom.current().nextInt(names.size()));
                for (Player p : Bukkit.getOnlinePlayers()) {
                    p.showTitle(Title.title(Text.c("&d&l추첨 중..."), Text.c("&f" + n),
                            Title.Times.times(Duration.ZERO, Duration.ofMillis(400), Duration.ZERO)));
                    p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_HAT, 0.2f, 1.2f + t[0] * 0.04f);
                }
                return;
            }
            task.cancel();
            try {
                reveal();
            } finally {
                drawing = false;
            }
        }, 0L, 4L);
    }

    private void reveal() {
        // 추첨 도중 나간 사람은 빼고 다시 확인
        List<Player> pool = candidates();
        if (pool.isEmpty()) return;
        List<Player> won = pick(pool, winners(), ThreadLocalRandom.current());
        StringBuilder disc = new StringBuilder("🎁 **오늘의 추첨** 당첨:");
        List<String> shown = new ArrayList<>();
        for (Player w : won) {
            Prize pr = roll(ThreadLocalRandom.current());
            String label;
            if (pr == null) {
                long g = Math.max(0, plugin.getConfig().getLong("lottery.default-gold", 10000));
                plugin.economy().deposit(w, g);
                label = "&6" + Text.money(g) + "G";
            } else if (pr.item == null) {
                plugin.economy().deposit(w, pr.gold);
                label = pr.label();
            } else {
                MailService.give(w, "오늘의 추첨 선물", pr.item.clone());
                label = pr.label();
            }
            shown.add(w.getName());
            broadcast("&d[추첨] &e" + w.getName() + "&f님 당첨! &7→ " + label);
            disc.append(" ").append(w.getName()).append(" (").append(Text.plainName(label)).append(")");
            w.showTitle(Title.title(Text.c("&d&l당첨!"), Text.c(label),
                    Title.Times.times(Duration.ofMillis(200), Duration.ofSeconds(3), Duration.ofMillis(500))));
            w.playSound(w.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.2f, 1.2f);
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (won.contains(p)) continue;
            p.showTitle(Title.title(Text.c("&d추첨 결과"), Text.c("&f" + String.join(", ", shown)),
                    Title.Times.times(Duration.ofMillis(200), Duration.ofSeconds(3), Duration.ofMillis(500))));
            p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.2f, 1.5f);
        }
        FishContest.discord(disc.toString());
    }

    /** 겹치지 않게 n명 */
    static <T> List<T> pick(List<T> pool, int n, Random r) {
        List<T> l = new ArrayList<>(pool);
        Collections.shuffle(l, r);
        return new ArrayList<>(l.subList(0, Math.min(n, l.size())));
    }

    /** 가중치로 상품 하나 (없으면 null) */
    Prize roll(Random r) {
        return roll(prizes, r);
    }

    static Prize roll(List<Prize> list, Random r) {
        int sum = 0;
        for (Prize p : list) sum += Math.max(1, p.weight);
        if (sum <= 0) return null;
        int x = r.nextInt(sum);
        for (Prize p : list) {
            x -= Math.max(1, p.weight);
            if (x < 0) return p;
        }
        return null;
    }

    private void broadcast(String s) {
        for (Player p : Bukkit.getOnlinePlayers()) plugin.msg(p, s);
        Bukkit.getConsoleSender().sendMessage(Text.c(s));
    }

    // ------------------------------------------------------------------ 명령어

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (cmd.getName().equals("추첨")) {
            plugin.msg(s, "&d[추첨] &f매일 &e" + time() + "&f에 접속 중인 플레이어 중 &e" + winners() + "명&f을 뽑아 선물을 줘요.");
            if (prizes.isEmpty()) plugin.msg(s, "&7상품: " + Text.money(plugin.getConfig().getLong("lottery.default-gold", 10000)) + "G");
            else {
                int sum = prizes.stream().mapToInt(p -> Math.max(1, p.weight)).sum();
                for (Prize p : prizes) plugin.msg(s, "&7- " + p.label() + " &8(" + Math.round(p.weight * 1000.0 / sum) / 10.0 + "%)");
            }
            return true;
        }
        if (!s.hasPermission("chplay.admin")) {
            plugin.msg(s, "&c권한이 없어요.");
            return true;
        }
        String sub = a.length > 0 ? a[0] : "";
        switch (sub) {
            case "추가" -> {
                if (!(s instanceof Player p)) return true;
                ItemStack hand = p.getInventory().getItemInMainHand();
                if (hand.getType().isAir()) {
                    plugin.msg(p, "&c상품으로 넣을 아이템을 손에 들어 주세요. (들고 있는 개수 그대로 들어가요)");
                    return true;
                }
                Prize pr = new Prize();
                pr.item = hand.clone();
                pr.weight = a.length > 1 ? num(a[1], 1) : 1;
                prizes.add(pr);
                save();
                plugin.msg(p, "&d[추첨] &f상품 추가: " + pr.label() + " &7(가중치 " + pr.weight + ")");
            }
            case "골드" -> {
                long g = a.length > 1 ? num(a[1], 0) : 0;
                if (g <= 0) {
                    plugin.msg(s, "&7/추첨관리 골드 <금액> [가중치]");
                    return true;
                }
                Prize pr = new Prize();
                pr.gold = g;
                pr.weight = a.length > 2 ? num(a[2], 1) : 1;
                prizes.add(pr);
                save();
                plugin.msg(s, "&d[추첨] &f상품 추가: " + pr.label() + " &7(가중치 " + pr.weight + ")");
            }
            case "목록" -> {
                if (prizes.isEmpty()) plugin.msg(s, "&7등록된 상품이 없어요. 기본으로 골드를 줘요.");
                for (int i = 0; i < prizes.size(); i++)
                    plugin.msg(s, "&e" + (i + 1) + ". &f" + prizes.get(i).label() + " &7(가중치 " + prizes.get(i).weight + ")");
            }
            case "삭제" -> {
                int i = a.length > 1 ? num(a[1], 0) - 1 : -1;
                if (i < 0 || i >= prizes.size()) {
                    plugin.msg(s, "&7/추첨관리 삭제 <번호> &8(번호는 /추첨관리 목록)");
                    return true;
                }
                Prize pr = prizes.remove(i);
                save();
                plugin.msg(s, "&d[추첨] &f상품을 뺐어요: " + pr.label());
            }
            case "지금" -> {
                if (drawing) plugin.msg(s, "&c지금 추첨 중이에요.");
                else draw();
            }
            default -> {
                plugin.msg(s, "&d[추첨 관리]");
                plugin.msg(s, "&7/추첨관리 추가 [가중치] &8- 손에 든 아이템을 상품으로");
                plugin.msg(s, "&7/추첨관리 골드 <금액> [가중치] &8- 골드 상품");
                plugin.msg(s, "&7/추첨관리 목록 · 삭제 <번호> · 지금 &8(바로 추첨)");
                plugin.msg(s, "&8시간·인원은 config의 lottery.time · lottery.winners");
            }
        }
        return true;
    }

    private static int num(String s, int def) {
        try {
            return Math.max(1, Integer.parseInt(s.replace(",", "")));
        } catch (NumberFormatException e) {
            return def;
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        if (cmd.getName().equals("추첨관리") && a.length == 1)
            return List.of("추가", "골드", "목록", "삭제", "지금").stream().filter(x -> x.startsWith(a[0])).toList();
        return List.of();
    }
}
