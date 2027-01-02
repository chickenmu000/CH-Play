package com.ch.play.life;

import com.ch.play.CHPlay;
import com.ch.play.Text;
import com.ch.play.station.StationMenu;
import org.bukkit.Bukkit;
import org.bukkit.Material;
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
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

import java.io.File;
import java.io.IOException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

/**
 * 일일 의뢰 게시판 (/의뢰, 또는 관리자가 정한 게시판 블록 우클릭)
 *   매일 00시(한국 시간)에 바뀌어요. 모두 같은 의뢰를 받아요.
 *   daily.yml: count (하루 의뢰 수), tasks (의뢰 목록 - type · amount · name · gold · exp · icon)
 *   type: capture(펠 포획) · collect(작업장 생산품 받기) · craft(제작대 완성품 받기) · kill(adventure 몬스터) · pet(펠 쓰다듬기) · guestbook(방명록 글) · fish(낚시) · fishsell(물고기 판매 마리 수) · expedition(원정 보상 받기) · like(마을 좋아요)
 */
public final class DailyService implements Listener, TabExecutor {

    public record Task(String id, String type, int amount, String name, double gold, int exp, Material icon) {}

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");

    private final CHPlay plugin;
    private final List<Task> pool = new ArrayList<>();
    private final Set<String> boards = new HashSet<>();
    private int count = 3;
    private String today = "";
    private List<Task> todays = List.of();

    /** 플레이어 진행: day, progress(id → n), claimed */
    private static final class Prog {
        String day = "";
        final Map<String, Integer> progress = new HashMap<>();
        final Set<String> claimed = new HashSet<>();
    }

    private final Map<UUID, Prog> progs = new HashMap<>();

    public DailyService(CHPlay plugin) {
        this.plugin = plugin;
    }

    private static String dateKey() {
        return LocalDate.now(KST).toString();
    }

    // ------------------------------------------------------------------ 설정

    private File file() { return new File(plugin.getDataFolder(), "daily.yml"); }

