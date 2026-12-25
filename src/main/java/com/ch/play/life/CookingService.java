package com.ch.play.life;

import com.ch.play.CHPlay;
import com.ch.play.IA;
import com.ch.play.Text;
import com.ch.play.land.Plot;
import com.ch.play.pal.OwnedPal;
import com.ch.play.station.StationMenu;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.io.File;
import java.io.IOException;
import java.util.*;

/**
 * 조리대 · 요리 (cooking.yml · cookers.yml)
 *  - 조리대: 연구소에서 연구(ref: cooking) → 하급 제작대에서 만들어요. 내 마을에 설치하고 우클릭.
 *  - 요리: 재료를 넣고 시간이 지나면 완성. 플레이어가 먹으면 버프, 음식통에 넣으면 펠이 먹고 작업 속도가 빨라져요.
 */
public final class CookingService implements Listener {

    public static final class Dish {
        public final String id;
        public String name;
        public Material base = Material.BREAD;
        public String model = "";
        public String desc = "";
        public int level = 1;
        public int seconds = 30;
        public int amount = 1;
        public final List<ItemStack> ingredients = new ArrayList<>();
        /** 펠 배고픔 채우는 양 */
        public double hunger = 40;
        /** 펠 작업 속도 % · 분 */
        public double palWork = 10;
        public double palMinutes = 5;
        /** 플레이어 효과: 종류 · 초 · 세기(0=1단계) */
        public final List<String[]> effects = new ArrayList<>();
        /** 이 연구를 해야 만들 수 있어요 (예: buff_food:1, 비우면 없음) */
        public String research = "";

        Dish(String id) {
            this.id = id;
            this.name = id;
        }
    }

    public static final class Cooker {
        public final String key, world;
        public final int x, y, z;
        public final UUID owner;
        public String dish;
        public long doneAt;
        public boolean announced;

        Cooker(String world, int x, int y, int z, UUID owner) {
            this.key = world + ":" + x + ":" + y + ":" + z;
            this.world = world;
            this.x = x;
            this.y = y;
            this.z = z;
            this.owner = owner;
        }

        public Location center() {
            World w = Bukkit.getWorld(world);
            return w == null ? null : new Location(w, x + 0.5, y + 0.5, z + 0.5);
        }

        static String key(Block b) {
            return b.getWorld().getName() + ":" + b.getX() + ":" + b.getY() + ":" + b.getZ();
        }
    }

    private final CHPlay plugin;
    private final Map<String, Dish> dishes = new LinkedHashMap<>();
    private final Map<String, Cooker> cookers = new LinkedHashMap<>();
    private final Map<UUID, double[]> buffs = new HashMap<>();
    private final NamespacedKey cookerKey, dishKey, modelKey;
    public Material block = Material.SMOKER;
    public String model = "";
    public long expPerCook = 5;
    private boolean starAdded;

    public CookingService(CHPlay plugin) {
        this.plugin = plugin;
        this.cookerKey = new NamespacedKey(plugin, "cooker");
        this.dishKey = new NamespacedKey(plugin, "dish");
        this.modelKey = new NamespacedKey(plugin, "cooker_model");
    }

    public Map<String, Dish> dishes() { return dishes; }

    // ------------------------------------------------------------------ 아이템

    public ItemStack item(int amount) {
        ItemStack it = Text.item(block, "&6조리대", List.of(
                "&7재료를 넣고 기다리면 요리가 완성돼요.",
                "&7요리는 내가 먹으면 버프,",
                "&7음식통에 넣으면 펠이 먹고 더 빨리 일해요.",
                "",
                "&e내 마을 안에 설치하고 우클릭하세요."));
        ItemMeta m = it.getItemMeta();
        m.getPersistentDataContainer().set(cookerKey, PersistentDataType.BYTE, (byte) 1);
        it.setItemMeta(m);
        if (IA.isIa(model)) IA.skin(it, IA.id(model));
        it.setAmount(Math.max(1, Math.min(64, amount)));
        return it;
    }

    public boolean isCookerItem(ItemStack it) {
        return it != null && it.hasItemMeta() && it.getItemMeta().getPersistentDataContainer().has(cookerKey, PersistentDataType.BYTE);
    }

    public ItemStack dishItem(Dish d, int amount) {
        List<String> lore = new ArrayList<>();
        if (!d.desc.isEmpty()) lore.add("&6" + d.desc);
        lore.add("");
        if (!d.effects.isEmpty()) {
            lore.add("&f먹으면:");
            for (String[] e : d.effects) {
                if (e[0].toUpperCase(Locale.ROOT).startsWith("RPG_"))
                    lore.add("&7 · &c" + effectName(e[0]).replace(" %", "") + " +" + parse(e[2], 0) + "% &7" + parse(e[1], 0) / 60 + "분");
                else lore.add("&7 · &a" + effectName(e[0]) + (parse(e[2], 0) > 0 ? " " + (parse(e[2], 0) + 1) : "") + " &7" + parse(e[1], 0) + "초");
            }
        }
        lore.add("&f음식통에 넣으면 펠이:");
        lore.add("&7 · 배고픔 &a+" + Text.money(d.hunger));
        if (d.palWork > 0) lore.add("&7 · 작업 속도 &a+" + Text.money(d.palWork) + "% &7" + Text.money(d.palMinutes) + "분");
        ItemStack it = Text.item(d.base, "&e" + d.name, lore);
        ItemMeta m = it.getItemMeta();
        m.getPersistentDataContainer().set(dishKey, PersistentDataType.STRING, d.id);
        if (d.model != null && !d.model.isEmpty()) {
            if (IA.isIa(d.model)) {
                it.setItemMeta(m);
                IA.skin(it, IA.id(d.model));
                m = it.getItemMeta();
            } else {
                NamespacedKey k = NamespacedKey.fromString(d.model);
                if (k != null) m.setItemModel(k);
            }
        }
        it.setItemMeta(m);
        it.setAmount(Math.max(1, Math.min(it.getMaxStackSize(), amount)));
        return it;
    }

