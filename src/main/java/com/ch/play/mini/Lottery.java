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
import java.util.UUID;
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
        /** 몇 회차 상품인지 (1~3) */
        public int round = 1;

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
    private boolean seeded;
    private boolean flyMigrated;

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

    // ------------------------------------------------------------------ 저장

    public void load() {
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        doneDay = y.getString("done-day", "");
        seeded = y.getBoolean("seeded-v2", false);
        prizes.clear();
        ConfigurationSection s = y.getConfigurationSection("prizes");
        if (s != null) for (String k : s.getKeys(false)) {
            Prize p = new Prize();
            p.item = s.getItemStack(k + ".item");
            p.gold = Math.max(0, s.getLong(k + ".gold"));
            p.weight = Math.max(1, s.getInt(k + ".weight", 1));
            p.round = Math.max(1, s.getInt(k + ".round", 3));
            if (p.item != null || p.gold > 0) prizes.add(p);
        }
        if (!y.getBoolean("seeded-v2", false)) {
            seedDefaults();
            save();
        }
        if (!y.getBoolean("fly10-v1", false)) {
            flyMigrated = true;
            migrateFly();
            save();
        }
    }

    /** 처음 한 번: 기본 상품 (관리자가 /추첨관리 로 바꿀 수 있어요) */
    private void seedDefaults() {
        seeded = true;
        gold(1, 10000, 3);
        if (plugin.fly() != null) item(1, flyCoupons(3), 3);
        item(1, com.ch.play.station.Materials.abyssShard(3), 2);
        gold(2, 30000, 3);
        if (plugin.fly() != null) item(2, flyCoupons(6), 2);
        item(2, com.ch.play.station.Materials.abyssShard(8), 2);
        if (plugin.cosBox() != null) item(3, plugin.cosBox().coupon(1), 2);
        item(3, com.ch.play.station.Materials.abyssEssence(1), 2);
        gold(3, 70000, 2);
    }

    /** 10분 플라이 이용권 n장 */
    private ItemStack flyCoupons(int n) {
        ItemStack it = plugin.fly().coupon(600);
        it.setAmount(Math.max(1, Math.min(64, n)));
        return it;
    }

    /** 예전 기본값(1시간 · 3시간 이용권)을 10분짜리 여러 장으로 */
    private boolean migrateFly() {
        if (plugin.fly() == null) return false;
        boolean any = false;
        for (Prize p : prizes) {
            if (p.item == null) continue;
            long sec = plugin.fly().couponSeconds(p.item);
            if (sec <= 600) continue;
            int n = sec == 3600 ? 3 : sec == 3 * 3600 ? 6 : (int) Math.max(1, sec * p.item.getAmount() / 600);
            p.item = flyCoupons(n);
            any = true;
        }
        return any;
    }

    private void gold(int round, long g, int w) {
        Prize p = new Prize();
        p.gold = g;
        p.weight = w;
        p.round = round;
        prizes.add(p);
    }

    private void item(int round, ItemStack it, int w) {
        if (it == null) return;
        Prize p = new Prize();
        p.item = it;
        p.weight = w;
        p.round = round;
        prizes.add(p);
    }

    private void save() {
        YamlConfiguration y = new YamlConfiguration();
        y.set("done-day", doneDay);
        y.set("seeded-v2", seeded || !prizes.isEmpty());
        y.set("fly10-v1", true);
        for (int i = 0; i < prizes.size(); i++) {
            Prize p = prizes.get(i);
            if (p.item != null) y.set("prizes." + i + ".item", p.item);
            else y.set("prizes." + i + ".gold", p.gold);
            y.set("prizes." + i + ".weight", p.weight);
            y.set("prizes." + i + ".round", p.round);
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
            broadcast("&d[추첨] &f5분 뒤 접속 중인 사람 중에서 룰렛을 &e" + rounds() + "번&f 돌려 선물을 줘요!");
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
            if (p.isOp() || p.hasPermission("chplay.lottery.exclude")) continue;
            l.add(p);
        }
        return l;
    }

    // ------------------------------------------------------------------ 추첨

    private int rounds() {
        return Math.max(1, Math.min(10, plugin.getConfig().getInt("lottery.winners", 3)));
    }

    private static final long SPIN_MS = 7000, PAUSE_MS = 3500, PRIZE_MS = 4000;

    private void draw() {
        if (candidates().isEmpty()) {
            plugin.getLogger().info("[추첨] 접속한 사람이 없어서 건너뛰었어요.");
            return;
        }
        drawing = true;
        giveAttendance();
        broadcast("&d[추첨] &f오늘의 추첨을 시작할게요! &7(총 " + rounds() + "번 · 같은 사람이 또 뽑힐 수도 있어요)");
        Bukkit.getScheduler().runTaskLater(plugin, () -> round(1), 40L);
    }

    /** 한 회차: 룰렛 → 당첨 → 다음 회차 */
    private void round(int r) {
        List<Player> pool = candidates();
        if (pool.isEmpty()) {
            drawing = false;
            return;
        }
        int total = rounds();
        Player win = pool.get(ThreadLocalRandom.current().nextInt(pool.size()));
        Prize pr = roll(r, ThreadLocalRandom.current());
        String label = pr == null ? "&6" + Text.money(defaultGold()) + "G" : pr.label();
        String plainLabel = Text.plainName(label);

        // 원판에 올릴 이름 (너무 많으면 48명까지, 당첨자는 꼭 포함)
        List<String> names = new ArrayList<>();
        List<Player> shown = new ArrayList<>(pool);
        Collections.shuffle(shown);
        if (shown.size() > 48) {
            shown = new ArrayList<>(shown.subList(0, 48));
            if (!shown.contains(win)) shown.set(0, win);
            Collections.shuffle(shown);
        }
        for (Player p : shown) names.add(p.getName());
        int idx = shown.indexOf(win);
        // 경품 다이얼에 올릴 이 회차 상품들
        List<Prize> pool2 = roundPrizes(r);
        List<String> plabels = new ArrayList<>();
        for (Prize x : pool2) plabels.add(safe(Text.plainName(x.label())));
        int pidx = pr == null ? -1 : pool2.indexOf(pr);
        boolean dial = pidx >= 0 && plabels.size() > 1;
        long prizeMs = dial ? PRIZE_MS : 0;
        long wheelDelay = dial ? PRIZE_MS + 500 : 0;
        String pkt = "lottery_spin|" + r + "|" + total + "|" + safe(plainLabel) + "|" + idx + "|"
                + String.join(";", names) + "|" + SPIN_MS + "|" + (dial ? pidx : 0) + "|"
                + (dial ? String.join(";", plabels) : safe(plainLabel)) + "|" + prizeMs;

        broadcast("&d[추첨] &f" + r + "회차 시작!");
        List<Player> plain = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (com.ch.play.Net.modded(p)) com.ch.play.Net.send(p, pkt);
            else plain.add(p);
        }
        // 모드 없는 사람: 화면 제목으로 이름이 바뀌다가 멈춰요
        final List<String> nm = names;
        final int[] t = {0};
        int prizeSteps = (int) (wheelDelay / 200);
        int steps = prizeSteps + (int) (SPIN_MS / 200);
        Bukkit.getScheduler().runTaskTimer(plugin, task -> {
            t[0]++;
            if (t[0] > steps) {
                task.cancel();
                return;
            }
            String n;
            String head;
            if (t[0] <= prizeSteps) {
                head = "&d&l" + r + "회차 상품";
                n = t[0] == prizeSteps ? label : "&f" + plabels.get(ThreadLocalRandom.current().nextInt(plabels.size()));
            } else {
                head = "&d&l추첨 " + r + "/" + total;
                n = "&f" + nm.get(ThreadLocalRandom.current().nextInt(nm.size()));
            }
            for (Player p : plain) {
                if (!p.isOnline()) continue;
                p.showTitle(Title.title(Text.c(head), Text.c(n),
                        Title.Times.times(Duration.ZERO, Duration.ofMillis(400), Duration.ZERO)));
                p.playSound(p.getLocation(), t[0] <= prizeSteps ? Sound.BLOCK_NOTE_BLOCK_PLING : Sound.BLOCK_NOTE_BLOCK_HAT, 0.2f, 1.0f + t[0] * 0.6f / steps);
            }
        }, 0L, 4L);

        UUID wid = win.getUniqueId();
        String wname = win.getName();
        Bukkit.getScheduler().runTaskLater(plugin, () -> broadcast("&d[추첨] &f" + r + "회차 상품: " + label), wheelDelay / 50 + 2);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            try {
                give(wid, wname, pr);
                broadcast("&d[추첨] &f" + r + "회차 당첨: &e" + wname + " &7→ " + label);
                FishContest.discord("🎁 **오늘의 추첨 " + r + "회차** 당첨: " + wname + " (" + plainLabel + ")");
                for (Player p : plain) {
                    if (!p.isOnline()) continue;
                    p.showTitle(Title.title(Text.c(p.getUniqueId().equals(wid) ? "&d&l당첨!" : "&e" + wname + " &f당첨!"), Text.c(label),
                            Title.Times.times(Duration.ofMillis(100), Duration.ofMillis(2500), Duration.ofMillis(400))));
                    p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.2f, 1.2f);
                }
                Player wp = Bukkit.getPlayer(wid);
                if (wp != null) wp.playSound(wp.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.2f, 1.2f);
            } catch (Throwable ex) {
                plugin.getLogger().warning("[추첨] 지급 오류: " + ex);
            }
            if (r < total) Bukkit.getScheduler().runTaskLater(plugin, () -> round(r + 1), PAUSE_MS / 50);
            else drawing = false;
        }, (wheelDelay + SPIN_MS) / 50 + 4);
    }

    private static String safe(String s) {
        return s.replace("|", "/").replace(";", ",");
    }

    private List<Prize> roundPrizes(int round) {
        List<Prize> l = new ArrayList<>();
        for (Prize p : prizes) if (p.round == round) l.add(p);
        if (l.isEmpty()) l.addAll(prizes);
        return l;
    }

    /** 추첨 시간에 접속한 모든 사람: 확정 보상 플라이 이용권 */
    private void giveAttendance() {
        long min = Math.max(0, plugin.getConfig().getLong("lottery.attend-fly-minutes", 30));
        if (min <= 0 || plugin.fly() == null) return;
        int n = 0;
        for (Player p : Bukkit.getOnlinePlayers()) {
            MailService.give(p, "추첨 참여 선물", plugin.fly().coupon(min * 60));
            plugin.msg(p, "&d[추첨] &f참여 선물로 &b플라이 이용권 " + com.ch.play.life.FlyService.format(min * 60) + "&f을 받았어요!");
            n++;
        }
        plugin.getLogger().info("[추첨] 참여 선물 " + n + "명");
    }

    private long defaultGold() {
        return Math.max(0, plugin.getConfig().getLong("lottery.default-gold", 10000));
    }

    /** 나갔어도 받게: 골드는 계좌로, 아이템은 우편함 */
    private void give(UUID id, String name, Prize pr) {
        Player p = Bukkit.getPlayer(id);
        long g = pr == null ? defaultGold() : pr.item == null ? pr.gold : 0;
        if (g > 0) plugin.economy().deposit(Bukkit.getOfflinePlayer(id), g);
        if (pr != null && pr.item != null) {
            if (p != null) MailService.give(p, "오늘의 추첨 선물", pr.item.clone());
            else if (plugin.mail() != null)
                plugin.mail().send(id, "시스템", "오늘의 추첨 선물", "추첨에 당첨됐어요!", 0, List.of(pr.item.clone()));
        }
        plugin.getLogger().info("[추첨] " + name + " 당첨: " + (pr == null ? g + "G" : Text.plainName(pr.label())));
    }

    /** 겹치지 않게 n명 */
    static <T> List<T> pick(List<T> pool, int n, Random r) {
        List<T> l = new ArrayList<>(pool);
        Collections.shuffle(l, r);
        return new ArrayList<>(l.subList(0, Math.min(n, l.size())));
    }

    /** 이 회차 상품 중 가중치로 하나 (회차 상품이 없으면 전체에서, 그래도 없으면 null) */
    Prize roll(int round, Random r) {
        List<Prize> l = roundPrizes(round);
        return l.isEmpty() ? null : roll(l, r);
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
            plugin.msg(s, "&d[추첨] &f매일 &e" + time() + "&f에 접속 중인 사람 중에서 룰렛을 &e" + rounds() + "번&f 돌려요. &7(같은 사람이 또 뽑힐 수 있어요)");
            long am = plugin.getConfig().getLong("lottery.attend-fly-minutes", 30);
            if (am > 0) plugin.msg(s, "&7그 시간에 접속해 있으면 모두 &b플라이 이용권 " + am + "분&7을 받아요.");
            showPrizes(s, false);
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
                int round = a.length > 1 ? num(a[1], 0) : 0;
                if (hand.getType().isAir() || round < 1 || round > rounds()) {
                    plugin.msg(p, "&7/추첨관리 추가 <회차 1~" + rounds() + "> [가중치] &8- 손에 든 아이템(개수 그대로)을 상품으로");
                    return true;
                }
                Prize pr = new Prize();
                pr.item = hand.clone();
                pr.round = round;
                pr.weight = a.length > 2 ? num(a[2], 1) : 1;
                prizes.add(pr);
                save();
                plugin.msg(p, "&d[추첨] &f" + round + "회차 상품 추가: " + pr.label() + " &7(가중치 " + pr.weight + ")");
            }
            case "골드" -> {
                int round = a.length > 1 ? num(a[1], 0) : 0;
                long g = a.length > 2 ? num(a[2], 0) : 0;
                if (g <= 0 || round < 1 || round > rounds()) {
                    plugin.msg(s, "&7/추첨관리 골드 <회차> <금액> [가중치]");
                    return true;
                }
                Prize pr = new Prize();
                pr.gold = g;
                pr.round = round;
                pr.weight = a.length > 3 ? num(a[3], 1) : 1;
                prizes.add(pr);
                save();
                plugin.msg(s, "&d[추첨] &f" + round + "회차 상품 추가: " + pr.label() + " &7(가중치 " + pr.weight + ")");
            }
            case "목록" -> showPrizes(s, true);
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
                plugin.msg(s, "&7/추첨관리 추가 <회차> [가중치] &8- 손에 든 아이템을 상품으로");
                plugin.msg(s, "&7/추첨관리 골드 <회차> <금액> [가중치] &8- 골드 상품");
                plugin.msg(s, "&7/추첨관리 목록 · 삭제 <번호> · 지금 &8(바로 추첨)");
                plugin.msg(s, "&8시간 · 회차 수는 config의 lottery.time · lottery.winners");
            }
        }
        return true;
    }

    private void showPrizes(CommandSender s, boolean admin) {
        if (prizes.isEmpty()) {
            plugin.msg(s, "&7상품: " + Text.money(defaultGold()) + "G");
            return;
        }
        for (int r = 1; r <= rounds(); r++) {
            List<Prize> l = new ArrayList<>();
            for (Prize p : prizes) if (p.round == r) l.add(p);
            if (l.isEmpty()) continue;
            int sum = l.stream().mapToInt(p -> Math.max(1, p.weight)).sum();
            plugin.msg(s, "&d" + r + "회차");
            for (Prize p : l)
                plugin.msg(s, "&7 " + (admin ? (prizes.indexOf(p) + 1) + ". " : "- ") + p.label() + " &8("
                        + Math.round(Math.max(1, p.weight) * 1000.0 / sum) / 10.0 + "%)");
        }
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
