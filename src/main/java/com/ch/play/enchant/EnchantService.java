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
    private final NamespacedKey tableKey, socketsKey, slotsKey;
    private static final String FILLED = "◆ ", EMPTY = "◇ ", HEAD = "── 소켓 ", DESC = "  └ ";

    public EnchantService(CHPlay plugin) {
        this.plugin = plugin;
        this.tableKey = new NamespacedKey(plugin, "enchant_table");
        this.socketsKey = new NamespacedKey(plugin, "sockets");
        this.slotsKey = new NamespacedKey(plugin, "socket_enchants");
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
        int n = sockets(it);
        while (out.size() < n) out.add("");
        while (out.size() > n) out.remove(out.size() - 1);
        return out;
    }

    private void write(ItemStack it, int sockets, List<String> slots) {
        ItemMeta m = it.getItemMeta();
        PersistentDataContainer pdc = m.getPersistentDataContainer();
        pdc.set(socketsKey, PersistentDataType.INTEGER, sockets);
        pdc.set(slotsKey, PersistentDataType.STRING, String.join(",", slots));
        m.addItemFlags(ItemFlag.HIDE_ENCHANTS);
        // 로어: 예전 소켓 줄은 지우고 새로
        List<net.kyori.adventure.text.Component> lore = m.lore() == null ? new ArrayList<>() : new ArrayList<>(m.lore());
        lore.removeIf(c -> {
            String p = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(c);
            return p.startsWith(FILLED) || p.startsWith(EMPTY) || p.startsWith(HEAD) || p.startsWith(DESC);
        });
        lore.add(Text.c("&8" + HEAD + sockets + "줄 ──"));
        for (String s : slots) {
            if (s.isEmpty()) {
                lore.add(Text.c("&8" + EMPTY + "빈 소켓"));
                continue;
            }
            if (s.startsWith("ch:")) {
                String[] c = s.split(":");
                CustomEnchants.Def d = CustomEnchants.ALL.get(c.length > 1 ? c[1] : "");
                int lv = c.length > 2 ? parse(c[2]) : 1;
                if (d == null) {
                    lore.add(Text.c("&8" + FILLED + "알 수 없는 인챈트"));
                    continue;
                }
                lore.add(Text.c(d.rarity().color + FILLED + d.name() + (d.max() > 1 ? " " + Ko.roman(lv) : "") + " &8(" + d.rarity().name + ")"));
                lore.add(Text.c("&8" + DESC + d.desc()));
                continue;
            }
            String[] a = s.split(":");
            Enchantment e = ench(a[0]);
            int lv = a.length > 1 ? parse(a[1]) : 1;
            lore.add(Text.c("&b" + FILLED + "&f" + (e == null ? a[0] : Ko.ench(e)) + " " + Ko.roman(lv)));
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

    private void open(Player p) {
        ItemStack it = p.getInventory().getItemInMainHand();
        if (!enchantable(it)) {
            plugin.msg(p, "&c인챈트할 수 있는 장비를 하나만 손에 들어 주세요.");
            return;
        }
        int now = sockets(it);
        if (now >= 5) {
            plugin.msg(p, "&7이미 소켓이 최대(5줄)예요.");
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
            plugin.msg(p, "&d소켓이 &f" + got + "줄&d로 열렸어요!" + (now > 0 ? " &7(전에는 " + now + "줄)" : ""));
        } else {
            p.playSound(p.getLocation(), Sound.BLOCK_ANVIL_LAND, 0.2f, 1.4f);
            plugin.msg(p, "&7" + roll + "줄이 나왔지만 지금(" + now + "줄)보다 적어서 그대로예요.");
        }
    }

    private void apply(Player p) {
        ItemStack it = p.getInventory().getItemInMainHand();
        if (!enchantable(it)) {
            plugin.msg(p, "&c인챈트할 수 있는 장비를 하나만 손에 들어 주세요.");
            return;
        }
        List<String> s = slots(it);
        int empty = s.indexOf("");
        if (sockets(it) <= 0) {
            plugin.msg(p, "&c먼저 소켓을 개방하세요.");
            return;
        }
        if (empty < 0) {
            plugin.msg(p, "&7빈 소켓이 없어요. 소켓을 다시 개방해 보세요.");
            return;
        }
        // 붙을 수 있는 인챈트 (저주 · 이미 있는 것 · 충돌하는 것 빼고)
        boolean curses = cfg().getBoolean("allow-curses", false);
        List<String> blocked = cfg().getStringList("blocked");
        List<Enchantment> pool = new ArrayList<>();
        for (Enchantment e : Registry.ENCHANTMENT) {
            if (!e.canEnchantItem(it)) continue;
            if (!curses && e.isCursed()) continue;
            if (blocked.contains(e.getKey().getKey()) || blocked.contains(e.getKey().toString())) continue;
            if (it.containsEnchantment(e)) continue;
            boolean conflict = false;
            for (Enchantment have : it.getEnchantments().keySet()) if (have.conflictsWith(e)) { conflict = true; break; }
            if (!conflict) pool.add(e);
        }
        // 커스텀 인챈트 후보 (희귀도 가중치)
        List<CustomEnchants.Def> cpool = new ArrayList<>();
        CustomEnchants.Slot slot = CustomEnchants.slotOf(it.getType());
        List<String> off = cfg().getStringList("custom-disabled");
        Set<String> have = new HashSet<>();
        for (String x : s) if (x.startsWith("ch:")) have.add(x.split(":")[1]);
        if (slot != null) for (CustomEnchants.Def d : CustomEnchants.ALL.values())
            if (d.slots().contains(slot) && !off.contains(d.id()) && !have.contains(d.id())) cpool.add(d);
        if (pool.isEmpty() && cpool.isEmpty()) {
            plugin.msg(p, "&7이 장비에 더 붙을 수 있는 인챈트가 없어요.");
            return;
        }
        if (!pay(p, applyCost())) return;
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
            s.set(empty, "ch:" + d.id() + ":" + lv);
            if (d.id().equals("unbreakable")) {
                ItemMeta um = it.getItemMeta();
                um.setUnbreakable(true);
                um.addItemFlags(ItemFlag.HIDE_UNBREAKABLE);
                it.setItemMeta(um);
            }
            write(it, sockets(it), s);
            p.getInventory().setItemInMainHand(it);
            p.playSound(p.getLocation(), Sound.BLOCK_ENCHANTMENT_TABLE_USE, 0.2f, 1f);
            if (d.rarity().ordinal() >= CustomEnchants.Rarity.LEGENDARY.ordinal())
                p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.2f, 1.2f);
            p.getWorld().spawnParticle(org.bukkit.Particle.ENCHANT, p.getLocation().add(0, 1.2, 0), 40, 0.4, 0.5, 0.4, 0.8);
            plugin.msg(p, "&d" + (empty + 1) + "번 소켓에 " + d.rarity().color + d.name() + (d.max() > 1 ? " " + Ko.roman(lv) : "")
                    + " &8(" + d.rarity().name + ")&d 이(가) 붙었어요! &7" + d.desc());
            return;
        }
        Enchantment e = pool.get(r.nextInt(pool.size()));
        // 레벨: 낮을수록 잘 나와요 (최고 레벨은 드물게)
        int max = e.getMaxLevel();
        int total = 0;
        for (int l = 1; l <= max; l++) total += max - l + 1;
        int pick = r.nextInt(Math.max(1, total)), lv = 1;
        for (int l = 1; l <= max; l++) {
            pick -= max - l + 1;
            if (pick < 0) { lv = l; break; }
        }
        it.addUnsafeEnchantment(e, lv);
        s.set(empty, e.getKey() + ":" + lv);
        write(it, sockets(it), s);
        p.getInventory().setItemInMainHand(it);
        p.playSound(p.getLocation(), Sound.BLOCK_ENCHANTMENT_TABLE_USE, 0.2f, 1f);
        p.getWorld().spawnParticle(org.bukkit.Particle.ENCHANT, p.getLocation().add(0, 1.2, 0), 40, 0.4, 0.5, 0.4, 0.8);
        plugin.msg(p, "&d" + (empty + 1) + "번 소켓에 &f" + Ko.ench(e) + " " + Ko.roman(lv) + "&d 이(가) 붙었어요!" + (lv == max && max > 1 ? " &6(최고 레벨!)" : ""));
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
            inv = Bukkit.createInventory(this, 27, Text.c("&5인챈트 테이블"));
            ItemStack glass = Text.item(Material.PURPLE_STAINED_GLASS_PANE, " ", List.of());
            for (int i = 0; i < 27; i++) inv.setItem(i, glass);
            ItemStack hand = p.getInventory().getItemInMainHand();
            if (enchantable(hand)) {
                ItemStack show = hand.clone();
                inv.setItem(13, show);
            } else inv.setItem(13, Text.item(Material.BARRIER, "&c장비를 손에 드세요", List.of("&7무기 · 방어구 · 도구를 하나만 손에 든 채로", "&7인챈트 테이블을 우클릭해요.")));
            int now = sockets(hand);
            List<String> ol = new ArrayList<>();
            ol.add("&7소켓을 &f2~5줄&7 중 랜덤으로 열어요.");
            ol.add("&7이미 연 줄 수보다 줄지 않고, 붙은 인챈트는 그대로예요.");
            ol.add("&7지금: &f" + (now <= 0 ? "없음" : now + "줄"));
            ol.add("");
            ol.addAll(costLore(p, openCost()));
            inv.setItem(11, Text.item(Material.AMETHYST_CLUSTER, "&d소켓 개방", ol));
            long empty = slots(hand).stream().filter(String::isEmpty).count();
            List<String> al = new ArrayList<>();
            al.add("&7빈 소켓 하나에 랜덤 인챈트를 붙여요.");
            al.add("&7빈 소켓: &f" + empty + "개");
            al.add("");
            al.addAll(costLore(p, applyCost()));
            inv.setItem(15, Text.item(Material.ENCHANTED_BOOK, "&b인챈트 부여", al));
        }
        @Override public Inventory getInventory() { return inv; }
    }

    public void openGui(Player p) {
        p.openInventory(new Gui(p).getInventory());
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getHand() != EquipmentSlot.HAND) return;
        if (e.getClickedBlock() == null || e.getClickedBlock().getType() != Material.ENCHANTING_TABLE) return;
        if (e.getPlayer().isSneaking() && e.getItem() != null && e.getItem().getType().isBlock()) return;
        e.setCancelled(true);
        openGui(e.getPlayer());
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder() instanceof Gui)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p)) return;
        int raw = e.getRawSlot();
        if (raw != 11 && raw != 15) return;
        if (raw == 11) open(p);
        else apply(p);
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (p.getOpenInventory().getTopInventory().getHolder() instanceof Gui) openGui(p);
        });
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof Gui) e.setCancelled(true);
    }
}
