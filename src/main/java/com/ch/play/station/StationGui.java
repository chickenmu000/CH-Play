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

    public enum Page { MAIN, PICK }

    private static final int INFO = 4;
    private static final int[] PAL_SLOTS = {11, 13, 15};
    private static final int STORE_LABEL = 18;
    private static final int[] STORE_SLOTS = {20, 21, 22, 23, 24};
    private static final int TAKE_ALL = 26;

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
        this.inventory = Bukkit.createInventory(this, page == Page.MAIN ? 27 : 54,
                Text.c(page == Page.MAIN ? "&8" + name : "&8펠 배치 - " + name));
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
        else renderPick();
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
        for (int i = 0; i < 27; i++) inventory.setItem(i, Text.item(Material.BROWN_STAINED_GLASS_PANE, " ", List.of()));

        List<String> info = new ArrayList<>();
        info.add("&7" + StationType.tierName(t.tier) + " " + t.work.korean + " 작업장");
        info.add("&7배치할 수 있는 펠: &f" + t.work.korean + " " + t.level + "레벨 이상");
        info.add("&7펠: &f" + station.workers.size() + "/" + t.slots);
        info.add("&7속도: &f×" + Text.money(station.rate()) + (station.active() ? "" : " &8(근처에 아무도 없어서 1/10)"));
        info.add("&7" + svc.status(station, t));
        info.add("&7" + t.seconds() + "초마다 생산 &8(속도 ×1 기준)");
        info.add("");
        info.add("&7생산품:");
        for (StationType.Product pr : t.products) {
            info.add("&8- &f" + itemName(pr.item) + " ×" + pr.item.getAmount() + " &7" + Text.money(pr.chance) + "%");
        }
        if (t.products.isEmpty()) info.add("&8- 없음");
        inventory.setItem(INFO, Text.item(t.block, t.name, info));

        for (int i = 0; i < PAL_SLOTS.length; i++) {
            int slot = PAL_SLOTS[i];
            if (i < station.workers.size()) {
                Station.Worker w = station.workers.get(i);
                PalType pt = plugin.pals().type(w.type());
                int lv = svc.level(w, t);
                String owner = Optional.ofNullable(Bukkit.getOfflinePlayer(w.owner()).getName()).orElse("?");
                set(slot, withLore(palIcon(w.type()), pt == null ? "&c없어진 펠 (" + w.type() + ")" : pt.name, List.of(
                        "&7" + t.work.korean + " " + lv + "레벨 · 속도 ×" + Text.money(StationService.speed(lv)),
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
                inventory.setItem(slot, Text.item(Material.GRAY_STAINED_GLASS_PANE, "&7잠긴 칸", List.of("&8중급은 2칸, 상급은 3칸이에요.")));
            }
        }

        inventory.setItem(STORE_LABEL, station.full()
                ? Text.item(Material.RED_STAINED_GLASS_PANE, "&c&l보관함이 가득 찼어요!", List.of("&7꺼내야 다시 일해요. →"))
                : Text.item(Material.HOPPER, "&f보관함", List.of("&7생산품이 여기 쌓여요. →", "&7가득 차면 작업을 멈춰요.")));
        for (int i = 0; i < STORE_SLOTS.length; i++) {
            int idx = i;
            ItemStack it = station.storage[i];
            if (it == null || it.getType().isAir()) {
                inventory.setItem(STORE_SLOTS[i], null);
                continue;
            }
            set(STORE_SLOTS[i], withLore(it, null, List.of("", "&e클릭: 받기")), (p, c) -> {
                take(p, idx);
                render();
            });
        }
        set(TAKE_ALL, Text.item(Material.CHEST, "&a모두 받기", List.of("&7보관함을 전부 인벤토리로")), (p, c) -> {
            for (int i = 0; i < StationService.STORAGE; i++) if (!take(p, i)) break;
            render();
        });
    }

    /** 보관함 칸 하나를 인벤토리로 (다 못 넣으면 false) */
    private boolean take(Player p, int idx) {
        ItemStack it = station.storage[idx];
        if (it == null || it.getType().isAir()) return true;
        Map<Integer, ItemStack> left = p.getInventory().addItem(it.clone());
        station.storage[idx] = left.isEmpty() ? null : left.values().iterator().next();
        plugin.stations().changed(station);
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
        String n = it.getType().name().toLowerCase(Locale.ROOT).replace('_', ' ');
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
            int lv = pt.works.getOrDefault(t.work, 0);
            if (lv < t.level) continue;
            String name = pal.nick.isEmpty() ? pt.name : "&f" + pal.nick;
            set(slot++, withLore(palIcon(pal.type), name, List.of(
                    "&7" + t.work.korean + " " + lv + "레벨 · 속도 ×" + Text.money(StationService.speed(lv)),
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
