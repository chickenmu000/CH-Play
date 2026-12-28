package com.ch.play.cosbox;

import com.ch.play.CHPlay;
import com.ch.play.IA;
import com.ch.play.Net;
import com.ch.play.pal.CaptureService;
import com.ch.play.Text;
import com.ch.play.life.TitlePack;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.lang.reflect.Method;
import java.util.*;

/**
 * 치장 랜덤박스 (칭호 · 데미지 스킨 · 코스메틱)
 *  - 코스메틱: plugins/HMCCosmetics/cosmetics/*.yml 을 직접 읽어요 (팩을 추가하면 자동으로 들어가요)
 *            뽑으면 LuckPerms 로 그 치장 권한을 줘요
 *  - 데미지 스킨: CH-DamageSkin 에 바로 등록
 *  - 칭호: CH-RPGcore 칭호에 바로 등록
 *  - 등급 일반 / 희귀 / 전설, 천장, 중복이면 조각, 전설은 전체 공지
 *  /치장상점 · /랜덤박스관리 <지급|리로드|목록>
 */
public final class CosBoxService implements Listener, TabExecutor {

    static final String[] GRADE = {"일반", "희귀", "전설"};
    static final String[] GCOL = {"&f", "&b", "&6"};

    enum Kind { TITLE, SKIN, COS }

    record Reward(Kind kind, String id, String name, int grade, String perm, String ia, String slot, String mat, int cmd) {
        String key() { return kind.name().toLowerCase(Locale.ROOT) + ":" + id; }
    }

    static final class Box {
        String id, name;
        Material icon;
        double price;
        int frag;
        List<String> pools = new ArrayList<>();
        double[] chance = {70, 25, 5};
    }

    private final CHPlay plugin;
    private final NamespacedKey boxKey;
    private final Map<String, Box> boxes = new LinkedHashMap<>();
    private final Map<String, List<Reward>> pools = new HashMap<>();
    private final Map<String, Integer> override = new HashMap<>();
    private final Set<String> exclude = new HashSet<>();
    private final Map<UUID, Set<String>> justGot = new HashMap<>();
    private final Map<UUID, Spin> spinning = new HashMap<>();
    private final Random rnd = new Random();
    private int pity = 30;
    private double multiDiscount = 0;
    private int[] fragGain = {1, 3, 10};
    private File dataFile;
    private YamlConfiguration data;

    public CosBoxService(CHPlay plugin) {
        this.plugin = plugin;
        this.boxKey = new NamespacedKey(plugin, "cosbox");
        dataFile = new File(plugin.getDataFolder(), "cosbox-data.yml");
        data = YamlConfiguration.loadConfiguration(dataFile);
        // 다른 플러그인(데미지 스킨 · 칭호)이 다 켜진 뒤에 목록을 만들어요
        Bukkit.getScheduler().runTaskLater(plugin, this::load, 120L);
    }

    // ------------------------------------------------------------------ 설정 · 목록

    public void load() {
        ConfigurationSection c = plugin.getConfig().getConfigurationSection("cosbox");
        pity = c == null ? 30 : c.getInt("pity", 30);
        multiDiscount = c == null ? 0 : Math.max(0, Math.min(90, c.getDouble("multi-discount", 0)));
        List<Integer> fg = c == null ? List.of() : c.getIntegerList("fragments");
        if (fg.size() == 3) fragGain = new int[]{fg.get(0), fg.get(1), fg.get(2)};
        override.clear();
        exclude.clear();
        if (c != null) {
            ConfigurationSection o = c.getConfigurationSection("grade-override");
            if (o != null) for (String k : o.getKeys(false)) {
                int g = Arrays.asList(GRADE).indexOf(o.getString(k, ""));
                if (g >= 0) override.put(k, g);
            }
            exclude.addAll(c.getStringList("exclude"));
        }
        boxes.clear();
        ConfigurationSection bs = c == null ? null : c.getConfigurationSection("boxes");
        // config 에 cosbox 가 없으면 Bukkit 이 빈 칸을 만들어 줘서, 비어 있어도 기본 박스로
        if (bs == null || bs.getKeys(false).isEmpty()) defaultBoxes();
        else for (String id : bs.getKeys(false)) {
            ConfigurationSection b = bs.getConfigurationSection(id);
            if (b == null) continue;
            Box x = new Box();
            x.id = id;
            x.name = b.getString("name", id);
            Material m = Material.matchMaterial(b.getString("icon", "CHEST"));
            x.icon = m == null ? Material.CHEST : m;
            x.price = b.getDouble("price", 50000);
            x.frag = b.getInt("fragment-price", 20);
            x.pools = b.getStringList("pools");
            List<Double> ch = b.getDoubleList("chance");
            if (ch.size() == 3) x.chance = new double[]{ch.get(0), ch.get(1), ch.get(2)};
            boxes.put(id, x);
        }
        if (boxes.isEmpty()) defaultBoxes();
        pools.clear();
        pools.put("title", titles());
        pools.put("skin", skins());
        pools.put("cosmetic", cosmetics());
        plugin.getLogger().info("[랜덤박스] 칭호 " + pools.get("title").size() + " · 데미지 스킨 " + pools.get("skin").size()
                + " · 코스메틱 " + pools.get("cosmetic").size() + "개를 넣었어요.");
    }

