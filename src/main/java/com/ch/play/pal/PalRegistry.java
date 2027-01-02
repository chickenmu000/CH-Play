package com.ch.play.pal;

import com.ch.play.CHPlay;
import com.ch.play.Text;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.io.File;
import java.io.IOException;
import java.util.*;

/** 펠 종류(pals.yml) + 스피어(spheres.yml) */
public final class PalRegistry {

    /** 스피어: 아이템 모양 + 포획 배율 */
    public static final class Sphere {
        public final String id;
        public ItemStack item;
        public double power;
        /** 스피어 등급 1~5: 펠의 필요 등급 이상이어야 잡을 수 있어요 */
        public int tier = 1;

        Sphere(String id, ItemStack item, double power) {
            this.id = id;
            this.item = item;
            this.power = power;
        }

        Sphere(String id, ItemStack item, double power, int tier) {
            this(id, item, power);
            this.tier = Math.max(1, tier);
        }
    }

    private final CHPlay plugin;
    private final Map<String, PalType> types = new LinkedHashMap<>();
    private final Map<String, Sphere> spheres = new LinkedHashMap<>();
    private final NamespacedKey sphereKey;

    public PalRegistry(CHPlay plugin) {
        this.plugin = plugin;
        this.sphereKey = new NamespacedKey(plugin, "sphere");
    }

    public Map<String, PalType> types() { return types; }
    public Map<String, Sphere> spheres() { return spheres; }
    public PalType type(String id) { return id == null ? null : types.get(id); }

    public PalType byMob(String mythic) {
        if (mythic == null) return null;
        for (PalType t : types.values()) for (String m : t.mobs()) if (m.equalsIgnoreCase(mythic)) return t;
        return null;
    }

    /** 일하는 펠 몹인지 (야생으로 치지 않아요) */
    public boolean isWorkMob(String mythic) {
        if (mythic == null) return false;
        for (PalType t : types.values()) if (!t.workMob.isEmpty() && t.workMob.equalsIgnoreCase(mythic)) return true;
        return false;
    }

    // ------------------------------------------------------------------ 스피어

    public ItemStack sphereItem(Sphere s, int amount) {
        ItemStack it = s.item.clone();
        ItemMeta meta = it.getItemMeta();
        meta.getPersistentDataContainer().set(sphereKey, PersistentDataType.STRING, s.id);
        it.setItemMeta(meta);
        it.setAmount(Math.max(1, Math.min(it.getMaxStackSize(), amount)));
        return it;
    }

    /** 스피어 모양(아이콘)만 바꾸기: 손에 든 아이템의 생김새 + 원래 이름 · 설명 */
    public void setSphereLook(Sphere s, ItemStack look) {
        ItemStack it = look.clone();
        it.setAmount(1);
        ItemMeta old = s.item.getItemMeta();
        ItemMeta meta = it.getItemMeta();
        if (old != null && meta != null) {
            if (old.hasDisplayName()) meta.displayName(old.displayName());
            if (old.hasLore()) meta.lore(old.lore());
            meta.getPersistentDataContainer().remove(sphereKey);
            it.setItemMeta(meta);
        }
        s.item = it;
        saveSpheres();
        for (org.bukkit.entity.Player p : org.bukkit.Bukkit.getOnlinePlayers()) refresh(p);
    }

    /** 가방 속 스피어를 지금 모양으로 바꾸기 (개수 그대로) */
    public void refresh(org.bukkit.entity.Player p) {
        ItemStack[] inv = p.getInventory().getContents();
        for (int i = 0; i < inv.length; i++) {
            Sphere s = sphereOf(inv[i]);
            if (s == null) continue;
            ItemStack now = sphereItem(s, inv[i].getAmount());
            if (!now.isSimilar(inv[i])) p.getInventory().setItem(i, now);
        }
    }

    public Sphere sphereOf(ItemStack it) {
        if (it == null || it.getType().isAir() || !it.hasItemMeta()) return null;
        String id = it.getItemMeta().getPersistentDataContainer().get(sphereKey, PersistentDataType.STRING);
        return id == null ? null : spheres.get(id);
    }

