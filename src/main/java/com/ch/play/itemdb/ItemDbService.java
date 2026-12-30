package com.ch.play.itemdb;

import com.ch.play.CHPlay;
import com.ch.play.Net;
import com.ch.play.Text;
import com.ch.play.life.MusicService;
import com.ch.play.pal.CaptureService;
import com.ch.play.station.Materials;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.*;
import java.util.function.Supplier;

/**
 * /아이템DB (관리자) : 치킨월드 아이템을 모아 보고 클릭해서 받기 · 검색
 *  분류: 재료 · 펠 · 작업장 · 생활 · 요리 · 보상
 *  서버 → 클라: idb|열기|분류¤개수¦...  ·  idb_items|분류|쪽|쪽수|검색어|id¤이름¤spec¦...  ·  idb_msg|글
 *  클라 → 서버: idb_cat|분류|쪽|검색어 · idb_get|id|개수 · idb_close
 */
public final class ItemDbService implements Listener, TabExecutor {

    static final List<String> CATS = List.of("재료", "펠", "작업장", "생활", "요리", "보상");
    private static final Material[] CAT_ICON = {Material.IRON_INGOT, Material.SNOWBALL, Material.CRAFTING_TABLE,
            Material.NOTE_BLOCK, Material.COOKED_BEEF, Material.NETHER_STAR};
    private static final String L = "¦", F = "¤";
    private static final int MOD_PER_PAGE = 32, CHEST_PER_PAGE = 45;

    record Entry(String id, String cat, String name, ItemStack item) {}

    private final CHPlay plugin;
    private final Set<UUID> modView = new HashSet<>();

    public ItemDbService(CHPlay plugin) {
        this.plugin = plugin;
    }

    // ------------------------------------------------------------------ 목록

    private List<Entry> all() {
        List<Entry> out = new ArrayList<>();
        Map<String, Integer> n = new HashMap<>();
        java.util.function.BiConsumer<String, Supplier<ItemStack>> add = (cat, s) -> {
            ItemStack it;
            try {
                it = s.get();
            } catch (Throwable t) {
                return;
            }
            if (it == null || it.getType().isAir()) return;
            it = it.clone();
            it.setAmount(1);
            int i = n.merge(cat, 1, Integer::sum);
            out.add(new Entry(cat + "#" + i, cat, nameOf(it), it));
        };
        // 재료
        for (Supplier<ItemStack> s : List.<Supplier<ItemStack>>of(
                () -> Materials.steel(1), () -> Materials.hardPlank(1), () -> Materials.charcoalLump(1),
                () -> Materials.refinedStone(1), () -> Materials.cloth(1), () -> Materials.toughLeather(1),
                () -> Materials.fiber(1), () -> Materials.goldenWheat(1), () -> Materials.metalPlate(1),
                () -> Materials.cutGem(1), () -> Materials.sturdyRope(1), () -> Materials.palCrystal(1),
                () -> Materials.manaIngot(1), () -> Materials.ancientWood(1), () -> Materials.abyssShard(1),
                () -> Materials.abyssEssence(1)))
            add.accept("재료", s);
        // 펠
        add.accept("펠", () -> Materials.palFeedLow(1));
        for (int t = 1; t <= 3; t++) {
            int tt = t;
            add.accept("펠", () -> Materials.palFeed(tt, 1));
        }
        if (plugin.pals() != null)
            plugin.pals().spheres().values().stream().sorted(Comparator.comparingInt(s -> s.tier))
                    .forEach(sp -> add.accept("펠", () -> plugin.pals().sphereItem(sp, 1)));
        if (plugin.knuckles() != null)
            plugin.knuckles().all().values().stream().sorted(Comparator.comparingInt(k -> k.grade))
                    .forEach(k -> add.accept("펠", () -> plugin.knuckles().item(k)));
        if (plugin.food() != null) add.accept("펠", () -> plugin.food().item(1));
        if (plugin.beds() != null) add.accept("펠", () -> plugin.beds().item(1));
        // 작업장
        if (plugin.stationTypes() != null)
            for (var t : plugin.stationTypes().types().values()) add.accept("작업장", () -> plugin.stationTypes().item(t, 1));
        add.accept("작업장", () -> com.ch.play.station.SortChests.item(1));
        if (plugin.enchants() != null) add.accept("작업장", () -> plugin.enchants().item(1));
        if (plugin.elevators() != null) add.accept("작업장", () -> plugin.elevators().item(1));
        if (plugin.cooking() != null) add.accept("작업장", () -> plugin.cooking().item(1));
        // 생활
        for (MusicService.Inst i : MusicService.ALL) add.accept("생활", () -> MusicService.item(i));
        add.accept("생활", MusicService::sample);
        var art = Bukkit.getPluginManager().getPlugin("CH-ArtMap");
        if (art != null && art.isEnabled()) {
            add.accept("생활", () -> reflect(art, "easelItem"));
            add.accept("생활", () -> reflect(art, "blankCanvas"));
        }
        if (plugin.campfire() != null) add.accept("생활", () -> plugin.campfire().item(1));
        add.accept("생활", () -> com.ch.play.life.CampfireService.marshmallow(1));
        if (plugin.fishing() != null) add.accept("생활", () -> plugin.fishing().rod(1));
        if (plugin.guestbooks() != null) add.accept("생활", () -> plugin.guestbooks().item(1));
        if (plugin.expeditions() != null) add.accept("생활", () -> plugin.expeditions().item(1));
        if (plugin.deed() != null) add.accept("생활", () -> plugin.deed().create(1));
        if (plugin.couples() != null) {
            add.accept("생활", () -> plugin.couples().ring("couple"));
            add.accept("생활", () -> plugin.couples().ring("wedding"));
        }
        // 요리
        if (plugin.cooking() != null)
            for (var d : plugin.cooking().dishes().values()) add.accept("요리", () -> plugin.cooking().dishItem(d, 1));
        // 보상
        if (plugin.meteor() != null) add.accept("보상", () -> plugin.meteor().star(1));
        add.accept("보상", () -> com.ch.play.raid.AbilityStones.item(1));
        return out;
    }