    private void defaultBoxes() {
        add("title", "&d칭호 박스", Material.NAME_TAG, 20000, 8, List.of("title"), new double[]{70, 25, 5});
        add("skin", "&c데미지 스킨 박스", Material.FIREWORK_STAR, 50000, 20, List.of("skin"), new double[]{70, 25, 5});
        add("cosmetic", "&b코스메틱 박스", Material.ARMOR_STAND, 50000, 20, List.of("cosmetic"), new double[]{70, 25, 5});
        add("premium", "&6프리미엄 박스", Material.ENDER_CHEST, 150000, 60, List.of("title", "skin", "cosmetic"), new double[]{60, 30, 10});
    }

    private void add(String id, String name, Material icon, double price, int frag, List<String> p, double[] ch) {
        Box x = new Box();
        x.id = id; x.name = name; x.icon = icon; x.price = price; x.frag = frag; x.pools = new ArrayList<>(p); x.chance = ch;
        boxes.put(id, x);
    }

    private int grade(String key, int def) {
        return override.getOrDefault(key, def);
    }

    private static final Set<String> TITLE_LEGEND = Set.of("rainbow_fairy", "mochi");
    private static final Set<String> TITLE_RARE = Set.of("nyang_punch", "monggle", "jelly_bear", "baby_dino", "honeybee");

    private List<Reward> titles() {
        List<Reward> r = new ArrayList<>();
        for (String id : TitlePack.couponIds()) {
            String k = "title:" + id;
            if (exclude.contains(k)) continue;
            int g = TITLE_LEGEND.contains(id) ? 2 : TITLE_RARE.contains(id) ? 1 : 0;
            String glyph = TitlePack.glyph(id);
            r.add(new Reward(Kind.TITLE, id, (glyph == null ? "" : glyph + " ") + TitlePack.titleName(id), grade(k, g), null, null, null, null, 0));
        }
        return r;
    }

    private static final Set<String> SKIN_LEGEND = Set.of("무지개", "별빛", "진홍빛");
    private static final Set<String> SKIN_RARE = Set.of("사이버", "어쌔신", "달빛", "카이", "그믐");

