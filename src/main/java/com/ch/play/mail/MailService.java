package com.ch.play.mail;

import com.ch.play.CHPlay;
import com.ch.play.Net;
import com.ch.play.Text;
import com.ch.play.pal.CaptureService;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.*;

/**
 * 우편함 (관리자 · 시스템만 보내요)
 *  - /우편함 : 받은 우편 (모드 화면 / 상자 창), 페이지 무제한, 받기 · 모두 받기
 *  - /우편관리 보내기 <닉네임|전체> : 큰 상자(54칸)에 물건 → 닫으면 제목 · 내용 · 골드 입력 → 보내기
 *  - 다른 기능에서 send(...) 로 보낼 수 있어요
 *  - 보관 기간 무제한, 인벤토리가 모자라면 남은 건 우편에 그대로
 *
 *  모드: 서버 → 클라  mail|열기|쪽|쪽수|안읽음|전체|목록    목록: id¤제목¤보낸이¤시간¤읽음¤골드¤물건수¤아이콘spec
 *                     mail_detail|id|제목|보낸이|시간|골드|내용|물건들   물건: spec¤개수¤이름
 *                     mail_msg|글
 *        클라 → 서버  mail_page|쪽 · mail_view|id · mail_take|id · mail_all · mail_close
 */
public final class MailService implements Listener, TabExecutor {

    public static final class Mail {
        String id, from, title, body;
        double money;
        long time;
        boolean read;
        List<ItemStack> items = new ArrayList<>();
    }

    private static final int MOD_PER_PAGE = 8;
    private static final int CHEST_PER_PAGE = 45;
    private static final String L = "¦", F = "¤";
    private static final SimpleDateFormat FMT = new SimpleDateFormat("yyyy.MM.dd HH:mm");

    private final CHPlay plugin;
    private final File dir;
    private final Map<UUID, List<Mail>> cache = new HashMap<>();
    private final Map<UUID, Integer> modPage = new HashMap<>();
    private final Set<UUID> modView = new HashSet<>();

    public MailService(CHPlay plugin) {
        this.plugin = plugin;
        this.dir = new File(plugin.getDataFolder(), "mail");
        dir.mkdirs();
        FMT.setTimeZone(TimeZone.getTimeZone("Asia/Seoul"));
    }

    // ------------------------------------------------------------------ 저장

    private List<Mail> mails(UUID u) {
        return cache.computeIfAbsent(u, this::load);
    }

    private List<Mail> load(UUID u) {
        List<Mail> l = new ArrayList<>();
        File f = new File(dir, u + ".yml");
        if (!f.exists()) return l;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(f);
        ConfigurationSection s = y.getConfigurationSection("mail");
        if (s == null) return l;
        for (String k : s.getKeys(false)) {
            ConfigurationSection c = s.getConfigurationSection(k);
            if (c == null) continue;
            Mail m = new Mail();
            m.id = k;
            m.from = c.getString("from", "관리자");
            m.title = c.getString("title", "우편");
            m.body = c.getString("body", "");
            m.money = c.getDouble("money", 0);
            m.time = c.getLong("time", 0);
            m.read = c.getBoolean("read", false);
            List<?> it = c.getList("items");
            if (it != null) for (Object o : it) if (o instanceof ItemStack st && !st.getType().isAir()) m.items.add(st);
            l.add(m);
        }
        l.sort(Comparator.comparingLong((Mail m) -> m.time).reversed());
        return l;
    }

    private void save(UUID u) {
        List<Mail> l = cache.get(u);
        if (l == null) return;
        YamlConfiguration y = new YamlConfiguration();
        for (Mail m : l) {
            String q = "mail." + m.id;
            y.set(q + ".from", m.from);
            y.set(q + ".title", m.title);
            y.set(q + ".body", m.body);
            y.set(q + ".money", m.money);
            y.set(q + ".time", m.time);
            y.set(q + ".read", m.read);
            y.set(q + ".items", new ArrayList<>(m.items));
        }
        try {
            y.save(new File(dir, u + ".yml"));
        } catch (Exception e) {
            plugin.getLogger().warning("[우편] 저장 실패: " + e);
        }
    }

    // ------------------------------------------------------------------ 보내기 (다른 기능에서도 써요)

