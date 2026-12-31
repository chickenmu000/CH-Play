package com.ch.play.station;

import com.ch.play.CHPlay;
import com.ch.play.Text;
import com.ch.play.land.Plot;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.io.File;
import java.io.IOException;
import java.util.*;

/**
 * 배고픔 설정 · 음식 값 (food.yml) + 설치된 음식통 (foodboxes.yml)
 */
public final class FoodService {

    private final CHPlay plugin;
    private final Map<Material, Double> values = new EnumMap<>(Material.class);
    /** 커스텀 음식 (ItemsAdder 등): 아이템 · 포만감 */
    public static final class Custom {
        public ItemStack item;
        public double value;

        Custom(ItemStack item, double value) {
            this.item = item;
            this.value = value;
        }
    }
    private final List<Custom> custom = new ArrayList<>();

    public Map<Material, Double> values() { return values; }
    public List<Custom> custom() { return custom; }

    /** 손에 든 아이템을 음식으로 (같은 게 있으면 값만 바꿔요). 커스텀 아이템이면 그 아이템 그대로 */
    public void put(ItemStack hand, double value) {
        ItemStack proto = hand.clone();
        proto.setAmount(1);
        boolean plain = !proto.hasItemMeta() || proto.isSimilar(new ItemStack(proto.getType()));
        if (plain) {
            values.put(proto.getType(), value);
        } else {
            for (Custom c : custom) if (c.item.isSimilar(proto)) {
                c.value = value;
                saveSettings();
                return;
            }
            custom.add(new Custom(proto, value));
        }
        saveSettings();
    }
    private final Map<String, FoodBox> boxes = new LinkedHashMap<>();
    private final NamespacedKey key;

    public double perMinute = 2;
    public double eatBelow = 60;
    /** 먹기 시작하면 이만큼 찰 때까지 계속 먹어요 */
    public double eatUntil = 80;
    /** eatFull 로 먹은 음식들 */
    public final List<ItemStack> eaten = new java.util.ArrayList<>();
    /** 조리대 요리만 펠 밥으로 */
    public boolean dishesOnly = false;
    public double otherFood = 10;
    public Material block = Material.BARREL;
    public int perPlot = 4;
    /** 모양: ItemsAdder 가구 (ia:네임스페이스:아이디). 비어 있으면 블록 */
    public String model = "";
    private boolean dirty;

    public FoodService(CHPlay plugin) {
        this.plugin = plugin;
        this.key = new NamespacedKey(plugin, "foodbox");
    }

    public Collection<FoodBox> all() { return boxes.values(); }
    public FoodBox at(Block b) { return b == null ? null : boxes.get(FoodBox.key(b)); }

    /** 음식 하나로 차는 배고픔 (0 = 음식 아님) */
    /** 음식 하나가 채워주는 배고픔 배율 (낮을수록 많이 먹어요) */
    public double valueMul = 0.5;

    public double value(ItemStack it) {
        return rawValue(it) * valueMul;
    }

    /** 펠은 황금 밀만 먹어요 (food.yml golden-wheat-only) */
    public boolean goldenOnly = true;
    /** 황금 밀 하나로 차는 배고픔 (food-value 배율 적용 전) */
    public double goldenValue = 20;

    private double rawValue(ItemStack it) {
        if (it == null || it.getType().isAir()) return 0;
        if ("golden_wheat".equals(Materials.idOf(it))) return goldenValue;
        if (goldenOnly) return 0;
        double dish = plugin.cooking() == null ? 0 : plugin.cooking().hungerOf(it);
        if (dish > 0) return dish;
        int ft = Materials.feedTier(it);
        if (ft > 0) return Materials.FEED_HUNGER[ft]; // 예전에 받은 펠먹이는 그대로 먹을 수 있어요
        // 펠 밥은 조리대 요리만 (food.yml 의 dishes-only: false 면 예전처럼 다른 음식도)
        if (dishesOnly) return 0;
        for (Custom c : custom) if (c.item.isSimilar(it)) return c.value;
        Double v = values.get(it.getType());
        if (v != null) return v;
        return it.getType().isEdible() ? otherFood : 0;
    }

    // ------------------------------------------------------------------ 아이템