    // ------------------------------------------------------------------ 저장

    private boolean ranchV2;

    /** 목장 생산품 아이템 (ch: 참조면 CH 재료 · 스피어) */
    public ItemStack ranchItem(PalType.RanchDrop d) {
        if (d.ref() == null) return d.item().clone();
        return switch (d.ref()) {
            case "tough_leather" -> com.ch.play.station.Materials.toughLeather(1);
            case "fiber" -> com.ch.play.station.Materials.fiber(1);
            case "sphere" -> {
                Sphere best = null;
                for (Sphere s : spheres.values()) if (best == null || s.tier < best.tier || (s.tier == best.tier && s.power < best.power)) best = s;
                yield best == null ? null : sphereItem(best, 1);
            }
            default -> null;
        };
    }

    public void load() {
        types.clear();
        File v2 = new File(plugin.getDataFolder(), ".ranch-v2");
        ranchV2 = v2.exists();
        YamlConfiguration y = YamlConfiguration.loadConfiguration(new File(plugin.getDataFolder(), "pals.yml"));
        for (String id : y.getKeys(false)) {
            ConfigurationSection s = y.getConfigurationSection(id);
            if (s == null) continue;
            PalType t = new PalType(id);
            t.name = s.getString("name", t.name);
            t.mob = s.getString("mob", "");
            t.workMob = s.getString("work-mob", "");
            t.capture = s.getDouble("capture", 20);
            t.grade = s.getInt("grade", 0);
            t.rarity = Math.max(1, Math.min(6, s.getInt("rarity", 1)));
            t.description = s.getString("description", "");
            t.mount = s.getBoolean("mount", false);
            t.mountMob = s.getString("mount-mob", "");
            t.seatHeight = s.getDouble("seat-height", 1.2);
            t.icon = s.getItemStack("icon");
            ConfigurationSection ws = s.getConfigurationSection("works");
            if (ws != null) {
                for (String k : ws.getKeys(false)) {
                    WorkType w = WorkType.parse(k);
                    if (w != null) t.works.put(w, Math.max(1, Math.min(10, ws.getInt(k))));
                }
            }
            if (s.contains("ranch") && ranchV2) {
                for (String r0 : s.getStringList("ranch")) {
                    String ref = null;
                    String r = r0;
                    if (r.startsWith("ch:")) {
                        String[] q = r.split(":", 3);
                        ref = q[1].trim();
                        r = "LEATHER" + (q.length > 2 ? ":" + q[2] : "");
                    }
                    String[] a = r.split(":");
                    Material m = Material.matchMaterial(a[0].trim());
                    if (m == null) continue;
                    int min = 1, max = 1;
                    if (a.length > 1) {
                        String[] mm = a[1].split("-");
                        try {
                            min = Integer.parseInt(mm[0].trim());
                            max = mm.length > 1 ? Integer.parseInt(mm[1].trim()) : min;
                        } catch (NumberFormatException ignored) { }
                    }
                    double ch = 100;
                    try { if (a.length > 2) ch = Double.parseDouble(a[2].trim()); } catch (NumberFormatException ignored) { }
                    t.ranch.add(new PalType.RanchDrop(new ItemStack(m, Math.max(1, min)), Math.max(min, max), ch, ref));
                }
                ConfigurationSection rc = s.getConfigurationSection("ranch-custom");
                if (rc != null) for (String k : rc.getKeys(false)) {
                    ItemStack it = rc.getItemStack(k + ".item");
                    if (it != null && !it.getType().isAir())
                        t.ranch.add(new PalType.RanchDrop(it, Math.max(it.getAmount(), rc.getInt(k + ".max", it.getAmount())), rc.getDouble(k + ".chance", 100)));
                }
            } else {
                RanchDefaults.apply(t);
            }
            types.put(id, t);
        }
        ensureTraining();
        ensureCubees();
        // 한 달 밸런스: 에픽 포획 ×1.25 · 전설 ×1.5 (한 번만, 큐비는 위에서 새 값)
        File capFlag = new File(plugin.getDataFolder(), ".pals-capture-v2");
        if (!capFlag.exists()) {
            for (PalType t : types.values()) {
                // 큐비는 예전 기본값(전설 4 · 에픽 8)일 때만 (새로 넣은 큐비는 이미 새 값)
                if (t.id.startsWith("cubee_") && !(t.rarity == 6 && t.capture == 4.0) && !(t.rarity == 5 && t.capture == 8.0)) continue;
                if (t.rarity == 6) t.capture = Math.round(t.capture * 1.5 * 10) / 10.0;
                else if (t.rarity == 5) t.capture = Math.round(t.capture * 1.25 * 10) / 10.0;
            }
            saveTypes();
            try {
                capFlag.createNewFile();
            } catch (java.io.IOException ignored) {
            }
        }
        if (!ranchV2) {
            ranchV2 = true;
            saveTypes();
            try {
                v2.getParentFile().mkdirs();
                v2.createNewFile();
            } catch (IOException ignored) {
            }
        }
        spheres.clear();
        YamlConfiguration sy = YamlConfiguration.loadConfiguration(new File(plugin.getDataFolder(), "spheres.yml"));
        for (String id : sy.getKeys(false)) {
            ItemStack it = sy.getItemStack(id + ".item");
            if (it == null) continue;
            spheres.put(id, new Sphere(id, it, sy.getDouble(id + ".power", 1), sy.getInt(id + ".tier", defaultTier(id))));
        }
        // 기본 스피어 5종 (없는 것만 만들어요, 모양·배율은 관리 GUI 에서 바꿀 수 있어요)
        boolean added = false;
        String[][] defs = {
                {"펠스피어", "&f펠 스피어", "1"},
                {"단단한펠스피어", "&a단단한 펠 스피어", "1.5"},
                {"묵직한펠스피어", "&b묵직한 펠 스피어", "2"},
                {"대담한펠스피어", "&d대담한 펠 스피어", "3"},
                {"황홀한펠스피어", "&6황홀한 펠 스피어", "4"}};
        Sphere old = spheres.remove("기본"); // 1.1.0 의 기본 스피어 -> 펠 스피어
        if (old != null && !spheres.containsKey("펠스피어")) {
            spheres.put("펠스피어", new Sphere("펠스피어", old.item, old.power));
            added = true;
        }
        for (String[] d : defs) {
            if (spheres.containsKey(d[0])) continue;
            double power = Double.parseDouble(d[2]);
            ItemStack it = Text.item(Material.SNOWBALL, d[1], List.of("&7야생 펠을 잡는 스피어",
                    "&7등급 &f" + defaultTier(d[0]) + " &7· 포획 확률 &f×" + d[2], "",
                    "&e펠을 보고 Q 꾹: 포획 확률 보기", "&eQ 한 번 더: 던지기 &7/ 우클릭: 취소"));
            spheres.put(d[0], new Sphere(d[0], it, power, defaultTier(d[0])));
            added = true;
        }
        if (added) saveSpheres();
    }

