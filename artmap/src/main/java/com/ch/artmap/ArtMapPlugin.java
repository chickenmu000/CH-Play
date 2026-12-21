package com.ch.artmap;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.*;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.server.MapInitializeEvent;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.MapMeta;
import org.bukkit.map.MapView;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.text.SimpleDateFormat;
import java.util.*;

/**
 * CH-ArtMap: 이젤에 앉아 지도에 그림을 그려요. (ArtMap by Fupery 를 Paper 1.21.11 용으로 새로 만든 버전)
 */
public final class ArtMapPlugin extends JavaPlugin implements Listener, TabExecutor {

    private static final LegacyComponentSerializer AMP = LegacyComponentSerializer.builder()
            .character('&').hexColors().useUnusualXRepeatedCharacterHexFormat().build();

    private ArtStore store;
    private Easels easels;
    private Sessions sessions;
    private NamespacedKey easelKey, seatKey, itemKey, canvasKey, artKey;

    public ArtStore store() { return store; }
    public Sessions sessions() { return sessions; }
    public NamespacedKey easelKey() { return easelKey; }
    public NamespacedKey seatKey() { return seatKey; }

    public int resolution() {
        int r = getConfig().getInt("resolution", 32);
        return r == 16 || r == 32 || r == 64 || r == 128 ? r : 32;
    }

    @Override
    public void onEnable() {
        saveDefaultConfig();
        easelKey = new NamespacedKey(this, "easel");
        seatKey = new NamespacedKey(this, "seat");
        itemKey = new NamespacedKey(this, "item");
        canvasKey = new NamespacedKey(this, "canvas");
        artKey = new NamespacedKey(this, "art");
        store = new ArtStore(this);
        store.load();
        store.attachAll();
        easels = new Easels(this);
        easels.load();
        sessions = new Sessions(this);
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getPluginManager().registerEvents(easels, this);
        getServer().getPluginManager().registerEvents(sessions, this);
        for (String n : new String[]{"그림", "그림관리"}) {
            PluginCommand pc = getCommand(n);
            if (pc != null) {
                pc.setExecutor(this);
                pc.setTabCompleter(this);
            }
        }
        getServer().getScheduler().runTaskTimer(this, sessions::tick, 1, 1);
        getServer().getScheduler().runTaskTimer(this, store::flush, 200, 200);
        if (getConfig().getBoolean("recipes", true)) recipes();
        // 남아 있는 의자 치우기
        for (World w : getServer().getWorlds())
            for (org.bukkit.entity.ArmorStand a : w.getEntitiesByClass(org.bukkit.entity.ArmorStand.class))
                if (a.getPersistentDataContainer().has(seatKey, PersistentDataType.BYTE)) a.remove();
        getLogger().info("그림 " + store.finished().size() + "점을 불러왔어요.");
    }

    @Override
    public void onDisable() {
        if (sessions != null) sessions.stopAll();
        if (store != null) {
            store.flush();
            store.saveIndex();
        }
        if (easels != null) easels.save();
    }

    // ------------------------------------------------------------------ 글

    public Component text(String s) {
        return AMP.deserialize(s).decoration(TextDecoration.ITALIC, false);
    }

    public void msg(CommandSender to, String s) {
        to.sendMessage(text(getConfig().getString("prefix", "&6[그림] &f") + s));
    }

    // ------------------------------------------------------------------ 아이템

    private ItemStack item(Material m, String name, List<String> lore, String kind, String model) {
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        meta.displayName(text(name));
        List<Component> l = new ArrayList<>();
        for (String s : lore) l.add(text(s));
        meta.lore(l);
        meta.getPersistentDataContainer().set(itemKey, PersistentDataType.STRING, kind);
        if (model != null && !model.isEmpty()) {
            NamespacedKey k = NamespacedKey.fromString(model);
            if (k != null) meta.setItemModel(k);
        }
        it.setItemMeta(meta);
        return it;
    }

    public ItemStack easelItem(int n) {
        ItemStack it = item(Material.ARMOR_STAND, "&6이젤", List.of("&7땅에 우클릭해서 놓아요.", "&7캔버스를 올리고 앉으면 그림을 그릴 수 있어요.",
                "&8웅크리고 좌클릭: 줍기"), "easel", getConfig().getString("easel-item-model", ""));
        it.setAmount(Math.max(1, Math.min(64, n)));
        return it;
    }

    public ItemStack blankCanvas(int n) {
        ItemStack it = item(Material.PAPER, "&f빈 캔버스", List.of("&7이젤에 들고 우클릭하면 올라가요."), "canvas",
                getConfig().getString("canvas-item-model", ""));
        it.setAmount(Math.max(1, Math.min(64, n)));
        return it;
    }

