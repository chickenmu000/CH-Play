package com.ch.play.life;

import com.ch.play.CHPlay;
import com.ch.play.Text;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

import java.util.*;

/**
 * 1:1 거래 (아이템 + 돈)
 *  요청 → 상대가 수락 → 두 사람에게 같은 거래창
 *  왼쪽 16칸 = 내가 줄 것, 오른쪽 16칸 = 상대가 줄 것 (보기만)
 *  돈 버튼으로 금액, 둘 다 [준비] → 3초 뒤 거래. 무엇이든 바뀌면 준비가 풀려요.
 */
public final class TradeService implements Listener {

    private final CHPlay plugin;
    private final PlayerMenuService menu;

    /** 받는 사람 → (보낸 사람 → 시각) */
    private final Map<UUID, Map<UUID, Long>> requests = new HashMap<>();
    private final Map<UUID, Session> sessions = new HashMap<>();

    private static final int[] MINE = {0, 1, 2, 3, 9, 10, 11, 12, 18, 19, 20, 21, 27, 28, 29, 30};
    private static final int[] THEIRS = {5, 6, 7, 8, 14, 15, 16, 17, 23, 24, 25, 26, 32, 33, 34, 35};
    private static final long[] STEPS = {100, 1000, 10000, 100000};

    public TradeService(CHPlay plugin, PlayerMenuService menu) {
        this.plugin = plugin;
        this.menu = menu;
    }

    private double range() { return plugin.getConfig().getDouble("player-menu.range", 8); }

    private boolean near(Player a, Player b) {
        return a.getWorld() == b.getWorld() && a.getLocation().distanceSquared(b.getLocation()) <= range() * range();
    }

    private boolean eco() { return plugin.economy() != null && plugin.economy().ok(); }

    // ------------------------------------------------------------------ 요청

    public void request(Player from, Player to) {
        if (to == null || to.equals(from)) return;
        if (sessions.containsKey(from.getUniqueId()) || sessions.containsKey(to.getUniqueId())) {
            menu.say(from, "&c지금은 거래 중이라 요청할 수 없어요.", false);
            return;
        }
        if (!near(from, to)) {
            menu.say(from, "&7조금 더 가까이 가 주세요.", false);
            return;
        }
        // 상대도 나에게 요청했으면 바로 시작
        Map<UUID, Long> mine = requests.get(from.getUniqueId());
        if (mine != null && mine.remove(to.getUniqueId()) != null) {
            start(to, from);
            return;
        }
        requests.computeIfAbsent(to.getUniqueId(), k -> new HashMap<>()).put(from.getUniqueId(), System.currentTimeMillis());
        menu.say(from, "&a" + menu.label(to) + "&a에게 거래를 요청했어요.", true);
        to.sendMessage(Text.c(plugin.getConfig().getString("prefix", "") + "&e" + menu.label(from) + "&e님이 거래를 요청했어요!")
                .append(Text.c(" &a&l[수락]").clickEvent(ClickEvent.runCommand("/거래수락 " + from.getName()))
                        .hoverEvent(HoverEvent.showText(Text.c("&a거래창을 열어요"))))
                .append(Text.c(" &c&l[거절]").clickEvent(ClickEvent.runCommand("/거래거절 " + from.getName()))));
        to.sendActionBar(Text.c("&e" + menu.label(from) + " &7거래 요청 · &a/거래수락"));
        to.playSound(to.getLocation(), Sound.BLOCK_NOTE_BLOCK_BELL, 0.2f, 1.4f);
    }

    private UUID pick(Player to, String name) {
        Map<UUID, Long> m = requests.get(to.getUniqueId());
        if (m == null) return null;
        long now = System.currentTimeMillis();
        m.values().removeIf(t -> now - t > 60_000);
        UUID found = null;
        for (UUID id : m.keySet()) {
            Player f = Bukkit.getPlayer(id);
            if (f == null) continue;
            if (name == null || name.isEmpty() || f.getName().equalsIgnoreCase(name) || menu.label(f).equalsIgnoreCase(name)) found = id;
        }
        return found;
    }