    public ItemStack item(int amount) {
        ItemStack it = Text.item(block, "&6음식통", List.of(
                "&7펠이 배고프면 여기서 알아서 먹어요.",
                "&7같은 땅의 작업장 펠 모두가 써요.",
                "",
                "&e내 땅 안에 설치하고 우클릭해서 음식을 넣으세요."));
        ItemMeta meta = it.getItemMeta();
        meta.getPersistentDataContainer().set(key, PersistentDataType.BYTE, (byte) 1);
        it.setItemMeta(meta);
        if (com.ch.play.IA.isIa(model)) com.ch.play.IA.skin(it, com.ch.play.IA.id(model));
        it.setAmount(Math.max(1, Math.min(it.getMaxStackSize(), amount)));
        return it;
    }

    public boolean isItem(ItemStack it) {
        return it != null && it.hasItemMeta() && it.getItemMeta().getPersistentDataContainer().has(key, PersistentDataType.BYTE);
    }

    // ------------------------------------------------------------------ 설치 · 철거

    public int countIn(Plot plot) {
        int n = 0;
        for (FoodBox b : boxes.values()) if (plot.world.equals(b.world) && plot.contains(b.x, b.z)) n++;
        return n;
    }

    public FoodBox place(Block b, Player p) {
        FoodBox box = new FoodBox(b.getWorld().getName(), b.getX(), b.getY(), b.getZ(), p.getUniqueId());
        boxes.put(box.key, box);
        if (com.ch.play.IA.isIa(model) && com.ch.play.IA.available()) {
            b.setType(Material.BARRIER);
            org.bukkit.entity.Entity f = com.ch.play.IA.spawn(com.ch.play.IA.id(model), com.ch.play.Facing.at(b));
            if (f != null) f.getPersistentDataContainer().set(modelKey(), PersistentDataType.STRING, box.key);
        }
        save();
        return box;
    }

    private NamespacedKey modelKey;

    private NamespacedKey modelKey() {
        if (modelKey == null) modelKey = new NamespacedKey(plugin, "foodbox_model");
        return modelKey;
    }

    /** 음식통 가구면 그 음식통 */
    public FoodBox boxOf(org.bukkit.entity.Entity e) {
        if (e == null) return null;
        String k = e.getPersistentDataContainer().get(modelKey(), PersistentDataType.STRING);
        return k == null ? null : boxes.get(k);
    }

    public boolean hasModel(FoodBox box) {
        var c = box.center();
        return c != null && c.getBlock().getType() == Material.BARRIER;
    }

    /** 음식통 자리의 가구 치우기 */
    private void purge(FoodBox box) {
        var c = box.center();
        if (c == null || !c.getWorld().isChunkLoaded(box.x >> 4, box.z >> 4)) return;
        for (org.bukkit.entity.Entity e : c.getWorld().getNearbyEntities(c, 1, 1.5, 1)) {
            if (box.key.equals(e.getPersistentDataContainer().get(modelKey(), PersistentDataType.STRING))) {
                if (com.ch.play.IA.available()) com.ch.play.IA.remove(e);
                else e.remove();
            }
        }
        if (c.getBlock().getType() == Material.BARRIER) c.getBlock().setType(Material.AIR);
    }

    public void remove(FoodBox box, boolean drop) {
        boxes.remove(box.key);
        purge(box);
        for (var v : new ArrayList<>(box.getInventory().getViewers())) v.closeInventory();
        var c = box.center();
        if (drop && c != null) {
            c.getWorld().dropItemNaturally(c, item(1));
            for (ItemStack it : box.getInventory().getContents()) if (it != null && !it.getType().isAir()) c.getWorld().dropItemNaturally(c, it);
        }
        box.getInventory().clear();
        save();
    }

    /** 땅이 없어진 음식통 치우기 */
    public void cleanup() {
        for (FoodBox b : new ArrayList<>(boxes.values())) {
            Plot plot = plugin.plots().at(b.world, b.x, b.z);
            if (plot == null || !plot.owned() || !plot.member(b.owner)) remove(b, true);
        }
    }

    /** 이 땅의 음식통에서 음식 하나를 먹어요. 찬 배고픔 (없으면 0) */
    /** 마지막으로 먹은 음식 (요리 효과용, 못 먹었으면 null) */
    public ItemStack lastEaten;
    /** 마지막으로 먹은 음식통 위치 */
    public org.bukkit.Location lastBox;

    public double eat(Plot plot) {
        return eat(plot, 1);
    }

