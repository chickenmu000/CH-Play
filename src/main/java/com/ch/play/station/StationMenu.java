package com.ch.play.station;

import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;

/** 작업장 창 (클릭은 GuiListener 가 넘겨줘요) */
public interface StationMenu {
    void click(Player p, int slot, ClickType click);

    /** 내 인벤토리에서 쉬프트+클릭으로 넣기. 처리했으면 남은 아이템(없으면 null) 을, 안 받으면 원래 아이템을 돌려줘요. */
    default org.bukkit.inventory.ItemStack shiftIn(Player p, org.bukkit.inventory.ItemStack item) {
        return item;
    }
}
