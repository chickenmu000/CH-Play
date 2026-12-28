package com.ch.play.life;

import com.ch.play.CHPlay;
import com.ch.play.Text;
import com.ch.play.land.Plot;
import com.ch.play.station.StationMenu;
import org.bukkit.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 떠돌이 상인 (merchant.yml)
 *  - interval 분마다 랜덤 마을(접속한 사람의 마을 우선)에 찾아와서 stay 분 동안 머물러요.
 *  - 물건은 목록(pool)에서 랜덤으로 slots 개. 사람마다 살 수 있는 개수(limit)가 있어요.
 *  - /상인 : 상인이 있는 곳으로 가기 · /상인관리 : 물건 목록 · 소환 · 보내기
 */
public final class MerchantService implements Listener {

    public static final class Ware {
        public ItemStack item;
        public double price;
        public int limit = 1;
        public double weight = 10;

        Ware(ItemStack item, double price) {
            this.item = item;
            this.price = price;
        }
    }

    private final CHPlay plugin;
    private final List<Ware> pool = new ArrayList<>();
    private final NamespacedKey key;
    public int interval = 60, stay = 15, slots = 6;
    public boolean announce = true;
    private boolean couponAdded;

    private Entity trader;
    private Plot at;
    private long leaveAt, nextAt;
    private final List<Ware> stock = new ArrayList<>();
    private final Map<UUID, Map<Integer, Integer>> bought = new HashMap<>();
    private BukkitTask task;

    public MerchantService(CHPlay plugin) {
        this.plugin = plugin;
        this.key = new NamespacedKey(plugin, "merchant");
    }

    public List<Ware> pool() { return pool; }
    public boolean here() { return trader != null && trader.isValid(); }

    // ------------------------------------------------------------------ 오고 가기

