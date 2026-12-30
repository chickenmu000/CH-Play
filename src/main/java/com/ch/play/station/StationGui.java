package com.ch.play.station;

import com.ch.play.CHPlay;
import com.ch.play.Text;
import com.ch.play.pal.OwnedPal;
import com.ch.play.pal.PalType;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.*;
import java.util.function.BiConsumer;

/**
 * 작업장 창 (작업장 우클릭)
 *   MAIN: 정보 · 펠 칸 (클릭: 배치 / 빼기) · 보관함 5칸 (클릭: 받기) · 모두 받기
 *   PICK: 내 펠 중 배치할 수 있는 펠 고르기
 */
public final class StationGui implements InventoryHolder, StationMenu {

    public enum Page { MAIN, PICK, RECIPE }

    private static final int INFO = 4;
    private static final int[] PAL_SLOTS = {11, 12, 13, 14, 15};
    // 일반 작업장 (27칸)
    private static final int STORE_LABEL = 18;
    private static final int[] STORE_SLOTS = {20, 21, 22, 23, 24};
    private static final int TAKE_ALL = 26;
    // 제작대 (45칸): 레시피 22, 재료 27~35, 보관함 36(라벨) 38~42, 모두 받기 44
    private static final int C_RECIPE = 22;
    private static final int C_INPUT = 27;
    private static final int C_STORE_LABEL = 36;
    private static final int[] C_STORE_SLOTS = {38, 39, 40, 41, 42};
    private static final int C_TAKE_ALL = 44;

    private final CHPlay plugin;
    private final Station station;
    private final Player viewer;
    private final Page page;
    private final Inventory inventory;
    private final Map<Integer, BiConsumer<Player, ClickType>> actions = new HashMap<>();

    public StationGui(CHPlay plugin, Station station, Player viewer, Page page) {
        this.plugin = plugin;
        this.station = station;
        this.viewer = viewer;
        this.page = page;
        StationType t = plugin.stationTypes().type(station.typeId);
        String name = t == null ? "작업장" : Text.plainName(t.name);
        int size = page != Page.MAIN ? 54 : isCraft(t) ? 45 : 27;
        String title = switch (page) {
            case MAIN -> "&8" + name;
            case PICK -> "&8펠 배치 - " + name;
            case RECIPE -> "&8레시피 고르기 - " + name;
        };
        this.inventory = Bukkit.createInventory(this, size, Text.c(title));
        render();
    }

    @Override
    public Inventory getInventory() { return inventory; }
    public Station station() { return station; }

    public void open(Player p) {
        render();
        p.openInventory(inventory);
    }

    /** 1초마다 (진행률) */
    public void refresh() {
        if (page == Page.MAIN) render();
    }

    @Override
    public void click(Player p, int slot, ClickType click) {
        BiConsumer<Player, ClickType> a = actions.get(slot);
        if (a != null) a.accept(p, click);
    }

    private void set(int slot, ItemStack it, BiConsumer<Player, ClickType> a) {
        inventory.setItem(slot, it);
        if (a != null) actions.put(slot, a);
    }

    private void go(Player p, Page next) {
        Bukkit.getScheduler().runTask(plugin, () -> new StationGui(plugin, station, p, next).open(p));
    }

    private boolean alive() {
        return plugin.stations().get(station.key) == station;
    }

    private void render() {
        inventory.clear();
        actions.clear();
        if (!alive()) {
            inventory.setItem(13, Text.item(Material.BARRIER, "&c없어진 작업장이에요", List.of()));
            return;
        }
        if (page == Page.MAIN) renderMain();
        else if (page == Page.PICK) renderPick();
        else renderRecipes();
    }

