package com.ch.play.fish;

import com.ch.play.CHPlay;
import com.ch.play.Text;
import com.ch.play.tech.TechEntry;
import net.kyori.adventure.title.Title;
import org.bukkit.*;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.ExperienceOrb;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.io.File;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 낚시 (fish.sk · fish_DB.sk 를 플러그인으로)
 *
 *  - 낚싯대: 연구소에서 연구(ref: fishrod)해야 작업대에서 만들 수 있어요. CH 낚싯대로만 낚시가 돼요.
 *  - 입질 시간: 23초 - 미끼 레벨 × 4 (최소 4초)
 *  - 물고기가 걸리면 등급을 먼저 정하고, 등급만큼 L/R 를 제한시간 안에 눌러야 잡혀요.
 *      커먼 2~3 · 언커먼 4~5 · 레어 6~7 · 에픽 8~9 · 레전더리 10
 *  - 물고기 목록: plugins/CH-Play/fish_db.yml (/물고기저장 등급 이름 최소 최대 - 손에 든 아이템 CMD)
 */
public final class FishService implements Listener, TabExecutor {

    public static final List<String> GRADES = List.of("커먼", "언커먼", "레어", "에픽", "레전더리");

    record Fish(String grade, String name, int min, int max, int cmd, String tooltip) {}

    /** 미니게임 상태 */
    private static final class Game {
        final String grade;
        final char[] keys;
        int pos;
        final long end;

        Game(String grade, char[] keys, long end) {
            this.grade = grade;
            this.keys = keys;
            this.end = end;
        }
    }

    private final CHPlay plugin;
    final NamespacedKey rodKey, gradeKey, lengthKey, fishKey;
    private final NamespacedKey recipeKey;
    private final Map<String, List<Fish>> db = new LinkedHashMap<>();
    private final Map<UUID, Game> games = new HashMap<>();
    private final Map<UUID, Long> lastInput = new HashMap<>();
    private final Map<UUID, Long> lastCast = new HashMap<>();

    public FishService(CHPlay plugin) {
        this.plugin = plugin;
        rodKey = new NamespacedKey(plugin, "fish_rod");
        gradeKey = new NamespacedKey(plugin, "fish_grade");
        lengthKey = new NamespacedKey(plugin, "fish_length");
        fishKey = new NamespacedKey(plugin, "fish_name");
        recipeKey = new NamespacedKey(plugin, "fishing_rod");
    }

    private ConfigurationSection cfg() {
        ConfigurationSection c = plugin.getConfig().getConfigurationSection("fishing");
        return c != null ? c : new YamlConfiguration();
    }

    // ------------------------------------------------------------------ 물고기 DB

    private File dbFile() { return new File(plugin.getDataFolder(), "fish_db.yml"); }

    public void load() {
        if (!dbFile().exists()) plugin.saveResource("fish_db.yml", false);
        db.clear();
        YamlConfiguration y = YamlConfiguration.loadConfiguration(dbFile());
        for (String g : GRADES) {
            List<Fish> list = new ArrayList<>();
            ConfigurationSection gs = y.getConfigurationSection(g);
            if (gs != null) for (String name : gs.getKeys(false)) {
                ConfigurationSection f = gs.getConfigurationSection(name);
                if (f == null) continue;
                int min = f.getInt("min", 10), max = Math.max(min, f.getInt("max", min));
                list.add(new Fish(g, name, min, max, f.getInt("cmd", 0), f.getString("tooltip", "")));
            }
            db.put(g, list);
        }
    }

    private void saveFish(String grade, String name, int min, int max, int cmd) {
        YamlConfiguration y = YamlConfiguration.loadConfiguration(dbFile());
        y.set(grade + "." + name + ".min", min);
        y.set(grade + "." + name + ".max", max);
        y.set(grade + "." + name + ".cmd", cmd);
        y.set(grade + "." + name + ".tooltip", "_iainternal:tooltip/" + switch (grade) {
            case "언커먼" -> "uncommon";
            case "레어" -> "rare";
            case "에픽" -> "epic";
            case "레전더리" -> "legendary";
            default -> "common";
        });
        try {
            y.save(dbFile());
        } catch (IOException e) {
            plugin.getLogger().warning("fish_db.yml 저장 실패: " + e.getMessage());
        }
        load();
    }

    // ------------------------------------------------------------------ 낚싯대 (연구 → 작업대)

