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
            "npc_farmer", "shop:요리",
            "npc_artist", "cmd:치장상점",
            "npc_lumberjack", "cmd:가구상점",
            "npc_huntress", "shop:악기");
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
                boolean dbg = plugin.getConfig().getBoolean("npc-links-debug", false);
                try {
                    if (dbg) plugin.getLogger().info("[NPC 디버그] ME 이벤트 " + ev.getClass().getSimpleName()
                            + (Bukkit.isPrimaryThread() ? "" : " (다른 스레드)"));
                    Player p = (Player) call(ev, "getPlayer");
                    Object slot = call(ev, "getSlot", "getHand");
                    if (slot != null && !slot.toString().contains("HAND")) return;
                    if (slot != null && slot.toString().contains("OFF")) return;
                    Object base = call(ev, "getBaseEntity", "getEntity");
                    Object orig = base instanceof Entity ? base : call(base, "getOriginal", "getEntity", "getBukkitEntity");
                    if (dbg) plugin.getLogger().info("[NPC 디버그] ME 대상: " + (orig == null ? "없음 (" + (base == null ? "null" : base.getClass().getName()) + ")" : orig));
                    if (orig instanceof Entity ent && p != null) Bukkit.getScheduler().runTask(plugin, () -> handle(p, ent));
                } catch (Throwable t) {
                    if (dbg) plugin.getLogger().warning("[NPC 디버그] ME 이벤트 처리 실패: " + t);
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

    /** ModelEngine 모델 id 목록 (없으면 빈 목록) */
    private static java.util.List<String> modelIds(Entity ent) {
        java.util.List<String> out = new java.util.ArrayList<>();
        try {
            Class<?> api = Class.forName("com.ticxo.modelengine.api.ModelEngineAPI");
            Object me = null;
            try {
                me = api.getMethod("getModeledEntity", Entity.class).invoke(null, ent);
            } catch (NoSuchMethodException e) {
                me = api.getMethod("getModeledEntity", UUID.class).invoke(null, ent.getUniqueId());
            }
            if (me == null) return out;
            Object models = me.getClass().getMethod("getModels").invoke(me);
            if (models instanceof Map<?, ?> m) for (Object k : m.keySet()) out.add(String.valueOf(k));
        } catch (Throwable ignored) {
        }
        return out;
    }

    /** 이름 후보 중 있는 메서드를 불러요 */
    private static Object call(Object o, String... names) throws Exception {
        if (o == null) return null;
        for (String n : names) {
            try {
                var m = o.getClass().getMethod(n);
                m.setAccessible(true);
                return m.invoke(o);
            } catch (NoSuchMethodException ignored) {
            }
        }
        StringBuilder sb = new StringBuilder();
        for (var m : o.getClass().getMethods()) if (m.getParameterCount() == 0) sb.append(m.getName()).append(' ');
        throw new NoSuchMethodException(String.join("/", names) + " 없음. 있는 것: " + sb);
    }

    private void handle(Player p, Entity ent) {
        boolean dbg = plugin.getConfig().getBoolean("npc-links-debug", false);
        if (!Mythic.available()) {
            if (dbg) plugin.getLogger().info("[NPC 디버그] MythicMobs 없음");
            return;
        }
        String type = Mythic.type(ent);
        java.util.List<String> models = modelIds(ent);
        if (dbg) plugin.getLogger().info("[NPC 디버그] " + p.getName() + " 클릭: " + ent.getType() + " / 몹=" + type + " / 모델=" + models);
        // 보이는 모델 이름을 먼저 봐요 (npc_merchant 모델 = 상인)
        String link = "";
        for (String m : models) {
            link = linkOf(m);
            if (link != null && !link.isBlank()) break;
        }
        if ((link == null || link.isBlank()) && type != null) link = linkOf(type);
        final String fl = link;
        if (fl == null || fl.isBlank()) return;
        long now = System.currentTimeMillis();
        Long prev = last.get(p.getUniqueId());
        if (prev != null && now - prev < 500) return;
        last.put(p.getUniqueId(), now);
        if (dbg) plugin.getLogger().info("[NPC 디버그] 연결 실행: " + fl);
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (fl.startsWith("shop:")) {
                String id = fl.substring(5);
                if (plugin.shop() != null && plugin.shop().exists(id)) plugin.shop().open(p, id);
                else plugin.msg(p, "&c아직 준비 중인 상점이에요.");
            } else if (fl.startsWith("cmd:")) {
                p.performCommand(fl.substring(4));
            }
        });
    }
}
