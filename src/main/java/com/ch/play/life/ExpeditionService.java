package com.ch.play.life;

import com.ch.play.CHPlay;
import com.ch.play.Text;
import com.ch.play.land.Perm;
import com.ch.play.land.Plot;
import com.ch.play.pal.OwnedPal;
import com.ch.play.pal.PalType;
import com.ch.play.station.StationMenu;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.io.File;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 펠 원정 (연구소 개척 레벨 5): 원정 게시판을 내 땅 · 마을에 설치하고 우클릭
 *   원정 등급(expedition.yml)마다 시간 · 필요 개척 레벨 · 권장 전투력 · 보상이 달라요.
 *   펠을 최대 max-pals 마리 보내요. 전투력 = 희귀도 × 10 + 펠 레벨 (모두 더함)
 *   전투력이 권장 이상이면 대성공 확률↑, 모자라면 실패 확률↑ (실패해도 보상 일부)
 *   접속 안 해도 시간이 흘러요. 끝나면 게시판에서 보상 받기.
 */
public final class ExpeditionService implements Listener {

    public record Loot(Material type, int min, int max, double chance) {}

    public record Tier(String id, int order, String name, Material icon, int minutes, int level, int power,
                       double goldMin, double goldMax, int exp, List<Loot> loot, List<String> desc) {}

    /** 진행 중인 원정 */
    static final class Run {
        String tier;
        final List<UUID> pals = new ArrayList<>();
        long start, end;
        int power;
    }

    private final CHPlay plugin;
    private final NamespacedKey itemKey;
    private final Map<String, Tier> tiers = new LinkedHashMap<>();
    private final Set<String> boards = new HashSet<>();
    private final Map<UUID, Run> runs = new HashMap<>();
    private final Set<UUID> notified = new HashSet<>();
    private int maxPals = 3;

    public ExpeditionService(CHPlay plugin) {
        this.plugin = plugin;
        this.itemKey = new NamespacedKey(plugin, "expedition_board");
    }

    // ------------------------------------------------------------------ 설정

    private File cfgFile() { return new File(plugin.getDataFolder(), "expedition.yml"); }
    private File dataFile() { return new File(plugin.getDataFolder(), "expedition-data.yml"); }

    public void load() {
        if (!cfgFile().exists()) plugin.saveResource("expedition.yml", false);
        YamlConfiguration y = YamlConfiguration.loadConfiguration(cfgFile());
        maxPals = Math.max(1, Math.min(7, y.getInt("max-pals", 3)));
        tiers.clear();
        ConfigurationSection ts = y.getConfigurationSection("tiers");
        int order = 0;
        if (ts != null) for (String id : ts.getKeys(false)) {
            ConfigurationSection s = ts.getConfigurationSection(id);
            if (s == null) continue;
            List<Loot> loot = new ArrayList<>();
            for (String l : s.getStringList("loot")) {
                // "OAK_LOG 8-16 100"  (종류 개수 확률%)
                String[] a = l.trim().split("\\s+");
                Material m = Material.matchMaterial(a[0]);
                if (m == null) continue;
                int min = 1, max = 1;
                if (a.length > 1) {
                    String[] r = a[1].split("-");
                    min = Integer.parseInt(r[0]);
                    max = r.length > 1 ? Integer.parseInt(r[1]) : min;
                }
                double ch = a.length > 2 ? Double.parseDouble(a[2]) : 100;
                loot.add(new Loot(m, min, Math.max(min, max), ch));
            }
            String[] gold = s.getString("gold", "100-200").split("-");
            Material icon = Material.matchMaterial(s.getString("icon", "MAP"));
            tiers.put(id, new Tier(id, order++, s.getString("name", id), icon == null ? Material.MAP : icon,
                    Math.max(1, s.getInt("minutes", 60)), s.getInt("level", 5), Math.max(1, s.getInt("power", 30)),
                    Double.parseDouble(gold[0]), Double.parseDouble(gold[gold.length - 1]), s.getInt("exp", 0), loot,
                    s.getStringList("description")));
        }
        // 데이터
        runs.clear();
        boards.clear();
        YamlConfiguration d = YamlConfiguration.loadConfiguration(dataFile());
        boards.addAll(d.getStringList("boards"));
        ConfigurationSection rs = d.getConfigurationSection("runs");
        if (rs != null) for (String k : rs.getKeys(false)) {
            ConfigurationSection s = rs.getConfigurationSection(k);
            if (s == null) continue;
            Run r = new Run();
            r.tier = s.getString("tier");
            r.start = s.getLong("start");
            r.end = s.getLong("end");
            r.power = s.getInt("power");
            for (String pid : s.getStringList("pals")) r.pals.add(UUID.fromString(pid));
            runs.put(UUID.fromString(k), r);
        }
    }