    public ItemStack rod(int amount) {
        ItemStack it = Text.item(Material.FISHING_ROD, cfg().getString("rod.name", "&b낚싯대"), cfg().getStringList("rod.lore").isEmpty()
                ? List.of("&7물고기가 걸리면 &fL(좌클릭) &7/ &fR(우클릭)&7 을", "&7순서대로 빠르게 눌러 낚아 올려요.")
                : cfg().getStringList("rod.lore"));
        ItemMeta meta = it.getItemMeta();
        int cmd = cfg().getInt("rod.custom-model-data", 0);
        if (cmd > 0) meta.setCustomModelData(cmd);
        meta.getPersistentDataContainer().set(rodKey, PersistentDataType.BYTE, (byte) 1);
        meta.removeItemFlags(org.bukkit.inventory.ItemFlag.values());
        it.setItemMeta(meta);
        it.setAmount(Math.max(1, amount));
        return it;
    }

    public boolean isRod(ItemStack it) {
        return it != null && it.getType() == Material.FISHING_ROD && it.hasItemMeta()
                && it.getItemMeta().getPersistentDataContainer().has(rodKey, PersistentDataType.BYTE);
    }

    /** 바닐라 낚싯대 조합법 대신 우리 낚싯대 조합법 (연구한 사람만 결과가 나와요) */
    public void registerRecipe() {
        Bukkit.removeRecipe(NamespacedKey.minecraft("fishing_rod"));
        Bukkit.removeRecipe(recipeKey);
        ShapedRecipe r = new ShapedRecipe(recipeKey, rod(1));
        r.shape("  S", " ST", "S T");
        r.setIngredient('S', Material.STICK);
        r.setIngredient('T', Material.STRING);
        Bukkit.addRecipe(r);
    }

    public boolean researched(Player p) {
        var d = plugin.tech().data(p);
        for (TechEntry e : plugin.tech().entries().values()) if (e.ref.equals("fishrod") && d.unlocked.contains(e.id)) return true;
        return false;
    }

    private boolean ours(Recipe r) {
        return r instanceof ShapedRecipe s && s.getKey().equals(recipeKey);
    }