    private static ItemStack withLore(ItemStack base, String name, List<String> lore) {
        ItemStack it = base.clone();
        ItemMeta meta = it.getItemMeta();
        if (name != null) meta.displayName(Text.c(name));
        List<Component> l = new ArrayList<>();
        if (name == null && meta.lore() != null) l.addAll(meta.lore());
        for (String s : lore) l.add(Text.c(s));
        meta.lore(l);
        meta.addItemFlags(ItemFlag.values());
        it.setItemMeta(meta);
        return it;
    }

    private static boolean isCraft(StationType t) {
        return t != null && t.work == com.ch.play.pal.WorkType.CRAFT;
    }

    @Override
    public ItemStack shiftIn(Player p, ItemStack item) {
        StationType t = plugin.stationTypes().type(station.typeId);
        if (page != Page.MAIN || !isCraft(t) || !alive()) return item;
        ItemStack rest = plugin.stations().putInput(station, item);
        render();
        return rest;
    }

    private ItemStack palIcon(String type) {
        PalType pt = plugin.pals().type(type);
        ItemStack it = pt != null && pt.icon != null ? pt.icon.clone() : new ItemStack(Material.NAME_TAG);
        it.setAmount(1);
        return it;
    }

    // ------------------------------------------------------------------ MAIN