    private void save() {
        YamlConfiguration d = new YamlConfiguration();
        d.set("boards", new ArrayList<>(boards));
        for (Map.Entry<UUID, Run> en : runs.entrySet()) {
            String b = "runs." + en.getKey() + ".";
            Run r = en.getValue();
            d.set(b + "tier", r.tier);
            d.set(b + "start", r.start);
            d.set(b + "end", r.end);
            d.set(b + "power", r.power);
            List<String> ps = new ArrayList<>();
            for (UUID u : r.pals) ps.add(u.toString());
            d.set(b + "pals", ps);
        }
        try {
            plugin.getDataFolder().mkdirs();
            d.save(dataFile());
        } catch (IOException e) {
            plugin.getLogger().warning("expedition-data.yml 저장 실패: " + e.getMessage());
        }
    }

    /** 원정 중인 펠인지 */
    public boolean away(UUID owner, UUID pal) {
        Run r = runs.get(owner);
        return r != null && r.pals.contains(pal);
    }

    public boolean awayAny(UUID pal) {
        for (Run r : runs.values()) if (r.pals.contains(pal)) return true;
        return false;
    }

    // ------------------------------------------------------------------ 아이템 · 설치

    public ItemStack item(int amount) {
        ItemStack it = Text.item(Material.CARTOGRAPHY_TABLE, "&6펠 원정 게시판", List.of(
                "&7내 땅 · 마을에 설치하고 우클릭해서",
                "&7펠을 원정 보내 재료와 골드를 모아요.",
                "",
                "&e설치 후 우클릭"));
        ItemMeta meta = it.getItemMeta();
        meta.getPersistentDataContainer().set(itemKey, PersistentDataType.BYTE, (byte) 1);
        it.setItemMeta(meta);
        it.setAmount(Math.max(1, amount));
        return it;
    }

    private boolean isItem(ItemStack it) {
        return it != null && it.hasItemMeta() && it.getItemMeta().getPersistentDataContainer().has(itemKey, PersistentDataType.BYTE);
    }

    private static String key(Block b) {
        return b.getWorld().getName() + "," + b.getX() + "," + b.getY() + "," + b.getZ();
    }