    /** 기본 스피어 등급 (펠 1 · 단단한 2 · 묵직한 3 · 대담한 4 · 황홀한 5) */
    public static int defaultTier(String id) {
        return switch (id) {
            case "단단한펠스피어" -> 2;
            case "묵직한펠스피어" -> 3;
            case "대담한펠스피어" -> 4;
            case "황홀한펠스피어" -> 5;
            default -> 1;
        };
    }

    /** 이 등급 이상 스피어 중 가장 낮은 것의 이름 (안내용) */
    public String sphereNameForTier(int tier) {
        Sphere best = null;
        for (Sphere s : spheres.values()) {
            if (s.tier >= tier && (best == null || s.tier < best.tier)) best = s;
        }
        if (best == null) return "등급 " + tier + " 스피어";
        return com.ch.play.Text.plainName(best.item.hasItemMeta() && best.item.getItemMeta().hasDisplayName()
                ? net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer.legacyAmpersand().serialize(best.item.getItemMeta().displayName())
                : best.id);
    }

    /** 잡을 때 정하는 탑승 속도 1~100 (희귀도마다 하한선) */
    public int rollSpeed(PalType t) {
        java.util.List<Integer> floors = plugin.getConfig().getIntegerList("mount.speed-floor");
        if (floors.size() < 6) floors = java.util.List.of(10, 20, 35, 50, 65, 80);
        int r = t == null ? 1 : Math.max(1, Math.min(6, t.rarity));
        int min = Math.max(1, Math.min(100, floors.get(r - 1)));
        return min + java.util.concurrent.ThreadLocalRandom.current().nextInt(101 - min);
    }

