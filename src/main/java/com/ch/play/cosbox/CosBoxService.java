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

    enum Kind { TITLE, SKIN, COS, TOOL }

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
    private final NamespacedKey boxKey, couponKey;
    private final Map<String, Box> boxes = new LinkedHashMap<>();
    private final Map<String, List<Reward>> pools = new HashMap<>();
    private final Map<String, Integer> override = new HashMap<>();
    private final Set<String> exclude = new HashSet<>();
    private final Map<UUID, Set<String>> justGot = new HashMap<>();
    private final Map<UUID, Runnable> spinning = new HashMap<>();
    private static final String STAND_TAG = "chplay_cosbox";
    private String anim = "승천";
    private final Random rnd = new Random();
    private int pity = 30;
    private double multiDiscount = 0;
    private int[] fragGain = {1, 3, 10};
    private File dataFile;
    private YamlConfiguration data;

    public CosBoxService(CHPlay plugin) {
        this.plugin = plugin;
        this.boxKey = new NamespacedKey(plugin, "cosbox");
        this.couponKey = new NamespacedKey(plugin, "cosbox_coupon");
        dataFile = new File(plugin.getDataFolder(), "cosbox-data.yml");
        data = YamlConfiguration.loadConfiguration(dataFile);
        // 다른 플러그인(데미지 스킨 · 칭호)이 다 켜진 뒤에 목록을 만들어요
        Bukkit.getScheduler().runTaskLater(plugin, this::load, 120L);
    }

    // ------------------------------------------------------------------ 설정 · 목록

    public void load() {
        ConfigurationSection c = plugin.getConfig().getConfigurationSection("cosbox");
        pity = c == null ? 30 : c.getInt("pity", 30);
        anim = c == null ? "승천" : c.getString("animation", "승천");
        cleanStands();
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
            // 빠진 칸은 기본 박스 값으로 (가격만 적혀 있어도 이름 · 뽑기 목록이 그대로 나오게)
            Box d = defaultBox(id);
            x.name = b.getString("name", d != null ? d.name : id);
            Material m = Material.matchMaterial(b.getString("icon", d != null ? d.icon.name() : "CHEST"));
            x.icon = m == null ? Material.CHEST : m;
            x.price = b.getDouble("price", d != null ? d.price : 50000);
            x.frag = b.getInt("fragment-price", d != null ? d.frag : 20);
            x.pools = b.getStringList("pools");
            if (x.pools.isEmpty() && d != null) x.pools = new ArrayList<>(d.pools);
            List<Double> ch = b.getDoubleList("chance");
            if (ch.size() == 3) x.chance = new double[]{ch.get(0), ch.get(1), ch.get(2)};
            else if (d != null) x.chance = d.chance.clone();
            boxes.put(id, x);
        }
        if (boxes.isEmpty()) defaultBoxes();
        pools.clear();
        pools.put("title", titles());
        pools.put("skin", skins());
        pools.put("cosmetic", cosmetics());
        pools.put("toolskin", toolskins());
        plugin.getLogger().info("[랜덤박스] 칭호 " + pools.get("title").size() + " · 데미지 스킨 " + pools.get("skin").size()
                + " · 코스메틱 " + pools.get("cosmetic").size() + " · 도구 스킨 " + pools.get("toolskin").size() + "개를 넣었어요.");
    }

    private void defaultBoxes() {
        for (String id : new String[]{"title", "skin", "cosmetic", "toolskin"}) boxes.put(id, defaultBox(id));
    }

    /** 기본 박스 (한 달 밸런스 가격) */
    private static Box defaultBox(String id) {
        Box x = new Box();
        x.id = id;
        x.icon = Material.CHEST;
        x.chance = new double[]{70, 25, 5};
        x.pools = new ArrayList<>(List.of(id));
        switch (id) {
            case "title" -> { x.name = "&d칭호 박스"; x.price = 10000; x.frag = 8; }
            case "skin" -> { x.name = "&c데미지 스킨 박스"; x.price = 30000; x.frag = 20; }
            case "cosmetic" -> { x.name = "&b코스메틱 박스"; x.price = 30000; x.frag = 20; }
            case "toolskin" -> { x.name = "&a도구 스킨 박스"; x.price = 30000; x.frag = 20; }
            default -> { return null; }
        }
        return x;
    }

    private void add(String id, String name, Material icon, double price, int frag, List<String> p, double[] ch) {
        Box x = new Box();
        x.id = id; x.name = name; x.icon = icon; x.price = price; x.frag = frag; x.pools = new ArrayList<>(p); x.chance = ch;
        boxes.put(id, x);
    }

    private int grade(String key, int def) {
        return override.getOrDefault(key, def);
    }

    private static final Set<String> TITLE_LEGEND = Set.of("rainbow_fairy", "mochi", "galaxy", "unicorn");
    private static final Set<String> TITLE_RARE = Set.of("nyang_punch", "monggle", "jelly_bear", "baby_dino", "honeybee",
            "lucky_clover", "moon_bunny", "fox_rain", "lucky_cat", "baby_dragon", "blue_whale");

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

    private List<Reward> toolskins() {
        List<Reward> r = new ArrayList<>();
        if (plugin.toolSkins() == null) return r;
        for (ToolSkinService.Skin s : plugin.toolSkins().all()) {
            String k = "toolskin:" + s.id();
            if (exclude.contains(k)) continue;
            r.add(new Reward(Kind.TOOL, s.id(), s.name(), grade(k, s.grade()), null, s.ia(), s.kind(), null, 0));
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
            case TOOL -> {
                return plugin.toolSkins() != null && plugin.toolSkins().owns(p.getUniqueId(), r.id);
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
            case TOOL -> ok = plugin.toolSkins() != null && plugin.toolSkins().unlock(p.getUniqueId(), r.id);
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
        if (r.kind == Kind.TOOL && r.ia != null) {
            ItemStack st = IA.stack(r.ia);
            if (st != null) it = st.clone();
        }
        if (r.kind == Kind.SKIN) {
            Object sm = skinManager();
            if (sm != null) try {
                it = (ItemStack) sm.getClass().getMethod("createItem", String.class, int.class).invoke(sm, r.id, 1);
            } catch (Throwable ignored) { }
        }
        if (it == null) it = new ItemStack(switch (r.kind) {
            case TITLE -> Material.NAME_TAG;
            case SKIN -> Material.FIREWORK_STAR;
            case TOOL -> Material.IRON_PICKAXE;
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
            case TOOL -> "도구 스킨 · " + r.slot;
            default -> "코스메틱 · " + switch (r.slot == null ? "" : r.slot) {
                case "BACKPACK" -> "등";
                case "OFFHAND" -> "손";
                case "BALLOON" -> "풍선";
                default -> "모자";
            };
        };
        m.displayName(Text.c(GCOL[r.grade] + r.name).decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC, false));
        List<net.kyori.adventure.text.Component> lore = new ArrayList<>(List.of(
                Text.c("&7" + kind).decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC, false),
                Text.c(GCOL[r.grade] + "[" + GRADE[r.grade] + "]").decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC, false)));
        // 데미지 스킨은 미리보기 줄(스킨 폰트 숫자)을 남겨요
        if (r.kind == Kind.SKIN && m.lore() != null) for (net.kyori.adventure.text.Component l : m.lore()) {
            String plain = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(l);
            if (plain.contains("미리보기")) lore.add(l);
        }
        m.lore(lore);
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

    /** 박스 열기 (돈 · 조각은 미리 냈어요): 뽑아서 바로 지급 → 월드 연출 → 끝나면 결과 알림 */
    private void play(Player p, Box b, int n) {
        UUID u = p.getUniqueId();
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
        Reward best = rs.get(0);
        for (Reward r : rs) if (r.grade > best.grade) best = r;
        boolean modded = Net.modded(p);
        if (modded) Net.send(p, "cb_gone");
        if (p.getOpenInventory().getTopInventory().getHolder() instanceof Shop) p.closeInventory();
        Runnable done = () -> {
            if (spinning.remove(u) == null) return;
            announce(p, b, rs, fs, 0);
            if (modded && p.isOnline()) {
                sendRoll(p, b, rs, fs);
                modView.add(u);
                sendView(p, false);
            }
        };
        spinning.put(u, done);
        animate(p, b, best, done);
    }

    private void cleanStands() {
        for (org.bukkit.World w : Bukkit.getWorlds())
            for (org.bukkit.entity.ArmorStand a : w.getEntitiesByClass(org.bukkit.entity.ArmorStand.class))
                if (a.getScoreboardTags().contains(STAND_TAG)) a.remove();
    }

    // ---------------- 연출 (CH-RandomBox 와 같은 연출: 승천 · 룰렛 · 소용돌이 · 즉시)

    private org.bukkit.entity.ArmorStand stand(org.bukkit.Location loc, ItemStack head) {
        return loc.getWorld().spawn(loc, org.bukkit.entity.ArmorStand.class, a -> {
            a.setSmall(true);
            a.setVisible(false);
            a.setMarker(true);
            a.setGravity(false);
            a.setPersistent(false);
            a.addScoreboardTag(STAND_TAG);
            a.getEquipment().setHelmet(head);
        });
    }

    private static org.bukkit.Location front(Player p, double dist, double dy) {
        org.bukkit.Location eye = p.getLocation();
        org.bukkit.util.Vector dir = eye.getDirection().setY(0);
        if (dir.lengthSquared() < 1e-4) dir = new org.bukkit.util.Vector(0, 0, 1);
        dir.normalize().multiply(dist);
        org.bukkit.Location l = eye.clone().add(dir).add(0, dy, 0);
        l.setYaw(eye.getYaw() + 180);
        l.setPitch(0);
        return l;
    }

    private static void sound(Player p, Sound s, float v, float pitch) {
        if (p.isOnline()) p.playSound(p.getLocation(), s, v, pitch);
    }

    private void animate(Player p, Box b, Reward win, Runnable done) {
        ItemStack won = icon(win);
        ItemStack boxIt = boxItem(b, 1);
        switch (anim) {
            case "룰렛" -> animRoulette(p, b, won, boxIt, done);
            case "소용돌이" -> animVortex(p, won, done);
            case "즉시" -> done.run();
            default -> animAscend(p, won, boxIt, done);
        }
    }

    /** 공통 마무리: 당첨 공개 + 폭죽 3초 */
    private void reveal(Player p, org.bukkit.entity.ArmorStand as, ItemStack item, Runnable done) {
        as.getEquipment().setHelmet(item);
        if (item.hasItemMeta() && item.getItemMeta().hasDisplayName()) as.customName(item.getItemMeta().displayName());
        as.setCustomNameVisible(true);
        sound(p, Sound.ENTITY_FIREWORK_ROCKET_BLAST, 0.5f, 1.2f);
        sound(p, Sound.ENTITY_FIREWORK_ROCKET_LARGE_BLAST, 0.4f, 1.0f);
        org.bukkit.Location fl = as.getLocation().add(0, 0.6, 0);
        org.bukkit.World w = fl.getWorld();
        new org.bukkit.scheduler.BukkitRunnable() {
            int n = 0;
            @Override public void run() {
                n++;
                if (n % 10 == 1) {
                    w.spawnParticle(org.bukkit.Particle.FIREWORK, fl, 12, 0.8, 0.8, 0.8, 0.02);
                    if (n > 1) sound(p, Sound.ENTITY_FIREWORK_ROCKET_TWINKLE, 0.3f, 1.4f);
                }
                w.spawnParticle(org.bukkit.Particle.END_ROD, fl, 1, 0, 0, 0, 0);
                if (n >= 60 || !p.isOnline()) {
                    cancel();
                    as.remove();
                    done.run();
                }
            }
        }.runTaskTimer(plugin, 1L, 1L);
    }

    /** 승천: 상자가 빙글빙글 돌며 떠오른 뒤 공개 */
    private void animAscend(Player p, ItemStack won, ItemStack boxIt, Runnable done) {
        org.bukkit.Location loc = front(p, 2, -0.5);
        org.bukkit.World w = loc.getWorld();
        org.bukkit.entity.ArmorStand as = stand(loc, boxIt);
        sound(p, Sound.BLOCK_ENDER_CHEST_OPEN, 0.4f, 1.2f);
        sound(p, Sound.BLOCK_BEACON_ACTIVATE, 0.3f, 1.6f);
        new org.bukkit.scheduler.BukkitRunnable() {
            int n = 0;
            @Override public void run() {
                n++;
                loc.add(0, 0.07, 0);
                loc.setYaw(loc.getYaw() + 18);
                as.teleport(loc);
                double ang = Math.toRadians(n * 30);
                double py = loc.getY() + 0.6;
                w.spawnParticle(org.bukkit.Particle.END_ROD, loc.getX() + Math.cos(ang) * 0.5, py, loc.getZ() + Math.sin(ang) * 0.5, 1, 0, 0, 0, 0);
                w.spawnParticle(org.bukkit.Particle.GLOW, loc.getX(), py, loc.getZ(), 3, 0.4, 0.5, 0.4, 0);
                float pt = 0.8f + n / 40f;
                if (n % 4 == 0) {
                    sound(p, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.3f, pt);
                    sound(p, Sound.BLOCK_NOTE_BLOCK_BELL, 0.2f, pt);
                }
                if (n % 10 == 0) sound(p, Sound.ENTITY_FIREWORK_ROCKET_LAUNCH, 0.25f, pt);
                if (n >= 40) { cancel(); reveal(p, as, won, done); }
            }
        }.runTaskTimer(plugin, 1L, 1L);
    }

    /** 룰렛: 제자리에서 보상들이 빠르게 바뀌다가 점점 느려지며 멈춤 */
    private void animRoulette(Player p, Box b, ItemStack won, ItemStack boxIt, Runnable done) {
        org.bukkit.Location loc = front(p, 2, 0.2);
        org.bukkit.World w = loc.getWorld();
        org.bukkit.entity.ArmorStand as = stand(loc, boxIt);
        List<Reward> pool = poolOf(b);
        sound(p, Sound.BLOCK_ENDER_CHEST_OPEN, 0.4f, 1.0f);
        int[] gaps = {1, 1, 1, 1, 1, 1, 1, 1, 2, 2, 2, 2, 2, 3, 3, 3, 4, 4, 5, 6, 8, 10};
        new org.bukkit.scheduler.BukkitRunnable() {
            int step = 0, wait = 0;
            @Override public void run() {
                loc.setYaw(loc.getYaw() + 12);
                as.teleport(loc);
                w.spawnParticle(org.bukkit.Particle.ENCHANT, loc.clone().add(0, 0.6, 0), 4, 0.3, 0.3, 0.3, 0.5);
                if (wait-- > 0) return;
                if (step >= gaps.length) { cancel(); reveal(p, as, won, done); return; }
                ItemStack show = icon(pool.get(rnd.nextInt(pool.size())));
                as.getEquipment().setHelmet(show);
                if (show.getItemMeta().hasDisplayName()) as.customName(show.getItemMeta().displayName());
                as.setCustomNameVisible(true);
                sound(p, Sound.BLOCK_NOTE_BLOCK_HAT, 0.3f, 1.0f + step * 0.04f);
                wait = gaps[step++] - 1;
            }
        }.runTaskTimer(plugin, 1L, 1L);
    }

    /** 소용돌이: 빛 입자가 주위를 돌며 모여들다가 터지며 공개 */
    private void animVortex(Player p, ItemStack won, Runnable done) {
        org.bukkit.Location c = front(p, 2, 0);
        org.bukkit.World w = c.getWorld();
        sound(p, Sound.BLOCK_BEACON_POWER_SELECT, 0.3f, 1.4f);
        new org.bukkit.scheduler.BukkitRunnable() {
            int n = 0;
            @Override public void run() {
                n++;
                double radius = 2.0 * (1 - n / 50.0) + 0.2;
                for (int arm = 0; arm < 3; arm++) {
                    double ang = Math.toRadians(n * 20 + arm * 120);
                    w.spawnParticle(org.bukkit.Particle.END_ROD, c.getX() + Math.cos(ang) * radius, c.getY() + 0.8 + n * 0.01,
                            c.getZ() + Math.sin(ang) * radius, 1, 0, 0, 0, 0);
                    w.spawnParticle(org.bukkit.Particle.WITCH, c.getX() + Math.cos(ang + 0.5) * radius, c.getY() + 0.6,
                            c.getZ() + Math.sin(ang + 0.5) * radius, 1, 0, 0, 0, 0);
                }
                if (n % 5 == 0) sound(p, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.3f, 0.6f + n / 50f);
                if (n >= 50) {
                    cancel();
                    w.spawnParticle(org.bukkit.Particle.EXPLOSION, c.clone().add(0, 1, 0), 1, 0, 0, 0, 0);
                    w.spawnParticle(org.bukkit.Particle.FIREWORK, c.clone().add(0, 1, 0), 40, 0.2, 0.2, 0.2, 0.15);
                    reveal(p, stand(c.clone().add(0, 0.3, 0), won), won, done);
                }
            }
        }.runTaskTimer(plugin, 1L, 1L);
    }

    /** 지급하고 결과를 돌려줘요. 0 이상 = 중복이라 받은 조각 수, -1 = 새로 얻음 */
    private int grantOne(Player p, Reward r) {
        if (give(p, r)) return -1;
        int f = fragGain[r.grade];
        setFrag(p.getUniqueId(), frag(p.getUniqueId()) + f);
        return f;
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
                        : r.kind == Kind.SKIN ? " &7(/데미지스킨 에서 장착)" : r.kind == Kind.TOOL ? " &7(/도구스킨 에서 바르기)" : " &7(/칭호 에서 달기)"));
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
            if (all.isEmpty()) continue; // 아직 아무것도 안 넣은 박스는 숨겨요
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
                String.valueOf(frag(u)), String.valueOf((long) multiDiscount), bj.toString(), String.valueOf(coupons(p))));
    }

    private String spec(Reward r) {
        return c(CaptureService.spec(icon(r)));
    }

    private void sendList(Player p, Box b) {
        sendList(p, b.id, poolOf(b));
    }

    private void sendList(Player p, String id, List<Reward> src) {
        List<Reward> all = new ArrayList<>(src);
        all.sort(Comparator.comparingInt((Reward r) -> -r.grade).thenComparing(r -> r.kind).thenComparing(r -> r.name));
        int per = 60, chunks = Math.max(1, (all.size() + per - 1) / per);
        for (int ch = 0; ch < chunks; ch++) {
            StringJoiner j = new StringJoiner(L);
            for (int i = ch * per; i < Math.min(all.size(), (ch + 1) * per); i++) {
                Reward r = all.get(i);
                j.add(String.join(F, r.kind.name(), c(r.id), c(r.name), String.valueOf(r.grade), spec(r),
                        owns(p, r) ? "1" : "0", r.slot == null ? "" : r.slot));
            }
            Net.send(p, String.join("|", "cb_list", c(id), String.valueOf(ch), String.valueOf(chunks), j.toString()));
        }
    }

    private void modOpen(Player p, Box b, String mode) {
        if (spinning.containsKey(p.getUniqueId())) return;
        boolean frag = mode.startsWith("frag");
        int n = mode.endsWith("10") ? 10 : 1;
        if (mode.equals("item")) {
            if (!pay(p, b, false, 1)) return;
            com.ch.play.mail.MailService.give(p, "치장 상점 구매", boxItem(b, 1));
            tell(p, "&a" + Text.plainName(b.name) + " 1개를 샀어요. 우클릭하면 열려요.");
            sendView(p, false);
            return;
        }
        if (poolOf(b).isEmpty()) {
            tell(p, "&c이 박스에 들어 있는 게 없어요.");
            return;
        }
        if (!pay(p, b, frag, n)) return;
        play(p, b, n);
    }

    private void sendRoll(Player p, Box b, List<Reward> rs, List<Integer> fs) {
        StringJoiner res = new StringJoiner(L);
        for (int i = 0; i < rs.size(); i++) {
            Reward r = rs.get(i);
            res.add(String.join(F, r.kind.name(), c(r.id), c(r.name), String.valueOf(r.grade), spec(r), String.valueOf(fs.get(i)),
                    r.slot == null ? "" : r.slot));
        }
        List<Reward> all = poolOf(b);
        StringJoiner fill = new StringJoiner(L);
        for (int i = 0; i < 40; i++) {
            Reward r = all.get(rnd.nextInt(all.size()));
            fill.add(spec(r) + F + r.grade);
        }
        // 마지막 1 = 연출 없이 결과만
        Net.send(p, String.join("|", "cb_roll", c(b.id), fill.toString(), res.toString(), "1"));
    }

    public void onMessage(Player p, String text) {
        String[] a = text.split("\\|", -1);
        switch (a[0]) {
            case "cb_close" -> modView.remove(p.getUniqueId());
            case "cb_list" -> {
                Box b = a.length > 1 ? boxes.get(a[1]) : null;
                if (b != null) sendList(p, b);
            }
            case "cb_pickopen" -> openPick(p);
            case "cb_pickopen_list" -> sendList(p, "_pick", pickAll());
            case "cb_pick" -> {
                if (a.length > 2) pick(p, a[1], a[2]);
            }
            case "cb_open" -> {
                Box b = a.length > 2 ? boxes.get(a[1]) : null;
                if (b != null) modOpen(p, b, a[2]);
            }
            default -> { }
        }
    }

    // ------------------------------------------------------------------ 치장 선택쿠폰 (안 가진 것 중 아무거나 하나)

    public ItemStack coupon(int n) {
        ItemStack it = Text.item(Material.PAPER, "&e치장 선택쿠폰", List.of(
                "&7우클릭하면 원하는 치장을 하나 골라요",
                "&7칭호 · 데미지 스킨 · 코스메틱 · 도구 스킨 전부 가능",
                "&8(이미 가진 건 못 골라요)"));
        ItemMeta m = it.getItemMeta();
        m.getPersistentDataContainer().set(couponKey, PersistentDataType.BYTE, (byte) 1);
        m.setEnchantmentGlintOverride(true);
        it.setItemMeta(m);
        it.setAmount(Math.max(1, Math.min(64, n)));
        return it;
    }

    public boolean isCoupon(ItemStack it) {
        return it != null && it.hasItemMeta() && it.getItemMeta().getPersistentDataContainer().has(couponKey, PersistentDataType.BYTE);
    }

    private int coupons(Player p) {
        int n = 0;
        for (ItemStack it : p.getInventory().getStorageContents()) if (isCoupon(it)) n += it.getAmount();
        return n;
    }

    private boolean takeCoupon(Player p) {
        ItemStack[] c = p.getInventory().getStorageContents();
        for (int i = 0; i < c.length; i++) {
            if (!isCoupon(c[i])) continue;
            c[i].setAmount(c[i].getAmount() - 1);
            if (c[i].getAmount() <= 0) c[i] = null;
            p.getInventory().setStorageContents(c);
            return true;
        }
        return false;
    }

    private List<Reward> pickAll() {
        List<Reward> r = new ArrayList<>();
        for (String k : List.of("title", "skin", "cosmetic", "toolskin")) r.addAll(pools.getOrDefault(k, List.of()));
        return r;
    }

    private Reward find(String kind, String id) {
        for (Reward r : pickAll()) if (r.kind.name().equals(kind) && r.id.equals(id)) return r;
        return null;
    }

    /** 고르는 화면 열기 */
    public static final String COUPON_SHOP = "치장쿠폰";

    public long couponPrice() {
        return Math.max(0, plugin.getConfig().getLong("cosbox.coupon-price", 250000));
    }

    /** 판매소에 '치장 선택쿠폰' 구매 상점 만들기 (없을 때만) */
    public void setupCouponShop() {
        if (plugin.shop() == null) return;
        plugin.shop().putBuyShopIfAbsent(COUPON_SHOP, "&8치장 쿠폰 상점", List.<Object[]>of(new Object[]{coupon(1), couponPrice()}));
    }

    public void openPick(Player p) {
        if (pools.isEmpty()) load();
        if (coupons(p) <= 0) {
            // 쿠폰이 없으면 골드로 사는 곳으로
            if (plugin.shop() != null && plugin.shop().has(COUPON_SHOP)) {
                if (Net.modded(p)) modView.remove(p.getUniqueId());
                plugin.shop().open(p, COUPON_SHOP);
                tell(p, "&e치장 선택쿠폰이 없어서 쿠폰 상점을 열었어요. &7(" + String.format("%,d", couponPrice()) + "G)");
            } else tell(p, "&c치장 선택쿠폰이 없어요.");
            return;
        }
        if (Net.modded(p)) {
            modView.add(p.getUniqueId());
            sendView(p, true);
            sendList(p, "_pick", pickAll());
            Net.send(p, "cb_pickmode");
            return;
        }
        p.openInventory(new Pick(p, 0).getInventory());
    }

    private void pick(Player p, String kind, String id) {
        Reward r = find(kind, id);
        if (r == null) {
            tell(p, "&c없는 치장이에요.");
            return;
        }
        if (owns(p, r)) {
            tell(p, "&7이미 가진 치장이에요.");
            return;
        }
        if (!takeCoupon(p)) {
            tell(p, "&c치장 선택쿠폰이 없어요.");
            return;
        }
        if (!give(p, r)) {
            com.ch.play.mail.MailService.give(p, "치장 선택쿠폰", coupon(1));
            tell(p, "&c지급에 실패해서 쿠폰을 돌려드렸어요.");
            return;
        }
        String line = GCOL[r.grade] + "[" + GRADE[r.grade] + "] " + r.name;
        plugin.msg(p, "&a선택쿠폰으로 " + line + " &a을(를) 얻었어요!");
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.3f, 1.4f);
        if (Net.modded(p) && modView.contains(p.getUniqueId())) {
            Net.send(p, "cb_msg|" + c("&a" + Text.plainName(line) + " 획득!"));
            sendView(p, false);
            sendList(p, "_pick", pickAll());
        }
    }

    /** 상자 창용 고르기 (모드 없을 때) */
    final class Pick implements InventoryHolder {
        final Inventory inv;
        final int page;
        final Map<Integer, Reward> slots = new HashMap<>();

        Pick(Player p, int page) {
            List<Reward> list = new ArrayList<>();
            for (Reward r : pickAll()) if (!owns(p, r)) list.add(r);
            list.sort(Comparator.comparingInt((Reward r) -> -r.grade).thenComparing(r -> r.kind).thenComparing(r -> r.name));
            int pages = Math.max(1, (list.size() + 44) / 45);
            this.page = Math.max(0, Math.min(page, pages - 1));
            inv = Bukkit.createInventory(this, 54, Text.c("치장 선택쿠폰 (" + (this.page + 1) + "/" + pages + ")"));
            for (int i = 0; i < 45; i++) {
                int idx = this.page * 45 + i;
                if (idx >= list.size()) break;
                Reward r = list.get(idx);
                ItemStack ic = icon(r);
                ItemMeta m = ic.getItemMeta();
                List<net.kyori.adventure.text.Component> lore = m.lore() == null ? new ArrayList<>() : new ArrayList<>(m.lore());
                lore.add(Text.c("&e쉬프트+클릭으로 이걸 골라요").decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC, false));
                m.lore(lore);
                ic.setItemMeta(m);
                inv.setItem(i, ic);
                slots.put(i, r);
            }
            ItemStack glass = Text.item(Material.GRAY_STAINED_GLASS_PANE, " ", List.of());
            for (int i = 45; i < 54; i++) inv.setItem(i, glass);
            if (this.page > 0) inv.setItem(45, Text.item(Material.ARROW, "&f이전 쪽", List.of()));
            if (this.page < pages - 1) inv.setItem(53, Text.item(Material.ARROW, "&f다음 쪽", List.of()));
            inv.setItem(49, Text.item(Material.PAPER, "&e보유 쿠폰: &f" + coupons(p) + "장", List.of("&7안 가진 치장만 보여요")));
        }

        @Override
        public Inventory getInventory() { return inv; }
    }

    // ------------------------------------------------------------------ 상점 창

    final class Shop implements InventoryHolder {
        final Inventory inv;
        final Map<Integer, Box> slots = new HashMap<>();
        int couponSlot = -1;

        Shop(Player p) {
            inv = Bukkit.createInventory(this, 27, Text.c("치장 랜덤박스"));
            ItemStack glass = Text.item(Material.GRAY_STAINED_GLASS_PANE, " ", List.of());
            for (int i = 0; i < 27; i++) inv.setItem(i, glass);
            int[] at = {10, 12, 14, 16};
            int i = 0;
            for (Box b : boxes.values()) {
                if (i >= at.length) break;
                if (poolOf(b).isEmpty()) continue;
                slots.put(at[i], b);
                inv.setItem(at[i], boxIcon(p, b));
                i++;
            }
            {
                couponSlot = 4;
                inv.setItem(couponSlot, Text.item(Material.PAPER, "&e치장 선택쿠폰", List.of(
                        "&7원하는 치장을 하나 골라요 (안 가진 것만)",
                        "&7보유: &f" + coupons(p) + "장",
                        "&8골드로 살 수 있어요: " + String.format("%,d", couponPrice()) + "G &7(/치장쿠폰)",
                        "", "&e클릭 &f쿠폰 쓰기")));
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
        if (h instanceof Pick pk) {
            e.setCancelled(true);
            if (!(e.getWhoClicked() instanceof Player p)) return;
            int raw = e.getRawSlot();
            if (raw == 45 && pk.page > 0) p.openInventory(new Pick(p, pk.page - 1).getInventory());
            else if (raw == 53) p.openInventory(new Pick(p, pk.page + 1).getInventory());
            else if (pk.slots.containsKey(raw)) {
                if (!e.isShiftClick()) {
                    plugin.msg(p, "&7고르려면 &e쉬프트+클릭&7 해 주세요.");
                    return;
                }
                Reward r = pk.slots.get(raw);
                pick(p, r.kind.name(), r.id);
                if (coupons(p) > 0) p.openInventory(new Pick(p, pk.page).getInventory());
                else p.closeInventory();
            }
            return;
        }
        if (!(h instanceof Shop)) return;
        e.setCancelled(true);
        if (!(h instanceof Shop shop) || !(e.getWhoClicked() instanceof Player p)) return;
        if (e.getRawSlot() == shop.couponSlot) {
            openPick(p);
            return;
        }
        Box b = shop.slots.get(e.getRawSlot());
        if (b == null) return;
        ClickType ct = e.getClick();
        if (spinning.containsKey(p.getUniqueId())) {
            plugin.msg(p, "&7이미 박스를 여는 중이에요.");
            return;
        }
        if (poolOf(b).isEmpty()) {
            plugin.msg(p, "&c이 박스에 들어 있는 게 없어요.");
            return;
        }
        if (ct == ClickType.DROP || ct == ClickType.CONTROL_DROP) {
            if (!pay(p, b, false, 10)) return;
            play(p, b, 10);
            return;
        }
        if (ct == ClickType.RIGHT || ct == ClickType.SHIFT_RIGHT) {
            if (!pay(p, b, true, 1)) return;
            play(p, b, 1);
            return;
        }
        if (ct == ClickType.SHIFT_LEFT) {
            if (!pay(p, b, false, 1)) return;
            com.ch.play.mail.MailService.give(p, "치장 상점 구매", boxItem(b, 1));
            plugin.msg(p, "&a" + Text.plainName(b.name) + " 1개를 샀어요.");
            p.openInventory(new Shop(p).getInventory());
            return;
        }
        if (!pay(p, b, false, 1)) return;
        play(p, b, 1);
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        InventoryHolder h = e.getView().getTopInventory().getHolder();
        if (h instanceof Shop || h instanceof Pick) e.setCancelled(true);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Runnable fin = spinning.get(e.getPlayer().getUniqueId());
        if (fin != null) fin.run();
        justGot.remove(e.getPlayer().getUniqueId());
        modView.remove(e.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onUse(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        if (e.getHand() != EquipmentSlot.HAND) return;
        ItemStack it = e.getItem();
        if (it == null || !it.hasItemMeta()) return;
        if (isCoupon(it)) {
            e.setCancelled(true);
            openPick(e.getPlayer());
            return;
        }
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
        play(p, b, 1);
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
                com.ch.play.mail.MailService.give(to, "치장 랜덤박스", boxItem(b, n));
                plugin.msg(s, "&a" + to.getName() + "에게 " + Text.plainName(b.name) + " " + n + "개를 줬어요.");
            }
            case "쿠폰" -> {
                if (a.length < 2) {
                    plugin.msg(s, "&7/랜덤박스관리 쿠폰 <플레이어> [개수]");
                    return true;
                }
                Player to = Bukkit.getPlayer(a[1]);
                if (to == null) {
                    plugin.msg(s, "&c플레이어가 없어요.");
                    return true;
                }
                int n = 1;
                if (a.length >= 3) try { n = Integer.parseInt(a[2]); } catch (NumberFormatException ignored) {}
                com.ch.play.mail.MailService.give(to, "치장 선택쿠폰", coupon(n));
                plugin.msg(s, "&a" + to.getName() + "에게 치장 선택쿠폰 " + n + "장을 줬어요.");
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
                    plugin.msg(s, "&7/랜덤박스관리 목록 <title|skin|cosmetic|toolskin>");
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
                plugin.msg(s, "&e/랜덤박스관리 쿠폰 <플레이어> [개수] &7- 치장 선택쿠폰");
                plugin.msg(s, "&e/랜덤박스관리 조각 <플레이어> <개수>");
                plugin.msg(s, "&e/랜덤박스관리 목록 <title|skin|cosmetic|toolskin>");
                plugin.msg(s, "&e/랜덤박스관리 리로드");
            }
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        List<String> out = new ArrayList<>();
        if (!cmd.getName().equals("랜덤박스관리")) return out;
        if (a.length == 1) out.addAll(List.of("지급", "쿠폰", "조각", "목록", "리로드"));
        else if (a.length == 2 && (a[0].equals("지급") || a[0].equals("쿠폰") || a[0].equals("조각"))) Bukkit.getOnlinePlayers().forEach(p -> out.add(p.getName()));
        else if (a.length == 2 && a[0].equals("목록")) out.addAll(List.of("title", "skin", "cosmetic", "toolskin"));
        else if (a.length == 3 && a[0].equals("지급")) out.addAll(boxes.keySet());
        String last = a.length == 0 ? "" : a[a.length - 1];
        out.removeIf(x -> !x.startsWith(last));
        return out;
    }
}