    private void renderMain() {
        StationService svc = plugin.stations();
        StationType t = plugin.stationTypes().type(station.typeId);
        if (t == null) {
            inventory.setItem(INFO, Text.item(Material.BARRIER, "&c없어진 작업장 종류예요", List.of("&7부수면 펠이 돌아와요.")));
            return;
        }
        boolean craft = isCraft(t);
        for (int i = 0; i < inventory.getSize(); i++) inventory.setItem(i, Text.item(Material.BROWN_STAINED_GLASS_PANE, " ", List.of()));

        List<String> info = new ArrayList<>();
        info.add("&7" + StationType.tierName(t.tier) + " " + t.work.korean + " 작업장");
        info.add("&7배치할 수 있는 펠: &f" + t.work.korean + " " + t.level + "레벨 이상");
        info.add("&7펠: &f" + station.workers.size() + "/" + t.slots);
        info.add("&7속도: &f×" + Text.money(station.rate()) + (station.active() || plugin.stations().awayFull() ? "" : " &8(근처에 아무도 없어서 느려요)"));
        info.add("&7" + svc.status(station, t));
        if (craft) {
            info.add("&7재료를 넣어 두면 펠이 계속 만들어요.");
        } else {
            info.add("&7" + t.seconds() + "초마다 생산 &8(속도 ×1 기준)");
            info.add("");
            info.add("&7생산품:");
            if (t.work == com.ch.play.pal.WorkType.RANCH) {
                info.add("&8- &f펠마다 달라요");
                java.util.Set<String> seen = new java.util.LinkedHashSet<>();
                for (Station.Worker w : station.workers) {
                    PalType pt = plugin.pals().type(w.type());
                    if (pt != null && seen.add(pt.id)) info.add("&8  · " + Text.plainName(pt.name) + ": &f" + pt.ranchText());
                }
            } else if (plugin.stations().customFish(t)) {
                info.add("&8- &b물고기 &7(등록한 물고기 중 랜덤)");
            } else {
                for (StationType.Product pr : t.products) {
                    info.add("&8- &f" + itemName(pr.item) + " ×" + pr.item.getAmount() + " &7" + Text.money(pr.chance) + "%");
                }
                if (t.products.isEmpty()) info.add("&8- 없음");
            }
        }
        if (station.hungry()) info.add("&c배고파서 쉬는 펠이 있어요. 음식통을 채워 주세요.");
        inventory.setItem(INFO, t.icon(t.name, info));

        for (int i = 0; i < PAL_SLOTS.length; i++) {
            int slot = PAL_SLOTS[i];
            if (i < station.workers.size()) {
                Station.Worker w = station.workers.get(i);
                PalType pt = plugin.pals().type(w.type());
                int lv = svc.level(w, t);
                String owner = Optional.ofNullable(Bukkit.getOfflinePlayer(w.owner()).getName()).orElse("?");
                double hg = station.hunger(w.pal());
                set(slot, withLore(palIcon(w.type()), pt == null ? "&c없어진 펠 (" + w.type() + ")" : pt.name, List.of(
                        "&7" + t.work.korean + " " + lv + "레벨 · 속도 ×" + Text.money(StationService.speed(lv)),
                        "&7배고픔: " + StationService.bar((int) hg) + " &f" + (int) Math.ceil(hg) + "/100" + (hg <= 0 ? " &c(쉬는 중)" : ""),
                        "&7주인: &f" + owner,
                        "",
                        "&e클릭: 작업장에서 빼기")), (p, c) -> {
                    if (!station.workers.contains(w)) return;
                    svc.unassign(station, w);
                    plugin.msg(p, "&7펠을 작업장에서 뺐어요. 주인의 펠 상자로 돌아갔어요.");
                    render();
                });
            } else if (i < t.slots) {
                set(slot, Text.item(Material.LIME_STAINED_GLASS_PANE, "&a빈 칸", List.of(
                        "&7" + t.work.korean + " " + t.level + "레벨 이상 펠", "", "&e클릭: 펠 배치")), (p, c) -> go(p, Page.PICK));
            } else {
                inventory.setItem(slot, Text.item(Material.GRAY_STAINED_GLASS_PANE, "&7잠긴 칸", List.of("&8이 작업장은 " + t.slots + "칸이에요.")));
            }
        }

        int storeLabel = craft ? C_STORE_LABEL : STORE_LABEL;
        int[] storeSlots = craft ? C_STORE_SLOTS : STORE_SLOTS;
        int takeAll = craft ? C_TAKE_ALL : TAKE_ALL;
        if (craft) renderCraft(t);
        inventory.setItem(storeLabel, station.full()
                ? Text.item(Material.RED_STAINED_GLASS_PANE, "&c&l보관함이 가득 찼어요!", List.of("&7꺼내야 다시 일해요. →"))
                : Text.item(Material.HOPPER, "&f보관함 &7(" + station.storage.length + "칸)", station.storage.length > storeSlots.length
                        ? List.of("&7생산품이 여기 쌓여요. →", "&7가득 차면 작업을 멈춰요.", "&e앞 " + storeSlots.length + "칸만 보여요. &7'모두 받기'로 전부 받아요.")
                        : List.of("&7생산품이 여기 쌓여요. →", "&7가득 차면 작업을 멈춰요.")));
        for (int i = 0; i < storeSlots.length; i++) {
            int idx = i;
            ItemStack it = i < station.storage.length ? station.storage[i] : null;
            if (it == null || it.getType().isAir()) {
                inventory.setItem(storeSlots[i], null);
                continue;
            }
            set(storeSlots[i], withLore(it, null, List.of("", "&e클릭: 받기")), (p, c) -> {
                take(p, idx);
                render();
            });
        }
        set(takeAll, Text.item(Material.CHEST, "&a모두 받기", List.of("&7보관함을 전부 인벤토리로")), (p, c) -> {
            for (int i = 0; i < station.storage.length; i++) if (!take(p, i)) break;
            render();
        });
    }

    // ------------------------------------------------------------------ 제작대

