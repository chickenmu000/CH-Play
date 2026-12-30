package com.ch.play.pal;

import com.ch.play.CHPlay;
import com.ch.play.IA;
import com.ch.play.Text;
import com.ch.play.land.Perm;
import com.ch.play.land.Plot;
import com.ch.play.station.Materials;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 펠 교배장 (breeding.yml)
 *  - 마을에 놓고, 같은 종류 펠 2마리 + 펠먹이 2개 → 시간이 지나면 펠 알
 *  - 알을 들고 우클릭하면 부화 (보관함에 자리가 있어야 해요)
 *  - 부모 특성은 하나씩 50% (+ 우월한 유전자) 로 물려받고, 10% 로 새 특성 (돌연변이). 교배 펠은 특성 최대 3개
 *  - 부모는 교배를 시작하면 24시간 동안 다시 교배할 수 없어요
 */
public final class BreedService implements Listener {

    /** 희귀도별 교배 시간 (분) */
    private static final int[] MINUTES = {0, 20, 40, 60, 120, 240, 480};

    static final class Breeder {
        final String key, world;
        final int x, y, z;
        UUID starter;
        String type;
        UUID a, b;
        long start, end;
        List<String> egg = new ArrayList<>();
        boolean running;

        Breeder(String key, String world, int x, int y, int z) {
            this.key = key;
            this.world = world;
            this.x = x;
            this.y = y;
            this.z = z;
        }

        Location center() {
            World w = Bukkit.getWorld(world);
            return w == null ? null : new Location(w, x + 0.5, y + 1.1, z + 0.5);
        }
    }

    private final CHPlay plugin;
    private final File file;
    private final Map<String, Breeder> breeders = new LinkedHashMap<>();
    /** 펠 ID → 다시 교배할 수 있는 시각 */
    private final Map<UUID, Long> cooldown = new HashMap<>();
    private final NamespacedKey itemKey, eggKey, eggTraits, modelKey;
    private BukkitTask task;