    public void start() {
        if (task != null) task.cancel();
        nextAt = System.currentTimeMillis() + interval * 60_000L;
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20 * 5, 20 * 5);
    }

    public void stop() {
        if (task != null) task.cancel();
        task = null;
        leave(false);
    }

    private void tick() {
        long now = System.currentTimeMillis();
        if (at != null) {
            if (now >= leaveAt) {
                leave(true);
                nextAt = now + interval * 60_000L;
                return;
            }
            if (trader == null || !trader.isValid()) {
                Location l = at.spawn();
                if (l != null && l.getWorld().isChunkLoaded(l.getBlockX() >> 4, l.getBlockZ() >> 4)) spawnTrader(l);
            }
            if (trader != null && trader.isValid()) {
                trader.customName(Text.c("&e떠돌이 상인 &7(" + Text.time((leaveAt - now) / 1000) + ")"));
                trader.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, trader.getLocation().add(0, 2.2, 0), 1, 0.3, 0.1, 0.3, 0);
            }
            return;
        }
        if (interval > 0 && now >= nextAt && !Bukkit.getOnlinePlayers().isEmpty()) {
            if (!come(null)) nextAt = now + 5 * 60_000L;
        }
    }

    /** 상인 오기. plot 이 null 이면 랜덤 마을. */
    public boolean come(Plot plot) {
        leave(false);
        if (plot == null) plot = pickPlot();
        if (plot == null || plot.spawn() == null) return false;
        at = plot;
        leaveAt = System.currentTimeMillis() + stay * 60_000L;
        rollStock();
        bought.clear();
        Location l = plot.spawn();
        if (l.getWorld().isChunkLoaded(l.getBlockX() >> 4, l.getBlockZ() >> 4)) spawnTrader(l);
        if (announce) {
            String name = Text.plainName(plot.title());
            Bukkit.getServer().sendMessage(Text.c("&6&l[떠돌이 상인] &e" + name + " &f마을에 떠돌이 상인이 찾아왔어요! &7(" + stay + "분)"));
            Bukkit.getServer().sendMessage(Text.c("&7  /상인 &f을 입력하면 바로 갈 수 있어요.")
                    .clickEvent(net.kyori.adventure.text.event.ClickEvent.runCommand("/상인")));
            for (Player p : Bukkit.getOnlinePlayers()) p.playSound(p.getLocation(), Sound.ENTITY_WANDERING_TRADER_YES, 0.5f, 1.1f);
        }
        return true;
    }

    public void leave(boolean say) {
        if (trader != null && trader.isValid()) {
            trader.getWorld().spawnParticle(Particle.CLOUD, trader.getLocation().add(0, 1, 0), 20, 0.3, 0.5, 0.3, 0.02);
            trader.remove();
        }
        trader = null;
        if (at != null && say && announce) Bukkit.getServer().sendMessage(Text.c("&6[떠돌이 상인] &7상인이 다음 마을로 떠났어요."));
        at = null;
        stock.clear();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.getOpenInventory().getTopInventory().getHolder() instanceof Shop) p.closeInventory();
        }
    }

    private Plot pickPlot() {
        List<Plot> online = new ArrayList<>(), any = new ArrayList<>();
        for (Plot p : plugin.plots().all()) {
            if (!p.owned()) continue;
            any.add(p);
            boolean on = false;
            for (Player pl : Bukkit.getOnlinePlayers()) if (p.member(pl.getUniqueId())) on = true;
            if (on) online.add(p);
        }
        List<Plot> from = online.isEmpty() ? any : online;
        return from.isEmpty() ? null : from.get(ThreadLocalRandom.current().nextInt(from.size()));
    }

    private void rollStock() {
        stock.clear();
        List<Ware> left = new ArrayList<>(pool);
        ThreadLocalRandom r = ThreadLocalRandom.current();
        for (int i = 0; i < slots && !left.isEmpty(); i++) {
            double total = 0;
            for (Ware w : left) total += Math.max(0, w.weight);
            double x = r.nextDouble() * total;
            Ware pick = left.get(0);
            for (Ware w : left) {
                x -= Math.max(0, w.weight);
                if (x <= 0) {
                    pick = w;
                    break;
                }
            }
            left.remove(pick);
            stock.add(pick);
        }
    }

    private void spawnTrader(Location l) {
        trader = l.getWorld().spawn(l, WanderingTrader.class, t -> {
            t.setAI(false);
            t.setInvulnerable(true);
            t.setSilent(true);
            t.setPersistent(false);
            t.setRemoveWhenFarAway(false);
            t.setDespawnDelay(0);
            t.setCustomNameVisible(true);
            t.customName(Text.c("&e떠돌이 상인"));
            t.getPersistentDataContainer().set(key, PersistentDataType.BYTE, (byte) 1);
        });
    }

    /** /상인 : 상인 있는 곳으로 */
    public void go(Player p) {
        if (at == null) {
            long left = Math.max(0, (nextAt - System.currentTimeMillis()) / 1000);
            plugin.msg(p, "&7지금은 떠돌이 상인이 없어요." + (interval > 0 ? " &8(다음 방문까지 약 " + Text.time(left) + ")" : ""));
            return;
        }
        Location l = trader != null && trader.isValid() ? trader.getLocation().add(1.5, 0, 0) : at.spawn();
        if (l == null) return;
        p.teleport(l);
        plugin.msg(p, "&e" + Text.plainName(at.title()) + " &7마을의 떠돌이 상인에게 왔어요. 우클릭해서 구경하세요.");
    }

    public String status() {
        if (at == null) return "&7상인 없음 &8(다음 방문까지 " + Text.time(Math.max(0, (nextAt - System.currentTimeMillis()) / 1000)) + ")";
        return "&e" + Text.plainName(at.title()) + " &7마을에 있어요 &8(" + Text.time((leaveAt - System.currentTimeMillis()) / 1000) + " 남음)";
    }

    // ------------------------------------------------------------------ 이벤트

    @EventHandler(priority = EventPriority.HIGH)
    public void onTouch(PlayerInteractEntityEvent e) {
        if (!e.getRightClicked().getPersistentDataContainer().has(key, PersistentDataType.BYTE)) return;
        e.setCancelled(true);
        if (e.getHand() != EquipmentSlot.HAND) return;
        if (e.getRightClicked() != trader) {
            e.getRightClicked().remove();
            return;
        }
        new Shop(e.getPlayer()).open();
    }

    @EventHandler(ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        if (e.getEntity().getPersistentDataContainer().has(key, PersistentDataType.BYTE)) e.setCancelled(true);
    }

    // ------------------------------------------------------------------ 가게 창

    private final class Shop implements InventoryHolder, StationMenu {
        private final Player viewer;
        private final Inventory inv;

        Shop(Player viewer) {
            this.viewer = viewer;
            this.inv = Bukkit.createInventory(this, 27, Text.c("&8떠돌이 상인"));
        }

        @Override
        public Inventory getInventory() { return inv; }

        void open() {
            render();
            viewer.openInventory(inv);
            viewer.playSound(viewer.getLocation(), Sound.ENTITY_WANDERING_TRADER_TRADE, 0.6f, 1f);
        }

        void render() {
            inv.clear();
            ItemStack line = Text.item(Material.BROWN_STAINED_GLASS_PANE, " ", List.of());
            for (int i = 0; i < 27; i++) inv.setItem(i, line);
            inv.setItem(4, Text.item(Material.EMERALD, "&e떠돌이 상인", List.of(
                    "&7오늘만 파는 귀한 물건이에요.", "&7떠나기까지: &f" + Text.time(Math.max(0, (leaveAt - System.currentTimeMillis()) / 1000)),
                    "&7가진 골드: &6" + Text.money(plugin.economy().ok() ? plugin.economy().balance(viewer) : 0))));
            int[] slotsAt = {10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 22, 23, 24, 25};
            Map<Integer, Integer> mine = bought.getOrDefault(viewer.getUniqueId(), Map.of());
            for (int i = 0; i < stock.size() && i < slotsAt.length; i++) {
                Ware w = stock.get(i);
                int left = w.limit <= 0 ? -1 : w.limit - mine.getOrDefault(i, 0);
                ItemStack it = w.item.clone();
                ItemMeta m = it.getItemMeta();
                List<net.kyori.adventure.text.Component> lore = new ArrayList<>(Objects.requireNonNullElse(m.lore(), List.of()));
                lore.add(Text.c(""));
                lore.add(Text.c("&6가격: " + Text.money(w.price) + " 골드"));
                lore.add(Text.c(left < 0 ? "&7개수 제한 없음" : left > 0 ? "&7남은 개수: &f" + left : "&c다 샀어요"));
                lore.add(Text.c(left == 0 ? "" : "&e클릭: 사기"));
                m.lore(lore);
                it.setItemMeta(m);
                inv.setItem(slotsAt[i], it);
            }
        }

        @Override
        public void click(Player p, int slot, ClickType click) {
            int[] slotsAt = {10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 22, 23, 24, 25};
            int idx = -1;
            for (int i = 0; i < slotsAt.length; i++) if (slotsAt[i] == slot) idx = i;
            if (idx < 0 || idx >= stock.size() || at == null) return;
            Ware w = stock.get(idx);
            Map<Integer, Integer> mine = bought.computeIfAbsent(p.getUniqueId(), k -> new HashMap<>());
            int has = mine.getOrDefault(idx, 0);
            if (w.limit > 0 && has >= w.limit) {
                plugin.msg(p, "&c이건 더 살 수 없어요.");
                return;
            }
            if (w.price > 0) {
                if (!plugin.economy().ok() || plugin.economy().balance(p) < w.price) {
                    plugin.msg(p, "&c골드가 부족해요. &7(" + Text.money(w.price) + " 필요)");
                    return;
                }
                if (!plugin.economy().withdraw(p, w.price)) return;
            }
            mine.put(idx, has + 1);
            plugin.daily().progress(p, "merchant", 1);
            p.getInventory().addItem(w.item.clone()).values().forEach(r -> p.getWorld().dropItemNaturally(p.getLocation(), r));
            p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_YES, 0.6f, 1.2f);
            plugin.msg(p, "&a" + com.ch.play.tech.TechRegistry.itemName(w.item) + " &a×" + w.item.getAmount() + " &7을(를) 샀어요.");
            render();
        }
    }

    // ------------------------------------------------------------------ 관리 창

    public void openAdmin(Player p) {
        new Admin(p).open();
    }

    private final class Admin implements InventoryHolder, StationMenu {
        private final Player viewer;
        private final Inventory inv;

        Admin(Player viewer) {
            this.viewer = viewer;
            this.inv = Bukkit.createInventory(this, 54, Text.c("&8떠돌이 상인 관리"));
        }

        @Override
        public Inventory getInventory() { return inv; }

        void open() {
            render();
            viewer.openInventory(inv);
        }

        void render() {
            inv.clear();
            for (int i = 0; i < Math.min(45, pool.size()); i++) {
                Ware w = pool.get(i);
                ItemStack it = w.item.clone();
                ItemMeta m = it.getItemMeta();
                List<net.kyori.adventure.text.Component> lore = new ArrayList<>(Objects.requireNonNullElse(m.lore(), List.of()));
                lore.add(Text.c(""));
                lore.add(Text.c("&6가격 " + Text.money(w.price) + " &7· 1인 " + (w.limit <= 0 ? "무제한" : w.limit + "개") + " &7· 가중치 " + Text.money(w.weight)));
                lore.add(Text.c("&e좌클릭: 가격  &e우클릭: 1인 개수"));
                lore.add(Text.c("&e쉬프트+좌클릭: 가중치  &c쉬프트+우클릭: 빼기"));
                m.lore(lore);
                it.setItemMeta(m);
                inv.setItem(i, it);
            }
            ItemStack line = Text.item(Material.BLACK_STAINED_GLASS_PANE, " ", List.of());
            for (int i = 45; i < 54; i++) inv.setItem(i, line);
            inv.setItem(45, Text.item(Material.LIME_DYE, "&a손에 든 아이템 넣기", List.of("&7개수 = 손에 든 개수", "&7클릭 후 채팅에 가격 입력")));
            inv.setItem(47, Text.item(Material.CLOCK, "&e방문 간격 &f" + interval + "분 &7· 머무는 시간 &f" + stay + "분",
                    List.of("&e좌클릭: 간격 입력 (0 = 자동으로 안 와요)", "&e우클릭: 머무는 시간 입력")));
            inv.setItem(48, Text.item(Material.CHEST, "&e파는 물건 수 &f" + slots + "개", List.of("&7좌클릭 +1 · 우클릭 -1")));
            inv.setItem(49, Text.item(Material.EMERALD, "&e지금 상태", List.of(status())));
            inv.setItem(50, Text.item(Material.VILLAGER_SPAWN_EGG, "&a지금 부르기", List.of("&7좌클릭: 내가 서 있는 마을로", "&7우클릭: 랜덤 마을로")));
            inv.setItem(51, Text.item(Material.BARRIER, "&c보내기", List.of("&7지금 있는 상인을 보내요")));
        }

        private void ask(Player p, String prompt, java.util.function.Consumer<String> on) {
            plugin.chat().ask(p, prompt, t -> {
                on.accept(t);
                save();
            }, this::open);
        }

        @Override
        public void click(Player p, int slot, ClickType click) {
            if (slot < 45) {
                if (slot >= pool.size()) return;
                Ware w = pool.get(slot);
                if (click == ClickType.SHIFT_RIGHT) {
                    pool.remove(w);
                    save();
                } else if (click == ClickType.SHIFT_LEFT) {
                    ask(p, "&f가중치를 입력하세요. &7(클수록 자주 나와요, 기본 10)", t -> w.weight = Math.max(0, Double.parseDouble(t.trim())));
                    return;
                } else if (click.isRightClick()) {
                    ask(p, "&f한 사람이 살 수 있는 개수를 입력하세요. &7(0 = 무제한)", t -> w.limit = Math.max(0, Integer.parseInt(t.trim())));
                    return;
                } else {
                    ask(p, "&f가격(골드)을 입력하세요.", t -> w.price = Math.max(0, Double.parseDouble(t.replace(",", "").trim())));
                    return;
                }
                render();
                return;
            }
            switch (slot) {
                case 45 -> {
                    ItemStack hand = p.getInventory().getItemInMainHand();
                    if (hand.getType().isAir()) {
                        plugin.msg(p, "&c팔 아이템을 손에 들고 클릭하세요.");
                        return;
                    }
                    ItemStack proto = hand.clone();
                    ask(p, "&f가격(골드)을 입력하세요.", t -> pool.add(new Ware(proto, Math.max(0, Double.parseDouble(t.replace(",", "").trim())))));
                }
                case 47 -> {
                    if (click.isRightClick()) ask(p, "&f머무는 시간(분)을 입력하세요.", t -> stay = Math.max(1, Integer.parseInt(t.trim())));
                    else ask(p, "&f방문 간격(분)을 입력하세요. &7(0 = 자동으로 안 와요)", t -> {
                        interval = Math.max(0, Integer.parseInt(t.trim()));
                        nextAt = System.currentTimeMillis() + interval * 60_000L;
                    });
                }
                case 48 -> {
                    slots = Math.max(1, Math.min(14, slots + (click.isRightClick() ? -1 : 1)));
                    save();
                    render();
                }
                case 50 -> {
                    Plot plot = click.isRightClick() ? null : plugin.plots().at(p.getLocation());
                    if (!click.isRightClick() && (plot == null || !plot.owned())) {
                        plugin.msg(p, "&c주인이 있는 마을 안에 서서 눌러 주세요.");
                        return;
                    }
                    if (pool.isEmpty()) {
                        plugin.msg(p, "&c파는 물건 목록이 비어 있어요.");
                        return;
                    }
                    if (!come(plot)) plugin.msg(p, "&c상인을 부를 마을이 없어요.");
                    render();
                }
                case 51 -> {
                    leave(true);
                    nextAt = System.currentTimeMillis() + interval * 60_000L;
                    render();
                }
                default -> { }
            }
        }
    }

    // ------------------------------------------------------------------ 불러오기 · 저장

    public void load() {
        pool.clear();
        File f = new File(plugin.getDataFolder(), "merchant.yml");
        if (!f.exists()) {
            defaults();
            addCoupon();
            save();
            return;
        }
        YamlConfiguration y = YamlConfiguration.loadConfiguration(f);
        interval = y.getInt("interval-minutes", 60);
        stay = Math.max(1, y.getInt("stay-minutes", 15));
        slots = Math.max(1, Math.min(14, y.getInt("slots", 6)));
        announce = y.getBoolean("announce", true);
        ConfigurationSection ws = y.getConfigurationSection("pool");
        if (ws != null) for (String k : ws.getKeys(false)) {
            ConfigurationSection s = ws.getConfigurationSection(k);
            if (s == null) continue;
            ItemStack it = s.getItemStack("item");
            if (it == null || it.getType().isAir()) continue;
            Ware w = new Ware(it, s.getDouble("price", 100));
            w.limit = s.getInt("limit", 1);
            w.weight = s.getDouble("weight", 10);
            pool.add(w);
        }
        couponAdded = y.getBoolean("cosmetic-coupon-added", false);
        if (!couponAdded) {
            addCoupon();
            save();
        }
    }

    /** 치장 선택쿠폰을 한 번만 목록에 넣어요 (/상인관리 에서 빼면 다시 안 넣어요) */
    private void addCoupon() {
        if (couponAdded || plugin.cosBox() == null) return;
        Ware w = new Ware(plugin.cosBox().coupon(1), 300000);
        w.limit = 1;
        w.weight = 3;
        pool.add(w);
        couponAdded = true;
    }

    public void save() {
        YamlConfiguration y = new YamlConfiguration();
        y.options().setHeader(List.of("떠돌이 상인. /상인관리 에서 바꿀 수 있어요.",
                "interval-minutes 방문 간격(0 = 자동으로 안 와요) · stay-minutes 머무는 시간 · slots 파는 물건 수"));
        y.set("interval-minutes", interval);
        y.set("stay-minutes", stay);
        y.set("slots", slots);
        y.set("announce", announce);
        y.set("cosmetic-coupon-added", couponAdded);
        for (int i = 0; i < pool.size(); i++) {
            Ware w = pool.get(i);
            y.set("pool." + i + ".item", w.item);
            y.set("pool." + i + ".price", w.price);
            y.set("pool." + i + ".limit", w.limit);
            y.set("pool." + i + ".weight", w.weight);
        }
        try {
            plugin.getDataFolder().mkdirs();
            y.save(new File(plugin.getDataFolder(), "merchant.yml"));
        } catch (IOException e) {
            plugin.getLogger().warning("merchant.yml 저장 실패: " + e.getMessage());
        }
    }

    private void ware(ItemStack it, double price, int limit, double weight) {
        Ware w = new Ware(it, price);
        w.limit = limit;
        w.weight = weight;
        pool.add(w);
    }

    private void defaults() {
        ware(com.ch.play.station.Materials.steel(4), 800, 3, 12);
        ware(com.ch.play.station.Materials.hardPlank(4), 600, 3, 12);
        ware(new ItemStack(Material.GOLDEN_CARROT, 8), 300, 2, 10);
        ware(new ItemStack(Material.HONEY_BOTTLE, 4), 250, 2, 10);
        ware(new ItemStack(Material.CAKE, 1), 400, 1, 8);
        ware(new ItemStack(Material.EXPERIENCE_BOTTLE, 8), 500, 2, 8);
        ware(new ItemStack(Material.NAME_TAG, 1), 700, 1, 5);
        ware(new ItemStack(Material.SADDLE, 1), 900, 1, 4);
        ware(new ItemStack(Material.DIAMOND, 2), 2000, 1, 3);
        ware(new ItemStack(Material.ENCHANTED_GOLDEN_APPLE, 1), 8000, 1, 1);
    }
}