    public boolean isBoard(Block b) {
        return b != null && boards.contains(key(b));
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        if (!isItem(e.getItemInHand())) return;
        Player p = e.getPlayer();
        Plot plot = plugin.plots().at(e.getBlockPlaced().getLocation());
        if (plot == null || !plot.owned() || !plot.member(p.getUniqueId())) {
            e.setCancelled(true);
            p.sendActionBar(Text.c("&c원정 게시판은 내 땅 · 마을 안에만 설치할 수 있어요."));
            return;
        }
        boards.add(key(e.getBlockPlaced()));
        save();
        plugin.msg(p, "&a펠 원정 게시판을 설치했어요. &7우클릭해서 펠을 원정 보내요.");
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        if (!isBoard(e.getBlock())) return;
        Player p = e.getPlayer();
        Plot plot = plugin.plots().at(e.getBlock().getLocation());
        if (!p.hasPermission("chplay.admin.bypass") && (plot == null || !plot.can(p.getUniqueId(), Perm.BUILD))) {
            e.setCancelled(true);
            return;
        }
        e.setDropItems(false);
        boards.remove(key(e.getBlock()));
        save();
        e.getBlock().getWorld().dropItemNaturally(e.getBlock().getLocation().add(0.5, 0.5, 0.5), item(1));
        plugin.msg(p, "&7원정 게시판을 회수했어요. &8(진행 중인 원정은 그대로예요)");
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent e) {
        e.blockList().removeIf(this::isBoard);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPiston(BlockPistonExtendEvent e) {
        for (Block b : e.getBlocks()) if (isBoard(b)) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPiston(BlockPistonRetractEvent e) {
        for (Block b : e.getBlocks()) if (isBoard(b)) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getAction() != org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK || !isBoard(e.getClickedBlock())) return;
        e.setCancelled(true);
        if (e.getHand() != EquipmentSlot.HAND) return;
        Player p = e.getPlayer();
        Plot plot = plugin.plots().at(e.getClickedBlock().getLocation());
        if (!p.hasPermission("chplay.admin.bypass") && (plot == null || !plot.member(p.getUniqueId()))) {
            p.sendActionBar(Text.c("&c이 마을 주민만 쓸 수 있어요."));
            return;
        }
        new Gui(p).open();
    }

    // ------------------------------------------------------------------ 계산

    public int power(OwnedPal pal) {
        PalType t = plugin.pals().type(pal.type);
        return (t == null ? 1 : t.rarity) * 10 + Math.max(1, pal.level);
    }

    /** 성공 확률 (%) : 권장 전투력 대비 */
    public double chance(Tier t, int power) {
        double ratio = (double) power / t.power();
        return Math.max(15, Math.min(100, 30 + ratio * 70));
    }

    private List<OwnedPal> idle(Player p) {
        List<OwnedPal> out = new ArrayList<>();
        for (OwnedPal pal : plugin.palStorage().get(p.getUniqueId())) {
            plugin.stations().fixPal(pal);
            if (pal.station != null && !pal.station.isEmpty()) continue;
            if (away(p.getUniqueId(), pal.id)) continue;
            if (plugin.mounts().riding(p.getUniqueId(), pal.id)) continue;
            out.add(pal);
        }
        out.sort(Comparator.comparingInt(this::power).reversed());
        return out;
    }

    private void depart(Player p, Tier t, List<OwnedPal> team) {
        if (runs.containsKey(p.getUniqueId())) return;
        Run r = new Run();
        r.tier = t.id();
        r.start = System.currentTimeMillis();
        r.end = r.start + t.minutes() * 60_000L;
        for (OwnedPal pal : team) {
            r.pals.add(pal.id);
            r.power += power(pal);
        }
        runs.put(p.getUniqueId(), r);
        notified.remove(p.getUniqueId());
        save();
        p.playSound(p.getLocation(), Sound.ITEM_BOOK_PAGE_TURN, 0.3f, 0.8f);
        plugin.msg(p, "&6[원정] &f" + Text.plainName(t.name()) + " &7에 펠 " + team.size() + "마리를 보냈어요! &8(" + Text.time(t.minutes() * 60L) + " 뒤 돌아와요)");
    }

    private void claim(Player p) {
        Run r = runs.get(p.getUniqueId());
        if (r == null || System.currentTimeMillis() < r.end) return;
        Tier t = tiers.get(r.tier);
        runs.remove(p.getUniqueId());
        save();
        if (t == null) {
            plugin.msg(p, "&7원정 등급이 없어져서 펠만 돌아왔어요.");
            return;
        }
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        double ch = chance(t, r.power);
        boolean ok = rnd.nextDouble() * 100 < ch;
        boolean great = ok && rnd.nextDouble() * 100 < Math.max(0, (double) r.power / t.power() - 1) * 50;
        double mult = (great ? 1.5 : ok ? 1.0 : 0.3) * (0.6 + 0.2 * r.pals.size());

        List<String> got = new ArrayList<>();
        double gold = Math.round((t.goldMin() + rnd.nextDouble() * (t.goldMax() - t.goldMin())) * mult);
        if (gold > 0 && plugin.economy().deposit(p, gold)) got.add("&6" + Text.money(gold) + "G");
        for (Loot l : t.loot()) {
            if (rnd.nextDouble() * 100 >= l.chance() * (ok ? 1 : 0.5)) continue;
            int n = (int) Math.max(1, Math.round((l.min() + rnd.nextInt(l.max() - l.min() + 1)) * mult));
            ItemStack it = new ItemStack(l.type(), n);
            Map<Integer, ItemStack> left = p.getInventory().addItem(it);
            left.values().forEach(x -> p.getWorld().dropItemNaturally(p.getLocation(), x));
            got.add("&f" + TechName.of(l.type()) + " " + n);
        }
        int exp = (int) Math.round(t.exp() * mult);
        if (exp > 0) {
            plugin.pioneer().addExp(p, exp, "원정");
            got.add("&b개척 경험치 " + exp);
        }
        plugin.daily().progress(p, "expedition", 1);
        p.playSound(p.getLocation(), great ? Sound.UI_TOAST_CHALLENGE_COMPLETE : ok ? Sound.ENTITY_PLAYER_LEVELUP : Sound.ENTITY_VILLAGER_NO, 0.4f, 1.2f);
        plugin.msg(p, (great ? "&d&l[원정 대성공!] " : ok ? "&a[원정 성공] " : "&c[원정 실패] ") + "&f" + Text.plainName(t.name())
                + (ok ? "" : " &7(일부만 챙겨 왔어요)"));
        plugin.msg(p, "&7얻은 것: " + (got.isEmpty() ? "&8없음" : String.join("&7, ", got)));
    }

    /** 1분마다: 끝난 원정 알림 */
    public void start() {
        Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            long now = System.currentTimeMillis();
            for (Map.Entry<UUID, Run> en : runs.entrySet()) {
                if (now < en.getValue().end || notified.contains(en.getKey())) continue;
                Player p = Bukkit.getPlayer(en.getKey());
                if (p == null) continue;
                notified.add(en.getKey());
                plugin.msg(p, "&6[원정] &f펠들이 원정에서 돌아왔어요! &7(원정 게시판에서 보상 받기)");
                p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BELL, 0.4f, 1.4f);
            }
        }, 200L, 1200L);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        notified.remove(e.getPlayer().getUniqueId());
    }

    // ------------------------------------------------------------------ 창

    private final class Gui implements InventoryHolder, StationMenu {
        private final Player viewer;
        private final Inventory inv;
        private Tier picking;
        private final List<UUID> team = new ArrayList<>();
        private final Map<Integer, Runnable> actions = new HashMap<>();

        Gui(Player viewer) {
            this.viewer = viewer;
            this.inv = Bukkit.createInventory(this, 54, Text.c("&8펠 원정"));
        }

        @Override
        public Inventory getInventory() { return inv; }

        void open() {
            render();
            viewer.openInventory(inv);
        }

        private void set(int slot, ItemStack it, Runnable r) {
            inv.setItem(slot, it);
            if (r != null) actions.put(slot, r);
        }

        void render() {
            inv.clear();
            actions.clear();
            for (int i = 45; i < 54; i++) inv.setItem(i, Text.item(Material.BROWN_STAINED_GLASS_PANE, " ", List.of()));
            Run r = runs.get(viewer.getUniqueId());
            if (r != null) renderRun(r);
            else if (picking != null) renderPick();
            else renderTiers();
        }

        void renderTiers() {
            int lv = plugin.tech().data(viewer).level;
            int[] slots = {10, 12, 14, 16, 28, 30, 32, 34};
            int i = 0;
            for (Tier t : tiers.values()) {
                if (i >= slots.length) break;
                boolean can = lv >= t.level();
                List<String> lore = new ArrayList<>();
                for (String d : t.desc()) lore.add("&7" + d);
                lore.add("");
                lore.add("&7시간: &f" + Text.time(t.minutes() * 60L));
                lore.add("&7필요 개척 레벨: " + (can ? "&a" : "&c") + t.level());
                lore.add("&7권장 전투력: &e" + t.power());
                lore.add("&7보상: &6" + Text.money(t.goldMin()) + "~" + Text.money(t.goldMax()) + "G &7· &b경험치 " + t.exp());
                StringJoiner lj = new StringJoiner(", ");
                for (Loot l : t.loot()) lj.add(TechName.of(l.type()));
                if (lj.length() > 0) lore.add("&7재료: &f" + lj);
                lore.add("");
                lore.add(can ? "&e클릭: 펠 고르기" : "&c개척 레벨이 모자라요");
                set(slots[i++], Text.item(can ? t.icon() : Material.GRAY_DYE, t.name(), lore), can ? () -> {
                    picking = t;
                    team.clear();
                    render();
                } : null);
            }
            inv.setItem(49, Text.item(Material.BOOK, "&6펠 원정", List.of(
                    "&7펠을 최대 &f" + maxPals + "마리&7 보낼 수 있어요.",
                    "&7전투력 = 희귀도 × 10 + 펠 레벨",
                    "&7권장 전투력이 넘으면 대성공 확률이 올라가요.",
                    "&7접속하지 않아도 시간이 흘러요.")));
        }

        void renderPick() {
            Tier t = picking;
            List<OwnedPal> list = idle(viewer);
            int power = 0;
            for (int i = 0; i < 45 && i < list.size(); i++) {
                OwnedPal pal = list.get(i);
                PalType pt = plugin.pals().type(pal.type);
                boolean on = team.contains(pal.id);
                if (on) power += power(pal);
                ItemStack icon = pt != null && pt.icon != null ? pt.icon.clone() : new ItemStack(Material.NAME_TAG);
                ItemMeta m = icon.getItemMeta();
                String name = pal.nick.isEmpty() ? (pt == null ? pal.type : pt.name) : "&f" + pal.nick;
                m.displayName(Text.c((on ? "&a✔ " : "") + name + " &bLv." + pal.level));
                m.lore(Text.lines(List.of("&7" + (pt == null ? "" : pt.rarityText()), "&7전투력: &e" + power(pal), "",
                        on ? "&c클릭: 빼기" : "&e클릭: 넣기")));
                if (on) m.setEnchantmentGlintOverride(true);
                icon.setItemMeta(m);
                set(i, icon, () -> {
                    if (team.remove(pal.id)) {
                        render();
                        return;
                    }
                    if (team.size() >= maxPals) {
                        viewer.sendActionBar(Text.c("&c최대 " + maxPals + "마리까지 보낼 수 있어요."));
                        return;
                    }
                    team.add(pal.id);
                    render();
                });
            }
            if (list.isEmpty()) inv.setItem(22, Text.item(Material.BARRIER, "&c보낼 수 있는 펠이 없어요",
                    List.of("&7일하거나 타고 있는 펠은 못 보내요.")));
            set(45, Text.item(Material.ARROW, "&7◀ 원정 고르기", List.of()), () -> {
                picking = null;
                team.clear();
                render();
            });
            double ch = chance(t, power);
            set(49, Text.item(team.isEmpty() ? Material.GRAY_DYE : Material.LIME_DYE, "&a출발! &7(" + team.size() + "/" + maxPals + ")", List.of(
                    "&7원정: &f" + Text.plainName(t.name()) + " &8(" + Text.time(t.minutes() * 60L) + ")",
                    "&7전투력: &e" + power + " &7/ 권장 " + t.power(),
                    "&7성공 확률: " + (ch >= 80 ? "&a" : ch >= 50 ? "&e" : "&c") + Math.round(ch) + "%",
                    "",
                    team.isEmpty() ? "&8펠을 골라 주세요" : "&e클릭: 출발")), () -> {
                if (team.isEmpty()) return;
                List<OwnedPal> chosen = new ArrayList<>();
                for (OwnedPal pal : idle(viewer)) if (team.contains(pal.id)) chosen.add(pal);
                if (chosen.isEmpty()) return;
                depart(viewer, t, chosen);
                picking = null;
                team.clear();
                render();
            });
        }

        void renderRun(Run r) {
            Tier t = tiers.get(r.tier);
            long now = System.currentTimeMillis();
            boolean done = now >= r.end;
            int i = 0;
            for (UUID id : r.pals) {
                OwnedPal pal = plugin.palStorage().find(viewer.getUniqueId(), id);
                if (pal == null) continue;
                PalType pt = plugin.pals().type(pal.type);
                ItemStack icon = pt != null && pt.icon != null ? pt.icon.clone() : new ItemStack(Material.NAME_TAG);
                ItemMeta m = icon.getItemMeta();
                m.displayName(Text.c((pal.nick.isEmpty() ? (pt == null ? pal.type : pt.name) : "&f" + pal.nick) + " &bLv." + pal.level));
                m.lore(Text.lines(List.of(done ? "&a돌아왔어요!" : "&7원정 중...")));
                icon.setItemMeta(m);
                inv.setItem(20 + i++ * 2, icon);
            }
            double ratio = Math.min(1, (double) (now - r.start) / Math.max(1, r.end - r.start));
            int filled = (int) Math.round(ratio * 10);
            String bar = "&6" + "■".repeat(filled) + "&8" + "■".repeat(10 - filled);
            set(4, Text.item(t == null ? Material.MAP : t.icon(), t == null ? "&7원정" : t.name(), List.of(
                    bar + " &f" + Math.round(ratio * 100) + "%",
                    done ? "&a원정이 끝났어요!" : "&7남은 시간: &f" + Text.time((r.end - now) / 1000),
                    "&7전투력: &e" + r.power + (t == null ? "" : " &7/ 권장 " + t.power()))), null);
            set(49, Text.item(done ? Material.CHEST : Material.CLOCK, done ? "&a&l보상 받기" : "&7원정 중",
                    List.of(done ? "&e클릭: 펠들을 맞이하고 보상 받기" : "&7" + Text.time((r.end - now) / 1000) + " 뒤에 돌아와요")), done ? () -> {
                claim(viewer);
                render();
            } : null);
        }

        @Override
        public void click(Player p, int slot, ClickType click) {
            Runnable r = actions.get(slot);
            if (r != null) r.run();
        }
    }

    /** 아이템 이름 (한글 이름이 없으면 영어) */
    static final class TechName {
        static String of(Material m) {
            return com.ch.play.tech.TechRegistry.itemName(new ItemStack(m));
        }
    }

    public Collection<Tier> tiers() { return tiers.values(); }
}
