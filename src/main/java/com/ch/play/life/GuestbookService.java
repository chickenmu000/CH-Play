package com.ch.play.life;

import com.ch.play.CHPlay;
import com.ch.play.Text;
import com.ch.play.land.Perm;
import com.ch.play.land.Plot;
import com.ch.play.station.StationMenu;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.io.File;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.*;

/**
 * 방명록 (연구소에서 만들어요): 내 땅 · 마을에 설치하면 누구나 우클릭해서 글을 남길 수 있어요.
 *   주인 · 멤버는 글을 지울 수 있어요 (쉬프트+우클릭). 쓴 사람도 자기 글은 지울 수 있어요.
 *   guestbooks.yml 에 저장
 */
public final class GuestbookService implements Listener {

    public record Entry(UUID author, String name, String text, long at) {}

    public static final class Book {
        final String world;
        final int x, y, z;
        final UUID owner;
        final List<Entry> entries = new ArrayList<>();

        Book(String world, int x, int y, int z, UUID owner) {
            this.world = world;
            this.x = x;
            this.y = y;
            this.z = z;
            this.owner = owner;
        }

        String key() { return key(world, x, y, z); }
        static String key(String w, int x, int y, int z) { return w + "," + x + "," + y + "," + z; }
    }

    private final CHPlay plugin;
    private final NamespacedKey itemKey;
    private final Map<String, Book> books = new HashMap<>();
    private final Map<UUID, Long> lastWrite = new HashMap<>();

    public GuestbookService(CHPlay plugin) {
        this.plugin = plugin;
        this.itemKey = new NamespacedKey(plugin, "guestbook");
    }

    private int maxEntries() { return Math.max(10, plugin.getConfig().getInt("life.guestbook.max-entries", 200)); }
    private int maxLength() { return Math.max(10, plugin.getConfig().getInt("life.guestbook.max-length", 60)); }
    private int writeCooldown() { return Math.max(0, plugin.getConfig().getInt("life.guestbook.cooldown", 60)); }

    // ------------------------------------------------------------------ 아이템

    public ItemStack item(int amount) {
        ItemStack it = Text.item(Material.LECTERN, "&e방명록", List.of(
                "&7내 땅 · 마을에 설치하면",
                "&7놀러 온 사람이 글을 남길 수 있어요.",
                "",
                "&e설치 후 우클릭: 읽기 · 쓰기"));
        ItemMeta meta = it.getItemMeta();
        meta.getPersistentDataContainer().set(itemKey, PersistentDataType.BYTE, (byte) 1);
        it.setItemMeta(meta);
        it.setAmount(Math.max(1, amount));
        return it;
    }

    public boolean isItem(ItemStack it) {
        return it != null && it.hasItemMeta() && it.getItemMeta().getPersistentDataContainer().has(itemKey, PersistentDataType.BYTE);
    }

    public Book at(Block b) {
        return b == null ? null : books.get(Book.key(b.getWorld().getName(), b.getX(), b.getY(), b.getZ()));
    }