    public BreedService(CHPlay plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "breeding.yml");
        this.itemKey = new NamespacedKey(plugin, "pal_breeder");
        this.eggKey = new NamespacedKey(plugin, "pal_egg");
        this.eggTraits = new NamespacedKey(plugin, "pal_egg_traits");
        this.modelKey = new NamespacedKey(plugin, "pal_breeder_model");
        load();
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 100L, 100L);
    }

    public void shutdown() {
        if (task != null) task.cancel();
        save();
    }

    // ------------------------------------------------------------------ 아이템

    private Material block() {
        Material m = Material.matchMaterial(plugin.getConfig().getString("breed.block", "HAY_BLOCK"));
        return m != null && m.isBlock() ? m : Material.HAY_BLOCK;
    }

    private String model() {
        return plugin.getConfig().getString("breed.model", "");
    }

    public ItemStack item(int n) {
        ItemStack it = Text.item(block(), "&d펠 교배장", List.of(
                "&7같은 종류 펠 두 마리를 넣으면",
                "&7시간이 지나 &f펠 알&7이 나와요.",
                "&7새끼는 부모의 특성을 물려받아요.",
                "", "&e내 마을 안에 설치하세요."));
        ItemMeta m = it.getItemMeta();
        m.getPersistentDataContainer().set(itemKey, PersistentDataType.BYTE, (byte) 1);
        it.setItemMeta(m);
        if (IA.isIa(model())) IA.skin(it, IA.id(model()));
        it.setAmount(Math.max(1, Math.min(64, n)));
        return it;
    }

    private boolean isItem(ItemStack it) {
        return it != null && it.hasItemMeta() && it.getItemMeta().getPersistentDataContainer().has(itemKey, PersistentDataType.BYTE);
    }

    /** 펠 알 */
    public ItemStack egg(String type, List<String> traits) {
        PalType t = plugin.pals().type(type);
        String name = t == null ? type : t.name;
        List<String> lore = new ArrayList<>();
        lore.add("&7따뜻한 &f" + Text.plainName(name) + "&7의 알");
        lore.add("");
        if (traits.isEmpty()) lore.add("&8특성 없음");
        for (String id : traits) {
            Traits.Trait tr = plugin.traits().get(id);
            if (tr != null) lore.add(tr.color() + "◆ " + tr.name + " &8(" + tr.effects() + ")");
        }
        lore.add("");
        lore.add("&e들고 우클릭: 부화 &7(보관함에 자리가 있어야 해요)");
        ItemStack it = Text.item(Material.PAPER, "&f" + Text.plainName(name) + " &e알", lore);
        ItemMeta m = it.getItemMeta();
        try {
            m.setItemModel(NamespacedKey.minecraft("sniffer_egg"));
        } catch (Throwable ignored) {
        }
        m.getPersistentDataContainer().set(eggKey, PersistentDataType.STRING, type);
        m.getPersistentDataContainer().set(eggTraits, PersistentDataType.STRING, String.join(",", traits));
        m.setMaxStackSize(1);
        it.setItemMeta(m);
        return it;
    }

    private static String key(Block b) {
        return b.getWorld().getName() + ":" + b.getX() + ":" + b.getY() + ":" + b.getZ();
    }

    // ------------------------------------------------------------------ 설치 · 치우기

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        if (!isItem(e.getItemInHand())) return;
        Player p = e.getPlayer();
        Block b = e.getBlockPlaced();
        Plot plot = plugin.plots().at(b.getLocation());
        if (!p.hasPermission("chplay.admin.bypass") && (plot == null || !plot.owned() || !plot.member(p.getUniqueId()))) {
            e.setCancelled(true);
            p.sendActionBar(Text.c("&c펠 교배장은 내 마을 안에만 놓을 수 있어요."));
            return;
        }
        Breeder br = new Breeder(key(b), b.getWorld().getName(), b.getX(), b.getY(), b.getZ());
        breeders.put(br.key, br);
        save();
        if (IA.isIa(model()) && IA.available()) {
            Bukkit.getScheduler().runTask(plugin, () -> {
                b.setType(Material.BARRIER);
                Entity f = IA.spawn(IA.id(model()), com.ch.play.Facing.at(b));
                if (f != null) f.getPersistentDataContainer().set(modelKey, PersistentDataType.STRING, br.key);
            });
        }
        b.getWorld().spawnParticle(Particle.HEART, b.getLocation().add(0.5, 1.1, 0.5), 5, 0.3, 0.2, 0.3, 0);
        plugin.msg(p, "&d펠 교배장을 놓았어요! &7우클릭해서 써요. &8(웅크리고 좌클릭: 치우기)");
    }

    private boolean can(Player p, Breeder br) {
        if (p.hasPermission("chplay.admin.bypass")) return true;
        Plot plot = plugin.plots().at(br.world, br.x, br.z);
        return plot != null && plot.can(p.getUniqueId(), Perm.STATION);
    }

    private void dismantle(Player p, Breeder br) {
        if (!p.hasPermission("chplay.admin.bypass")) {
            Plot plot = plugin.plots().at(br.world, br.x, br.z);
            if (plot == null || !plot.can(p.getUniqueId(), Perm.BUILD)) {
                p.sendActionBar(Text.c("&c교배장을 치울 권한이 없어요."));
                return;
            }
        }
        if (br.running) {
            p.sendActionBar(Text.c("&c교배 중이거나 알이 남아 있으면 치울 수 없어요."));
            return;
        }
        breeders.remove(br.key);
        Location l = br.center();
        if (l != null) {
            for (Entity e : l.getWorld().getNearbyEntities(l, 1, 2, 1))
                if (br.key.equals(e.getPersistentDataContainer().get(modelKey, PersistentDataType.STRING))) {
                    if (IA.available()) IA.remove(e);
                    else e.remove();
                }
            Block b = l.getWorld().getBlockAt(br.x, br.y, br.z);
            if (b.getType() == Material.BARRIER || b.getType() == block()) b.setType(Material.AIR);
            l.getWorld().dropItemNaturally(l, item(1));
        }
        save();
        plugin.msg(p, "&7펠 교배장을 치웠어요.");
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Breeder br = breeders.get(key(e.getBlock()));
        if (br == null) return;
        e.setCancelled(true);
        dismantle(e.getPlayer(), br);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        Player p = e.getPlayer();
        // 알 부화
        ItemStack hand = p.getInventory().getItemInMainHand();
        if ((e.getAction().isRightClick()) && isEgg(hand)) {
            e.setCancelled(true);
            hatch(p);
            return;
        }
        if (e.getClickedBlock() == null) return;
        Breeder br = breeders.get(key(e.getClickedBlock()));
        if (br == null) return;
        if (e.getAction() == org.bukkit.event.block.Action.LEFT_CLICK_BLOCK) {
            if (p.isSneaking()) {
                e.setCancelled(true);
                dismantle(p, br);
            }
            return;
        }
        if (e.getAction() == org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK) {
            e.setCancelled(true);
            if (!can(p, br)) {
                p.sendActionBar(Text.c("&c이 마을의 작업장 · 펠 권한이 없어요."));
                return;
            }
            open(p, br);
        }
    }

    // ------------------------------------------------------------------ 모드 화면
    // 서버 → 클라: br|1|idle|펠먹이 가진 수|필요|쉬는 시간|물려받기%|돌연변이%|최대 특성|펠 행...
    //   펠 행: id¤이름¤종류id¤종류 이름¤icon spec¤레벨¤특성들¤가능(1/0)¤이유¤기본 분¤교배 배수
    //   특성들: 이름~색~효과 (^ 로 이어요)
    //            br|1|run|종류 이름|icon spec|남은 ms|전체 ms|시작한 사람|내가 시작(1/0)|알 특성들|부모A|부모B
    //            br_msg|글
    // 클라 → 서버: br_start|idA|idB · br_collect · br_close

    private final Map<UUID, String> modOpen = new HashMap<>();

    private void open(Player p, Breeder br) {
        if (com.ch.play.Net.modded(p)) {
            modOpen.put(p.getUniqueId(), br.key);
            sendMod(p, br, true);
        } else p.openInventory(new Main(p, br).getInventory());
    }

    private static String cc(String s) {
        return s == null ? "" : s.replace("|", "/").replace("¦", " ").replace("¤", " ").replace("^", " ").replace("~", " ");
    }

    private String traitsRow(List<String> ids) {
        StringJoiner j = new StringJoiner("^");
        for (String id : ids) {
            Traits.Trait t = plugin.traits().get(id);
            if (t != null) j.add(cc(t.name) + "~" + Integer.toHexString(t.rgb()) + "~" + cc(t.effects()));
        }
        return j.toString();
    }

    private void sendMod(Player p, Breeder br, boolean open) {
        String o = open ? "1" : "0";
        if (br.running) {
            PalType t = plugin.pals().type(br.type);
            long now = System.currentTimeMillis();
            boolean done = now >= br.end;
            OwnedPal a = plugin.palStorage().find(br.starter, br.a), b = plugin.palStorage().find(br.starter, br.b);
            com.ch.play.Net.send(p, String.join("|", "br", o, "run", cc(t == null ? br.type : Text.plainName(t.name)),
                    cc(t == null ? "" : CaptureService.iconSpec(t)), String.valueOf(Math.max(0, br.end - now)), String.valueOf(Math.max(1, br.end - br.start)),
                    cc(Optional.ofNullable(Bukkit.getOfflinePlayer(br.starter).getName()).orElse("?")), p.getUniqueId().equals(br.starter) ? "1" : "0",
                    done ? traitsRow(br.egg) : "", cc(a == null ? "?" : nameOf(a)), cc(b == null ? "?" : nameOf(b))));
            return;
        }
        StringJoiner rows = new StringJoiner("¦");
        for (OwnedPal x : plugin.palStorage().get(p.getUniqueId())) {
            PalType t = plugin.pals().type(x.type);
            if (t == null) continue;
            int rarity = Math.max(1, Math.min(6, t.rarity));
            rows.add(String.join("¤", x.id.toString(), cc(nameOf(x)), x.type, cc(Text.plainName(t.name)), cc(CaptureService.iconSpec(t)),
                    String.valueOf(x.level), traitsRow(x.traits), eligible(x) ? "1" : "0", cc(why(x)),
                    String.valueOf(Math.round(MINUTES[rarity] * plugin.getConfig().getDouble("breed.time-multiplier", 1.0))),
                    String.format(Locale.ROOT, "%.3f", plugin.traits().breed(x))));
        }
        com.ch.play.Net.send(p, String.join("|", "br", o, "idle", String.valueOf(feedCount(p)), String.valueOf(plugin.getConfig().getInt("breed.feed", 2)),
                String.valueOf(plugin.getConfig().getLong("breed.cooldown-hours", 24)), String.valueOf((int) plugin.getConfig().getDouble("breed.inherit-chance", 50)),
                String.valueOf((int) plugin.getConfig().getDouble("breed.mutation-chance", 10)), String.valueOf(plugin.getConfig().getInt("breed.max-traits", 3)), rows.toString()));
    }

    private String nameOf(OwnedPal x) {
        PalType t = plugin.pals().type(x.type);
        return x.nick.isEmpty() ? (t == null ? x.type : Text.plainName(t.name)) : x.nick;
    }

    private void modMsg(Player p, String m) {
        if (modOpen.containsKey(p.getUniqueId())) com.ch.play.Net.send(p, "br_msg|" + cc(m));
        else plugin.msg(p, m);
    }

    public void onMessage(Player p, String text) {
        String[] a = text.split("\\|", -1);
        String k = modOpen.get(p.getUniqueId());
        Breeder br = k == null ? null : breeders.get(k);
        if (a[0].equals("br_close")) {
            modOpen.remove(p.getUniqueId());
            return;
        }
        if (br == null || !can(p, br)) {
            com.ch.play.Net.send(p, "br_msg|" + cc("&c교배장을 다시 열어 주세요."));
            return;
        }
        switch (a[0]) {
            case "br_start" -> {
                try {
                    OwnedPal x = plugin.palStorage().find(p.getUniqueId(), UUID.fromString(a[1]));
                    OwnedPal y = plugin.palStorage().find(p.getUniqueId(), UUID.fromString(a[2]));
                    start(p, br, x, y);
                } catch (RuntimeException ex) {
                    modMsg(p, "&c펠을 다시 골라 주세요.");
                }
            }
            case "br_collect" -> collect(p, br);
            default -> { }
        }
        if (modOpen.containsKey(p.getUniqueId())) sendMod(p, br, false);
    }

    public boolean furniture(Player p, Entity ent, boolean breaking) {
        String k = ent.getPersistentDataContainer().get(modelKey, PersistentDataType.STRING);
        Breeder br = k == null ? null : breeders.get(k);
        if (br == null) return false;
        if (breaking && p.isSneaking()) dismantle(p, br);
        else if (!breaking && can(p, br)) open(p, br);
        return true;
    }

    @EventHandler(ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent e) {
        e.blockList().removeIf(b -> breeders.containsKey(key(b)));
    }

    @EventHandler(ignoreCancelled = true)
    public void onExplode(BlockExplodeEvent e) {
        e.blockList().removeIf(b -> breeders.containsKey(key(b)));
    }

    @EventHandler(ignoreCancelled = true)
    public void onPiston(BlockPistonExtendEvent e) {
        if (e.getBlocks().stream().anyMatch(b -> breeders.containsKey(key(b)))) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPiston(BlockPistonRetractEvent e) {
        if (e.getBlocks().stream().anyMatch(b -> breeders.containsKey(key(b)))) e.setCancelled(true);
    }

    // ------------------------------------------------------------------ 교배

    private boolean eligible(OwnedPal p) {
        if (p == null) return false;
        if (p.type.equals("training_squirrel")) return false;
        if (p.station != null && !p.station.isEmpty()) return false;
        return cooldown.getOrDefault(p.id, 0L) <= System.currentTimeMillis();
    }

    private String why(OwnedPal p) {
        if (p.type.equals("training_squirrel")) return "연습 다람이는 교배할 수 없어요";
        if (p.station != null && !p.station.isEmpty()) return "작업장에서 일하는 중이에요";
        long left = cooldown.getOrDefault(p.id, 0L) - System.currentTimeMillis();
        if (left > 0) return "쉬는 중 (" + time(left) + " 남음)";
        return "";
    }

    static String time(long ms) {
        long m = Math.max(0, ms) / 60000L;
        return m >= 60 ? m / 60 + "시간 " + m % 60 + "분" : Math.max(1, m) + "분";
    }

    private int feedCount(Player p) {
        int n = 0;
        for (ItemStack it : p.getInventory().getContents()) {
            String id = it == null ? null : Materials.idOf(it);
            if (id != null && id.startsWith("pal_feed")) n += it.getAmount();
        }
        return n;
    }

    private void takeFeed(Player p, int need) {
        ItemStack[] inv = p.getInventory().getContents();
        for (int i = 0; i < inv.length && need > 0; i++) {
            ItemStack it = inv[i];
            String id = it == null ? null : Materials.idOf(it);
            if (id == null || !id.startsWith("pal_feed")) continue;
            int take = Math.min(need, it.getAmount());
            it.setAmount(it.getAmount() - take);
            p.getInventory().setItem(i, it.getAmount() <= 0 ? null : it);
            need -= take;
        }
    }

    private void start(Player p, Breeder br, OwnedPal a, OwnedPal b) {
        if (br.running) {
            modMsg(p, "&c이미 교배 중이에요.");
            return;
        }
        List<OwnedPal> mine = plugin.palStorage().get(p.getUniqueId());
        if (a == null || b == null || a.id.equals(b.id) || !mine.contains(a) || !mine.contains(b)) {
            modMsg(p, "&c내 보관함의 펠 두 마리를 골라 주세요.");
            return;
        }
        if (!a.type.equals(b.type)) {
            modMsg(p, "&c같은 종류 펠끼리만 교배할 수 있어요.");
            return;
        }
        if (!eligible(a) || !eligible(b)) {
            modMsg(p, "&c" + (eligible(a) ? why(b) : why(a)));
            return;
        }
        int need = plugin.getConfig().getInt("breed.feed", 2);
        if (feedCount(p) < need) {
            modMsg(p, "&c펠먹이가 " + need + "개 필요해요.");
            return;
        }
        takeFeed(p, need);
        PalType t = plugin.pals().type(a.type);
        int rarity = t == null ? 1 : Math.max(1, Math.min(6, t.rarity));
        double mul = (plugin.traits().breed(a) + plugin.traits().breed(b)) / 2.0;
        long ms = Math.max(60_000L, Math.round(MINUTES[rarity] * 60_000L * mul * plugin.getConfig().getDouble("breed.time-multiplier", 1.0)));
        long now = System.currentTimeMillis();
        long cd = plugin.getConfig().getLong("breed.cooldown-hours", 24) * 3_600_000L;
        cooldown.put(a.id, now + cd);
        cooldown.put(b.id, now + cd);
        br.running = true;
        br.starter = p.getUniqueId();
        br.type = a.type;
        br.a = a.id;
        br.b = b.id;
        br.start = now;
        br.end = now + ms;
        br.egg = inherit(a, b);
        save();
        Location l = br.center();
        if (l != null) l.getWorld().spawnParticle(Particle.HEART, l, 10, 0.4, 0.3, 0.4, 0);
        p.playSound(p.getLocation(), Sound.ENTITY_CAT_PURR, 0.8f, 1.2f);
        modMsg(p, "&d교배를 시작했어요! &7" + time(ms) + " 뒤에 알이 나와요.");
    }

    /** 새끼 특성 정하기 */
    List<String> inherit(OwnedPal a, OwnedPal b) {
        int max = Math.max(1, plugin.getConfig().getInt("breed.max-traits", 3));
        double base = plugin.getConfig().getDouble("breed.inherit-chance", 50);
        double bonus = Math.max(plugin.traits().inherit(a), plugin.traits().inherit(b));
        LinkedHashSet<String> pool = new LinkedHashSet<>();
        pool.addAll(a.traits);
        pool.addAll(b.traits);
        List<String> list = new ArrayList<>(pool);
        Collections.shuffle(list);
        List<String> out = new ArrayList<>();
        ThreadLocalRandom r = ThreadLocalRandom.current();
        for (String id : list) {
            if (out.size() >= max) break;
            if (plugin.traits().get(id) == null) continue;
            if (r.nextDouble() * 100 < base + bonus) out.add(id);
        }
        if (out.size() < max && r.nextDouble() * 100 < plugin.getConfig().getDouble("breed.mutation-chance", 10)) {
            String extra = plugin.traits().rollOne(out);
            if (extra != null) out.add(extra);
        }
        return out;
    }

    private void collect(Player p, Breeder br) {
        if (!br.running || System.currentTimeMillis() < br.end) return;
        if (!p.getUniqueId().equals(br.starter) && !p.hasPermission("chplay.admin.bypass")) {
            modMsg(p, "&c교배를 시작한 사람만 알을 가져갈 수 있어요.");
            return;
        }
        ItemStack egg = egg(br.type, br.egg);
        br.running = false;
        br.egg = new ArrayList<>();
        save();
        plugin.mail().giveOrMail(p, "펠 알", egg);
        p.playSound(p.getLocation(), Sound.ENTITY_CHICKEN_EGG, 1f, 1f);
        modMsg(p, "&e알을 받았어요! &7들고 우클릭하면 부화해요.");
    }

    private boolean isEgg(ItemStack it) {
        return it != null && it.hasItemMeta() && it.getItemMeta().getPersistentDataContainer().has(eggKey, PersistentDataType.STRING);
    }

    private void hatch(Player p) {
        ItemStack it = p.getInventory().getItemInMainHand();
        if (!isEgg(it)) return;
        var pdc = it.getItemMeta().getPersistentDataContainer();
        String type = pdc.get(eggKey, PersistentDataType.STRING);
        PalType t = plugin.pals().type(type);
        if (t == null) {
            plugin.msg(p, "&c이 알의 펠 종류를 찾을 수 없어요.");
            return;
        }
        if (plugin.palStorage().full(p.getUniqueId())) {
            plugin.msg(p, "&c보관함이 꽉 찼어요. 자리를 비우고 부화시켜 주세요.");
            return;
        }
        String tr = pdc.getOrDefault(eggTraits, PersistentDataType.STRING, "");
        // 알을 먼저 하나 줄이고 펠을 넣어요 (복사 막기)
        it.setAmount(it.getAmount() - 1);
        p.getInventory().setItemInMainHand(it.getAmount() <= 0 ? null : it);
        OwnedPal pal = new OwnedPal(UUID.randomUUID(), t.id, System.currentTimeMillis());
        pal.speed = plugin.pals().rollSpeed(t);
        pal.level = 1;
        for (String id : tr.split(",")) if (!id.isBlank() && plugin.traits().get(id) != null) pal.traits.add(id);
        plugin.palStorage().get(p.getUniqueId()).add(pal);
        plugin.palStorage().save(p.getUniqueId());
        Location l = p.getLocation().add(0, 1, 0);
        p.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING, l, 30, 0.4, 0.5, 0.4, 0.2);
        p.playSound(l, Sound.ENTITY_TURTLE_EGG_HATCH, 1f, 1f);
        p.playSound(l, Sound.ENTITY_PLAYER_LEVELUP, 0.5f, 1.5f);
        String traitText = Text.plainName(plugin.traits().text(pal));
        p.showTitle(net.kyori.adventure.title.Title.title(Text.c("&e알이 깨어났어요!"), Text.c("&f" + t.name + (traitText.isEmpty() ? "" : " &7· " + plugin.traits().text(pal)))));
        plugin.msg(p, "&a" + Text.plainName(t.name) + " 이(가) 태어났어요! &7(/펠 에서 확인)");
    }

    // ------------------------------------------------------------------ 1초마다 (5초)

    private void tick() {
        long now = System.currentTimeMillis();
        for (Breeder br : breeders.values()) {
            if (!br.running) continue;
            Location l = br.center();
            if (l == null || !l.getWorld().isChunkLoaded(br.x >> 4, br.z >> 4)) continue;
            if (now >= br.end) l.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, l, 6, 0.3, 0.3, 0.3, 0);
            else l.getWorld().spawnParticle(Particle.HEART, l, 1, 0.3, 0.2, 0.3, 0);
        }
        cooldown.values().removeIf(v -> v < now);
    }

    // ------------------------------------------------------------------ 창

    private ItemStack palIcon(OwnedPal p, List<String> extra) {
        PalType t = plugin.pals().type(p.type);
        ItemStack it = t != null && t.icon != null ? t.icon.clone() : new ItemStack(Material.NAME_TAG);
        List<String> lore = new ArrayList<>();
        lore.add("&7Lv " + p.level);
        String tt = plugin.traits().text(p);
        lore.add(tt.isEmpty() ? "&8특성 없음" : tt);
        lore.addAll(extra);
        ItemStack shown = Text.item(Material.PAPER, "&f" + (p.nick.isEmpty() ? (t == null ? p.type : t.name) : p.nick), lore);
        ItemMeta m = it.getItemMeta();
        if (m != null) {
            m.displayName(shown.getItemMeta().displayName());
            m.lore(shown.getItemMeta().lore());
            it.setItemMeta(m);
        }
        it.setAmount(1);
        return it;
    }

    final class Main implements InventoryHolder {
        final Inventory inv;
        final Breeder br;
        final Player viewer;
        UUID selA, selB;

        Main(Player viewer, Breeder br) {
            this.viewer = viewer;
            this.br = br;
            inv = Bukkit.createInventory(this, 27, Text.c("&8펠 교배장"));
            render();
        }

        OwnedPal pal(UUID id) {
            return id == null ? null : plugin.palStorage().find(viewer.getUniqueId(), id);
        }

        void render() {
            inv.clear();
            ItemStack glass = Text.item(Material.PINK_STAINED_GLASS_PANE, " ", List.of());
            for (int i = 0; i < 27; i++) inv.setItem(i, glass);
            long now = System.currentTimeMillis();
            if (br.running) {
                PalType t = plugin.pals().type(br.type);
                String n = t == null ? br.type : Text.plainName(t.name);
                inv.setItem(11, Text.item(Material.HEART_OF_THE_SEA, "&d" + n + " 교배 중", List.of("&7시작한 사람: &f" + Optional.ofNullable(Bukkit.getOfflinePlayer(br.starter).getName()).orElse("?"))));
                if (now >= br.end) {
                    inv.setItem(15, Text.item(Material.SNIFFER_EGG, "&e알이 나왔어요!", List.of("&e클릭: 알 받기")));
                } else {
                    int pct = (int) Math.min(100, (now - br.start) * 100 / Math.max(1, br.end - br.start));
                    inv.setItem(15, Text.item(Material.CLOCK, "&f알이 생기는 중... &e" + pct + "%", List.of("&7" + time(br.end - now) + " 남음")));
                }
                return;
            }
            OwnedPal a = pal(selA), b = pal(selB);
            inv.setItem(10, a == null ? Text.item(Material.LIME_STAINED_GLASS_PANE, "&a첫 번째 펠 고르기", List.of("&7클릭"))
                    : palIcon(a, List.of("", "&e클릭: 다시 고르기")));
            inv.setItem(12, b == null ? Text.item(Material.LIME_STAINED_GLASS_PANE, "&a두 번째 펠 고르기", List.of("&7같은 종류만", "&7클릭"))
                    : palIcon(b, List.of("", "&e클릭: 다시 고르기")));
            int need = plugin.getConfig().getInt("breed.feed", 2);
            int have = feedCount(viewer);
            inv.setItem(14, Text.item(Material.WHEAT, (have >= need ? "&a" : "&c") + "펠먹이 " + need + "개", List.of("&7가방에서 자동으로 가져가요", "&7가진 수: &f" + have)));
            boolean ok = a != null && b != null && a.type.equals(b.type) && have >= need;
            String time = "";
            if (a != null) {
                PalType t = plugin.pals().type(a.type);
                int rarity = t == null ? 1 : Math.max(1, Math.min(6, t.rarity));
                double mul = b == null ? plugin.traits().breed(a) : (plugin.traits().breed(a) + plugin.traits().breed(b)) / 2.0;
                time = time(Math.round(MINUTES[rarity] * 60_000L * mul * plugin.getConfig().getDouble("breed.time-multiplier", 1.0)));
            }
            inv.setItem(16, Text.item(ok ? Material.LIME_CONCRETE : Material.GRAY_CONCRETE, ok ? "&a교배 시작" : "&7교배 시작", List.of(
                    time.isEmpty() ? "&7펠 두 마리를 골라요" : "&7걸리는 시간: &f" + time,
                    "&7부모는 " + plugin.getConfig().getLong("breed.cooldown-hours", 24) + "시간 동안 쉬어요",
                    "&7특성: 하나씩 &f50%&7로 물려받기 · &f10%&7 돌연변이",
                    ok ? "&e클릭" : "")));
            inv.setItem(22, Text.item(Material.BOOK, "&f도움말", List.of("&7같은 종류 펠 두 마리 + 펠먹이 2개",
                    "&7→ 시간이 지나면 펠 알", "&7알을 들고 우클릭하면 부화해요", "&7교배 펠은 특성을 최대 3개까지")));
        }

        @Override
        public Inventory getInventory() { return inv; }
    }

    final class Pick implements InventoryHolder {
        final Inventory inv;
        final Main back;
        final boolean first;
        final Map<Integer, UUID> slots = new HashMap<>();

        Pick(Main back, boolean first) {
            this.back = back;
            this.first = first;
            inv = Bukkit.createInventory(this, 54, Text.c("&8교배할 펠 고르기"));
            OwnedPal other = back.pal(first ? back.selB : back.selA);
            int i = 0;
            for (OwnedPal p : plugin.palStorage().get(back.viewer.getUniqueId())) {
                if (i >= 45) break;
                if (other != null && (p.id.equals(other.id) || !p.type.equals(other.type))) continue;
                boolean ok = eligible(p);
                inv.setItem(i, palIcon(p, List.of("", ok ? "&e클릭: 고르기" : "&c" + why(p))));
                if (ok) slots.put(i, p.id);
                i++;
            }
            if (i == 0) inv.setItem(22, Text.item(Material.BARRIER, "&7고를 수 있는 펠이 없어요", List.of(other == null ? "" : "&7같은 종류만 보여요")));
            inv.setItem(49, Text.item(Material.OAK_DOOR, "&7◀ 뒤로", List.of()));
        }

        @Override
        public Inventory getInventory() { return inv; }
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        var h = e.getView().getTopInventory().getHolder();
        if (!(h instanceof Main) && !(h instanceof Pick)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p)) return;
        if (e.getClickedInventory() != e.getView().getTopInventory()) return;
        int raw = e.getRawSlot();
        if (h instanceof Main m) {
            if (!breeders.containsKey(m.br.key) || !can(p, m.br)) {
                p.closeInventory();
                return;
            }
            if (m.br.running) {
                if (raw == 15) {
                    collect(p, m.br);
                    m.render();
                }
                return;
            }
            if (raw == 10) p.openInventory(new Pick(m, true).getInventory());
            else if (raw == 12) p.openInventory(new Pick(m, false).getInventory());
            else if (raw == 16) {
                start(p, m.br, m.pal(m.selA), m.pal(m.selB));
                m.render();
            }
        } else if (h instanceof Pick pk) {
            if (raw == 49) p.openInventory(pk.back.getInventory());
            else if (pk.slots.containsKey(raw)) {
                if (pk.first) pk.back.selA = pk.slots.get(raw);
                else pk.back.selB = pk.slots.get(raw);
                pk.back.render();
                p.openInventory(pk.back.getInventory());
            }
        }
    }

    @EventHandler
    public void onQuit(org.bukkit.event.player.PlayerQuitEvent e) {
        modOpen.remove(e.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        var h = e.getView().getTopInventory().getHolder();
        if (h instanceof Main || h instanceof Pick) e.setCancelled(true);
    }

    // ------------------------------------------------------------------ 저장

    private void load() {
        if (!file.exists()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection s = y.getConfigurationSection("breeders");
        if (s != null) for (String k : s.getKeys(false)) {
            ConfigurationSection c = s.getConfigurationSection(k);
            if (c == null) continue;
            Breeder br = new Breeder(c.getString("key", ""), c.getString("world", ""), c.getInt("x"), c.getInt("y"), c.getInt("z"));
            br.running = c.getBoolean("running", false);
            if (br.running) {
                try {
                    br.starter = UUID.fromString(c.getString("starter", ""));
                    br.a = UUID.fromString(c.getString("a", ""));
                    br.b = UUID.fromString(c.getString("b", ""));
                } catch (IllegalArgumentException ex) {
                    br.running = false;
                }
                br.type = c.getString("type", "");
                br.start = c.getLong("start");
                br.end = c.getLong("end");
                br.egg = new ArrayList<>(c.getStringList("egg"));
            }
            breeders.put(br.key, br);
        }
        ConfigurationSection cd = y.getConfigurationSection("cooldown");
        if (cd != null) for (String k : cd.getKeys(false)) {
            try {
                cooldown.put(UUID.fromString(k), cd.getLong(k));
            } catch (IllegalArgumentException ignored) {
            }
        }
    }

    private void save() {
        YamlConfiguration y = new YamlConfiguration();
        int i = 0;
        for (Breeder br : breeders.values()) {
            String b = "breeders." + (i++) + ".";
            y.set(b + "key", br.key);
            y.set(b + "world", br.world);
            y.set(b + "x", br.x);
            y.set(b + "y", br.y);
            y.set(b + "z", br.z);
            if (br.running) {
                y.set(b + "running", true);
                y.set(b + "starter", br.starter.toString());
                y.set(b + "a", br.a.toString());
                y.set(b + "b", br.b.toString());
                y.set(b + "type", br.type);
                y.set(b + "start", br.start);
                y.set(b + "end", br.end);
                y.set(b + "egg", br.egg);
            }
        }
        long now = System.currentTimeMillis();
        for (var en : cooldown.entrySet()) if (en.getValue() > now) y.set("cooldown." + en.getKey(), en.getValue());
        try {
            y.save(file);
        } catch (Exception ex) {
            plugin.getLogger().warning("breeding.yml 저장 실패: " + ex.getMessage());
        }
    }
}
