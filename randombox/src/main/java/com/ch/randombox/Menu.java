package com.ch.randombox;

import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

import java.util.HashMap;
import java.util.Map;

/** 랜덤박스 GUI 구분용 */
final class Menu implements InventoryHolder {

    enum Kind { PREVIEW, SELECT, SLOT }

    final Kind kind;
    final String box;
    final int page;
    final Map<Integer, Integer> slotToId = new HashMap<>();
    Inventory inv;

    Menu(Kind kind, String box, int page) {
        this.kind = kind;
        this.box = box;
        this.page = page;
    }

    @Override
    public Inventory getInventory() { return inv; }
}