    private String kind(ItemStack it) {
        if (it == null || !it.hasItemMeta()) return null;
        return it.getItemMeta().getPersistentDataContainer().get(itemKey, PersistentDataType.STRING);
    }

    public boolean isEasel(ItemStack it) { return "easel".equals(kind(it)); }
    public boolean isBlankCanvas(ItemStack it) { return "canvas".equals(kind(it)); }

    /** 그리는 중인 캔버스 지도 번호 (아니면 -1) */
    public int canvasIdOf(ItemStack it) {
        if (it == null || it.getType() != Material.FILLED_MAP || !it.hasItemMeta()) return -1;
        Integer id = it.getItemMeta().getPersistentDataContainer().get(canvasKey, PersistentDataType.INTEGER);
        return id == null ? -1 : id;
    }

    @SuppressWarnings("deprecation")
    private ItemStack mapItem(ArtStore.Art a, String name, List<String> lore, NamespacedKey key) {
        MapView v = Bukkit.getMap(a.mapId);
        if (v != null) store.attach(v, a);
        ItemStack it = new ItemStack(Material.FILLED_MAP);
        MapMeta m = (MapMeta) it.getItemMeta();
        if (v != null) m.setMapView(v);
        m.displayName(text(name));
        List<Component> l = new ArrayList<>();
        for (String s : lore) l.add(text(s));
        m.lore(l);
        m.getPersistentDataContainer().set(key, PersistentDataType.INTEGER, a.mapId);
        m.addItemFlags(ItemFlag.values());
        it.setItemMeta(m);
        return it;
    }

    public ItemStack canvasMap(ArtStore.Art a) {
        return mapItem(a, "&f그리는 중인 캔버스", List.of("&7화가: &f" + a.artistName, "&7이젤에 올리면 이어서 그려요."), canvasKey);
    }

    /** 사진 (CH-Play 포토존): 128x128 지도 색으로 완성된 그림을 만들어 아이템으로 */
    public ItemStack photo(org.bukkit.World w, java.util.UUID who, String name, String title, byte[] px) {
        ArtStore.Art a = store.newCanvas(w, who, name);
        System.arraycopy(px, 0, a.pixels, 0, Math.min(px.length, a.pixels.length));
        a.finished = true;
        a.title = title;
        store.markDirty(a);
        store.flush();
        store.saveIndex();
        ItemStack it = mapItem(a, "&b📷 " + title, List.of("&7찍은 사람: &f" + name,
                "&7" + new SimpleDateFormat("yyyy.MM.dd HH:mm").format(new Date(a.created)), "&7액자에 걸어 보세요!", "&8CH-ArtMap · 사진"), artKey);
        return it;
    }

    public ItemStack artItem(ArtStore.Art a) {
        return mapItem(a, "&e「" + a.title + "」", List.of("&7화가: &f" + a.artistName,
                "&7" + new SimpleDateFormat("yyyy.MM.dd").format(new Date(a.created)), "&8CH-ArtMap"), artKey);
    }

    private void recipes() {
        try {
            NamespacedKey ek = new NamespacedKey(this, "easel");
            ShapedRecipe er = new ShapedRecipe(ek, easelItem(1));
            er.shape(" P ", "SPS", "S S");
            er.setIngredient('P', new RecipeChoice.MaterialChoice(Tag.PLANKS));
            er.setIngredient('S', Material.STICK);
            Bukkit.removeRecipe(ek);
            Bukkit.addRecipe(er);
            NamespacedKey ck = new NamespacedKey(this, "canvas");
            ShapedRecipe cr = new ShapedRecipe(ck, blankCanvas(1));
            cr.shape("PPP", "PWP", "PPP");
            cr.setIngredient('P', Material.PAPER);
            cr.setIngredient('W', new RecipeChoice.MaterialChoice(Tag.WOOL));
            Bukkit.removeRecipe(ck);
            Bukkit.addRecipe(cr);
        } catch (Exception e) {
            getLogger().warning("조합법 등록 실패: " + e.getMessage());
        }
    }

    /** 서버를 다시 켠 뒤 지도를 처음 볼 때 그림 다시 붙이기 */
    @EventHandler
    public void onMapInit(MapInitializeEvent e) {
        ArtStore.Art a = store.get(e.getMap().getId());
        if (a != null) store.attach(e.getMap(), a);
    }

