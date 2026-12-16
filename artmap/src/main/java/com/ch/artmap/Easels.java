package com.ch.artmap;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.hanging.HangingBreakEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

import java.io.File;
import java.io.IOException;
import java.util.*;

/** 이젤 놓기 · 부수기 · 캔버스 올리기/내리기 · 앉기 */
public final class Easels implements Listener {

    private final ArtMapPlugin plugin;
    private final Map<String, Easel> easels = new LinkedHashMap<>();

    public Easels(ArtMapPlugin plugin) {
        this.plugin = plugin;
    }

    public Easel at(Block b) {
        if (b == null) return null;
        for (Easel e : easels.values()) if (e.isPart(b)) return e;
        return null;
    }

    private Easel byFrame(Entity ent) {
        String id = ent.getPersistentDataContainer().get(plugin.easelKey(), PersistentDataType.STRING);
        return id == null ? null : easels.get(id);
    }

    // ------------------------------------------------------------------ 놓기

    private static BlockFace facingTo(Player p) {
        float yaw = ((p.getLocation().getYaw() % 360) + 360) % 360;
        // 플레이어 쪽을 봐요
        if (yaw >= 45 && yaw < 135) return BlockFace.EAST;
        if (yaw >= 135 && yaw < 225) return BlockFace.SOUTH;
        if (yaw >= 225 && yaw < 315) return BlockFace.WEST;
        return BlockFace.NORTH;
    }

    private static boolean free(Block b) {
        return b.getType().isAir() || b.isReplaceable();
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onUseItem(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND || e.getAction() != org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK) return;
        Player p = e.getPlayer();
        ItemStack hand = p.getInventory().getItemInMainHand();
        Block clicked = e.getClickedBlock();
        if (clicked == null) return;
        Easel onEasel = at(clicked);
        if (onEasel != null) {
            e.setCancelled(true);
            useEasel(p, onEasel, hand);
            return;
        }
        if (!plugin.isEasel(hand)) return;
        e.setCancelled(true);
        Block base = clicked.isReplaceable() ? clicked : clicked.getRelative(e.getBlockFace());
        BlockFace facing = facingTo(p);
        Block top = base.getRelative(BlockFace.UP), fb = top.getRelative(facing);
        if (!free(base) || !free(top) || !free(fb) || !base.getRelative(BlockFace.DOWN).getType().isSolid()) {
            plugin.msg(p, "&c이젤을 놓을 자리가 없어요. &7(바닥 위에 2칸 높이 + 앞 1칸이 비어 있어야 해요)");
            return;
        }
        // 다른 보호 플러그인이 막는지 확인
        BlockPlaceEvent test = new BlockPlaceEvent(base, base.getState(), clicked, hand, p, true, EquipmentSlot.HAND);
        Bukkit.getPluginManager().callEvent(test);
        if (test.isCancelled() || !test.canBuild()) {
            plugin.msg(p, "&c여기에는 이젤을 놓을 수 없어요.");
            return;
        }
        Easel ea = new Easel(UUID.randomUUID().toString().substring(0, 8), base.getWorld().getName(), base.getX(), base.getY(), base.getZ(), facing, p.getUniqueId());
        easels.put(ea.id, ea);
        ea.build(plugin.easelKey());
        save();
        if (p.getGameMode() != GameMode.CREATIVE) hand.setAmount(hand.getAmount() - 1);
        p.playSound(base.getLocation(), Sound.BLOCK_WOOD_PLACE, 1f, 1f);
        plugin.msg(p, "&a이젤을 놓았어요! &7캔버스를 들고 우클릭하면 올려져요.");
    }

