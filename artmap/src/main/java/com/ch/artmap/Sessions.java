package com.ch.artmap;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDismountEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

import java.util.*;

/** 그리기: 왼쪽 클릭 = 한 칸 · 오른쪽 누르고 있기 = 선 */
public final class Sessions implements Listener {

    private final ArtMapPlugin plugin;
    private final Map<UUID, PaintSession> sessions = new HashMap<>();

    public Sessions(ArtMapPlugin plugin) {
        this.plugin = plugin;
    }

    public PaintSession of(UUID id) {
        return sessions.get(id);
    }

    public Collection<PaintSession> all() {
        return sessions.values();
    }

    public PaintSession onEasel(Easel e) {
        for (PaintSession s : sessions.values()) if (s.easel == e) return s;
        return null;
    }

    // ------------------------------------------------------------------ 앉기 · 일어나기

    public void start(Player p, Easel e, ArtStore.Art art) {
        stop(p, false);
        ArmorStand seat = p.getWorld().spawn(e.seat(), ArmorStand.class, a -> {
            a.setMarker(true);
            a.setInvisible(true);
            a.setGravity(false);
            a.setInvulnerable(true);
            a.setPersistent(false);
            a.setSmall(true);
            a.getPersistentDataContainer().set(plugin.seatKey(), org.bukkit.persistence.PersistentDataType.BYTE, (byte) 1);
        });
        ItemFrame frame = e.frame(plugin.easelKey());
        PaintSession s = new PaintSession(p, e, art, seat, frame);
        sessions.put(p.getUniqueId(), s);
        seat.addPassenger(p);
        p.playSound(p.getLocation(), Sound.BLOCK_WOOD_PLACE, 0.6f, 1.4f);
        plugin.msg(p, "&a그림판에 앉았어요! &7염료나 블록을 들고 &f왼쪽 클릭 &7= 한 칸, &f오른쪽 꾹 &7= 선 긋기");
        plugin.msg(p, "&7깃털 = 밝게 · 석탄 = 어둡게 · 양동이 = 채우기(왼손 색) · 스펀지 = 지우개 · 유리병 = 색 보기");
        plugin.msg(p, "&7다 그렸으면 &f/그림 저장 <제목> &7· 되돌리기 &f/그림 되돌리기 &7· 일어나기 &fShift");
    }

    public void stop(Player p, boolean say) {
        PaintSession s = sessions.remove(p.getUniqueId());
        if (s == null) return;
        if (s.seat.isValid()) {
            s.seat.eject();
            s.seat.remove();
        }
        plugin.store().flush();
        if (say) plugin.msg(p, "&7그림판에서 일어났어요. 캔버스는 이젤에 그대로 있어요.");
    }

    public void stopAll() {
        for (PaintSession s : new ArrayList<>(sessions.values())) stop(s.player, false);
    }

    // ------------------------------------------------------------------ 매 틱

    public void tick() {
        int res = plugin.resolution();
        for (PaintSession s : new ArrayList<>(sessions.values())) {
            if (!s.player.isOnline() || !s.seat.isValid() || !s.seat.getPassengers().contains(s.player)) {
                stop(s.player, false);
                continue;
            }
            int ox = s.cursorX(), oy = s.cursorY();
            s.aim(res);
            if (ox != s.cursorX() || oy != s.cursorY()) s.art.version++; // 커서 다시 그리기
            ItemStack hand = s.player.getInventory().getItemInMainHand();
            s.player.sendActionBar(plugin.text(toolHint(hand)));
        }
    }

    private String toolHint(ItemStack hand) {
        Material m = hand.getType();
        if (m == Material.FEATHER) return "&f깃털 &7: 밝게";
        if (m == Material.COAL || m == Material.CHARCOAL) return "&8석탄 &7: 어둡게";
        if (m == Material.BUCKET) return "&b양동이 &7: 채우기 (왼손 색)";
        if (m == Material.SPONGE || m == Material.WET_SPONGE) return "&e스펀지 &7: 지우개";
        if (m == Material.GLASS_BOTTLE) return "&f유리병 &7: 색 보기";
        int c = Palette.colorOf(hand);
        if (c >= 0) return "&" + Palette.hex((byte) c) + "■ &7칠하기";
        return "&7염료나 블록을 들어 보세요";
    }

    // ------------------------------------------------------------------ 클릭

