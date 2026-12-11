package com.ch.play.station;

import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;

/** 작업장 창 (클릭은 GuiListener 가 넘겨줘요) */
public interface StationMenu {
    void click(Player p, int slot, ClickType click);
}
