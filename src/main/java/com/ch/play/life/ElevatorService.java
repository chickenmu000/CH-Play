package com.ch.play.life;

import com.ch.play.CHPlay;
import com.ch.play.IA;
import com.ch.play.Text;
import com.destroystokyo.paper.event.player.PlayerJumpEvent;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 엘리베이터 블록
 *  - 연구로 해제, 하급 제작대부터 제작
 *  - 위에서 점프 → 위쪽 엘리베이터로 / 웅크리기 → 아래쪽 엘리베이터로 (최대 range 칸)
 *  - 놓인 위치는 청크 데이터에 저장 (파일 · 매번 검색 없음)
 */
public class ElevatorService implements Listener {

    private final CHPlay plugin;
    private final NamespacedKey itemKey, chunkKey;
    private final Map<UUID, Long> cooldown = new HashMap<>();

    public ElevatorService(CHPlay plugin) {
        this.plugin = plugin;
        this.itemKey = new NamespacedKey(plugin, "elevator");
        this.chunkKey = new NamespacedKey(plugin, "elevators");
    }

    private Material block() {
        Material m = Material.matchMaterial(plugin.getConfig().getString("elevator.block", "SHROOMLIGHT"));
        return m != null && m.isBlock() && m.isSolid() ? m : Material.SHROOMLIGHT;
    }

    private int range() { return Math.max(2, Math.min(128, plugin.getConfig().getInt("elevator.range", 30))); }

    public ItemStack item(int n) {
        ItemStack it = Text.item(block(), "&e엘리베이터 블록", List.of(
                "&7위아래로 같은 블록을 놓으면 순간이동!",
                "",
                "&f점프 &7→ 위층으로",
                "&f웅크리기 &7→ 아래층으로",
                "&8(위로 두 칸이 비어 있어야 해요 · 최대 " + range() + "칸)"));
        ItemMeta m = it.getItemMeta();
        m.getPersistentDataContainer().set(itemKey, PersistentDataType.BYTE, (byte) 1);
        it.setItemMeta(m);
        String model = plugin.getConfig().getString("elevator.model", "");
        if (IA.isIa(model)) IA.skin(it, IA.id(model));
        it.setAmount(Math.max(1, Math.min(64, n)));
        return it;
    }

    private boolean isItem(ItemStack it) {
        return it != null && it.hasItemMeta() && it.getItemMeta().getPersistentDataContainer().has(itemKey, PersistentDataType.BYTE);
    }

    // ------------------------------------------------------------ 청크 저장

    private static String rel(Block b) {
        return (b.getX() & 15) + "," + b.getY() + "," + (b.getZ() & 15);
    }

    private boolean isElevator(Block b) {
        if (b.getType() != block()) return false;
        String s = b.getChunk().getPersistentDataContainer().get(chunkKey, PersistentDataType.STRING);
        if (s == null || s.isEmpty()) return false;
        String k = rel(b);
        for (String part : s.split(";")) if (part.equals(k)) return true;
        return false;
    }

    private void mark(Block b, boolean on) {
        Chunk c = b.getChunk();
        PersistentDataContainer pdc = c.getPersistentDataContainer();
        String s = pdc.getOrDefault(chunkKey, PersistentDataType.STRING, "");
        String k = rel(b);
        StringBuilder out = new StringBuilder();
        for (String part : s.split(";")) {
            if (part.isEmpty() || part.equals(k)) continue;
            if (out.length() > 0) out.append(';');
            out.append(part);
        }
        if (on) {
            if (out.length() > 0) out.append(';');
            out.append(k);
        }
        if (out.length() == 0) pdc.remove(chunkKey);
        else pdc.set(chunkKey, PersistentDataType.STRING, out.toString());
    }

    // ------------------------------------------------------------ 설치 · 파괴

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        if (!isItem(e.getItemInHand())) return;
        mark(e.getBlockPlaced(), true);
        e.getPlayer().sendActionBar(Text.c("&e엘리베이터 블록 &7설치 · 점프하면 위로, 웅크리면 아래로"));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Block b = e.getBlock();
        if (!isElevator(b)) return;
        mark(b, false);
        e.setDropItems(false);
        if (e.getPlayer().getGameMode() != org.bukkit.GameMode.CREATIVE)
            b.getWorld().dropItemNaturally(b.getLocation().add(0.5, 0.5, 0.5), item(1));
    }

    @EventHandler(ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent e) {
        e.blockList().removeIf(this::isElevator);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent e) {
        e.blockList().removeIf(this::isElevator);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPiston(BlockPistonExtendEvent e) {
        for (Block b : e.getBlocks()) if (isElevator(b)) { e.setCancelled(true); return; }
    }

    @EventHandler(ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent e) {
        for (Block b : e.getBlocks()) if (isElevator(b)) { e.setCancelled(true); return; }
    }

    // ------------------------------------------------------------ 이동

    @EventHandler(ignoreCancelled = true)
    public void onJump(PlayerJumpEvent e) {
        move(e.getPlayer(), 1);
    }

    @EventHandler(ignoreCancelled = true)
    public void onSneak(PlayerToggleSneakEvent e) {
        if (!e.isSneaking()) return;
        move(e.getPlayer(), -1);
    }

    private void move(Player p, int dir) {
        Block under = p.getLocation().getBlock().getRelative(BlockFace.DOWN);
        // 블록 위 가장자리(반 블록 · 카펫 등)에 서 있을 때도 아래 블록 확인
        if (!isElevator(under)) {
            under = p.getLocation().subtract(0, 0.2, 0).getBlock();
            if (!isElevator(under)) return;
        }
        long now = System.currentTimeMillis();
        Long last = cooldown.get(p.getUniqueId());
        if (last != null && now - last < 300) return;

        int r = range();
        int minY = p.getWorld().getMinHeight(), maxY = p.getWorld().getMaxHeight() - 3;
        for (int i = 1; i <= r; i++) {
            int y = under.getY() + i * dir;
            if (y < minY || y > maxY) break;
            Block b = under.getWorld().getBlockAt(under.getX(), y, under.getZ());
            if (!isElevator(b)) continue;
            if (!b.getRelative(BlockFace.UP).isPassable() || !b.getRelative(BlockFace.UP, 2).isPassable()) continue;
            cooldown.put(p.getUniqueId(), now);
            Location to = b.getLocation().add(0.5, 1.0, 0.5);
            to.setYaw(p.getLocation().getYaw());
            to.setPitch(p.getLocation().getPitch());
            p.setFallDistance(0);
            p.teleport(to);
            float vol = (float) plugin.getConfig().getDouble("elevator.sound-volume", 0.2);
            p.playSound(to, Sound.ENTITY_ENDERMAN_TELEPORT, vol, dir > 0 ? 1.4f : 0.9f);
            p.getWorld().spawnParticle(Particle.PORTAL, to.clone().add(0, 0.5, 0), 20, 0.3, 0.5, 0.3, 0.1);
            return;
        }
    }

    public void quit(UUID id) { cooldown.remove(id); }
}
