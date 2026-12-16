package com.ch.play.pal;

import com.ch.play.CHPlay;
import com.ch.play.Mythic;
import com.ch.play.Text;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.text.SimpleDateFormat;
import java.util.*;
import java.util.function.Consumer;

/**
 * BOX     /펠 : 내 펠 상자 (이름 바꾸기 · 놓아주기)
 * TYPES   /펠관리 : 펠 종류 목록 · 새 펠 · 스피어
 * TYPE    펠 종류 편집: 이름 · 야생 몹 · 일할 때 몹 · 포획 확률 · 작업 레벨 · 아이콘
 * SPHERES 스피어: 등록(손에 든 아이템) · 배율 · 받기 · 삭제
 */
public final class PalGui implements InventoryHolder {

    public enum Page { BOX, TYPES, TYPE, SPHERES }

    public interface Action {
        void run(Player p, ClickType click);
    }

    private final CHPlay plugin;
    private final Page page;
    private final Player viewer;
    private final PalType type;
    private final Inventory inventory;
    private final Map<Integer, Action> actions = new HashMap<>();
    private int pageNo;
    private UUID releaseArmed;
    private UUID selected;
    private long releaseAt;

    public PalGui(CHPlay plugin, Page page, Player viewer, PalType type) {
        this.plugin = plugin;
        this.page = page;
        this.viewer = viewer;
        this.type = type;
        String title = switch (page) {
            case BOX -> "&8펠 보관함";
            case TYPES -> "&8펠 관리";
            case TYPE -> "&8펠 - " + Text.plainName(type.name);
            case SPHERES -> "&8펠 관리 - 스피어";
        };
        this.inventory = Bukkit.createInventory(this, 54, Text.c(title));
        render();
    }

    @Override
    public Inventory getInventory() { return inventory; }
    public Action action(int slot) { return actions.get(slot); }

    public void open(Player p) {
        render();
        p.openInventory(inventory);
    }

    private void go(Player p, PalGui next) {
        Bukkit.getScheduler().runTask(plugin, () -> next.open(p));
    }

    private void ask(Player p, String prompt, Consumer<String> onInput) {
        plugin.chat().ask(p, prompt, onInput, () -> open(p));
    }

    private void set(int slot, ItemStack it, Action a) {
        inventory.setItem(slot, it);
        if (a != null) actions.put(slot, a);
    }

    private void back(int slot, Runnable r) {
        set(slot, Text.item(Material.OAK_DOOR, "&7◀ 뒤로", List.of()), (p, c) -> r.run());
    }

    public void render() {
        inventory.clear();
        actions.clear();
        switch (page) {
            case BOX -> renderBox();
            case TYPES -> renderTypes();
            case TYPE -> renderType();
            case SPHERES -> renderSpheres();
        }
    }

    private ItemStack icon(PalType t) {
        ItemStack it = t != null && t.icon != null ? t.icon.clone() : new ItemStack(Material.NAME_TAG);
        it.setAmount(1);
        return it;
    }

    private static ItemStack named(ItemStack it, String name, List<String> lore) {
        ItemMeta meta = it.getItemMeta();
        meta.displayName(Text.c(name));
        List<Component> l = new ArrayList<>();
        for (String s : lore) l.add(Text.c(s));
        meta.lore(l);
        meta.addItemFlags(ItemFlag.values());
        it.setItemMeta(meta);
        return it;
    }

    // ------------------------------------------------------------------ 펠 상자

    private static final int[] WORK_SLOTS = {5, 6, 7, 14, 15, 16};
    private static final int PER_PAGE = 18; // 27~44

