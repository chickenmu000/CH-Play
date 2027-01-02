package com.ch.play.shop;

import com.ch.play.CHPlay;
import com.ch.play.Net;
import com.ch.play.Text;
import com.ch.play.pal.CaptureService;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.io.File;
import java.io.FileWriter;
import java.io.PrintWriter;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 상점
 *  - 구매가는 고정, 판매가는 시세(배율)가 주기마다 따로 변동
 *  - 1인당 구매 제한(누적) · 1인당 일일 판매 제한(매일 초기화)
 *  - 결제 아이템(+돈) 구매
 *  - 클라 모드가 있으면 모드 화면, 없으면 상자 창
 *
 *  서버 → 클라: shop|id|제목|골드|리셋까지초|시세까지초|줄들|열기
 *     줄: 슬롯¤spec¤개수¤이름¤구매가¤구매제한¤구매함¤결제spec¤결제개수¤결제이름¤판매가¤원가¤일일판매제한¤오늘판매¤보유¤결제보유
 *  클라 → 서버: shop_buy|슬롯|개수 · shop_sell|슬롯|개수(-1 = 전부) · shop_close
 */
public final class ShopService implements Listener, CommandExecutor, TabCompleter {

    static final int SLOTS = 45;
    private static final String L = "¦", F = "¤";
    private static final LegacyComponentSerializer AMP = LegacyComponentSerializer.legacyAmpersand();

    static final class Entry {
        ItemStack item;
        long buy, sell;
        double mult = 1, prev = 1;
        int buyLimit, sellDaily;
        /** 하루에 이만큼 팔면 판매가가 최대 30% 내려가요 (0 = 안 내려감) */
        int soft;
        ItemStack cost;
        int costAmt = 1;

        long sellNow() {
            if (sell <= 0) return 0;
            return Math.max(1, Math.round(sell * mult));
        }

        boolean canBuy() { return cost != null || buy > 0; }
    }

    static final class Shop {
        final String id;
        String title;
        final TreeMap<Integer, Entry> items = new TreeMap<>();

        Shop(String id) {
            this.id = id;
            this.title = id + " 상점";
        }
    }

    private final CHPlay plugin;
    private final Map<String, Shop> shops = new LinkedHashMap<>();
    private final File shopFile, limitFile;
    private long nextRoll;

    // 구매 누적: shop → slot → uuid → 개수
    private final Map<String, Map<Integer, Map<UUID, Integer>>> bought = new HashMap<>();
    // 오늘 판매: shop → slot → uuid → 개수
    private final Map<String, Map<Integer, Map<UUID, Integer>>> sold = new HashMap<>();
    private LocalDate day;
    private boolean dirty;

    // 모드 화면
    private final Map<UUID, String> viewing = new HashMap<>();
    private final Map<UUID, String> last = new HashMap<>();

    public ShopService(CHPlay plugin) {
        this.plugin = plugin;
        this.shopFile = new File(plugin.getDataFolder(), "shops.yml");
        this.limitFile = new File(plugin.getDataFolder(), "shop_limits.yml");
    }

    // ================================================================== 설정

    private ZoneId zone() {
        try { return ZoneId.of(plugin.getConfig().getString("shop.timezone", "Asia/Seoul")); }
        catch (Exception e) { return ZoneId.systemDefault(); }
    }

    private int resetHour() { return Math.max(0, Math.min(23, plugin.getConfig().getInt("shop.daily-reset-hour", 0))); }
    private long interval() { return Math.max(60, plugin.getConfig().getLong("shop.interval-seconds", 3600)) * 1000L; }
    private double minMult() { return plugin.getConfig().getDouble("shop.min-mult", 0.5); }
    private double maxMult() { return plugin.getConfig().getDouble("shop.max-mult", 2.0); }

    private LocalDate today() {
        return LocalDateTime.now(zone()).minusHours(resetHour()).toLocalDate();
    }

    private long secondsToReset() {
        ZonedDateTime now = ZonedDateTime.now(zone());
        ZonedDateTime next = now.withHour(resetHour()).withMinute(0).withSecond(0).withNano(0);
        if (!next.isAfter(now)) next = next.plusDays(1);
        return Duration.between(now, next).getSeconds();
    }

    private long secondsToRoll() { return Math.max(0, (nextRoll - System.currentTimeMillis()) / 1000); }

    // ================================================================== 저장

    public void load() {
        shops.clear();
        YamlConfiguration y = YamlConfiguration.loadConfiguration(shopFile);
        nextRoll = y.getLong("_next-roll", 0);
        ConfigurationSection root = y.getConfigurationSection("shops");
        if (root != null) for (String id : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(id);
            if (s == null) continue;
            Shop sh = new Shop(id);
            sh.title = s.getString("title", sh.title);
            ConfigurationSection it = s.getConfigurationSection("items");
            if (it != null) for (String k : it.getKeys(false)) {
                ConfigurationSection e = it.getConfigurationSection(k);
                if (e == null) continue;
                ItemStack item = e.getItemStack("item");
                if (item == null) continue;
                Entry en = new Entry();
                en.item = item;
                en.buy = e.getLong("buy");
                en.sell = e.getLong("sell");
                en.mult = e.getDouble("mult", 1);
                en.prev = e.getDouble("prev", 1);
                en.buyLimit = e.getInt("buy-limit");
                en.sellDaily = e.getInt("sell-daily");
                en.soft = e.getInt("sell-soft");
                en.cost = e.getItemStack("cost");
                en.costAmt = Math.max(1, e.getInt("cost-amount", 1));
                try { sh.items.put(Integer.parseInt(k), en); } catch (NumberFormatException ignored) {}
            }
            shops.put(id, sh);
        }
        if (nextRoll <= 0) nextRoll = System.currentTimeMillis() + interval();

        YamlConfiguration l = YamlConfiguration.loadConfiguration(limitFile);
        readCounts(l.getConfigurationSection("bought"), bought);
        try { day = LocalDate.parse(l.getString("day", "")); } catch (Exception e) { day = today(); }
        if (day.equals(today())) readCounts(l.getConfigurationSection("sold"), sold);
        else day = today();
    }