    private void useEasel(Player p, Easel e, ItemStack hand) {
        ItemFrame frame = e.frame(plugin.easelKey());
        if (p.isSneaking()) {
            // 웅크리고 우클릭: 캔버스 내리기
            if (e.mapId < 0) {
                plugin.msg(p, "&7올려 둔 캔버스가 없어요. &8(웅크리고 좌클릭 = 이젤 줍기)");
                return;
            }
            ArtStore.Art art = plugin.store().get(e.mapId);
            if (art != null && art.artist != null && !art.artist.equals(p.getUniqueId()) && !p.hasPermission("artmap.admin")) {
                plugin.msg(p, "&c다른 사람의 캔버스예요.");
                return;
            }
            PaintSession s = plugin.sessions().onEasel(e);
            if (s != null) plugin.sessions().stop(s.player, true);
            if (art != null) give(p, plugin.canvasMap(art));
            e.mapId = -1;
            if (frame != null) frame.setItem(null, false);
            save();
            plugin.msg(p, "&7캔버스를 내렸어요. 다시 올리면 이어서 그릴 수 있어요.");
            return;
        }
        if (e.mapId < 0) {
            // 캔버스 올리기
            ArtStore.Art art = null;
            if (plugin.isBlankCanvas(hand)) {
                art = plugin.store().newCanvas(e.bukkitWorld(), p.getUniqueId(), p.getName());
                if (p.getGameMode() != GameMode.CREATIVE) hand.setAmount(hand.getAmount() - 1);
            } else {
                int id = plugin.canvasIdOf(hand);
                if (id >= 0) {
                    art = plugin.store().get(id);
                    if (art == null || art.finished) art = null;
                    else hand.setAmount(hand.getAmount() - 1);
                }
            }
            if (art == null) {
                plugin.msg(p, "&7빈 캔버스를 들고 우클릭하면 이젤에 올려요.");
                return;
            }
            e.mapId = art.mapId;
            if (frame != null) frame.setItem(plugin.canvasMap(art), false);
            save();
            p.playSound(p.getLocation(), Sound.ITEM_BOOK_PAGE_TURN, 0.8f, 1.2f);
            plugin.msg(p, "&a캔버스를 올렸어요! &7빈손이나 염료를 들고 우클릭하면 앉아서 그려요.");
            return;
        }
        // 앉기
        ArtStore.Art art = plugin.store().get(e.mapId);
        if (art == null) {
            e.mapId = -1;
            if (frame != null) frame.setItem(null, false);
            save();
            return;
        }
        if (art.artist != null && !art.artist.equals(p.getUniqueId()) && !p.hasPermission("artmap.admin")) {
            plugin.msg(p, "&c" + art.artistName + " 님의 캔버스예요.");
            return;
        }
        if (!p.hasPermission("artmap.paint")) {
            plugin.msg(p, "&c그림을 그릴 권한이 없어요.");
            return;
        }
        PaintSession other = plugin.sessions().onEasel(e);
        if (other != null && other.player != p) {
            plugin.msg(p, "&c" + other.player.getName() + " 님이 그리는 중이에요.");
            return;
        }
        if (frame != null && (frame.getItem() == null || frame.getItem().getType() != Material.FILLED_MAP)) frame.setItem(plugin.canvasMap(art), false);
        plugin.sessions().start(p, e, art);
    }

    private static void give(Player p, ItemStack it) {
        p.getInventory().addItem(it).values().forEach(x -> p.getWorld().dropItemNaturally(p.getLocation(), x));
    }

    // ------------------------------------------------------------------ 부수기

