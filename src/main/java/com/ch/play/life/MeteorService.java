package com.ch.play.life;

import com.ch.play.CHPlay;
import com.ch.play.Text;
import com.ch.play.station.StationMenu;
import org.bukkit.*;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.ItemDespawnEvent;
import org.bukkit.event.entity.ItemMergeEvent;
import org.bukkit.event.inventory.ClickType;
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
 * 유성우의 밤 (meteor.yml)
 *  - 밤이 되면 chance% 확률로 유성우가 시작돼요. 별똥별이 떨어진 자리에 별조각이 생겨요.
 *  - 별조각: 상점(희귀)에서 팔거나, 요리 재료로 써요.
 *  /유성우관리 시작 | 끝 | 리로드 · /별교환관리 (교환 목록)
 */
public final class MeteorService implements Listener, TabExecutor {

    public static final class Trade {
        public ItemStack item;
        public int cost;

        Trade(ItemStack item, int cost) {
            this.item = item;
            this.cost = cost;
        }
    }

    private final CHPlay plugin;
    private final NamespacedKey starKey, dropKey;
    private final List<Trade> trades = new ArrayList<>();
    private final Map<String, Long> showerUntil = new HashMap<>();
    private final Map<String, Boolean> wasNight = new HashMap<>();
    private final Map<UUID, Long> nextStar = new HashMap<>();
    private final Map<UUID, Integer> caughtThisNight = new HashMap<>();
    private BukkitTask task;

    public double chance = 30;
    public int minutes = 5;
    public int minGap = 6, maxGap = 14;
    public List<String> worlds = new ArrayList<>();
    public String model = "";

    public MeteorService(CHPlay plugin) {
        this.plugin = plugin;
        this.starKey = new NamespacedKey(plugin, "stardust");
        this.dropKey = new NamespacedKey(plugin, "stardust_drop");
    }

    // ------------------------------------------------------------------ 별조각

    public ItemStack star(int n) {
        ItemStack it = Text.item(Material.AMETHYST_SHARD, "&e✦ 별조각", List.of(
                "&7유성우의 밤에 떨어진 반짝이는 조각.",
                "&f상점(희귀 재료 판매소)&7에서 팔거나",
                "&7조리대에서 특별한 요리 재료로 써요."));
        ItemMeta m = it.getItemMeta();
        m.getPersistentDataContainer().set(starKey, PersistentDataType.BYTE, (byte) 1);
        m.setEnchantmentGlintOverride(true);
        if (com.ch.play.IA.isIa(model)) {
            it.setItemMeta(m);
            com.ch.play.IA.skin(it, com.ch.play.IA.id(model));
            m = it.getItemMeta();
        }
        it.setItemMeta(m);
        it.setAmount(Math.max(1, Math.min(64, n)));
        return it;
    }

    public boolean isStar(ItemStack it) {
        return it != null && it.hasItemMeta() && it.getItemMeta().getPersistentDataContainer().has(starKey, PersistentDataType.BYTE);
    }

    private int countStars(Player p) {
        int n = 0;
        for (ItemStack it : p.getInventory().getStorageContents()) if (isStar(it)) n += it.getAmount();
        return n;
    }

    private void takeStars(Player p, int n) {
        ItemStack[] inv = p.getInventory().getStorageContents();
        for (int i = 0; i < inv.length && n > 0; i++) {
            if (!isStar(inv[i])) continue;
            int t = Math.min(n, inv[i].getAmount());
            inv[i].setAmount(inv[i].getAmount() - t);
            n -= t;
            p.getInventory().setItem(i, inv[i].getAmount() <= 0 ? null : inv[i]);
        }
    }

    // ------------------------------------------------------------------ 유성우

    private boolean allowed(World w) {
        if (w.getEnvironment() != World.Environment.NORMAL) return false;
        return worlds.isEmpty() || worlds.contains(w.getName());
    }

    private static boolean night(World w) {
        long t = w.getTime();
        return t >= 13000 && t <= 22800;
    }

    /** 어느 월드에서든 유성우가 내리는 중이면 (펠 출현 보너스용) */
    public boolean anyActive() {
        long now = System.currentTimeMillis();
        for (var e : showerUntil.entrySet()) {
            World w = org.bukkit.Bukkit.getWorld(e.getKey());
            if (w != null && e.getValue() > now && night(w)) return true;
        }
        return false;
    }

    public boolean active(World w) {
        Long u = showerUntil.get(w.getName());
        return u != null && u > System.currentTimeMillis() && night(w);
    }