    /** 먹이 등급: 펠먹이는 그 등급, 요리는 4 (최고급), 다른 음식은 1 (하급) */
    public int tierOf(ItemStack it) {
        int ft = Materials.feedTier(it);
        if (ft > 0) return ft;
        if (plugin.cooking() != null && plugin.cooking().dishOf(it) != null) return 4;
        return value(it) > 0 ? 1 : 0;
    }

    /** minTier 등급 이상 먹이 중 가장 낮은 걸 하나 먹어요 (좋은 먹이는 아껴요) */
    public double eat(Plot plot, int minTier) {
        lastEaten = null;
        lastBox = null;
        FoodBox bestBox = null;
        int bestSlot = -1, bestTier = 99;
        for (FoodBox b : boxes.values()) {
            if (!plot.world.equals(b.world) || !plot.contains(b.x, b.z)) continue;
            ItemStack[] items = b.getInventory().getContents();
            for (int i = 0; i < items.length; i++) {
                if (value(items[i]) <= 0) continue;
                int t = tierOf(items[i]);
                if (t < minTier || t >= bestTier) continue;
                bestTier = t;
                bestBox = b;
                bestSlot = i;
            }
        }
        if (bestBox == null) return 0;
        ItemStack it = bestBox.getInventory().getItem(bestSlot);
        double v = value(it);
        lastEaten = it.clone();
        lastBox = bestBox.center();
        lastEaten.setAmount(1);
        it.setAmount(it.getAmount() - 1);
        bestBox.getInventory().setItem(bestSlot, it.getAmount() <= 0 ? null : it);
        dirty = true;
        return v;
    }

    /** 배고픔 h 가 target 이 될 때까지 계속 먹어요. 찬 양 (먹은 음식은 eaten, 음식통은 lastBox) */
    public double eatFull(Plot plot, double h, double target, int minTier) {
        eaten.clear();
        double got = 0;
        org.bukkit.Location first = null;
        for (int i = 0; i < 64 && h + got < target; i++) {
            double v = eat(plot, minTier);
            if (v <= 0 || lastEaten == null) break;
            got += v;
            eaten.add(lastEaten);
            if (first == null) first = lastBox;
        }
        lastBox = first;
        return got;
    }

    /** 이 땅에서 가장 가까운 음식통 (없으면 null) */
    public org.bukkit.Location nearestBox(Plot plot, org.bukkit.Location from) {
        org.bukkit.Location best = null;
        double bd = Double.MAX_VALUE;
        for (FoodBox b : boxes.values()) {
            if (!plot.world.equals(b.world) || !plot.contains(b.x, b.z)) continue;
            org.bukkit.Location c = b.center();
            if (c == null || c.getWorld() != from.getWorld()) continue;
            double d = c.distanceSquared(from);
            if (d < bd) { bd = d; best = c; }
        }
        return best;
    }

    // ------------------------------------------------------------------ 음식통 위 표시

    private final Map<String, org.bukkit.entity.TextDisplay> labels = new HashMap<>();
    private final Map<String, String> labelText = new HashMap<>();

    private org.bukkit.NamespacedKey labelKey() {
        return new org.bukkit.NamespacedKey(plugin, "foodbox_label");
    }

    private boolean isLabel(org.bukkit.entity.Entity e) {
        if (!(e instanceof org.bukkit.entity.TextDisplay td)) return false;
        if (td.getPersistentDataContainer().has(labelKey())) return true;
        // 예전 버전에서 남은 글씨
        String plain = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(td.text());
        return plain.startsWith("음식통");
    }

    /** 음식통 글씨를 모두 지워요 (플러그인 끌 때) */
    public void removeLabels() {
        for (org.bukkit.entity.TextDisplay td : labels.values()) if (td.isValid()) td.remove();
        labels.clear();
        labelText.clear();
        sweepAll();
    }

    /** 음식통 위에 남아 있는 글씨 치우기 */
    private void sweep(FoodBox b) {
        org.bukkit.World w = Bukkit.getWorld(b.world);
        if (w == null || !w.isChunkLoaded(b.x >> 4, b.z >> 4)) return;
        org.bukkit.Location c = new org.bukkit.Location(w, b.x + 0.5, b.y + 1.5, b.z + 0.5);
        for (org.bukkit.entity.Entity e : w.getNearbyEntities(c, 1, 2, 1)) {
            if (e == labels.get(b.key)) continue;
            if (isLabel(e)) e.remove();
        }
    }