    private void renderCraft(StationType t) {
        CraftRecipe r = plugin.recipes().get(station.recipe);
        if (r == null) {
            set(C_RECIPE, Text.item(Material.WRITABLE_BOOK, "&e레시피를 고르세요", List.of("", "&e클릭: 고르기")), (p, c) -> go(p, Page.RECIPE));
        } else {
            List<String> lore = new ArrayList<>();
            lore.add("&7재료:");
            for (ItemStack ing : r.ingredients) {
                int have = 0;
                for (ItemStack it : station.input) if (Materials.matches(it, ing)) have += it.getAmount();
                lore.add((have >= ing.getAmount() ? "&a" : "&c") + "- " + itemName(ing) + " ×" + ing.getAmount() + " &7(있음 " + have + ")");
            }
            lore.add("&7시간: &f" + r.seconds() + "초 &8(속도 ×1 기준)");
            lore.add("");
            lore.add("&e클릭: 레시피 바꾸기");
            ItemStack icon = r.result.clone();
            set(C_RECIPE, withLore(icon, "&f만들 것: &e" + itemName(r.result) + " ×" + r.result.getAmount(), lore), (p, c) -> go(p, Page.RECIPE));
        }
        String goalText = station.goal <= 0 ? "&f재료가 있는 만큼 계속" : "&f" + station.made + " / " + station.goal + "개";
        ItemStack goalIcon = Text.item(Material.REPEATER, "&e만들 개수: " + goalText, List.of(
                "&7정한 개수만큼 만들면 멈춰요.",
                "",
                "&e좌클릭: +1  &e우클릭: -1",
                "&e쉬프트+좌클릭: +10  &e쉬프트+우클릭: -10",
                "&7(0 = 계속 만들기)"));
        goalIcon.setAmount(Math.max(1, Math.min(64, station.goal <= 0 ? 1 : station.goal - station.made)));
        set(26, goalIcon, (p, c) -> {
            int step = c.isShiftClick() ? 10 : 1;
            plugin.stations().setGoal(station, station.goal + (c.isRightClick() ? -step : step));
            render();
        });
        inventory.setItem(18, Text.item(Material.CHEST, "&f재료 칸 ↓", List.of(
                "&7아이템을 커서에 들고 칸을 클릭하면 넣어요.",
                "&7내 인벤토리에서 쉬프트+클릭해도 들어가요.",
                "&7칸을 그냥 클릭하면 다시 꺼내요.")));
        for (int i = 0; i < StationService.INPUT; i++) {
            int idx = i;
            ItemStack it = station.input[i];
            ItemStack show = it == null || it.getType().isAir() ? null : withLore(it, null, List.of("", "&e클릭: 꺼내기"));
            set(C_INPUT + i, show, (p, c) -> {
                ItemStack cursor = p.getItemOnCursor();
                if (cursor != null && !cursor.getType().isAir()) {
                    ItemStack rest = plugin.stations().putInput(station, cursor);
                    p.setItemOnCursor(rest);
                } else {
                    ItemStack cur = station.input[idx];
                    if (cur == null) return;
                    Map<Integer, ItemStack> left = p.getInventory().addItem(cur.clone());
                    station.input[idx] = left.isEmpty() ? null : left.values().iterator().next();
                    if (!left.isEmpty()) plugin.msg(p, "&c인벤토리가 가득 찼어요.");
                }
                render();
            });
        }
    }

    private void renderRecipes() {
        StationType t = plugin.stationTypes().type(station.typeId);
        if (t == null) return;
        int slot = 0;
        for (CraftRecipe r : plugin.recipes().all().values()) {
            if (slot >= 45) break;
            if (r.tier > t.tier) continue; // 이 제작대 등급으로 못 만드는 건 안 보여요
            boolean tierOk = r.tier <= t.tier;
            boolean locked = plugin.tech().recipeLocked(viewer, r);
            boolean ok = tierOk && !locked;
            List<String> lore = new ArrayList<>();
            lore.add("&7재료:");
            for (ItemStack ing : r.ingredients) lore.add("&8- &f" + itemName(ing) + " ×" + ing.getAmount());
            lore.add("&7시간: &f" + r.seconds() + "초");
            lore.add("&7필요 제작대: &f" + StationType.tierName(r.tier) + " 이상");
            lore.add("");
            lore.add(ok ? "&e클릭: 고르기" : locked ? "&c연구소에서 먼저 연구해야 해요" : "&c이 제작대로는 못 만들어요");
            ItemStack icon = ok ? r.result.clone() : new ItemStack(Material.GRAY_DYE);
            set(slot++, withLore(icon, (ok ? "&f" : "&7") + itemName(r.result) + " ×" + r.result.getAmount(), lore), (p, c) -> {
                if (!ok) return;
                if (!r.id.equals(station.recipe)) station.progress = 0;
                if (!r.id.equals(station.recipe)) station.made = 0;
                station.recipe = r.id;
                plugin.stations().changed(station);
                go(p, Page.MAIN);
            });
        }
        if (slot == 0) inventory.setItem(22, Text.item(Material.BARRIER, "&c레시피가 없어요", List.of("&7관리자가 /작업장관리 에서 만들어요.")));
        set(49, Text.item(Material.OAK_DOOR, "&7◀ 뒤로", List.of()), (p, c) -> go(p, Page.MAIN));
    }