    @EventHandler
    public void onPrepare(PrepareItemCraftEvent e) {
        if (!ours(e.getRecipe()) || !(e.getView().getPlayer() instanceof Player p)) return;
        if (!researched(p)) e.getInventory().setResult(Text.item(Material.BARRIER, "&c아직 만들 수 없어요",
                List.of("&7연구소(&f/연구소&7)에서 &f낚싯대&7를 먼저 연구하세요.")));
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onCraft(CraftItemEvent e) {
        if (!ours(e.getRecipe()) || !(e.getWhoClicked() instanceof Player p)) return;
        if (!researched(p)) {
            e.setCancelled(true);
            plugin.msg(p, "&c연구소(/연구소)에서 낚싯대를 먼저 연구하세요.");
        }
    }

    /** 연구하면 조합법 책에 보이게 */
    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!e.getPlayer().isOnline()) return;
            if (researched(e.getPlayer())) e.getPlayer().discoverRecipe(recipeKey);
            upgradeInventory(e.getPlayer());
        }, 40L);
        clear(e.getPlayer());
    }

    public void discover(Player p) {
        p.discoverRecipe(recipeKey);
    }

    // ------------------------------------------------------------------ 던지기 · 입질

    @EventHandler(priority = EventPriority.HIGH)
    public void onFish(PlayerFishEvent e) {
        Player p = e.getPlayer();
        ItemStack hand = p.getInventory().getItemInMainHand();
        if (!hand.getType().equals(Material.FISHING_ROD)) hand = p.getInventory().getItemInOffHand();
        switch (e.getState()) {
            case FISHING -> {
                if (games.containsKey(p.getUniqueId())) {
                    e.setCancelled(true);
                    return;
                }
                if (!isRod(hand)) {
                    e.setCancelled(true);
                    p.sendActionBar(Text.c("&c이 낚싯대로는 낚시할 수 없어요. &7(연구소에서 연구 → 작업대에서 낚싯대 만들기)"));
                    return;
                }
                lastCast.put(p.getUniqueId(), System.currentTimeMillis());
                int lure = hand.getEnchantmentLevel(Enchantment.LURE);
                int wait = Math.max(cfg().getInt("bite.min", 4), cfg().getInt("bite.base", 23) - lure * cfg().getInt("bite.per-lure", 4));
                var hook = e.getHook();
                hook.setApplyLure(false);
                hook.setWaitTime(wait * 20, wait * 20);
            }
            case CAUGHT_FISH -> {
                if (games.containsKey(p.getUniqueId())) {
                    e.setCancelled(true);
                    return;
                }
                if (durabilityLeft(hand) < 2) {
                    e.setCancelled(true);
                    if (e.getCaught() != null) e.getCaught().remove();
                    p.showTitle(Title.title(Text.c("&c알림!"), Text.c("&f내구도가 부족하여 낚시할 수 없어요."), times(0, 5000, 0)));
                    return;
                }
                if (e.getCaught() != null) e.getCaught().remove();
                e.setExpToDrop(0);
                lastCast.put(p.getUniqueId(), System.currentTimeMillis());
                Bukkit.getScheduler().runTaskLater(plugin, () -> start(p), 2L);
            }
            default -> {
            }
        }
    }

    private static int durabilityLeft(ItemStack it) {
        if (it == null || !(it.getItemMeta() instanceof Damageable d)) return 0;
        return it.getType().getMaxDurability() - d.getDamage();
    }

    // ------------------------------------------------------------------ 등급 · 미니게임

    private int fishLevel(Player p) {
        return plugin.tech().data(p).level;
    }

    /** 기본 커먼 60.3 / 언커먼 28 / 레어 9 / 에픽 2.5 / 레전더리 0.2 (%) + 레벨 · 바다의 행운 보너스 */
    public String rollGrade(Player p) {
        double r = ThreadLocalRandom.current().nextDouble() * 100;
        double bonus = fishLevel(p) * cfg().getDouble("level-bonus", 0.1);
        ItemStack hand = p.getInventory().getItemInMainHand();
        bonus += hand.getEnchantmentLevel(Enchantment.LUCK_OF_THE_SEA) * 4 * 0.5;
        if (r <= 60.3 - bonus) return "커먼";
        if (r <= 88.3 - bonus) return "언커먼";
        if (r <= 97.3 - bonus * 0.5) return "레어";
        if (r <= 99.8 - bonus / 5) return "에픽";
        return "레전더리";
    }

    private static int difficulty(String grade) {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        return switch (grade) {
            case "커먼" -> 2 + r.nextInt(2);
            case "언커먼" -> 4 + r.nextInt(2);
            case "레어" -> 6 + r.nextInt(2);
            case "에픽" -> 8 + r.nextInt(2);
            default -> 10;
        };
    }

    private void start(Player p) {
        if (!p.isOnline()) return;
        String grade = rollGrade(p);
        int n = difficulty(grade);
        char[] keys = new char[n];
        for (int i = 0; i < n; i++) keys[i] = ThreadLocalRandom.current().nextBoolean() ? 'L' : 'R';
        Game g = new Game(grade, keys, System.currentTimeMillis() + cfg().getInt("time-limit", 5) * 1000L);
        games.put(p.getUniqueId(), g);
        show(p, g);
    }

    private static Title.Times times(long in, long stay, long out) {
        return Title.Times.times(Duration.ofMillis(in), Duration.ofMillis(stay), Duration.ofMillis(out));
    }

    private void show(Player p, Game g) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < g.keys.length; i++) sb.append(i < g.pos ? "&a" : "&f").append(g.keys[i]);
        long ms = Math.max(0, g.end - System.currentTimeMillis());
        String left = (ms / 1000) + "." + String.format("%03d", ms % 1000);
        p.showTitle(Title.title(Text.c(sb.toString()), Text.c("&7남은 시간 : &e" + left + " &7초..."), times(0, 2000, 0)));
    }

    public void tick() {
        if (games.isEmpty()) return;
        long now = System.currentTimeMillis();
        for (UUID id : new ArrayList<>(games.keySet())) {
            Player p = Bukkit.getPlayer(id);
            Game g = games.get(id);
            if (p == null || g == null) {
                games.remove(id);
                continue;
            }
            if (now >= g.end) fail(p, "&f물고기가 도망갔어요..");
            else show(p, g);
        }
    }

    private void input(Player p, char key) {
        Game g = games.get(p.getUniqueId());
        if (g == null) return;
        long now = System.currentTimeMillis();
        Long last = lastInput.get(p.getUniqueId());
        if (last != null && now - last < 80) return; // 한 번 클릭이 두 번 들어오는 것 막기
        lastInput.put(p.getUniqueId(), now);
        if (g.keys[g.pos] != key) {
            fail(p, "&f물고기를 놓쳤어요.. L = 좌클릭, R = 우클릭");
            return;
        }
        g.pos++;
        if (g.pos >= g.keys.length) {
            success(p, g);
            return;
        }
        p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.3f, 1f);
        show(p, g);
    }

    private void fail(Player p, String why) {
        games.remove(p.getUniqueId());
        p.showTitle(Title.title(Text.c("&c실패"), Text.c(why), times(0, 3000, 0)));
    }

    public void clear(Player p) {
        games.remove(p.getUniqueId());
        lastInput.remove(p.getUniqueId());
    }

    public boolean playing(Player p) {
        return games.containsKey(p.getUniqueId());
    }

    // ------------------------------------------------------------------ 성공

    private void success(Player p, Game g) {
        games.remove(p.getUniqueId());
        List<Fish> list = db.getOrDefault(g.grade, List.of());
        if (list.isEmpty()) {
            plugin.msg(p, "&c[" + g.grade + "] 등급 물고기 데이터가 없어요.");
            return;
        }
        Fish f = list.get(ThreadLocalRandom.current().nextInt(list.size()));
        int length = length(p, f.min(), f.max());
        give(p, fishItem(f, length, p.getName()));
        if (plugin.fishContest() != null) plugin.fishContest().onCatch(p, f.name(), length);

        int orb = 1 + ThreadLocalRandom.current().nextInt(6);
        p.getWorld().spawn(p.getLocation(), ExperienceOrb.class, o -> o.setExperience(orb));
        plugin.getLogger().info("[낚시] " + p.getName() + " " + f.name() + " " + g.grade + " " + length + "cm");

        int exp = cfg().getInt("exp." + g.grade, switch (g.grade) {
            case "언커먼" -> 6;
            case "레어" -> 10;
            case "에픽" -> 25;
            case "레전더리" -> 100;
            default -> 4;
        });
        if (exp > 0) plugin.pioneer().addExp(p, exp, "낚시");
        plugin.daily().progress(p, "fish", 1);

        if (g.grade.equals("레전더리")) {
            String msg = "&6[낚시] &f" + p.getName() + "님이 &6레전더리 &f등급 &e" + f.name() + " &7(" + length + "cm)&f을(를) 낚았습니다!";
            for (Player o : Bukkit.getOnlinePlayers()) o.sendMessage(Text.c(msg));
        }
        // 0.1% 수선 인챈트북
        if (ThreadLocalRandom.current().nextDouble() * 100 < cfg().getDouble("mending-chance", 0.1)) {
            ItemStack book = new ItemStack(Material.ENCHANTED_BOOK);
            EnchantmentStorageMeta m = (EnchantmentStorageMeta) book.getItemMeta();
            m.addStoredEnchant(Enchantment.MENDING, 1, true);
            book.setItemMeta(m);
            give(p, book);
            plugin.msg(p, "&b[낚시] &f희귀한 &d수선 인챈트북&f을 낚았습니다!");
        }
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.3f, 1f);
        p.showTitle(Title.title(Text.c("&f"), Text.c(g.grade + " &7등급 &f" + f.name() + "을(를) &f" + length + "cm &7낚았다!"), times(0, 3000, 300)));
    }

    private int length(Player p, int min, int max) {
        double bias = Math.pow(ThreadLocalRandom.current().nextDouble(), Math.max(0.3, 1.5 - fishLevel(p) * 0.01));
        return (int) Math.floor(min + (max - min) * bias);
    }

    /** 클라 모드가 등급별 툴팁 테두리를 그려요 (무기와 같은 방식) */
    @SuppressWarnings("deprecation")
    private static final NamespacedKey RPG_GRADE = new NamespacedKey("ch-rpgcore", "grade");

    private static String rpgGrade(String grade) {
        return switch (grade) {
            case "커먼" -> "common";
            case "언커먼" -> "uncommon";
            case "레어" -> "rare";
            case "에픽" -> "epic";
            case "레전더리" -> "legendary";
            case "신화" -> "mythic";
            default -> null;
        };
    }

    /** 예전에 낚은 물고기: 첫 줄(등급 그림 글자) 빼고 등급 테두리 달기. 바뀌었으면 true */
    boolean upgradeOld(ItemStack it) {
        if (it == null || !it.hasItemMeta()) return false;
        ItemMeta m = it.getItemMeta();
        var pdc = m.getPersistentDataContainer();
        String g = pdc.get(gradeKey, PersistentDataType.STRING);
        if (g == null || !pdc.has(fishKey, PersistentDataType.STRING) || pdc.has(RPG_GRADE, PersistentDataType.STRING)) return false;
        String rg = rpgGrade(g);
        if (rg != null) pdc.set(RPG_GRADE, PersistentDataType.STRING, rg);
        List<net.kyori.adventure.text.Component> lore = m.lore();
        if (lore != null && !lore.isEmpty()) {
            String first = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(lore.get(0)).trim();
            if (!first.isEmpty() && first.codePoints().allMatch(c -> c >= 0xE000 && c <= 0xF8FF)) {
                lore = new ArrayList<>(lore);
                lore.remove(0);
                m.lore(lore);
            }
        }
        it.setItemMeta(m);
        return true;
    }

    private void upgradeInventory(Player p) {
        for (ItemStack it : p.getInventory().getContents()) upgradeOld(it);
        for (ItemStack it : p.getEnderChest().getContents()) upgradeOld(it);
    }

    private static final Map<String, Character> BADGE = Map.of("커먼", '', "언커먼", '', "레어", '', "에픽", '', "레전더리", '');

    /** 낚시터 펠이 잡은 물고기 (목록이 비었으면 null). 등급이 높은 낚시터일수록 좋은 물고기가 잘 나와요 */
    public ItemStack stationCatch(int tier, String owner) {
        double bonus = Math.max(0, tier - 1) * cfg().getDouble("station-tier-bonus", 8);
        double r = ThreadLocalRandom.current().nextDouble() * 100;
        String grade;
        if (r <= 70 - bonus) grade = "커먼";
        else if (r <= 93 - bonus * 0.6) grade = "언커먼";
        else if (r <= 99 - bonus * 0.2) grade = "레어";
        else if (r <= 99.9) grade = "에픽";
        else grade = "레전더리";
        List<Fish> pool = db.get(grade);
        int gi = GRADES.indexOf(grade);
        while ((pool == null || pool.isEmpty()) && gi > 0) pool = db.get(GRADES.get(--gi));
        if (pool == null || pool.isEmpty()) {
            for (List<Fish> l : db.values()) if (!l.isEmpty()) { pool = l; break; }
        }
        if (pool == null || pool.isEmpty()) return null;
        Fish f = pool.get(ThreadLocalRandom.current().nextInt(pool.size()));
        int len = f.min() >= f.max() ? f.min() : f.min() + ThreadLocalRandom.current().nextInt(f.max() - f.min() + 1);
        return fishItem(f, len, owner);
    }

    ItemStack fishItem(Fish f, int length, String owner) {
        ItemStack it = new ItemStack(Material.PAPER);
        ItemMeta meta = it.getItemMeta();
        meta.displayName(Text.c("&f" + f.name()));
        if (f.cmd() > 0) meta.setCustomModelData(f.cmd());
        String time = new SimpleDateFormat("yyyy년 MM월 dd일 HH시 mm분 ss초").format(new Date());
        meta.lore(Text.lines(List.of(
                "",
                "  &f길이 : " + length + "cm",
                "  &f주인 : " + owner,
                "  &f어획 : " + time + "  &7",
                "  &7")));
        if (cfg().getBoolean("tooltip", false) && f.tooltip() != null && !f.tooltip().isEmpty()) {
            NamespacedKey k = NamespacedKey.fromString(f.tooltip());
            if (k != null) meta.setTooltipStyle(k);
        }
        var pdc = meta.getPersistentDataContainer();
        pdc.set(gradeKey, PersistentDataType.STRING, f.grade());
        String rg = rpgGrade(f.grade());
        if (rg != null) pdc.set(RPG_GRADE, PersistentDataType.STRING, rg);
        pdc.set(lengthKey, PersistentDataType.INTEGER, length);
        pdc.set(fishKey, PersistentDataType.STRING, f.name());
        it.setItemMeta(meta);
        return it;
    }

    private void give(Player p, ItemStack it) {
        Map<Integer, ItemStack> left = p.getInventory().addItem(it);
        if (!left.isEmpty()) {
            left.values().forEach(r -> p.getWorld().dropItemNaturally(p.getLocation(), r));
            plugin.msg(p, "&b[낚시] &f인벤토리가 가득 차서 발밑에 떨어뜨렸어요.");
        }
    }

    // ------------------------------------------------------------------ 입력 (L/R)

    @EventHandler(priority = EventPriority.LOWEST)
    public void onClick(PlayerInteractEvent e) {
        Player p = e.getPlayer();
        if (!playing(p)) return;
        if (e.getHand() != EquipmentSlot.HAND) {
            e.setCancelled(true);
            return;
        }
        if (p.getInventory().getItemInMainHand().getType() != Material.FISHING_ROD) return;
        Action a = e.getAction();
        e.setCancelled(true);
        if (a == Action.RIGHT_CLICK_AIR || a == Action.RIGHT_CLICK_BLOCK) {
            lastCast.put(p.getUniqueId(), System.currentTimeMillis());
            input(p, 'R');
        } else if (a == Action.LEFT_CLICK_AIR || a == Action.LEFT_CLICK_BLOCK) {
            // 우클릭 직후 팔 휘두름이 좌클릭으로 잡히는 것 막기
            Long right = lastCast.get(p.getUniqueId());
            if (a == Action.LEFT_CLICK_AIR && right != null && System.currentTimeMillis() - right < 60) return;
            input(p, 'L');
        }
    }

    @EventHandler
    public void onSlot(PlayerItemHeldEvent e) {
        if (playing(e.getPlayer())) fail(e.getPlayer(), "&f물고기를 놓쳤어요.. L = 좌클릭, R = 우클릭");
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onBreak(BlockBreakEvent e) {
        if (playing(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        clear(e.getPlayer());
        lastCast.remove(e.getPlayer().getUniqueId());
    }

    // ------------------------------------------------------------------ 명령어

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        switch (command.getName()) {
            case "물고기판매" -> {
                // /물고기판매 · (콘솔/관리자) /물고기판매 <닉> [무역]
                Player target = sender instanceof Player p ? p : null;
                boolean trade = false;
                if (args.length >= 1 && sender.hasPermission("chplay.admin")) {
                    Player t = Bukkit.getPlayerExact(args[0]);
                    if (t != null) target = t;
                    trade = args.length >= 2 && args[1].equals("무역");
                }
                if (target == null) {
                    sender.sendMessage("/물고기판매 <닉> [무역]");
                    return true;
                }
                plugin.fishSell().open(target, trade);
            }
            case "물고기저장" -> {
                if (!(sender instanceof Player p) || !p.hasPermission("chplay.admin")) return true;
                if (args.length < 4 || !GRADES.contains(args[0])) {
                    plugin.msg(p, "&7/물고기저장 <등급> <이름> <최소길이> <최대길이> &8(손에 든 아이템의 모델 번호로)");
                    plugin.msg(p, "&8등급: " + String.join(", ", GRADES));
                    return true;
                }
                ItemStack hand = p.getInventory().getItemInMainHand();
                int cmd = hand.hasItemMeta() && hand.getItemMeta().hasCustomModelData() ? hand.getItemMeta().getCustomModelData() : 0;
                int min, max;
                try {
                    min = Integer.parseInt(args[2]);
                    max = Integer.parseInt(args[3]);
                } catch (NumberFormatException ex) {
                    plugin.msg(p, "&c길이는 숫자로 적어 주세요.");
                    return true;
                }
                saveFish(args[0], args[1], Math.min(min, max), Math.max(min, max), cmd);
                plugin.msg(p, "&a[물고기DB] 저장 완료! &7" + args[0] + " · " + args[1] + " · " + min + "~" + max + "cm · 모델 " + cmd);
            }
            case "물고기관리" -> {
                if (!sender.hasPermission("chplay.admin")) return true;
                String sub = args.length == 0 ? "" : args[0];
                switch (sub) {
                    case "리로드" -> {
                        load();
                        int n = db.values().stream().mapToInt(List::size).sum();
                        plugin.msg(sender, "&afish_db.yml 을 다시 읽었어요. 물고기 " + n + "종");
                    }
                    case "낚싯대" -> {
                        Player to = args.length >= 2 ? Bukkit.getPlayerExact(args[1]) : sender instanceof Player p ? p : null;
                        if (to != null) to.getInventory().addItem(rod(1));
                    }
                    case "목록" -> {
                        for (String g : GRADES) {
                            StringJoiner j = new StringJoiner(", ");
                            for (Fish f : db.getOrDefault(g, List.of())) j.add(f.name());
                            plugin.msg(sender, "&e" + g + " &7(" + db.getOrDefault(g, List.of()).size() + ") &f" + j);
                        }
                    }
                    default -> plugin.msg(sender, "&7/물고기관리 [리로드|낚싯대 [닉]|목록] &8· /물고기저장 · /물고기판매 <닉> 무역");
                }
            }
            default -> {
            }
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (command.getName().equals("물고기저장") && args.length == 1) return GRADES;
        if (command.getName().equals("물고기관리") && args.length == 1) return List.of("리로드", "낚싯대", "목록");
        return List.of();
    }

    public void start() {
        Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
    }
}