    // ------------------------------------------------------------------ 명령어

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (command.getName().equals("그림관리")) {
            admin(sender, args);
            return true;
        }
        String sub = args.length == 0 ? "" : args[0];
        Player p = sender instanceof Player pl ? pl : null;
        switch (sub) {
            case "저장" -> {
                if (p == null) return true;
                PaintSession s = sessions.of(p.getUniqueId());
                if (s == null) {
                    msg(p, "&c이젤에 앉아서 그리는 중일 때 쓸 수 있어요.");
                    return true;
                }
                String title = args.length >= 2 ? String.join(" ", Arrays.copyOfRange(args, 1, args.length)).trim() : "";
                if (title.isEmpty() || title.length() > 20) {
                    msg(p, "&7/그림 저장 <제목> &8(1~20글자)");
                    return true;
                }
                if (store.byTitle(title) != null) {
                    msg(p, "&c이미 같은 제목의 그림이 있어요.");
                    return true;
                }
                int max = getConfig().getInt("max-artworks", 0);
                if (max > 0 && store.byArtist(p.getUniqueId()).size() >= max && !p.hasPermission("artmap.admin")) {
                    msg(p, "&c그림은 " + max + "점까지 저장할 수 있어요. &7(/그림 삭제 <제목>)");
                    return true;
                }
                ArtStore.Art a = s.art;
                sessions.stop(p, false);
                a.finished = true;
                a.title = title;
                a.artist = p.getUniqueId();
                a.artistName = p.getName();
                a.created = System.currentTimeMillis();
                store.markDirty(a);
                store.flush();
                store.saveIndex();
                easels.clearMap(a.mapId);
                p.getInventory().addItem(artItem(a)).values().forEach(x -> p.getWorld().dropItemNaturally(p.getLocation(), x));
                p.playSound(p.getLocation(), Sound.UI_CARTOGRAPHY_TABLE_TAKE_RESULT, 1f, 1f);
                p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.5f, 1.6f);
                msg(p, "&a그림 「" + title + "」 을(를) 완성했어요! &7액자에 걸어 자랑해 보세요.");
            }
            case "되돌리기" -> {
                if (p == null) return true;
                msg(p, sessions.undo(p) ? "&7한 번 되돌렸어요." : "&7되돌릴 게 없어요.");
            }
            case "지우기" -> {
                if (p == null) return true;
                PaintSession s = sessions.of(p.getUniqueId());
                if (s == null) {
                    msg(p, "&c이젤에 앉아 있을 때 쓸 수 있어요.");
                    return true;
                }
                sessions.clear(s);
                msg(p, "&7캔버스를 하얗게 지웠어요. &8(/그림 되돌리기 로 되돌릴 수 있어요)");
            }
            case "목록" -> {
                if (p == null) return true;
                if (args.length >= 2) {
                    OfflinePlayer op = Bukkit.getOfflinePlayer(args[1]);
                    new Gallery(this, p, store.byArtist(op.getUniqueId()), (op.getName() == null ? args[1] : op.getName()) + " 님의 그림", 0).open();
                } else new Gallery(this, p, store.byArtist(p.getUniqueId()), "내 그림", 0).open();
            }
            case "삭제" -> {
                if (p == null || args.length < 2) {
                    msg(sender, "&7/그림 삭제 <제목>");
                    return true;
                }
                ArtStore.Art a = store.byTitle(String.join(" ", Arrays.copyOfRange(args, 1, args.length)));
                if (a == null || (!p.getUniqueId().equals(a.artist) && !p.hasPermission("artmap.admin"))) {
                    msg(p, "&c내 그림 중에 그런 제목이 없어요.");
                    return true;
                }
                store.remove(a);
                msg(p, "&7그림 「" + a.title + "」 을(를) 지웠어요. &8(이미 걸린 지도는 빈 지도처럼 보여요)");
            }
            case "사본" -> {
                if (p == null || args.length < 2) {
                    msg(sender, "&7/그림 사본 <제목>");
                    return true;
                }
                ArtStore.Art a = store.byTitle(String.join(" ", Arrays.copyOfRange(args, 1, args.length)));
                copy(p, a);
            }
            case "", "갤러리" -> {
                if (p != null) new Gallery(this, p, store.finished(), "모든 그림", 0).open();
            }
            default -> help(sender);
        }
        return true;
    }

    public void copy(Player p, ArtStore.Art a) {
        if (a == null || !a.finished) {
            msg(p, "&c그런 그림이 없어요.");
            return;
        }
        if (!p.getUniqueId().equals(a.artist) && !p.hasPermission("artmap.admin")) {
            msg(p, "&c사본은 화가만 만들 수 있어요.");
            return;
        }
        if (getConfig().getBoolean("copy-needs-map", true) && p.getGameMode() != GameMode.CREATIVE && !p.hasPermission("artmap.admin")) {
            if (!p.getInventory().containsAtLeast(new ItemStack(Material.MAP), 1)) {
                msg(p, "&c빈 지도가 1장 필요해요.");
                return;
            }
            p.getInventory().removeItem(new ItemStack(Material.MAP, 1));
        }
        p.getInventory().addItem(artItem(a)).values().forEach(x -> p.getWorld().dropItemNaturally(p.getLocation(), x));
        p.playSound(p.getLocation(), Sound.UI_CARTOGRAPHY_TABLE_TAKE_RESULT, 1f, 1.2f);
        msg(p, "&a「" + a.title + "」 사본을 만들었어요.");
    }

    private void help(CommandSender s) {
        msg(s, "&e그림 그리기 도움말");
        s.sendMessage(text("&7 1. &f이젤&7(나무판자 + 막대기)을 땅에 놓아요."));
        s.sendMessage(text("&7 2. &f빈 캔버스&7(종이 8 + 양털)를 들고 이젤을 우클릭해요."));
        s.sendMessage(text("&7 3. 다시 우클릭하면 앉아요. 염료나 블록을 들고 캔버스를 보며 클릭!"));
        s.sendMessage(text("&7    왼쪽 = 한 칸 · 오른쪽 꾹 = 선 · 깃털 밝게 · 석탄 어둡게 · 양동이 채우기 · 스펀지 지우개"));
        s.sendMessage(text("&7 4. &f/그림 저장 <제목> &7으로 완성! 액자에 걸어요."));
        s.sendMessage(text("&7 /그림 &8모든 그림 · &7/그림 목록 [닉] &8· &7/그림 사본 <제목> &8· &7/그림 삭제 <제목> &8· &7/그림 되돌리기 · 지우기"));
    }

    private void admin(CommandSender s, String[] a) {
        if (!s.hasPermission("artmap.admin")) return;
        String sub = a.length == 0 ? "" : a[0];
        switch (sub) {
            case "지급" -> {
                Player to = a.length >= 3 ? Bukkit.getPlayerExact(a[1]) : null;
                if (to == null) {
                    msg(s, "&7/그림관리 지급 <닉> <이젤|캔버스> [개수]");
                    return;
                }
                int n = 1;
                try { if (a.length >= 4) n = Integer.parseInt(a[3]); } catch (NumberFormatException ignored) { }
                ItemStack it = a[2].equals("이젤") ? easelItem(n) : blankCanvas(n);
                to.getInventory().addItem(it).values().forEach(x -> to.getWorld().dropItemNaturally(to.getLocation(), x));
                msg(s, "&a" + to.getName() + " 에게 " + a[2] + " ×" + n);
            }
            case "삭제" -> {
                ArtStore.Art art = a.length >= 2 ? store.byTitle(String.join(" ", Arrays.copyOfRange(a, 1, a.length))) : null;
                if (art == null) {
                    msg(s, "&c그런 그림이 없어요.");
                    return;
                }
                store.remove(art);
                msg(s, "&a그림 「" + art.title + "」 을(를) 지웠어요.");
            }
            case "리로드" -> {
                reloadConfig();
                msg(s, "&a설정을 다시 불러왔어요.");
            }
            default -> msg(s, "&7/그림관리 [지급 <닉> <이젤|캔버스> [개수]|삭제 <제목>|리로드]");
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (command.getName().equals("그림관리")) {
            if (args.length == 1) out.addAll(List.of("지급", "삭제", "리로드"));
            else if (args.length == 2 && args[0].equals("지급")) Bukkit.getOnlinePlayers().forEach(p -> out.add(p.getName()));
            else if (args.length == 3 && args[0].equals("지급")) out.addAll(List.of("이젤", "캔버스"));
        } else {
            if (args.length == 1) out.addAll(List.of("저장", "되돌리기", "지우기", "목록", "사본", "삭제", "갤러리", "도움말"));
            else if (args.length == 2 && args[0].equals("목록")) Bukkit.getOnlinePlayers().forEach(p -> out.add(p.getName()));
            else if (args.length == 2 && (args[0].equals("사본") || args[0].equals("삭제")) && sender instanceof Player p)
                for (ArtStore.Art art : store.byArtist(p.getUniqueId())) out.add(art.title);
        }
        String last = args.length == 0 ? "" : args[args.length - 1];
        out.removeIf(x -> !x.startsWith(last));
        return out;
    }

    // ------------------------------------------------------------------ 갤러리 창 클릭

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder() instanceof Gallery g)) return;
        e.setCancelled(true);
        if (e.getWhoClicked() instanceof Player p && e.getRawSlot() >= 0 && e.getRawSlot() < 54) g.click(p, e.getRawSlot(), e.getClick());
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof Gallery) e.setCancelled(true);
    }
}