    private Object skinManager() {
        Plugin ds = Bukkit.getPluginManager().getPlugin("CH-DamageSkin");
        if (ds == null || !ds.isEnabled()) return null;
        try {
            return ds.getClass().getMethod("skins").invoke(ds);
        } catch (Throwable t) {
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private List<Reward> skins() {
        List<Reward> r = new ArrayList<>();
        Object sm = skinManager();
        if (sm == null) return r;
        try {
            List<String> fonts = (List<String>) sm.getClass().getMethod("fonts").invoke(sm);
            Method name = sm.getClass().getMethod("name", String.class);
            for (String f : fonts) {
                String k = "skin:" + f;
                if (exclude.contains(k)) continue;
                String n = Text.plainName((String) name.invoke(sm, f));
                int g = SKIN_LEGEND.contains(n) ? 2 : SKIN_RARE.contains(n) ? 1 : 0;
                r.add(new Reward(Kind.SKIN, f, n, grade(k, g), null, null, null, null, 0));
            }
        } catch (Throwable t) {
            plugin.getLogger().warning("[랜덤박스] 데미지 스킨 목록을 못 읽었어요: " + t);
        }
        return r;
    }

    private List<Reward> cosmetics() {
        List<Reward> r = new ArrayList<>();
        File dir = new File(plugin.getDataFolder().getParentFile(), "HMCCosmetics/cosmetics");
        File[] files = dir.listFiles((d, n) -> n.endsWith(".yml"));
        if (files == null) return r;
        Arrays.sort(files);
        for (File f : files) {
            YamlConfiguration y = YamlConfiguration.loadConfiguration(f);
            for (String id : y.getKeys(false)) {
                ConfigurationSection s = y.getConfigurationSection(id);
                if (s == null || !s.contains("slot")) continue;
                String k = "cosmetic:" + id;
                if (exclude.contains(k)) continue;
                String slot = s.getString("slot", "HELMET").toUpperCase(Locale.ROOT);
                String perm = s.getString("permission", "hmccosmetics." + id);
                String name = Text.plainName(s.getString("item.name", id).replaceAll("<[^>]+>", ""));
                String mat = s.getString("item.material", "");
                String ia = mat.startsWith("itemsadder:") ? mat.substring("itemsadder:".length()) : null;
                String low = (id + name).toLowerCase(Locale.ROOT);
                int g = 0;
                if (slot.equals("BALLOON") || low.contains("wing") || low.contains("날개") || low.contains("jet") || low.contains("제트팩")
                        || low.contains("hover") || low.contains("호버") || low.contains("망토") || low.contains("cape")) g = 2;
                else if (slot.equals("OFFHAND")) g = 1;
                int cmd = s.getInt("item.model-data", 0);
                r.add(new Reward(Kind.COS, id, name, grade(k, g), perm, ia, slot, ia == null ? mat : null, cmd));
            }
        }
        return r;
    }

    // ------------------------------------------------------------------ 보유 · 지급

    private boolean owns(Player p, Reward r) {
        Set<String> j = justGot.get(p.getUniqueId());
        if (j != null && j.contains(r.key())) return true;
        switch (r.kind) {
            case SKIN -> {
                Object sm = skinManager();
                if (sm == null) return false;
                try {
                    return Boolean.TRUE.equals(sm.getClass().getMethod("owns", UUID.class, String.class).invoke(sm, p.getUniqueId(), r.id));
                } catch (Throwable t) {
                    return false;
                }
            }
            case COS -> {
                Boolean lp = luckPermsHas(p.getUniqueId(), r.perm);
                return lp != null ? lp : (!p.isOp() && p.hasPermission(r.perm));
            }
            default -> {
                return plugin.titlePack() != null && plugin.titlePack().has(p, r.id);
            }
        }
    }

    /** LuckPerms 로 직접 확인 (OP 라서 다 가진 것처럼 보이는 걸 피하려고). LuckPerms 가 없으면 null */
    private Boolean luckPermsHas(UUID id, String perm) {
        try {
            Class<?> prov = Class.forName("net.luckperms.api.LuckPermsProvider");
            Object lp = prov.getMethod("get").invoke(null);
            Object um = lp.getClass().getMethod("getUserManager").invoke(lp);
            Object user = um.getClass().getMethod("getUser", UUID.class).invoke(um, id);
            if (user == null) return null;
            Object cd = user.getClass().getMethod("getCachedData").invoke(user);
            Object pd = cd.getClass().getMethod("getPermissionData").invoke(cd);
            Object tri = pd.getClass().getMethod("checkPermission", String.class).invoke(pd, perm);
            return (Boolean) tri.getClass().getMethod("asBoolean").invoke(tri);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 실제로 주기. 이미 가졌으면 false */
    private boolean give(Player p, Reward r) {
        if (owns(p, r)) return false;
        boolean ok;
        switch (r.kind) {
            case TITLE -> ok = plugin.titlePack() != null && plugin.titlePack().give(p, r.id);
            case SKIN -> {
                Object sm = skinManager();
                ok = false;
                if (sm != null) try {
                    sm.getClass().getMethod("own", UUID.class, String.class).invoke(sm, p.getUniqueId(), r.id);
                    sm.getClass().getMethod("save").invoke(sm);
                    ok = true;
                } catch (Throwable t) {
                    plugin.getLogger().warning("[랜덤박스] 데미지 스킨 지급 실패: " + t);
                }
            }
            default -> {
                ok = Bukkit.dispatchCommand(Bukkit.getConsoleSender(),
                        "lp user " + p.getUniqueId() + " permission set " + r.perm + " true");
            }
        }
        if (ok) justGot.computeIfAbsent(p.getUniqueId(), k -> new HashSet<>()).add(r.key());
        return ok;
    }

    // ------------------------------------------------------------------ 데이터 (조각 · 천장)

    private int frag(UUID id) { return data.getInt(id + ".fragments", 0); }
    private void setFrag(UUID id, int v) { data.set(id + ".fragments", v); save(); }
    private int pityOf(UUID id, String box) { return data.getInt(id + ".pity." + box, 0); }
    private void setPity(UUID id, String box, int v) { data.set(id + ".pity." + box, v); save(); }

    private void save() {
        try {
            data.save(dataFile);
        } catch (Exception e) {
            plugin.getLogger().warning("[랜덤박스] 저장 실패: " + e);
        }
    }

    // ------------------------------------------------------------------ 뽑기

    private List<Reward> poolOf(Box b) {
        List<Reward> r = new ArrayList<>();
        for (String p : b.pools) r.addAll(pools.getOrDefault(p, List.of()));
        return r;
    }

    private Reward roll(Player p, Box b) {
        List<Reward> all = poolOf(b);
        if (all.isEmpty()) return null;
        int cnt = pityOf(p.getUniqueId(), b.id) + 1;
        int g;
        if (pity > 0 && cnt >= pity) g = 2;
        else {
            double sum = b.chance[0] + b.chance[1] + b.chance[2];
            double x = rnd.nextDouble() * sum;
            g = x < b.chance[2] ? 2 : x < b.chance[2] + b.chance[1] ? 1 : 0;
        }
        for (int t = g; t >= 0; t--) {
            final int gg = t;
            List<Reward> in = all.stream().filter(r -> r.grade == gg).toList();
            if (!in.isEmpty()) {
                Reward r = in.get(rnd.nextInt(in.size()));
                setPity(p.getUniqueId(), b.id, r.grade == 2 ? 0 : cnt);
                return r;
            }
        }
        return null;
    }

    private ItemStack icon(Reward r) {
        ItemStack it = null;
        if (r.kind == Kind.COS) it = cosItem(r);
        if (r.kind == Kind.SKIN) {
            Object sm = skinManager();
            if (sm != null) try {
                it = (ItemStack) sm.getClass().getMethod("createItem", String.class, int.class).invoke(sm, r.id, 1);
            } catch (Throwable ignored) { }
        }
        if (it == null) it = new ItemStack(switch (r.kind) {
            case TITLE -> Material.NAME_TAG;
            case SKIN -> Material.FIREWORK_STAR;
            default -> switch (r.slot == null ? "" : r.slot) {
                case "BACKPACK" -> Material.LEATHER_CHESTPLATE;
                case "OFFHAND" -> Material.STICK;
                case "BALLOON" -> Material.LEAD;
                default -> Material.LEATHER_HELMET;
            };
        });
        ItemMeta m = it.getItemMeta();
        String kind = switch (r.kind) {
            case TITLE -> "칭호";
            case SKIN -> "데미지 스킨";
            default -> "코스메틱 · " + switch (r.slot == null ? "" : r.slot) {
                case "BACKPACK" -> "등";
                case "OFFHAND" -> "손";
                case "BALLOON" -> "풍선";
                default -> "모자";
            };
        };
        m.displayName(Text.c(GCOL[r.grade] + r.name).decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC, false));
        m.lore(List.of(
                Text.c("&7" + kind).decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC, false),
                Text.c(GCOL[r.grade] + "[" + GRADE[r.grade] + "]").decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC, false)));
        it.setItemMeta(m);
        return it;
    }

    /** 코스메틱 그림: HMCCosmetics 가 만든 아이템 그대로 → ItemsAdder → 재료 + 모델 번호 */
    private ItemStack cosItem(Reward r) {
        try {
            Class<?> api = Class.forName("com.hibiscusmc.hmccosmetics.api.HMCCosmeticsAPI");
            Object cos = api.getMethod("getCosmetic", String.class).invoke(null, r.id);
            if (cos != null) {
                Object item = cos.getClass().getMethod("getItem").invoke(cos);
                if (item instanceof ItemStack st && !st.getType().isAir()) return st.clone();
            }
        } catch (Throwable ignored) { }
        if (r.ia != null) {
            ItemStack st = IA.stack(r.ia);
            if (st != null) return st.clone();
        }
        if (r.mat != null) {
            Material m = Material.matchMaterial(r.mat);
            if (m != null && m.isItem() && !m.isAir()) {
                ItemStack st = new ItemStack(m);
                if (r.cmd != 0) {
                    ItemMeta meta = st.getItemMeta();
                    try {
                        var c = meta.getCustomModelDataComponent();
                        c.setFloats(List.of((float) r.cmd));
                        meta.setCustomModelDataComponent(c);
                    } catch (Throwable t) {
                        meta.setCustomModelData(r.cmd);
                    }
                    st.setItemMeta(meta);
                }
                return st;
            }
        }
        return null;
    }

    /** 박스 열기 시작 (돈 · 조각은 미리 냈어요) */
    private void open(Player p, Box b) {
        if (spinning.containsKey(p.getUniqueId())) {
            plugin.msg(p, "&7이미 박스를 여는 중이에요.");
            return;
        }
        Reward win = roll(p, b);
        if (win == null) {
            plugin.msg(p, "&c이 박스에 들어 있는 게 없어요.");
            return;
        }
        List<Reward> all = poolOf(b);
        Spin s = new Spin(p, b, win, all);
        spinning.put(p.getUniqueId(), s);
        s.start();
    }

    final class Spin implements InventoryHolder {
        final Player p;
        final Box box;
        final Reward win;
        final List<ItemStack> strip = new ArrayList<>();
        final Inventory inv;
        static final int STEPS = 34;
        int step = 0, wait = 0;
        boolean done = false;
        BukkitTask task;

        Spin(Player p, Box box, Reward win, List<Reward> all) {
            this.p = p;
            this.box = box;
            this.win = win;
            inv = Bukkit.createInventory(this, 27, Text.c(Text.plainName(box.name) + " 여는 중..."));
            // 앞쪽은 아무거나, 결과는 STEPS+4 번째 (가운데 칸에 멈추게)
            for (int i = 0; i < STEPS + 9; i++) {
                if (i == STEPS + 4) strip.add(icon(win));
                else {
                    Reward r = all.get(rnd.nextInt(all.size()));
                    // 전설이 너무 자주 지나가지 않게 조금 덜 보이게
                    if (r.grade == 2 && rnd.nextInt(3) > 0) r = all.get(rnd.nextInt(all.size()));
                    strip.add(icon(r));
                }
            }
        }

        @Override
        public Inventory getInventory() { return inv; }

        void start() {
            ItemStack glass = Text.item(Material.BLACK_STAINED_GLASS_PANE, " ", List.of());
            for (int i = 0; i < 27; i++) inv.setItem(i, glass);
            ItemStack mark = Text.item(Material.HOPPER, "&e▼", List.of());
            inv.setItem(4, mark);
            inv.setItem(22, Text.item(Material.LIGHTNING_ROD, "&e▲", List.of()));
            draw();
            p.openInventory(inv);
            task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 2L, 1L);
        }

        void draw() {
            for (int i = 0; i < 9; i++) inv.setItem(9 + i, strip.get(step + i));
        }

        void tick() {
            if (done) return;
            if (wait > 0) { wait--; return; }
            step++;
            draw();
            float pitch = 0.6f + 1.2f * step / STEPS;
            p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_HAT, 0.3f, pitch);
            // 갈수록 느려져요
            wait = step < 18 ? 0 : step < 26 ? 1 : step < 31 ? 3 : 6;
            if (step >= STEPS) finish();
        }