    public void start() {
        if (task != null) task.cancel();
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 40, 20);
    }

    public void stop() {
        if (task != null) task.cancel();
        task = null;
    }

    public void begin(World w) {
        showerUntil.put(w.getName(), System.currentTimeMillis() + minutes * 60_000L);
        caughtThisNight.clear();
        for (Player p : w.getPlayers()) {
            p.showTitle(net.kyori.adventure.title.Title.title(Text.c("&e✦ 유성우의 밤 ✦"), Text.c("&7하늘을 올려다보세요")));
            p.playSound(p.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 1f, 1.4f);
        }
        Bukkit.getServer().sendMessage(Text.c("&e✦ &f" + w.getName() + " &7월드에 &e유성우&7가 내리기 시작했어요! &8(" + minutes + "분) &7떨어진 &e별조각&7을 주워 보세요."));
    }

    public void end(World w, boolean say) {
        if (showerUntil.remove(w.getName()) == null) return;
        if (say) for (Player p : w.getPlayers()) plugin.msg(p, "&7유성우가 그쳤어요. &8(별조각은 상점에서 팔 수 있어요)");
        for (Map.Entry<UUID, Integer> e : caughtThisNight.entrySet()) {
            Player p = Bukkit.getPlayer(e.getKey());
            if (p != null && e.getValue() >= 5 && plugin.achievements() != null) plugin.achievements().add(p, "star_night", 1);
        }
        caughtThisNight.clear();
    }

    private void tick() {
        long now = System.currentTimeMillis();
        for (World w : Bukkit.getWorlds()) {
            if (!allowed(w)) continue;
            boolean n = night(w);
            boolean before = wasNight.getOrDefault(w.getName(), n);
            wasNight.put(w.getName(), n);
            if (n && !before && !w.getPlayers().isEmpty() && ThreadLocalRandom.current().nextDouble() * 100 < chance) begin(w);
            Long until = showerUntil.get(w.getName());
            if (until == null) continue;
            if (!n || until <= now) {
                end(w, true);
                continue;
            }
            // 하늘에 지나가는 별똥별 (구경용)
            for (Player p : w.getPlayers()) {
                if (ThreadLocalRandom.current().nextInt(3) == 0) streak(p, false);
                long next = nextStar.getOrDefault(p.getUniqueId(), 0L);
                if (now >= next) {
                    nextStar.put(p.getUniqueId(), now + (minGap + ThreadLocalRandom.current().nextInt(Math.max(1, maxGap - minGap + 1))) * 1000L);
                    if (next > 0) streak(p, true);
                }
            }
        }
    }

    /** 별똥별. land 면 근처 땅에 떨어져서 별조각이 생겨요 */
    private void streak(Player p, boolean land) {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        World w = p.getWorld();
        Location base = p.getLocation();
        double ang = r.nextDouble() * Math.PI * 2;
        double dist = land ? 6 + r.nextDouble() * 14 : 30 + r.nextDouble() * 30;
        int tx = (int) Math.floor(base.getX() + Math.cos(ang) * dist), tz = (int) Math.floor(base.getZ() + Math.sin(ang) * dist);
        if (land && !w.isChunkLoaded(tx >> 4, tz >> 4)) return;
        double ty = land ? w.getHighestBlockYAt(tx, tz) + 1.2 : base.getY() + 35 + r.nextDouble() * 15;
        Location target = new Location(w, tx + 0.5, ty, tz + 0.5);
        double sx = (r.nextDouble() - 0.5) * 30, sz = (r.nextDouble() - 0.5) * 30;
        Location from = target.clone().add(sx, land ? 45 : 8, sz);
        int steps = land ? 26 : 14;
        org.bukkit.util.Vector step = target.toVector().subtract(from.toVector()).multiply(1.0 / steps);
        if (land) w.playSound(target, Sound.ENTITY_FIREWORK_ROCKET_LAUNCH, 1.5f, 0.6f);
        new org.bukkit.scheduler.BukkitRunnable() {
            int i = 0;
            final Location cur = from.clone();

            @Override
            public void run() {
                if (i++ >= steps) {
                    cancel();
                    if (land) impact(target);
                    return;
                }
                cur.add(step);
                w.spawnParticle(Particle.END_ROD, cur, 2, 0.05, 0.05, 0.05, 0.01, null, true);
                w.spawnParticle(Particle.FIREWORK, cur, 1, 0.1, 0.1, 0.1, 0.01, null, true);
                if (land && i % 3 == 0) w.spawnParticle(Particle.WAX_ON, cur, 2, 0.2, 0.2, 0.2, 0, null, true);
            }
        }.runTaskTimer(plugin, 0, 1);
    }

    private void impact(Location at) {
        World w = at.getWorld();
        w.playSound(at, Sound.BLOCK_AMETHYST_BLOCK_BREAK, 1.2f, 0.8f);
        w.playSound(at, Sound.ENTITY_FIREWORK_ROCKET_TWINKLE, 1f, 1.2f);
        w.spawnParticle(Particle.FIREWORK, at, 25, 0.3, 0.3, 0.3, 0.12, null, true);
        w.spawnParticle(Particle.END_ROD, at, 15, 0.4, 0.4, 0.4, 0.05, null, true);
        Item drop = w.dropItem(at, star(1), it -> {
            it.setVelocity(new org.bukkit.util.Vector(0, 0.15, 0));
            it.setGlowing(true);
            it.setUnlimitedLifetime(false);
            it.setTicksLived(6000 - 20 * 90); // 90초 뒤 사라져요
            it.getPersistentDataContainer().set(dropKey, PersistentDataType.BYTE, (byte) 1);
            it.customName(Text.c("&e✦ 별조각"));
            it.setCustomNameVisible(true);
        });
        if (drop == null) return;
    }

    @EventHandler(ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent e) {
        if (!(e.getEntity() instanceof Player p) || !isStar(e.getItem().getItemStack())) return;
        if (!e.getItem().getPersistentDataContainer().has(dropKey, PersistentDataType.BYTE)) return;
        int n = e.getItem().getItemStack().getAmount();
        e.getItem().getPersistentDataContainer().remove(dropKey);
        p.playSound(p.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1f, 1.5f);
        p.sendActionBar(Text.c("&e✦ 별조각을 주웠어요! &7(가진 별조각 " + (countStars(p) + n) + "개)"));
        caughtThisNight.merge(p.getUniqueId(), n, Integer::sum);
        if (plugin.daily() != null) plugin.daily().progress(p, "stardust", n);
    }

    @EventHandler(ignoreCancelled = true)
    public void onMerge(ItemMergeEvent e) {
        if (e.getEntity().getPersistentDataContainer().has(dropKey, PersistentDataType.BYTE)) e.setCancelled(true);
    }

    // ------------------------------------------------------------------ 별 교환

    private final class Shop implements InventoryHolder, StationMenu {
        private final Player viewer;
        private final boolean admin;
        private final Inventory inv;

        Shop(Player viewer, boolean admin) {
            this.viewer = viewer;
            this.admin = admin;
            this.inv = Bukkit.createInventory(this, 54, Text.c(admin ? "&8별 교환 관리" : "&8✦ 별 교환"));
        }

        @Override
        public Inventory getInventory() { return inv; }

        void open() {
            render();
            viewer.openInventory(inv);
        }

        void render() {
            inv.clear();
            int have = countStars(viewer);
            for (int i = 0; i < Math.min(45, trades.size()); i++) {
                Trade t = trades.get(i);
                ItemStack it = t.item.clone();
                ItemMeta m = it.getItemMeta();
                List<net.kyori.adventure.text.Component> lore = new ArrayList<>(Objects.requireNonNullElse(m.lore(), List.of()));
                lore.add(Text.c(""));
                lore.add(Text.c("&e✦ 별조각 " + t.cost + "개"));
                lore.add(Text.c(admin ? "&e좌클릭: 개수 바꾸기  &c쉬프트+우클릭: 빼기" : have >= t.cost ? "&e클릭: 바꾸기" : "&c별조각이 부족해요"));
                m.lore(lore);
                it.setItemMeta(m);
                inv.setItem(i, it);
            }
            ItemStack line = Text.item(Material.PURPLE_STAINED_GLASS_PANE, " ", List.of());
            for (int i = 45; i < 54; i++) inv.setItem(i, line);
            inv.setItem(49, star(Math.max(1, Math.min(64, have))));
            ItemMeta sm = inv.getItem(49).getItemMeta();
            sm.displayName(Text.c("&e가진 별조각: " + have + "개"));
            inv.getItem(49).setItemMeta(sm);
            if (admin) inv.setItem(45, Text.item(Material.LIME_DYE, "&a손에 든 아이템 넣기", List.of("&7클릭 후 채팅에 별조각 개수")));
        }

        @Override
        public void click(Player p, int slot, ClickType click) {
            if (admin && slot == 45) {
                ItemStack hand = p.getInventory().getItemInMainHand();
                if (hand.getType().isAir()) return;
                ItemStack proto = hand.clone();
                plugin.chat().ask(p, "&f필요한 별조각 개수를 입력하세요.", t -> {
                    trades.add(new Trade(proto, Math.max(1, Integer.parseInt(t.trim()))));
                    save();
                }, this::open);
                return;
            }
            if (slot >= 45 || slot >= trades.size()) return;
            Trade t = trades.get(slot);
            if (admin) {
                if (click == ClickType.SHIFT_RIGHT) {
                    trades.remove(t);
                    save();
                    render();
                } else plugin.chat().ask(p, "&f필요한 별조각 개수를 입력하세요.", x -> {
                    t.cost = Math.max(1, Integer.parseInt(x.trim()));
                    save();
                }, this::open);
                return;
            }
            if (countStars(p) < t.cost) {
                plugin.msg(p, "&c별조각이 부족해요. &7(" + t.cost + "개 필요)");
                return;
            }
            takeStars(p, t.cost);
            p.getInventory().addItem(t.item.clone()).values().forEach(x -> p.getWorld().dropItemNaturally(p.getLocation(), x));
            p.playSound(p.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1f, 1.2f);
            plugin.msg(p, "&a별조각 " + t.cost + "개로 " + com.ch.play.tech.TechRegistry.itemName(t.item) + " ×" + t.item.getAmount() + " 을(를) 받았어요.");
            render();
        }
    }

    // ------------------------------------------------------------------ 명령어

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        switch (command.getName()) {
            case "유성우관리" -> {
                if (!sender.hasPermission("chplay.admin")) return true;
                World w = sender instanceof Player p ? p.getWorld() : Bukkit.getWorlds().get(0);
                String sub = args.length == 0 ? "" : args[0];
                switch (sub) {
                    case "시작" -> {
                        if (!night(w)) plugin.msg(sender, "&7낮이라 밤이 될 때까지 별은 안 보여요. &8(/time set night)");
                        begin(w);
                    }
                    case "끝" -> end(w, true);
                    case "별조각" -> {
                        Player to = args.length >= 2 ? Bukkit.getPlayerExact(args[1]) : sender instanceof Player p ? p : null;
                        int n = 1;
                        try { if (args.length >= 3) n = Integer.parseInt(args[2]); } catch (NumberFormatException ignored) { }
                        if (to != null) to.getInventory().addItem(star(n));
                    }
                    case "리로드" -> {
                        load();
                        plugin.msg(sender, "&ameteor.yml 을 다시 불러왔어요.");
                    }
                    default -> plugin.msg(sender, "&7/유성우관리 [시작|끝|별조각 <닉> [개수]|리로드] &8(확률 " + Text.money(chance) + "%, " + minutes + "분)");
                }
            }
            default -> { }
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (command.getName().equals("유성우관리") && args.length == 1) return List.of("시작", "끝", "별조각", "리로드");
        return List.of();
    }

    // ------------------------------------------------------------------ 저장

    public void load() {
        trades.clear();
        File f = new File(plugin.getDataFolder(), "meteor.yml");
        if (!f.exists()) {
            defaults();
            save();
            return;
        }
        YamlConfiguration y = YamlConfiguration.loadConfiguration(f);
        chance = y.getDouble("chance", 30);
        minutes = Math.max(1, y.getInt("minutes", 5));
        minGap = Math.max(2, y.getInt("star-every.min", 6));
        maxGap = Math.max(minGap, y.getInt("star-every.max", 14));
        worlds = y.getStringList("worlds");
        model = y.getString("stardust-model", "");
        ConfigurationSection ts = y.getConfigurationSection("trades");
        if (ts != null) for (String k : ts.getKeys(false)) {
            ItemStack it = ts.getItemStack(k + ".item");
            if (it != null && !it.getType().isAir()) trades.add(new Trade(it, Math.max(1, ts.getInt(k + ".cost", 5))));
        }
    }

    public void save() {
        YamlConfiguration y = new YamlConfiguration();
        y.options().setHeader(List.of("유성우의 밤. 밤이 되면 chance% 확률로 minutes 분 동안 별이 떨어져요.",
                "star-every: 한 사람 근처에 별조각이 떨어지는 간격(초) · worlds: 비우면 모든 일반 월드",
                "stardust-model: 별조각 모양 (ItemsAdder ia:네임스페이스:아이디, 비우면 자수정 조각)",
                "trades: /별교환관리 에서 바꿀 수 있어요"));
        y.set("chance", chance);
        y.set("minutes", minutes);
        y.set("star-every.min", minGap);
        y.set("star-every.max", maxGap);
        y.set("worlds", worlds);
        y.set("stardust-model", model);
        for (int i = 0; i < trades.size(); i++) {
            y.set("trades." + i + ".item", trades.get(i).item);
            y.set("trades." + i + ".cost", trades.get(i).cost);
        }
        try {
            plugin.getDataFolder().mkdirs();
            y.save(new File(plugin.getDataFolder(), "meteor.yml"));
        } catch (IOException e) {
            plugin.getLogger().warning("meteor.yml 저장 실패: " + e.getMessage());
        }
    }

    private void defaults() {
        trades.add(new Trade(new ItemStack(Material.EXPERIENCE_BOTTLE, 8), 3));
        trades.add(new Trade(new ItemStack(Material.GOLDEN_CARROT, 16), 3));
        trades.add(new Trade(com.ch.play.station.Materials.steel(4), 5));
        trades.add(new Trade(new ItemStack(Material.DIAMOND, 1), 8));
        trades.add(new Trade(new ItemStack(Material.NAME_TAG, 1), 6));
        trades.add(new Trade(new ItemStack(Material.ENCHANTED_GOLDEN_APPLE, 1), 40));
    }
}
