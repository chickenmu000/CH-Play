package com.ch.artmap;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** 그림 목록 (클릭: 사본 · 화가만) */
public final class Gallery implements InventoryHolder {

    private final ArtMapPlugin plugin;
    private final Player viewer;
    private final List<ArtStore.Art> list;
    private final String title;
    private final int page;
    private final Inventory inv;

    public Gallery(ArtMapPlugin plugin, Player viewer, List<ArtStore.Art> list, String title, int page) {
        this.plugin = plugin;
        this.viewer = viewer;
        this.list = list;
        this.title = title;
        this.page = page;
        this.inv = Bukkit.createInventory(this, 54, plugin.text("&8" + title + " (" + list.size() + ")"));
    }

    @Override
    public Inventory getInventory() { return inv; }

    public void open() {
        render();
        viewer.openInventory(inv);
    }

    private ItemStack named(Material m, String name, List<String> lore) {
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        meta.displayName(plugin.text(name));
        List<net.kyori.adventure.text.Component> l = new ArrayList<>();
        for (String s : lore) l.add(plugin.text(s));
        meta.lore(l);
        it.setItemMeta(meta);
        return it;
    }

    void render() {
        inv.clear();
        for (int i = 0; i < 45; i++) {
            int idx = page * 45 + i;
            if (idx >= list.size()) break;
            ArtStore.Art a = list.get(idx);
            ItemStack it = plugin.artItem(a);
            ItemMeta m = it.getItemMeta();
            List<net.kyori.adventure.text.Component> lore = new ArrayList<>(Objects.requireNonNullElse(m.lore(), List.of()));
            boolean mine = viewer.getUniqueId().equals(a.artist) || viewer.hasPermission("artmap.admin");
            lore.add(plugin.text(""));
            lore.add(plugin.text(mine ? "&e클릭: 사본 만들기" + (plugin.getConfig().getBoolean("copy-needs-map", true) ? " &7(빈 지도 1장)" : "") : "&8화가만 사본을 만들 수 있어요"));
            m.lore(lore);
            it.setItemMeta(m);
            inv.setItem(i, it);
        }
        ItemStack line = named(Material.BLACK_STAINED_GLASS_PANE, " ", List.of());
        for (int i = 45; i < 54; i++) inv.setItem(i, line);
        inv.setItem(48, named(Material.PAINTING, "&e모든 그림", List.of("&7서버의 모든 그림")));
        inv.setItem(49, named(Material.BOOK, "&f도움말", List.of("&7이젤: 나무판자 + 막대기", "&7빈 캔버스: 종이 8 + 양털", "&7/그림 도움말")));
        inv.setItem(50, named(Material.PLAYER_HEAD, "&e내 그림", List.of("&7내가 그린 그림")));
        if (page > 0) inv.setItem(45, named(Material.ARROW, "&e◀ 이전", List.of()));
        if ((page + 1) * 45 < list.size()) inv.setItem(53, named(Material.ARROW, "&e다음 ▶", List.of()));
    }

    void click(Player p, int slot, ClickType click) {
        if (slot < 45) {
            int idx = page * 45 + slot;
            if (idx < list.size()) {
                plugin.copy(p, list.get(idx));
                render();
            }
            return;
        }
        switch (slot) {
            case 45 -> { if (page > 0) new Gallery(plugin, p, list, title, page - 1).open(); }
            case 53 -> { if ((page + 1) * 45 < list.size()) new Gallery(plugin, p, list, title, page + 1).open(); }
            case 48 -> new Gallery(plugin, p, plugin.store().finished(), "모든 그림", 0).open();
            case 50 -> new Gallery(plugin, p, plugin.store().byArtist(p.getUniqueId()), "내 그림", 0).open();
            case 49 -> {
                p.closeInventory();
                p.performCommand("그림 도움말");
            }
            default -> { }
        }
    }
}