    @EventHandler(priority = EventPriority.LOW)
    public void onSwing(PlayerAnimationEvent e) {
        if (e.getAnimationType() != PlayerAnimationType.ARM_SWING) return;
        PaintSession s = sessions.get(e.getPlayer().getUniqueId());
        if (s == null) return;
        if (System.currentTimeMillis() - s.lastRight < 120) return; // 오른쪽 클릭 때 같이 오는 팔 휘두르기
        paint(s, false);
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onRight(PlayerInteractEvent e) {
        PaintSession s = sessions.get(e.getPlayer().getUniqueId());
        if (s == null) return;
        if (e.getAction() == Action.RIGHT_CLICK_AIR || e.getAction() == Action.RIGHT_CLICK_BLOCK) {
            e.setCancelled(true);
            s.lastRight = System.currentTimeMillis();
            if (e.getHand() == EquipmentSlot.HAND) paint(s, true);
        } else if (e.getAction() == Action.LEFT_CLICK_BLOCK) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onRightEntity(PlayerInteractEntityEvent e) {
        PaintSession s = sessions.get(e.getPlayer().getUniqueId());
        if (s == null) return;
        e.setCancelled(true);
        s.lastRight = System.currentTimeMillis();
        if (e.getHand() == EquipmentSlot.HAND) paint(s, true);
    }

    @EventHandler
    public void onDismount(EntityDismountEvent e) {
        if (e.getEntity() instanceof Player p && sessions.containsKey(p.getUniqueId())) {
            Bukkit.getScheduler().runTask(plugin, () -> stop(p, true));
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        stop(e.getPlayer(), false);
    }

    @EventHandler
    public void onTeleport(PlayerTeleportEvent e) {
        PaintSession s = sessions.get(e.getPlayer().getUniqueId());
        if (s != null && e.getCause() != PlayerTeleportEvent.TeleportCause.UNKNOWN) stop(e.getPlayer(), false);
    }

    // ------------------------------------------------------------------ 칠하기

    private void paint(PaintSession s, boolean right) {
        int res = plugin.resolution();
        s.aim(res);
        int x = s.cursorX(), y = s.cursorY();
        if (x < 0) return;
        Player p = s.player;
        ItemStack hand = p.getInventory().getItemInMainHand();
        Material m = hand.getType();
        long now = System.currentTimeMillis();
        boolean continuing = right && now - s.lastStroke < 350 && s.lastX >= 0;
        if (!continuing) s.snapshot();
        s.lastStroke = now;

        if (m == Material.GLASS_BOTTLE) {
            byte b = get(s, x, y);
            p.sendActionBar(plugin.text("&7이 칸 색: &" + Palette.hex(b) + "■■■ &7(" + Palette.hex(b) + ")"));
            return;
        }
        if (m == Material.BUCKET) {
            int c = Palette.colorOf(p.getInventory().getItemInOffHand());
            if (c < 0) {
                p.sendActionBar(plugin.text("&c왼손에 칠할 염료나 블록을 들어 주세요."));
                return;
            }
            fill(s, x, y, (byte) c);
            done(s, Sound.ITEM_BUCKET_EMPTY);
            return;
        }
        java.util.function.IntBinaryOperator op;
        if (m == Material.FEATHER) op = (cx, cy) -> Palette.lighter(get(s, cx, cy));
        else if (m == Material.COAL || m == Material.CHARCOAL) op = (cx, cy) -> Palette.darker(get(s, cx, cy));
        else if (m == Material.SPONGE || m == Material.WET_SPONGE) op = (cx, cy) -> Palette.BLANK;
        else {
            int c = Palette.colorOf(hand);
            if (c < 0) return;
            op = (cx, cy) -> c;
        }
        if (continuing && (s.lastX != x || s.lastY != y)) line(s, s.lastX, s.lastY, x, y, op);
        else set(s, x, y, (byte) op.applyAsInt(x, y));
        s.lastX = x;
        s.lastY = y;
        done(s, null);
    }

    private void done(PaintSession s, Sound sound) {
        plugin.store().markDirty(s.art);
        if (sound != null) s.player.playSound(s.player.getLocation(), sound, 0.5f, 1.2f);
    }

    private byte get(PaintSession s, int x, int y) {
        int cell = 128 / plugin.resolution();
        return s.art.pixels[(y * cell) * 128 + x * cell];
    }

    private void set(PaintSession s, int x, int y, byte c) {
        int cell = 128 / plugin.resolution();
        for (int dy = 0; dy < cell; dy++)
            for (int dx = 0; dx < cell; dx++) s.art.pixels[(y * cell + dy) * 128 + x * cell + dx] = c;
    }

    private void line(PaintSession s, int x0, int y0, int x1, int y1, java.util.function.IntBinaryOperator op) {
        int dx = Math.abs(x1 - x0), dy = -Math.abs(y1 - y0), sx = x0 < x1 ? 1 : -1, sy = y0 < y1 ? 1 : -1, err = dx + dy;
        Set<Long> seen = new HashSet<>();
        while (true) {
            if (seen.add(((long) x0 << 32) | y0)) set(s, x0, y0, (byte) op.applyAsInt(x0, y0));
            if (x0 == x1 && y0 == y1) break;
            int e2 = 2 * err;
            if (e2 >= dy) { err += dy; x0 += sx; }
            if (e2 <= dx) { err += dx; y0 += sy; }
        }
    }

    private void fill(PaintSession s, int x, int y, byte c) {
        int res = plugin.resolution();
        byte target = get(s, x, y);
        if (target == c) return;
        ArrayDeque<int[]> q = new ArrayDeque<>();
        boolean[] seen = new boolean[res * res];
        q.add(new int[]{x, y});
        while (!q.isEmpty()) {
            int[] p = q.poll();
            int px = p[0], py = p[1];
            if (px < 0 || py < 0 || px >= res || py >= res || seen[py * res + px]) continue;
            seen[py * res + px] = true;
            if (get(s, px, py) != target) continue;
            set(s, px, py, c);
            q.add(new int[]{px + 1, py});
            q.add(new int[]{px - 1, py});
            q.add(new int[]{px, py + 1});
            q.add(new int[]{px, py - 1});
        }
    }

    public boolean undo(Player p) {
        PaintSession s = sessions.get(p.getUniqueId());
        if (s == null || s.undo.isEmpty()) return false;
        System.arraycopy(s.undo.pop(), 0, s.art.pixels, 0, s.art.pixels.length);
        plugin.store().markDirty(s.art);
        return true;
    }

    public void clear(PaintSession s) {
        s.snapshot();
        Arrays.fill(s.art.pixels, Palette.BLANK);
        plugin.store().markDirty(s.art);
    }

    /** 다른 플러그인 · 안전용: 앉는 의자 엔티티인지 */
    public boolean isSeat(Entity e) {
        return e.getPersistentDataContainer().has(plugin.seatKey(), org.bukkit.persistence.PersistentDataType.BYTE);
    }
}