    private static void readCounts(ConfigurationSection s, Map<String, Map<Integer, Map<UUID, Integer>>> into) {
        into.clear();
        if (s == null) return;
        for (String shop : s.getKeys(false)) {
            ConfigurationSection ss = s.getConfigurationSection(shop);
            if (ss == null) continue;
            for (String slot : ss.getKeys(false)) {
                ConfigurationSection us = ss.getConfigurationSection(slot);
                if (us == null) continue;
                for (String u : us.getKeys(false)) {
                    try {
                        into.computeIfAbsent(shop, k -> new HashMap<>()).computeIfAbsent(Integer.parseInt(slot), k -> new HashMap<>())
                                .put(UUID.fromString(u), us.getInt(u));
                    } catch (Exception ignored) {}
                }
            }
        }
    }

    private static void writeCounts(YamlConfiguration y, String path, Map<String, Map<Integer, Map<UUID, Integer>>> from) {
        for (var a : from.entrySet())
            for (var b : a.getValue().entrySet())
                for (var c : b.getValue().entrySet())
                    if (c.getValue() > 0) y.set(path + "." + a.getKey() + "." + b.getKey() + "." + c.getKey(), c.getValue());
    }

    public void save() {
        YamlConfiguration y = new YamlConfiguration();
        y.set("_next-roll", nextRoll);
        for (Shop sh : shops.values()) {
            String p = "shops." + sh.id;
            y.set(p + ".title", sh.title);
            for (var e : sh.items.entrySet()) {
                String q = p + ".items." + e.getKey();
                Entry en = e.getValue();
                y.set(q + ".item", en.item);
                y.set(q + ".buy", en.buy);
                y.set(q + ".sell", en.sell);
                y.set(q + ".mult", en.mult);
                y.set(q + ".prev", en.prev);
                if (en.buyLimit > 0) y.set(q + ".buy-limit", en.buyLimit);
                if (en.sellDaily > 0) y.set(q + ".sell-daily", en.sellDaily);
                if (en.soft > 0) y.set(q + ".sell-soft", en.soft);
                if (en.cost != null) {
                    y.set(q + ".cost", en.cost);
                    y.set(q + ".cost-amount", en.costAmt);
                }
            }
        }
        try { y.save(shopFile); } catch (Exception e) { plugin.getLogger().warning("shops.yml 저장 실패: " + e.getMessage()); }
    }

    public void saveLimits() {
        if (!dirty) return;
        dirty = false;
        YamlConfiguration y = new YamlConfiguration();
        y.set("day", day.toString());
        writeCounts(y, "bought", bought);
        writeCounts(y, "sold", sold);
        try { y.save(limitFile); } catch (Exception e) { plugin.getLogger().warning("shop_limits.yml 저장 실패: " + e.getMessage()); }
    }

    private int count(Map<String, Map<Integer, Map<UUID, Integer>>> m, String shop, int slot, UUID u) {
        var a = m.get(shop);
        if (a == null) return 0;
        var b = a.get(slot);
        return b == null ? 0 : b.getOrDefault(u, 0);
    }

    private void add(Map<String, Map<Integer, Map<UUID, Integer>>> m, String shop, int slot, UUID u, int n) {
        m.computeIfAbsent(shop, k -> new HashMap<>()).computeIfAbsent(slot, k -> new HashMap<>()).merge(u, n, Integer::sum);
        dirty = true;
    }

    // ================================================================== 시세 · 매초

    private double roll() {
        double r = ThreadLocalRandom.current().nextInt(1001) / 1000.0;
        double m = ThreadLocalRandom.current().nextBoolean() ? minMult() + (1 - minMult()) * r : 1 + (maxMult() - 1) * r;
        return Math.round(m * 100) / 100.0;
    }

    public void rollAll() {
        for (Shop sh : shops.values())
            for (Entry e : sh.items.values()) {
                e.prev = e.mult;
                e.mult = roll();
            }
        nextRoll = System.currentTimeMillis() + interval();
        save();
        Bukkit.broadcast(Text.c("&6[상점] &f모든 상점의 시세가 변동되었습니다!"));
        refreshAll();
    }

    /** 1초마다 */
    public void tick() {
        if (System.currentTimeMillis() >= nextRoll) rollAll();
        LocalDate t = today();
        if (!t.equals(day)) {
            day = t;
            sold.clear();
            dirty = true;
            refreshAll();
        }
        for (UUID u : new ArrayList<>(viewing.keySet())) {
            Player p = Bukkit.getPlayer(u);
            if (p == null) { viewing.remove(u); last.remove(u); continue; }
            sendView(p, false);
        }
    }

    private void refreshAll() {
        for (UUID u : new ArrayList<>(viewing.keySet())) {
            Player p = Bukkit.getPlayer(u);
            if (p != null) sendView(p, false);
        }
        for (Player p : Bukkit.getOnlinePlayers())
            if (p.getOpenInventory().getTopInventory().getHolder() instanceof Gui g) fillGui(p, g);
    }

    // ================================================================== 도구

