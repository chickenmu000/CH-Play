package com.ch.play.life;

import com.ch.play.CHPlay;
import com.ch.play.IA;
import com.ch.play.Text;
import com.ch.play.land.Plot;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.io.File;
import java.io.IOException;
import java.util.*;

/**
 * 펠 침대 (beds.yml). 마을에 놓으면 침대 수만큼 자는 펠의 피로가 빨리 풀려요.
 * config.yml: bed.block (기본 PINK_CARPET) · bed.model (ItemsAdder ia:...)
 */
public final class PalBedService implements Listener {

    private record Bed(String key, String world, int x, int y, int z, UUID owner) {
        Location center() {
            World w = Bukkit.getWorld(world);
            return w == null ? null : new Location(w, x + 0.5, y + 0.3, z + 0.5);
        }
    }

    private final CHPlay plugin;
    private final Map<String, Bed> beds = new LinkedHashMap<>();
    private final NamespacedKey itemKey, modelKey;

    public PalBedService(CHPlay plugin) {
        this.plugin = plugin;
        this.itemKey = new NamespacedKey(plugin, "pal_bed");
        this.modelKey = new NamespacedKey(plugin, "pal_bed_model");
    }

    private Material block() {
        Material m = Material.matchMaterial(plugin.getConfig().getString("bed.block", "PINK_CARPET"));
        return m != null && m.isBlock() ? m : Material.PINK_CARPET;
    }

    private String model() {
        return plugin.getConfig().getString("bed.model", "");
    }

    private static String key(Block b) {
        return b.getWorld().getName() + ":" + b.getX() + ":" + b.getY() + ":" + b.getZ();
    }

    public ItemStack item(int n) {
        ItemStack it = Text.item(block(), "&d펠 침대", List.of(
                "&7폭신폭신한 펠 전용 침대.",
                "&7마을에 놓으면 자는 펠의 피로가",
                "&7침대 수만큼 &a2배&7로 빨리 풀려요.",
                "", "&e내 마을 안에 설치하세요."));
        ItemMeta m = it.getItemMeta();
        m.getPersistentDataContainer().set(itemKey, PersistentDataType.BYTE, (byte) 1);
        it.setItemMeta(m);
        if (IA.isIa(model())) IA.skin(it, IA.id(model()));
        it.setAmount(Math.max(1, Math.min(64, n)));
        return it;
    }

    private boolean isItem(ItemStack it) {
        return it != null && it.hasItemMeta() && it.getItemMeta().getPersistentDataContainer().has(itemKey, PersistentDataType.BYTE);
    }

    /** 이 마을의 펠 침대들 (키 → 누울 자리) */
    public Map<String, Location> in(Plot plot) {
        Map<String, Location> out = new LinkedHashMap<>();
        for (Bed b : beds.values()) {
            if (!plot.world.equals(b.world) || !plot.contains(b.x, b.z)) continue;
            Location c = b.center();
            if (c != null) {
                c.setYaw(com.ch.play.Facing.yaw(c.getBlock()));
                out.put(b.key, c);
            }
        }
        return out;
    }

    /** 이 마을의 펠 침대 수 */
    public int count(Plot plot) {
        int n = 0;
        for (Bed b : beds.values()) if (plot.world.equals(b.world) && plot.contains(b.x, b.z)) n++;
        return n;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        if (!isItem(e.getItemInHand())) return;
        Player p = e.getPlayer();
        Block b = e.getBlockPlaced();
        Plot plot = plugin.plots().at(b.getLocation());
        if (!p.hasPermission("chplay.admin.bypass") && (plot == null || !plot.owned() || !plot.member(p.getUniqueId()))) {
            e.setCancelled(true);
            p.sendActionBar(Text.c("&c펠 침대는 내 마을 안에만 놓을 수 있어요."));
            return;
        }
        int max = plugin.getConfig().getInt("bed.per-plot", 16);
        if (plot != null && max > 0 && count(plot) >= max) {
            e.setCancelled(true);
            plugin.msg(p, "&c마을 하나에 펠 침대는 " + max + "개까지예요.");
            return;
        }
        Bed bed = new Bed(key(b), b.getWorld().getName(), b.getX(), b.getY(), b.getZ(), p.getUniqueId());
        beds.put(bed.key, bed);
        save();
        if (IA.isIa(model()) && IA.available()) {
            Bukkit.getScheduler().runTask(plugin, () -> {
                b.setType(Material.BARRIER);
                Entity f = IA.spawn(IA.id(model()), com.ch.play.Facing.at(b));
                if (f != null) f.getPersistentDataContainer().set(modelKey, PersistentDataType.STRING, bed.key);
            });
        }
        b.getWorld().spawnParticle(Particle.HEART, b.getLocation().add(0.5, 0.6, 0.5), 3, 0.3, 0.1, 0.3, 0);
        plugin.msg(p, "&d펠 침대를 놓았어요! &7(이 마을 침대 " + (plot == null ? 1 : count(plot)) + "개)");
    }

