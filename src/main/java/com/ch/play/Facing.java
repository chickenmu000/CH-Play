package com.ch.play;

import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

/** CH 블록(작업장 · 음식통 · 조리대 · 펠 침대)을 놓을 때 바라보는 방향을 기억해요 (청크에 저장) */
public final class Facing implements Listener {

    private static NamespacedKey key(Block b) {
        return new NamespacedKey("ch-play", ("face_" + b.getX() + "_" + b.getY() + "_" + b.getZ()).replace('-', 'm'));
    }

    /** 이 블록에 놓인 모델의 방향 (기억 없으면 0) */
    public static float yaw(Block b) {
        Float f = b.getChunk().getPersistentDataContainer().get(key(b), PersistentDataType.FLOAT);
        return f == null ? 0 : f;
    }

    /** 블록 가운데 바닥 위치 + 방향 */
    public static Location at(Block b) {
        Location l = b.getLocation().add(0.5, 0, 0.5);
        l.setYaw(yaw(b));
        return l;
    }

    /** 모델을 그 방향으로 돌려요 */
    public static void apply(Entity e, float yaw) {
        if (e == null) return;
        e.setRotation(yaw, 0);
        if (e instanceof LivingEntity le) {
            le.setBodyYaw(yaw);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        ItemStack it = e.getItemInHand();
        if (it == null || !it.hasItemMeta()) return;
        boolean ours = false;
        for (NamespacedKey k : it.getItemMeta().getPersistentDataContainer().getKeys())
            if (k.getNamespace().equals("ch-play")) { ours = true; break; }
        if (!ours) return;
        // 놓은 사람 쪽을 보게, 90도 단위로 (config.yml model-facing-offset 으로 더 돌릴 수 있어요)
        float off = (float) org.bukkit.plugin.java.JavaPlugin.getPlugin(CHPlay.class).getConfig().getDouble("model-facing-offset", 0);
        float yaw = Math.round((e.getPlayer().getLocation().getYaw() + off) / 90f) * 90f;
        yaw = ((yaw % 360f) + 360f) % 360f;
        if (yaw > 180f) yaw -= 360f;
        Block b = e.getBlockPlaced();
        b.getChunk().getPersistentDataContainer().set(key(b), PersistentDataType.FLOAT, yaw);
    }
}