    static String name(ItemStack it) {
        ItemMeta m = it.getItemMeta();
        if (m != null && m.hasDisplayName()) return AMP.serialize(m.displayName());
        if (m != null && m.hasItemName()) return "&f" + AMP.serialize(m.itemName());
        // 바닐라 아이템: 한국어 이름 (서버는 영어라 번역 키를 글로 바꾸면 영어가 돼요)
        return "&f" + com.ch.play.Ko.name(it.getType());
    }

    private static Component nameC(ItemStack it) {
        ItemMeta m = it.getItemMeta();
        if (m != null && m.hasDisplayName()) return m.displayName();
        return Component.translatable(it.getType().translationKey());
    }

    static String won(long v) { return String.format("%,d", v); }

    private int have(Player p, ItemStack like) {
        int n = 0;
        for (ItemStack it : p.getInventory().getStorageContents())
            if (same(it, like)) n += it.getAmount();
        return n;
    }

    /** 같은 아이템인지: CH-Play 재료 · 요리는 종류(id)로, 나머지는 완전히 같은지로 */
    private boolean same(ItemStack it, ItemStack like) {
        if (it == null || it.getType().isAir()) return false;
        if (it.isSimilar(like)) return true;
        if (plugin.meteor() != null && plugin.meteor().isStar(like)) return plugin.meteor().isStar(it);
        String a = com.ch.play.station.Materials.idOf(like);
        if (a != null) return a.equals(com.ch.play.station.Materials.idOf(it));
        if (plugin.cooking() != null) {
            var dl = plugin.cooking().dishOf(like);
            if (dl != null) {
                var di = plugin.cooking().dishOf(it);
                return di != null && di.id.equals(dl.id);
            }
        }
        return false;
    }

    private void take(Player p, ItemStack like, int n) {
        ItemStack[] c = p.getInventory().getStorageContents();
        for (int i = 0; i < c.length && n > 0; i++) {
            ItemStack it = c[i];
            if (!same(it, like)) continue;
            int t = Math.min(n, it.getAmount());
            it.setAmount(it.getAmount() - t);
            n -= t;
            if (it.getAmount() <= 0) c[i] = null;
        }
        p.getInventory().setStorageContents(c);
    }

    /** 이만큼 넣을 자리가 있는지 */
    private boolean room(Player p, ItemStack like, int n) {
        int max = like.getMaxStackSize(), space = 0;
        for (ItemStack it : p.getInventory().getStorageContents()) {
            if (it == null || it.getType().isAir()) space += max;
            else if (it.isSimilar(like)) space += Math.max(0, max - it.getAmount());
            if (space >= n) return true;
        }
        return space >= n;
    }

    private void giveItems(Player p, ItemStack like, int n) {
        while (n > 0) {
            ItemStack s = like.clone();
            int a = Math.min(n, like.getMaxStackSize());
            s.setAmount(a);
            com.ch.play.mail.MailService.give(p, "상점 구매", s);
            n -= a;
        }
    }

