package com.ch.play.enchant;

import com.ch.play.CHPlay;
import com.ch.play.Ko;
import com.ch.play.Text;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 소켓 인챈트
 *  - 인챈트 테이블 우클릭 → 손에 든 장비로 "소켓 개방" · "인챈트 부여"
 *  - 소켓 개방: 2~5줄 랜덤 (이미 연 줄 수보다 줄지 않아요, 붙은 인챈트는 그대로)
 *  - 인챈트 부여: 빈 소켓 하나에 그 장비에 붙을 수 있는 바닐라 인챈트 랜덤
 *  설정: config.yml enchant.*
 */
public final class EnchantService implements Listener {

    private final CHPlay plugin;
    private final NamespacedKey tableKey, socketsKey, slotsKey, modelKey, locksKey;
    /** ItemsAdder 모양으로 놓인 인챈트 테이블 (월드:x:y:z) */
    private final Set<String> tables = new LinkedHashSet<>();
    /** 그냥 블록(인챈트 테이블)으로 놓인 우리 인챈트 테이블 */
    private final Set<String> plain = new LinkedHashSet<>();
    /** 마지막 결과 (모드 화면 연출용) */
    private String lastResult = "", lastKind = "";
    private static final String FILLED = "◆ ", EMPTY = "◇ ", HEAD = "── 소켓 ", DESC = "  └ ";

    public EnchantService(CHPlay plugin) {
        this.plugin = plugin;
        this.tableKey = new NamespacedKey(plugin, "enchant_table");
        this.socketsKey = new NamespacedKey(plugin, "sockets");
        this.slotsKey = new NamespacedKey(plugin, "socket_enchants");
        this.modelKey = new NamespacedKey(plugin, "enchant_table_model");
        this.locksKey = new NamespacedKey(plugin, "socket_locks");
        load();
        if (cfg().getBoolean("remove-vanilla-recipe", true)) {
            try {
                Bukkit.removeRecipe(NamespacedKey.minecraft("enchanting_table"));
            } catch (Throwable ignored) {
            }
        }
    }

    private ConfigurationSection cfg() {
        ConfigurationSection c = plugin.getConfig().getConfigurationSection("enchant");
        return c != null ? c : new YamlConfiguration();
    }

    // ------------------------------------------------------------------ 아이템

    public ItemStack item(int n) {
        ItemStack it = Text.item(Material.ENCHANTING_TABLE, "&d인챈트 테이블", List.of(
                "&7설치하고 장비를 손에 든 채 우클릭하세요.",
                "&7소켓을 열고, 소켓에 인챈트를 부여해요."));
        ItemMeta m = it.getItemMeta();
        m.getPersistentDataContainer().set(tableKey, PersistentDataType.BYTE, (byte) 1);
        it.setItemMeta(m);
        it.setAmount(Math.max(1, n));
        return it;
    }

    // ------------------------------------------------------------------ 소켓 데이터

    public int sockets(ItemStack it) {
        if (it == null || !it.hasItemMeta()) return 0;
        Integer n = it.getItemMeta().getPersistentDataContainer().get(socketsKey, PersistentDataType.INTEGER);
        return n == null ? 0 : n;
    }

    /** 소켓마다 붙은 인챈트 ("" = 빈 소켓) */
    private List<String> slots(ItemStack it) {
        List<String> out = new ArrayList<>();
        if (it != null && it.hasItemMeta()) {
            String s = it.getItemMeta().getPersistentDataContainer().get(slotsKey, PersistentDataType.STRING);
            if (s != null && !s.isEmpty()) out.addAll(Arrays.asList(s.split(",", -1)));
        }
        // 없어진 커스텀 인챈트는 빈 소켓으로
        for (int i = 0; i < out.size(); i++) {
            String x = out.get(i);
            if (x.startsWith("ch:") && !CustomEnchants.ALL.containsKey(x.split(":").length > 1 ? x.split(":")[1] : "")) out.set(i, "");
        }
        int n = sockets(it);
        while (out.size() < n) out.add("");
        while (out.size() > n) out.remove(out.size() - 1);
        return out;
    }

    /** 소켓 한 칸 (kind: e 빈칸 · v 바닐라 · c 커스텀) */
    record Entry(char kind, String name, String color, String rarity, String desc, Enchantment vanilla, CustomEnchants.Def custom, int level) {}