    /** 가이드용 연습 펠 (훈련장에서만 나와요) : 없으면 다람이를 바탕으로 만들어요 */
    private void ensureTraining() {
        PalType old = types.get("training_squirrel");
        if (old != null && (old.capture == 60 || old.capture == 120)) {
            old.capture = 360;
            saveTypes();
        }
        // 연습 다람이: 모든 작업 1레벨 (초반에 쓸 펠)
        if (old != null && old.works.size() < WorkType.values().length) {
            for (WorkType w : WorkType.values()) old.works.putIfAbsent(w, 1);
            saveTypes();
        }
        if (types.containsKey("training_squirrel") || new File(plugin.getDataFolder(), ".training-pal-removed").exists()) return;
        PalType base = types.get("squirrel");
        PalType t = new PalType("training_squirrel");
        t.name = "&e연습 다람이";
        t.mob = "ch_training_squirrel";
        t.workMob = base != null && !base.workMob.isEmpty() ? base.workMob : "nm_squirrel_brown";
        t.capture = 360;
        t.grade = 1;
        t.rarity = 1;
        t.description = "훈련장에서 포획을 연습하는 꼬마 다람쥐";
        t.icon = base != null && base.icon != null ? base.icon.clone() : null;
        for (WorkType w : WorkType.values()) t.works.put(w, 1);
        RanchDefaults.apply(t);
        types.put(t.id, t);
        saveTypes();
        plugin.getLogger().info("연습용 펠 '연습 다람이' (training_squirrel) 를 추가했어요.");
    }

    /** 큐비 마법 · 흑마법 펠 8종: (id, 이름, 희귀도, 포획률, 설명, 작업...) */
    private static final Object[][] CUBEES = {
            {"forest_keeper", "&b숲지기", 3, 22.0, "숲을 돌보는 작은 정령", "벌목", 4, "농사", 3},
            {"ebony_cat", "&b흑묘", 3, 22.0, "밤에만 물고기를 잡는 검은 고양이", "낚시", 4, "채집", 3},
            {"arctic_witch", "&9얼음 마녀", 4, 15.0, "얼음 구멍 낚시와 물약 만들기", "낚시", 6, "제작", 4},
            {"meowgician", "&9냥법사", 4, 15.0, "마법 지팡이로 뚝딱뚝딱", "제작", 6, "채집", 4},
            {"skelly_warlock", "&9해골 술사", 4, 15.0, "해골 졸개를 부려 광석을 캐요", "채광", 6, "제작", 4},
            {"wishing_teddy", "&d소원 곰돌이", 5, 10.0, "소원을 들어주는 곰 인형", "채집", 7, "농사", 6, "제작", 4},
            {"gothic_hag", "&d늪지 마녀", 5, 10.0, "수상한 늪의 약초 농사꾼", "농사", 7, "제작", 6, "채집", 4},
            {"soul_weaver", "&6영혼 직조자", 6, 6.0, "영혼의 실로 무엇이든 짜내요", "제작", 9, "채광", 7, "벌목", 7},
    };