    public void answer(Player to, String name, boolean yes) {
        UUID id = pick(to, name);
        if (id == null) {
            plugin.msg(to, "&7받은 거래 요청이 없어요.");
            return;
        }
        requests.get(to.getUniqueId()).remove(id);
        Player from = Bukkit.getPlayer(id);
        if (from == null) {
            plugin.msg(to, "&7요청한 사람이 나갔어요.");
            return;
        }
        if (!yes) {
            plugin.msg(to, "&7거래를 거절했어요.");
            plugin.msg(from, "&c" + menu.label(to) + "&c이(가) 거래를 거절했어요.");
            return;
        }
        if (!near(from, to)) {
            plugin.msg(to, "&7서로 조금 더 가까이 가 주세요.");
            plugin.msg(from, "&7" + menu.label(to) + "&7이(가) 수락했지만 너무 멀어요.");
            return;
        }
        if (sessions.containsKey(from.getUniqueId()) || sessions.containsKey(to.getUniqueId())) {
            plugin.msg(to, "&c지금은 거래할 수 없어요.");
            return;
        }
        start(from, to);
    }

    // ------------------------------------------------------------------ 거래창

    private final class Session {
        final UUID[] who = new UUID[2];
        final ItemStack[][] offer = {new ItemStack[16], new ItemStack[16]};
        final long[] money = new long[2];
        final boolean[] ready = new boolean[2];
        final View[] views = new View[2];
        int countdown = -1;
        int task = -1;
        boolean done;

        int side(UUID id) { return who[0].equals(id) ? 0 : 1; }
    }

    private final class View implements InventoryHolder {
        final Session s;
        final int side;
        Inventory inv;
        View(Session s, int side) {
            this.s = s;
            this.side = side;
        }
        @Override public Inventory getInventory() { return inv; }
    }

    private void start(Player a, Player b) {
        Session s = new Session();
        s.who[0] = a.getUniqueId();
        s.who[1] = b.getUniqueId();
        sessions.put(a.getUniqueId(), s);
        sessions.put(b.getUniqueId(), s);
        for (int i = 0; i < 2; i++) {
            Player me = i == 0 ? a : b, other = i == 0 ? b : a;
            View v = new View(s, i);
            v.inv = Bukkit.createInventory(v, 54, Text.c("&8거래  &f" + menu.label(me) + " &8⇄ &f" + menu.label(other)));
            s.views[i] = v;
            render(s, i);
            me.openInventory(v.inv);
            me.playSound(me.getLocation(), Sound.BLOCK_CHEST_OPEN, 0.2f, 1.2f);
        }
    }

    private Player player(Session s, int side) { return Bukkit.getPlayer(s.who[side]); }