    // ------------------------------------------------------------------ 설치 · 부수기

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        if (!isItem(e.getItemInHand())) return;
        Player p = e.getPlayer();
        Plot plot = plugin.plots().at(e.getBlockPlaced().getLocation());
        if (plot == null || !plot.owned() || !plot.member(p.getUniqueId())) {
            e.setCancelled(true);
            p.sendActionBar(Text.c("&c방명록은 내 땅 · 마을 안에만 설치할 수 있어요."));
            return;
        }
        Block b = e.getBlockPlaced();
        Book book = new Book(b.getWorld().getName(), b.getX(), b.getY(), b.getZ(), plot.owner != null ? plot.owner : p.getUniqueId());
        books.put(book.key(), book);
        save();
        plugin.msg(p, "&a방명록을 설치했어요. &7놀러 온 사람이 우클릭해서 글을 남길 수 있어요.");
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Book book = at(e.getBlock());
        if (book == null) return;
        Player p = e.getPlayer();
        if (!canManage(p, e.getBlock())) {
            e.setCancelled(true);
            return;
        }
        e.setDropItems(false);
        books.remove(book.key());
        save();
        e.getBlock().getWorld().dropItemNaturally(e.getBlock().getLocation().add(0.5, 0.5, 0.5), item(1));
        plugin.msg(p, "&7방명록을 회수했어요. &8(글 " + book.entries.size() + "개도 같이 지워졌어요)");
    }

    private boolean canManage(Player p, Block b) {
        if (p.hasPermission("chplay.admin.bypass")) return true;
        Plot plot = plugin.plots().at(b.getLocation());
        return plot != null && plot.can(p.getUniqueId(), Perm.BUILD);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent e) {
        e.blockList().removeIf(b -> at(b) != null);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPiston(BlockPistonExtendEvent e) {
        for (Block b : e.getBlocks()) if (at(b) != null) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPiston(BlockPistonRetractEvent e) {
        for (Block b : e.getBlocks()) if (at(b) != null) e.setCancelled(true);
    }

    /** 누구나 열 수 있어요 (땅 보호보다 나중에, 취소돼 있어도) */
    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getAction() != org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK) return;
        Book book = at(e.getClickedBlock());
        if (book == null) return;
        e.setCancelled(true);
        if (e.getHand() != EquipmentSlot.HAND) return;
        new Gui(e.getPlayer(), book, e.getClickedBlock(), 0).open();
    }

    // ------------------------------------------------------------------ 쓰기

    private void write(Player p, Book book, Block block) {
        Long last = lastWrite.get(p.getUniqueId());
        long wait = last == null ? 0 : (last + writeCooldown() * 1000L - System.currentTimeMillis()) / 1000;
        if (wait > 0) {
            p.sendActionBar(Text.c("&7조금 뒤에 다시 쓸 수 있어요. &f(" + Text.time(wait) + ")"));
            return;
        }
        plugin.chat().ask(p, "&e방명록에 남길 말을 입력하세요. &7(" + maxLength() + "자까지)", text -> {
            String t = text.replace('&', ' ').trim();
            if (t.isEmpty()) return;
            if (t.length() > maxLength()) t = t.substring(0, maxLength());
            if (books.get(book.key()) == null) return;
            book.entries.add(0, new Entry(p.getUniqueId(), p.getName(), t, System.currentTimeMillis()));
            while (book.entries.size() > maxEntries()) book.entries.remove(book.entries.size() - 1);
            lastWrite.put(p.getUniqueId(), System.currentTimeMillis());
            save();
            p.playSound(p.getLocation(), Sound.ITEM_BOOK_PAGE_TURN, 0.2f, 1.2f);
            plugin.msg(p, "&a방명록에 글을 남겼어요!");
            plugin.daily().progress(p, "guestbook", 1);
            Player owner = Bukkit.getPlayer(book.owner);
            if (owner != null && !owner.equals(p)) plugin.msg(owner, "&e[방명록] &f" + p.getName() + "&7 님이 글을 남겼어요: &f" + t);
        }, () -> new Gui(p, book, block, 0).open());
    }

    // ------------------------------------------------------------------ 창

    private final class Gui implements InventoryHolder, StationMenu {
        private final Player viewer;
        private final Book book;
        private final Block block;
        private int page;
        private final Inventory inv;

        Gui(Player viewer, Book book, Block block, int page) {
            this.viewer = viewer;
            this.book = book;
            this.block = block;
            this.page = page;
            String owner = Bukkit.getOfflinePlayer(book.owner).getName();
            this.inv = Bukkit.createInventory(this, 54, Text.c("&8" + (owner == null ? "" : owner + " 님의 ") + "방명록"));
        }

        @Override
        public Inventory getInventory() { return inv; }

        void open() {
            render();
            viewer.openInventory(inv);
        }

        void render() {
            inv.clear();
            SimpleDateFormat df = new SimpleDateFormat("MM/dd HH:mm");
            boolean manage = canManage(viewer, block);
            int from = page * 45;
            for (int i = 0; i < 45 && from + i < book.entries.size(); i++) {
                Entry en = book.entries.get(from + i);
                boolean mine = en.author().equals(viewer.getUniqueId());
                List<String> lore = new ArrayList<>(wrap(en.text(), 24));
                lore.add("&8" + df.format(new Date(en.at())));
                if (manage || mine) lore.add("&c쉬프트+우클릭: 지우기");
                inv.setItem(i, Text.item(mine ? Material.MAP : Material.PAPER, "&e" + en.name(), lore));
            }
            for (int i = 45; i < 54; i++) inv.setItem(i, Text.item(Material.GRAY_STAINED_GLASS_PANE, " ", List.of()));
            if (page > 0) inv.setItem(45, Text.item(Material.ARROW, "&f이전", List.of()));
            if (from + 45 < book.entries.size()) inv.setItem(53, Text.item(Material.ARROW, "&f다음", List.of()));
            inv.setItem(49, Text.item(Material.WRITABLE_BOOK, "&a✎ 글 남기기", List.of(
                    "&7글 " + book.entries.size() + "개", "&e클릭: 채팅으로 쓰기")));
        }

        @Override
        public void click(Player p, int slot, ClickType click) {
            if (slot == 49) {
                write(p, book, block);
                return;
            }
            if (slot == 45 && page > 0) {
                page--;
                render();
                return;
            }
            if (slot == 53 && (page + 1) * 45 < book.entries.size()) {
                page++;
                render();
                return;
            }
            if (slot < 45 && click == ClickType.SHIFT_RIGHT) {
                int idx = page * 45 + slot;
                if (idx >= book.entries.size()) return;
                Entry en = book.entries.get(idx);
                if (!canManage(p, block) && !en.author().equals(p.getUniqueId())) return;
                book.entries.remove(idx);
                save();
                render();
            }
        }
    }

    private static List<String> wrap(String s, int width) {
        List<String> out = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (char ch : s.toCharArray()) {
            line.append(ch);
            if (line.length() >= width) {
                out.add("&f" + line);
                line.setLength(0);
            }
        }
        if (line.length() > 0) out.add("&f" + line);
        return out;
    }

    // ------------------------------------------------------------------ 저장

    private File file() {
        return new File(plugin.getDataFolder(), "guestbooks.yml");
    }

    public void load() {
        books.clear();
        if (!file().exists()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file());
        ConfigurationSection root = y.getConfigurationSection("books");
        if (root == null) return;
        for (String k : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(k);
            if (s == null) continue;
            try {
                Book b = new Book(s.getString("world"), s.getInt("x"), s.getInt("y"), s.getInt("z"), UUID.fromString(s.getString("owner")));
                for (Map<?, ?> m : s.getMapList("entries")) {
                    b.entries.add(new Entry(UUID.fromString(String.valueOf(m.get("uuid"))), String.valueOf(m.get("name")),
                            String.valueOf(m.get("text")), Long.parseLong(String.valueOf(m.get("at")))));
                }
                books.put(b.key(), b);
            } catch (RuntimeException ignored) {
            }
        }
    }

    public void save() {
        YamlConfiguration y = new YamlConfiguration();
        int i = 0;
        for (Book b : books.values()) {
            String base = "books." + i++ + ".";
            y.set(base + "world", b.world);
            y.set(base + "x", b.x);
            y.set(base + "y", b.y);
            y.set(base + "z", b.z);
            y.set(base + "owner", b.owner.toString());
            List<Map<String, Object>> list = new ArrayList<>();
            for (Entry en : b.entries) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("uuid", en.author().toString());
                m.put("name", en.name());
                m.put("text", en.text());
                m.put("at", en.at());
                list.add(m);
            }
            y.set(base + "entries", list);
        }
        try {
            plugin.getDataFolder().mkdirs();
            y.save(file());
        } catch (IOException e) {
            plugin.getLogger().warning("guestbooks.yml 저장 실패: " + e.getMessage());
        }
    }
}