    /** 보관함 칸 하나를 인벤토리로 (다 못 넣으면 false) */
    private boolean take(Player p, int idx) {
        ItemStack it = station.storage[idx];
        if (it == null || it.getType().isAir()) return true;
        int before = it.getAmount();
        Map<Integer, ItemStack> left = p.getInventory().addItem(it.clone());
        station.storage[idx] = left.isEmpty() ? null : left.values().iterator().next();
        plugin.stations().changed(station);
        int took = before - (left.isEmpty() ? 0 : left.values().iterator().next().getAmount());
        StationType tt = plugin.stationTypes().type(station.typeId);
        plugin.pioneer().onCollect(p, took, isCraft(tt));
        if (!left.isEmpty()) {
            plugin.msg(p, "&c인벤토리가 가득 찼어요.");
            return false;
        }
        return true;
    }

    private static String itemName(ItemStack it) {
        if (it.hasItemMeta() && it.getItemMeta().hasDisplayName()) {
            return net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(it.getItemMeta().displayName());
        }
        String n = com.ch.play.Ko.name(it.getType());
        return n;
    }

    // ------------------------------------------------------------------ PICK

    private void renderPick() {
        StationType t = plugin.stationTypes().type(station.typeId);
        if (t == null) return;
        List<OwnedPal> mine = plugin.palStorage().get(viewer.getUniqueId());
        int slot = 0;
        for (OwnedPal pal : mine) {
            if (slot >= 45) break;
            plugin.stations().fixPal(pal);
            if (pal.station != null && !pal.station.isEmpty()) continue;
            PalType pt = plugin.pals().type(pal.type);
            if (pt == null) continue;
            int lv = StationService.levelOf(pt, t);
            if (lv <= 0 || lv < t.level) continue;
            String name = pal.nick.isEmpty() ? pt.name : "&f" + pal.nick;
            boolean ranch = t.work == com.ch.play.pal.WorkType.RANCH;
            set(slot++, withLore(palIcon(pal.type), name, List.of(
                    ranch ? "&7목장 생산품: &f" + pt.ranchText() : "&7" + t.work.korean + " " + lv + "레벨 · 속도 ×" + Text.money(StationService.speed(lv)),
                    "&7작업: &f" + pt.worksText(),
                    "",
                    "&e클릭: 배치")), (p, c) -> {
                String why = plugin.stations().canAssign(station, pal);
                if (why != null) {
                    plugin.msg(p, why);
                    return;
                }
                plugin.stations().assign(station, pal, p.getUniqueId());
                plugin.msg(p, "&a" + Text.plainName(name) + " 을(를) 배치했어요.");
                go(p, Page.MAIN);
            });
        }
        if (slot == 0) {
            inventory.setItem(22, Text.item(Material.BARRIER, "&c배치할 수 있는 펠이 없어요", List.of(
                    "&7" + t.work.korean + " " + t.level + "레벨 이상인 펠이 필요해요.",
                    "&7이미 일하는 펠은 안 보여요.")));
        }
        set(49, Text.item(Material.OAK_DOOR, "&7◀ 뒤로", List.of()), (p, c) -> go(p, Page.MAIN));
    }
}