    private static ItemStack reflect(Object o, String m) {
        try {
            return (ItemStack) o.getClass().getMethod(m, int.class).invoke(o, 1);
        } catch (Exception e) {
            return null;
        }
    }

    private List<Entry> list(String cat, String query) {
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT).replace(" ", "");
        List<Entry> out = new ArrayList<>();
        for (Entry e : all()) {
            if (!q.isEmpty()) {
                if (e.name.toLowerCase(Locale.ROOT).replace(" ", "").contains(q)) out.add(e);
            } else if (e.cat.equals(cat)) out.add(e);
        }
        return out;
    }

    private Entry find(String id) {
        for (Entry e : all()) if (e.id.equals(id)) return e;
        return null;
    }

    static String nameOf(ItemStack it) {
        ItemMeta m = it.getItemMeta();
        if (m != null && m.hasDisplayName()) return PlainTextComponentSerializer.plainText().serialize(m.displayName());
        if (m != null && m.hasItemName()) return PlainTextComponentSerializer.plainText().serialize(m.itemName());
        return it.getType().name().toLowerCase(Locale.ROOT).replace('_', ' ');
    }

    // ------------------------------------------------------------------ 받기

    private void give(Player p, String id, int n) {
        Entry e = find(id);
        if (e == null) {
            tell(p, "&c그 아이템을 못 찾았어요.");
            return;
        }
        n = Math.max(1, Math.min(n, e.item.getMaxStackSize()));
        ItemStack it = e.item.clone();
        it.setAmount(n);
        p.getInventory().addItem(it).values().forEach(x -> p.getWorld().dropItemNaturally(p.getLocation(), x));
        p.playSound(p.getLocation(), Sound.ENTITY_ITEM_PICKUP, 0.6f, 1.2f);
        tell(p, "&a" + e.name + " ×" + n + " 을(를) 받았어요.");
    }

    private void tell(Player p, String msg) {
        if (modView.contains(p.getUniqueId()) && Net.modded(p)) Net.send(p, "idb_msg|" + c(msg));
        else plugin.msg(p, msg);
    }

    private static String c(String s) {
        if (s == null) return "";
        return s.replace("|", "/").replace(L, " ").replace(F, " ");
    }

    // ------------------------------------------------------------------ 모드 화면

    public void open(Player p) {
        if (Net.modded(p)) {
            modView.add(p.getUniqueId());
            List<Entry> a = all();
            StringJoiner j = new StringJoiner(L);
            for (String cat : CATS) j.add(cat + F + a.stream().filter(e -> e.cat.equals(cat)).count());
            Net.send(p, String.join("|", "idb", "1", j.toString()));
            sendItems(p, CATS.get(0), 0, "");
            return;
        }
        p.openInventory(new Cats().getInventory());
    }

    private void sendItems(Player p, String cat, int page, String query) {
        List<Entry> l = list(cat, query);
        int pages = Math.max(1, (l.size() + MOD_PER_PAGE - 1) / MOD_PER_PAGE);
        page = Math.max(0, Math.min(page, pages - 1));
        StringJoiner j = new StringJoiner(L);
        for (int i = page * MOD_PER_PAGE; i < Math.min(l.size(), (page + 1) * MOD_PER_PAGE); i++) {
            Entry e = l.get(i);
            j.add(String.join(F, c(e.id), c(e.name), c(CaptureService.spec(e.item))));
        }
        Net.send(p, String.join("|", "idb_items", c(cat), String.valueOf(page), String.valueOf(pages), c(query == null ? "" : query), j.toString()));
    }

    public void onMessage(Player p, String text) {
        if (!p.hasPermission("chplay.admin")) return;
        String[] a = text.split("\\|", -1);
        switch (a[0]) {
            case "idb_close" -> modView.remove(p.getUniqueId());
            case "idb_cat" -> {
                int page = 0;
                try { page = Integer.parseInt(a[2]); } catch (RuntimeException ignored) { }
                sendItems(p, a.length > 1 ? a[1] : CATS.get(0), page, a.length > 3 ? a[3] : "");
            }
            case "idb_get" -> {
                int n = 1;
                try { n = Integer.parseInt(a[2]); } catch (RuntimeException ignored) { }
                if (a.length > 1) give(p, a[1], n);
            }
            default -> { }
        }
    }

    // ------------------------------------------------------------------ 상자 창

    final class Cats implements InventoryHolder {
        final Inventory inv;

        Cats() {
            inv = Bukkit.createInventory(this, 27, Text.c("아이템 DB"));
            ItemStack glass = Text.item(Material.GRAY_STAINED_GLASS_PANE, " ", List.of());
            for (int i = 0; i < 27; i++) inv.setItem(i, glass);
            List<Entry> a = all();
            for (int i = 0; i < CATS.size(); i++) {
                String cat = CATS.get(i);
                inv.setItem(10 + i + (i >= 3 ? 1 : 0), Text.item(CAT_ICON[i], "&f" + cat,
                        List.of("&7" + a.stream().filter(e -> e.cat.equals(cat)).count() + "개", "", "&e클릭해서 보기")));
            }
            inv.setItem(22, Text.item(Material.COMPASS, "&e검색", List.of("&7클릭하고 채팅에 이름을 적어요")));
        }

        @Override
        public Inventory getInventory() { return inv; }
    }

    final class Page implements InventoryHolder {
        final Inventory inv;
        final String cat, query;
        final int page;
        final Map<Integer, String> slots = new HashMap<>();

        Page(String cat, String query, int page) {
            this.cat = cat;
            this.query = query == null ? "" : query;
            List<Entry> l = list(cat, this.query);
            int pages = Math.max(1, (l.size() + CHEST_PER_PAGE - 1) / CHEST_PER_PAGE);
            this.page = Math.max(0, Math.min(page, pages - 1));
            String title = this.query.isEmpty() ? cat : "\"" + this.query + "\"";
            inv = Bukkit.createInventory(this, 54, Text.c("아이템 DB · " + title + " (" + (this.page + 1) + "/" + pages + ")"));
            for (int i = 0; i < CHEST_PER_PAGE; i++) {
                int idx = this.page * CHEST_PER_PAGE + i;
                if (idx >= l.size()) break;
                Entry e = l.get(idx);
                ItemStack shown = e.item.clone();
                ItemMeta m = shown.getItemMeta();
                if (m != null) {
                    List<net.kyori.adventure.text.Component> lore = m.hasLore() && m.lore() != null ? new ArrayList<>(m.lore()) : new ArrayList<>();
                    lore.add(Text.c(""));
                    lore.add(Text.c("&e클릭 &f1개 · &e쉬프트+클릭 &f한 묶음"));
                    m.lore(lore);
                    shown.setItemMeta(m);
                }
                inv.setItem(i, shown);
                slots.put(i, e.id);
            }
            ItemStack glass = Text.item(Material.GRAY_STAINED_GLASS_PANE, " ", List.of());
            for (int i = 45; i < 54; i++) inv.setItem(i, glass);
            if (this.page > 0) inv.setItem(45, Text.item(Material.ARROW, "&f이전 페이지", List.of()));
            inv.setItem(48, Text.item(Material.COMPASS, "&e검색", List.of("&7클릭하고 채팅에 이름을 적어요")));
            inv.setItem(49, Text.item(Material.OAK_DOOR, "&f분류로", List.of()));
            if (this.page < pages - 1) inv.setItem(53, Text.item(Material.ARROW, "&f다음 페이지", List.of()));
        }

        @Override
        public Inventory getInventory() { return inv; }
    }

    private void askSearch(Player p) {
        p.closeInventory();
        plugin.chat().ask(p, "&e찾을 아이템 이름을 채팅에 적어요 &7(취소: 취소)", q -> {
            if (q.isBlank()) {
                p.openInventory(new Cats().getInventory());
                return;
            }
            p.openInventory(new Page("", q.trim(), 0).getInventory());
        }, () -> p.openInventory(new Cats().getInventory()));
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        var h = e.getView().getTopInventory().getHolder();
        if (!(h instanceof Cats) && !(h instanceof Page)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p) || !p.hasPermission("chplay.admin")) return;
        int raw = e.getRawSlot();
        if (h instanceof Cats) {
            for (int i = 0; i < CATS.size(); i++)
                if (raw == 10 + i + (i >= 3 ? 1 : 0)) p.openInventory(new Page(CATS.get(i), "", 0).getInventory());
            if (raw == 22) askSearch(p);
            return;
        }
        Page pg = (Page) h;
        if (raw == 45 && pg.page > 0) p.openInventory(new Page(pg.cat, pg.query, pg.page - 1).getInventory());
        else if (raw == 53) p.openInventory(new Page(pg.cat, pg.query, pg.page + 1).getInventory());
        else if (raw == 49) p.openInventory(new Cats().getInventory());
        else if (raw == 48) askSearch(p);
        else if (pg.slots.containsKey(raw)) give(p, pg.slots.get(raw), e.isShiftClick() ? 64 : 1);
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        var h = e.getView().getTopInventory().getHolder();
        if (h instanceof Cats || h instanceof Page) e.setCancelled(true);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        modView.remove(e.getPlayer().getUniqueId());
    }

    // ------------------------------------------------------------------ 명령어

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (!s.hasPermission("chplay.admin")) {
            plugin.msg(s, "&c권한이 없어요.");
            return true;
        }
        if (!(s instanceof Player p)) return true;
        if (a.length > 0) {
            // /아이템DB <검색어> : 바로 검색 (상자 창)
            String q = String.join(" ", a);
            if (Net.modded(p)) {
                open(p);
                sendItems(p, CATS.get(0), 0, q);
            } else p.openInventory(new Page("", q, 0).getInventory());
            return true;
        }
        open(p);
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        return new ArrayList<>();
    }
}
