package com.ch.play.life;

import com.ch.play.CHPlay;
import com.ch.play.Net;
import com.ch.play.Text;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;

import java.util.*;

/**
 * 플레이어 메뉴: 상대를 마우스 휠 클릭 (모드) · /거래 <플레이어>
 *  - 정보 보기 · 돈 보내기 · 아이템 보내기
 *  서버 → 클라: pm|uuid|이름|별명|칭호|레벨|체력|최대체력|마을|커플|내돈|돈됨|전투력|인기도|남은횟수|하루횟수 · pm_msg|글|ok/fail
 *  클라 → 서버: pm_open|uuid · pm_money|uuid|금액 · pm_items|uuid · pm_party|uuid · pm_pop|uuid|up/down
 *  /송금 <플레이어> <금액>
 */
public final class PlayerMenuService implements Listener, TabExecutor {

    private final CHPlay plugin;
    /** 같은 사람에게 파티 초대 연타 막기 (3초) */
    private final java.util.Map<String, Long> partyAsk = new java.util.HashMap<>();

    public PlayerMenuService(CHPlay plugin) {
        this.plugin = plugin;
    }

    private double range() { return plugin.getConfig().getDouble("player-menu.range", 8); }

    private static String strip(String s) {
        return s == null ? "" : s.replaceAll("(?i)[&§]#[0-9a-f]{6}|[&§][0-9a-fk-orx]|<[^>]*>", "").trim();
    }

    private Object social() {
        try {
            org.bukkit.plugin.Plugin rpg = Bukkit.getPluginManager().getPlugin("CH-RPGcore");
            return rpg == null ? null : rpg.getClass().getMethod("social").invoke(rpg);
        } catch (Throwable t) {
            return null;
        }
    }

    private String call(String method, UUID id) {
        Object s = social();
        if (s == null) return "";
        try {
            Object r = s.getClass().getMethod(method, UUID.class).invoke(s, id);
            return r == null ? "" : String.valueOf(r);
        } catch (Throwable t) {
            return "";
        }
    }

    private String nick(Player p) { return strip(call("nick", p.getUniqueId())); }

    private static final net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer AMP =
            net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer.builder().character('&').hexColors().useUnusualXRepeatedCharacterHexFormat().build();

    /** 채팅용 이름: 칭호 + 별명(마크닉), 마우스를 올리면 정보 (마을 · 파티 채팅) */
    public net.kyori.adventure.text.Component chatName(Player p, String nameColor) {
        String title = call("titleOf", p.getUniqueId());
        String n = nick(p);
        net.kyori.adventure.text.Component name = AMP.deserialize(nameColor + (n.isEmpty() ? p.getName() : n))
                .append(n.isEmpty() ? net.kyori.adventure.text.Component.empty() : AMP.deserialize("&7(" + p.getName() + ")"));
        String hv = "&f" + (n.isEmpty() ? p.getName() : n + " &7(" + p.getName() + ")") + (title.isEmpty() ? "" : "\n&7칭호: " + title);
        name = name.hoverEvent(net.kyori.adventure.text.event.HoverEvent.showText(AMP.deserialize(hv)));
        return (title.isEmpty() ? net.kyori.adventure.text.Component.empty() : AMP.deserialize(title + " ")).append(name);
    }

    TradeService trade;

    public void setTrade(TradeService t) { this.trade = t; }

    public String label(Player p) {
        String n = nick(p);
        return n.isEmpty() ? p.getName() : n;
    }

    private static String clean(String s) {
        return s == null ? "" : s.replace("|", "/");
    }

    private Player find(String q) {
        Player p = Bukkit.getPlayerExact(q);
        if (p != null) return p;
        String ql = strip(q).toLowerCase(Locale.ROOT);
        for (Player o : Bukkit.getOnlinePlayers()) if (nick(o).toLowerCase(Locale.ROOT).equals(ql)) return o;
        return null;
    }

    private boolean near(Player a, Player b) {
        return a.getWorld() == b.getWorld() && a.getLocation().distanceSquared(b.getLocation()) <= range() * range();
    }

    private String village(Player p) {
        try {
            var v = plugin.villages() == null ? null : plugin.villages().of(p.getUniqueId());
            return v == null ? "" : v.name;
        } catch (Throwable t) {
            return "";
        }
    }

    private String partner(Player p) {
        try {
            var c = plugin.couples() == null ? null : plugin.couples().of(p.getUniqueId());
            if (c == null) return "";
            Player o = Bukkit.getPlayer(c.other(p.getUniqueId()));
            return (o != null ? label(o) : c.otherName(p.getUniqueId())) + (c.married ? " (결혼)" : "");
        } catch (Throwable t) {
            return "";
        }
    }

    // ------------------------------------------------------------------ 열기