    public void load() {
        if (!file().exists()) writeDefaults();
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file());
        // 한 달 밸런스: 의뢰 골드 2배 (한 번만)
        if (!y.getBoolean("_gold-x2", false)) {
            ConfigurationSection t2 = y.getConfigurationSection("tasks");
            if (t2 != null) for (String id : t2.getKeys(false)) t2.set(id + ".gold", Math.round(t2.getDouble(id + ".gold", 0) * 2));
            y.set("_gold-x2", true);
            try {
                y.save(file());
            } catch (IOException e) {
                plugin.getLogger().warning("daily.yml 저장 실패: " + e.getMessage());
            }
        }
        count = Math.max(1, Math.min(7, y.getInt("count", 3)));
        pool.clear();
        ConfigurationSection ts = y.getConfigurationSection("tasks");
        if (ts != null) for (String id : ts.getKeys(false)) {
            ConfigurationSection s = ts.getConfigurationSection(id);
            if (s == null) continue;
            Material icon = Material.matchMaterial(s.getString("icon", "PAPER"));
            pool.add(new Task(id, s.getString("type", "collect"), Math.max(1, s.getInt("amount", 1)), s.getString("name", id),
                    Math.max(0, s.getDouble("gold", 0)), Math.max(0, s.getInt("exp", 0)), icon == null ? Material.PAPER : icon));
        }
        boards.clear();
        boards.addAll(y.getStringList("boards"));
        today = "";
        roll();
    }

    private void saveBoards() {
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file());
        y.set("boards", new ArrayList<>(boards));
        try {
            y.save(file());
        } catch (IOException e) {
            plugin.getLogger().warning("daily.yml 저장 실패: " + e.getMessage());
        }
    }

    private void writeDefaults() {
        YamlConfiguration y = new YamlConfiguration();
        y.options().setHeader(List.of(
                "일일 의뢰 (매일 00시 한국 시간에 count 개를 골라요)",
                "type: capture(펠 포획) collect(작업장 생산품 받기) craft(제작대 완성품 받기) kill(adventure 몬스터) pet(펠 쓰다듬기) guestbook(방명록 글) · like(마을 좋아요)",
                "gold: 골드 보상, exp: 개척 경험치 보상, icon: 아이템 종류"));
        y.set("count", 3);
        Object[][] d = {
                {"포획1", "capture", 1, "펠 1마리 잡기", 100, 30, "ENDER_EYE"},
                {"포획3", "capture", 3, "펠 3마리 잡기", 300, 80, "ENDER_EYE"},
                {"수확50", "collect", 50, "작업장 생산품 50개 받기", 150, 40, "HOPPER"},
                {"수확150", "collect", 150, "작업장 생산품 150개 받기", 350, 90, "HOPPER"},
                {"제작20", "craft", 20, "제작대 완성품 20개 받기", 200, 50, "CRAFTING_TABLE"},
                {"사냥10", "kill", 10, "모험 월드 몬스터 10마리", 150, 40, "IRON_SWORD"},
                {"사냥30", "kill", 30, "모험 월드 몬스터 30마리", 350, 90, "DIAMOND_SWORD"},
                {"쓰다듬3", "pet", 3, "일하는 펠 3번 쓰다듬기", 80, 20, "PINK_DYE"},
                {"방명록1", "guestbook", 1, "다른 마을 방명록에 글 남기기", 100, 25, "WRITABLE_BOOK"},
                {"좋아요3", "like", 3, "다른 마을 3곳에 좋아요 누르기", 100, 25, "PINK_TULIP"},
                {"낚시5", "fish", 5, "물고기 5마리 낚기", 150, 40, "FISHING_ROD"},
                {"낚시15", "fish", 15, "물고기 15마리 낚기", 350, 90, "FISHING_ROD"},
                {"원정1", "expedition", 1, "펠 원정 1번 다녀오기", 200, 50, "CARTOGRAPHY_TABLE"}};
        for (Object[] t : d) {
            String b = "tasks." + t[0] + ".";
            y.set(b + "type", t[1]);
            y.set(b + "amount", t[2]);
            y.set(b + "name", t[3]);
            y.set(b + "gold", t[4]);
            y.set(b + "exp", t[5]);
            y.set(b + "icon", t[6]);
        }
        y.set("boards", new ArrayList<String>());
        try {
            plugin.getDataFolder().mkdirs();
            y.save(file());
        } catch (IOException e) {
            plugin.getLogger().warning("daily.yml 저장 실패: " + e.getMessage());
        }
    }

    /** 오늘 의뢰 고르기 (날짜로 정해서 모두 같아요) */
    private void roll() {
        String d = dateKey();
        if (d.equals(today)) return;
        boolean changed = !today.isEmpty();
        today = d;
        List<Task> copy = new ArrayList<>(pool);
        Collections.shuffle(copy, new Random(d.hashCode() * 31L + 7));
        // 같은 종류는 하루에 하나만
        List<Task> pick = new ArrayList<>();
        Set<String> types = new HashSet<>();
        for (Task t : copy) {
            if (pick.size() >= count) break;
            if (types.add(t.type())) pick.add(t);
        }
        for (Task t : copy) {
            if (pick.size() >= count) break;
            if (!pick.contains(t)) pick.add(t);
        }
        todays = pick;
        if (changed) {
            for (Player p : Bukkit.getOnlinePlayers()) plugin.msg(p, "&e[의뢰] &f오늘의 의뢰가 새로 나왔어요! &7(/의뢰)");
        }
    }

    public void start() {
        Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            roll();
        }, 200L, 200L);
    }

    // ------------------------------------------------------------------ 진행

    private File progFile(UUID id) { return new File(plugin.getDataFolder(), "daily/" + id + ".yml"); }

    private Prog prog(UUID id) {
        roll();
        Prog pg = progs.computeIfAbsent(id, k -> {
            Prog n = new Prog();
            File f = progFile(k);
            if (f.exists()) {
                YamlConfiguration y = YamlConfiguration.loadConfiguration(f);
                n.day = y.getString("day", "");
                ConfigurationSection ps = y.getConfigurationSection("progress");
                if (ps != null) for (String t : ps.getKeys(false)) n.progress.put(t, ps.getInt(t));
                n.claimed.addAll(y.getStringList("claimed"));
            }
            return n;
        });
        if (!today.equals(pg.day)) {
            pg.day = today;
            pg.progress.clear();
            pg.claimed.clear();
        }
        return pg;
    }

    private void saveProg(UUID id) {
        Prog pg = progs.get(id);
        if (pg == null) return;
        YamlConfiguration y = new YamlConfiguration();
        y.set("day", pg.day);
        for (Map.Entry<String, Integer> en : pg.progress.entrySet()) y.set("progress." + en.getKey(), en.getValue());
        y.set("claimed", new ArrayList<>(pg.claimed));
        try {
            progFile(id).getParentFile().mkdirs();
            y.save(progFile(id));
        } catch (IOException e) {
            plugin.getLogger().warning("의뢰 저장 실패: " + e.getMessage());
        }
    }

    /** 다른 기능에서 불러요: 이 종류 의뢰 진행 +n */
    public void progress(Player p, String type, int n) {
        if (p != null && n > 0 && plugin.achievements() != null) plugin.achievements().add(p, type, n);
        if (p == null || n <= 0) return;
        Prog pg = prog(p.getUniqueId());
        boolean any = false;
        for (Task t : todays) {
            if (!t.type().equals(type) || pg.claimed.contains(t.id())) continue;
            int before = pg.progress.getOrDefault(t.id(), 0);
            if (before >= t.amount()) continue;
            int now = Math.min(t.amount(), before + n);
            pg.progress.put(t.id(), now);
            any = true;
            if (now >= t.amount()) {
                p.sendActionBar(Text.c("&e[의뢰] &f" + t.name() + " &a완료! &7(/의뢰 에서 보상 받기)"));
                p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.2f, 1.4f);
            }
        }
        if (any) saveProg(p.getUniqueId());
    }

    private void claim(Player p, Task t) {
        Prog pg = prog(p.getUniqueId());
        if (pg.claimed.contains(t.id()) || pg.progress.getOrDefault(t.id(), 0) < t.amount()) return;
        pg.claimed.add(t.id());
        saveProg(p.getUniqueId());
        if (plugin.achievements() != null) plugin.achievements().add(p, "daily", 1);
        if (t.gold() > 0) plugin.economy().deposit(p, t.gold());
        if (t.exp() > 0) plugin.pioneer().addExp(p, t.exp(), "의뢰");
        long fly = Math.max(0, plugin.getConfig().getLong("fly.daily-minutes", 5)) * 60;
        if (fly > 0 && plugin.fly() != null) plugin.fly().add(p.getUniqueId(), fly);
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.2f, 1.5f);
        plugin.msg(p, "&e[의뢰] &f" + t.name() + " &a보상: " + (t.gold() > 0 ? "&6" + Text.money(t.gold()) + "G " : "")
                + (t.exp() > 0 ? "&b개척 경험치 " + t.exp() : "")
                + (fly > 0 && plugin.fly() != null ? " &b플라이 " + com.ch.play.life.FlyService.format(fly) : ""));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        saveProg(e.getPlayer().getUniqueId());
        progs.remove(e.getPlayer().getUniqueId());
    }

    // ------------------------------------------------------------------ 게시판 블록

    private static String key(Block b) {
        return b.getWorld().getName() + "," + b.getX() + "," + b.getY() + "," + b.getZ();
    }

    public boolean isBoard(Block b) {
        return b != null && boards.contains(key(b));
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getAction() != org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK || e.getClickedBlock() == null) return;
        if (!boards.contains(key(e.getClickedBlock()))) return;
        e.setCancelled(true);
        if (e.getHand() == EquipmentSlot.HAND) new Gui(e.getPlayer()).open();
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        if (!boards.contains(key(e.getBlock()))) return;
        if (!e.getPlayer().hasPermission("chplay.admin")) {
            e.setCancelled(true);
            return;
        }
        boards.remove(key(e.getBlock()));
        saveBoards();
        plugin.msg(e.getPlayer(), "&7의뢰 게시판을 지웠어요.");
    }

    // ------------------------------------------------------------------ 창

    private final class Gui implements InventoryHolder, StationMenu {
        private final Player viewer;
        private final Inventory inv;

        Gui(Player viewer) {
            this.viewer = viewer;
            this.inv = Bukkit.createInventory(this, 27, Text.c("&8오늘의 의뢰"));
        }

        @Override
        public Inventory getInventory() { return inv; }

        void open() {
            render();
            viewer.openInventory(inv);
        }

        int[] slots() {
            int n = todays.size();
            int[] out = new int[n];
            int start = 13 - (n - 1);
            for (int i = 0; i < n; i++) out[i] = Math.max(9, Math.min(17, start + i * 2));
            return out;
        }

        void render() {
            inv.clear();
            for (int i = 0; i < 27; i++) inv.setItem(i, Text.item(Material.BROWN_STAINED_GLASS_PANE, " ", List.of()));
            Prog pg = prog(viewer.getUniqueId());
            int[] slots = slots();
            for (int i = 0; i < todays.size(); i++) {
                Task t = todays.get(i);
                int have = pg.progress.getOrDefault(t.id(), 0);
                boolean done = have >= t.amount();
                boolean claimed = pg.claimed.contains(t.id());
                int filled = (int) Math.round(10.0 * Math.min(have, t.amount()) / t.amount());
                String bar = "&a" + "■".repeat(filled) + "&8" + "■".repeat(10 - filled);
                List<String> lore = new ArrayList<>(List.of(
                        bar + " &f" + Math.min(have, t.amount()) + "/" + t.amount(),
                        "",
                        "&7보상: " + (t.gold() > 0 ? "&6" + Text.money(t.gold()) + "G " : "") + (t.exp() > 0 ? "&b개척 경험치 " + t.exp() : ""),
                        claimed ? "&8보상을 받았어요" : done ? "&e클릭: 보상 받기" : "&7진행 중"));
                Material icon = claimed ? Material.LIME_STAINED_GLASS_PANE : t.icon();
                var it = Text.item(icon, (claimed ? "&8✔ " : done ? "&a✔ " : "&f") + t.name(), lore);
                if (done && !claimed) it.editMeta(m -> m.setEnchantmentGlintOverride(true));
                inv.setItem(slots[i], it);
            }
            long left = java.time.Duration.between(java.time.ZonedDateTime.now(KST),
                    LocalDate.now(KST).plusDays(1).atStartOfDay(KST)).getSeconds();
            inv.setItem(22, Text.item(Material.CLOCK, "&7새 의뢰까지 &f" + Text.time(left), List.of("&8매일 00시에 바뀌어요")));
        }

        @Override
        public void click(Player p, int slot, ClickType click) {
            int[] slots = slots();
            for (int i = 0; i < slots.length && i < todays.size(); i++) {
                if (slots[i] == slot) {
                    claim(p, todays.get(i));
                    render();
                    return;
                }
            }
        }
    }

    public void open(Player p) {
        new Gui(p).open();
    }

    // ------------------------------------------------------------------ 명령어

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (command.getName().equals("의뢰")) {
            if (sender instanceof Player p) open(p);
            return true;
        }
        if (!sender.hasPermission("chplay.admin")) return true;
        String sub = args.length == 0 ? "" : args[0];
        switch (sub) {
            case "게시판" -> {
                if (!(sender instanceof Player p)) return true;
                Block b = p.getTargetBlockExact(6);
                if (b == null) {
                    plugin.msg(p, "&c게시판으로 쓸 블록을 바라보세요.");
                    return true;
                }
                String k = key(b);
                if (boards.remove(k)) plugin.msg(p, "&7이 블록은 이제 의뢰 게시판이 아니에요.");
                else {
                    boards.add(k);
                    plugin.msg(p, "&a이 블록을 의뢰 게시판으로 정했어요. &7(우클릭하면 의뢰 창, 다시 입력하면 해제)");
                }
                saveBoards();
            }
            case "리로드" -> {
                load();
                plugin.msg(sender, "&adaily.yml 을 다시 읽었어요. 의뢰 " + pool.size() + "개 · 오늘 " + todays.size() + "개");
            }
            case "초기화" -> {
                Player to = args.length >= 2 ? Bukkit.getPlayerExact(args[1]) : null;
                if (to == null) {
                    plugin.msg(sender, "&7/의뢰관리 초기화 <닉> &8(오늘 진행 · 보상 초기화)");
                    return true;
                }
                Prog pg = prog(to.getUniqueId());
                pg.progress.clear();
                pg.claimed.clear();
                saveProg(to.getUniqueId());
                plugin.msg(sender, to.getName() + " 의 오늘 의뢰를 초기화했어요.");
            }
            default -> plugin.msg(sender, "&7/의뢰관리 [게시판|리로드|초기화]");
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!command.getName().equals("의뢰관리") || args.length != 1) return List.of();
        return List.of("게시판", "리로드", "초기화");
    }

    public void saveAll() {
        for (UUID id : progs.keySet()) saveProg(id);
    }
}
