package com.ch.play.shop;

import com.ch.play.CHPlay;
import com.ch.play.Mythic;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.EquipmentSlot;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * MythicMobs NPC 우클릭 → 상점 · 명령어 (config npc-links)
 *   npc_merchant: "shop:자원"   → 상점 열기
 *   npc_blacksmith: "cmd:강화"  → 플레이어가 /강화 친 것처럼
 */
public final class NpcLinks implements Listener {
    private static final Map<String, String> DEF = Map.of(
            "npc_merchant", "shop:자원",
            "npc_blacksmith", "cmd:강화",
            "npc_librarian", "shop:희귀",
            "npc_farmer", "shop:요리");
    private final CHPlay plugin;
    private final Map<UUID, Long> last = new HashMap<>();

    public NpcLinks(CHPlay plugin) {
        this.plugin = plugin;
        hookModelEngine();
    }

    /** ModelEngine 모델을 클릭하면 바닐라 이벤트가 안 올 수 있어서 ModelEngine 이벤트도 받아요 (리플렉션) */
    @SuppressWarnings("unchecked")
    private void hookModelEngine() {
        if (!Bukkit.getPluginManager().isPluginEnabled("ModelEngine")) return;
        try {
            Class<? extends org.bukkit.event.Event> cls = (Class<? extends org.bukkit.event.Event>)
                    Class.forName("com.ticxo.modelengine.api.events.BaseEntityInteractEvent");
            Bukkit.getPluginManager().registerEvent(cls, this, EventPriority.MONITOR, (l, ev) -> {
                if (!cls.isInstance(ev)) return;
                try {
                    Player p = (Player) ev.getClass().getMethod("getPlayer").invoke(ev);
                    try {
                        Object slot = ev.getClass().getMethod("getSlot").invoke(ev);
                        if (slot != null && !"HAND".equals(slot.toString())) return;
                    } catch (NoSuchMethodException ignored) {
                    }
                    Object base = ev.getClass().getMethod("getBaseEntity").invoke(ev);
                    Object orig = base.getClass().getMethod("getOriginal").invoke(base);
                    if (orig instanceof Entity ent) handle(p, ent);
                } catch (Throwable ignored) {
                }
            }, plugin, false);
            plugin.getLogger().info("NPC 연결: ModelEngine 클릭도 받아요.");
        } catch (Throwable t) {
            plugin.getLogger().warning("NPC 연결: ModelEngine 클릭 연결 실패 (" + t + ")");
        }
    }

    private String linkOf(String type) {
        ConfigurationSection s = plugin.getConfig().getConfigurationSection("npc-links");
        if (s != null && s.contains(type)) return s.getString(type, "");
        return DEF.getOrDefault(type, "");
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onInteract(PlayerInteractEntityEvent e) {
        if (e instanceof PlayerInteractAtEntityEvent) return; // 같은 클릭이 두 번 오는 것 막기
        if (e.getHand() != EquipmentSlot.HAND) return;
        handle(e.getPlayer(), e.getRightClicked());
    }

    private void handle(Player p, Entity ent) {
        boolean dbg = plugin.getConfig().getBoolean("npc-links-debug", true);
        if (!Mythic.available()) {
            if (dbg) plugin.getLogger().info("[NPC 디버그] MythicMobs 없음");
            return;
        }
        String type = Mythic.type(ent);
        if (dbg) plugin.getLogger().info("[NPC 디버그] " + p.getName() + " 클릭: " + ent.getType() + " / 몹=" + type);
        if (type == null) return;
        String link = linkOf(type);
        if (link == null || link.isBlank()) return;
        long now = System.currentTimeMillis();
        Long prev = last.get(p.getUniqueId());
        if (prev != null && now - prev < 500) return;
        last.put(p.getUniqueId(), now);
        if (dbg) plugin.getLogger().info("[NPC 디버그] 연결 실행: " + link);
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (link.startsWith("shop:")) {
                String id = link.substring(5);
                if (plugin.shop() != null && plugin.shop().exists(id)) plugin.shop().open(p, id);
                else plugin.msg(p, "&c아직 준비 중인 상점이에요.");
            } else if (link.startsWith("cmd:")) {
                p.performCommand(link.substring(4));
            }
        });
    }
}
