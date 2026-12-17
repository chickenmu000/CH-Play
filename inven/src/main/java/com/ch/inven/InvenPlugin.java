package com.ch.inven;

import com.ch.inven.Guis.EnderView;
import com.ch.inven.Guis.InvView;
import com.ch.inven.Guis.ListView;
import com.ch.inven.Guis.SnapView;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * CH-Inven: 인벤토리 보기 · 수정 + 백업 · 롤백
 *  /인벤 <플레이어>        인벤토리 보기 · 수정 (오프라인이면 다음 접속 때 적용)
 *  /엔더 <플레이어>        엔더상자 보기 · 수정
 *  /롤백 <플레이어>        백업 목록 · 복구
 *  /롤백 저장 <플레이어|전체>  지금 백업
 *  /인벤비우기 <플레이어> [아이템]
 *  /인벤복사 <플레이어>    그 사람 인벤토리를 내 인벤토리로
 *  /인벤주기 · /엔더주기 <플레이어> <아이템> [개수]
 *  /인벤관리 리로드
 *  플레이어는 이름 · 별명(CH-RPGcore) 둘 다로 찾을 수 있어요.
 */
public final class InvenPlugin extends JavaPlugin implements Listener {

    private Store store;
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private final Map<UUID, Long> clearConfirm = new HashMap<>();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        store = new Store(this);
        getServer().getPluginManager().registerEvents(this, this);
        for (Player p : Bukkit.getOnlinePlayers()) store.remember(p.getUniqueId(), p.getName(), nick(p.getUniqueId()));
        // 열린 인벤토리 화면 맞추기
        Bukkit.getScheduler().runTaskTimer(this, this::syncViews, 5, 4);
        // 자동 백업
        startAuto();
        Bukkit.getScheduler().runTaskTimer(this, () -> {
            store.saveNames();
            store.trim();
        }, 20 * 60, 20 * 60);
    }

    private int autoTask = -1;

    private void startAuto() {
        if (autoTask != -1) Bukkit.getScheduler().cancelTask(autoTask);
        autoTask = -1;
        int min = getConfig().getInt("auto-backup-minutes", 10);
        if (min <= 0) return;
        autoTask = Bukkit.getScheduler().runTaskTimer(this, () -> {
            for (Player p : Bukkit.getOnlinePlayers()) {
                Snapshot s = Snapshot.of(p, Snapshot.Reason.AUTO, "");
                if (s.sameItems(store.latest(p.getUniqueId()))) continue; // 바뀐 게 없으면 안 남겨요
                store.add(p.getUniqueId(), s);
            }
        }, 20L * 60 * min, 20L * 60 * min).getTaskId();
    }

    @Override
    public void onDisable() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            InventoryHolder h = p.getOpenInventory().getTopInventory().getHolder();
            if (h instanceof InvView || h instanceof EnderView || h instanceof ListView || h instanceof SnapView) p.closeInventory();
        }
        store.saveNames();
    }

    int limit(Snapshot.Reason r) {
        return Math.max(1, getConfig().getInt("keep." + r.name().toLowerCase(Locale.ROOT), r == Snapshot.Reason.DEATH ? 50 : 20));
    }

    // ------------------------------------------------------------------ 글자

    static Component c(String s) {
        return LegacyComponentSerializer.legacyAmpersand().deserialize(s).decoration(TextDecoration.ITALIC, false);
    }

    void msg(CommandSender s, String text) {
        s.sendMessage(c(getConfig().getString("prefix", "&8[&d인벤&8] &r") + text));
    }

    static ItemStack item(Material m, String name, List<String> lore) {
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        meta.displayName(c(name));
        List<Component> l = new ArrayList<>();
        for (String s : lore) l.add(c(s));
        meta.lore(l);
        meta.addItemFlags(org.bukkit.inventory.ItemFlag.values());
        it.setItemMeta(meta);
        return it;
    }

    private static final ItemStack FILL = item(Material.GRAY_STAINED_GLASS_PANE, " ", List.of());

    static String strip(String s) {
        if (s == null) return "";
        return s.replaceAll("(?i)[&§]#[0-9a-f]{6}|[&§][0-9a-fk-orx]|<[^>]*>", "").trim();
    }

    private static String time(long t) {
        String d = FMT.format(Instant.ofEpochMilli(t).atZone(KST));
        long ago = (System.currentTimeMillis() - t) / 1000;
        String a = ago < 60 ? ago + "초 전" : ago < 3600 ? ago / 60 + "분 전" : ago < 86400 ? ago / 3600 + "시간 전" : ago / 86400 + "일 전";
        return d + " &8(" + a + ")";
    }

    // ------------------------------------------------------------------ 별명 (CH-RPGcore)

    private Object social() {
        Plugin rpg = Bukkit.getPluginManager().getPlugin("CH-RPGcore");
        if (rpg == null || !rpg.isEnabled()) return null;
        try {
            return rpg.getClass().getMethod("social").invoke(rpg);
        } catch (Throwable t) {
            return null;
        }
    }

    String nick(UUID id) {
        Object s = social();
        if (s == null) return "";
        try {
            Object r = s.getClass().getMethod("nick", UUID.class).invoke(s, id);
            return r == null ? "" : strip(String.valueOf(r));
        } catch (Throwable t) {
            return "";
        }
    }

    /** 찾은 플레이어 */
    record Target(UUID id, String name, Player online) {
        String label(InvenPlugin pl) {
            String n = pl.store.names().getOrDefault(id, new String[]{name, ""})[1];
            return n.isEmpty() || n.equalsIgnoreCase(name) ? name : n + "(" + name + ")";
        }
    }

    /** 이름 · 별명 · UUID 로 찾기 */
    Target find(String q) {
        if (q == null || q.isEmpty()) return null;
        String ql = strip(q).toLowerCase(Locale.ROOT);
        // 1. 접속 중 이름
        Player exact = Bukkit.getPlayerExact(q);
        if (exact != null) return new Target(exact.getUniqueId(), exact.getName(), exact);
        // 2. UUID
        try {
            UUID id = UUID.fromString(q);
            OfflinePlayer op = Bukkit.getOfflinePlayer(id);
            return new Target(id, op.getName() == null ? q : op.getName(), op.getPlayer());
        } catch (IllegalArgumentException ignored) {
        }
        // 3. 접속 중 별명
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (nick(p.getUniqueId()).toLowerCase(Locale.ROOT).equals(ql)) return new Target(p.getUniqueId(), p.getName(), p);
        }
        // 4. 기록된 이름 · 별명
        for (Map.Entry<UUID, String[]> e : store.names().entrySet()) {
            String[] v = e.getValue();
            if (v[0].equalsIgnoreCase(q) || strip(v[1]).toLowerCase(Locale.ROOT).equals(ql))
                return new Target(e.getKey(), v[0], Bukkit.getPlayer(e.getKey()));
        }
        // 5. 앞부분 · 포함 (하나만 맞을 때)
        List<Target> hits = new ArrayList<>();
        for (Map.Entry<UUID, String[]> e : store.names().entrySet()) {
            String[] v = e.getValue();
            if (v[0].toLowerCase(Locale.ROOT).contains(ql) || strip(v[1]).toLowerCase(Locale.ROOT).contains(ql))
                hits.add(new Target(e.getKey(), v[0], Bukkit.getPlayer(e.getKey())));
        }
        if (hits.size() == 1) return hits.get(0);
        // 6. 서버에 와 본 적 있는 이름
        OfflinePlayer op = Bukkit.getOfflinePlayerIfCached(q);
        if (op != null && op.hasPlayedBefore()) return new Target(op.getUniqueId(), op.getName(), op.getPlayer());
        return null;
    }

    private Target findOrTell(CommandSender s, String q) {
        Target t = find(q);
        if (t == null) msg(s, "&c'" + q + "' 플레이어를 찾지 못했어요. &7(이름이나 별명으로 찾아요)");
        return t;
    }

    private boolean exempt(CommandSender viewer, Target t) {
        if (t.online() == null || viewer.hasPermission("chinven.bypass")) return false;
        if (t.online().hasPermission("chinven.exempt") && !t.online().equals(viewer)) {
            msg(viewer, "&c이 플레이어의 인벤토리는 볼 수 없어요.");
            return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ 이벤트 (백업)

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        store.remember(p.getUniqueId(), p.getName(), nick(p.getUniqueId()));
        if (getConfig().getBoolean("backup.join", true)) store.add(p.getUniqueId(), Snapshot.of(p, Snapshot.Reason.JOIN, ""));
        // 오프라인 동안 바꾼 것 적용
        Bukkit.getScheduler().runTaskLater(this, () -> {
            if (!p.isOnline()) return;
            store.remember(p.getUniqueId(), p.getName(), nick(p.getUniqueId()));
            Store.Pending pd = store.pending(p.getUniqueId());
            if (pd.empty()) return;
            store.add(p.getUniqueId(), Snapshot.of(p, Snapshot.Reason.RESTORE, "오프라인 수정 적용 전"));
            applyPending(p, pd);
            store.savePending(p.getUniqueId(), null);
            getLogger().info(p.getName() + " 에게 오프라인 수정을 적용했어요 (" + pd.by + ")");
        }, 10L);
    }

    private void applyPending(Player p, Store.Pending pd) {
        if (pd.inv != null) p.getInventory().setContents(Snapshot.copy(pd.inv, 41));
        if (pd.ender != null) p.getEnderChest().setContents(Snapshot.copy(pd.ender, 27));
        if (pd.level != null) p.setLevel(pd.level);
        if (pd.exp != null) p.setExp(Math.max(0, Math.min(0.9999f, pd.exp)));
        if (pd.health != null) p.setHealth(Math.max(0.5, Math.min(maxHp(p), pd.health)));
        if (pd.food != null) p.setFoodLevel(pd.food);
    }

    private static double maxHp(Player p) {
        var a = p.getAttribute(Attribute.MAX_HEALTH);
        return a == null ? 20 : a.getValue();
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        store.remember(p.getUniqueId(), p.getName(), nick(p.getUniqueId()));
        if (getConfig().getBoolean("backup.quit", true)) store.add(p.getUniqueId(), Snapshot.of(p, Snapshot.Reason.QUIT, ""));
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDeath(PlayerDeathEvent e) {
        if (!getConfig().getBoolean("backup.death", true)) return;
        Player p = e.getPlayer();
        String why = e.deathMessage() == null ? "" : PlainTextComponentSerializer.plainText().serialize(e.deathMessage());
        store.add(p.getUniqueId(), Snapshot.of(p, Snapshot.Reason.DEATH, why));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorld(PlayerChangedWorldEvent e) {
        if (!getConfig().getBoolean("backup.world-change", true)) return;
        store.add(e.getPlayer().getUniqueId(), Snapshot.of(e.getPlayer(), Snapshot.Reason.WORLD, e.getFrom().getName() + " → " + e.getPlayer().getWorld().getName()));
    }

    // ------------------------------------------------------------------ 명령어

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        String n = cmd.getName();
        switch (n) {
            case "인벤" -> {
                if (!(s instanceof Player p)) return msgReturn(s, "&c게임 안에서만 쓸 수 있어요.");
                if (a.length < 1) return msgReturn(s, "&7/인벤 <이름 또는 별명>");
                Target t = findOrTell(s, String.join(" ", a));
                if (t == null || exempt(s, t)) return true;
                openInv(p, t);
            }
            case "엔더" -> {
                if (!(s instanceof Player p)) return msgReturn(s, "&c게임 안에서만 쓸 수 있어요.");
                if (a.length < 1) return msgReturn(s, "&7/엔더 <이름 또는 별명>");
                Target t = findOrTell(s, String.join(" ", a));
                if (t == null || exempt(s, t)) return true;
                openEnder(p, t);
            }
            case "롤백" -> {
                if (a.length >= 1 && a[0].equals("저장")) {
                    if (!s.hasPermission("chinven.backup")) return msgReturn(s, "&c권한이 없어요.");
                    if (a.length < 2) return msgReturn(s, "&7/롤백 저장 <이름|별명|전체>");
                    if (a[1].equals("전체")) {
                        int k = 0;
                        for (Player p : Bukkit.getOnlinePlayers()) {
                            store.add(p.getUniqueId(), Snapshot.of(p, Snapshot.Reason.MANUAL, "by " + s.getName()));
                            k++;
                        }
                        return msgReturn(s, "&a접속 중인 " + k + "명을 백업했어요.");
                    }
                    Target t = findOrTell(s, joinFrom(a, 1));
                    if (t == null) return true;
                    if (t.online() == null) return msgReturn(s, "&c접속 중인 플레이어만 지금 백업할 수 있어요.");
                    store.add(t.id(), Snapshot.of(t.online(), Snapshot.Reason.MANUAL, "by " + s.getName()));
                    return msgReturn(s, "&a" + t.label(this) + " &a백업을 남겼어요.");
                }
                if (!(s instanceof Player p)) return msgReturn(s, "&c게임 안에서만 쓸 수 있어요.");
                if (a.length < 1) return msgReturn(s, "&7/롤백 <이름 또는 별명> &8· &7/롤백 저장 <이름|전체>");
                Target t = findOrTell(s, String.join(" ", a));
                if (t == null) return true;
                openList(p, new ListView(t.id(), t.label(this)));
            }
            case "인벤비우기" -> {
                if (a.length < 1) return msgReturn(s, "&7/인벤비우기 <이름 또는 별명> [아이템]");
                Target t = findOrTell(s, a[0]);
                if (t == null) return true;
                if (t.online() == null) return msgReturn(s, "&c접속 중인 플레이어만 비울 수 있어요.");
                Material only = a.length >= 2 ? Material.matchMaterial(a[1]) : null;
                if (a.length >= 2 && only == null) return msgReturn(s, "&c'" + a[1] + "' 아이템을 모르겠어요.");
                UUID key = s instanceof Player sp ? sp.getUniqueId() : new UUID(0, 0);
                Long at = clearConfirm.get(key);
                if (at == null || System.currentTimeMillis() - at > 10_000) {
                    clearConfirm.put(key, System.currentTimeMillis());
                    return msgReturn(s, "&e정말 " + t.label(this) + "&e의 " + (only == null ? "인벤토리 전부" : only.name()) + "를 비울까요? &710초 안에 같은 명령어를 한 번 더 치세요.");
                }
                clearConfirm.remove(key);
                Player tp = t.online();
                store.add(t.id(), Snapshot.of(tp, Snapshot.Reason.RESTORE, "비우기 전 (by " + s.getName() + ")"));
                if (only == null) tp.getInventory().clear();
                else tp.getInventory().remove(only);
                msgReturn(s, "&a비웠어요. &7(비우기 전 상태는 /롤백 에 남아 있어요)");
            }
            case "인벤복사" -> {
                if (!(s instanceof Player p)) return msgReturn(s, "&c게임 안에서만 쓸 수 있어요.");
                if (a.length < 1) return msgReturn(s, "&7/인벤복사 <이름 또는 별명>");
                Target t = findOrTell(s, String.join(" ", a));
                if (t == null || exempt(s, t)) return true;
                ItemStack[] src;
                if (t.online() != null) src = t.online().getInventory().getContents();
                else {
                    Snapshot last = store.latest(t.id());
                    if (last == null) return msgReturn(s, "&c이 플레이어의 기록이 없어요.");
                    src = last.inv;
                }
                store.add(p.getUniqueId(), Snapshot.of(p, Snapshot.Reason.RESTORE, "인벤복사 전"));
                p.getInventory().setContents(Snapshot.copy(src, 41));
                msgReturn(s, "&a" + t.label(this) + "&a의 인벤토리를 내 인벤토리로 복사했어요. &7(원래 내 것은 /롤백 에)");
            }
            case "인벤주기", "엔더주기" -> {
                if (a.length < 2) return msgReturn(s, "&7/" + n + " <이름 또는 별명> <아이템> [개수]");
                Target t = findOrTell(s, a[0]);
                if (t == null) return true;
                Material m = Material.matchMaterial(a[1]);
                if (m == null || !m.isItem()) return msgReturn(s, "&c'" + a[1] + "' 아이템을 모르겠어요.");
                int amount = 1;
                if (a.length >= 3) try { amount = Math.max(1, Integer.parseInt(a[2])); } catch (NumberFormatException ignored) {}
                ItemStack give = new ItemStack(m, amount);
                boolean ender = n.equals("엔더주기");
                if (t.online() != null) {
                    Inventory inv = ender ? t.online().getEnderChest() : t.online().getInventory();
                    Map<Integer, ItemStack> left = inv.addItem(give);
                    int over = left.values().stream().mapToInt(ItemStack::getAmount).sum();
                    msgReturn(s, "&a" + t.label(this) + "&a에게 " + m.name() + " " + (amount - over) + "개를 넣었어요." + (over > 0 ? " &c(" + over + "개는 자리가 없어요)" : ""));
                } else {
                    Store.Pending pd = basePending(t.id());
                    if (pd == null) return msgReturn(s, "&c이 플레이어의 기록이 없어요.");
                    Inventory tmp = Bukkit.createInventory(null, ender ? 27 : 36);
                    ItemStack[] arr = ender ? pd.ender : pd.inv;
                    for (int i = 0; i < tmp.getSize(); i++) tmp.setItem(i, arr[i]);
                    Map<Integer, ItemStack> left = tmp.addItem(give);
                    for (int i = 0; i < tmp.getSize(); i++) arr[i] = tmp.getItem(i);
                    pd.by = s.getName();
                    store.savePending(t.id(), pd);
                    int over = left.values().stream().mapToInt(ItemStack::getAmount).sum();
                    msgReturn(s, "&a" + t.label(this) + "&a는 오프라인이라 다음 접속 때 " + (amount - over) + "개가 들어가요." + (over > 0 ? " &c(" + over + "개는 자리가 없어요)" : ""));
                }
            }
            case "인벤관리" -> {
                if (a.length >= 1 && a[0].equals("리로드")) {
                    reloadConfig();
                    startAuto();
                    return msgReturn(s, "&a설정을 다시 읽었어요.");
                }
                msg(s, "&d명령어");
                msg(s, "&f/인벤 <플레이어> &7인벤토리 보기 · 수정");
                msg(s, "&f/엔더 <플레이어> &7엔더상자 보기 · 수정");
                msg(s, "&f/롤백 <플레이어> &7백업 목록 · 복구");
                msg(s, "&f/롤백 저장 <플레이어|전체> &7지금 백업");
                msg(s, "&f/인벤비우기 <플레이어> [아이템]");
                msg(s, "&f/인벤복사 <플레이어> &7그 인벤토리를 나에게");
                msg(s, "&f/인벤주기 · /엔더주기 <플레이어> <아이템> [개수]");
                msg(s, "&f/인벤관리 리로드");
                msg(s, "&8플레이어는 이름이나 별명으로 찾을 수 있어요. 오프라인이면 다음 접속 때 적용돼요.");
            }
            default -> {
                return false;
            }
        }
        return true;
    }

    private boolean msgReturn(CommandSender s, String text) {
        msg(s, text);
        return true;
    }

    private static String joinFrom(String[] a, int from) {
        return String.join(" ", Arrays.copyOfRange(a, from, a.length));
    }

    /** 오프라인 수정의 바탕: 이미 있던 수정 → 마지막 백업 */
    private Store.Pending basePending(UUID id) {
        Store.Pending pd = store.pending(id);
        Snapshot last = store.latest(id);
        if (pd.inv == null) {
            if (last == null) return null;
            pd.inv = Snapshot.copy(last.inv, 41);
        }
        if (pd.ender == null) {
            if (last == null) return null;
            pd.ender = Snapshot.copy(last.ender, 27);
        }
        return pd;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        List<String> out = new ArrayList<>();
        String n = cmd.getName();
        if (n.equals("인벤관리")) {
            if (a.length == 1) out.add("리로드");
            return out;
        }
        int nameArg = 0;
        if (n.equals("롤백")) {
            if (a.length == 1) out.add("저장");
            if (a.length >= 1 && a[0].equals("저장")) {
                nameArg = 1;
                if (a.length == 2) out.add("전체");
            }
        }
        if (a.length == nameArg + 1) {
            String q = a[nameArg].toLowerCase(Locale.ROOT);
            Set<String> set = new LinkedHashSet<>();
            for (Player p : Bukkit.getOnlinePlayers()) {
                set.add(p.getName());
                String nk = nick(p.getUniqueId());
                if (!nk.isEmpty() && !nk.contains(" ")) set.add(nk);
            }
            if (!q.isEmpty()) for (String[] v : store.names().values()) {
                set.add(v[0]);
                if (!v[1].isEmpty() && !v[1].contains(" ")) set.add(strip(v[1]));
            }
            for (String x : set) if (x.toLowerCase(Locale.ROOT).startsWith(q)) out.add(x);
            if (out.size() > 50) return out.subList(0, 50);
            return out;
        }
        if ((n.equals("인벤주기") || n.equals("엔더주기") || n.equals("인벤비우기")) && a.length == 2) {
            String q = a[1].toLowerCase(Locale.ROOT);
            for (Material m : Material.values()) {
                if (!m.isItem() || m.isLegacy()) continue;
                String k = m.getKey().getKey();
                if (k.startsWith(q)) out.add(k);
                if (out.size() >= 50) break;
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ 인벤토리 보기

    /** 화면 칸 → 플레이어 인벤토리 칸 (-1 = 아님) */
    static int toPlayer(int v) {
        if (v < 27) return v + 9;      // 보관함
        if (v < 36) return v - 27;     // 핫바
        return switch (v) {
            case 36 -> 39; // 투구
            case 37 -> 38; // 갑옷
            case 38 -> 37; // 바지
            case 39 -> 36; // 신발
            case 40 -> 40; // 왼손
            default -> -1;
        };
    }

    private static final String[] ARMOR_NAMES = {"&7투구 자리", "&7갑옷 자리", "&7바지 자리", "&7신발 자리", "&7왼손 자리"};

    private void openInv(Player viewer, Target t) {
        if (!viewer.hasPermission("chinven.view")) {
            msg(viewer, "&c권한이 없어요.");
            return;
        }
        boolean edit = viewer.hasPermission("chinven.edit");
        boolean online = t.online() != null;
        ItemStack[] src;
        if (online) src = t.online().getInventory().getContents();
        else {
            Store.Pending pd = basePending(t.id());
            if (pd == null) {
                msg(viewer, "&c이 플레이어는 기록이 없어서 볼 수 없어요. &7(한 번 접속해야 해요)");
                return;
            }
            src = pd.inv;
        }
        InvView h = new InvView(t.id(), t.label(this), online, edit);
        h.inv = Bukkit.createInventory(h, 54, c((online ? "&8" : "&8[오프라인] ") + t.label(this) + "의 인벤토리" + (edit ? "" : " &7(보기)")));
        fillFromPlayer(h.inv, src);
        for (int i = 41; i < 45; i++) h.inv.setItem(i, FILL);
        for (int i = 45; i < 54; i++) h.inv.setItem(i, FILL);
        h.inv.setItem(45, head(t));
        h.inv.setItem(47, item(Material.ENDER_CHEST, "&5엔더상자 열기", List.of("&7클릭하면 이 플레이어의 엔더상자")));
        if (viewer.hasPermission("chinven.rollback"))
            h.inv.setItem(49, item(Material.CLOCK, "&6백업 목록", List.of("&7죽음 · 접속 · 퇴장 등 백업을 보고 복구해요")));
        if (!online) h.inv.setItem(51, item(Material.PAPER, "&e오프라인 플레이어", List.of("&7마지막 기록을 보여줘요.", edit ? "&7바꾸면 &f다음 접속 때&7 적용돼요." : "&7보기 전용이에요.")));
        h.inv.setItem(53, item(Material.BARRIER, "&c닫기", List.of()));
        viewer.openInventory(h.inv);
    }

    private static void fillFromPlayer(Inventory view, ItemStack[] src) {
        for (int v = 0; v <= 40; v++) {
            int p = toPlayer(v);
            ItemStack it = p >= 0 && p < src.length ? src[p] : null;
            view.setItem(v, it == null ? null : it.clone());
        }
    }

    private ItemStack head(Target t) {
        ItemStack it = new ItemStack(Material.PLAYER_HEAD);
        SkullMeta m = (SkullMeta) it.getItemMeta();
        m.setOwningPlayer(Bukkit.getOfflinePlayer(t.id()));
        m.displayName(c("&f" + t.label(this)));
        List<Component> l = new ArrayList<>();
        Player p = t.online();
        if (p != null) {
            l.add(c("&a접속 중"));
            l.add(c("&7체력 &f" + Math.round(p.getHealth()) + "/" + Math.round(maxHp(p)) + " &8· &7배고픔 &f" + p.getFoodLevel()));
            l.add(c("&7레벨 &f" + p.getLevel()));
            Location lo = p.getLocation();
            l.add(c("&7위치 &f" + lo.getWorld().getName() + " " + lo.getBlockX() + ", " + lo.getBlockY() + ", " + lo.getBlockZ()));
        } else {
            l.add(c("&c오프라인"));
            Snapshot last = store.latest(t.id());
            if (last != null) l.add(c("&7마지막 기록 &f" + time(last.time)));
        }
        m.lore(l);
        it.setItemMeta(m);
        return it;
    }

    private void openEnder(Player viewer, Target t) {
        if (!viewer.hasPermission("chinven.view")) {
            msg(viewer, "&c권한이 없어요.");
            return;
        }
        boolean edit = viewer.hasPermission("chinven.edit");
        if (t.online() != null && edit) {
            // 진짜 엔더상자를 바로 열어요 (실시간)
            viewer.openInventory(t.online().getEnderChest());
            msg(viewer, "&7" + t.label(this) + "&7의 엔더상자를 열었어요.");
            return;
        }
        ItemStack[] src;
        if (t.online() != null) src = t.online().getEnderChest().getContents();
        else {
            Store.Pending pd = basePending(t.id());
            if (pd == null) {
                msg(viewer, "&c이 플레이어는 기록이 없어서 볼 수 없어요.");
                return;
            }
            src = pd.ender;
        }
        EnderView h = new EnderView(t.id(), t.label(this), t.online() != null, edit);
        h.inv = Bukkit.createInventory(h, 27, c((t.online() != null ? "&8" : "&8[오프라인] ") + t.label(this) + "의 엔더상자" + (edit ? "" : " &7(보기)")));
        h.inv.setContents(Snapshot.copy(src, 27));
        viewer.openInventory(h.inv);
    }

    /** 열린 인벤토리 화면을 대상과 맞춰요 */
    private void syncViews() {
        long now = System.currentTimeMillis();
        for (Player v : Bukkit.getOnlinePlayers()) {
            if (!(v.getOpenInventory().getTopInventory().getHolder() instanceof InvView h) || !h.online) continue;
            Player t = Bukkit.getPlayer(h.target);
            if (t == null) {
                v.closeInventory();
                msg(v, "&7대상이 나가서 화면을 닫았어요.");
                continue;
            }
            if (now - h.lastEdit < 250) continue;
            ItemStack[] src = t.getInventory().getContents();
            for (int s = 0; s <= 40; s++) {
                int p = toPlayer(s);
                ItemStack want = p < src.length ? src[p] : null;
                ItemStack have = h.inv.getItem(s);
                if (!Objects.equals(norm(want), norm(have))) h.inv.setItem(s, want == null ? null : want.clone());
            }
        }
    }

    private static ItemStack norm(ItemStack it) {
        return it == null || it.getType().isAir() ? null : it;
    }

    /** 화면 → 대상 */
    private void pushToTarget(InvView h) {
        Player t = Bukkit.getPlayer(h.target);
        if (t == null) return;
        for (int s = 0; s <= 40; s++) {
            int p = toPlayer(s);
            ItemStack it = h.inv.getItem(s);
            t.getInventory().setItem(p, it == null ? null : it.clone());
        }
    }

    // ------------------------------------------------------------------ 백업 목록

    private static Material icon(Snapshot.Reason r) {
        return switch (r) {
            case DEATH -> Material.SKELETON_SKULL;
            case JOIN -> Material.EMERALD;
            case QUIT -> Material.REDSTONE;
            case WORLD -> Material.ENDER_PEARL;
            case AUTO -> Material.CLOCK;
            case MANUAL -> Material.WRITABLE_BOOK;
            case RESTORE -> Material.ANVIL;
        };
    }

    private static String color(Snapshot.Reason r) {
        return switch (r) {
            case DEATH -> "&c";
            case JOIN -> "&a";
            case QUIT -> "&6";
            case WORLD -> "&d";
            case AUTO -> "&b";
            case MANUAL -> "&e";
            case RESTORE -> "&7";
        };
    }

    private void openList(Player viewer, ListView h) {
        if (!viewer.hasPermission("chinven.rollback")) {
            msg(viewer, "&c권한이 없어요.");
            return;
        }
        List<Snapshot> all = store.list(h.target);
        h.shown = new ArrayList<>();
        for (Snapshot s : all) if (h.filter == null || s.reason == h.filter) h.shown.add(s);
        int pages = Math.max(1, (h.shown.size() + 44) / 45);
        h.page = Math.max(0, Math.min(pages - 1, h.page));
        h.inv = Bukkit.createInventory(h, 54, c("&8" + h.name + "의 백업 &7(" + (h.page + 1) + "/" + pages + ")"));
        for (int i = 0; i < 45; i++) {
            int idx = h.page * 45 + i;
            if (idx >= h.shown.size()) break;
            Snapshot s = h.shown.get(idx);
            List<String> l = new ArrayList<>();
            l.add("&7" + time(s.time));
            l.add("&7위치 &f" + s.world + " " + (int) Math.floor(s.x) + ", " + (int) Math.floor(s.y) + ", " + (int) Math.floor(s.z));
            l.add("&7레벨 &f" + s.level + " &8· &7체력 &f" + Math.round(s.health) + " &8· &7배고픔 &f" + s.food);
            l.add("&7아이템 &f" + s.itemCount() + "칸");
            if (!s.note.isEmpty()) l.add("&8" + s.note);
            l.add("");
            l.add("&e클릭: 자세히 보기 · 복구");
            ItemStack it = item(icon(s.reason), color(s.reason) + s.reason.ko + " 백업", l);
            it.setAmount(Math.min(64, Math.max(1, idx + 1)));
            h.inv.setItem(i, it);
        }
        for (int i = 45; i < 54; i++) h.inv.setItem(i, FILL);
        if (h.page > 0) h.inv.setItem(45, item(Material.ARROW, "&f이전 쪽", List.of()));
        if (h.page < pages - 1) h.inv.setItem(53, item(Material.ARROW, "&f다음 쪽", List.of()));
        List<String> fl = new ArrayList<>();
        fl.add((h.filter == null ? "&a▶ " : "&7  ") + "전체");
        for (Snapshot.Reason r : Snapshot.Reason.values()) fl.add((h.filter == r ? "&a▶ " : "&7  ") + r.ko);
        fl.add("");
        fl.add("&e클릭: 다음 종류");
        h.inv.setItem(49, item(Material.HOPPER, "&f종류: " + (h.filter == null ? "전체" : h.filter.ko), fl));
        if (Bukkit.getPlayer(h.target) != null && viewer.hasPermission("chinven.backup"))
            h.inv.setItem(47, item(Material.WRITABLE_BOOK, "&e지금 백업", List.of("&7지금 상태를 수동 백업으로 남겨요")));
        if (viewer.hasPermission("chinven.view"))
            h.inv.setItem(51, item(Material.CHEST, "&f지금 인벤토리 보기", List.of()));
        viewer.openInventory(h.inv);
    }

    // ------------------------------------------------------------------ 백업 하나

    private void openSnap(Player viewer, SnapView h) {
        Snapshot s = h.snap;
        boolean restore = viewer.hasPermission("chinven.restore");
        h.inv = Bukkit.createInventory(h, 54, c("&8" + h.name + " · " + s.reason.ko + (h.ender ? " · 엔더상자" : "")));
        if (h.ender) {
            for (int i = 0; i < 27; i++) h.inv.setItem(i, s.ender[i] == null ? null : s.ender[i].clone());
            for (int i = 27; i < 54; i++) h.inv.setItem(i, FILL);
        } else {
            fillFromPlayer(h.inv, s.inv);
            for (int i = 0; i < 5; i++) if (h.inv.getItem(36 + i) == null)
                h.inv.setItem(36 + i, item(Material.LIGHT_GRAY_STAINED_GLASS_PANE, ARMOR_NAMES[i], List.of()));
            for (int i = 41; i < 54; i++) h.inv.setItem(i, FILL);
        }
        boolean online = Bukkit.getPlayer(h.target) != null;
        String when = online ? "&7지금 바로 바뀌어요." : "&7오프라인이라 &f다음 접속 때&7 바뀌어요.";
        h.inv.setItem(45, item(Material.ARROW, "&f뒤로", List.of()));
        List<String> info = new ArrayList<>();
        info.add("&7" + time(s.time));
        info.add("&7이유 " + color(s.reason) + s.reason.ko);
        if (!s.note.isEmpty()) info.add("&8" + s.note);
        info.add("&7위치 &f" + s.world + " " + (int) Math.floor(s.x) + ", " + (int) Math.floor(s.y) + ", " + (int) Math.floor(s.z));
        info.add("&7레벨 &f" + s.level + " &8(" + Math.round(s.exp * 100) + "%)");
        info.add("&7체력 &f" + Math.round(s.health) + "/" + Math.round(s.maxHealth) + " &8· &7배고픔 &f" + s.food);
        if (restore) {
            info.add("");
            info.add("&e아이템을 클릭하면 나에게 하나 복사돼요");
        }
        h.inv.setItem(46, item(Material.BOOK, "&f백업 정보", info));
        if (restore) {
            if (h.ender) {
                h.inv.setItem(47, item(Material.ENDER_CHEST, "&5엔더상자 복구", List.of("&7지금 엔더상자를 이 백업으로 바꿔요", when, "", "&e쉬프트 클릭으로 복구")));
            } else {
                h.inv.setItem(47, item(Material.CHEST, "&a인벤토리 복구", List.of("&7지금 인벤토리를 이 백업으로 바꿔요", when, "&8(복구 전 상태도 백업으로 남아요)", "", "&e쉬프트 클릭으로 복구")));
                h.inv.setItem(48, item(Material.ENDER_CHEST, "&5엔더상자 보기", List.of("&7이 백업의 엔더상자")));
                h.inv.setItem(49, item(Material.EXPERIENCE_BOTTLE, "&a경험치 복구", List.of("&7레벨 " + s.level + "로 되돌려요", when, "", "&e쉬프트 클릭으로 복구")));
                h.inv.setItem(50, item(Material.GOLDEN_APPLE, "&c체력 · 배고픔 복구", List.of("&7체력 " + Math.round(s.health) + " · 배고픔 " + s.food, when, "", "&e쉬프트 클릭으로 복구")));
                h.inv.setItem(52, item(Material.NETHER_STAR, "&6전부 복구", List.of("&7인벤토리 · 엔더상자 · 경험치 · 체력", when, "", "&e쉬프트 클릭으로 복구")));
            }
        } else if (!h.ender) {
            h.inv.setItem(48, item(Material.ENDER_CHEST, "&5엔더상자 보기", List.of("&7이 백업의 엔더상자")));
        }
        if (viewer.hasPermission("chinven.teleport"))
            h.inv.setItem(51, item(Material.COMPASS, "&b이 위치로 가기", List.of("&7" + s.world + " " + (int) s.x + ", " + (int) s.y + ", " + (int) s.z)));
        if (viewer.hasPermission("chinven.delete"))
            h.inv.setItem(53, item(Material.BARRIER, "&c백업 지우기", List.of("&e쉬프트 클릭으로 지워요")));
        viewer.openInventory(h.inv);
    }

    private enum What { INV, ENDER, EXP, HEALTH, ALL }

    private void restore(Player by, SnapView h, What what) {
        Snapshot s = h.snap;
        Player t = Bukkit.getPlayer(h.target);
        if (t != null) {
            store.add(h.target, Snapshot.of(t, Snapshot.Reason.RESTORE, "복구 전 (by " + by.getName() + ")"));
            if (what == What.INV || what == What.ALL) t.getInventory().setContents(Snapshot.copy(s.inv, 41));
            if (what == What.ENDER || what == What.ALL) t.getEnderChest().setContents(Snapshot.copy(s.ender, 27));
            if (what == What.EXP || what == What.ALL) {
                t.setLevel(s.level);
                t.setExp(Math.max(0, Math.min(0.9999f, s.exp)));
            }
            if (what == What.HEALTH || what == What.ALL) {
                t.setHealth(Math.max(0.5, Math.min(maxHp(t), s.health)));
                t.setFoodLevel(s.food);
                t.setSaturation(s.saturation);
            }
            if (getConfig().getBoolean("notify-target", true))
                msg(t, "&e관리자가 백업(" + s.reason.ko + ", " + FMT.format(Instant.ofEpochMilli(s.time).atZone(KST)) + ")으로 되돌렸어요.");
            msg(by, "&a복구했어요. &7(복구 전 상태도 백업으로 남겼어요)");
        } else {
            Store.Pending pd = store.pending(h.target);
            if (what == What.INV || what == What.ALL) pd.inv = Snapshot.copy(s.inv, 41);
            if (what == What.ENDER || what == What.ALL) pd.ender = Snapshot.copy(s.ender, 27);
            if (what == What.EXP || what == What.ALL) {
                pd.level = s.level;
                pd.exp = s.exp;
            }
            if (what == What.HEALTH || what == What.ALL) {
                pd.health = s.health;
                pd.food = s.food;
            }
            pd.by = by.getName();
            store.savePending(h.target, pd);
            msg(by, "&a오프라인이라 다음 접속 때 복구돼요.");
        }
        by.playSound(by.getLocation(), Sound.BLOCK_ANVIL_USE, 0.2f, 1.4f);
    }

    // ------------------------------------------------------------------ 클릭

    @EventHandler(priority = EventPriority.HIGH)
    public void onClick(InventoryClickEvent e) {
        InventoryHolder holder = e.getView().getTopInventory().getHolder();
        if (!(e.getWhoClicked() instanceof Player p)) return;
        int raw = e.getRawSlot();
        boolean top = raw >= 0 && raw < e.getView().getTopInventory().getSize();

        if (holder instanceof InvView h) {
            if (top && raw > 40) {
                e.setCancelled(true);
                if (raw == 47) {
                    Target t = new Target(h.target, h.name, Bukkit.getPlayer(h.target));
                    Bukkit.getScheduler().runTask(this, () -> openEnder(p, t));
                } else if (raw == 49 && p.hasPermission("chinven.rollback")) {
                    ListView lv = new ListView(h.target, h.name);
                    Bukkit.getScheduler().runTask(this, () -> openList(p, lv));
                } else if (raw == 53) Bukkit.getScheduler().runTask(this, () -> p.closeInventory());
                return;
            }
            if (!h.edit) {
                e.setCancelled(true);
                return;
            }
            if (e.getClick() == ClickType.DOUBLE_CLICK) {
                e.setCancelled(true); // 다른 칸(버튼)까지 모아가지 않게
                return;
            }
            if (!top && e.isShiftClick()) {
                // 내 인벤토리에서 쉬프트 클릭: 0~35 칸 중 빈 곳으로만
                e.setCancelled(true);
                ItemStack cur = e.getCurrentItem();
                if (cur == null || cur.getType().isAir()) return;
                for (int i = 0; i < 36; i++) {
                    if (h.inv.getItem(i) == null) {
                        h.inv.setItem(i, cur.clone());
                        e.setCurrentItem(null);
                        break;
                    }
                }
            }
            h.lastEdit = System.currentTimeMillis();
            h.changed = true;
            if (h.online) Bukkit.getScheduler().runTask(this, () -> {
                pushToTarget(h);
                h.lastEdit = System.currentTimeMillis();
            });
            return;
        }

        if (holder instanceof EnderView h) {
            if (!h.edit) e.setCancelled(true);
            else h.changed = true;
            return;
        }

        if (holder instanceof ListView h) {
            e.setCancelled(true);
            if (!top) return;
            if (raw < 45) {
                int idx = h.page * 45 + raw;
                if (idx >= h.shown.size()) return;
                SnapView sv = new SnapView(h.target, h.name, h.shown.get(idx), false, h);
                Bukkit.getScheduler().runTask(this, () -> openSnap(p, sv));
                return;
            }
            switch (raw) {
                case 45 -> h.page--;
                case 53 -> h.page++;
                case 49 -> {
                    Snapshot.Reason[] rs = Snapshot.Reason.values();
                    if (h.filter == null) h.filter = rs[0];
                    else h.filter = h.filter.ordinal() + 1 < rs.length ? rs[h.filter.ordinal() + 1] : null;
                    h.page = 0;
                }
                case 47 -> {
                    Player t = Bukkit.getPlayer(h.target);
                    if (t == null || !p.hasPermission("chinven.backup")) return;
                    store.add(h.target, Snapshot.of(t, Snapshot.Reason.MANUAL, "by " + p.getName()));
                    msg(p, "&a지금 상태를 백업했어요.");
                }
                case 51 -> {
                    if (!p.hasPermission("chinven.view")) return;
                    Target t = new Target(h.target, h.name, Bukkit.getPlayer(h.target));
                    Bukkit.getScheduler().runTask(this, () -> openInv(p, t));
                    return;
                }
                default -> {
                    return;
                }
            }
            Bukkit.getScheduler().runTask(this, () -> openList(p, h));
            return;
        }

        if (holder instanceof SnapView h) {
            e.setCancelled(true);
            if (!top) return;
            boolean restore = p.hasPermission("chinven.restore");
            int itemSlots = h.ender ? 27 : 41;
            if (raw < itemSlots) {
                if (!restore) return;
                ItemStack it = e.getCurrentItem();
                if (it == null || it.getType().isAir() || it.getType() == Material.LIGHT_GRAY_STAINED_GLASS_PANE && !it.hasItemMeta()) return;
                if (!h.ender && raw >= 36 && it.getType() == Material.LIGHT_GRAY_STAINED_GLASS_PANE) return;
                ItemStack copy = it.clone();
                for (ItemStack left : p.getInventory().addItem(copy).values()) p.getWorld().dropItemNaturally(p.getLocation(), left);
                p.playSound(p.getLocation(), Sound.ENTITY_ITEM_PICKUP, 0.2f, 1.2f);
                return;
            }
            switch (raw) {
                case 45 -> {
                    if (h.ender) Bukkit.getScheduler().runTask(this, () -> openSnap(p, new SnapView(h.target, h.name, h.snap, false, h.back)));
                    else if (h.back != null) Bukkit.getScheduler().runTask(this, () -> openList(p, h.back));
                    else Bukkit.getScheduler().runTask(this, () -> p.closeInventory());
                }
                case 47 -> {
                    if (restore && e.isShiftClick()) restore(p, h, h.ender ? What.ENDER : What.INV);
                    else if (restore) msg(p, "&7실수 방지: &e쉬프트 클릭&7으로 복구해요.");
                }
                case 48 -> {
                    if (!h.ender) Bukkit.getScheduler().runTask(this, () -> openSnap(p, new SnapView(h.target, h.name, h.snap, true, h.back)));
                }
                case 49 -> {
                    if (restore && !h.ender && e.isShiftClick()) restore(p, h, What.EXP);
                    else if (restore && !h.ender) msg(p, "&7실수 방지: &e쉬프트 클릭&7으로 복구해요.");
                }
                case 50 -> {
                    if (restore && !h.ender && e.isShiftClick()) restore(p, h, What.HEALTH);
                    else if (restore && !h.ender) msg(p, "&7실수 방지: &e쉬프트 클릭&7으로 복구해요.");
                }
                case 52 -> {
                    if (restore && !h.ender && e.isShiftClick()) restore(p, h, What.ALL);
                    else if (restore && !h.ender) msg(p, "&7실수 방지: &e쉬프트 클릭&7으로 복구해요.");
                }
                case 51 -> {
                    if (!p.hasPermission("chinven.teleport")) return;
                    Location l = h.snap.location();
                    if (l == null) {
                        msg(p, "&c그 월드가 없어요.");
                        return;
                    }
                    Bukkit.getScheduler().runTask(this, () -> {
                        p.closeInventory();
                        p.teleport(l);
                    });
                }
                case 53 -> {
                    if (!p.hasPermission("chinven.delete") || !e.isShiftClick()) return;
                    store.remove(h.target, h.snap);
                    msg(p, "&7백업을 지웠어요.");
                    if (h.back != null) Bukkit.getScheduler().runTask(this, () -> openList(p, h.back));
                }
                default -> {
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onDrag(InventoryDragEvent e) {
        InventoryHolder holder = e.getView().getTopInventory().getHolder();
        int size = e.getView().getTopInventory().getSize();
        if (holder instanceof ListView || holder instanceof SnapView) {
            for (int s : e.getRawSlots()) if (s < size) { e.setCancelled(true); return; }
            return;
        }
        if (holder instanceof EnderView h) {
            if (!h.edit) { for (int s : e.getRawSlots()) if (s < size) { e.setCancelled(true); return; } }
            else h.changed = true;
            return;
        }
        if (holder instanceof InvView h) {
            for (int s : e.getRawSlots()) {
                if (s < size && (!h.edit || s > 40)) {
                    e.setCancelled(true);
                    return;
                }
            }
            h.lastEdit = System.currentTimeMillis();
            h.changed = true;
            if (h.online) Bukkit.getScheduler().runTask(this, () -> {
                pushToTarget(h);
                h.lastEdit = System.currentTimeMillis();
            });
        }
    }

    @EventHandler
    public void onClose(InventoryCloseEvent e) {
        InventoryHolder holder = e.getInventory().getHolder();
        if (holder instanceof InvView h && h.edit && h.changed && !h.online) {
            // 오프라인: 다음 접속 때 적용
            Store.Pending pd = basePending(h.target);
            if (pd == null) return;
            ItemStack[] arr = new ItemStack[41];
            for (int v = 0; v <= 40; v++) arr[toPlayer(v)] = h.inv.getItem(v);
            pd.inv = Snapshot.copy(arr, 41);
            pd.by = e.getPlayer().getName();
            store.savePending(h.target, pd);
            msg(e.getPlayer(), "&a저장했어요. &7" + h.name + "&7가 다음에 접속하면 적용돼요.");
        } else if (holder instanceof InvView h && h.edit && h.changed && h.online) {
            pushToTarget(h);
        } else if (holder instanceof EnderView h && h.edit && h.changed) {
            Player t = Bukkit.getPlayer(h.target);
            if (t != null) {
                t.getEnderChest().setContents(Snapshot.copy(h.inv.getContents(), 27));
                return;
            }
            Store.Pending pd = basePending(h.target);
            if (pd == null) return;
            pd.ender = Snapshot.copy(h.inv.getContents(), 27);
            pd.by = e.getPlayer().getName();
            store.savePending(h.target, pd);
            msg(e.getPlayer(), "&a저장했어요. &7" + h.name + "&7가 다음에 접속하면 적용돼요.");
        }
    }
}