    public void open(Player p, Player t) {
        if (t == null || !t.isOnline() || t.equals(p)) return;
        if (!near(p, t)) {
            plugin.msg(p, "&7조금 더 가까이 가 주세요.");
            return;
        }
        if (Net.modded(p)) {
            var a = t.getAttribute(Attribute.MAX_HEALTH);
            boolean eco = plugin.economy() != null && plugin.economy().ok();
            Net.send(p, String.join("|", "pm", t.getUniqueId().toString(), t.getName(), clean(nick(t)),
                    clean(call("titleOf", t.getUniqueId())), String.valueOf(t.getLevel()),
                    String.valueOf(Math.round(t.getHealth())), String.valueOf(Math.round(a == null ? 20 : a.getValue())),
                    clean(village(t)), clean(partner(t)),
                    eco ? String.valueOf((long) Math.floor(plugin.economy().balance(p))) : "0", eco ? "1" : "0",
                    String.valueOf(power(t)),
                    String.valueOf(plugin.popularity() == null ? 0 : plugin.popularity().score(t.getUniqueId())),
                    String.valueOf(plugin.popularity() == null ? 0 : plugin.popularity().left(p)),
                    String.valueOf(plugin.popularity() == null ? 0 : plugin.popularity().perDay())));
            return;
        }
        p.openInventory(new Menu(p, t).inv);
    }

    public void say(Player p, String text, boolean ok) {
        tell(p, text, ok);
    }

    private void tell(Player p, String text, boolean ok) {
        if (Net.modded(p)) Net.send(p, "pm_msg|" + clean(text) + "|" + (ok ? "ok" : "fail"));
        plugin.msg(p, text);
    }

    // ------------------------------------------------------------------ 돈