    public Dish dishOf(ItemStack it) {
        if (it == null || !it.hasItemMeta()) return null;
        String id = it.getItemMeta().getPersistentDataContainer().get(dishKey, PersistentDataType.STRING);
        return id == null ? null : dishes.get(id);
    }

    /** 음식통에서 펠이 먹을 때 배고픔 (요리가 아니면 0) */
    public double hungerOf(ItemStack it) {
        Dish d = dishOf(it);
        return d == null ? 0 : d.hunger;
    }

    // ------------------------------------------------------------------ 펠 요리 버프

    public void palAte(UUID pal, ItemStack eaten, OwnedPal op) {
        Dish d = dishOf(eaten);
        if (d == null || d.palWork <= 0) return;
        double mult = 1 + d.palWork / 100.0 * plugin.traits().food(op);
        long until = System.currentTimeMillis() + (long) (d.palMinutes * 60_000);
        double[] cur = buffs.get(pal);
        if (cur != null && cur[1] > System.currentTimeMillis() && cur[0] > mult) {
            cur[1] = Math.max(cur[1], until);
            return;
        }
        buffs.put(pal, new double[]{mult, until});
    }

    public double buff(UUID pal) {
        double[] b = buffs.get(pal);
        if (b == null) return 1;
        if (b[1] < System.currentTimeMillis()) {
            buffs.remove(pal);
            return 1;
        }
        return b[0];
    }

    public long buffLeft(UUID pal) {
        double[] b = buffs.get(pal);
        return b == null ? 0 : Math.max(0, (long) (b[1] - System.currentTimeMillis()) / 1000);
    }

    // ------------------------------------------------------------------ 재료

    /** 평범한 재료(이름 없는 아이템)는 같은 종류면 다 돼요 (CH 물고기 등) */
    private static boolean matches(ItemStack need, ItemStack have) {
        if (have == null || have.getType() != need.getType()) return false;
        boolean plain = !need.hasItemMeta() || need.isSimilar(new ItemStack(need.getType()));
        return plain ? !have.hasItemMeta() || !have.getItemMeta().getPersistentDataContainer().has(dishKeyStatic(), PersistentDataType.STRING) : need.isSimilar(have);
    }

    private static NamespacedKey dishKeyStatic() {
        return new NamespacedKey("ch-play", "dish");
    }

    private static int count(Player p, ItemStack need) {
        int n = 0;
        for (ItemStack it : p.getInventory().getStorageContents()) if (matches(need, it)) n += it.getAmount();
        return n;
    }

    private static void take(Player p, ItemStack need) {
        int left = need.getAmount();
        ItemStack[] inv = p.getInventory().getStorageContents();
        for (int i = 0; i < inv.length && left > 0; i++) {
            ItemStack it = inv[i];
            if (!matches(need, it)) continue;
            int t = Math.min(left, it.getAmount());
            it.setAmount(it.getAmount() - t);
            left -= t;
            p.getInventory().setItem(i, it.getAmount() <= 0 ? null : it);
        }
    }

    private static String itemName(ItemStack it) {
        return com.ch.play.tech.TechRegistry.itemName(it);
    }

    // ------------------------------------------------------------------ 요리하기

    private String start(Player p, Cooker c, Dish d) {
        if (c.dish != null) return "&c이미 요리 중이에요.";
        if (plugin.tech().data(p).level < d.level) return "&c개척 레벨 " + d.level + "이 되어야 만들 수 있어요.";
        if (d.research != null && !d.research.isBlank() && plugin.tech().exists(d.research) && !plugin.tech().has(p.getUniqueId(), d.research))
            return "&c연구소에서 먼저 연구해야 만들 수 있어요.";
        for (ItemStack need : d.ingredients) {
            if (count(p, need) < need.getAmount()) return "&c재료가 부족해요: &f" + itemName(need) + " ×" + need.getAmount();
        }
        for (ItemStack need : d.ingredients) take(p, need);
        c.dish = d.id;
        c.doneAt = System.currentTimeMillis() + d.seconds * 1000L;
        c.announced = false;
        save();
        Location l = c.center();
        if (l != null) l.getWorld().playSound(l, Sound.BLOCK_FIRE_AMBIENT, 0.8f, 1.2f);
        plugin.msg(p, "&a" + d.name + " &7요리를 시작했어요. &f" + d.seconds + "초 &7뒤에 완성돼요.");
        return null;
    }

