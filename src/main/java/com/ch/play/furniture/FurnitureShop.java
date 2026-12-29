package com.ch.play.furniture;

import com.ch.play.CHPlay;
import com.ch.play.IA;
import com.ch.play.Net;
import com.ch.play.Text;
import com.ch.play.pal.CaptureService;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

import java.io.File;
import java.lang.reflect.Method;
import java.util.*;

/**
 * 가구 상점 (ItemsAdder 가구를 골드로 사요)
 *  - /가구상점 · 나무꾼 NPC : 모드는 전용 화면(카테고리 · 검색 · 미리보기), 없으면 상자 창
 *  - /가구상점관리 불러오기 <네임스페이스> : 그 팩의 가구를 카테고리 · 가격 자동으로 넣기
 *    추가 <카테고리> <가격> (손에 든 것) · 가격 <아이디> <가격> · 분류 <아이디> <카테고리> · 빼기 <아이디> · 목록
 *  - 인벤토리가 꽉 차면 우편함으로
 *
 *  모드: 서버 → 클라  fs|열기|골드|카테고리들          카테고리: 이름¤개수
 *                     fs_items|카테고리|쪽|쪽수|검색어|목록  목록: id¤이름¤가격¤spec
 *                     fs_gold|골드 · fs_msg|글
 *        클라 → 서버  fs_cat|카테고리|쪽|검색어 · fs_buy|id|개수 · fs_close
 */
public final class FurnitureShop implements Listener, TabExecutor {

    public static final List<String> CATS = List.of("의자", "테이블", "침대", "조명", "수납", "주방", "식물", "장식");
    private static final int MOD_PER_PAGE = 32, CHEST_PER_PAGE = 45;
    private static final String L = "¦", F = "¤";

    record Item(String id, String name, String cat, double price) {}

    private final CHPlay plugin;
    private final File file;
    private final Map<String, Item> items = new LinkedHashMap<>();
    private final Set<UUID> modView = new HashSet<>();