        void finish() {
            if (done) return;
            done = true;
            if (task != null) task.cancel();
            spinning.remove(p.getUniqueId());
            step = STEPS;
            draw();
            reward(p, box, win);
        }
    }

    /** 지급하고 결과를 돌려줘요. 0 이상 = 중복이라 받은 조각 수, -1 = 새로 얻음 */
    private int grantOne(Player p, Reward r) {
        if (give(p, r)) return -1;
        int f = fragGain[r.grade];
        setFrag(p.getUniqueId(), frag(p.getUniqueId()) + f);
        return f;
    }

    private void reward(Player p, Box b, Reward r) {
        int f = grantOne(p, r);
        announce(p, b, List.of(r), List.of(f), 0);
    }

    /** 채팅 · 소리 · 전설 공지 (모드 화면은 연출이 끝날 때쯤 나오게 늦춰요) */
    private void announce(Player p, Box b, List<Reward> rs, List<Integer> fs, long delay) {
        Runnable run = () -> {
            int best = 0;
            for (int i = 0; i < rs.size(); i++) {
                Reward r = rs.get(i);
                int f = fs.get(i);
                best = Math.max(best, r.grade);
                String line = GCOL[r.grade] + "[" + GRADE[r.grade] + "] " + r.name;
                if (f < 0) plugin.msg(p, "&a획득! " + line + (rs.size() > 1 ? "" : r.kind == Kind.COS ? " &7(/cosmetics 에서 착용)"
                        : r.kind == Kind.SKIN ? " &7(/데미지스킨 에서 장착)" : " &7(/칭호 에서 달기)"));
                else plugin.msg(p, "&7이미 가진 " + line + " &7→ &d조각 " + f + "개");
                if (r.grade == 2)
                    Bukkit.broadcast(Text.c("&6[랜덤박스] &f" + p.getName() + "님이 " + Text.plainName(b.name) + "에서 " + line + " &f을(를) 뽑았어요!"));
            }
            if (rs.size() > 1) plugin.msg(p, "&7보유 조각: &d" + frag(p.getUniqueId()) + "개");
            if (!p.isOnline()) return;
            if (best == 2) p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.3f, 1.2f);
            else p.playSound(p.getLocation(), best == 1 ? Sound.ENTITY_PLAYER_LEVELUP : Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.3f, 1.4f);
        };
        if (delay <= 0) run.run();
        else Bukkit.getScheduler().runTaskLater(plugin, run, delay);
    }

    /** 돈 · 조각 내기. 실패하면 이유를 알려주고 false */
    private boolean pay(Player p, Box b, boolean frag, int n) {
        if (frag) {
            int need = b.frag * n, have = frag(p.getUniqueId());
            if (have < need) {
                tell(p, "&c조각이 모자라요. (" + have + "/" + need + ")");
                return false;
            }
            setFrag(p.getUniqueId(), have - need);
            return true;
        }
        double price = priceOf(b, n);
        if (!plugin.economy().withdraw(p, price)) {
            tell(p, "&c돈이 모자라요. (" + String.format("%,d", (long) price) + "원)");
            return false;
        }
        return true;
    }

    private double priceOf(Box b, int n) {
        return n >= 10 ? Math.round(b.price * n * (100 - multiDiscount) / 100.0) : b.price * n;
    }

    private void tell(Player p, String msg) {
        if (Net.modded(p) && modView.contains(p.getUniqueId())) Net.send(p, "cb_msg|" + c(msg));
        else plugin.msg(p, msg);
    }

    /** 여러 번 뽑기 (상자 창에서는 연출 없이 바로) */
    private void openMany(Player p, Box b, int n) {
        List<Reward> rs = new ArrayList<>();
        List<Integer> fs = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            Reward r = roll(p, b);
            if (r == null) break;
            rs.add(r);
            fs.add(grantOne(p, r));
        }
        if (rs.isEmpty()) {
            tell(p, "&c이 박스에 들어 있는 게 없어요.");
            return;
        }
        announce(p, b, rs, fs, 0);
    }

    // ------------------------------------------------------------------ 모드 화면
    //  서버 → 클라
    //   cb|열기|골드|조각|10회할인%|박스들   박스: id¤이름¤아이콘spec¤가격¤조각가격¤확률0¤1¤2¤종류수0¤1¤2¤천장¤천장최대¤보유수¤전체수¤10회가격
    //   cb_list|박스|조각번호|조각수|항목들  항목: 종류¤아이디¤이름¤등급¤spec¤보유¤슬롯
    //   cb_roll|박스|채우기|결과들          채우기: spec¤등급  결과: 종류¤아이디¤이름¤등급¤spec¤조각(-1 새로)¤슬롯
    //   cb_msg|글
    //  클라 → 서버: cb_open|박스|gold|frag|gold10|frag10|item · cb_list|박스 · cb_close

    private static final String L = "¦", F = "¤";
    private final Set<UUID> modView = new HashSet<>();

    private static String c(String s) {
        if (s == null) return "";
        return s.replace("|", "/").replace(L, " ").replace(F, " ").replace("\n", " ");
    }

    private void sendView(Player p, boolean open) {
        UUID u = p.getUniqueId();
        StringJoiner bj = new StringJoiner(L);
        for (Box b : boxes.values()) {
            List<Reward> all = poolOf(b);
            int[] n = new int[3];
            int own = 0;
            for (Reward r : all) {
                n[r.grade]++;
                if (owns(p, r)) own++;
            }
            bj.add(String.join(F, c(b.id), c(b.name), c(CaptureService.spec(new ItemStack(b.icon))),
                    String.valueOf((long) b.price), String.valueOf(b.frag),
                    String.valueOf(b.chance[0]), String.valueOf(b.chance[1]), String.valueOf(b.chance[2]),
                    String.valueOf(n[0]), String.valueOf(n[1]), String.valueOf(n[2]),
                    String.valueOf(pityOf(u, b.id)), String.valueOf(pity), String.valueOf(own), String.valueOf(all.size()),
                    String.valueOf((long) priceOf(b, 10))));
        }
        Net.send(p, String.join("|", "cb", open ? "1" : "0", String.valueOf((long) plugin.economy().balance(p)),
                String.valueOf(frag(u)), String.valueOf((long) multiDiscount), bj.toString()));
    }

    private String spec(Reward r) {
        return c(CaptureService.spec(icon(r)));
    }

    private void sendList(Player p, Box b) {
        List<Reward> all = new ArrayList<>(poolOf(b));
        all.sort(Comparator.comparingInt((Reward r) -> -r.grade).thenComparing(r -> r.kind).thenComparing(r -> r.name));
        int per = 60, chunks = Math.max(1, (all.size() + per - 1) / per);
        for (int ch = 0; ch < chunks; ch++) {
            StringJoiner j = new StringJoiner(L);
            for (int i = ch * per; i < Math.min(all.size(), (ch + 1) * per); i++) {
                Reward r = all.get(i);
                j.add(String.join(F, r.kind.name(), c(r.id), c(r.name), String.valueOf(r.grade), spec(r),
                        owns(p, r) ? "1" : "0", r.slot == null ? "" : r.slot));
            }
            Net.send(p, String.join("|", "cb_list", c(b.id), String.valueOf(ch), String.valueOf(chunks), j.toString()));
        }
    }

    private void modOpen(Player p, Box b, String mode) {
        if (spinning.containsKey(p.getUniqueId())) return;
        boolean frag = mode.startsWith("frag");
        int n = mode.endsWith("10") ? 10 : 1;
        if (mode.equals("item")) {
            if (!pay(p, b, false, 1)) return;
            for (ItemStack left : p.getInventory().addItem(boxItem(b, 1)).values()) p.getWorld().dropItemNaturally(p.getLocation(), left);
            tell(p, "&a" + Text.plainName(b.name) + " 1개를 샀어요. 우클릭하면 열려요.");
            sendView(p, false);
            return;
        }
        if (poolOf(b).isEmpty()) {
            tell(p, "&c이 박스에 들어 있는 게 없어요.");
            return;
        }
        if (!pay(p, b, frag, n)) return;
        modRoll(p, b, n);
    }

    private void modRoll(Player p, Box b, int n) {
        List<Reward> rs = new ArrayList<>();
        List<Integer> fs = new ArrayList<>();
        StringJoiner res = new StringJoiner(L);
        for (int i = 0; i < n; i++) {
            Reward r = roll(p, b);
            if (r == null) break;
            int f = grantOne(p, r);
            rs.add(r);
            fs.add(f);
            res.add(String.join(F, r.kind.name(), c(r.id), c(r.name), String.valueOf(r.grade), spec(r), String.valueOf(f),
                    r.slot == null ? "" : r.slot));
        }
        List<Reward> all = poolOf(b);
        StringJoiner fill = new StringJoiner(L);
        for (int i = 0; i < 40; i++) {
            Reward r = all.get(rnd.nextInt(all.size()));
            if (r.grade == 2 && rnd.nextInt(3) > 0) r = all.get(rnd.nextInt(all.size()));
            fill.add(spec(r) + F + r.grade);
        }
        Net.send(p, String.join("|", "cb_roll", c(b.id), fill.toString(), res.toString()));
        announce(p, b, rs, fs, n > 1 ? 70 : 90);
        sendView(p, false);
    }

    public void onMessage(Player p, String text) {
        String[] a = text.split("\\|", -1);
        switch (a[0]) {
            case "cb_close" -> modView.remove(p.getUniqueId());
            case "cb_list" -> {
                Box b = a.length > 1 ? boxes.get(a[1]) : null;
                if (b != null) sendList(p, b);
            }
            case "cb_open" -> {
                Box b = a.length > 2 ? boxes.get(a[1]) : null;
                if (b != null) modOpen(p, b, a[2]);
            }
            default -> { }
        }
    }

    // ------------------------------------------------------------------ 상점 창

    final class Shop implements InventoryHolder {
        final Inventory inv;
        final Map<Integer, Box> slots = new HashMap<>();

        Shop(Player p) {
            inv = Bukkit.createInventory(this, 27, Text.c("치장 랜덤박스"));
            ItemStack glass = Text.item(Material.GRAY_STAINED_GLASS_PANE, " ", List.of());
            for (int i = 0; i < 27; i++) inv.setItem(i, glass);
            int[] at = {10, 12, 14, 16};
            int i = 0;
            for (Box b : boxes.values()) {
                if (i >= at.length) break;
                slots.put(at[i], b);
                inv.setItem(at[i], boxIcon(p, b));
                i++;
            }
            inv.setItem(22, Text.item(Material.AMETHYST_SHARD, "&d내 조각: &f" + frag(p.getUniqueId()) + "개", List.of(
                    "&7이미 가진 걸 뽑으면 조각이 생겨요",
                    "&7일반 " + fragGain[0] + " · 희귀 " + fragGain[1] + " · 전설 " + fragGain[2])));
        }

        @Override
        public Inventory getInventory() { return inv; }
    }

    private ItemStack boxIcon(Player p, Box b) {
        List<Reward> all = poolOf(b);
        int[] n = new int[3];
        for (Reward r : all) n[r.grade]++;
        double sum = b.chance[0] + b.chance[1] + b.chance[2];
        List<String> lore = new ArrayList<>();
        lore.add("&7들어 있는 것: &f" + all.size() + "종");
        for (int g = 2; g >= 0; g--) {
            double pc = b.chance[g] / sum * 100;
            String each = n[g] == 0 ? "-" : String.format("%.2f%%", pc / n[g]);
            lore.add(GCOL[g] + GRADE[g] + " &7" + fmt(pc) + "% &8(" + n[g] + "종, 하나당 " + each + ")");
        }
        if (pity > 0) lore.add("&7천장: &f" + pityOf(p.getUniqueId(), b.id) + "/" + pity + " &8(" + pity + "번째는 전설 확정)");
        lore.add("");
        lore.add("&e좌클릭 &f" + String.format("%,d", (long) b.price) + "원으로 열기");
        lore.add("&d우클릭 &f조각 " + b.frag + "개로 열기");
        lore.add("&7쉬프트+좌클릭 &f박스 아이템으로 사기 (선물용)");
        lore.add("&6Q 키 &f10회 뽑기 &7(" + String.format("%,d", (long) priceOf(b, 10)) + "원)");
        return Text.item(b.icon, b.name, lore);
    }

    private static String fmt(double d) {
        return d == Math.floor(d) ? String.valueOf((long) d) : String.format("%.1f", d);
    }

    public void openShop(Player p) {
        if (pools.isEmpty()) load();
        if (Net.modded(p)) {
            modView.add(p.getUniqueId());
            sendView(p, true);
            return;
        }
        p.openInventory(new Shop(p).getInventory());
    }

    public ItemStack boxItem(Box b, int n) {
        ItemStack it = Text.item(b.icon, b.name, List.of("&7우클릭하면 열어요", "&8치장 랜덤박스"));
        ItemMeta m = it.getItemMeta();
        m.getPersistentDataContainer().set(boxKey, PersistentDataType.STRING, b.id);
        m.setEnchantmentGlintOverride(true);
        it.setItemMeta(m);
        it.setAmount(Math.max(1, Math.min(64, n)));
        return it;
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        InventoryHolder h = e.getView().getTopInventory().getHolder();
        if (!(h instanceof Shop) && !(h instanceof Spin)) return;
        e.setCancelled(true);
        if (!(h instanceof Shop shop) || !(e.getWhoClicked() instanceof Player p)) return;
        Box b = shop.slots.get(e.getRawSlot());
        if (b == null) return;
        ClickType ct = e.getClick();
        if (poolOf(b).isEmpty()) {
            plugin.msg(p, "&c이 박스에 들어 있는 게 없어요.");
            return;
        }
        if (ct == ClickType.DROP || ct == ClickType.CONTROL_DROP) {
            if (!pay(p, b, false, 10)) return;
            openMany(p, b, 10);
            p.openInventory(new Shop(p).getInventory());
            return;
        }
        if (ct == ClickType.RIGHT || ct == ClickType.SHIFT_RIGHT) {
            if (!pay(p, b, true, 1)) return;
            open(p, b);
            return;
        }
        if (!pay(p, b, false, 1)) return;
        if (ct == ClickType.SHIFT_LEFT) {
            for (ItemStack left : p.getInventory().addItem(boxItem(b, 1)).values()) p.getWorld().dropItemNaturally(p.getLocation(), left);
            plugin.msg(p, "&a" + Text.plainName(b.name) + " 1개를 샀어요.");
            p.openInventory(new Shop(p).getInventory());
            return;
        }
        open(p, b);
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        InventoryHolder h = e.getView().getTopInventory().getHolder();
        if (h instanceof Shop || h instanceof Spin) e.setCancelled(true);
    }

    @EventHandler
    public void onCloseInv(InventoryCloseEvent e) {
        if (e.getInventory().getHolder() instanceof Spin s && !s.done) s.finish();
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Spin s = spinning.get(e.getPlayer().getUniqueId());
        if (s != null) s.finish();
        justGot.remove(e.getPlayer().getUniqueId());
        modView.remove(e.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onUse(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        if (e.getHand() != EquipmentSlot.HAND) return;
        ItemStack it = e.getItem();
        if (it == null || !it.hasItemMeta()) return;
        String id = it.getItemMeta().getPersistentDataContainer().get(boxKey, PersistentDataType.STRING);
        if (id == null) return;
        e.setCancelled(true);
        Player p = e.getPlayer();
        Box b = boxes.get(id);
        if (b == null) {
            plugin.msg(p, "&c없어진 박스예요.");
            return;
        }
        if (spinning.containsKey(p.getUniqueId())) return;
        it.setAmount(it.getAmount() - 1);
        p.getInventory().setItemInMainHand(it.getAmount() <= 0 ? null : it);
        open(p, b);
    }

    // ------------------------------------------------------------------ 명령어

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (cmd.getName().equals("치장상점")) {
            if (s instanceof Player p) openShop(p);
            return true;
        }
        if (!s.hasPermission("chplay.admin")) {
            plugin.msg(s, "&c권한이 없어요.");
            return true;
        }
        String sub = a.length > 0 ? a[0] : "";
        switch (sub) {
            case "리로드" -> {
                plugin.reloadConfig();
                load();
                plugin.msg(s, "&a랜덤박스를 다시 불러왔어요. 칭호 " + pools.get("title").size() + " · 데미지 스킨 "
                        + pools.get("skin").size() + " · 코스메틱 " + pools.get("cosmetic").size());
            }
            case "지급" -> {
                if (a.length < 3) {
                    plugin.msg(s, "&7/랜덤박스관리 지급 <플레이어> <박스> [개수]");
                    return true;
                }
                Player to = Bukkit.getPlayer(a[1]);
                Box b = boxes.get(a[2]);
                if (to == null || b == null) {
                    plugin.msg(s, "&c플레이어나 박스가 없어요. 박스: " + String.join(", ", boxes.keySet()));
                    return true;
                }
                int n = 1;
                if (a.length >= 4) try { n = Integer.parseInt(a[3]); } catch (NumberFormatException ignored) {}
                for (ItemStack left : to.getInventory().addItem(boxItem(b, n)).values()) to.getWorld().dropItemNaturally(to.getLocation(), left);
                plugin.msg(s, "&a" + to.getName() + "에게 " + Text.plainName(b.name) + " " + n + "개를 줬어요.");
            }
            case "조각" -> {
                if (a.length < 3) {
                    plugin.msg(s, "&7/랜덤박스관리 조각 <플레이어> <개수>  &8(빼려면 음수)");
                    return true;
                }
                Player to = Bukkit.getPlayer(a[1]);
                if (to == null) {
                    plugin.msg(s, "&c플레이어가 없어요.");
                    return true;
                }
                int n;
                try { n = Integer.parseInt(a[2]); } catch (NumberFormatException ex) { n = 0; }
                setFrag(to.getUniqueId(), Math.max(0, frag(to.getUniqueId()) + n));
                plugin.msg(s, "&a" + to.getName() + " 조각: " + frag(to.getUniqueId()));
            }
            case "목록" -> {
                String pool = a.length > 1 ? a[1] : "";
                List<Reward> list = pools.get(pool);
                if (list == null) {
                    plugin.msg(s, "&7/랜덤박스관리 목록 <title|skin|cosmetic>");
                    return true;
                }
                for (int g = 2; g >= 0; g--) {
                    StringJoiner j = new StringJoiner("&7, " + GCOL[g]);
                    for (Reward r : list) if (r.grade == g) j.add(r.id);
                    plugin.msg(s, GCOL[g] + "[" + GRADE[g] + "] " + j);
                }
            }
            default -> {
                plugin.msg(s, "&e/치장상점 &7- 랜덤박스 상점 열기");
                plugin.msg(s, "&e/랜덤박스관리 지급 <플레이어> <박스> [개수]");
                plugin.msg(s, "&e/랜덤박스관리 조각 <플레이어> <개수>");
                plugin.msg(s, "&e/랜덤박스관리 목록 <title|skin|cosmetic>");
                plugin.msg(s, "&e/랜덤박스관리 리로드");
            }
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        List<String> out = new ArrayList<>();
        if (!cmd.getName().equals("랜덤박스관리")) return out;
        if (a.length == 1) out.addAll(List.of("지급", "조각", "목록", "리로드"));
        else if (a.length == 2 && (a[0].equals("지급") || a[0].equals("조각"))) Bukkit.getOnlinePlayers().forEach(p -> out.add(p.getName()));
        else if (a.length == 2 && a[0].equals("목록")) out.addAll(List.of("title", "skin", "cosmetic"));
        else if (a.length == 3 && a[0].equals("지급")) out.addAll(boxes.keySet());
        String last = a.length == 0 ? "" : a[a.length - 1];
        out.removeIf(x -> !x.startsWith(last));
        return out;
    }
}