    static Entry entry(String s) {
        if (s == null || s.isEmpty()) return new Entry('e', "빈 소켓", "&8", "", "", null, null, 0);
        String[] a = s.split(":");
        if (s.startsWith("ch:")) {
            CustomEnchants.Def d = CustomEnchants.ALL.get(a.length > 1 ? a[1] : "");
            int lv = a.length > 2 ? parse(a[2]) : 1;
            if (d == null) return new Entry('c', "알 수 없는 인챈트", "&8", "", "", null, null, lv);
            return new Entry('c', d.name() + (d.max() > 1 ? " " + Ko.roman(lv) : ""), d.rarity().color, d.rarity().name, d.desc(), null, d, lv);
        }
        // "minecraft:efficiency:2" (예전: "efficiency:2")
        String key = a.length >= 3 ? a[0] + ":" + a[1] : a[0];
        int lv = parse(a[a.length - 1]);
        Enchantment e = ench(key.contains(":") ? key : "minecraft:" + key);
        String plain = e == null ? key : e.getKey().getKey();
        String nm = (e == null ? plain : Ko.ench(e)) + (e != null && e.getMaxLevel() > 1 ? " " + Ko.roman(lv) : "");
        return new Entry('v', nm, "&f", "바닐라", VanillaDesc.of(plain), e, null, lv);
    }

    /** 잠근 소켓 번호들 */
    Set<Integer> locks(ItemStack it) {
        Set<Integer> out = new TreeSet<>();
        if (it == null || !it.hasItemMeta()) return out;
        String s = it.getItemMeta().getPersistentDataContainer().get(locksKey, PersistentDataType.STRING);
        if (s != null && !s.isEmpty()) for (String x : s.split(",")) {
            try { out.add(Integer.parseInt(x.trim())); } catch (NumberFormatException ignored) {}
        }
        return out;
    }

    private void setLocks(ItemStack it, Set<Integer> locks) {
        ItemMeta m = it.getItemMeta();
        StringJoiner j = new StringJoiner(",");
        for (int i : locks) j.add(String.valueOf(i));
        m.getPersistentDataContainer().set(locksKey, PersistentDataType.STRING, j.toString());
        it.setItemMeta(m);
    }

    private void write(ItemStack it, int sockets, List<String> slots) {
        Set<Integer> locks = locks(it);
        locks.removeIf(i -> i >= slots.size() || slots.get(i).isEmpty());
        ItemMeta m = it.getItemMeta();
        PersistentDataContainer pdc = m.getPersistentDataContainer();
        pdc.set(socketsKey, PersistentDataType.INTEGER, sockets);
        pdc.set(slotsKey, PersistentDataType.STRING, String.join(",", slots));
        StringJoiner lj = new StringJoiner(",");
        for (int i : locks) lj.add(String.valueOf(i));
        pdc.set(locksKey, PersistentDataType.STRING, lj.toString());
        m.addItemFlags(ItemFlag.HIDE_ENCHANTS);
        // 로어: 예전 소켓 줄은 지우고 새로
        List<net.kyori.adventure.text.Component> lore = m.lore() == null ? new ArrayList<>() : new ArrayList<>(m.lore());
        lore.removeIf(c -> {
            String p = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(c);
            return p.startsWith(FILLED) || p.startsWith(EMPTY) || p.startsWith(HEAD) || p.startsWith(DESC);
        });
        lore.add(Text.c("&8" + HEAD + sockets + "줄 ──"));
        for (int i = 0; i < slots.size(); i++) {
            Entry en = entry(slots.get(i));
            if (en.kind() == 'e') {
                lore.add(Text.c("&8" + EMPTY + "빈 소켓"));
                continue;
            }
            String lock = locks.contains(i) ? " &e[잠금]" : "";
            String tag = en.kind() == 'c' ? " &8(" + en.rarity() + ")" : " &8(바닐라)";
            lore.add(Text.c(en.color() + FILLED + en.name() + tag + lock));
            if (!en.desc().isEmpty()) lore.add(Text.c("&8" + DESC + en.desc()));
        }
        m.lore(lore);
        it.setItemMeta(m);
    }