    private int sweepTimer;

    /** 어디든 남아 있는 (지금 쓰지 않는) 음식통 글씨를 지워요 */
    public void sweepAll() {
        java.util.Set<org.bukkit.entity.Entity> mine = new java.util.HashSet<>(labels.values());
        for (org.bukkit.World w : Bukkit.getWorlds())
            for (org.bukkit.entity.TextDisplay td : w.getEntitiesByClass(org.bukkit.entity.TextDisplay.class))
                if (!mine.contains(td) && isLabel(td)) td.remove();
    }

    /** 음식통 위에 들어 있는 음식을 띄워요 (1초마다) */
    public void updateLabels() {
        if (sweepTimer++ % 5 == 0) sweepAll();
        boolean on = plugin.getConfig().getBoolean("station.foodbox-label", true);
        double height = plugin.getConfig().getDouble("station.foodbox-label-height", 1.3);
        labels.entrySet().removeIf(e -> {
            if (on && boxes.containsKey(e.getKey())) return false;
            if (e.getValue().isValid()) e.getValue().remove();
            labelText.remove(e.getKey());
            return true;
        });
        if (!on) return;
        for (FoodBox b : boxes.values()) {
            org.bukkit.World w = Bukkit.getWorld(b.world);
            if (w == null || !w.isChunkLoaded(b.x >> 4, b.z >> 4)) continue;
            java.util.LinkedHashMap<String, Integer> count = new java.util.LinkedHashMap<>();
            for (ItemStack it : b.getInventory().getContents()) {
                if (it == null || it.getType().isAir()) continue;
                count.merge(com.ch.play.Ko.name(it), it.getAmount(), Integer::sum);
            }
            StringBuilder sb = new StringBuilder("&6음식통");
            if (count.isEmpty()) sb.append("\n&7비어 있어요");
            int shown = 0;
            for (Map.Entry<String, Integer> e : count.entrySet()) {
                if (shown++ >= 6) {
                    sb.append("\n&7외 ").append(count.size() - 6).append("종");
                    break;
                }
                sb.append("\n&f").append(e.getKey()).append(" &7×").append(e.getValue());
            }
            String text = sb.toString();
            org.bukkit.entity.TextDisplay td = labels.get(b.key);
            if (td == null || !td.isValid()) {
                labels.remove(b.key);
                sweep(b);
                org.bukkit.Location at = new org.bukkit.Location(w, b.x + 0.5, b.y + height, b.z + 0.5);
                td = w.spawn(at, org.bukkit.entity.TextDisplay.class, d -> {
                    d.setPersistent(false);
                    d.setBillboard(org.bukkit.entity.Display.Billboard.CENTER);
                    d.setAlignment(org.bukkit.entity.TextDisplay.TextAlignment.CENTER);
                    d.setViewRange(0.3f);
                    d.getPersistentDataContainer().set(labelKey(), org.bukkit.persistence.PersistentDataType.BYTE, (byte) 1);
                });
                labels.put(b.key, td);
                labelText.remove(b.key);
            }
            if (!text.equals(labelText.get(b.key))) {
                td.text(com.ch.play.Text.c(text));
                labelText.put(b.key, text);
            }
        }
    }

    /** 이 펠이 먹을 수 있는 가장 낮은 먹이 등급 (펠 희귀도 + 레벨) */
    public int needTier(com.ch.play.pal.PalType pt, com.ch.play.pal.OwnedPal op) {
        var c = plugin.getConfig();
        // 펠먹이 등급 제도는 껐어요 (요리면 무엇이든 먹어요). 다시 켜려면 config.yml feed.tiers: true
        if (!c.getBoolean("feed.tiers", false)) return 1;
        int rarity = pt == null ? 1 : pt.rarity;
        int base = c.getInt("feed.rarity-tier." + rarity, switch (rarity) {
            case 1, 2 -> 1;
            case 3, 4 -> 2;
            case 5 -> 3;
            default -> 4;
        });
        int lv = op == null ? 1 : op.level;
        for (int step : c.getIntegerList("feed.level-steps").isEmpty() ? List.of(20, 40) : c.getIntegerList("feed.level-steps"))
            if (lv >= step) base++;
        return Math.max(1, Math.min(4, base));
    }