    private void remove(Bed bed, boolean drop) {
        beds.remove(bed.key);
        Location l = bed.center();
        if (l != null && l.getWorld().isChunkLoaded(bed.x >> 4, bed.z >> 4)) {
            for (Entity e : l.getWorld().getNearbyEntities(l, 1, 1.5, 1)) {
                if (bed.key.equals(e.getPersistentDataContainer().get(modelKey, PersistentDataType.STRING))) {
                    if (IA.available()) IA.remove(e);
                    else e.remove();
                }
            }
            Block b = l.getBlock();
            if (b.getType() == Material.BARRIER || b.getType() == block()) b.setType(Material.AIR);
            if (drop) l.getWorld().dropItemNaturally(l, item(1));
        }
        save();
    }

    private boolean canBreak(Player p, Bed bed) {
        if (p.hasPermission("chplay.admin.bypass")) return true;
        Plot plot = plugin.plots().at(bed.world, bed.x, bed.z);
        return plot != null && plot.can(p.getUniqueId(), com.ch.play.land.Perm.BUILD);
    }

    private void dismantle(Player p, Bed bed) {
        if (!canBreak(p, bed)) {
            p.sendActionBar(Text.c("&c침대를 치울 권한이 없어요."));
            return;
        }
        remove(bed, true);
        plugin.msg(p, "&7펠 침대를 치웠어요.");
    }

    private void info(Player p, Bed bed) {
        Plot plot = plugin.plots().at(bed.world, bed.x, bed.z);
        int n = plot == null ? 1 : count(plot);
        p.sendActionBar(Text.c("&d펠 침대 &7· 이 마을 침대 &f" + n + "개 &7→ 자는 펠 " + n + "마리까지 꿀잠 &8(웅크리고 좌클릭: 치우기)"));
        Location l = bed.center();
        if (l != null) l.getWorld().spawnParticle(Particle.HEART, l.clone().add(0, 0.4, 0), 1, 0.2, 0.1, 0.2, 0);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Bed bed = beds.get(key(e.getBlock()));
        if (bed == null) return;
        e.setCancelled(true);
        dismantle(e.getPlayer(), bed);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getClickedBlock() == null || e.getHand() != EquipmentSlot.HAND) return;
        Bed bed = beds.get(key(e.getClickedBlock()));
        if (bed == null) return;
        if (e.getAction() == org.bukkit.event.block.Action.LEFT_CLICK_BLOCK) {
            if (e.getClickedBlock().getType() != Material.BARRIER) return;
            e.setCancelled(true);
            if (e.getPlayer().isSneaking()) dismantle(e.getPlayer(), bed);
            else info(e.getPlayer(), bed);
            return;
        }
        if (e.getAction() == org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK && !e.getPlayer().isSneaking()) {
            e.setCancelled(true);
            info(e.getPlayer(), bed);
        }
    }

    public boolean furniture(Player p, Entity ent, boolean breaking) {
        String k = ent.getPersistentDataContainer().get(modelKey, PersistentDataType.STRING);
        Bed bed = k == null ? null : beds.get(k);
        if (bed == null) return false;
        if (breaking && p.isSneaking()) dismantle(p, bed);
        else info(p, bed);
        return true;
    }

    @EventHandler(ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent e) {
        e.blockList().removeIf(b -> beds.containsKey(key(b)));
    }

    @EventHandler(ignoreCancelled = true)
    public void onExplode(BlockExplodeEvent e) {
        e.blockList().removeIf(b -> beds.containsKey(key(b)));
    }

    @EventHandler(ignoreCancelled = true)
    public void onPiston(BlockPistonExtendEvent e) {
        if (e.getBlocks().stream().anyMatch(b -> beds.containsKey(key(b)))) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPiston(BlockPistonRetractEvent e) {
        if (e.getBlocks().stream().anyMatch(b -> beds.containsKey(key(b)))) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPhysics(BlockPhysicsEvent e) {
        if (beds.containsKey(key(e.getBlock()))) e.setCancelled(true);
    }

    public void load() {
        beds.clear();
        YamlConfiguration y = YamlConfiguration.loadConfiguration(new File(plugin.getDataFolder(), "beds.yml"));
        ConfigurationSection root = y.getConfigurationSection("beds");
        if (root == null) return;
        for (String k : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(k);
            if (s == null) continue;
            try {
                String w = s.getString("world", "world");
                int x = s.getInt("x"), yy = s.getInt("y"), z = s.getInt("z");
                Bed b = new Bed(w + ":" + x + ":" + yy + ":" + z, w, x, yy, z, UUID.fromString(s.getString("owner", "")));
                beds.put(b.key, b);
            } catch (IllegalArgumentException ignored) {
            }
        }
    }

    public void save() {
        YamlConfiguration y = new YamlConfiguration();
        int n = 0;
        for (Bed b : beds.values()) {
            String k = "beds." + (n++) + ".";
            y.set(k + "world", b.world);
            y.set(k + "x", b.x);
            y.set(k + "y", b.y);
            y.set(k + "z", b.z);
            y.set(k + "owner", b.owner.toString());
        }
        try {
            plugin.getDataFolder().mkdirs();
            y.save(new File(plugin.getDataFolder(), "beds.yml"));
        } catch (IOException e) {
            plugin.getLogger().warning("beds.yml 저장 실패: " + e.getMessage());
        }
    }
}