    private void render(Session s, int side) {
        Inventory inv = s.views[side].inv;
        int o = 1 - side;
        Player other = player(s, o);
        String oname = other == null ? "상대" : menu.label(other);
        ItemStack bar = Text.item(Material.BLACK_STAINED_GLASS_PANE, " ", List.of());
        ItemStack mid = Text.item(Material.PURPLE_STAINED_GLASS_PANE, " ", List.of());
        // 가운데 줄
        for (int r = 0; r < 4; r++) inv.setItem(r * 9 + 4, mid);
        // 내 칸 (이미 들어 있는 건 그대로), 상대 칸
        for (int i = 0; i < 16; i++) {
            ItemStack cur = inv.getItem(MINE[i]);
            ItemStack want = s.offer[side][i];
            if (!Objects.equals(cur, want)) inv.setItem(MINE[i], want == null ? null : want.clone());
            ItemStack th = s.offer[o][i];
            inv.setItem(THEIRS[i], th == null ? Text.item(Material.LIGHT_GRAY_STAINED_GLASS_PANE, "&8" + oname + "의 빈 칸", List.of()) : th.clone());
        }
        // 돈
        for (int i = 36; i < 54; i++) inv.setItem(i, bar);
        if (eco()) {
            Player me = player(s, side);
            long bal = me == null ? 0 : (long) Math.floor(plugin.economy().balance(me));
            for (int i = 0; i < STEPS.length; i++) {
                long st = STEPS[i];
                String lbl = st >= 10000 ? (st / 10000) + "만" : Text.money(st);
                inv.setItem(36 + i, Text.item(i < 2 ? Material.GOLD_NUGGET : Material.GOLD_INGOT, "&e+" + lbl + "원",
                        List.of("&7좌클릭: +" + lbl + "원", "&7우클릭: -" + lbl + "원", "&8가진 돈 " + Text.money(bal) + "원")));
            }
            inv.setItem(45, Text.item(Material.SUNFLOWER, "&6내가 줄 돈: &f" + Text.money(s.money[side]) + "원",
                    List.of("&8가진 돈 " + Text.money(bal) + "원", "", "&7클릭: 0원으로")));
            inv.setItem(50, Text.item(Material.GOLD_BLOCK, "&6" + oname + "이(가) 줄 돈: &f" + Text.money(s.money[o]) + "원", List.of()));
        }
        // 준비
        boolean mr = s.ready[side], or = s.ready[o];
        inv.setItem(47, Text.item(mr ? Material.LIME_CONCRETE : Material.YELLOW_CONCRETE, mr ? "&a준비 완료 &7(클릭: 취소)" : "&e준비하기",
                List.of("&7둘 다 준비하면 3초 뒤 거래돼요", "&7무엇이든 바뀌면 준비가 풀려요")));
        inv.setItem(51, Text.item(or ? Material.LIME_CONCRETE : Material.GRAY_CONCRETE, or ? "&a" + oname + " 준비 완료" : "&7" + oname + " 고르는 중", List.of()));
        String center = s.countdown >= 0 ? "&a" + s.countdown + "초 뒤 거래!" : mr && or ? "&a곧 거래돼요" : "&f둘 다 준비하면 거래";
        ItemStack c = Text.item(s.countdown >= 0 ? Material.CLOCK : Material.NETHER_STAR, center, List.of());
        if (s.countdown > 0) c.setAmount(s.countdown);
        inv.setItem(49, c);
        inv.setItem(53, Text.item(Material.BARRIER, "&c거래 취소", List.of("&7넣은 건 돌려받아요")));
        inv.setItem(40, mid);
        inv.setItem(31, mid);
    }

    private void renderBoth(Session s) {
        for (int i = 0; i < 2; i++) render(s, i);
    }

    /** 무엇이든 바뀌면 준비 해제 */
    private void changed(Session s) {
        s.ready[0] = s.ready[1] = false;
        stopCountdown(s);
        renderBoth(s);
    }

    private void stopCountdown(Session s) {
        if (s.task != -1) Bukkit.getScheduler().cancelTask(s.task);
        s.task = -1;
        s.countdown = -1;
    }

    private void readOffer(Session s, int side) {
        Inventory inv = s.views[side].inv;
        for (int i = 0; i < 16; i++) {
            ItemStack it = inv.getItem(MINE[i]);
            s.offer[side][i] = it == null || it.getType().isAir() ? null : it.clone();
        }
    }

    private static int mineIndex(int raw) {
        for (int i = 0; i < MINE.length; i++) if (MINE[i] == raw) return i;
        return -1;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onClick(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder() instanceof View v)) return;
        if (!(e.getWhoClicked() instanceof Player p)) return;
        Session s = v.s;
        if (s.done) {
            e.setCancelled(true);
            return;
        }
        int raw = e.getRawSlot();
        boolean top = raw >= 0 && raw < 54;
        int side = v.side;