    /** 먹성: 희귀도 · 레벨이 높을수록 배고픔이 빨리 줄어요 (config.yml feed.appetite) */
    public double appetite(com.ch.play.pal.PalType pt, com.ch.play.pal.OwnedPal op) {
        var c = plugin.getConfig();
        int rarity = pt == null ? 1 : pt.rarity;
        double base = c.getDouble("feed.appetite.rarity." + rarity, switch (rarity) {
            case 1 -> 1.0;
            case 2 -> 1.2;
            case 3 -> 1.5;
            case 4 -> 1.8;
            case 5 -> 2.2;
            default -> 2.6;
        });
        int lv = op == null ? 1 : op.level;
        double per = c.getDouble("feed.appetite.per-level", 1.0);
        double max = c.getDouble("feed.appetite.level-max", 100);
        return base * (1 + Math.min(max, Math.max(0, lv - 1) * per) / 100.0);
    }

    public void markDirty() { dirty = true; }

    public void saveIfDirty() {
        if (dirty) save();
    }

    // ------------------------------------------------------------------ 불러오기 · 저장

    public void load() {
        File f = new File(plugin.getDataFolder(), "food.yml");
        if (!f.exists()) writeDefaults(f);
        YamlConfiguration y = YamlConfiguration.loadConfiguration(f);
        // 펠이 밥을 더 많이 먹게 (v2): 예전 기본값 그대로면 바꿔요 (직접 바꾼 값은 그대로)
        if (!y.getBoolean("_appetite-v2", false)) {
            if (y.getDouble("hunger.per-minute", 2) == 2) y.set("hunger.per-minute", 4.0);
            if (y.getDouble("hunger.food-value", 0.5) == 0.5) y.set("hunger.food-value", 0.4);
            y.set("_appetite-v2", true);
            try {
                y.save(f);
            } catch (java.io.IOException ex) {
                plugin.getLogger().warning("food.yml 저장 실패: " + ex.getMessage());
            }
        }
        perMinute = Math.max(0, y.getDouble("hunger.per-minute", 4));
        eatBelow = Math.max(0, Math.min(100, y.getDouble("hunger.eat-below", 60)));
        eatUntil = Math.max(eatBelow, Math.min(100, y.getDouble("hunger.eat-until", 80)));
        valueMul = Math.max(0.05, y.getDouble("hunger.food-value", 0.4));
        otherFood = Math.max(0, y.getDouble("other-food", 10));
        Material m = Material.matchMaterial(y.getString("box.block", "BARREL"));
        block = m != null && m.isBlock() ? m : Material.BARREL;
        perPlot = y.getInt("box.per-plot", 4);
        dishesOnly = y.getBoolean("dishes-only", false);
        goldenOnly = y.getBoolean("golden-wheat-only", true);
        goldenValue = Math.max(0, y.getDouble("golden-wheat-value", 20));
        model = y.getString("box.model", "");
        values.clear();
        ConfigurationSection fs = y.getConfigurationSection("food");
        if (fs != null) for (String k : fs.getKeys(false)) {
            Material fm = Material.matchMaterial(k);
            if (fm != null) values.put(fm, fs.getDouble(k));
        }
        custom.clear();
        ConfigurationSection cs = y.getConfigurationSection("custom");
        if (cs != null) for (String k : cs.getKeys(false)) {
            ItemStack ci = cs.getItemStack(k + ".item");
            if (ci != null && !ci.getType().isAir()) custom.add(new Custom(ci, cs.getDouble(k + ".value", 10)));
        }

        boxes.clear();
        YamlConfiguration by = YamlConfiguration.loadConfiguration(new File(plugin.getDataFolder(), "foodboxes.yml"));
        ConfigurationSection root = by.getConfigurationSection("boxes");
        if (root == null) return;
        for (String k : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(k);
            if (s == null) continue;
            try {
                FoodBox b = new FoodBox(s.getString("world", ""), s.getInt("x"), s.getInt("y"), s.getInt("z"), UUID.fromString(s.getString("owner", "")));
                for (int i = 0; i < 9; i++) b.getInventory().setItem(i, s.getItemStack("items." + i));
                boxes.put(b.key, b);
            } catch (IllegalArgumentException e) {
                plugin.getLogger().warning("음식통 불러오기 실패: " + k);
            }
        }
    }

