package com.ch.play.station;

import com.ch.play.Text;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

import java.util.UUID;

/** 땅에 설치된 음식통 (9칸). 같은 땅의 배고픈 펠이 여기서 먹어요. */
public final class FoodBox implements InventoryHolder {

    public final String key;
    public final String world;
    public final int x, y, z;
    public final UUID owner;
    private final Inventory inventory;

    public FoodBox(String world, int x, int y, int z, UUID owner) {
        this.key = Station.key(world, x, y, z);
        this.world = world;
        this.x = x;
        this.y = y;
        this.z = z;
        this.owner = owner;
        this.inventory = Bukkit.createInventory(this, 9, Text.c("&8음식통 &7(배고픈 펠이 알아서 먹어요)"));
    }

    @Override
    public Inventory getInventory() { return inventory; }

    public static String key(Block b) {
        return Station.key(b);
    }

    public Location center() {
        World w = Bukkit.getWorld(world);
        return w == null ? null : new Location(w, x + 0.5, y + 0.5, z + 0.5);
    }
}