    public void breakEasel(Player p, Easel e) {
        if (p != null && !e.owner.equals(p.getUniqueId()) && !p.hasPermission("artmap.admin")) {
            plugin.msg(p, "&c다른 사람의 이젤이에요.");
            return;
        }
        PaintSession s = plugin.sessions().onEasel(e);
        if (s != null) plugin.sessions().stop(s.player, true);
        Location drop = e.base().getLocation().add(0.5, 0.5, 0.5);
        if (e.mapId >= 0) {
            ArtStore.Art art = plugin.store().get(e.mapId);
            if (art != null) drop.getWorld().dropItemNaturally(drop, plugin.canvasMap(art));
        }
        e.destroy(plugin.easelKey());
        easels.remove(e.id);
        save();
        drop.getWorld().dropItemNaturally(drop, plugin.easelItem(1));
        drop.getWorld().playSound(drop, Sound.BLOCK_WOOD_BREAK, 1f, 1f);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onLeft(PlayerInteractEvent e) {
        if (e.getAction() != org.bukkit.event.block.Action.LEFT_CLICK_BLOCK) return;
        Easel ea = at(e.getClickedBlock());
        if (ea == null) return;
        e.setCancelled(true);
        if (plugin.sessions().of(e.getPlayer().getUniqueId()) != null) return;
        if (e.getPlayer().isSneaking()) breakEasel(e.getPlayer(), ea);
        else e.getPlayer().sendActionBar(plugin.text("&7웅크리고 좌클릭하면 이젤을 주워요."));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Easel ea = at(e.getBlock());
        if (ea == null) return;
        e.setCancelled(true);
        breakEasel(e.getPlayer(), ea);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onFrame(PlayerInteractEntityEvent e) {
        Easel ea = byFrame(e.getRightClicked());
        if (ea == null) return;
        e.setCancelled(true);
        if (plugin.sessions().of(e.getPlayer().getUniqueId()) != null || e.getHand() != EquipmentSlot.HAND) return;
        useEasel(e.getPlayer(), ea, e.getPlayer().getInventory().getItemInMainHand());
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onFrameHit(EntityDamageEvent e) {
        Easel ea = byFrame(e.getEntity());
        if (ea == null) return;
        e.setCancelled(true);
        if (e instanceof org.bukkit.event.entity.EntityDamageByEntityEvent be && be.getDamager() instanceof Player p
                && p.isSneaking() && plugin.sessions().of(p.getUniqueId()) == null) breakEasel(p, ea);
    }

    @EventHandler(ignoreCancelled = true)
    public void onHanging(HangingBreakEvent e) {
        if (byFrame(e.getEntity()) != null) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent e) {
        e.blockList().removeIf(b -> at(b) != null);
    }

    @EventHandler(ignoreCancelled = true)
    public void onExplode(BlockExplodeEvent e) {
        e.blockList().removeIf(b -> at(b) != null);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPiston(BlockPistonExtendEvent e) {
        if (e.getBlocks().stream().anyMatch(b -> at(b) != null)) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPiston(BlockPistonRetractEvent e) {
        if (e.getBlocks().stream().anyMatch(b -> at(b) != null)) e.setCancelled(true);
    }

    // ------------------------------------------------------------------ 저장

    public void load() {
        easels.clear();
        YamlConfiguration y = YamlConfiguration.loadConfiguration(new File(plugin.getDataFolder(), "easels.yml"));
        ConfigurationSection root = y.getConfigurationSection("easels");
        if (root == null) return;
        for (String k : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(k);
            if (s == null) continue;
            try {
                Easel e = new Easel(k, s.getString("world"), s.getInt("x"), s.getInt("y"), s.getInt("z"),
                        BlockFace.valueOf(s.getString("facing", "NORTH")), UUID.fromString(s.getString("owner")));
                e.mapId = s.getInt("map", -1);
                easels.put(k, e);
            } catch (Exception ex) {
                plugin.getLogger().warning("이젤 " + k + " 불러오기 실패: " + ex.getMessage());
            }
        }
    }

    public void save() {
        YamlConfiguration y = new YamlConfiguration();
        for (Easel e : easels.values()) {
            String b = "easels." + e.id + ".";
            y.set(b + "world", e.world);
            y.set(b + "x", e.x);
            y.set(b + "y", e.y);
            y.set(b + "z", e.z);
            y.set(b + "facing", e.facing.name());
            y.set(b + "owner", e.owner.toString());
            y.set(b + "map", e.mapId);
        }
        try {
            plugin.getDataFolder().mkdirs();
            y.save(new File(plugin.getDataFolder(), "easels.yml"));
        } catch (IOException ex) {
            plugin.getLogger().warning("easels.yml 저장 실패: " + ex.getMessage());
        }
    }

    /** 그림이 저장되면 그 이젤 비우기 */
    public void clearMap(int mapId) {
        for (Easel e : easels.values()) {
            if (e.mapId != mapId) continue;
            e.mapId = -1;
            ItemFrame f = e.frame(plugin.easelKey());
            if (f != null) f.setItem(null, false);
        }
        save();
    }
}