    private void collect(Player p, Cooker c) {
        Dish d = dishes.get(c.dish);
        c.dish = null;
        c.doneAt = 0;
        save();
        if (d == null) return;
        p.getInventory().addItem(dishItem(d, d.amount)).values().forEach(r -> p.getWorld().dropItemNaturally(p.getLocation(), r));
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_BURP, 0.6f, 1.3f);
        plugin.msg(p, "&e" + d.name + " &a×" + d.amount + " &7완성! 맛있겠다.");
        if (expPerCook > 0) plugin.pioneer().addExp(p, expPerCook, "요리");
        plugin.daily().progress(p, "cook", 1);
    }

    // ------------------------------------------------------------------ 설치 · 부수기

    private boolean inOwnVillage(Player p, Block b) {
        if (p.hasPermission("chplay.admin.bypass")) return true;
        Plot plot = plugin.plots().at(b.getLocation());
        return plot != null && plot.owned() && plot.member(p.getUniqueId());
    }

    public Cooker at(Block b) {
        return b == null ? null : cookers.get(Cooker.key(b));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        if (!isCookerItem(e.getItemInHand())) return;
        Player p = e.getPlayer();
        Block b = e.getBlockPlaced();
        if (!inOwnVillage(p, b)) {
            e.setCancelled(true);
            p.sendActionBar(Text.c("&c조리대는 내 마을 안에만 설치할 수 있어요."));
            return;
        }
        Cooker c = new Cooker(b.getWorld().getName(), b.getX(), b.getY(), b.getZ(), p.getUniqueId());
        cookers.put(c.key, c);
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (IA.isIa(model) && IA.available()) {
                b.setType(Material.BARRIER);
                Entity f = IA.spawn(IA.id(model), com.ch.play.Facing.at(b));
                if (f != null) f.getPersistentDataContainer().set(modelKey, PersistentDataType.STRING, c.key);
            }
        });
        save();
        plugin.msg(p, "&a조리대를 설치했어요. &7우클릭해서 요리를 해 보세요.");
    }

    private boolean canUse(Player p, Cooker c) {
        if (p.hasPermission("chplay.admin.bypass")) return true;
        Plot plot = plugin.plots().at(c.world, c.x, c.z);
        return plot != null && (plot.member(p.getUniqueId()) || plot.can(p.getUniqueId(), com.ch.play.land.Perm.STATION));
    }

    private boolean canBreak(Player p, Cooker c) {
        if (p.hasPermission("chplay.admin.bypass")) return true;
        Plot plot = plugin.plots().at(c.world, c.x, c.z);
        return plot != null && plot.can(p.getUniqueId(), com.ch.play.land.Perm.BUILD);
    }

    public void remove(Cooker c, boolean drop) {
        cookers.remove(c.key);
        Location l = c.center();
        if (l != null) {
            World w = l.getWorld();
            if (w.isChunkLoaded(c.x >> 4, c.z >> 4)) {
                for (Entity e : w.getNearbyEntities(l, 1, 1.5, 1)) {
                    if (c.key.equals(e.getPersistentDataContainer().get(modelKey, PersistentDataType.STRING))) {
                        if (IA.available()) IA.remove(e);
                        else e.remove();
                    }
                }
                Block b = w.getBlockAt(c.x, c.y, c.z);
                if (b.getType() == Material.BARRIER || b.getType() == block) b.setType(Material.AIR);
            }
            if (drop) {
                w.dropItemNaturally(l, item(1));
                Dish d = c.dish == null ? null : dishes.get(c.dish);
                if (d != null && c.doneAt <= System.currentTimeMillis()) w.dropItemNaturally(l, dishItem(d, d.amount));
            }
        }
        save();
    }

    private void dismantle(Player p, Cooker c) {
        if (!canBreak(p, c)) {
            p.sendActionBar(Text.c("&c조리대를 회수할 권한이 없어요."));
            return;
        }
        remove(c, true);
        plugin.msg(p, "&7조리대를 회수했어요." + (c.dish != null && c.doneAt > System.currentTimeMillis() ? " &8(요리 중이던 재료는 사라졌어요)" : ""));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Cooker c = at(e.getBlock());
        if (c == null) return;
        e.setCancelled(true);
        dismantle(e.getPlayer(), c);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getClickedBlock() == null) return;
        Cooker c = at(e.getClickedBlock());
        if (c == null) return;
        Player p = e.getPlayer();
        if (e.getAction() == org.bukkit.event.block.Action.LEFT_CLICK_BLOCK) {
            if (e.getClickedBlock().getType() != Material.BARRIER) return;
            e.setCancelled(true);
            if (p.isSneaking()) dismantle(p, c);
            else p.sendActionBar(Text.c("&7웅크리고 좌클릭하면 조리대를 회수해요."));
            return;
        }
        if (e.getAction() != org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK) return;
        if (p.isSneaking() && e.getItem() != null && e.getItem().getType().isBlock()) return;
        e.setCancelled(true);
        if (e.getHand() != EquipmentSlot.HAND) return;
        open(p, c);
    }

    /** ItemsAdder 가구 우클릭 · 부수기 */
    public boolean furniture(Player p, Entity ent, boolean breaking) {
        String k = ent.getPersistentDataContainer().get(modelKey, PersistentDataType.STRING);
        Cooker c = k == null ? null : cookers.get(k);
        if (c == null) return false;
        if (breaking) {
            if (p.isSneaking()) dismantle(p, c);
            else p.sendActionBar(Text.c("&7웅크리고 좌클릭하면 조리대를 회수해요."));
        } else open(p, c);
        return true;
    }

    private void open(Player p, Cooker c) {
        if (!canUse(p, c)) {
            p.sendActionBar(Text.c("&c조리대를 쓸 권한이 없어요."));
            return;
        }
        new Gui(p, c, 0).open();
    }

    @EventHandler(ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent e) {
        e.blockList().removeIf(b -> at(b) != null);
    }

    @EventHandler(ignoreCancelled = true)
    public void onExplode(BlockExplodeEvent e) {
        e.blockList().removeIf(b -> at(b) != null);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPiston(BlockPistonExtendEvent e) {
        if (e.getBlocks().stream().anyMatch(b -> at(b) != null)) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPiston(BlockPistonRetractEvent e) {
        if (e.getBlocks().stream().anyMatch(b -> at(b) != null)) e.setCancelled(true);
    }

    // ------------------------------------------------------------------ 먹기

    @EventHandler(ignoreCancelled = true)
    public void onEat(PlayerItemConsumeEvent e) {
        Dish d = dishOf(e.getItem());
        if (d == null) return;
        Player p = e.getPlayer();
        for (String[] ef : d.effects) {
            if (ef[0].toUpperCase(Locale.ROOT).startsWith("RPG_")) {
                rpgBuff(p, d, ef, e.getItem());
                continue;
            }
            PotionEffectType t = effect(ef[0]);
            if (t == null) continue;
            p.addPotionEffect(new PotionEffect(t, parse(ef[1], 30) * 20, parse(ef[2], 0), true, true, true));
        }
        if (!d.effects.isEmpty()) plugin.msg(p, "&e" + d.name + " &7을(를) 먹었어요! &a기운이 나요.");
    }

    /** RPG_능력치:초:% → CH-RPGcore 버프 (같은 능력치 버프가 있으면 안 겹쳐요) */
    private void rpgBuff(Player p, Dish d, String[] ef, ItemStack item) {
        if (!Bukkit.getPluginManager().isPluginEnabled("CH-RPGcore")) return;
        try {
            var stat = com.ch.rpgcore.stat.Stat.valueOf(ef[0].substring(4).toUpperCase(Locale.ROOT));
            boolean ok = com.ch.rpgcore.CHRPGCore.get().buffs().add(p, stat, parse(ef[2], 5), parse(ef[1], 600) * 1000L,
                    d.name, com.ch.play.pal.CaptureService.spec(item));
            if (!ok) plugin.msg(p, "&7이미 " + stat.korean() + " 버프가 있어서 " + stat.korean() + " 효과는 겹치지 않았어요.");
        } catch (Throwable ignored) {
        }
    }

    private static PotionEffectType effect(String name) {
        try {
            return Registry.EFFECT.get(NamespacedKey.minecraft(name.toLowerCase(Locale.ROOT)));
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String effectName(String n) {
        String up = n.toUpperCase(Locale.ROOT);
        if (up.startsWith("RPG_")) return switch (up.substring(4)) {
            case "ATTACK" -> "공격력 %";
            case "MAGIC" -> "마력 %";
            case "HEALTH" -> "체력 %";
            case "DEFENSE" -> "방어력 %";
            default -> up.substring(4) + " %";
        };
        return switch (n.toUpperCase(Locale.ROOT)) {
            case "SPEED" -> "신속";
            case "HASTE" -> "성급함";
            case "STRENGTH" -> "힘";
            case "REGENERATION" -> "재생";
            case "RESISTANCE" -> "저항";
            case "JUMP_BOOST" -> "점프 강화";
            case "NIGHT_VISION" -> "야간 투시";
            case "WATER_BREATHING" -> "수중 호흡";
            case "FIRE_RESISTANCE" -> "화염 저항";
            case "LUCK" -> "행운";
            case "SATURATION" -> "포화";
            case "ABSORPTION" -> "흡수";
            case "HEALTH_BOOST" -> "생명력 강화";
            case "DOLPHINS_GRACE" -> "돌고래의 우아함";
            case "SLOW_FALLING" -> "느린 낙하";
            default -> n;
        };
    }

    private static int parse(String s, int def) {
        try {
            return Integer.parseInt(s.trim());
        } catch (RuntimeException e) {
            return def;
        }
    }

    // ------------------------------------------------------------------ 1초마다

    public void tick() {
        long now = System.currentTimeMillis();
        for (Cooker c : cookers.values()) {
            if (c.dish == null) continue;
            Location l = c.center();
            if (l == null || !l.getWorld().isChunkLoaded(c.x >> 4, c.z >> 4)) continue;
            if (c.doneAt > now) {
                l.getWorld().spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, l.clone().add(0, 0.6, 0), 1, 0.15, 0.05, 0.15, 0.01);
            } else {
                l.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, l.clone().add(0, 0.7, 0), 2, 0.25, 0.15, 0.25, 0);
                if (!c.announced) {
                    c.announced = true;
                    l.getWorld().playSound(l, Sound.BLOCK_NOTE_BLOCK_BELL, 0.6f, 1.6f);
                    Player o = Bukkit.getPlayer(c.owner);
                    Dish d = dishes.get(c.dish);
                    if (o != null && d != null && o.getWorld().equals(l.getWorld()) && o.getLocation().distanceSquared(l) < 64 * 64)
                        o.sendActionBar(Text.c("&e" + d.name + " &a완성! &7조리대에서 꺼내세요."));
                }
            }
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.getOpenInventory().getTopInventory().getHolder() instanceof Gui g) g.render();
        }
    }

    // ------------------------------------------------------------------ 창

    private final class Gui implements InventoryHolder, StationMenu {
        private final Player viewer;
        private final Cooker c;
        private final int page;
        private final Inventory inv;
        private final Map<Integer, Runnable> actions = new HashMap<>();

        Gui(Player viewer, Cooker c, int page) {
            this.viewer = viewer;
            this.c = c;
            this.page = page;
            this.inv = Bukkit.createInventory(this, 54, Text.c("&8조리대"));
        }

        @Override
        public Inventory getInventory() { return inv; }

        void open() {
            render();
            viewer.openInventory(inv);
        }

        void render() {
            actions.clear();
            inv.clear();
            ItemStack line = Text.item(Material.BLACK_STAINED_GLASS_PANE, " ", List.of());
            for (int i = 0; i < 9; i++) inv.setItem(i, line);
            for (int i = 45; i < 54; i++) inv.setItem(i, line);
            long now = System.currentTimeMillis();
            Dish cur = c.dish == null ? null : dishes.get(c.dish);
            if (c.dish != null && cur == null) {
                c.dish = null;
                c.doneAt = 0;
            }
            if (cur == null) {
                inv.setItem(4, Text.item(Material.CAMPFIRE, "&7비어 있어요", List.of("&7아래에서 만들 요리를 고르세요.", "&7재료는 내 인벤토리에서 가져가요.")));
            } else if (c.doneAt > now) {
                long left = (c.doneAt - now + 999) / 1000;
                int pct = (int) Math.max(0, Math.min(100, 100 - left * 100 / Math.max(1, cur.seconds)));
                ItemStack it = dishItem(cur, cur.amount);
                ItemMeta m = it.getItemMeta();
                m.displayName(Text.c("&e" + cur.name + " &7요리 중..."));
                m.lore(Text.lines(List.of(com.ch.play.station.StationService.bar(pct) + " &f" + pct + "%", "&7남은 시간: &f" + Text.time(left))));
                it.setItemMeta(m);
                inv.setItem(4, it);
            } else {
                ItemStack it = dishItem(cur, cur.amount);
                ItemMeta m = it.getItemMeta();
                m.displayName(Text.c("&a&l완성! &e" + cur.name + " ×" + cur.amount));
                m.setEnchantmentGlintOverride(true);
                List<net.kyori.adventure.text.Component> lore = new ArrayList<>(Objects.requireNonNullElse(m.lore(), List.of()));
                lore.add(Text.c(""));
                lore.add(Text.c("&e클릭: 꺼내기"));
                m.lore(lore);
                it.setItemMeta(m);
                inv.setItem(4, it);
                actions.put(4, () -> collect(viewer, c));
            }

            List<Dish> list = new ArrayList<>(dishes.values());
            int per = 36;
            int pages = Math.max(1, (list.size() + per - 1) / per);
            int lv = plugin.tech().data(viewer).level;
            for (int i = 0; i < per; i++) {
                int idx = page * per + i;
                if (idx >= list.size()) break;
                Dish d = list.get(idx);
                boolean levelOk = lv >= d.level;
                boolean have = true;
                List<String> lore = new ArrayList<>();
                lore.add("&7필요 개척 레벨: " + (levelOk ? "&a" : "&c") + d.level);
                lore.add("&7시간: &f" + d.seconds + "초 &7· 개수: &f" + d.amount);
                lore.add("&7재료:");
                for (ItemStack need : d.ingredients) {
                    int n = count(viewer, need);
                    boolean ok = n >= need.getAmount();
                    if (!ok) have = false;
                    lore.add((ok ? "&a ✔ " : "&c ✘ ") + "&f" + itemName(need) + " &7" + n + "/" + need.getAmount());
                }
                ItemStack icon = dishItem(d, 1);
                ItemMeta m = icon.getItemMeta();
                List<net.kyori.adventure.text.Component> l = new ArrayList<>(Objects.requireNonNullElse(m.lore(), List.of()));
                l.add(Text.c(""));
                for (String s : lore) l.add(Text.c(s));
                l.add(Text.c(""));
                l.add(Text.c(!levelOk ? "&c개척 레벨이 부족해요" : c.dish != null ? "&7지금 요리 중이에요" : have ? "&e클릭: 요리하기" : "&c재료가 부족해요"));
                m.lore(l);
                if (!levelOk) m.displayName(Text.c("&8" + d.name));
                icon.setItemMeta(m);
                inv.setItem(9 + i, icon);
                actions.put(9 + i, () -> {
                    String err = start(viewer, c, d);
                    if (err != null) plugin.msg(viewer, err);
                });
            }
            if (page > 0) {
                inv.setItem(45, Text.item(Material.ARROW, "&e◀ 이전", List.of()));
                actions.put(45, () -> new Gui(viewer, c, page - 1).open());
            }
            if (page + 1 < pages) {
                inv.setItem(53, Text.item(Material.ARROW, "&e다음 ▶", List.of()));
                actions.put(53, () -> new Gui(viewer, c, page + 1).open());
            }
            inv.setItem(49, Text.item(Material.BOOK, "&7안내", List.of(
                    "&7요리를 고르면 내 인벤토리에서 재료를 가져가요.",
                    "&7시간이 지나면 위 칸에서 꺼내세요.",
                    "&f먹으면 &7버프, &f음식통에 넣으면 &7펠 작업 속도 업!",
                    "&8(이름 없는 재료는 같은 종류면 다 돼요)")));
        }

        @Override
        public void click(Player p, int slot, ClickType click) {
            Runnable r = actions.get(slot);
            if (r == null) return;
            r.run();
            if (p.getOpenInventory().getTopInventory().getHolder() == this) render();
        }
    }

    // ------------------------------------------------------------------ 불러오기 · 저장

    private boolean goldenV1;

    public void load() {
        dishes.clear();
        starAdded = false;
        goldenV1 = false;
        File f = new File(plugin.getDataFolder(), "cooking.yml");
        if (!f.exists()) {
            defaults();
            saveSettings();
        } else {
            YamlConfiguration y = YamlConfiguration.loadConfiguration(f);
            Material m = Material.matchMaterial(y.getString("cooker.block", "SMOKER"));
            block = m != null && m.isBlock() ? m : Material.SMOKER;
            model = y.getString("cooker.model", "");
            expPerCook = y.getLong("exp-per-cook", 5);
            starAdded = y.getBoolean("_star-v1", false);
            goldenV1 = y.getBoolean("_golden-v1", false);
            buffV1 = y.getBoolean("_buff-v1", false);
            ConfigurationSection root = y.getConfigurationSection("dishes");
            if (root != null) for (String id : root.getKeys(false)) {
                ConfigurationSection s = root.getConfigurationSection(id);
                if (s == null) continue;
                Dish d = new Dish(id);
                d.name = s.getString("name", id);
                Material b = Material.matchMaterial(s.getString("base", "BREAD"));
                d.base = b == null ? Material.BREAD : b;
                d.model = s.getString("model", "");
                d.desc = s.getString("desc", "");
                d.level = Math.max(1, s.getInt("level", 1));
                d.research = s.getString("research", "");
                d.seconds = Math.max(1, s.getInt("seconds", 30));
                d.amount = Math.max(1, s.getInt("amount", 1));
                d.hunger = s.getDouble("hunger", 40);
                d.palWork = s.getDouble("pal-work", 10);
                d.palMinutes = s.getDouble("pal-minutes", 5);
                for (String ing : s.getStringList("ingredients")) {
                    String[] kv = ing.split(":");
                    Material im = Material.matchMaterial(kv[0].trim());
                    if (im != null) d.ingredients.add(new ItemStack(im, kv.length > 1 ? parse(kv[1], 1) : 1));
                }
                ConfigurationSection ci = s.getConfigurationSection("custom-ingredients");
                if (ci != null) for (String k : ci.getKeys(false)) {
                    ItemStack it = ci.getItemStack(k);
                    if (it != null && !it.getType().isAir()) d.ingredients.add(it);
                }
                for (String ef : s.getStringList("effects")) {
                    String[] kv = ef.split(":");
                    d.effects.add(new String[]{kv[0].trim(), kv.length > 1 ? kv[1].trim() : "30", kv.length > 2 ? kv[2].trim() : "0"});
                }
                dishes.put(id, d);
            }
        }
        if (!goldenV1) {
            // 밀 · 빵 재료 → 황금 밀
            for (Dish d : dishes.values()) d.ingredients.replaceAll(it -> {
                boolean plain = !it.hasItemMeta() || it.isSimilar(new ItemStack(it.getType()));
                if (plain && (it.getType() == Material.WHEAT || it.getType() == Material.BREAD))
                    return com.ch.play.station.Materials.goldenWheat(it.getAmount());
                return it;
            });
            goldenV1 = true;
            saveSettings();
        }
        if (!buffV1) {
            addBuffDishes();
            buffV1 = true;
            saveSettings();
        }
        if (!starAdded && plugin.meteor() != null) {
            starAdded = true;
            if (!dishes.containsKey("star_jelly")) {
                Dish d = def("star_jelly", "반짝반짝 별빛 젤리", Material.HONEY_BOTTLE, 3, 60, 2, 60, 70, 20,
                        "별조각을 녹여 만든 신비한 젤리", "SUGAR:4,SWEET_BERRIES:4", "LUCK:600:0,NIGHT_VISION:600:0,SPEED:300:0");
                d.ingredients.add(0, plugin.meteor().star(2));
            }
            saveSettings();
        }
        cookers.clear();
        YamlConfiguration cy = YamlConfiguration.loadConfiguration(new File(plugin.getDataFolder(), "cookers.yml"));
        ConfigurationSection cs = cy.getConfigurationSection("cookers");
        if (cs != null) for (String k : cs.getKeys(false)) {
            ConfigurationSection s = cs.getConfigurationSection(k);
            if (s == null) continue;
            try {
                Cooker c = new Cooker(s.getString("world", "world"), s.getInt("x"), s.getInt("y"), s.getInt("z"), UUID.fromString(s.getString("owner", "")));
                c.dish = s.getString("dish", null);
                c.doneAt = s.getLong("done", 0);
                c.announced = c.dish != null && c.doneAt <= System.currentTimeMillis();
                cookers.put(c.key, c);
            } catch (IllegalArgumentException ignored) {
            }
        }
    }

    public void save() {
        YamlConfiguration y = new YamlConfiguration();
        int n = 0;
        for (Cooker c : cookers.values()) {
            String b = "cookers." + (n++) + ".";
            y.set(b + "world", c.world);
            y.set(b + "x", c.x);
            y.set(b + "y", c.y);
            y.set(b + "z", c.z);
            y.set(b + "owner", c.owner.toString());
            if (c.dish != null) {
                y.set(b + "dish", c.dish);
                y.set(b + "done", c.doneAt);
            }
        }
        try {
            plugin.getDataFolder().mkdirs();
            y.save(new File(plugin.getDataFolder(), "cookers.yml"));
        } catch (IOException e) {
            plugin.getLogger().warning("cookers.yml 저장 실패: " + e.getMessage());
        }
    }

    public void saveSettings() {
        YamlConfiguration y = new YamlConfiguration();
        y.options().setHeader(List.of(
                "조리대 · 요리 설정. 바꾼 뒤 /요리관리 리로드",
                "cooker.model: ItemsAdder 가구 (ia:네임스페이스:아이디), 비우면 블록",
                "요리: base 모양 아이템(먹을 수 있는 것) · model 아이템 모델(선택, ia:... 가능) · level 필요 개척 레벨",
                "ingredients: 재료:개수 · hunger 펠 배고픔 · pal-work 펠 작업 속도% · pal-minutes 분",
                "effects: 효과:초:세기(0=1단계)  예) SPEED:180:0"));
        y.set("cooker.block", block.name());
        y.set("cooker.model", model);
        y.set("exp-per-cook", expPerCook);
        if (starAdded) y.set("_star-v1", true);
        if (goldenV1) y.set("_golden-v1", true);
        if (buffV1) y.set("_buff-v1", true);
        for (Dish d : dishes.values()) {
            String b = "dishes." + d.id + ".";
            y.set(b + "name", d.name);
            y.set(b + "base", d.base.name());
            y.set(b + "model", d.model);
            y.set(b + "desc", d.desc);
            y.set(b + "level", d.level);
            if (d.research != null && !d.research.isBlank()) y.set(b + "research", d.research);
            y.set(b + "seconds", d.seconds);
            y.set(b + "amount", d.amount);
            List<String> ing = new ArrayList<>();
            int ci = 0;
            for (ItemStack it : d.ingredients) {
                boolean plain = !it.hasItemMeta() || it.isSimilar(new ItemStack(it.getType()));
                if (plain) ing.add(it.getType().name() + ":" + it.getAmount());
                else y.set(b + "custom-ingredients." + (ci++), it);
            }
            y.set(b + "ingredients", ing);
            y.set(b + "hunger", d.hunger);
            y.set(b + "pal-work", d.palWork);
            y.set(b + "pal-minutes", d.palMinutes);
            List<String> ef = new ArrayList<>();
            for (String[] e : d.effects) ef.add(e[0] + ":" + e[1] + ":" + e[2]);
            y.set(b + "effects", ef);
        }
        try {
            plugin.getDataFolder().mkdirs();
            y.save(new File(plugin.getDataFolder(), "cooking.yml"));
        } catch (IOException e) {
            plugin.getLogger().warning("cooking.yml 저장 실패: " + e.getMessage());
        }
    }

    private Dish def(String id, String name, Material base, int level, int seconds, int amount, double hunger, double palWork, double palMin,
                     String desc, String ingredients, String effects) {
        Dish d = new Dish(id);
        d.name = name;
        d.base = base;
        d.level = level;
        d.seconds = seconds;
        d.amount = amount;
        d.hunger = hunger;
        d.palWork = palWork;
        d.palMinutes = palMin;
        d.desc = desc;
        for (String ing : ingredients.split(",")) {
            String[] kv = ing.split(":");
            Material m = Material.matchMaterial(kv[0].trim());
            if (m != null) d.ingredients.add(new ItemStack(m, parse(kv[1], 1)));
        }
        if (!effects.isEmpty()) for (String ef : effects.split(",")) {
            String[] kv = ef.split(":");
            d.effects.add(new String[]{kv[0].trim(), kv[1].trim(), kv[2].trim()});
        }
        dishes.put(id, d);
        return d;
    }

    private boolean buffV1;

    /** 2.63.0 버프 요리 (연구 buff_food:1~3). RPG_능력치:초:% */
    private void addBuffDishes() {
        var M = (java.util.function.Function<Integer, ItemStack>) com.ch.play.station.Materials::palCrystal;
        Object[][] l = {
                {"power_skewer", "힘이 솟는 꼬치구이", Material.COOKED_BEEF, 8, 40, 2, "buff_food:1", "BEEF:2,STICK:1", "RPG_ATTACK:600:5,RPG_MAGIC:600:5", "한 입 먹으면 힘이 불끈", 0, 0},
                {"hearty_soup", "든든한 고기 수프", Material.RABBIT_STEW, 8, 40, 1, "buff_food:1", "COOKED_CHICKEN:1,CARROT:2,BOWL:1", "RPG_HEALTH:600:5", "몸이 따뜻해지는 수프", 0, 0},
                {"warrior_steak", "전사의 스테이크", Material.COOKED_BEEF, 20, 60, 2, "buff_food:2", "BEEF:3", "RPG_ATTACK:600:10,RPG_MAGIC:600:10", "전사들이 즐겨 먹는 두툼한 고기", 2, 1},
                {"golden_stew", "황금 보양탕", Material.RABBIT_STEW, 20, 60, 1, "buff_food:2", "COOKED_MUTTON:2,BOWL:1", "RPG_HEALTH:600:10", "황금 밀로 끓인 보양식", 2, 1},
                {"abyss_feast", "심연의 만찬", Material.GOLDEN_CARROT, 35, 90, 2, "buff_food:3", "GOLDEN_CARROT:2,COOKED_BEEF:2", "RPG_ATTACK:900:15,RPG_MAGIC:900:15", "심연의 기운이 깃든 만찬", 0, -1},
                {"dragon_broth", "용의 기력 수프", Material.RABBIT_STEW, 35, 90, 1, "buff_food:3", "COOKED_SALMON:2,BOWL:1", "RPG_HEALTH:900:15", "한 그릇이면 용처럼 튼튼", 3, -1}};
        for (Object[] o : l) {
            String id = (String) o[0];
            if (dishes.containsKey(id)) continue;
            Dish d = def(id, (String) o[1], (Material) o[2], (Integer) o[3], (Integer) o[4], (Integer) o[5], 30, 0, 0,
                    (String) o[9], (String) o[7], (String) o[8]);
            d.research = (String) o[6];
            int wheat = (Integer) o[10], extra = (Integer) o[11];
            if (wheat > 0) d.ingredients.add(com.ch.play.station.Materials.goldenWheat(wheat));
            if (extra > 0) d.ingredients.add(M.apply(extra));
            if (extra < 0) d.ingredients.add(com.ch.play.station.Materials.abyssEssence(-extra));
        }
    }

    private void defaults() {
        def("potato_soup", "따끈한 감자 수프", Material.MUSHROOM_STEW, 1, 20, 1, 35, 10, 5,
                "후후 불어 먹는 포근한 맛", "BAKED_POTATO:3,BOWL:1", "REGENERATION:20:0");
        def("grilled_salmon", "노릇노릇 연어구이", Material.COOKED_SALMON, 1, 20, 2, 30, 15, 5,
                "겉은 바삭, 속은 촉촉", "SALMON:2,BREAD:1", "WATER_BREATHING:180:0");
        def("mushroom_stew", "숲속 버섯 스튜", Material.RABBIT_STEW, 2, 30, 1, 40, 20, 8,
                "숲 냄새가 솔솔", "BROWN_MUSHROOM:2,RED_MUSHROOM:2,BOWL:1", "HASTE:120:0");
        def("berry_pie", "새콤달콤 베리 파이", Material.PUMPKIN_PIE, 2, 40, 2, 35, 20, 10,
                "한 입 먹으면 발걸음이 가벼워져요", "SWEET_BERRIES:8,WHEAT:3,SUGAR:2,EGG:1", "SPEED:180:0");
        def("honey_pancake", "꿀 팬케이크", Material.BREAD, 3, 45, 2, 40, 30, 10,
                "꿀이 주르륵", "HONEY_BOTTLE:1,WHEAT:3,EGG:2", "HASTE:180:0");
        def("steak_bowl", "든든 스테이크 덮밥", Material.COOKED_BEEF, 3, 45, 1, 50, 30, 15,
                "힘이 불끈불끈", "COOKED_BEEF:2,BAKED_POTATO:2,CARROT:2", "STRENGTH:120:0");
        def("golden_salad", "황금 당근 샐러드", Material.GOLDEN_CARROT, 4, 60, 1, 50, 40, 15,
                "반짝반짝 눈이 맑아져요", "GOLDEN_CARROT:1,CARROT:3,BEETROOT:3", "NIGHT_VISION:300:0");
        def("sea_set", "바다 한 상 정식", Material.COOKED_COD, 5, 60, 1, 60, 45, 20,
                "바다의 행운이 함께해요", "COOKED_COD:2,COOKED_SALMON:2,DRIED_KELP:4,BREAD:1", "LUCK:300:0,WATER_BREATHING:300:0");
        def("pal_lunchbox", "펠 특식 도시락", Material.COOKED_CHICKEN, 5, 60, 2, 100, 60, 30,
                "펠들이 제일 좋아하는 도시락", "COOKED_CHICKEN:2,BAKED_POTATO:2,CARROT:2,APPLE:2", "REGENERATION:10:0");
        def("royal_feast", "왕실 만찬", Material.COOKED_MUTTON, 7, 120, 1, 100, 100, 30,
                "마을 최고의 요리", "COOKED_MUTTON:2,COOKED_BEEF:2,GOLDEN_CARROT:2,HONEY_BOTTLE:1,CAKE:1", "STRENGTH:300:0,SPEED:300:0,REGENERATION:30:0");
    }
}