    private void renderBox() {
        UUID me = viewer.getUniqueId();
        PalStorage store = plugin.palStorage();
        List<OwnedPal> pals = store.get(me);
        int cap = store.capacity(me);
        int shown = Math.max(cap + (cap < store.max() ? 1 : 0), pals.size()); // 칸 + 다음에 열 잠긴 칸
        shown = Math.max(shown, Math.min(store.max(), cap + 4));
        int pages = Math.max(1, (shown + PER_PAGE - 1) / PER_PAGE);
        pageNo = Math.max(0, Math.min(pageNo, pages - 1));

        OwnedPal sel = null;
        for (OwnedPal o : pals) if (o.id.equals(selected)) sel = o;
        if (sel == null && !pals.isEmpty()) {
            sel = pals.get(0);
            selected = sel.id;
        }

        ItemStack pane = Text.item(Material.GRAY_STAINED_GLASS_PANE, " ", List.of());
        for (int i = 0; i < 27; i++) inventory.setItem(i, pane);
        ItemStack line = Text.item(Material.BLACK_STAINED_GLASS_PANE, " ", List.of());
        for (int i = 45; i < 54; i++) inventory.setItem(i, line);

        // ---- 위: 고른 펠 정보
        if (sel == null) {
            inventory.setItem(10, Text.item(Material.SNOWBALL, "&7잡은 펠이 없어요", List.of(
                    "&7야생 펠을 보고 &fQ 꾹&7 → 확률 보기",
                    "&fQ 한 번 더&7 → 스피어 던지기, &f우클릭&7 → 취소",
                    "&7체력이 적을수록 잘 잡혀요.")));
        } else {
            OwnedPal pal = sel;
            PalType t = plugin.pals().type(pal.type);
            plugin.stations().fixPal(pal);
            boolean working = pal.station != null && !pal.station.isEmpty() || plugin.expeditions().awayAny(pal.id);
            String name = pal.nick.isEmpty() ? (t == null ? "&c" + pal.type : t.name) : "&f" + pal.nick;
            List<String> il = new ArrayList<>();
            il.add("&7종류: &f" + (t == null ? "&c없어진 종류" : Text.plainName(t.name)));
            il.add("&7희귀도: " + (t == null ? "&7?" : t.rarityText()));
            il.add("");
            il.add("&e클릭: 이름 바꾸기");
            ItemStack big = icon(t);
            big = named(big, name, il);
            ItemMeta bm = big.getItemMeta();
            bm.setEnchantmentGlintOverride(true);
            big.setItemMeta(bm);
            set(10, big, (p, c) -> ask(p, "&f새 이름을 입력하세요. &7(- = 원래 이름)", text -> {
                pal.nick = text.trim().equals("-") ? "" : text.trim();
                plugin.palStorage().save(p.getUniqueId());
            }));

            int r = t == null ? 1 : Math.max(1, Math.min(6, t.rarity));
            Material[] rm = {Material.WHITE_DYE, Material.WHITE_DYE, Material.LIME_DYE, Material.LIGHT_BLUE_DYE, Material.BLUE_DYE, Material.PURPLE_DYE, Material.ORANGE_DYE};
            inventory.setItem(1, Text.item(rm[r], t == null ? "&7?" : t.rarityText(), List.of("&7희귀도")));
            inventory.setItem(2, Text.item(Material.NAME_TAG, name, t != null && !t.ranch.isEmpty()
                    ? List.of("&7" + Text.plainName(t.name), "&6목장 펠! &7생산품: &f" + t.ranchText())
                    : List.of("&7" + (t == null ? pal.type : Text.plainName(t.name)))));

            String desc = t == null || t.description == null || t.description.isEmpty() ? "&8설명이 없어요." : "&6" + t.description;
            SimpleDateFormat df = new SimpleDateFormat("yyyy/MM/dd HH:mm:ss");
            inventory.setItem(19, Text.item(Material.PAPER, desc, List.of("&7포획일: &f" + df.format(new Date(pal.caughtAt)))));

            double hg = plugin.stations().hungerOf(pal);
            inventory.setItem(20, Text.item(Material.BREAD, "&e배고픔 " + com.ch.play.station.StationService.bar((int) hg) + " &f" + (int) Math.ceil(hg) + "/100",
                    List.of(plugin.expeditions().awayAny(pal.id) ? "&6원정 중" : working ? "&a일하는 중: &f" + plugin.stations().stationName(pal.station) : "&7쉬는 중 &8(작업장을 우클릭해서 배치)",
                            "&bLv." + pal.level + " &7· 배고픔 &f" + Text.money(plugin.palStorage().hungerCut(pal.level)) + "% &7덜 줄어요",
                            plugin.fatigue().text(pal) + "&7/100" + (pal.sleeping ? " &9zZ 자는 중" : ""),
                            "&7먹이: " + com.ch.play.station.Materials.FEED_COLOR[plugin.food().needTier(t, pal)]
                                    + com.ch.play.station.Materials.FEED_NAME[plugin.food().needTier(t, pal)] + " 펠먹이 &7이상 &8(요리는 다 먹어요)")));

            List<String> tl = new ArrayList<>(plugin.traits().lore(pal));
            long cookLeft = plugin.cooking().buffLeft(pal.id);
            if (cookLeft > 0) {
                tl.add("");
                tl.add("&6요리 효과: 작업 속도 &a×" + Text.money(plugin.cooking().buff(pal.id)) + " &7(" + Text.time(cookLeft) + ")");
            }
            inventory.setItem(12, Text.item(pal.traits.isEmpty() ? Material.GRAY_DYE : Material.NETHER_STAR, "&d특성", tl));

            if (t != null) inventory.setItem(11, Text.item(Material.ENDER_EYE, "&d필요 스피어", List.of(
                    "&f" + plugin.pals().sphereNameForTier(t.requiredTier()) + " 이상 &8(등급 " + t.requiredTier() + ")")));

            if (t != null && t.mount) {
                int sp = plugin.mounts().speedOf(viewer.getUniqueId(), pal);
                set(21, Text.item(Material.SADDLE, "&a탑승하기", List.of(
                        "&7탑승 속도: &f" + sp + " &8/ 100",
                        "&7WASD 이동 · 스페이스 점프 · 웅크리면 내려요",
                        working ? "&c일하는 펠은 탈 수 없어요." : "&e클릭: 소환해서 타기")), (p, c) -> {
                    p.closeInventory();
                    plugin.mounts().ride(p, pal);
                });
            }

            boolean walk = plugin.companions().walking(viewer.getUniqueId(), pal.id);
            set(23, Text.item(walk ? Material.LEAD : Material.BONE, walk ? "&d산책 끝내기" : "&d함께 산책하기", List.of(
                    "&7친밀도: " + CompanionService.hearts(pal),
                    "&7같이 걸으면 친해지고, 가끔 뭔가 주워 와요.",
                    "&7친밀도 1레벨마다 작업 속도 &a+" + Text.money(plugin.getConfig().getDouble("companion.work-per-level", 2)) + "%",
                    "", working ? "&c일하는 펠은 산책할 수 없어요." : walk ? "&e클릭: 보관함으로 돌려보내기" : "&e클릭: 불러내기")), (p, c) -> {
                p.closeInventory();
                plugin.companions().toggle(p, pal);
            });

            boolean armed = pal.id.equals(releaseArmed) && System.currentTimeMillis() - releaseAt < 3000;
            set(22, Text.item(Material.BARRIER, armed ? "&c&l한 번 더 누르면 놓아줘요" : "&c놓아주기",
                    List.of(working ? "&7일하는 펠은 작업장에서 먼저 빼 주세요." : "&7쉬프트+우클릭 두 번")), (p, c) -> {
                if (c != ClickType.SHIFT_RIGHT) return;
                if (working) {
                    plugin.msg(p, "&c일하는 펠은 놓아줄 수 없어요. 작업장에서 먼저 빼 주세요.");
                    return;
                }
                if (pal.id.equals(releaseArmed) && System.currentTimeMillis() - releaseAt < 3000) {
                    if (plugin.companions().walking(p.getUniqueId(), pal.id)) plugin.companions().dismiss(p.getUniqueId(), false);
                    pals.remove(pal);
                    plugin.palStorage().save(p.getUniqueId());
                    plugin.msg(p, "&7" + Text.plainName(name) + " 을(를) 놓아줬어요.");
                    releaseArmed = null;
                    selected = null;
                } else {
                    releaseArmed = pal.id;
                    releaseAt = System.currentTimeMillis();
                }
                render();
            });

            // 오른쪽: 작업 레벨
            WorkType[] all = WorkType.values();
            for (int i = 0; i < all.length && i < WORK_SLOTS.length; i++) {
                WorkType w = all[i];
                int lv = t == null ? 0 : t.works.getOrDefault(w, 0);
                ItemStack it = Text.item(lv > 0 ? w.icon : Material.LIGHT_GRAY_DYE, (lv > 0 ? "&f" : "&8") + w.korean + (lv > 0 ? "  &eLv " + lv : ""),
                        List.of(lv > 0 ? "&7" + w.korean + " 작업장에서 일할 수 있어요." : "&8이 작업은 못 해요."));
                it.setAmount(Math.max(1, lv));
                inventory.setItem(WORK_SLOTS[i], it);
            }
        }

        // ---- 아래: 보관함 칸
        int firstLocked = cap;
        for (int i = 0; i < PER_PAGE; i++) {
            int idx = pageNo * PER_PAGE + i;
            int slot = 27 + i;
            if (idx < pals.size()) {
                OwnedPal pal = pals.get(idx);
                PalType t = plugin.pals().type(pal.type);
                String name = pal.nick.isEmpty() ? (t == null ? "&c" + pal.type : t.name) : "&f" + pal.nick;
                boolean working = pal.station != null && !pal.station.isEmpty() || plugin.expeditions().awayAny(pal.id);
                String tt = plugin.traits().text(pal);
                ItemStack it = named(icon(t), name, List.of(
                        "&7" + (t == null ? "?" : t.rarityText()) + (working ? " &a· 일하는 중" : ""),
                        tt.isEmpty() ? "&8특성 없음" : tt,
                        "", "&e클릭: 정보 보기"));
                if (pal.id.equals(selected)) {
                    ItemMeta m = it.getItemMeta();
                    m.setEnchantmentGlintOverride(true);
                    it.setItemMeta(m);
                }
                set(slot, it, (p, c) -> {
                    selected = pal.id;
                    render();
                });
            } else if (idx < cap) {
                inventory.setItem(slot, Text.item(Material.LIGHT_GRAY_STAINED_GLASS_PANE, "&7빈 칸", List.of()));
            } else if (idx < store.max()) {
                int n = idx - store.base(); // 몇 번째로 늘리는 칸인지
                double price = store.price(n);
                boolean next = idx == firstLocked;
                set(slot, Text.item(Material.IRON_BARS, "&7잠긴 칸", List.of(
                        "&6" + Text.money(price) + " 골드",
                        "", next ? "&e클릭: 골드로 열기" : "&8앞 칸부터 열 수 있어요")), next ? (p, c) -> buySlot(p, n, price) : null);
            }
        }
        if (pageNo > 0) set(45, Text.item(Material.ARROW, "&7◀ 이전", List.of()), (p, c) -> { pageNo--; render(); });
        if (pageNo < pages - 1) set(53, Text.item(Material.ARROW, "&7다음 ▶", List.of()), (p, c) -> { pageNo++; render(); });
        inventory.setItem(49, Text.item(Material.CHEST, "&f펠 보관함 &e" + pals.size() + "/" + cap, List.of(
                "&7최대 " + store.max() + "칸까지 골드로 늘릴 수 있어요.",
                "&7가득 차면 펠을 잡을 수 없어요.")));
    }