    /** 우편 보내기. 접속 중이면 바로 알림 */
    public void send(UUID to, String from, String title, String body, double money, List<ItemStack> items) {
        Mail m = new Mail();
        m.id = Long.toString(System.currentTimeMillis(), 36) + Integer.toString(new Random().nextInt(1296), 36);
        m.from = from == null ? "관리자" : from;
        m.title = title == null || title.isBlank() ? "우편" : title;
        m.body = body == null ? "" : body;
        m.money = Math.max(0, money);
        m.time = System.currentTimeMillis();
        if (items != null) for (ItemStack it : items) if (it != null && !it.getType().isAir()) m.items.add(it.clone());
        boolean wasLoaded = cache.containsKey(to);
        mails(to).add(0, m);
        save(to);
        Player p = Bukkit.getPlayer(to);
        if (p != null) {
            plugin.msg(p, "&e📬 새 우편이 왔어요: &f" + m.title + " &7(/우편함)");
            p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.4f, 1.6f);
            if (modView.contains(to)) sendList(p, false);
        } else if (!wasLoaded) cache.remove(to);
    }

    /**
     * 인벤토리에 넣고, 못 들어간 건 우편함으로 보내요.
     * @return 우편으로 간 게 있으면 true
     */
    public boolean giveOrMail(Player p, String title, ItemStack... items) {
        List<ItemStack> left = new ArrayList<>();
        for (ItemStack it : items) {
            if (it == null || it.getType().isAir()) continue;
            left.addAll(p.getInventory().addItem(it.clone()).values());
        }
        if (left.isEmpty()) return false;
        send(p.getUniqueId(), "시스템", title, "인벤토리가 꽉 차서 우편으로 보냈어요.", 0, left);
        plugin.msg(p, "&e인벤토리가 꽉 차서 &f" + title + "&e을(를) 우편함으로 보냈어요. &7(/우편함)");
        return true;
    }

    /** 플러그인 어디서나: 우편함이 없으면 바닥에 떨어뜨려요 */
    public static void give(Player p, String title, ItemStack... items) {
        CHPlay pl = CHPlay.get();
        if (pl != null && pl.mail() != null) {
            pl.mail().giveOrMail(p, title, items);
            return;
        }
        for (ItemStack it : items)
            if (it != null && !it.getType().isAir())
                p.getInventory().addItem(it).values().forEach(l -> p.getWorld().dropItemNaturally(p.getLocation(), l));
    }

    public int unread(UUID u) {
        int n = 0;
        for (Mail m : mails(u)) if (!m.read) n++;
        return n;
    }

    /** 한 통 받기. 다 받았으면 true (우편 삭제), 일부만 받으면 false */
    private boolean take(Player p, Mail m) {
        m.read = true;
        if (m.money > 0) {
            if (plugin.economy().deposit(p, m.money)) {
                plugin.msg(p, "&a" + String.format("%,d", Math.round(m.money)) + "원을 받았어요.");
                m.money = 0;
            }
        }
        List<ItemStack> left = new ArrayList<>();
        for (ItemStack it : m.items) {
            Map<Integer, ItemStack> rest = p.getInventory().addItem(it.clone());
            left.addAll(rest.values());
        }
        m.items = left;
        return m.items.isEmpty() && m.money <= 0;
    }

    private Mail find(UUID u, String id) {
        for (Mail m : mails(u)) if (m.id.equals(id)) return m;
        return null;
    }

    private void takeOne(Player p, String id) {
        Mail m = find(p.getUniqueId(), id);
        if (m == null) return;
        boolean done = take(p, m);
        if (done) mails(p.getUniqueId()).remove(m);
        save(p.getUniqueId());
        if (done) {
            tell(p, "&a우편을 받았어요: &f" + m.title);
            p.playSound(p.getLocation(), Sound.ENTITY_ITEM_PICKUP, 0.5f, 1.2f);
        } else tell(p, "&c인벤토리가 꽉 차서 일부는 우편에 남겨 뒀어요.");
    }

    private void takeAll(Player p) {
        List<Mail> l = mails(p.getUniqueId());
        int got = 0;
        boolean full = false;
        for (Mail m : new ArrayList<>(l)) {
            if (take(p, m)) {
                l.remove(m);
                got++;
            } else {
                full = true;
                break;
            }
        }
        save(p.getUniqueId());
        if (got > 0) p.playSound(p.getLocation(), Sound.ENTITY_ITEM_PICKUP, 0.5f, 1.2f);
        tell(p, full ? "&e" + got + "통을 받았어요. &c인벤토리가 꽉 차서 나머지는 남겨 뒀어요." : "&a우편 " + got + "통을 모두 받았어요.");
    }

    private void tell(Player p, String msg) {
        if (modView.contains(p.getUniqueId()) && Net.modded(p)) Net.send(p, "mail_msg|" + c(msg));
        else plugin.msg(p, msg);
    }

    // ------------------------------------------------------------------ 모드 화면

    private static String c(String s) {
        if (s == null) return "";
        return s.replace("|", "/").replace(L, " ").replace(F, " ").replace("\n", " ");
    }

    private void sendList(Player p, boolean open) {
        UUID u = p.getUniqueId();
        List<Mail> l = mails(u);
        int pages = Math.max(1, (l.size() + MOD_PER_PAGE - 1) / MOD_PER_PAGE);
        int page = Math.max(0, Math.min(modPage.getOrDefault(u, 0), pages - 1));
        modPage.put(u, page);
        StringJoiner j = new StringJoiner(L);
        for (int i = page * MOD_PER_PAGE; i < Math.min(l.size(), (page + 1) * MOD_PER_PAGE); i++) {
            Mail m = l.get(i);
            int count = 0;
            for (ItemStack it : m.items) count += it.getAmount();
            String icon = m.items.isEmpty() ? CaptureService.spec(new ItemStack(m.money > 0 ? Material.GOLD_INGOT : Material.PAPER))
                    : CaptureService.spec(m.items.get(0));
            j.add(String.join(F, m.id, c(m.title), c(m.from), FMT.format(new Date(m.time)), m.read ? "1" : "0",
                    String.valueOf(Math.round(m.money)), String.valueOf(count), c(icon)));
        }
        Net.send(p, String.join("|", "mail", open ? "1" : "0", String.valueOf(page), String.valueOf(pages),
                String.valueOf(unread(u)), String.valueOf(l.size()), j.toString()));
    }

    private void sendDetail(Player p, String id) {
        Mail m = find(p.getUniqueId(), id);
        if (m == null) return;
        if (!m.read) {
            m.read = true;
            save(p.getUniqueId());
        }
        StringJoiner j = new StringJoiner(L);
        for (ItemStack it : m.items) {
            String name = it.hasItemMeta() && it.getItemMeta().hasDisplayName()
                    ? net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(it.getItemMeta().displayName())
                    : prettyName(it.getType());
            j.add(String.join(F, c(CaptureService.spec(it)), String.valueOf(it.getAmount()), c(name)));
        }
        Net.send(p, String.join("|", "mail_detail", m.id, c(m.title), c(m.from), FMT.format(new Date(m.time)),
                String.valueOf(Math.round(m.money)), c(m.body), j.toString()));
    }

    private static String prettyName(Material m) {
        String s = m.name().toLowerCase(Locale.ROOT).replace('_', ' ');
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    public void onMessage(Player p, String text) {
        String[] a = text.split("\\|", -1);
        UUID u = p.getUniqueId();
        switch (a[0]) {
            case "mail_close" -> modView.remove(u);
            case "mail_page" -> {
                try { modPage.put(u, Integer.parseInt(a[1])); } catch (RuntimeException ignored) { }
                sendList(p, false);
            }
            case "mail_view" -> {
                if (a.length > 1) sendDetail(p, a[1]);
                sendList(p, false);
            }
            case "mail_take" -> {
                if (a.length > 1) takeOne(p, a[1]);
                sendList(p, false);
                if (a.length > 1 && find(u, a[1]) != null) sendDetail(p, a[1]);
            }
            case "mail_all" -> {
                takeAll(p);
                sendList(p, false);
            }
            default -> { }
        }
    }

    public void open(Player p) {
        if (Net.modded(p)) {
            modView.add(p.getUniqueId());
            sendList(p, true);
            return;
        }
        p.openInventory(new Box(p, 0).getInventory());
    }

    // ------------------------------------------------------------------ 상자 창 (모드 없을 때)

    final class Box implements InventoryHolder {
        final Inventory inv;
        final int page;
        final Map<Integer, String> slots = new HashMap<>();

        Box(Player p, int page) {
            List<Mail> l = mails(p.getUniqueId());
            int pages = Math.max(1, (l.size() + CHEST_PER_PAGE - 1) / CHEST_PER_PAGE);
            this.page = Math.max(0, Math.min(page, pages - 1));
            inv = Bukkit.createInventory(this, 54, Text.c("우편함 (" + (this.page + 1) + "/" + pages + ") · " + l.size() + "통"));
            for (int i = 0; i < CHEST_PER_PAGE; i++) {
                int idx = this.page * CHEST_PER_PAGE + i;
                if (idx >= l.size()) break;
                Mail m = l.get(idx);
                ItemStack ic = m.items.isEmpty() ? new ItemStack(m.money > 0 ? Material.GOLD_INGOT : Material.PAPER) : m.items.get(0).clone();
                ic.setAmount(1);
                List<String> lore = new ArrayList<>();
                lore.add("&7보낸 사람: &f" + m.from);
                lore.add("&7" + FMT.format(new Date(m.time)));
                if (!m.body.isEmpty()) {
                    lore.add("");
                    for (String line : m.body.split("\\\\n")) lore.add("&f" + line);
                }
                lore.add("");
                if (m.money > 0) lore.add("&6골드 " + String.format("%,d", Math.round(m.money)) + "원");
                for (ItemStack it : m.items.subList(0, Math.min(8, m.items.size())))
                    lore.add("&7- " + (it.hasItemMeta() && it.getItemMeta().hasDisplayName()
                            ? net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(it.getItemMeta().displayName())
                            : prettyName(it.getType())) + " x" + it.getAmount());
                if (m.items.size() > 8) lore.add("&8... 외 " + (m.items.size() - 8) + "칸");
                lore.add("");
                lore.add("&e클릭해서 받기");
                ItemStack shown = Text.item(Material.PAPER, (m.read ? "&f" : "&e✉ ") + m.title, lore);
                ItemMeta meta = ic.getItemMeta();
                meta.displayName(shown.getItemMeta().displayName());
                meta.lore(shown.getItemMeta().lore());
                ic.setItemMeta(meta);
                inv.setItem(i, ic);
                slots.put(i, m.id);
            }
            ItemStack glass = Text.item(Material.GRAY_STAINED_GLASS_PANE, " ", List.of());
            for (int i = 45; i < 54; i++) inv.setItem(i, glass);
            if (this.page > 0) inv.setItem(45, Text.item(Material.ARROW, "&f이전 페이지", List.of()));
            inv.setItem(49, Text.item(Material.CHEST, "&a모두 받기", List.of("&7우편 " + l.size() + "통")));
            if (this.page < pages - 1) inv.setItem(53, Text.item(Material.ARROW, "&f다음 페이지", List.of()));
        }

        @Override
        public Inventory getInventory() { return inv; }
    }

    /** 관리자가 보낼 물건 넣는 창 */
    final class Compose implements InventoryHolder {
        final Inventory inv;
        final String target;

        Compose(String target) {
            this.target = target;
            inv = Bukkit.createInventory(this, 54, Text.c("우편 보내기 → " + target + " (닫으면 다음 단계)"));
        }

        @Override
        public Inventory getInventory() { return inv; }
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder() instanceof Box b)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p)) return;
        int raw = e.getRawSlot();
        if (raw == 45 && b.page > 0) p.openInventory(new Box(p, b.page - 1).getInventory());
        else if (raw == 53) p.openInventory(new Box(p, b.page + 1).getInventory());
        else if (raw == 49) {
            takeAll(p);
            p.openInventory(new Box(p, b.page).getInventory());
        } else if (b.slots.containsKey(raw)) {
            takeOne(p, b.slots.get(raw));
            p.openInventory(new Box(p, b.page).getInventory());
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof Box) e.setCancelled(true);
    }

    @EventHandler
    public void onCloseCompose(InventoryCloseEvent e) {
        if (!(e.getInventory().getHolder() instanceof Compose cp) || !(e.getPlayer() instanceof Player p)) return;
        List<ItemStack> items = new ArrayList<>();
        for (ItemStack it : cp.inv.getContents()) if (it != null && !it.getType().isAir()) items.add(it.clone());
        cp.inv.clear();
        String target = cp.target;
        Bukkit.getScheduler().runTask(plugin, () -> askTitle(p, target, items));
    }

    private void giveBack(Player p, List<ItemStack> items) {
        for (ItemStack it : items)
            for (ItemStack left : p.getInventory().addItem(it).values()) p.getWorld().dropItemNaturally(p.getLocation(), left);
    }

    private void askTitle(Player p, String target, List<ItemStack> items) {
        plugin.msg(p, "&7넣은 물건: &f" + items.size() + "칸 &8(취소하면 돌려받아요)");
        int[] stage = {0}; // 0 제목 · 1 내용 · 2 골드 · 3 보냄 (중간에 취소하면 물건을 돌려줘요)
        plugin.chat().ask(p, "&e우편 &f제목&e을 입력하세요.", title -> {
            stage[0] = 1;
            plugin.chat().ask(p, "&e우편 &f내용&e을 입력하세요. &7(없으면 &f-&7, 줄바꿈은 &f\\n&7)", body -> {
                stage[0] = 2;
                plugin.chat().ask(p, "&e함께 보낼 &f골드&e를 입력하세요. &7(없으면 0)", gold -> {
                    double money = Math.max(0, Double.parseDouble(gold.replace(",", "")));
                    stage[0] = 3;
                    int n = deliver(target, title, body.equals("-") ? "" : body, money, items);
                    plugin.msg(p, n <= 0 ? "&c받을 사람을 찾지 못했어요." : "&a우편을 보냈어요. &7(" + n + "명)");
                    if (n <= 0) giveBack(p, items);
                }, () -> {
                    if (stage[0] < 3) {
                        giveBack(p, items);
                        plugin.msg(p, "&7보내기를 취소해서 물건을 돌려드렸어요.");
                    }
                });
            }, () -> {
                if (stage[0] < 2) {
                    giveBack(p, items);
                    plugin.msg(p, "&7보내기를 취소해서 물건을 돌려드렸어요.");
                }
            });
        }, () -> {
            if (stage[0] < 1) {
                giveBack(p, items);
                plugin.msg(p, "&7보내기를 취소해서 물건을 돌려드렸어요.");
            }
        });
    }

    /** 대상에게 보내기. 보낸 사람 수 */
    private int deliver(String target, String title, String body, double money, List<ItemStack> items) {
        if (target.equals("전체")) {
            int n = 0;
            for (OfflinePlayer op : Bukkit.getOfflinePlayers()) {
                if (!op.hasPlayedBefore() && !op.isOnline()) continue;
                send(op.getUniqueId(), "관리자", title, body, money, items);
                n++;
            }
            return n;
        }
        Player on = Bukkit.getPlayerExact(target);
        OfflinePlayer op = on != null ? on : Bukkit.getOfflinePlayerIfCached(target);
        if (op == null || (!op.hasPlayedBefore() && !op.isOnline())) return 0;
        send(op.getUniqueId(), "관리자", title, body, money, items);
        return 1;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!p.isOnline()) return;
            int n = unread(p.getUniqueId());
            if (n > 0) {
                plugin.msg(p, "&e📬 새 우편 " + n + "통이 있어요! &7(/우편함)");
                p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.4f, 1.6f);
            }
        }, 60L);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID u = e.getPlayer().getUniqueId();
        cache.remove(u);
        modView.remove(u);
        modPage.remove(u);
    }

    // ------------------------------------------------------------------ 명령어

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (cmd.getName().equals("우편함")) {
            if (s instanceof Player p) open(p);
            return true;
        }
        if (!s.hasPermission("chplay.admin")) {
            plugin.msg(s, "&c권한이 없어요.");
            return true;
        }
        if (a.length >= 2 && a[0].equals("보내기")) {
            if (!(s instanceof Player p)) {
                plugin.msg(s, "&c게임 안에서 써 주세요.");
                return true;
            }
            String target = a[1];
            if (!target.equals("전체")) {
                OfflinePlayer op = Bukkit.getPlayerExact(target) != null ? Bukkit.getPlayerExact(target) : Bukkit.getOfflinePlayerIfCached(target);
                if (op == null) {
                    plugin.msg(s, "&c그런 플레이어가 없어요.");
                    return true;
                }
            }
            p.openInventory(new Compose(target).getInventory());
            return true;
        }
        plugin.msg(s, "&e/우편관리 보내기 <닉네임|전체> &7- 큰 상자에 물건을 넣고 닫으면 제목 · 내용 · 골드를 물어봐요");
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        List<String> out = new ArrayList<>();
        if (!cmd.getName().equals("우편관리")) return out;
        if (a.length == 1) out.add("보내기");
        else if (a.length == 2) {
            out.add("전체");
            Bukkit.getOnlinePlayers().forEach(p -> out.add(p.getName()));
        }
        String last = a.length == 0 ? "" : a[a.length - 1];
        out.removeIf(x -> !x.startsWith(last));
        return out;
    }
}
