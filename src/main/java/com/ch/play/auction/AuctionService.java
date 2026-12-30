package com.ch.play.auction;

import com.ch.play.CHPlay;
import com.ch.play.Net;
import com.ch.play.Text;
import com.ch.play.pal.CaptureService;
import com.ch.play.station.Materials;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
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
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.FileWriter;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.text.SimpleDateFormat;
import java.util.*;

/**
 * 경매장 (즉시 구매만)
 *
 * 안전 규칙 (아이템 · 돈 복사 막기)
 *  - 모든 처리는 서버 메인 스레드에서 하나씩. 물품은 목록에 있을 때만 "판매중" 이고, 팔리거나 내려가면 바로 목록에서 빠져요.
 *  - 구매: 판매중 확인 → 돈 빼기(실패하면 끝) → 목록에서 빼고 바로 저장 → 물건 주기(꽉 차면 우편) → 판매자에게 돈은 우편으로
 *  - 등록: 슬롯의 아이템이 화면에서 본 것과 같은지 확인 → 슬롯 비우기 → 목록에 넣고 바로 저장
 *  - 저장: 임시 파일에 쓰고 한 번에 바꿔치기 · 모든 거래는 auction-log.txt 에 아이템까지 남겨요 (문제 생기면 되살리기)
 *
 * 서버 → 클라: ah|1|골드|내 등록 수|최대|수수료%  ·  ah_list|분류|정렬|쪽|쪽수|검색어|행...  ·  ah_mine|행...  ·  ah_gold|골드 · ah_msg|글
 *   행: id¤이름¤가격¤판매자¤spec¤남은 분¤내것(1/0)   (¦ 로 이어요)
 * 클라 → 서버: ah_list|분류|정렬|쪽|검색어 · ah_buy|id|가격 · ah_cancel|id · ah_mine · ah_sell|슬롯|가격|재료|개수 · ah_close
 */
public final class AuctionService implements Listener, TabExecutor {

    static final List<String> CATS = List.of("전체", "장비", "펠", "재료", "블록", "기타");
    static final String[] SORTS = {"최신순", "싼 순", "비싼 순"};
    private static final String L = "¦", F = "¤";
    private static final int MOD_PER_PAGE = 32, CHEST_PER_PAGE = 45;

    static final class Listing {
        long id;
        UUID seller;
        String sellerName;
        ItemStack item;
        long price;
        long created, expires;
        String cat, name;
    }

    private final CHPlay plugin;
    private final File file, logFile;
    private final Map<Long, Listing> listings = new LinkedHashMap<>();
    private long nextId = 1;
    private final Set<UUID> modView = new HashSet<>();
    private final BukkitTask task;