    /** 큐비 펠 8종을 처음 한 번 넣어요 (지운 펠은 다시 안 넣어요 · 직접 고친 값 유지) */
    private void ensureCubees() {
        File flag = new File(plugin.getDataFolder(), ".pals-cubees-v1");
        if (flag.exists()) return;
        int n = 0;
        for (Object[] c : CUBEES) {
            String id = "cubee_" + c[0];
            if (types.containsKey(id)) continue;
            PalType t = new PalType(id);
            t.name = (String) c[1];
            t.mob = "ch_pal_" + c[0];
            t.rarity = (Integer) c[2];
            t.grade = Math.max(1, t.rarity - 1);
            t.capture = (Double) c[3];
            t.description = (String) c[4];
            for (int i = 5; i + 1 < c.length; i += 2) {
                WorkType w = WorkType.parse((String) c[i]);
                if (w != null) t.works.put(w, (Integer) c[i + 1]);
            }
            RanchDefaults.apply(t);
            types.put(id, t);
            n++;
        }
        if (n > 0) saveTypes();
        try {
            flag.getParentFile().mkdirs();
            flag.createNewFile();
        } catch (IOException ignored) {
        }
        if (n > 0) plugin.getLogger().info("큐비 펠 " + n + "종을 추가했어요. (아이콘은 ItemsAdder 가 켜지면 자동으로)");
    }

    /** 아이콘이 없는 큐비 펠에 ItemsAdder 아이콘 넣기 (ItemsAdder 가 늦게 켜져서 몇 번 다시 해 봐요) */
    public void fillCubeeIcons() {
        final int[] tries = {0};
        org.bukkit.Bukkit.getScheduler().runTaskTimer(plugin, task -> {
            boolean missing = false, changed = false;
            for (Object[] c : CUBEES) {
                PalType t = types.get("cubee_" + c[0]);
                if (t == null || t.icon != null) continue;
                ItemStack it = com.ch.play.IA.stack("ch_cubees:icon_" + c[0]);
                if (it == null) {
                    missing = true;
                    continue;
                }
                ItemMeta m = it.getItemMeta();
                if (m != null) {
                    m.displayName(Text.c(t.name));
                    it.setItemMeta(m);
                }
                t.icon = it;
                changed = true;
            }
            if (changed) saveTypes();
            if (!missing || ++tries[0] >= 20) task.cancel();
        }, 200L, 600L);
    }

    public void saveTypes() {
        YamlConfiguration y = new YamlConfiguration();
        for (PalType t : types.values()) {
            ConfigurationSection s = y.createSection(t.id);
            s.set("name", t.name);
            s.set("mob", t.mob);
            s.set("work-mob", t.workMob);
            s.set("capture", t.capture);
            s.set("grade", t.grade);
            s.set("rarity", t.rarity);
            s.set("description", t.description);
            s.set("mount", t.mount);
            if (!t.mountMob.isEmpty()) s.set("mount-mob", t.mountMob);
            s.set("seat-height", t.seatHeight);
            if (t.icon != null) s.set("icon", t.icon);
            for (Map.Entry<WorkType, Integer> e : t.works.entrySet()) s.set("works." + e.getKey().korean, e.getValue());
            List<String> rl = new ArrayList<>();
            int ci = 0;
            for (PalType.RanchDrop d : t.ranch) {
                ItemStack it = d.item();
                boolean plain = !it.hasItemMeta() || it.isSimilar(new ItemStack(it.getType()));
                if (d.ref() != null) rl.add("ch:" + d.ref() + ":" + it.getAmount() + "-" + d.max() + ":" + d.chance());
                else if (plain) rl.add(it.getType().name() + ":" + it.getAmount() + "-" + d.max() + ":" + d.chance());
                else {
                    s.set("ranch-custom." + ci + ".item", it);
                    s.set("ranch-custom." + ci + ".max", d.max());
                    s.set("ranch-custom." + ci + ".chance", d.chance());
                    ci++;
                }
            }
            s.set("ranch", rl);
        }
        save(y, "pals.yml");
    }

    public void saveSpheres() {
        YamlConfiguration y = new YamlConfiguration();
        for (Sphere s : spheres.values()) {
            y.set(s.id + ".item", s.item);
            y.set(s.id + ".power", s.power);
            y.set(s.id + ".tier", s.tier);
        }
        save(y, "spheres.yml");
    }

    private void save(YamlConfiguration y, String name) {
        try {
            plugin.getDataFolder().mkdirs();
            y.save(new File(plugin.getDataFolder(), name));
        } catch (IOException e) {
            plugin.getLogger().warning(name + " 저장 실패: " + e.getMessage());
        }
    }
}