    public FurnitureShop(CHPlay plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "furniture-shop.yml");
        load();
    }

    // ------------------------------------------------------------------ 저장

    public void load() {
        items.clear();
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection s = y.getConfigurationSection("items");
        if (s == null) return;
        for (String k : s.getKeys(false)) {
            ConfigurationSection c = s.getConfigurationSection(k);
            if (c == null) continue;
            String id = c.getString("id", k.replace("__", ":"));
            String cat = c.getString("category", "장식");
            if (!CATS.contains(cat)) cat = "장식";
            items.put(id, new Item(id, c.getString("name", id), cat, c.getDouble("price", 5000)));
        }
    }

    private void save() {
        YamlConfiguration y = new YamlConfiguration();
        for (Item it : items.values()) {
            String q = "items." + it.id.replace(":", "__");
            y.set(q + ".id", it.id);
            y.set(q + ".name", it.name);
            y.set(q + ".category", it.cat);
            y.set(q + ".price", it.price);
        }
        try {
            y.save(file);
        } catch (Exception e) {
            plugin.getLogger().warning("[가구상점] 저장 실패: " + e);
        }
    }

    // ------------------------------------------------------------------ 자동 분류 · 가격

    private static boolean has(String s, String... keys) {
        for (String k : keys) if (s.contains(k)) return true;
        return false;
    }

    static String guessCat(String id, String name) {
        String s = (id + " " + name).toLowerCase(Locale.ROOT);
        if (has(s, "bed", "침대")) return "침대";
        if (has(s, "chair", "stool", "bench", "sofa", "couch", "seat", "armchair", "의자", "소파", "벤치", "스툴")) return "의자";
        if (has(s, "table", "desk", "counter", "테이블", "책상", "탁자")) return "테이블";
        if (has(s, "lamp", "light", "lantern", "candle", "chandelier", "torch", "램프", "조명", "전등", "촛", "랜턴", "샹들리에")) return "조명";
        if (has(s, "shelf", "cabinet", "wardrobe", "drawer", "closet", "bookcase", "bookshelf", "locker", "chest", "crate", "선반", "서랍", "옷장", "책장", "수납", "상자", "캐비닛")) return "수납";
        if (has(s, "kitchen", "fridge", "oven", "stove", "sink", "cup", "plate", "pot", "kettle", "bowl", "mug", "냉장고", "오븐", "싱크", "주방", "컵", "접시", "냄비", "주전자", "그릇")) return "주방";
        if (has(s, "plant", "flower", "tree", "bush", "cactus", "vase", "식물", "꽃", "화분", "나무", "선인장")) return "식물";
        return "장식";
    }

    static double guessPrice(String id, String name, String cat) {
        String s = (id + " " + name).toLowerCase(Locale.ROOT);
        if (cat.equals("침대") || has(s, "wardrobe", "sofa", "couch", "closet", "bookcase", "bookshelf", "fridge", "piano", "large", "big",
                "옷장", "소파", "냉장고", "책장", "피아노", "큰", "대형")) return 15000;
        if (has(s, "cup", "plate", "mug", "candle", "frame", "clock", "book", "flower", "vase", "small", "mini", "bowl",
                "컵", "접시", "촛", "액자", "시계", "책", "꽃", "꽃병", "작은", "미니", "그릇")) return 2000;
        return 5000;
    }

    /** ItemsAdder 에 등록된 가구 아이디 (못 읽으면 그 네임스페이스의 모든 아이템) */
    @SuppressWarnings("unchecked")
    private List<String> furnitureIds(String namespace) {
        List<String> out = new ArrayList<>();
        try {
            Class<?> cf = Class.forName("dev.lone.itemsadder.api.CustomFurniture");
            Method m = cf.getMethod("getNamespacedIdsInRegistry");
            for (Object o : (Collection<Object>) m.invoke(null)) {
                String id = String.valueOf(o);
                if (id.startsWith(namespace + ":")) out.add(id);
            }
        } catch (Throwable ignored) {
        }
        if (!out.isEmpty()) return out;
        try {
            Class<?> ia = Class.forName("dev.lone.itemsadder.api.ItemsAdder");
            Class<?> cs = Class.forName("dev.lone.itemsadder.api.CustomStack");
            Method nsid = cs.getMethod("getNamespacedID");
            for (Object o : (Collection<Object>) ia.getMethod("getAllItems").invoke(null)) {
                String id = (String) nsid.invoke(o);
                if (id.startsWith(namespace + ":")) out.add(id);
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    private String nameOf(String id) {
        ItemStack st = IA.stack(id);
        if (st != null && st.hasItemMeta() && st.getItemMeta().hasDisplayName())
            return Text.plainName(net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer.legacyAmpersand()
                    .serialize(st.getItemMeta().displayName()));
        String s = id.contains(":") ? id.substring(id.indexOf(':') + 1) : id;
        return s.replace('_', ' ');
    }

    // ------------------------------------------------------------------ 조회

    private List<Item> list(String cat, String query) {
        List<Item> out = new ArrayList<>();
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        for (Item it : items.values()) {
            if (!q.isEmpty()) {
                if (it.name.toLowerCase(Locale.ROOT).contains(q) || it.id.toLowerCase(Locale.ROOT).contains(q)) out.add(it);
            } else if (it.cat.equals(cat)) out.add(it);
        }
        return out;
    }

    private ItemStack stack(Item it) {
        ItemStack st = IA.stack(it.id);
        return st == null ? null : st.clone();
    }

    private void buy(Player p, String id, int n) {
        Item it = items.get(id);
        if (it == null) return;
        n = Math.max(1, Math.min(64, n));
        ItemStack st = stack(it);
        if (st == null) {
            tell(p, "&c이 가구를 찾지 못했어요. (ItemsAdder 확인 필요)");
            return;
        }
        double price = it.price * n;
        if (!plugin.economy().withdraw(p, price)) {
            tell(p, "&c골드가 모자라요. &7(" + String.format("%,d", Math.round(price)) + "원)");
            return;
        }
        List<ItemStack> give = new ArrayList<>();
        int left = n;
        while (left > 0) {
            ItemStack s = st.clone();
            int a = Math.min(left, Math.max(1, st.getMaxStackSize()));
            s.setAmount(a);
            give.add(s);
            left -= a;
        }
        com.ch.play.mail.MailService.give(p, "가구 상점 구매", give.toArray(new ItemStack[0]));
        p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_YES, 0.5f, 1.2f);
        tell(p, "&a" + it.name + " ×" + n + " 을(를) 샀어요.");
        if (modView.contains(p.getUniqueId())) Net.send(p, "fs_gold|" + Math.round(plugin.economy().balance(p)));
    }

    private void tell(Player p, String msg) {
        if (modView.contains(p.getUniqueId()) && Net.modded(p)) Net.send(p, "fs_msg|" + c(msg));
        else plugin.msg(p, msg);
    }

    private static String c(String s) {
        if (s == null) return "";
        return s.replace("|", "/").replace(L, " ").replace(F, " ");
    }

    // ------------------------------------------------------------------ 모드 화면

    public void open(Player p) {
        if (items.isEmpty()) {
            plugin.msg(p, "&7아직 가구가 준비되지 않았어요.");
            return;
        }
        if (Net.modded(p)) {
            modView.add(p.getUniqueId());
            StringJoiner j = new StringJoiner(L);
            for (String cat : CATS) j.add(cat + F + list(cat, "").size());
            Net.send(p, String.join("|", "fs", "1", String.valueOf(Math.round(plugin.economy().balance(p))), j.toString()));
            sendItems(p, CATS.get(0), 0, "");
            return;
        }
        p.openInventory(new Cats().getInventory());
    }

    private void sendItems(Player p, String cat, int page, String query) {
        List<Item> l = list(cat, query);
        int pages = Math.max(1, (l.size() + MOD_PER_PAGE - 1) / MOD_PER_PAGE);
        page = Math.max(0, Math.min(page, pages - 1));
        StringJoiner j = new StringJoiner(L);
        for (int i = page * MOD_PER_PAGE; i < Math.min(l.size(), (page + 1) * MOD_PER_PAGE); i++) {
            Item it = l.get(i);
            ItemStack st = stack(it);
            j.add(String.join(F, c(it.id), c(it.name), String.valueOf(Math.round(it.price)),
                    c(CaptureService.spec(st == null ? new ItemStack(Material.BARRIER) : st))));
        }
        Net.send(p, String.join("|", "fs_items", c(cat), String.valueOf(page), String.valueOf(pages), c(query == null ? "" : query), j.toString()));
    }

    public void onMessage(Player p, String text) {
        String[] a = text.split("\\|", -1);
        switch (a[0]) {
            case "fs_close" -> modView.remove(p.getUniqueId());
            case "fs_cat" -> {
                int page = 0;
                try { page = Integer.parseInt(a[2]); } catch (RuntimeException ignored) { }
                sendItems(p, a.length > 1 ? a[1] : CATS.get(0), page, a.length > 3 ? a[3] : "");
            }
            case "fs_buy" -> {
                int n = 1;
                try { n = Integer.parseInt(a[2]); } catch (RuntimeException ignored) { }
                if (a.length > 1) buy(p, a[1], n);
            }
            default -> { }
        }
    }

    // ------------------------------------------------------------------ 상자 창

    private static final Material[] CAT_ICON = {Material.OAK_STAIRS, Material.CRAFTING_TABLE, Material.RED_BED, Material.LANTERN,
            Material.BOOKSHELF, Material.FURNACE, Material.FLOWER_POT, Material.PAINTING};

    final class Cats implements InventoryHolder {
        final Inventory inv;

        Cats() {
            inv = Bukkit.createInventory(this, 27, Text.c("가구 상점"));
            ItemStack glass = Text.item(Material.GRAY_STAINED_GLASS_PANE, " ", List.of());
            for (int i = 0; i < 27; i++) inv.setItem(i, glass);
            for (int i = 0; i < CATS.size(); i++)
                inv.setItem(9 + i + (i >= 4 ? 1 : 0), Text.item(CAT_ICON[i], "&f" + CATS.get(i), List.of("&7" + list(CATS.get(i), "").size() + "종", "", "&e클릭해서 보기")));
        }

        @Override
        public Inventory getInventory() { return inv; }
    }

    final class Page implements InventoryHolder {
        final Inventory inv;
        final String cat;
        final int page;
        final Map<Integer, String> slots = new HashMap<>();

        Page(String cat, int page) {
            this.cat = cat;
            List<Item> l = list(cat, "");
            int pages = Math.max(1, (l.size() + CHEST_PER_PAGE - 1) / CHEST_PER_PAGE);
            this.page = Math.max(0, Math.min(page, pages - 1));
            inv = Bukkit.createInventory(this, 54, Text.c("가구 상점 · " + cat + " (" + (this.page + 1) + "/" + pages + ")"));
            for (int i = 0; i < CHEST_PER_PAGE; i++) {
                int idx = this.page * CHEST_PER_PAGE + i;
                if (idx >= l.size()) break;
                Item it = l.get(idx);
                ItemStack st = stack(it);
                if (st == null) continue;
                ItemStack shown = Text.item(Material.PAPER, "&f" + it.name, List.of(
                        "&6" + String.format("%,d", Math.round(it.price)) + "원", "",
                        "&e클릭 &f1개 사기", "&e쉬프트+클릭 &f8개 사기"));
                var meta = st.getItemMeta();
                meta.displayName(shown.getItemMeta().displayName());
                meta.lore(shown.getItemMeta().lore());
                st.setItemMeta(meta);
                st.setAmount(1);
                inv.setItem(i, st);
                slots.put(i, it.id);
            }
            ItemStack glass = Text.item(Material.GRAY_STAINED_GLASS_PANE, " ", List.of());
            for (int i = 45; i < 54; i++) inv.setItem(i, glass);
            if (this.page > 0) inv.setItem(45, Text.item(Material.ARROW, "&f이전 페이지", List.of()));
            inv.setItem(49, Text.item(Material.OAK_DOOR, "&f카테고리로", List.of()));
            if (this.page < pages - 1) inv.setItem(53, Text.item(Material.ARROW, "&f다음 페이지", List.of()));
        }

        @Override
        public Inventory getInventory() { return inv; }
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        var h = e.getView().getTopInventory().getHolder();
        if (!(h instanceof Cats) && !(h instanceof Page)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p)) return;
        int raw = e.getRawSlot();
        if (h instanceof Cats) {
            for (int i = 0; i < CATS.size(); i++)
                if (raw == 9 + i + (i >= 4 ? 1 : 0)) p.openInventory(new Page(CATS.get(i), 0).getInventory());
            return;
        }
        Page pg = (Page) h;
        if (raw == 45 && pg.page > 0) p.openInventory(new Page(pg.cat, pg.page - 1).getInventory());
        else if (raw == 53) p.openInventory(new Page(pg.cat, pg.page + 1).getInventory());
        else if (raw == 49) p.openInventory(new Cats().getInventory());
        else if (pg.slots.containsKey(raw)) buy(p, pg.slots.get(raw), e.isShiftClick() ? 8 : 1);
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
        if (cmd.getName().equals("가구상점")) {
            if (s instanceof Player p) open(p);
            return true;
        }
        if (!s.hasPermission("chplay.admin")) {
            plugin.msg(s, "&c권한이 없어요.");
            return true;
        }
        String sub = a.length > 0 ? a[0] : "";
        switch (sub) {
            case "불러오기" -> {
                if (a.length < 2) {
                    plugin.msg(s, "&7/가구상점관리 불러오기 <네임스페이스> &8(ItemsAdder 팩 이름)");
                    return true;
                }
                int added = 0;
                for (String id : furnitureIds(a[1])) {
                    if (items.containsKey(id)) continue;
                    String name = nameOf(id);
                    String cat = guessCat(id, name);
                    items.put(id, new Item(id, name, cat, guessPrice(id, name, cat)));
                    added++;
                }
                save();
                plugin.msg(s, added == 0 ? "&c새로 넣은 가구가 없어요. 네임스페이스를 확인해 주세요." : "&a가구 " + added + "개를 넣었어요. &7(/가구상점관리 목록)");
            }
            case "추가" -> {
                if (!(s instanceof Player p) || a.length < 3) {
                    plugin.msg(s, "&7가구를 들고: /가구상점관리 추가 <카테고리> <가격>");
                    return true;
                }
                String id = IA.idOf(p.getInventory().getItemInMainHand());
                if (id == null || !CATS.contains(a[1])) {
                    plugin.msg(s, "&cItemsAdder 가구를 들고, 카테고리는 " + String.join(", ", CATS) + " 중에서 골라 주세요.");
                    return true;
                }
                double price = Double.parseDouble(a[2].replace(",", ""));
                items.put(id, new Item(id, nameOf(id), a[1], price));
                save();
                plugin.msg(s, "&a추가했어요: &f" + nameOf(id) + " &7(" + a[1] + ", " + Math.round(price) + "원)");
            }
            case "가격" -> {
                Item it = a.length > 2 ? items.get(a[1]) : null;
                if (it == null) {
                    plugin.msg(s, "&7/가구상점관리 가격 <아이디> <가격>");
                    return true;
                }
                items.put(it.id, new Item(it.id, it.name, it.cat, Double.parseDouble(a[2].replace(",", ""))));
                save();
                plugin.msg(s, "&a가격을 바꿨어요.");
            }
            case "분류" -> {
                Item it = a.length > 2 ? items.get(a[1]) : null;
                if (it == null || !CATS.contains(a[2])) {
                    plugin.msg(s, "&7/가구상점관리 분류 <아이디> <" + String.join("|", CATS) + ">");
                    return true;
                }
                items.put(it.id, new Item(it.id, it.name, a[2], it.price));
                save();
                plugin.msg(s, "&a분류를 바꿨어요.");
            }
            case "빼기" -> {
                if (a.length < 2 || items.remove(a[1]) == null) {
                    plugin.msg(s, "&7/가구상점관리 빼기 <아이디>");
                    return true;
                }
                save();
                plugin.msg(s, "&a뺐어요.");
            }
            case "목록" -> {
                for (String cat : CATS) {
                    List<Item> l = list(cat, "");
                    plugin.msg(s, "&e" + cat + " &7(" + l.size() + "종)");
                }
                plugin.msg(s, "&7전체 " + items.size() + "종 · 파일: plugins/CH-Play/furniture-shop.yml");
            }
            case "리로드" -> {
                load();
                plugin.msg(s, "&a다시 불러왔어요. (" + items.size() + "종)");
            }
            default -> {
                plugin.msg(s, "&e/가구상점관리 불러오기 <네임스페이스> &7- 팩의 가구를 자동 분류 · 가격으로 넣기");
                plugin.msg(s, "&e/가구상점관리 추가 <카테고리> <가격> &7- 손에 든 가구");
                plugin.msg(s, "&e/가구상점관리 가격 · 분류 · 빼기 · 목록 · 리로드");
            }
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        List<String> out = new ArrayList<>();
        if (!cmd.getName().equals("가구상점관리")) return out;
        if (a.length == 1) out.addAll(List.of("불러오기", "추가", "가격", "분류", "빼기", "목록", "리로드"));
        else if (a.length == 2 && a[0].equals("추가")) out.addAll(CATS);
        else if (a.length == 2 && List.of("가격", "분류", "빼기").contains(a[0])) out.addAll(items.keySet());
        else if (a.length == 3 && a[0].equals("분류")) out.addAll(CATS);
        String last = a.length == 0 ? "" : a[a.length - 1];
        out.removeIf(x -> !x.startsWith(last));
        return out;
    }
}