    public void save() {
        dirty = false;
        YamlConfiguration y = new YamlConfiguration();
        int n = 0;
        for (FoodBox b : boxes.values()) {
            String p = "boxes." + (n++) + ".";
            y.set(p + "world", b.world);
            y.set(p + "x", b.x);
            y.set(p + "y", b.y);
            y.set(p + "z", b.z);
            y.set(p + "owner", b.owner.toString());
            for (int i = 0; i < 9; i++) {
                ItemStack it = b.getInventory().getItem(i);
                if (it != null && !it.getType().isAir()) y.set(p + "items." + i, it);
            }
        }
        try {
            plugin.getDataFolder().mkdirs();
            y.save(new File(plugin.getDataFolder(), "foodboxes.yml"));
        } catch (IOException e) {
            plugin.getLogger().warning("foodboxes.yml 저장 실패: " + e.getMessage());
        }
    }

    /** GUI 에서 바꾼 설정을 food.yml 에 저장 */
    public void saveSettings() {
        YamlConfiguration y = new YamlConfiguration();
        y.options().setHeader(List.of("펠 배고픔 · 음식 설정 (100 = 배부름, 0 = 배고파서 쉬어요)", "/작업장관리 → 음식 설정 에서 바꿀 수 있어요"));
        y.set("hunger.per-minute", perMinute);
        y.set("hunger.eat-below", eatBelow);
        y.set("hunger.eat-until", eatUntil);
        y.set("hunger.food-value", valueMul);
        y.set("golden-wheat-only", goldenOnly);
        y.set("golden-wheat-value", goldenValue);
        y.set("box.block", block.name());
        y.set("box.per-plot", perPlot);
        y.set("box.model", model);
        for (Map.Entry<Material, Double> e : values.entrySet()) y.set("food." + e.getKey().name(), e.getValue());
        for (int i = 0; i < custom.size(); i++) {
            y.set("custom." + i + ".item", custom.get(i).item);
            y.set("custom." + i + ".value", custom.get(i).value);
        }
        y.set("other-food", otherFood);
        try {
            plugin.getDataFolder().mkdirs();
            y.save(new File(plugin.getDataFolder(), "food.yml"));
        } catch (IOException e) {
            plugin.getLogger().warning("food.yml 저장 실패: " + e.getMessage());
        }
    }

    private void writeDefaults(File f) {
        String text = """
                # 펠 배고픔 · 음식 설정 (100 = 배부름, 0 = 배고파서 쉬어요)

                # 펠은 황금 밀만 먹어요 (false = 아래 음식 · 요리도)
                golden-wheat-only: true
                # 황금 밀 하나로 차는 배고픔
                golden-wheat-value: 20

                # 펠 밥은 조리대 요리만 (false = 아래 음식들도)
                dishes-only: false

                hunger:
                  # 일할 때 1분에 줄어드는 배고픔 (근처에 아무도 없어도 그대로)
                  per-minute: 4
                  # 이 아래로 떨어지면 같은 땅의 음식통에서 하나씩 먹어요
                  eat-below: 60
                  # 먹기 시작하면 이만큼 찰 때까지 계속 먹어요
                  eat-until: 80

                box:
                  # 음식통 블록
                  block: BARREL
                  # 땅 하나에 설치할 수 있는 음식통 수 (0 = 제한 없음)
                  per-plot: 4

                # 음식 하나로 차는 배고픔 (아이템 이름: 값)
                food:
                  SWEET_BERRIES: 8
                  GLOW_BERRIES: 8
                  APPLE: 15
                  CARROT: 10
                  POTATO: 6
                  BEETROOT: 8
                  MELON_SLICE: 8
                  COOKIE: 10
                  BREAD: 30
                  BAKED_POTATO: 25
                  COOKED_COD: 25
                  COOKED_SALMON: 30
                  COOKED_CHICKEN: 35
                  COOKED_PORKCHOP: 50
                  COOKED_BEEF: 50
                  COOKED_MUTTON: 40
                  PUMPKIN_PIE: 40
                  GOLDEN_CARROT: 60

                # 위에 없는 먹을 수 있는 아이템
                other-food: 10
                """;
        try {
            plugin.getDataFolder().mkdirs();
            java.nio.file.Files.writeString(f.toPath(), text);
        } catch (IOException e) {
            plugin.getLogger().warning("food.yml 만들기 실패: " + e.getMessage());
        }
    }
}