        if (e.getClick() == ClickType.DOUBLE_CLICK) {
            e.setCancelled(true);
            return;
        }
        if (!top) {
            if (e.isShiftClick()) {
                // 내 칸 빈 곳으로
                e.setCancelled(true);
                ItemStack cur = e.getCurrentItem();
                if (cur == null || cur.getType().isAir()) return;
                for (int slot : MINE) {
                    if (v.inv.getItem(slot) == null) {
                        v.inv.setItem(slot, cur.clone());
                        e.setCurrentItem(null);
                        Bukkit.getScheduler().runTask(plugin, () -> {
                            readOffer(s, side);
                            changed(s);
                        });
                        return;
                    }
                }
            }
            return;
        }
        if (mineIndex(raw) >= 0) {
            if (e.getClick() == ClickType.NUMBER_KEY || e.getClick() == ClickType.SWAP_OFFHAND) {
                // 핫바 바꾸기도 내 칸이면 OK
            }
            Bukkit.getScheduler().runTask(plugin, () -> {
                readOffer(s, side);
                changed(s);
            });
            return;
        }
        e.setCancelled(true);
        // 돈 버튼
        if (raw >= 36 && raw < 40 && eco()) {
            long st = STEPS[raw - 36];
            long bal = (long) Math.floor(plugin.economy().balance(p));
            long nv = e.isRightClick() ? Math.max(0, s.money[side] - st) : Math.min(bal, s.money[side] + st);
            if (!e.isRightClick() && s.money[side] + st > bal) p.sendActionBar(Text.c("&c돈이 모자라요 &7(가진 돈 " + Text.money(bal) + "원)"));
            if (nv != s.money[side]) {
                s.money[side] = nv;
                p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.2f, 1.6f);
                changed(s);
            }
            return;
        }
        if (raw == 45 && eco()) {
            if (s.money[side] != 0) {
                s.money[side] = 0;
                changed(s);
            }
            return;
        }
        if (raw == 47) {
            s.ready[side] = !s.ready[side];
            p.playSound(p.getLocation(), s.ready[side] ? Sound.BLOCK_NOTE_BLOCK_PLING : Sound.BLOCK_NOTE_BLOCK_BASS, 0.2f, 1.4f);
            if (s.ready[0] && s.ready[1]) startCountdown(s);
            else stopCountdown(s);
            renderBoth(s);
            return;
        }
        if (raw == 53) {
            cancel(s, menu.label(p) + "&c이(가) 거래를 취소했어요.");
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onDrag(InventoryDragEvent e) {
        if (!(e.getView().getTopInventory().getHolder() instanceof View v)) return;
        for (int raw : e.getRawSlots()) {
            if (raw < 54 && mineIndex(raw) < 0) {
                e.setCancelled(true);
                return;
            }
        }
        Session s = v.s;
        Bukkit.getScheduler().runTask(plugin, () -> {
            readOffer(s, v.side);
            changed(s);
        });
    }

    private void startCountdown(Session s) {
        stopCountdown(s);
        s.countdown = 3;
        s.task = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (s.done) return;
            if (!(s.ready[0] && s.ready[1])) {
                stopCountdown(s);
                renderBoth(s);
                return;
            }
            if (s.countdown <= 0) {
                stopCountdown(s);
                finish(s);
                return;
            }
            for (int i = 0; i < 2; i++) {
                Player p = player(s, i);
                if (p != null) p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_HAT, 0.2f, 1.2f + (3 - s.countdown) * 0.2f);
            }
            renderBoth(s);
            s.countdown--;
        }, 0L, 20L).getTaskId();
    }

    private void finish(Session s) {
        Player a = player(s, 0), b = player(s, 1);
        if (a == null || b == null) {
            cancel(s, "&c상대가 나가서 거래가 취소됐어요.");
            return;
        }
        if (!near(a, b)) {
            cancel(s, "&c너무 멀어져서 거래가 취소됐어요.");
            return;
        }
        readOffer(s, 0);
        readOffer(s, 1);
        if (eco()) {
            if (plugin.economy().balance(a) < s.money[0] || plugin.economy().balance(b) < s.money[1]) {
                s.ready[0] = s.ready[1] = false;
                renderBoth(s);
                for (Player p : new Player[]{a, b}) plugin.msg(p, "&c누군가 돈이 모자라서 거래가 멈췄어요. 금액을 다시 정해 주세요.");
                return;
            }
        }
        s.done = true;
        // 돈
        if (eco()) {
            if (s.money[0] > 0 && plugin.economy().withdraw(a, s.money[0])) plugin.economy().deposit(b, s.money[0]);
            if (s.money[1] > 0 && plugin.economy().withdraw(b, s.money[1])) plugin.economy().deposit(a, s.money[1]);
        }
        // 아이템 (거래창 칸을 비우고 상대에게)
        for (int i = 0; i < 2; i++) for (int k = 0; k < 16; k++) s.views[i].inv.setItem(MINE[k], null);
        give(b, s.offer[0]);
        give(a, s.offer[1]);
        end(s);
        for (int i = 0; i < 2; i++) {
            Player p = player(s, i);
            if (p == null) continue;
            p.closeInventory();
            int got = count(s.offer[1 - i]);
            plugin.msg(p, "&a거래 완료! &7받은 아이템 " + got + "개" + (s.money[1 - i] > 0 ? " · 받은 돈 " + Text.money(s.money[1 - i]) + "원" : ""));
            p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.2f, 1.5f);
            if (plugin.achievements() != null) plugin.achievements().add(p, "trade", 1);
        }
        StringJoiner log = new StringJoiner(" / ");
        for (int i = 0; i < 2; i++) {
            StringJoiner j = new StringJoiner(",");
            for (ItemStack it : s.offer[i]) if (it != null) j.add(it.getType() + "x" + it.getAmount());
            log.add((i == 0 ? a.getName() : b.getName()) + ": " + j + " +" + s.money[i] + "원");
        }
        plugin.getLogger().info("[거래] " + log);
    }

    private static int count(ItemStack[] arr) {
        int n = 0;
        for (ItemStack it : arr) if (it != null) n += it.getAmount();
        return n;
    }

    private void give(Player p, ItemStack[] items) {
        for (ItemStack it : items) {
            if (it == null) continue;
            for (ItemStack left : p.getInventory().addItem(it.clone()).values()) p.getWorld().dropItemNaturally(p.getLocation(), left);
        }
    }

    /** 취소: 각자 넣은 걸 돌려받아요 */
    private void cancel(Session s, String why) {
        if (s.done) return;
        s.done = true;
        stopCountdown(s);
        for (int i = 0; i < 2; i++) {
            readOfferSafe(s, i);
            Player p = player(s, i);
            ItemStack[] mine = s.offer[i];
            for (int k = 0; k < 16; k++) s.views[i].inv.setItem(MINE[k], null);
            if (p != null) {
                give(p, mine);
                plugin.msg(p, why);
            } else {
                // 나간 사람 것은 그 자리에 떨어뜨리지 않고 다음에 받도록 상대 화면에서 이미 빠졌어요 → 로그만
                for (ItemStack it : mine) if (it != null) plugin.getLogger().warning("[거래] 나간 사람 물건 반환 실패: " + it);
            }
        }
        end(s);
        for (int i = 0; i < 2; i++) {
            Player p = player(s, i);
            if (p != null && p.getOpenInventory().getTopInventory().getHolder() instanceof View) p.closeInventory();
        }
    }

    private void readOfferSafe(Session s, int side) {
        try {
            readOffer(s, side);
        } catch (Throwable ignored) {
        }
    }

    private void end(Session s) {
        sessions.remove(s.who[0]);
        sessions.remove(s.who[1]);
    }

    @EventHandler
    public void onClose(InventoryCloseEvent e) {
        if (!(e.getInventory().getHolder() instanceof View v) || v.s.done) return;
        String name = e.getPlayer() instanceof Player p ? menu.label(p) : "상대";
        Bukkit.getScheduler().runTask(plugin, () -> cancel(v.s, "&c" + name + "&c이(가) 거래창을 닫아서 취소됐어요."));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Session s = sessions.get(e.getPlayer().getUniqueId());
        if (s != null) cancel(s, "&c상대가 나가서 거래가 취소됐어요.");
        requests.remove(e.getPlayer().getUniqueId());
    }

    /** 플러그인 끌 때 */
    public void cancelAll() {
        for (Session s : new HashSet<>(sessions.values())) cancel(s, "&c서버가 다시 시작돼서 거래가 취소됐어요.");
    }
}