    public AuctionService(CHPlay plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "auction.yml");
        this.logFile = new File(plugin.getDataFolder(), "auction-log.txt");
        load();
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::expireTick, 20L * 30, 20L * 60);
    }

    public void shutdown() {
        task.cancel();
        save();
    }

    // ------------------------------------------------------------------ 설정

    private double fee() {
        return Math.max(0, Math.min(0.9, plugin.getConfig().getDouble("auction.fee", 0.05)));
    }

    private int maxListings() {
        return Math.max(1, plugin.getConfig().getInt("auction.max-listings", 10));
    }

    private long hours() {
        return Math.max(1, plugin.getConfig().getLong("auction.hours", 48));
    }

    private long minPrice() {
        return Math.max(1, plugin.getConfig().getLong("auction.min-price", 1));
    }

    private long maxPrice() {
        return Math.max(minPrice(), plugin.getConfig().getLong("auction.max-price", 1_000_000_000L));
    }

    // ------------------------------------------------------------------ 저장

    private void load() {
        if (!file.exists()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        nextId = Math.max(1, y.getLong("next-id", 1));
        ConfigurationSection s = y.getConfigurationSection("listings");
        if (s == null) return;
        boolean broken = false;
        for (String k : s.getKeys(false)) {
            ConfigurationSection c = s.getConfigurationSection(k);
            if (c == null) continue;
            try {
                Listing l = new Listing();
                l.id = Long.parseLong(k);
                l.seller = UUID.fromString(c.getString("seller", ""));
                l.sellerName = c.getString("seller-name", "?");
                l.item = ItemStack.deserializeBytes(Base64.getDecoder().decode(c.getString("item", "")));
                l.price = c.getLong("price");
                l.created = c.getLong("created");
                l.expires = c.getLong("expires");
                l.name = nameOf(l.item);
                l.cat = catOf(l.item);
                if (l.item == null || l.item.getType().isAir() || l.price <= 0) throw new IllegalStateException("빈 물품");
                listings.put(l.id, l);
                nextId = Math.max(nextId, l.id + 1);
            } catch (Exception ex) {
                broken = true;
                plugin.getLogger().warning("[경매장] 물품 " + k + " 을(를) 못 읽었어요: " + ex.getMessage());
            }
        }
        if (broken) {
            // 못 읽은 물품이 저장하면서 사라지지 않게 원본을 남겨 둬요
            try {
                File bak = new File(file.getParentFile(), "auction-broken-" + System.currentTimeMillis() + ".yml");
                Files.copy(file.toPath(), bak.toPath());
                plugin.getLogger().warning("[경매장] 원본을 " + bak.getName() + " 으로 남겨 뒀어요. 관리자에게 알려 주세요.");
            } catch (Exception ignored) {
            }
        }
    }

    /** 임시 파일에 쓰고 한 번에 바꿔요 (도중에 꺼져도 파일이 깨지지 않게) */
    private boolean save() {
        YamlConfiguration y = new YamlConfiguration();
        y.set("next-id", nextId);
        for (Listing l : listings.values()) {
            String k = "listings." + l.id;
            y.set(k + ".seller", l.seller.toString());
            y.set(k + ".seller-name", l.sellerName);
            y.set(k + ".item", Base64.getEncoder().encodeToString(l.item.serializeAsBytes()));
            y.set(k + ".price", l.price);
            y.set(k + ".created", l.created);
            y.set(k + ".expires", l.expires);
        }
        try {
            plugin.getDataFolder().mkdirs();
            File tmp = new File(file.getParentFile(), "auction.yml.tmp");
            y.save(tmp);
            try {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (Exception atomicFail) {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            return true;
        } catch (Exception ex) {
            plugin.getLogger().severe("[경매장] auction.yml 저장 실패: " + ex);
            return false;
        }
    }

    private void log(String what, Listing l, String who) {
        try (FileWriter w = new FileWriter(logFile, true)) {
            w.write(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date()) + " " + what + " #" + l.id
                    + " 판매자=" + l.sellerName + "(" + l.seller + ") " + (who == null ? "" : "상대=" + who + " ")
                    + "가격=" + l.price + " 물건=" + l.name + " x" + l.item.getAmount()
                    + " 데이터=" + Base64.getEncoder().encodeToString(l.item.serializeAsBytes()) + "\n");
        } catch (Exception ex) {
            plugin.getLogger().warning("[경매장] 기록 실패: " + ex);
        }
    }

    // ------------------------------------------------------------------ 분류 · 이름

    static String nameOf(ItemStack it) {
        if (it == null) return "";
        ItemMeta m = it.getItemMeta();
        if (m != null && m.hasDisplayName()) return PlainTextComponentSerializer.plainText().serialize(m.displayName());
        if (m != null && m.hasItemName()) return PlainTextComponentSerializer.plainText().serialize(m.itemName());
        return it.getType().name().toLowerCase(Locale.ROOT).replace('_', ' ');
    }

    private String catOf(ItemStack it) {
        if (it == null) return "기타";
        if ((plugin.pals() != null && plugin.pals().sphereOf(it) != null) || (plugin.knuckles() != null && plugin.knuckles().of(it) != null))
            return "펠";
        String mid = Materials.idOf(it);
        if (mid != null) return mid.startsWith("pal_feed") ? "펠" : "재료";
        try {
            if (com.ch.rpgcore.item.RpgItems.isEquipment(it)) return "장비";
        } catch (Throwable ignored) {
        }
        String n = it.getType().name();
        if (n.endsWith("_SWORD") || n.endsWith("_AXE") || n.endsWith("BOW") || n.endsWith("_HELMET") || n.endsWith("_CHESTPLATE")
                || n.endsWith("_LEGGINGS") || n.endsWith("_BOOTS") || n.equals("TRIDENT") || n.equals("MACE") || n.equals("SHIELD"))
            return "장비";
        if (it.getType().isBlock()) return "블록";
        return "기타";
    }

    private List<Listing> query(String cat, int sort, String q) {
        long now = System.currentTimeMillis();
        String qq = q == null ? "" : q.trim().toLowerCase(Locale.ROOT).replace(" ", "");
        List<Listing> out = new ArrayList<>();
        for (Listing l : listings.values()) {
            if (l.expires <= now) continue;
            if (!qq.isEmpty() && !l.name.toLowerCase(Locale.ROOT).replace(" ", "").contains(qq)) continue;
            if (qq.isEmpty() && !"전체".equals(cat) && !l.cat.equals(cat)) continue;
            out.add(l);
        }
        switch (sort) {
            case 1 -> out.sort(Comparator.comparingLong((Listing l) -> l.price).thenComparingLong(l -> l.id));
            case 2 -> out.sort(Comparator.comparingLong((Listing l) -> -l.price).thenComparingLong(l -> l.id));
            default -> out.sort(Comparator.comparingLong((Listing l) -> -l.id));
        }
        return out;
    }

    private List<Listing> mine(UUID u) {
        List<Listing> out = new ArrayList<>();
        for (Listing l : listings.values()) if (l.seller.equals(u)) out.add(l);
        out.sort(Comparator.comparingLong((Listing l) -> -l.id));
        return out;
    }

    // ------------------------------------------------------------------ 등록

    /**
     * 인벤토리 슬롯의 아이템을 통째로 올려요.
     * expectType/expectAmount 가 있으면 화면에서 본 아이템과 같은지 확인 (옮겼으면 거절)
     */
    public void sell(Player p, int slot, long price, String expectType, int expectAmount) {
        if (!plugin.economy().ok()) {
            tell(p, "&c경제 플러그인이 없어서 경매장을 쓸 수 없어요.");
            return;
        }
        if (price < minPrice() || price > maxPrice()) {
            tell(p, "&c가격은 " + Text.money(minPrice()) + "G ~ " + Text.money(maxPrice()) + "G 사이로 정해요.");
            return;
        }
        if (mine(p.getUniqueId()).size() >= maxListings()) {
            tell(p, "&c한 번에 " + maxListings() + "개까지만 올릴 수 있어요.");
            return;
        }
        if (slot < 0 || slot > 35) {
            tell(p, "&c올릴 수 없는 칸이에요.");
            return;
        }
        ItemStack it = p.getInventory().getItem(slot);
        if (it == null || it.getType().isAir()) {
            tell(p, "&c올릴 아이템이 없어요.");
            return;
        }
        if (expectType != null && (!it.getType().name().equals(expectType) || it.getAmount() != expectAmount)) {
            tell(p, "&c아이템이 바뀌었어요. 다시 골라 주세요.");
            return;
        }
        String why = blocked(it);
        if (why != null) {
            tell(p, "&c" + why);
            return;
        }
        // 슬롯을 비우고 → 목록에 넣고 → 바로 저장
        ItemStack taken = it.clone();
        p.getInventory().setItem(slot, null);
        Listing l = new Listing();
        l.id = nextId++;
        l.seller = p.getUniqueId();
        l.sellerName = p.getName();
        l.item = taken;
        l.price = price;
        l.created = System.currentTimeMillis();
        l.expires = l.created + hours() * 3600_000L;
        l.name = nameOf(taken);
        l.cat = catOf(taken);
        listings.put(l.id, l);
        if (!save()) {
            // 저장이 안 되면 되돌려요
            listings.remove(l.id);
            plugin.mail().giveOrMail(p, "경매장 등록 취소", taken);
            tell(p, "&c저장에 실패해서 등록을 취소했어요. 관리자에게 알려 주세요.");
            return;
        }
        log("등록", l, null);
        p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.5f, 1.4f);
        tell(p, "&a" + l.name + " ×" + taken.getAmount() + " 을(를) &6" + Text.money(price) + "G&a 에 올렸어요. &7(" + hours() + "시간 동안)");
        refresh(p);
    }

    private String blocked(ItemStack it) {
        try {
            if (com.ch.rpgcore.item.RpgItems.isCombatCopy(it)) return "전투용 복사 무기는 올릴 수 없어요.";
            if (com.ch.rpgcore.item.RpgItems.isUntradeable(it)) return "거래 불가 아이템이에요.";
        } catch (Throwable ignored) {
        }
        for (String m : plugin.getConfig().getStringList("auction.blocked-materials"))
            if (it.getType().name().equalsIgnoreCase(m)) return "경매장에 올릴 수 없는 아이템이에요.";
        return null;
    }

    // ------------------------------------------------------------------ 구매

    public void buy(Player p, long id, long expectPrice) {
        Listing l = listings.get(id);
        if (l == null) {
            tell(p, "&c이미 팔렸거나 내려간 물건이에요.");
            refresh(p);
            return;
        }
        if (l.expires <= System.currentTimeMillis()) {
            expire(l);
            tell(p, "&c판매 기간이 끝난 물건이에요.");
            refresh(p);
            return;
        }
        if (l.seller.equals(p.getUniqueId())) {
            tell(p, "&c내가 올린 물건은 살 수 없어요. &7(내 물건 탭에서 내릴 수 있어요)");
            return;
        }
        if (expectPrice >= 0 && expectPrice != l.price) {
            tell(p, "&c가격이 달라요. 다시 확인해 주세요.");
            refresh(p);
            return;
        }
        if (!plugin.economy().ok()) {
            tell(p, "&c경제 플러그인이 없어서 살 수 없어요.");
            return;
        }
        if (plugin.economy().balance(p) < l.price) {
            tell(p, "&c골드가 모자라요. &7(" + Text.money(l.price) + "G 필요)");
            return;
        }
        // 1) 목록에서 먼저 빼고 (다른 사람이 못 사게)
        listings.remove(l.id);
        // 2) 돈 빼기 (실패하면 되돌리기)
        if (!plugin.economy().withdraw(p, l.price)) {
            listings.put(l.id, l);
            tell(p, "&c골드를 빼지 못했어요. 다시 해 주세요.");
            return;
        }
        // 3) 바로 저장 + 기록 (다시 켜져도 다시 팔리지 않게)
        save();
        log("구매", l, p.getName() + "(" + p.getUniqueId() + ")");
        // 4) 물건 주기 (꽉 차면 우편함)
        plugin.mail().giveOrMail(p, "경매장 구매: " + l.name, l.item.clone());
        // 5) 판매자에게 돈은 우편으로 (접속 안 해도 안전)
        long pay = Math.max(0, Math.round(l.price * (1 - fee())));
        plugin.mail().send(l.seller, "경매장", "판매 완료: " + l.name, p.getName() + " 님이 " + Text.money(l.price) + "G 에 샀어요."
                + (fee() > 0 ? " (수수료 " + Math.round(fee() * 100) + "% 빼고 " + Text.money(pay) + "G)" : ""), pay, null);
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.5f, 1.6f);
        tell(p, "&a" + l.name + " ×" + l.item.getAmount() + " 을(를) &6" + Text.money(l.price) + "G&a 에 샀어요.");
        refresh(p);
    }

    // ------------------------------------------------------------------ 내리기 · 만료

    public void cancel(Player p, long id) {
        Listing l = listings.get(id);
        if (l == null || !l.seller.equals(p.getUniqueId())) {
            tell(p, "&c이미 팔렸거나 내려간 물건이에요.");
            refresh(p);
            return;
        }
        listings.remove(l.id);
        save();
        log("내림", l, null);
        plugin.mail().giveOrMail(p, "경매장에서 내린 물건", l.item.clone());
        tell(p, "&a" + l.name + " 을(를) 내렸어요.");
        refresh(p);
    }

    private void expire(Listing l) {
        if (listings.remove(l.id) == null) return;
        save();
        log("만료", l, null);
        plugin.mail().send(l.seller, "경매장", "판매 기간 끝: " + l.name, "팔리지 않아서 돌려드려요.", 0, List.of(l.item.clone()));
    }

    private void expireTick() {
        long now = System.currentTimeMillis();
        for (Listing l : new ArrayList<>(listings.values())) if (l.expires <= now) expire(l);
    }

    private void adminRemove(CommandSender s, long id) {
        Listing l = listings.remove(id);
        if (l == null) {
            plugin.msg(s, "&c그 번호의 물품이 없어요.");
            return;
        }
        save();
        log("관리자 내림(" + s.getName() + ")", l, null);
        plugin.mail().send(l.seller, "경매장", "관리자가 내린 물건: " + l.name, "관리자가 경매장에서 내렸어요.", 0, List.of(l.item.clone()));
        plugin.msg(s, "&a#" + id + " 을(를) 내리고 판매자에게 우편으로 돌려줬어요.");
    }

    // ------------------------------------------------------------------ 보내기 (모드)

    private void tell(Player p, String msg) {
        if (modView.contains(p.getUniqueId()) && Net.modded(p)) Net.send(p, "ah_msg|" + c(msg));
        else plugin.msg(p, msg);
    }

    private static String c(String s) {
        if (s == null) return "";
        return s.replace("|", "/").replace(L, " ").replace(F, " ");
    }

    private String row(Listing l, UUID viewer) {
        long left = Math.max(0, (l.expires - System.currentTimeMillis()) / 60000L);
        return String.join(F, String.valueOf(l.id), c(l.name), String.valueOf(l.price), c(l.sellerName),
                c(CaptureService.spec(l.item)), String.valueOf(left), l.seller.equals(viewer) ? "1" : "0");
    }

    private final Map<UUID, String[]> lastQuery = new HashMap<>();

    private void sendList(Player p, String cat, int sort, int page, String q) {
        lastQuery.put(p.getUniqueId(), new String[]{cat, String.valueOf(sort), String.valueOf(page), q == null ? "" : q});
        List<Listing> l = query(cat, sort, q);
        int pages = Math.max(1, (l.size() + MOD_PER_PAGE - 1) / MOD_PER_PAGE);
        page = Math.max(0, Math.min(page, pages - 1));
        StringJoiner j = new StringJoiner(L);
        for (int i = page * MOD_PER_PAGE; i < Math.min(l.size(), (page + 1) * MOD_PER_PAGE); i++) j.add(row(l.get(i), p.getUniqueId()));
        Net.send(p, String.join("|", "ah_list", c(cat), String.valueOf(sort), String.valueOf(page), String.valueOf(pages), c(q == null ? "" : q), j.toString()));
    }

    private void sendMine(Player p) {
        StringJoiner j = new StringJoiner(L);
        for (Listing l : mine(p.getUniqueId())) j.add(row(l, p.getUniqueId()));
        Net.send(p, "ah_mine|" + j);
    }

    private void sendHead(Player p, boolean open) {
        Net.send(p, String.join("|", "ah", open ? "1" : "0", String.valueOf(Math.round(plugin.economy().balance(p))),
                String.valueOf(mine(p.getUniqueId()).size()), String.valueOf(maxListings()), String.valueOf(Math.round(fee() * 100))));
    }

    /** 바뀐 뒤 화면 다시 보내기 */
    private void refresh(Player p) {
        if (modView.contains(p.getUniqueId()) && Net.modded(p)) {
            sendHead(p, false);
            String[] q = lastQuery.getOrDefault(p.getUniqueId(), new String[]{"전체", "0", "0", ""});
            sendList(p, q[0], num(q[1]), num(q[2]), q[3]);
            sendMine(p);
        } else if (p.getOpenInventory().getTopInventory().getHolder() instanceof Browse b) {
            p.openInventory(new Browse(b.cat, b.sort, b.page, b.query, p.getUniqueId()).getInventory());
        } else if (p.getOpenInventory().getTopInventory().getHolder() instanceof Mine) {
            p.openInventory(new Mine(p.getUniqueId()).getInventory());
        }
    }

    public void open(Player p) {
        if (Net.modded(p)) {
            modView.add(p.getUniqueId());
            sendHead(p, true);
            sendList(p, "전체", 0, 0, "");
            sendMine(p);
            return;
        }
        p.openInventory(new Browse("전체", 0, 0, "", p.getUniqueId()).getInventory());
    }

    public void onMessage(Player p, String text) {
        String[] a = text.split("\\|", -1);
        switch (a[0]) {
            case "ah_close" -> {
                modView.remove(p.getUniqueId());
                lastQuery.remove(p.getUniqueId());
            }
            case "ah_list" -> sendList(p, get(a, 1, "전체"), num(get(a, 2, "0")), num(get(a, 3, "0")), get(a, 4, ""));
            case "ah_mine" -> sendMine(p);
            case "ah_buy" -> buy(p, lnum(get(a, 1, "-1")), lnum(get(a, 2, "-1")));
            case "ah_cancel" -> cancel(p, lnum(get(a, 1, "-1")));
            case "ah_sell" -> sell(p, num(get(a, 1, "-1")), lnum(get(a, 2, "0")), get(a, 3, ""), num(get(a, 4, "0")));
            default -> { }
        }
    }

    private static String get(String[] a, int i, String d) {
        return i < a.length ? a[i] : d;
    }

    private static int num(String s) {
        try {
            return Integer.parseInt(s.trim());
        } catch (RuntimeException e) {
            return -1;
        }
    }

    private static long lnum(String s) {
        try {
            return Long.parseLong(s.trim().replace(",", ""));
        } catch (RuntimeException e) {
            return -1;
        }
    }

    // ------------------------------------------------------------------ 상자 창

    private ItemStack shown(Listing l, UUID viewer, String... extra) {
        ItemStack it = l.item.clone();
        ItemMeta m = it.getItemMeta();
        if (m != null) {
            List<net.kyori.adventure.text.Component> lore = m.hasLore() && m.lore() != null ? new ArrayList<>(m.lore()) : new ArrayList<>();
            lore.add(Text.c("&8────────────"));
            lore.add(Text.c("&f가격: &6" + Text.money(l.price) + "G"));
            lore.add(Text.c("&f판매자: &7" + l.sellerName));
            long left = Math.max(0, (l.expires - System.currentTimeMillis()) / 60000L);
            lore.add(Text.c("&f남은 시간: &7" + (left >= 60 ? left / 60 + "시간 " + left % 60 + "분" : left + "분")));
            for (String e : extra) lore.add(Text.c(e));
            m.lore(lore);
            it.setItemMeta(m);
        }
        return it;
    }

    final class Browse implements InventoryHolder {
        final Inventory inv;
        final String cat, query;
        final int sort, page;
        final Map<Integer, Long> slots = new HashMap<>();

        Browse(String cat, int sort, int page, String query, UUID viewer) {
            this.cat = cat;
            this.sort = Math.max(0, Math.min(SORTS.length - 1, sort));
            this.query = query == null ? "" : query;
            List<Listing> l = query(cat, this.sort, this.query);
            int pages = Math.max(1, (l.size() + CHEST_PER_PAGE - 1) / CHEST_PER_PAGE);
            this.page = Math.max(0, Math.min(page, pages - 1));
            String title = this.query.isEmpty() ? cat : "\"" + this.query + "\"";
            inv = Bukkit.createInventory(this, 54, Text.c("경매장 · " + title + " (" + (this.page + 1) + "/" + pages + ")"));
            for (int i = 0; i < CHEST_PER_PAGE; i++) {
                int idx = this.page * CHEST_PER_PAGE + i;
                if (idx >= l.size()) break;
                Listing x = l.get(idx);
                boolean own = x.seller.equals(viewer);
                inv.setItem(i, shown(x, viewer, "", own ? "&7내가 올린 물건" : "&e클릭해서 사기"));
                slots.put(i, x.id);
            }
            ItemStack glass = Text.item(Material.GRAY_STAINED_GLASS_PANE, " ", List.of());
            for (int i = 45; i < 54; i++) inv.setItem(i, glass);
            if (this.page > 0) inv.setItem(45, Text.item(Material.ARROW, "&f이전 페이지", List.of()));
            inv.setItem(46, Text.item(Material.HOPPER, "&e분류: &f" + cat, List.of("&7클릭해서 바꾸기")));
            inv.setItem(47, Text.item(Material.COMPARATOR, "&e정렬: &f" + SORTS[this.sort], List.of("&7클릭해서 바꾸기")));
            inv.setItem(48, Text.item(Material.COMPASS, "&e검색", List.of("&7클릭하고 채팅에 이름을 적어요")));
            inv.setItem(50, Text.item(Material.CHEST, "&e내 물건", List.of("&7올린 물건 보기 · 내리기")));
            inv.setItem(51, Text.item(Material.WRITABLE_BOOK, "&e올리는 법", List.of("&7팔 아이템을 손에 들고", "&f/경매장 등록 <가격>",
                    "&7수수료 " + Math.round(fee() * 100) + "% · 최대 " + maxListings() + "개 · " + hours() + "시간")));
            if (this.page < pages - 1) inv.setItem(53, Text.item(Material.ARROW, "&f다음 페이지", List.of()));
        }

        @Override
        public Inventory getInventory() { return inv; }
    }

    final class Confirm implements InventoryHolder {
        final Inventory inv;
        final long id, price;
        final Browse back;

        Confirm(Listing l, Browse back, UUID viewer) {
            this.id = l.id;
            this.price = l.price;
            this.back = back;
            inv = Bukkit.createInventory(this, 27, Text.c("정말 살까요?"));
            ItemStack glass = Text.item(Material.GRAY_STAINED_GLASS_PANE, " ", List.of());
            for (int i = 0; i < 27; i++) inv.setItem(i, glass);
            inv.setItem(13, shown(l, viewer));
            inv.setItem(11, Text.item(Material.LIME_CONCRETE, "&a사기 &6" + Text.money(l.price) + "G", List.of()));
            inv.setItem(15, Text.item(Material.RED_CONCRETE, "&c그만두기", List.of()));
        }

        @Override
        public Inventory getInventory() { return inv; }
    }

    final class Mine implements InventoryHolder {
        final Inventory inv;
        final Map<Integer, Long> slots = new HashMap<>();

        Mine(UUID u) {
            List<Listing> l = mine(u);
            inv = Bukkit.createInventory(this, 27, Text.c("경매장 · 내 물건 (" + l.size() + "/" + maxListings() + ")"));
            for (int i = 0; i < Math.min(18, l.size()); i++) {
                inv.setItem(i, shown(l.get(i), u, "", "&c쉬프트+클릭으로 내리기"));
                slots.put(i, l.get(i).id);
            }
            ItemStack glass = Text.item(Material.GRAY_STAINED_GLASS_PANE, " ", List.of());
            for (int i = 18; i < 27; i++) inv.setItem(i, glass);
            inv.setItem(22, Text.item(Material.OAK_DOOR, "&f경매장으로", List.of()));
        }

        @Override
        public Inventory getInventory() { return inv; }
    }

    private void askSearch(Player p, Browse b) {
        p.closeInventory();
        plugin.chat().ask(p, "&e찾을 물건 이름을 채팅에 적어요 &7(취소: 취소)",
                q -> p.openInventory(new Browse(b.cat, b.sort, 0, q.trim(), p.getUniqueId()).getInventory()),
                () -> p.openInventory(new Browse(b.cat, b.sort, b.page, b.query, p.getUniqueId()).getInventory()));
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        var h = e.getView().getTopInventory().getHolder();
        if (!(h instanceof Browse) && !(h instanceof Confirm) && !(h instanceof Mine)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p)) return;
        if (e.getClickedInventory() != e.getView().getTopInventory()) return;
        int raw = e.getRawSlot();
        UUID u = p.getUniqueId();
        if (h instanceof Browse b) {
            if (raw == 45 && b.page > 0) p.openInventory(new Browse(b.cat, b.sort, b.page - 1, b.query, u).getInventory());
            else if (raw == 53) p.openInventory(new Browse(b.cat, b.sort, b.page + 1, b.query, u).getInventory());
            else if (raw == 46) p.openInventory(new Browse(CATS.get((CATS.indexOf(b.cat) + 1) % CATS.size()), b.sort, 0, "", u).getInventory());
            else if (raw == 47) p.openInventory(new Browse(b.cat, (b.sort + 1) % SORTS.length, 0, b.query, u).getInventory());
            else if (raw == 48) askSearch(p, b);
            else if (raw == 50) p.openInventory(new Mine(u).getInventory());
            else if (b.slots.containsKey(raw)) {
                Listing l = listings.get(b.slots.get(raw));
                if (l == null) {
                    plugin.msg(p, "&c이미 팔렸거나 내려간 물건이에요.");
                    p.openInventory(new Browse(b.cat, b.sort, b.page, b.query, u).getInventory());
                } else if (!l.seller.equals(u)) p.openInventory(new Confirm(l, b, u).getInventory());
            }
        } else if (h instanceof Confirm cf) {
            if (raw == 11) {
                p.closeInventory();
                buy(p, cf.id, cf.price);
                p.openInventory(new Browse(cf.back.cat, cf.back.sort, cf.back.page, cf.back.query, u).getInventory());
            } else if (raw == 15) p.openInventory(new Browse(cf.back.cat, cf.back.sort, cf.back.page, cf.back.query, u).getInventory());
        } else if (h instanceof Mine m) {
            if (raw == 22) p.openInventory(new Browse("전체", 0, 0, "", u).getInventory());
            else if (m.slots.containsKey(raw) && e.isShiftClick()) {
                p.closeInventory();
                cancel(p, m.slots.get(raw));
                p.openInventory(new Mine(u).getInventory());
            }
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        var h = e.getView().getTopInventory().getHolder();
        if (h instanceof Browse || h instanceof Confirm || h instanceof Mine) e.setCancelled(true);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        modView.remove(e.getPlayer().getUniqueId());
        lastQuery.remove(e.getPlayer().getUniqueId());
    }

    // ------------------------------------------------------------------ 명령어

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (cmd.getName().equals("경매장관리")) return admin(s, a);
        if (!(s instanceof Player p)) return true;
        String sub = a.length > 0 ? a[0] : "";
        switch (sub) {
            case "등록", "판매" -> {
                if (a.length < 2) {
                    plugin.msg(p, "&7팔 아이템을 손에 들고: &f/경매장 등록 <가격> &7(들고 있는 묶음 전부)");
                    return true;
                }
                long price = lnum(a[1]);
                if (price <= 0) {
                    plugin.msg(p, "&c가격을 숫자로 적어 주세요.");
                    return true;
                }
                sell(p, p.getInventory().getHeldItemSlot(), price, null, 0);
            }
            case "내물건", "내목록" -> {
                if (Net.modded(p)) open(p);
                else p.openInventory(new Mine(p.getUniqueId()).getInventory());
            }
            default -> open(p);
        }
        return true;
    }

    private boolean admin(CommandSender s, String[] a) {
        if (!s.hasPermission("chplay.admin")) {
            plugin.msg(s, "&c권한이 없어요.");
            return true;
        }
        String sub = a.length > 0 ? a[0] : "";
        switch (sub) {
            case "내리기" -> {
                if (a.length < 2) plugin.msg(s, "&7/경매장관리 내리기 <번호> &8(판매자에게 우편으로 돌려줘요)");
                else adminRemove(s, lnum(a[1].replace("#", "")));
            }
            case "목록" -> {
                String who = a.length > 1 ? a[1] : null;
                int n = 0;
                for (Listing l : listings.values()) {
                    if (who != null && !l.sellerName.equalsIgnoreCase(who)) continue;
                    if (n++ >= 30) break;
                    plugin.msg(s, "&e#" + l.id + " &f" + l.name + " ×" + l.item.getAmount() + " &6" + Text.money(l.price) + "G &7" + l.sellerName);
                }
                plugin.msg(s, "&7전체 " + listings.size() + "개 · 기록: plugins/CH-Play/auction-log.txt");
            }
            default -> {
                plugin.msg(s, "&e/경매장관리 목록 [닉] &7- 올라온 물건 (번호 확인)");
                plugin.msg(s, "&e/경매장관리 내리기 <번호> &7- 강제로 내리기 (판매자에게 우편)");
            }
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        List<String> out = new ArrayList<>();
        if (cmd.getName().equals("경매장관리")) {
            if (a.length == 1) out.addAll(List.of("목록", "내리기"));
        } else if (a.length == 1) out.addAll(List.of("등록", "내물건"));
        String last = a.length == 0 ? "" : a[a.length - 1];
        out.removeIf(x -> !x.startsWith(last));
        return out;
    }

}