    private void buySlot(Player p, int n, double price) {
        PalStorage store = plugin.palStorage();
        if (store.capacity(p.getUniqueId()) >= store.max()) return;
        if (store.extra(p.getUniqueId()) != n) return;
        if (price > 0) {
            if (!plugin.economy().ok()) {
                plugin.msg(p, "&c경제 플러그인(Vault)이 없어요.");
                return;
            }
            if (plugin.economy().balance(p) < price || !plugin.economy().withdraw(p, price)) {
                plugin.msg(p, "&c골드가 부족해요. &7(" + Text.money(price) + " 골드)");
                return;
            }
        }
        store.addSlot(p.getUniqueId());
        p.playSound(p.getLocation(), org.bukkit.Sound.BLOCK_CHEST_OPEN, 0.6f, 1.2f);
        plugin.msg(p, "&a펠 보관함 칸을 늘렸어요. &7(" + store.capacity(p.getUniqueId()) + "칸)");
        render();
    }

    // ------------------------------------------------------------------ 펠 종류 목록

    private void renderTypes() {
        List<PalType> list = new ArrayList<>(plugin.pals().types().values());
        for (int i = 0; i < Math.min(45, list.size()); i++) {
            PalType t = list.get(i);
            boolean ok = !t.mobs().isEmpty();
            for (String m : t.mobs()) if (!Mythic.exists(m)) ok = false;
            set(i, named(icon(t), "&f" + t.name, List.of(
                    "&8ID: " + t.id,
                    "&7야생 몹: &f" + (t.mob.isEmpty() ? "&c없음" : t.mob + (ok ? "" : " &c(MythicMobs 에 없음)")),
                    "&7작업: &f" + t.worksText(),
                    "&7기본 포획 확률: &f" + Text.money(t.capture) + "%",
                    "&7필요 스피어: &f" + plugin.pals().sphereNameForTier(t.requiredTier()) + " 이상 &8(등급 " + t.requiredTier() + ")",
                    "",
                    "&e클릭: 편집")), (p, c) -> go(p, new PalGui(plugin, Page.TYPE, p, t)));
        }
        set(46, Text.item(Material.EGG, "&a새 펠", List.of("&7클릭 후 채팅에 펠 이름 입력", "&7그다음 야생 펠 몹을 우클릭해서 연결")),
                (p, c) -> ask(p, "&f새 펠 이름을 입력하세요. &7(예: 꿀꿀이)", text -> {
                    String id = text.trim().replaceAll("[.\\s:'\"&]+", "_");
                    if (id.isEmpty()) return;
                    String base = id;
                    int n = 2;
                    while (plugin.pals().types().containsKey(id)) id = base + "_" + n++;
                    PalType t = new PalType(id);
                    t.name = "&f" + text.trim();
                    plugin.pals().types().put(id, t);
                    plugin.pals().saveTypes();
                    plugin.msg(p, "&a펠을 만들었어요. &e야생 펠 몹을 우클릭하세요. &7(30초)");
                    Bukkit.getScheduler().runTask(plugin, () -> {
                        p.closeInventory();
                        plugin.palListener().startLink(p, ent -> linkWild(p, t, ent));
                    });
                }));
        set(48, Text.item(Material.SNOWBALL, "&b스피어 관리", List.of("&7스피어 " + plugin.pals().spheres().size() + "종", "", "&e클릭: 열기")),
                (p, c) -> go(p, new PalGui(plugin, Page.SPHERES, p, null)));
        inventory.setItem(50, Text.item(Material.KNOWLEDGE_BOOK, "&7사용법", List.of(
                "&f1. &7MythicMobs 로 야생 펠 몹을 만들어 소환",
                "&f2. &7새 펠 → 이름 → 그 몹 우클릭",
                "&f3. &7작업 레벨 · 포획 확률 · 아이콘 설정",
                "",
                "&7확률 = 기본 × 스피어 배율 × (1 + 2 × 잃은 체력 비율)",
                "&7체력이 거의 없으면 3배")));
    }