    private void error(Player p, String msg) {
        plugin.msg(p, msg);
        p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.4f, 1.0f);
    }

    private void ok(Player p) {
        p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.4f, 1.2f);
    }

    private void log(String line) {
        File f = new File(plugin.getDataFolder(), "상점.log");
        String ts = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            synchronized (ShopService.class) {
                try (PrintWriter w = new PrintWriter(new FileWriter(f, java.nio.charset.StandardCharsets.UTF_8, true))) {
                    w.println("[" + ts + "] " + line);
                } catch (Exception ignored) {}
            }
        });
    }

    // ================================================================== 구매 · 판매

    public void buy(Player p, String shopId, int slot, int want) {
        Shop sh = shops.get(shopId);
        Entry e = sh == null ? null : sh.items.get(slot);
        if (e == null || !e.canBuy()) return;
        int amount = Math.max(1, want);
        UUID u = p.getUniqueId();
        if (e.buyLimit > 0) {
            int left = e.buyLimit - count(bought, shopId, slot, u);
            if (left <= 0) { error(p, "&c이 아이템의 1인당 구매 한도에 도달했습니다."); return; }
            amount = Math.min(amount, left);
        }
        int costHave = 0;
        if (e.cost != null) {
            costHave = have(p, e.cost);
            int can = costHave / e.costAmt;
            if (can < 1) {
                error(p, "&c결제 아이템이 부족합니다. &7(&f" + name(e.cost) + " &e" + e.costAmt + "개 필요&7, 보유: &a" + costHave + "개&7)");
                return;
            }
            amount = Math.min(amount, can);
        }
        if (e.buy > 0) {
            double bal = plugin.economy().balance(p);
            int can = (int) Math.min(Integer.MAX_VALUE, (long) Math.floor(bal / e.buy));
            if (can < 1) {
                error(p, "&c소지금이 부족합니다. &7(&e" + won((long) Math.ceil(e.buy - bal)) + "G 부족&7, 현재: &a" + won((long) bal) + "G&7)");
                return;
            }
            amount = Math.min(amount, can);
        }
        ItemStack one = e.item.clone();
        one.setAmount(1);

        long money = e.buy * amount;
        if (money > 0 && !plugin.economy().withdraw(p, money)) { error(p, "&c소지금이 부족합니다."); return; }
        if (e.cost != null) take(p, e.cost, e.costAmt * amount);
        giveItems(p, one, amount);
        if (e.buyLimit > 0) add(bought, shopId, slot, u, amount);
        ok(p);
        String paid = (e.cost != null ? "&6-" + Text.plainName(name(e.cost)) + " " + (e.costAmt * amount) + "개" : "")
                + (money > 0 ? (e.cost != null ? " " : "") + "&6-" + won(money) + "G" : "");
        plugin.msg(p, name(one) + " &7아이템 &e" + amount + "개&7를 구매하였습니다. &7(" + paid + "&7)");
        log(p.getName() + " " + Text.plainName(name(one)) + " " + amount + "개 구매 (상점 " + shopId + ", 돈 " + money
                + (e.cost != null ? ", " + Text.plainName(name(e.cost)) + " " + (e.costAmt * amount) + "개" : "") + ") " + u);
        refreshPlayer(p);
    }

    /** n = -1 이면 전부 */
    public void sell(Player p, String shopId, int slot, int n) {
        Shop sh = shops.get(shopId);
        Entry e = sh == null ? null : sh.items.get(slot);
        if (e == null || e.sell <= 0) return;
        UUID u = p.getUniqueId();
        int h = have(p, e.item);
        if (h <= 0) { error(p, "&c해당 아이템이 인벤토리에 없습니다."); return; }
        int amount = n < 0 ? h : Math.min(n, h);
        if (e.sellDaily > 0) {
            int left = e.sellDaily - count(sold, shopId, slot, u);
            if (left <= 0) { error(p, "&c오늘은 이 아이템을 더 팔 수 없어요. &7(일일 판매 제한 " + e.sellDaily + "개)"); return; }
            amount = Math.min(amount, left);
        }
        if (amount <= 0) return;
        long base = e.sellNow();
        long price = base * amount;
        int soft = e.soft > 0 ? e.soft : 0;
        if (soft > 0) {
            int before = count(sold, shopId, slot, u);
            double sum = 0;
            for (int k = 0; k < amount; k++) sum += base * Math.max(0.7, 1 - 0.3 * (before + k) / (double) soft);
            price = Math.max(1, Math.round(sum));
        }
        take(p, e.item, amount);
        plugin.economy().deposit(p, price);
        if (e.sellDaily > 0 || soft > 0) add(sold, shopId, slot, u, amount);
        if (soft > 0 && price < base * amount)
            plugin.msg(p, "&8(오늘 많이 팔아서 값이 조금 내려갔어요 · 내일 원래대로)");
        ok(p);
        plugin.msg(p, name(e.item) + " &7아이템 &e" + amount + "개&7를 판매하여 &6" + won(price) + "G&7을 획득했습니다. &8(잔액: &a"
                + won((long) plugin.economy().balance(p)) + "G&8)");
        log(p.getName() + " " + Text.plainName(name(e.item)) + " " + amount + "개 판매 " + price + "G (상점 " + shopId + ") " + u);
        if (plugin.guide() != null) plugin.guide().onSell(p);
        refreshPlayer(p);
    }

    private void refreshPlayer(Player p) {
        if (viewing.containsKey(p.getUniqueId())) sendView(p, false);
        if (p.getOpenInventory().getTopInventory().getHolder() instanceof Gui g) fillGui(p, g);
    }

    // ================================================================== 열기

    public boolean exists(String id) { return shops.containsKey(id); }

    /** 기본세팅용: 상점을 새로 만들어 덮어써요 (판매 전용) */
    void putShop(String id, String title, List<Object[]> rows) {
        Shop sh = new Shop(id);
        sh.title = title;
        int slot = 1;
        for (Object[] r : rows) {
            if (slot > SLOTS) break;
            Entry e = new Entry();
            e.item = ((ItemStack) r[0]).clone();
            e.item.setAmount(1);
            e.buy = 0;
            e.sell = ((Number) r[1]).longValue();
            e.sellDaily = ((Number) r[2]).intValue();
            e.soft = ((Number) r[3]).intValue();
            sh.items.put(slot++, e);
        }
        shops.put(id, sh);
        bought.remove(id);
        sold.remove(id);
        dirty = true;
        save();
        refreshAll();
    }

    /** 구매 상점 만들기 (같은 이름이 있으면 건드리지 않아요) · rows = [아이템, 구매가] */
    public void putBuyShopIfAbsent(String id, String title, List<Object[]> rows) {
        if (shops.containsKey(id)) return;
        Shop sh = new Shop(id);
        sh.title = title;
        int slot = 1;
        for (Object[] r : rows) {
            if (slot > SLOTS) break;
            Entry e = new Entry();
            e.item = ((ItemStack) r[0]).clone();
            e.item.setAmount(1);
            e.buy = ((Number) r[1]).longValue();
            e.sell = 0;
            sh.items.put(slot++, e);
        }
        shops.put(id, sh);
        dirty = true;
        save();
    }

    public boolean has(String id) {
        return shops.containsKey(id);
    }

    public void removeShop(String id) {
        if (shops.remove(id) != null) {
            dirty = true;
            save();
        }
    }

    public void open(Player p, String id) {
        Shop sh = shops.get(id);
        if (sh == null) return;
        if (Net.modded(p)) {
            viewing.put(p.getUniqueId(), id);
            last.remove(p.getUniqueId());
            sendView(p, true);
        } else {
            Gui g = new Gui(id);
            g.inv = Bukkit.createInventory(g, 54, Text.c("&8" + Text.plainName(sh.title)));
            fillGui(p, g);
            p.openInventory(g.inv);
        }
        p.playSound(p.getLocation(), Sound.BLOCK_CHEST_OPEN, 0.3f, 1.3f);
    }

    // ---------------------------------------------------------------- 모드 화면

    private static String c(String s) {
        if (s == null) return "";
        return s.replace("|", "/").replace(L, " ").replace(F, " ").replace("\n", " ");
    }

    private static String itemName(ItemStack it) {
        if (it != null && it.hasItemMeta() && it.getItemMeta().hasDisplayName())
            return c(AMP.serialize(it.getItemMeta().displayName()));
        return "";
    }

    private void sendView(Player p, boolean open) {
        String id = viewing.get(p.getUniqueId());
        Shop sh = id == null ? null : shops.get(id);
        if (sh == null) {
            viewing.remove(p.getUniqueId());
            Net.send(p, "shop_gone");
            return;
        }
        UUID u = p.getUniqueId();
        StringJoiner rows = new StringJoiner(L);
        for (var en : sh.items.entrySet()) {
            Entry e = en.getValue();
            int slot = en.getKey();
            String costSpec = e.cost == null ? "" : c(CaptureService.spec(e.cost));
            rows.add(String.join(F,
                    String.valueOf(slot), c(CaptureService.spec(e.item)), String.valueOf(e.item.getAmount()), itemName(e.item),
                    String.valueOf(e.buy), String.valueOf(e.buyLimit), String.valueOf(count(bought, sh.id, slot, u)),
                    costSpec, String.valueOf(e.costAmt), e.cost == null ? "" : itemName(e.cost),
                    String.valueOf(e.sellNow()), String.valueOf(e.sell), String.valueOf(e.sellDaily), String.valueOf(count(sold, sh.id, slot, u)),
                    String.valueOf(have(p, e.item)), e.cost == null ? "0" : String.valueOf(have(p, e.cost))));
        }
        String body = String.join("|", c(sh.id), c(sh.title), String.valueOf((long) plugin.economy().balance(p)), rows.toString());
        if (!open && body.equals(last.get(u))) return;
        last.put(u, body);
        String[] parts = body.split("\\|", -1);
        Net.send(p, String.join("|", "shop", parts[0], parts[1], parts[2], String.valueOf(secondsToReset()), String.valueOf(secondsToRoll()),
                parts[3], open ? "1" : "0"));
    }

    public void onMessage(Player p, String text) {
        String[] a = text.split("\\|", -1);
        if (a[0].equals("shop_close")) {
            viewing.remove(p.getUniqueId());
            last.remove(p.getUniqueId());
            return;
        }
        String id = viewing.get(p.getUniqueId());
        if (id == null || a.length < 3) return;
        int slot, n;
        try {
            slot = Integer.parseInt(a[1]);
            n = Integer.parseInt(a[2]);
        } catch (NumberFormatException ex) { return; }
        if (a[0].equals("shop_buy")) buy(p, id, slot, Math.max(1, Math.min(64, n)));
        else if (a[0].equals("shop_sell")) sell(p, id, slot, n < 0 ? -1 : Math.max(1, Math.min(2304, n)));
    }

    // ---------------------------------------------------------------- 상자 창 (모드 없을 때)

    static final class Gui implements InventoryHolder {
        final String shop;
        Inventory inv;
        Gui(String shop) { this.shop = shop; }
        @Override public Inventory getInventory() { return inv; }
    }

    private void fillGui(Player p, Gui g) {
        Shop sh = shops.get(g.shop);
        if (sh == null) { p.closeInventory(); return; }
        g.inv.clear();
        ItemStack glass = Text.item(Material.BLACK_STAINED_GLASS_PANE, " ", List.of());
        for (int i = 45; i < 54; i++) g.inv.setItem(i, glass);
        g.inv.setItem(48, Text.item(Material.CLOCK, "&e다음 시세 변동까지", List.of("", "&7남은 시간 : &f" + hms(secondsToRoll()))));
        g.inv.setItem(50, Text.item(Material.COMPASS, "&e일일 판매 제한 초기화까지", List.of("", "&7남은 시간 : &f" + hms(secondsToReset()))));
        g.inv.setItem(49, Text.item(Material.GOLD_INGOT, "&6보유 골드", List.of("", "&f" + won((long) plugin.economy().balance(p)) + "G")));
        UUID u = p.getUniqueId();
        for (var en : sh.items.entrySet()) {
            int slot = en.getKey();
            if (slot < 1 || slot > SLOTS) continue;
            Entry e = en.getValue();
            ItemStack show = e.item.clone();
            ItemMeta m = show.getItemMeta();
            List<Component> lore = m.hasLore() ? new ArrayList<>(m.lore()) : new ArrayList<>();
            lore.add(Text.c(""));
            String buyText = e.cost != null ? name(e.cost) + " &ex" + e.costAmt + "개" + (e.buy > 0 ? " &7+ &6" + won(e.buy) + "G" : "")
                    : e.buy > 0 ? "&6" + won(e.buy) + "G" : "&c구매 불가";
            lore.add(Text.c("&a▌ &f구매 가격: " + buyText));
            if (e.canBuy()) {
                lore.add(Text.c("&7└ &f좌클릭 시 1개, 쉬프트+좌클릭 시 10개"));
                if (e.buyLimit > 0) lore.add(Text.c("&7└ &f1인당 구매 제한: &e" + count(bought, sh.id, slot, u) + "&7/&e" + e.buyLimit + "개"));
            }
            lore.add(Text.c(""));
            long now = e.sellNow();
            lore.add(Text.c("&c▌ &f판매 가격: " + (e.sell > 0 ? "&6" + won(now) + "G " + change(now, e.sell) : "&c판매 불가")));
            if (e.sell > 0) {
                lore.add(Text.c("&7└ &f원가: &6" + won(e.sell) + "G"));
                lore.add(Text.c("&7└ &f우클릭 시 1개, 쉬프트+우클릭 시 전체"));
                if (e.sellDaily > 0) lore.add(Text.c("&7└ &f오늘 판매: &e" + count(sold, sh.id, slot, u) + "&7/&e" + e.sellDaily + "개"));
                lore.add(Text.c("&7└ &f보유: &a" + have(p, e.item) + "개"));
            }
            m.lore(lore);
            show.setItemMeta(m);
            g.inv.setItem(slot - 1, show);
        }
    }

    static String change(long now, long base) {
        if (now > base) return "&c(" + won(now - base) + "▲)";
        if (now < base) return "&b(" + won(base - now) + "▼)";
        return "&6(변동없음)";
    }

    static String hms(long s) {
        return String.format("%d:%02d:%02d", s / 3600, (s % 3600) / 60, s % 60);
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getInventory().getHolder() instanceof Gui g)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p)) return;
        if (e.getClickedInventory() != e.getInventory()) return;
        int slot = e.getSlot() + 1;
        if (slot > SLOTS) return;
        ClickType t = e.getClick();
        switch (t) {
            case LEFT -> buy(p, g.shop, slot, 1);
            case SHIFT_LEFT -> buy(p, g.shop, slot, 10);
            case RIGHT -> sell(p, g.shop, slot, 1);
            case SHIFT_RIGHT -> sell(p, g.shop, slot, -1);
            default -> {}
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getInventory().getHolder() instanceof Gui) e.setCancelled(true);
    }

    @EventHandler
    public void onClose(InventoryCloseEvent e) {}

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        viewing.remove(e.getPlayer().getUniqueId());
        last.remove(e.getPlayer().getUniqueId());
    }

    // ================================================================== 명령어

    private static final List<String> SUBS = List.of("생성", "삭제", "이름", "열기", "배치", "가격", "제거", "제한", "판매제한", "결제",
            "구매초기화", "판매초기화", "정보", "복사");

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (cmd.getName().equals("상점열기")) return openCmd(s, a);
        if (!s.hasPermission("chplay.admin")) return true;
        if (a.length == 0) { help(s); return true; }
        switch (a[0]) {
            case "목록" -> {
                plugin.msg(s, "&7[상점 목록]");
                if (shops.isEmpty()) plugin.msg(s, "&7(없음)");
                for (Shop sh : shops.values()) plugin.msg(s, "&f- " + sh.id + " &7(" + Text.plainName(sh.title) + ", " + sh.items.size() + "개)");
                return true;
            }
            case "시세갱신" -> { rollAll(); plugin.msg(s, "&a모든 상점 아이템의 시세를 변동했습니다."); return true; }
            case "전체구매초기화" -> { bought.clear(); dirty = true; refreshAll(); plugin.msg(s, "&a모든 상점의 1인당 구매 횟수를 초기화했습니다."); return true; }
            case "전체판매초기화" -> { sold.clear(); dirty = true; refreshAll(); plugin.msg(s, "&a모든 상점의 오늘 판매 개수를 초기화했습니다."); return true; }
            case "리로드" -> { load(); refreshAll(); plugin.msg(s, "&a상점을 다시 불러왔어요."); return true; }
            case "기본세팅" -> {
                int n = ShopPresets.apply(plugin, this);
                plugin.msg(s, "&a기본 판매 상점 4개를 만들었어요. &7(자원 · 재료 · 희귀 · 요리, 아이템 " + n + "개)");
                plugin.msg(s, "&7열기: &f/상점열기 자원 &7· &f재료 &7· &f희귀 &7· &f요리 &8(NPC 에 연결해서 쓰세요)");
                return true;
            }
        }
        String id = a[0];
        if (a.length < 2) { plugin.msg(s, "&c동작을 입력하세요. (/상점 으로 도움말 확인)"); return true; }
        String act = a[1];
        Player p = s instanceof Player pl ? pl : null;

        if (act.equals("생성")) {
            if (shops.containsKey(id)) { plugin.msg(s, "&c이미 존재하는 상점입니다."); return true; }
            if (id.contains(".")) { plugin.msg(s, "&c이름에 . 은 쓸 수 없어요."); return true; }
            Shop sh = new Shop(id);
            if (a.length > 2) sh.title = String.join(" ", Arrays.copyOfRange(a, 2, a.length));
            shops.put(id, sh);
            save();
            plugin.msg(s, "&a상점 [" + id + "] 생성 완료 &7(화면 제목: " + sh.title + ")");
            return true;
        }
        Shop sh = shops.get(id);
        if (sh == null) { plugin.msg(s, "&c없는 상점입니다."); return true; }

        switch (act) {
            case "삭제" -> {
                shops.remove(id);
                bought.remove(id);
                sold.remove(id);
                dirty = true;
                save();
                refreshAll();
                plugin.msg(s, "&c상점 [" + id + "] 삭제 완료");
            }
            case "이름" -> {
                if (a.length < 3) { plugin.msg(s, "&c/상점 " + id + " 이름 <화면 제목>"); break; }
                sh.title = String.join(" ", Arrays.copyOfRange(a, 2, a.length));
                save();
                refreshAll();
                plugin.msg(s, "&a화면 제목: " + sh.title);
            }
            case "열기" -> { if (p != null) open(p, id); }
            case "배치" -> {
                if (p == null) break;
                if (a.length < 5) { plugin.msg(s, "&c/상점 " + id + " 배치 <슬롯> <구매가격> <판매가격> &7(0 = 불가)"); break; }
                ItemStack hand = p.getInventory().getItemInMainHand();
                if (hand.getType().isAir()) { plugin.msg(s, "&c손에 배치할 아이템을 들어주세요."); break; }
                int slot = num(a[2]);
                long buy = lnum(a[3]), sell = lnum(a[4]);
                if (slot < 1 || slot > SLOTS) { plugin.msg(s, "&c슬롯은 1~" + SLOTS + " 사이여야 합니다."); break; }
                if (buy < 0 || sell < 0) { plugin.msg(s, "&c금액은 0 이상이어야 합니다."); break; }
                Entry e = new Entry();
                e.item = hand.clone();
                e.item.setAmount(1);
                e.buy = buy;
                e.sell = sell;
                sh.items.put(slot, e);
                clearCounts(id, slot);
                save();
                refreshAll();
                plugin.msg(s, "&a" + id + " 상점 " + slot + "번 슬롯에 배치 완료 : 구매 " + won(buy) + " , 판매 " + won(sell));
            }
            case "가격" -> {
                Entry e = entry(s, sh, a, 5, "가격 <슬롯> <구매가격> <판매가격>");
                if (e == null) break;
                long buy = lnum(a[3]), sell = lnum(a[4]);
                if (buy < 0 || sell < 0) { plugin.msg(s, "&c금액은 0 이상이어야 합니다."); break; }
                e.buy = buy;
                e.sell = sell;
                save();
                refreshAll();
                plugin.msg(s, "&a" + id + " 상점 " + a[2] + "번 슬롯 가격 변경 : 구매 " + won(buy) + " , 판매 " + won(sell));
            }
            case "제거" -> {
                int slot = a.length > 2 ? num(a[2]) : -1;
                if (sh.items.remove(slot) == null) { plugin.msg(s, "&c해당 슬롯에 아이템이 없습니다."); break; }
                clearCounts(id, slot);
                save();
                refreshAll();
                plugin.msg(s, "&c" + id + " 상점 " + slot + "번 슬롯 아이템 제거 완료");
            }
            case "제한" -> {
                Entry e = entry(s, sh, a, 4, "제한 <슬롯> <개수> &7(1인당 구매 제한, 0 = 무제한)");
                if (e == null) break;
                int n = num(a[3]);
                if (n < 0) { plugin.msg(s, "&c개수는 0 이상이어야 합니다."); break; }
                e.buyLimit = n;
                var m = bought.get(id);
                if (n == 0 && m != null) { m.remove(num(a[2])); dirty = true; }
                save();
                refreshAll();
                plugin.msg(s, "&a" + id + " 상점 " + a[2] + "번 슬롯 1인당 구매 제한 : " + (n == 0 ? "무제한" : n + "개"));
            }
            case "판매제한" -> {
                Entry e = entry(s, sh, a, 4, "판매제한 <슬롯> <개수> &7(1인당 하루 판매 제한, 0 = 무제한)");
                if (e == null) break;
                int n = num(a[3]);
                if (n < 0) { plugin.msg(s, "&c개수는 0 이상이어야 합니다."); break; }
                e.sellDaily = n;
                save();
                refreshAll();
                plugin.msg(s, "&a" + id + " 상점 " + a[2] + "번 슬롯 일일 판매 제한 : " + (n == 0 ? "무제한" : "하루 " + n + "개"));
            }
            case "결제" -> {
                Entry e = entry(s, sh, a, 4, "결제 <슬롯> <개수|해제> &7(손에 든 아이템으로 구매)");
                if (e == null) break;
                if (a[3].equals("해제")) {
                    e.cost = null;
                    e.costAmt = 1;
                    save();
                    refreshAll();
                    plugin.msg(s, "&a" + id + " 상점 " + a[2] + "번 슬롯 아이템 결제 해제 (돈 결제로 복귀)");
                    break;
                }
                if (p == null || p.getInventory().getItemInMainHand().getType().isAir()) { plugin.msg(s, "&c결제로 받을 아이템을 손에 들어주세요."); break; }
                int n = num(a[3]);
                if (n < 1) { plugin.msg(s, "&c개수는 1 이상이어야 합니다."); break; }
                e.cost = p.getInventory().getItemInMainHand().clone();
                e.cost.setAmount(1);
                e.costAmt = n;
                save();
                refreshAll();
                plugin.msg(s, "&a" + id + " 상점 " + a[2] + "번 슬롯 : " + name(e.cost) + " &ax" + n + "개" + (e.buy > 0 ? " + " + won(e.buy) + "G" : "") + "&a로 구매하도록 설정");
            }
            case "구매초기화", "판매초기화" -> {
                var m = (act.equals("구매초기화") ? bought : sold).get(id);
                int slot = a.length > 2 ? num(a[2]) : 0;
                if (m != null) { if (slot <= 0) m.clear(); else m.remove(slot); }
                dirty = true;
                refreshAll();
                plugin.msg(s, "&a" + id + " 상점 " + (slot <= 0 ? "전체 슬롯" : slot + "번 슬롯") + "의 " + (act.equals("구매초기화") ? "구매 횟수" : "오늘 판매 개수") + "를 초기화했습니다.");
            }
            case "정보" -> {
                plugin.msg(s, "&7[" + id + "] " + sh.title + " &8| &f시세 변동까지 " + hms(secondsToRoll()));
                for (var en : sh.items.entrySet()) {
                    Entry e = en.getValue();
                    plugin.msg(s, "&f" + en.getKey() + "번 " + name(e.item) + " &8| &f구매 &6" + won(e.buy) + " &f판매 &6" + won(e.sell)
                            + " &7(지금 " + won(e.sellNow()) + ", x" + e.mult + ") &8| &f구매제한 &e" + (e.buyLimit == 0 ? "무제한" : e.buyLimit)
                            + " &f일일판매 &e" + (e.sellDaily == 0 ? "무제한" : e.sellDaily)
                            + (e.cost != null ? " &8| &f결제 " + name(e.cost) + " &ex" + e.costAmt : ""));
                }
            }
            case "복사" -> {
                if (a.length < 3) { plugin.msg(s, "&c/상점 " + id + " 복사 <새상점> [판매가배율]"); break; }
                String dst = a[2];
                if (shops.containsKey(dst) || dst.contains(".")) { plugin.msg(s, "&c이미 있거나 쓸 수 없는 이름이에요."); break; }
                double mul = a.length > 3 ? dnum(a[3]) : 1;
                if (mul <= 0) mul = 1;
                Shop n = new Shop(dst);
                n.title = sh.title;
                for (var en : sh.items.entrySet()) {
                    Entry o = en.getValue(), e = new Entry();
                    e.item = o.item.clone();
                    e.buy = o.buy;
                    e.sell = Math.round(o.sell * mul);
                    e.buyLimit = o.buyLimit;
                    e.sellDaily = o.sellDaily;
                    e.cost = o.cost == null ? null : o.cost.clone();
                    e.costAmt = o.costAmt;
                    n.items.put(en.getKey(), e);
                }
                shops.put(dst, n);
                save();
                plugin.msg(s, "&a[" + dst + "] 상점 생성 완료 : " + id + " 의 슬롯 " + n.items.size() + "개 복사, 판매가 x" + mul);
            }
            default -> plugin.msg(s, "&c잘못된 명령어입니다. (/상점 으로 도움말 확인)");
        }
        return true;
    }

    private void clearCounts(String id, int slot) {
        var m = bought.get(id);
        if (m != null) m.remove(slot);
        m = sold.get(id);
        if (m != null) m.remove(slot);
        dirty = true;
    }

    private Entry entry(CommandSender s, Shop sh, String[] a, int need, String usage) {
        if (a.length < need) { plugin.msg(s, "&c/상점 " + sh.id + " " + usage); return null; }
        Entry e = sh.items.get(num(a[2]));
        if (e == null) plugin.msg(s, "&c해당 슬롯에 아이템이 없습니다. (/상점 " + sh.id + " 정보)");
        return e;
    }

    private boolean openCmd(CommandSender s, String[] a) {
        if (a.length == 0) { plugin.msg(s, "&c사용법: /상점열기 <상점이름>"); return true; }
        if (!shops.containsKey(a[0])) { plugin.msg(s, "&c없는 상점입니다."); return true; }
        Player target;
        if (a.length > 1) {
            if (s instanceof Player pl && !pl.hasPermission("chplay.admin")) { plugin.msg(s, "&c권한이 없습니다."); return true; }
            target = Bukkit.getPlayerExact(a[1]);
            if (target == null) { plugin.msg(s, "&c그 플레이어는 접속 중이 아니에요."); return true; }
        } else {
            if (!(s instanceof Player pl)) { plugin.msg(s, "콘솔에서는 닉네임을 지정해야 합니다. 상점열기 <상점이름> <닉>"); return true; }
            if (!plugin.getConfig().getBoolean("shop.players-can-open", true) && !pl.hasPermission("chplay.admin")) {
                plugin.msg(s, "&c상점 NPC 에게 가서 열어 주세요.");
                return true;
            }
            target = pl;
        }
        open(target, a[0]);
        return true;
    }

    private void help(CommandSender s) {
        for (String l : List.of(
                "&7[상점 명령어]",
                "&e/상점 목록",
                "&e/상점 기본세팅 &7(판매 상점 자원 · 재료 · 희귀 · 요리 자동으로 만들기 · 같은 이름은 덮어써요)",
                "&e/상점 <이름> 생성 [화면 제목] &7· &e/상점 <이름> 삭제 &7· &e/상점 <이름> 이름 <화면 제목>",
                "&e/상점 <이름> 배치 <슬롯> <구매가격> <판매가격> &7(손에 든 아이템 / 0 = 불가)",
                "&e/상점 <이름> 가격 <슬롯> <구매가격> <판매가격>",
                "&e/상점 <이름> 제거 <슬롯>",
                "&e/상점 <이름> 제한 <슬롯> <개수> &7(1인당 구매 제한, 0 = 무제한)",
                "&e/상점 <이름> 판매제한 <슬롯> <개수> &7(1인당 하루 판매 제한, 0 = 무제한)",
                "&e/상점 <이름> 결제 <슬롯> <개수|해제> &7(손에 든 아이템으로 구매 · 구매가격도 있으면 같이 받음)",
                "&e/상점 <이름> 구매초기화 [슬롯] &7· &e판매초기화 [슬롯]",
                "&e/상점 전체구매초기화 &7· &e/상점 전체판매초기화",
                "&e/상점 <이름> 정보 &7· &e/상점 <이름> 열기",
                "&e/상점 <이름> 복사 <새상점> [판매가배율] &7(무역 상점 등)",
                "&e/상점 시세갱신 &7· &e/상점 리로드",
                "&e/상점열기 <이름> [플레이어] &7(NPC 연동)"))
            plugin.msg(s, l);
    }

    private static int num(String s) { try { return (int) Math.round(Double.parseDouble(s)); } catch (Exception e) { return -1; } }
    private static long lnum(String s) { try { return Math.round(Double.parseDouble(s)); } catch (Exception e) { return -1; } }
    private static double dnum(String s) { try { return Double.parseDouble(s); } catch (Exception e) { return -1; } }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String alias, String[] a) {
        List<String> opts;
        if (cmd.getName().equals("상점열기")) {
            opts = a.length == 1 ? new ArrayList<>(shops.keySet()) : null;
            if (opts == null) return null;
        } else if (a.length == 1) {
            opts = new ArrayList<>(shops.keySet());
            opts.addAll(List.of("목록", "시세갱신", "전체구매초기화", "전체판매초기화", "리로드", "기본세팅"));
        } else if (a.length == 2 && shops.containsKey(a[0])) opts = SUBS;
        else if (a.length == 2) opts = List.of("생성");
        else return List.of();
        List<String> out = new ArrayList<>();
        for (String o : opts) if (o.startsWith(a[a.length - 1])) out.add(o);
        return out;
    }
}