    public void sendMoney(Player p, Player t, long amount) {
        if (t == null || !t.isOnline() || t.equals(p)) {
            tell(p, "&c상대가 없어요.", false);
            return;
        }
        if (plugin.economy() == null || !plugin.economy().ok()) {
            tell(p, "&c돈 기능이 꺼져 있어요.", false);
            return;
        }
        if (amount <= 0) {
            tell(p, "&c1원 이상 보내 주세요.", false);
            return;
        }
        long max = plugin.getConfig().getLong("player-menu.max-money", 100_000_000L);
        if (amount > max) {
            tell(p, "&c한 번에 " + Text.money(max) + "원까지 보낼 수 있어요.", false);
            return;
        }
        if (plugin.economy().balance(p) < amount) {
            tell(p, "&c돈이 모자라요. &7(가진 돈 " + Text.money(Math.floor(plugin.economy().balance(p))) + "원)", false);
            return;
        }
        if (!plugin.economy().withdraw(p, amount)) {
            tell(p, "&c보내지 못했어요.", false);
            return;
        }
        if (!plugin.economy().deposit(t, amount)) {
            plugin.economy().deposit(p, amount); // 되돌리기
            tell(p, "&c보내지 못했어요.", false);
            return;
        }
        tell(p, "&a" + label(t) + "&a에게 &f" + Text.money(amount) + "원&a을 보냈어요.", true);
        plugin.msg(t, "&a" + label(p) + "&a에게서 &f" + Text.money(amount) + "원&a을 받았어요!");
        p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.2f, 1.2f);
        t.playSound(t.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.2f, 1.6f);
        plugin.getLogger().info("[송금] " + p.getName() + " -> " + t.getName() + " " + amount);
    }

    // ------------------------------------------------------------------ 상자 메뉴 (모드 없을 때)

    private final class Menu implements InventoryHolder {
        final Inventory inv;
        final UUID target;
        Menu(Player p, Player t) {
            target = t.getUniqueId();
            inv = Bukkit.createInventory(this, 27, Text.c("&8" + label(t)));
            ItemStack glass = Text.item(Material.BLACK_STAINED_GLASS_PANE, " ", List.of());
            for (int i = 0; i < 27; i++) inv.setItem(i, glass);
            ItemStack head = new ItemStack(Material.PLAYER_HEAD);
            SkullMeta m = (SkullMeta) head.getItemMeta();
            m.setOwningPlayer(t);
            m.displayName(Text.c("&f" + label(t) + (nick(t).isEmpty() ? "" : " &8(" + t.getName() + ")")));
            List<net.kyori.adventure.text.Component> l = new ArrayList<>();
            String title = call("titleOf", t.getUniqueId());
            if (!strip(title).isEmpty()) l.add(Text.c("&7칭호 &f" + title));
            l.add(Text.c("&7레벨 &f" + t.getLevel()));
            if (!village(t).isEmpty()) l.add(Text.c("&7마을 &f" + village(t)));
            if (!partner(t).isEmpty()) l.add(Text.c("&7커플 &d" + partner(t)));
            m.lore(l);
            head.setItemMeta(m);
            inv.setItem(11, head);
            inv.setItem(15, Text.item(Material.EMERALD, "&a거래 요청", List.of("&7상대가 수락하면 둘 다 거래창이 열려요", "&7아이템 · 돈을 같이 주고받아요")));
        }
        @Override public Inventory getInventory() { return inv; }
    }

    // ------------------------------------------------------------------ 아이템 보내기 상자

    private final class Box implements InventoryHolder {
        final Inventory inv;
        final UUID target;
        boolean sent;
        Box(Player p, Player t) {
            target = t.getUniqueId();
            inv = Bukkit.createInventory(this, 54, Text.c("&8" + label(t) + "에게 보낼 아이템"));
            ItemStack bar = Text.item(Material.GRAY_STAINED_GLASS_PANE, " ", List.of());
            for (int i = 45; i < 54; i++) inv.setItem(i, bar);
            inv.setItem(45, Text.item(Material.PAPER, "&f사용법", List.of("&7위 칸에 보낼 아이템을 넣고", "&a보내기&7를 누르세요.", "&7그냥 닫으면 아이템은 돌려받아요.")));
            inv.setItem(49, Text.item(Material.LIME_CONCRETE, "&a보내기", List.of("&7" + label(t) + "&7에게 보내요")));
            inv.setItem(53, Text.item(Material.RED_CONCRETE, "&c취소", List.of("&7아이템을 돌려받아요")));
        }
        @Override public Inventory getInventory() { return inv; }
    }

    public void openItems(Player p, Player t) {
        if (t == null || !t.isOnline() || t.equals(p)) return;
        if (!near(p, t)) {
            tell(p, "&7조금 더 가까이 가 주세요.", false);
            return;
        }
        p.openInventory(new Box(p, t).inv);
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        InventoryHolder h = e.getView().getTopInventory().getHolder();
        if (!(e.getWhoClicked() instanceof Player p)) return;
        if (h instanceof Menu m) {
            e.setCancelled(true);
            Player t = Bukkit.getPlayer(m.target);
            if (t == null) return;
            if (e.getRawSlot() == 15) {
                Bukkit.getScheduler().runTask(plugin, () -> p.closeInventory());
                trade.request(p, t);
            }
            return;
        }
        if (h instanceof Box b) {
            int raw = e.getRawSlot();
            if (raw >= 45 && raw < 54) {
                e.setCancelled(true);
                if (raw == 49) send(p, b);
                else if (raw == 53) Bukkit.getScheduler().runTask(plugin, () -> p.closeInventory());
                return;
            }
            if (e.getClick() == org.bukkit.event.inventory.ClickType.DOUBLE_CLICK) e.setCancelled(true);
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        InventoryHolder h = e.getView().getTopInventory().getHolder();
        if (h instanceof Menu) e.setCancelled(true);
        if (h instanceof Box) for (int s : e.getRawSlots()) if (s >= 45 && s < 54) { e.setCancelled(true); return; }
    }

    private void send(Player p, Box b) {
        Player t = Bukkit.getPlayer(b.target);
        if (t == null || !near(p, t)) {
            plugin.msg(p, "&c상대가 너무 멀리 있거나 나갔어요.");
            return;
        }
        List<ItemStack> items = new ArrayList<>();
        for (int i = 0; i < 45; i++) {
            ItemStack it = b.inv.getItem(i);
            if (it != null && !it.getType().isAir()) items.add(it);
        }
        if (items.isEmpty()) {
            plugin.msg(p, "&7보낼 아이템을 넣어 주세요.");
            return;
        }
        b.sent = true;
        for (int i = 0; i < 45; i++) b.inv.setItem(i, null);
        int dropped = 0;
        for (ItemStack it : items)
            for (ItemStack left : t.getInventory().addItem(it).values()) {
                t.getWorld().dropItemNaturally(t.getLocation(), left);
                dropped++;
            }
        int count = items.stream().mapToInt(ItemStack::getAmount).sum();
        plugin.msg(p, "&a" + label(t) + "&a에게 아이템 " + count + "개를 보냈어요.");
        plugin.msg(t, "&a" + label(p) + "&a에게서 아이템 " + count + "개를 받았어요!" + (dropped > 0 ? " &7(자리가 없어서 일부는 발밑에 떨어졌어요)" : ""));
        p.playSound(p.getLocation(), Sound.ENTITY_ITEM_PICKUP, 0.2f, 1.0f);
        t.playSound(t.getLocation(), Sound.ENTITY_ITEM_PICKUP, 0.2f, 1.4f);
        StringJoiner log = new StringJoiner(", ");
        for (ItemStack it : items) log.add(it.getType() + "x" + it.getAmount());
        plugin.getLogger().info("[아이템 보내기] " + p.getName() + " -> " + t.getName() + ": " + log);
        Bukkit.getScheduler().runTask(plugin, () -> p.closeInventory());
    }

    @EventHandler
    public void onClose(InventoryCloseEvent e) {
        if (!(e.getInventory().getHolder() instanceof Box b) || b.sent) return;
        Player p = (Player) e.getPlayer();
        for (int i = 0; i < 45; i++) {
            ItemStack it = b.inv.getItem(i);
            if (it == null || it.getType().isAir()) continue;
            for (ItemStack left : p.getInventory().addItem(it).values()) p.getWorld().dropItemNaturally(p.getLocation(), left);
            b.inv.setItem(i, null);
        }
    }

    // ------------------------------------------------------------------ 모드 메시지 · 명령어

    public void onMessage(Player p, String text) {
        String[] a = text.split("\\|");
        Player t = null;
        if (a.length > 1) {
            try {
                t = Bukkit.getPlayer(UUID.fromString(a[1]));
            } catch (IllegalArgumentException ignored) {
            }
        }
        switch (a[0]) {
            case "pm_open" -> {
                if (t != null) open(p, t);
            }
            case "pm_money" -> {
                long amt = 0;
                try { amt = Long.parseLong(a.length > 2 ? a[2].trim() : "0"); } catch (NumberFormatException ignored) {}
                if (t != null && !near(p, t)) tell(p, "&7조금 더 가까이 가 주세요.", false);
                else sendMoney(p, t, amt);
            }
            case "pm_trade" -> {
                if (t != null) trade.request(p, t);
            }
            case "pm_items" -> {
                if (t != null) openItems(p, t);
            }
            case "pm_pop" -> {
                if (plugin.popularity() != null) plugin.popularity().vote(p, t, a.length > 2 && a[2].equals("up"));
            }
            case "pm_party" -> {
                if (t == null || plugin.party() == null) return;
                String k = p.getUniqueId() + ">" + t.getUniqueId();
                Long at = partyAsk.get(k);
                if (at != null && System.currentTimeMillis() - at < 3000) return;
                partyAsk.put(k, System.currentTimeMillis());
                boolean ok = plugin.party().invite(p, t);
                tell(p, ok ? "&a" + t.getName() + "님을 파티에 초대했어요." : "&c파티 초대를 못 했어요. 채팅을 확인해 주세요.", ok);
            }
            default -> {
            }
        }
    }

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (!(s instanceof Player p)) return true;
        if (cmd.getName().equals("거래")) {
            if (a.length < 1) {
                plugin.msg(p, "&7/거래 <이름 또는 별명> &8(모드가 있으면 상대를 마우스 휠 클릭)");
                return true;
            }
            Player t = find(String.join(" ", a));
            if (t == null) plugin.msg(p, "&c그 플레이어는 접속 중이 아니에요.");
            else open(p, t);
            return true;
        }
        if (cmd.getName().equals("거래수락") || cmd.getName().equals("거래거절")) {
            trade.answer(p, a.length > 0 ? a[0] : null, cmd.getName().equals("거래수락"));
            return true;
        }
        if (cmd.getName().equals("송금")) {
            if (a.length < 2) {
                plugin.msg(p, "&7/송금 <이름 또는 별명> <금액>");
                return true;
            }
            Player t = find(a[0]);
            long amt;
            try {
                amt = Long.parseLong(a[1].replace(",", ""));
            } catch (NumberFormatException e) {
                plugin.msg(p, "&c금액은 숫자로 써 주세요.");
                return true;
            }
            if (t == null) plugin.msg(p, "&c그 플레이어는 접속 중이 아니에요.");
            else sendMoney(p, t, amt);
            return true;
        }
        return false;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        List<String> out = new ArrayList<>();
        if (a.length == 1) {
            String q = a[0].toLowerCase(Locale.ROOT);
            for (Player o : Bukkit.getOnlinePlayers()) {
                if (o.equals(s)) continue;
                if (o.getName().toLowerCase(Locale.ROOT).startsWith(q)) out.add(o.getName());
                String n = nick(o);
                if (!n.isEmpty() && !n.contains(" ") && !n.equalsIgnoreCase(o.getName()) && n.toLowerCase(Locale.ROOT).startsWith(q)) out.add(n);
            }
        }
        return out;
    }

    /** 전투력 (CH-RPGcore, 레이드 기준). 없으면 -1 */
    public static long power(Player p) {
        try {
            com.ch.rpgcore.CHRPGCore c = com.ch.rpgcore.CHRPGCore.get();
            return c == null ? -1 : c.stats().power(p);
        } catch (Throwable t) {
            return -1;
        }
    }
}