    private void linkWild(Player p, PalType t, Entity ent) {
        String mythic = Mythic.type(ent);
        if (mythic == null) {
            plugin.msg(p, "&cMythicMobs 몹이 아니에요.");
            return;
        }
        boolean has = false;
        for (String m : t.mobs()) if (m.equalsIgnoreCase(mythic)) has = true;
        if (!has) t.mob = t.mob.isBlank() ? mythic : t.mob + "," + mythic; // 색 변형은 여러 개 연결
        plugin.pals().saveTypes();
        plugin.msg(p, "&a야생 몹 연결: &f" + mythic);
        new PalGui(plugin, Page.TYPE, p, t).open(p);
    }

    // ------------------------------------------------------------------ 펠 종류 편집

    private void renderType() {
        PalType t = type;
        set(11, Text.item(t.mount ? Material.SADDLE : Material.LEAD, t.mount ? "&a탑승 가능" : "&7탑승 불가", List.of(
                "&7켜면 펠 보관함에 [탑승하기] 버튼이 생겨요.",
                "&7탑승 속도는 잡을 때 희귀도 하한선 ~ 100 사이 무작위", "", "&e클릭: 켜기 · 끄기")), (p, c) -> {
            t.mount = !t.mount;
            plugin.pals().saveTypes();
            render();
        });
        set(13, Text.item(Material.ARMOR_STAND, "&e탑승할 때 몹 &f" + (t.mountMob.isEmpty() ? "&8(일할 때 몹과 같음: " + t.workMob() + ")" : t.mountMob), List.of(
                "&7MythicMobs 몹 이름. 야생 AI 가 없는 몹이 좋아요.", "", "&e클릭: 입력 (- = 일할 때 몹과 같게)")), (p, c) ->
                ask(p, "&f탑승할 때 소환할 MythicMobs 몹 이름을 입력하세요. &7(- = 일할 때 몹)", text -> {
                    t.mountMob = text.trim().equals("-") ? "" : text.trim();
                    plugin.pals().saveTypes();
                }));
        set(15, Text.item(Material.OAK_STAIRS, "&e좌석 높이 &f" + Text.money(t.seatHeight) + "칸", List.of(
                "&7몹 발밑에서 플레이어가 앉는 높이", "&8예: 들소 1.6 · 코끼리 2.6 · 기린 2.2", "", "&e클릭: 입력")), (p, c) ->
                ask(p, "&f좌석 높이를 입력하세요. &7(블록, 예: 1.6)", text -> {
                    t.seatHeight = Math.max(0.1, Math.min(8, Double.parseDouble(text.trim())));
                    plugin.pals().saveTypes();
                }));
        set(10, Text.item(Material.NAME_TAG, "&e이름 &f" + t.name, List.of("", "&e클릭: 바꾸기 (& 색코드)")),
                (p, c) -> ask(p, "&f이름을 입력하세요.", text -> {
                    t.name = text.contains("&") ? text : "&f" + text;
                    plugin.pals().saveTypes();
                }));
        set(12, Text.item(Material.ZOMBIE_SPAWN_EGG, "&e야생 몹 &f" + (t.mob.isEmpty() ? "&c없음" : t.mob), List.of(
                        "&7이 MythicMobs 몹을 스피어로 잡을 수 있어요.", "&8여러 개면 쉼표로 (색 변형)", "",
                        "&e좌클릭: 몹을 직접 우클릭해서 연결", "&e우클릭: 채팅으로 몹 이름 입력")),
                (p, c) -> {
                    if (c.isRightClick()) {
                        ask(p, "&fMythicMobs 몹 내부 이름을 입력하세요. &7(색 변형 등 여러 개는 쉼표로)", text -> {
                            t.mob = text.trim();
                            plugin.pals().saveTypes();
                        });
                        return;
                    }
                    p.closeInventory();
                    plugin.msg(p, "&e야생 펠 몹을 우클릭하세요. &7(30초)");
                    plugin.palListener().startLink(p, ent -> linkWild(p, t, ent));
                });
        set(14, Text.item(Material.ARMOR_STAND, "&e일할 때 몹 &f" + (t.workMob.isEmpty() ? "&7야생 몹과 같음" : t.workMob), List.of(
                        "&7거주구역에서 일할 때 소환할 MythicMobs 몹", "&8(야생과 다른 AI·모델을 쓰고 싶을 때)", "",
                        "&e클릭: 입력 (- = 야생 몹과 같음)")),
                (p, c) -> ask(p, "&f일할 때 쓸 MythicMobs 몹 이름을 입력하세요. &7(- = 같음)", text -> {
                    t.workMob = text.trim().equals("-") ? "" : text.trim();
                    plugin.pals().saveTypes();
                }));
        set(16, Text.item(Material.SNOWBALL, "&e기본 포획 확률 &f" + Text.money(t.capture) + "%", List.of(
                        "&7체력이 꽉 찼을 때 · 기본 스피어 기준", "&7체력이 거의 없으면 3배", "", "&e클릭: 입력")),
                (p, c) -> ask(p, "&f기본 포획 확률(%)을 입력하세요.", text -> {
                    t.capture = Math.max(0, Math.min(100, Double.parseDouble(text.replace("%", "").trim())));
                    plugin.pals().saveTypes();
                }));

        int slot = 28;
        for (WorkType w : WorkType.values()) {
            int lv = t.works.getOrDefault(w, 0);
            ItemStack it = Text.item(lv > 0 ? w.icon : Material.GRAY_DYE, (lv > 0 ? "&a" : "&7") + w.korean + " " + (lv > 0 ? lv + "레벨" : "없음"), List.of(
                    "&7레벨이 높을수록 작업이 빨라요 (최대 10)", "",
                    "&e좌클릭: +1  &e우클릭: -1", "&e쉬프트+클릭: 채팅으로 입력"));
            it.setAmount(Math.max(1, lv));
            set(slot++, it, (p, c) -> {
                int cur = t.works.getOrDefault(w, 0);
                if (c.isShiftClick()) {
                    ask(p, "&f" + w.korean + " 레벨을 입력하세요. &7(0~10, 0 = 없음)", text -> {
                        setWork(t, w, Integer.parseInt(text.trim()));
                        plugin.pals().saveTypes();
                    });
                    return;
                }
                setWork(t, w, cur + (c.isRightClick() ? -1 : 1));
                plugin.pals().saveTypes();
                render();
            });
        }

        ItemStack rar = Text.item(Material.AMETHYST_SHARD, "&e희귀도 " + t.rarityText(), List.of(
                "&7펠 보관함에 보여요.", "&8일반 · 고급 · 희귀 · 레어 · 에픽 · 전설", "", "&e좌클릭: 올리기  &e우클릭: 내리기"));
        rar.setAmount(Math.max(1, t.rarity));
        set(20, rar, (p, c) -> {
            t.rarity = Math.max(1, Math.min(6, t.rarity + (c.isRightClick() ? -1 : 1)));
            plugin.pals().saveTypes();
            render();
        });
        set(24, Text.item(Material.WRITABLE_BOOK, "&e설명", List.of(
                t.description == null || t.description.isEmpty() ? "&8없음" : "&6" + t.description, "", "&e클릭: 입력 (- = 지우기)")),
                (p, c) -> ask(p, "&f펠 설명을 입력하세요. &7(예: 귀엽습니다.  - = 지우기)", text -> {
                    t.description = text.trim().equals("-") ? "" : text.trim();
                    plugin.pals().saveTypes();
                }));

        int need = t.requiredTier();
        ItemStack gb = Text.item(Material.ENDER_EYE, "&d필요 스피어 등급 &f" + need + (t.grade == 0 ? " &7(자동)" : ""), List.of(
                "&7이 등급 이상의 스피어로만 잡을 수 있어요.",
                "&7지금: &f" + plugin.pals().sphereNameForTier(need) + " 이상",
                "",
                "&7자동 = 가장 높은 작업 레벨로",
                "&8 1~2 → 1, 3~4 → 2, 5~6 → 3, 7~8 → 4, 9~10 → 5",
                "",
                "&e좌클릭: +1  &e우클릭: -1 &8(0 = 자동)"));
        gb.setAmount(need);
        set(22, gb, (p, c) -> {
            t.grade = Math.max(0, Math.min(5, t.grade + (c.isRightClick() ? -1 : 1)));
            plugin.pals().saveTypes();
            render();
        });

        ItemStack ic = icon(t);
        set(40, named(ic, "&e펠 아이콘 &7(" + (t.icon == null ? "없음" : "설정됨") + ")", List.of(
                "&7펠 상자 · 포획 확률 창에 보여요.", "",
                "&e아이템을 커서에 들고 클릭: 그 아이템으로",
                "&e그냥 클릭: 손에 든 아이템으로",
                "&c쉬프트+우클릭: 아이콘 없애기")), (p, c) -> {
            if (c == ClickType.SHIFT_RIGHT) {
                t.icon = null;
                plugin.pals().saveTypes();
                render();
                return;
            }
            ItemStack cursor = p.getItemOnCursor();
            if (cursor == null || cursor.getType().isAir()) cursor = p.getInventory().getItemInMainHand();
            if (cursor == null || cursor.getType().isAir()) {
                plugin.msg(p, "&c아이콘으로 쓸 아이템을 손에 들거나 커서에 들고 클릭하세요.");
                return;
            }
            ItemStack copy = cursor.clone();
            copy.setAmount(1);
            t.icon = copy;
            plugin.pals().saveTypes();
            render();
        });

        set(53, Text.item(Material.BARRIER, "&c펠 종류 삭제", List.of("&7쉬프트+우클릭으로 삭제", "&8이미 잡은 펠은 '없어진 종류'로 남아요")), (p, c) -> {
            if (c != ClickType.SHIFT_RIGHT) return;
            plugin.pals().types().remove(t.id);
            plugin.pals().saveTypes();
            go(p, new PalGui(plugin, Page.TYPES, p, null));
        });
        back(45, () -> go(viewer, new PalGui(plugin, Page.TYPES, viewer, null)));
    }