    private static int parse(String s) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return 1;
        }
    }

    private static Enchantment ench(String key) {
        NamespacedKey k = NamespacedKey.fromString(key);
        return k == null ? null : Registry.ENCHANTMENT.get(k);
    }

    /** 이 아이템에 붙을 수 있는 인챈트가 하나라도 있는지 */
    public boolean enchantable(ItemStack it) {
        if (it == null || it.getType().isAir() || it.getAmount() != 1) return false;
        if (it.getType() == Material.BOOK || it.getType() == Material.ENCHANTED_BOOK) return false;
        if (plugin.knuckles() != null && plugin.knuckles().of(it) != null) return false; // 너클은 인챈트 안 돼요
        if (CustomEnchants.slotOf(it.getType()) != null) return true;
        for (Enchantment e : Registry.ENCHANTMENT) if (e.canEnchantItem(it)) return true;
        return false;
    }

    // ------------------------------------------------------------------ 비용

    private record Cost(int levels, double money, List<ItemStack> items) {}

    private Cost cost(String what, int defLv, double defMoney, Object... defItems) {
        ConfigurationSection c = cfg().getConfigurationSection(what);
        int lv = c == null ? defLv : c.getInt("levels", defLv);
        double money = c == null ? defMoney : c.getDouble("money", defMoney);
        List<ItemStack> items = new ArrayList<>();
        ConfigurationSection is = c == null ? null : c.getConfigurationSection("items");
        if (is != null) {
            for (String k : is.getKeys(false)) {
                Material m = Material.matchMaterial(k);
                if (m != null) items.add(new ItemStack(m, Math.max(1, is.getInt(k))));
            }
        } else {
            for (int i = 0; i + 1 < defItems.length; i += 2) items.add(new ItemStack((Material) defItems[i], (Integer) defItems[i + 1]));
        }
        return new Cost(lv, money, items);
    }

    private Cost openCost() { return cost("open", 10, 1000, Material.LAPIS_LAZULI, 16, Material.AMETHYST_SHARD, 4); }

    private Cost applyCost() { return cost("apply", 5, 500, Material.LAPIS_LAZULI, 8); }

    /** 재부여 비용: 잠금 하나마다 레벨 +lock-levels, 돈 · 재료 x lock-multiplier */
    private Cost rerollCost(int locks) {
        Cost b = cost("reroll", 8, 800, Material.LAPIS_LAZULI, 12);
        int addLv = cfg().getInt("reroll.lock-levels", 6);
        double mul = Math.pow(Math.max(1, cfg().getDouble("reroll.lock-multiplier", 2.0)), locks);
        List<ItemStack> items = new ArrayList<>();
        for (ItemStack i : b.items) {
            ItemStack c = i.clone();
            c.setAmount((int) Math.min(64 * 36, Math.ceil(i.getAmount() * mul)));
            items.add(c);
        }
        return new Cost(b.levels + addLv * locks, Math.round(b.money * mul), items);
    }

    private List<String> costLore(Player p, Cost c) {
        List<String> l = new ArrayList<>();
        l.add("&7비용:");
        if (c.levels > 0) l.add((p.getLevel() >= c.levels ? "&a ✔ " : "&c ✘ ") + "&f경험치 " + c.levels + "레벨");
        if (c.money > 0 && plugin.economy().ok())
            l.add((plugin.economy().balance(p) >= c.money ? "&a ✔ " : "&c ✘ ") + "&f" + Text.money(c.money) + "원");
        for (ItemStack it : c.items) {
            int have = count(p, it.getType());
            l.add((have >= it.getAmount() ? "&a ✔ " : "&c ✘ ") + "&f" + Ko.name(it.getType()) + " &7" + have + "/" + it.getAmount());
        }
        return l;
    }

    private static int count(Player p, Material m) {
        int n = 0;
        for (ItemStack it : p.getInventory().getStorageContents())
            if (it != null && it.getType() == m && !it.hasItemMeta()) n += it.getAmount();
        return n;
    }

    /** 비용이 되면 내고 true, 아니면 이유를 알려주고 false */
    private boolean pay(Player p, Cost c) {
        if (p.getGameMode() == org.bukkit.GameMode.CREATIVE) return true;
        if (p.getLevel() < c.levels) {
            plugin.msg(p, "&c경험치 레벨이 모자라요. &7(" + c.levels + "레벨 필요)");
            return false;
        }
        boolean useMoney = c.money > 0 && plugin.economy().ok();
        if (useMoney && plugin.economy().balance(p) < c.money) {
            plugin.msg(p, "&c돈이 모자라요. &7(" + Text.money(c.money) + "원 필요)");
            return false;
        }
        for (ItemStack it : c.items) {
            if (count(p, it.getType()) < it.getAmount()) {
                plugin.msg(p, "&c재료가 모자라요: &f" + Ko.name(it.getType()) + " " + it.getAmount() + "개");
                return false;
            }
        }
        if (useMoney && !plugin.economy().withdraw(p, c.money)) {
            plugin.msg(p, "&c돈을 낼 수 없어요.");
            return false;
        }
        p.setLevel(p.getLevel() - c.levels);
        for (ItemStack need : c.items) {
            int left = need.getAmount();
            ItemStack[] inv = p.getInventory().getStorageContents();
            for (int i = 0; i < inv.length && left > 0; i++) {
                ItemStack it = inv[i];
                if (it == null || it.getType() != need.getType() || it.hasItemMeta()) continue;
                int t = Math.min(left, it.getAmount());
                it.setAmount(it.getAmount() - t);
                left -= t;
                p.getInventory().setItem(i, it.getAmount() <= 0 ? null : it);
            }
        }
        return true;
    }

    // ------------------------------------------------------------------ 동작

    private int rollSockets() {
        ConfigurationSection w = cfg().getConfigurationSection("socket-weights");
        int[] lines = {2, 3, 4, 5};
        double[] wt = new double[4];
        double sum = 0;
        for (int i = 0; i < 4; i++) {
            double def = switch (lines[i]) { case 2 -> 50; case 3 -> 30; case 4 -> 15; default -> 5; };
            wt[i] = Math.max(0, w == null ? def : w.getDouble(String.valueOf(lines[i]), def));
            sum += wt[i];
        }
        double r = ThreadLocalRandom.current().nextDouble() * Math.max(sum, 0.0001);
        for (int i = 0; i < 4; i++) {
            r -= wt[i];
            if (r < 0) return lines[i];
        }
        return 2;
    }

    private final Map<UUID, String[]> results = new HashMap<>();

    /** 결과 알림: 모드 화면이면 화면에, 아니면 채팅에 */
    private void say(Player p, String text) {
        if (com.ch.play.Net.modded(p)) results.put(p.getUniqueId(), new String[]{text, text.startsWith("&d") ? "ok" : "fail"});
        else plugin.msg(p, text);
    }

    private void open(Player p) {
        ItemStack it = p.getInventory().getItemInMainHand();
        if (!enchantable(it)) {
            say(p, "&c인챈트할 수 있는 장비를 하나만 손에 들어 주세요.");
            return;
        }
        int now = sockets(it);
        if (now >= 5) {
            say(p, "&7이미 소켓이 최대(5줄)예요.");
            return;
        }
        if (!pay(p, openCost())) return;
        int roll = rollSockets();
        int got = Math.max(now, roll);
        List<String> s = slots(it);
        while (s.size() < got) s.add("");
        write(it, got, s);
        p.getInventory().setItemInMainHand(it);
        if (roll > now) {
            p.playSound(p.getLocation(), Sound.BLOCK_ENCHANTMENT_TABLE_USE, 0.2f, 1.2f);
            say(p, "&d소켓이 &f" + got + "줄&d로 열렸어요!" + (now > 0 ? " &7(전에는 " + now + "줄)" : ""));
        } else {
            p.playSound(p.getLocation(), Sound.BLOCK_ANVIL_LAND, 0.2f, 1.4f);
            say(p, "&7" + roll + "줄이 나왔지만 지금(" + now + "줄)보다 적어서 그대로예요.");
        }
    }

    /** 이 장비에 새로 붙을 인챈트 하나를 뽑아서 아이템에 적용하고 소켓 값을 돌려줘요 (없으면 null) */
    private String rollOne(ItemStack it, List<String> s) {
        boolean curses = cfg().getBoolean("allow-curses", false);
        List<String> blocked = cfg().getStringList("blocked");
        List<Enchantment> pool = new ArrayList<>();
        for (Enchantment e : Registry.ENCHANTMENT) {
            if (!e.canEnchantItem(it)) continue;
            if (!curses && e.isCursed()) continue;
            if (blocked.contains(e.getKey().getKey()) || blocked.contains(e.getKey().toString())) continue;
            if (it.containsEnchantment(e)) continue;
            boolean conflict = false;
            for (Enchantment h : it.getEnchantments().keySet()) if (h.conflictsWith(e)) { conflict = true; break; }
            if (!conflict) pool.add(e);
        }
        List<CustomEnchants.Def> cpool = new ArrayList<>();
        CustomEnchants.Slot slot = CustomEnchants.slotOf(it.getType());
        List<String> off = cfg().getStringList("custom-disabled");
        Set<String> have = new HashSet<>();
        for (String x : s) if (x.startsWith("ch:")) have.add(x.split(":")[1]);
        if (slot != null) for (CustomEnchants.Def d : CustomEnchants.ALL.values())
            if (d.slots().contains(slot) && !off.contains(d.id()) && !have.contains(d.id())) cpool.add(d);
        if (pool.isEmpty() && cpool.isEmpty()) return null;
        ThreadLocalRandom r = ThreadLocalRandom.current();
        boolean custom = !cpool.isEmpty() && (pool.isEmpty() || r.nextDouble() * 100 < cfg().getDouble("custom-chance", 50));
        if (custom) {
            double sum = 0;
            for (CustomEnchants.Def d : cpool) sum += d.rarity().weight;
            double pick = r.nextDouble() * sum;
            CustomEnchants.Def d = cpool.get(cpool.size() - 1);
            for (CustomEnchants.Def x : cpool) {
                pick -= x.rarity().weight;
                if (pick < 0) { d = x; break; }
            }
            int lv = lowLevel(r, d.max());
            if (d.id().equals("unbreakable")) {
                ItemMeta um = it.getItemMeta();
                um.setUnbreakable(true);
                um.addItemFlags(ItemFlag.HIDE_UNBREAKABLE);
                it.setItemMeta(um);
            }
            return "ch:" + d.id() + ":" + lv;
        }
        Enchantment e = pool.get(r.nextInt(pool.size()));
        int lv = lowLevel(r, e.getMaxLevel());
        it.addUnsafeEnchantment(e, lv);
        return e.getKey() + ":" + lv;
    }

    /** 소켓에서 빼요 (바닐라 인챈트 · 파괴 불가 되돌리기) */
    private void strip(ItemStack it, String x) {
        Entry en = entry(x);
        if (en.vanilla() != null) it.removeEnchantment(en.vanilla());
        if (en.custom() != null && en.custom().id().equals("unbreakable")) {
            ItemMeta m = it.getItemMeta();
            m.setUnbreakable(false);
            it.setItemMeta(m);
        }
    }

    private void announce(Player p, int idx, String x) {
        Entry en = entry(x);
        boolean rare = en.custom() != null && en.custom().rarity().ordinal() >= CustomEnchants.Rarity.LEGENDARY.ordinal();
        p.playSound(p.getLocation(), Sound.BLOCK_ENCHANTMENT_TABLE_USE, 0.2f, 1f);
        if (rare) p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.2f, 1.2f);
        p.getWorld().spawnParticle(org.bukkit.Particle.ENCHANT, p.getLocation().add(0, 1.2, 0), 40, 0.4, 0.5, 0.4, 0.8);
    }

    private void apply(Player p) {
        ItemStack it = p.getInventory().getItemInMainHand();
        if (!enchantable(it)) {
            say(p, "&c인챈트할 수 있는 장비를 하나만 손에 들어 주세요.");
            return;
        }
        if (sockets(it) <= 0) {
            say(p, "&c먼저 소켓을 개방하세요.");
            return;
        }
        List<String> s = slots(it);
        int empty = s.indexOf("");
        if (empty < 0) {
            say(p, "&7빈 소켓이 없어요. 재부여로 바꿔 보세요.");
            return;
        }
        ItemStack test = it.clone();
        if (rollOne(test, new ArrayList<>(s)) == null) {
            say(p, "&7이 장비에 더 붙을 수 있는 인챈트가 없어요.");
            return;
        }
        if (!pay(p, applyCost())) return;
        String x = rollOne(it, s);
        s.set(empty, x);
        write(it, sockets(it), s);
        p.getInventory().setItemInMainHand(it);
        announce(p, empty, x);
        if (plugin.achievements() != null) plugin.achievements().add(p, "enchant", 1);
        Entry en = entry(x);
        say(p, "&d" + (empty + 1) + "번 소켓에 " + en.color() + en.name() + (en.kind() == 'c' ? " &8(" + en.rarity() + ")" : "")
                + "&d 이(가) 붙었어요! &7" + en.desc());
    }

    /** 잠그지 않은 인챈트를 모두 다시 뽑아요 */
    private void reroll(Player p) {
        ItemStack it = p.getInventory().getItemInMainHand();
        if (!enchantable(it) || sockets(it) <= 0) {
            say(p, "&c소켓이 열린 장비를 손에 들어 주세요.");
            return;
        }
        List<String> s = slots(it);
        Set<Integer> locks = locks(it);
        List<Integer> targets = new ArrayList<>();
        for (int i = 0; i < s.size(); i++) if (!s.get(i).isEmpty() && !locks.contains(i)) targets.add(i);
        if (targets.isEmpty()) {
            say(p, "&7다시 뽑을 인챈트가 없어요. (잠그지 않은 인챈트가 있어야 해요)");
            return;
        }
        if (!pay(p, rerollCost(locks.size()))) return;
        for (int i : targets) {
            strip(it, s.get(i));
            s.set(i, "");
        }
        StringJoiner got = new StringJoiner(", ");
        String best = null;
        for (int i : targets) {
            String x = rollOne(it, s);
            if (x == null) break;
            s.set(i, x);
            Entry en = entry(x);
            got.add(en.color() + en.name() + "&d");
            if (best == null || (en.custom() != null && (entry(best).custom() == null || en.custom().rarity().ordinal() > entry(best).custom().rarity().ordinal()))) best = x;
        }
        write(it, sockets(it), s);
        p.getInventory().setItemInMainHand(it);
        if (best != null) announce(p, 0, best);
        say(p, "&d다시 뽑았어요: " + got);
    }

    private void toggleLock(Player p, int idx) {
        ItemStack it = p.getInventory().getItemInMainHand();
        if (!enchantable(it)) return;
        List<String> s = slots(it);
        if (idx < 0 || idx >= s.size() || s.get(idx).isEmpty()) return;
        Set<Integer> locks = locks(it);
        if (!locks.remove(idx)) locks.add(idx);
        setLocks(it, locks);
        write(it, sockets(it), s);
        p.getInventory().setItemInMainHand(it);
        p.playSound(p.getLocation(), locks.contains(idx) ? Sound.BLOCK_IRON_TRAPDOOR_CLOSE : Sound.BLOCK_IRON_TRAPDOOR_OPEN, 0.2f, 1.4f);
    }

    /** 낮은 레벨일수록 잘 나와요 */
    private static int lowLevel(ThreadLocalRandom r, int max) {
        int total = 0;
        for (int l = 1; l <= max; l++) total += max - l + 1;
        int pick = r.nextInt(Math.max(1, total));
        for (int l = 1; l <= max; l++) {
            pick -= max - l + 1;
            if (pick < 0) return l;
        }
        return 1;
    }

    // ------------------------------------------------------------------ GUI

    private final class Gui implements InventoryHolder {
        final Inventory inv;
        Gui(Player p) {
            inv = Bukkit.createInventory(this, 36, Text.c("&5인챈트 테이블"));
            ItemStack glass = Text.item(Material.PURPLE_STAINED_GLASS_PANE, " ", List.of());
            for (int i = 0; i < 36; i++) inv.setItem(i, glass);
            ItemStack hand = p.getInventory().getItemInMainHand();
            if (enchantable(hand)) inv.setItem(4, hand.clone());
            else inv.setItem(4, Text.item(Material.BARRIER, "&c장비를 손에 드세요", List.of("&7무기 · 방어구 · 도구를 하나만 손에 든 채로", "&7인챈트 테이블을 우클릭해요.")));
            int now = sockets(hand);
            List<String> ol = new ArrayList<>();
            ol.add("&7소켓을 &f2~5줄&7 중 랜덤으로 열어요.");
            ol.add("&7이미 연 줄 수보다 줄지 않고, 붙은 인챈트는 그대로예요.");
            ol.add("&7지금: &f" + (now <= 0 ? "없음" : now + "줄"));
            ol.add("");
            ol.addAll(costLore(p, openCost()));
            inv.setItem(11, Text.item(Material.AMETHYST_CLUSTER, "&d소켓 개방", ol));
            List<String> s = slots(hand);
            long empty = s.stream().filter(String::isEmpty).count();
            List<String> al = new ArrayList<>();
            al.add("&7빈 소켓 하나에 랜덤 인챈트를 붙여요.");
            al.add("&7빈 소켓: &f" + empty + "개");
            al.add("");
            al.addAll(costLore(p, applyCost()));
            inv.setItem(13, Text.item(Material.ENCHANTED_BOOK, "&b인챈트 부여", al));
            Set<Integer> locks = locks(hand);
            int lockN = (int) locks.stream().filter(i -> i < s.size() && !s.get(i).isEmpty()).count();
            List<String> rl = new ArrayList<>();
            rl.add("&7잠그지 않은 인챈트를 전부 다시 뽑아요.");
            rl.add("&7잠금 &f" + lockN + "개 &7(잠글수록 비싸져요)");
            rl.add("");
            rl.addAll(costLore(p, rerollCost(lockN)));
            inv.setItem(15, Text.item(Material.EXPERIENCE_BOTTLE, "&6재부여", rl));
            for (int i = 0; i < 5; i++) {
                int slot = 20 + i;
                if (i >= s.size()) {
                    inv.setItem(slot, Text.item(Material.GRAY_STAINED_GLASS_PANE, "&8잠긴 소켓", List.of()));
                    continue;
                }
                Entry en = entry(s.get(i));
                if (en.kind() == 'e') {
                    inv.setItem(slot, Text.item(Material.LIGHT_GRAY_STAINED_GLASS_PANE, "&7" + (i + 1) + "번: 빈 소켓", List.of()));
                    continue;
                }
                boolean lk = locks.contains(i);
                List<String> l = new ArrayList<>();
                l.add("&8" + (en.kind() == 'c' ? en.rarity() : "바닐라"));
                l.add("&7" + en.desc());
                l.add("");
                l.add(lk ? "&e잠김 &7- 클릭해서 풀기" : "&7클릭해서 잠그기 (재부여 때 안 바뀌어요)");
                inv.setItem(slot, Text.item(lk ? Material.GOLD_BLOCK : Material.ENCHANTED_BOOK, en.color() + (i + 1) + "번: " + en.name() + (lk ? " &e[잠금]" : ""), l));
            }
        }
        @Override public Inventory getInventory() { return inv; }
    }

    public void openGui(Player p) {
        if (com.ch.play.Net.modded(p)) {
            sendScreen(p, true);
            return;
        }
        p.openInventory(new Gui(p).getInventory());
    }

    // ------------------------------------------------------------------ 모드 화면
    //  서버: ench|열기|spec|이름|소켓수|소켓줄|개방비용|부여비용|결과|결과종류|빈칸수
    //    소켓줄: 종류¤이름¤색¤희귀도¤설명 (종류 e 빈칸 · v 바닐라 · c 커스텀) 를 ¦ 로
    //    비용줄: 글¤됨(1/0) 을 ¦ 로
    //  클라: ench_open · ench_apply · ench_close

    private static final String L = "¦", F = "¤";

    private static String clean(String s) {
        return s == null ? "" : s.replace("|", "/").replace(L, "/").replace(F, "/");
    }

    private void sendScreen(Player p, boolean open) {
        ItemStack hand = p.getInventory().getItemInMainHand();
        boolean ok = enchantable(hand);
        String spec = ok ? com.ch.play.pal.CaptureService.spec(hand) : "";
        String name = ok ? Ko.name(hand) : "";
        StringJoiner sl = new StringJoiner(L);
        Set<Integer> locks = ok ? locks(hand) : Set.of();
        List<String> sx = ok ? slots(hand) : List.of();
        int rerollable = 0;
        for (int i = 0; i < sx.size(); i++) {
            Entry en = entry(sx.get(i));
            boolean lk = locks.contains(i) && en.kind() != 'e';
            if (en.kind() != 'e' && !lk) rerollable++;
            sl.add(en.kind() + F + clean(en.kind() == 'e' ? "" : en.name()) + F + en.color() + F + clean(en.rarity()) + F + clean(en.desc()) + F + (lk ? 1 : 0));
        }
        long empty = sx.stream().filter(String::isEmpty).count();
        String[] res = results.remove(p.getUniqueId());
        int lockN = (int) locks.stream().filter(i -> i < sx.size() && !sx.get(i).isEmpty()).count();
        com.ch.play.Net.send(p, String.join("|", "ench", open ? "1" : "0", clean(spec), clean(name),
                String.valueOf(ok ? sockets(hand) : -1), sl.toString(),
                costLine(p, openCost()), costLine(p, applyCost()),
                res == null ? "" : clean(res[0]), res == null ? "" : res[1], String.valueOf(empty),
                costLine(p, rerollCost(lockN)), String.valueOf(lockN), String.valueOf(rerollable)));
    }

    private String costLine(Player p, Cost c) {
        StringJoiner j = new StringJoiner(L);
        if (c.levels > 0) j.add("경험치 " + c.levels + "레벨" + F + (p.getLevel() >= c.levels ? 1 : 0));
        if (c.money > 0 && plugin.economy().ok())
            j.add(Text.money(c.money) + "원" + F + (plugin.economy().balance(p) >= c.money ? 1 : 0));
        for (ItemStack it : c.items) {
            int have = count(p, it.getType());
            j.add(clean(Ko.name(it.getType())) + " " + have + "/" + it.getAmount() + F + (have >= it.getAmount() ? 1 : 0));
        }
        return j.toString();
    }

    /** 모드 화면에서 온 메시지 */
    public void onMessage(Player p, String text) {
        switch (text) {
            case "ench_open" -> {
                open(p);
                sendScreen(p, false);
            }
            case "ench_apply" -> {
                apply(p);
                sendScreen(p, false);
            }
            case "ench_refresh" -> sendScreen(p, false);
            case "ench_reroll" -> {
                reroll(p);
                sendScreen(p, false);
            }
            default -> {
                if (text.startsWith("ench_lock|")) {
                    try { toggleLock(p, Integer.parseInt(text.substring(10).trim())); } catch (NumberFormatException ignored) {}
                    sendScreen(p, false);
                } else results.remove(p.getUniqueId());
            }
        }
    }

    // ------------------------------------------------------------------ 가구 모양 (config enchant.model)

    private String model() {
        return cfg().getString("model", "");
    }

    private static String key(org.bukkit.block.Block b) {
        return b.getWorld().getName() + ":" + b.getX() + ":" + b.getY() + ":" + b.getZ();
    }

    private boolean isItem(ItemStack it) {
        return it != null && it.hasItemMeta() && it.getItemMeta().getPersistentDataContainer().has(tableKey);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlace(org.bukkit.event.block.BlockPlaceEvent e) {
        if (!isItem(e.getItemInHand())) {
            // 바닐라 인챈트 테이블은 못 놓아요
            if (e.getItemInHand().getType() == Material.ENCHANTING_TABLE && cfg().getBoolean("block-vanilla-table", true)
                    && !e.getPlayer().hasPermission("chplay.admin.bypass")) {
                e.setCancelled(true);
                e.getPlayer().sendActionBar(Text.c("&c기본 인챈트 테이블은 쓸 수 없어요. 연구로 만든 인챈트 테이블을 쓰세요."));
            }
            return;
        }
        String m = model();
        org.bukkit.block.Block b = e.getBlockPlaced();
        String k = key(b);
        if (!com.ch.play.IA.isIa(m) || !com.ch.play.IA.available()) {
            plain.add(k);
            save();
            return;
        }
        tables.add(k);
        save();
        Bukkit.getScheduler().runTask(plugin, () -> {
            b.setType(Material.BARRIER);
            org.bukkit.entity.Entity f = com.ch.play.IA.spawn(com.ch.play.IA.id(m), com.ch.play.Facing.at(b));
            if (f != null) f.getPersistentDataContainer().set(modelKey, PersistentDataType.STRING, k);
        });
    }

    private boolean canBreak(Player p, String k) {
        if (p.hasPermission("chplay.admin.bypass")) return true;
        String[] a = k.split(":");
        var plot = plugin.plots().at(a[0], Integer.parseInt(a[1]), Integer.parseInt(a[3]));
        return plot == null || plot.can(p.getUniqueId(), com.ch.play.land.Perm.BUILD);
    }

    private void dismantle(Player p, String k) {
        if (!canBreak(p, k)) {
            p.sendActionBar(Text.c("&c인챈트 테이블을 치울 권한이 없어요."));
            return;
        }
        tables.remove(k);
        save();
        String[] a = k.split(":");
        org.bukkit.World w = Bukkit.getWorld(a[0]);
        if (w == null) return;
        org.bukkit.Location l = new org.bukkit.Location(w, Integer.parseInt(a[1]) + 0.5, Integer.parseInt(a[2]) + 0.5, Integer.parseInt(a[3]) + 0.5);
        for (org.bukkit.entity.Entity en : w.getNearbyEntities(l, 1, 1.5, 1)) {
            if (k.equals(en.getPersistentDataContainer().get(modelKey, PersistentDataType.STRING))) {
                if (com.ch.play.IA.available()) com.ch.play.IA.remove(en);
                else en.remove();
            }
        }
        if (l.getBlock().getType() == Material.BARRIER) l.getBlock().setType(Material.AIR);
        w.dropItemNaturally(l, item(1));
        plugin.msg(p, "&7인챈트 테이블을 치웠어요.");
    }

    /** ItemsAdder 가구를 눌렀을 때 */
    public boolean furniture(Player p, org.bukkit.entity.Entity ent, boolean breaking) {
        String k = ent.getPersistentDataContainer().get(modelKey, PersistentDataType.STRING);
        if (k == null || !tables.contains(k)) return false;
        if (breaking) {
            if (p.isSneaking()) dismantle(p, k);
            else p.sendActionBar(Text.c("&d인챈트 테이블 &8(웅크리고 좌클릭: 치우기)"));
        } else openGui(p);
        return true;
    }

    @EventHandler(ignoreCancelled = true)
    public void onExplode(org.bukkit.event.entity.EntityExplodeEvent e) {
        e.blockList().removeIf(b -> tables.contains(key(b)));
    }

    @EventHandler(ignoreCancelled = true)
    public void onExplode(org.bukkit.event.block.BlockExplodeEvent e) {
        e.blockList().removeIf(b -> tables.contains(key(b)));
    }

    private void load() {
        tables.clear();
        YamlConfiguration y = YamlConfiguration.loadConfiguration(new java.io.File(plugin.getDataFolder(), "enchant_tables.yml"));
        tables.addAll(y.getStringList("tables"));
        plain.clear();
        plain.addAll(y.getStringList("plain"));
    }

    private void save() {
        YamlConfiguration y = new YamlConfiguration();
        y.set("tables", new ArrayList<>(tables));
        y.set("plain", new ArrayList<>(plain));
        try {
            plugin.getDataFolder().mkdirs();
            y.save(new java.io.File(plugin.getDataFolder(), "enchant_tables.yml"));
        } catch (java.io.IOException ex) {
            plugin.getLogger().warning("enchant_tables.yml 저장 실패: " + ex.getMessage());
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND || e.getClickedBlock() == null) return;
        String k = key(e.getClickedBlock());
        if (tables.contains(k) && e.getClickedBlock().getType() == Material.BARRIER) {
            if (e.getAction() == Action.LEFT_CLICK_BLOCK) {
                e.setCancelled(true);
                if (e.getPlayer().isSneaking()) dismantle(e.getPlayer(), k);
                return;
            }
            if (e.getAction() == Action.RIGHT_CLICK_BLOCK) {
                e.setCancelled(true);
                openGui(e.getPlayer());
            }
            return;
        }
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        if (e.getClickedBlock().getType() != Material.ENCHANTING_TABLE) return;
        if (e.getPlayer().isSneaking() && e.getItem() != null && e.getItem().getType().isBlock()) return;
        e.setCancelled(true);
        if (!plain.contains(k) && cfg().getBoolean("block-vanilla-table", true)) {
            e.getPlayer().sendActionBar(Text.c("&c기본 인챈트 테이블은 쓸 수 없어요. &7(부수면 연구용 인챈트 테이블로 바뀌어요)"));
            return;
        }
        openGui(e.getPlayer());
    }

    /** 인챈트 테이블을 부수면 우리 인챈트 테이블 아이템으로 */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreakTable(org.bukkit.event.block.BlockBreakEvent e) {
        if (e.getBlock().getType() != Material.ENCHANTING_TABLE) return;
        String k = key(e.getBlock());
        if (plain.remove(k)) save();
        if (e.getPlayer().getGameMode() == org.bukkit.GameMode.CREATIVE) return;
        e.setDropItems(false);
        e.getBlock().getWorld().dropItemNaturally(e.getBlock().getLocation().add(0.5, 0.5, 0.5), item(1));
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder() instanceof Gui)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p)) return;
        int raw = e.getRawSlot();
        if (raw == 11) open(p);
        else if (raw == 13) apply(p);
        else if (raw == 15) reroll(p);
        else if (raw >= 20 && raw <= 24) toggleLock(p, raw - 20);
        else return;
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (p.getOpenInventory().getTopInventory().getHolder() instanceof Gui) openGui(p);
        });
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof Gui) e.setCancelled(true);
    }
}
