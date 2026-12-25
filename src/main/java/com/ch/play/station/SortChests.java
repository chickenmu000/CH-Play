package com.ch.play.station;

import com.ch.play.CHPlay;
import com.ch.play.Text;
import com.ch.play.land.Plot;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Container;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.io.File;
import java.io.IOException;
import java.util.*;

/**
 * 자동 분류 상자 (연구 sort_chest): 반경 안의 내 작업장 생산품을 30초마다 이 상자로 옮겨요.
 * sortchests.yml 에 위치 · 주인 저장.
 */
public final class SortChests implements Listener {
    public static final NamespacedKey KEY = new NamespacedKey("ch-play", "sort_chest");
    private final CHPlay plugin;
    private final Map<String, UUID> chests = new LinkedHashMap<>();
    private final File file;

    public SortChests(CHPlay plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "sortchests.yml");
        load();
        long period = Math.max(20, plugin.getConfig().getLong("sort-chest.seconds", 30) * 20);
        Bukkit.getScheduler().runTaskTimer(plugin, this::tick, period, period);
    }

    public static ItemStack item(int n) {
        ItemStack it = Text.item(Material.CHEST, "&6자동 분류 상자", List.of(
                "&7설치하면 반경 8칸 안의 내 작업장 생산품을",
                "&730초마다 이 상자로 옮겨 줘요.",
                "", "&e내 땅 안에 설치하세요."));
        ItemMeta m = it.getItemMeta();
        m.getPersistentDataContainer().set(KEY, PersistentDataType.BYTE, (byte) 1);
        it.setItemMeta(m);
        it.setAmount(Math.max(1, n));
        return it;
    }

    public static boolean is(ItemStack it) {
        return it != null && it.hasItemMeta() && it.getItemMeta().getPersistentDataContainer().has(KEY, PersistentDataType.BYTE);
    }

    private static String key(Block b) {
        return b.getWorld().getName() + ":" + b.getX() + ":" + b.getY() + ":" + b.getZ();
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        if (!is(e.getItemInHand())) return;
        Plot plot = plugin.plots().at(e.getBlockPlaced().getLocation());
        if (plot == null || !plot.owned() || !plot.member(e.getPlayer().getUniqueId())) {
            e.setCancelled(true);
            e.getPlayer().sendActionBar(Text.c("&c자동 분류 상자는 내 땅 안에만 설치할 수 있어요."));
            return;
        }
        chests.put(key(e.getBlockPlaced()), e.getPlayer().getUniqueId());
        save();
        plugin.msg(e.getPlayer(), "&a자동 분류 상자를 설치했어요. &7반경 " + radius() + "칸 안의 내 작업장 생산품이 모여요.");
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        String k = key(e.getBlock());
        if (!chests.containsKey(k)) return;
        chests.remove(k);
        save();
        if (e.getBlock().getState() instanceof Container c) {
            Location at = e.getBlock().getLocation().add(0.5, 0.5, 0.5);
            for (ItemStack it : c.getInventory().getContents()) if (it != null && !it.getType().isAir()) at.getWorld().dropItemNaturally(at, it);
            c.getInventory().clear();
        }
        e.setDropItems(false);
        e.getBlock().getWorld().dropItemNaturally(e.getBlock().getLocation().add(0.5, 0.5, 0.5), item(1));
    }

    @EventHandler(ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent e) {
        e.blockList().removeIf(b -> chests.containsKey(key(b)));
    }

    @EventHandler(ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent e) {
        e.blockList().removeIf(b -> chests.containsKey(key(b)));
    }

    private int radius() {
        return Math.max(1, plugin.getConfig().getInt("sort-chest.radius", 8));
    }

    private void tick() {
        if (chests.isEmpty() || plugin.stations() == null) return;
        int r = radius();
        boolean changed = false;
        for (Iterator<Map.Entry<String, UUID>> itr = chests.entrySet().iterator(); itr.hasNext(); ) {
            Map.Entry<String, UUID> en = itr.next();
            String[] a = en.getKey().split(":");
            World w = Bukkit.getWorld(a[0]);
            if (w == null) continue;
            int x = Integer.parseInt(a[1]), y = Integer.parseInt(a[2]), z = Integer.parseInt(a[3]);
            if (!w.isChunkLoaded(x >> 4, z >> 4)) continue;
            Block b = w.getBlockAt(x, y, z);
            if (!(b.getState() instanceof Container c)) {
                itr.remove();
                changed = true;
                continue;
            }
            Inventory inv = c.getInventory();
            for (Station st : plugin.stations().all()) {
                if (!en.getValue().equals(st.owner) || !st.world.equals(a[0])) continue;
                if (Math.abs(st.x - x) > r || Math.abs(st.y - y) > r || Math.abs(st.z - z) > r) continue;
                boolean moved = false;
                for (int i = 0; i < st.storage.length; i++) {
                    ItemStack it = st.storage[i];
                    if (it == null || it.getType().isAir()) continue;
                    Map<Integer, ItemStack> left = inv.addItem(it.clone());
                    ItemStack rest = left.isEmpty() ? null : left.values().iterator().next();
                    if (rest == null || rest.getAmount() != it.getAmount()) moved = true;
                    st.storage[i] = rest;
                }
                if (moved) {
                    st.full = false;
                    plugin.stations().markDirty();
                }
            }
        }
        if (changed) save();
    }

    private void load() {
        chests.clear();
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        for (String k : y.getKeys(false)) {
            try {
                chests.put(k.replace(";", ":"), UUID.fromString(y.getString(k, "")));
            } catch (IllegalArgumentException ignored) {
            }
        }
    }

    private void save() {
        YamlConfiguration y = new YamlConfiguration();
        for (Map.Entry<String, UUID> en : chests.entrySet()) y.set(en.getKey().replace(":", ";"), en.getValue().toString());
        try {
            plugin.getDataFolder().mkdirs();
            y.save(file);
        } catch (IOException ex) {
            plugin.getLogger().warning("sortchests.yml 저장 실패: " + ex.getMessage());
        }
    }
}