    private static void setWork(PalType t, WorkType w, int lv) {
        lv = Math.max(0, Math.min(10, lv));
        if (lv == 0) t.works.remove(w);
        else t.works.put(w, lv);
    }

    // ------------------------------------------------------------------ 스피어

    private void renderSpheres() {
        int i = 0;
        for (PalRegistry.Sphere s : new ArrayList<>(plugin.pals().spheres().values())) {
            if (i >= 45) break;
            ItemStack it = s.item.clone();
            it.setAmount(1);
            set(i++, named(it, "&f" + s.id + " &7등급 " + s.tier + " · ×" + Text.money(s.power), List.of(
                    "&7등급 &f" + s.tier + " &7(이 등급 이하 펠을 잡아요)",
                    "&7포획 확률 배율 ×" + Text.money(s.power), "",
                    "&e좌클릭: 배율·등급 입력", "&e우클릭: 16개 받기",
                    "&e쉬프트+좌클릭: 손에 든 아이템으로 아이콘 바꾸기", "&c쉬프트+우클릭: 삭제")), (p, c) -> {
                if (c == ClickType.SHIFT_LEFT) {
                    ItemStack hand = p.getInventory().getItemInMainHand();
                    if (hand.getType().isAir()) {
                        plugin.msg(p, "&c모양으로 쓸 아이템을 손에 들어 주세요.");
                        return;
                    }
                    plugin.pals().setSphereLook(s, hand);
                    plugin.msg(p, "&a" + s.id + " 아이콘을 바꿨어요. &7(이름 · 설명은 그대로, 가진 스피어도 바뀌어요)");
                    render();
                } else if (c == ClickType.SHIFT_RIGHT) {
                    plugin.pals().spheres().remove(s.id);
                    plugin.pals().saveSpheres();
                    render();
                } else if (c.isRightClick()) {
                    p.getInventory().addItem(plugin.pals().sphereItem(s, 16));
                } else {
                    ask(p, "&f" + s.id + " &f<배율> [등급] 을 입력하세요. &7(예: 1.5 2)", text -> {
                        String[] a = text.trim().split("\\s+");
                        s.power = Math.max(0, Double.parseDouble(a[0]));
                        if (a.length > 1) s.tier = Math.max(1, Math.min(5, Integer.parseInt(a[1])));
                        plugin.pals().saveSpheres();
                    });
                }
            });
        }
        set(49, Text.item(Material.HOPPER, "&a손에 든 아이템을 스피어로 등록", List.of(
                "&7클릭 후 채팅에 &f<이름> <배율>", "&8예: 단단한 펠 스피어 1.5", "&8같은 이름이면 모양·배율을 바꿔요")), (p, c) -> {
            ItemStack hand = p.getInventory().getItemInMainHand();
            if (hand.getType().isAir()) {
                plugin.msg(p, "&c스피어로 쓸 아이템을 손에 들고 클릭하세요.");
                return;
            }
            ItemStack proto = hand.clone();
            proto.setAmount(1);
            ask(p, "&f<이름> <배율> 을 입력하세요. &7(예: 단단한 펠 스피어 1.5)", text -> {
                // 마지막 숫자 = 배율, 앞은 이름 (띄어쓰기 가능, ID 는 띄어쓰기 빼고)
                String t = text.trim();
                int sp = t.lastIndexOf(' ');
                double power = 1;
                String name = t;
                if (sp > 0) {
                    try {
                        power = Double.parseDouble(t.substring(sp + 1));
                        name = t.substring(0, sp).trim();
                    } catch (NumberFormatException ignored) {
                    }
                }
                String id = name.replaceAll("\\s+", "");
                PalRegistry.Sphere prev = plugin.pals().spheres().get(id);
                PalRegistry.Sphere ns = new PalRegistry.Sphere(id, proto, power);
                ns.tier = prev != null ? prev.tier : 1;
                plugin.pals().spheres().put(id, ns);
                plugin.pals().saveSpheres();
                plugin.msg(p, "&a스피어 등록: &f" + id + " ×" + Text.money(power));
            });
        });
        back(45, () -> go(viewer, new PalGui(plugin, Page.TYPES, viewer, null)));
    }
}
