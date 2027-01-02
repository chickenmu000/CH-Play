package com.ch.play.tech;

import com.ch.play.CHPlay;
import com.ch.play.Text;
import com.ch.play.station.StationType;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.io.File;
import java.io.IOException;
import java.util.*;

/** 기술 목록 (tech.yml) + 플레이어 기술 데이터 (tech/<uuid>.yml) */
public final class TechRegistry {

    /** 플레이어 한 명의 기술 */
    public static final class Data {
        public int points;
        /** 포인트를 이미 받은 가장 높은 레벨 */
        public int rewarded = -1;
        public final Set<String> unlocked = new LinkedHashSet<>();
        /** 개척 레벨 · 경험치 */
        public int level = 1;
        public long exp;
        /** 한 번이라도 만든 기술 (처음 만들 때 경험치) */
        public final Set<String> built = new HashSet<>();
        /** 한 번이라도 잡은 펠 종류 (처음 잡을 때 경험치 ×3) */
        public final Set<String> caught = new HashSet<>();
        /** 하루 상한: 날짜 · 종류별 받은 양 */
        public String day = "";
        public final Map<String, Integer> daily = new HashMap<>();
        /** 펠 종류별 잡은 수 (경험치는 종류당 pioneer.exp.capture-limit 마리까지) */
        public final Map<String, Integer> catches = new HashMap<>();
        /** 받은 도감 보상 (종류 수) */
        public final Set<Integer> dexClaimed = new HashSet<>();
    }

    private final CHPlay plugin;
    private final Map<String, TechEntry> entries = new LinkedHashMap<>();
    private final Map<UUID, Data> data = new HashMap<>();
    public int pointsPerLevel = 3;

    public TechRegistry(CHPlay plugin) {
        this.plugin = plugin;
    }

    public Map<String, TechEntry> entries() { return entries; }
    public TechEntry get(String id) { return id == null ? null : entries.get(id); }

    // ------------------------------------------------------------------ 아이템

    /** 기술이 주는 아이템 (없어진 작업장이면 null) */
    public ItemStack result(TechEntry e) {
        Object[] perk = Perks.parse(e.ref);
        if (perk != null) return Perks.icon((Perks.Kind) perk[0], (Integer) perk[1]);
        if (e.ref.equals("remote_stations")) return Text.item(Material.SPYGLASS, "&b원격 작업장 확인",
                List.of("&7/작업장목록 으로 내 작업장 상태를 한 번에 봐요", "&8연구하면 바로 쓸 수 있어요"));
        if (e.ref.startsWith("buff_food:")) {
            int t = parseInt(e.ref.substring(10));
            String[] nm = {"", "하급", "중급", "상급"};
            ItemStack it = Text.item(t >= 3 ? Material.GOLDEN_CARROT : t == 2 ? Material.COOKED_BEEF : Material.BREAD,
                    "&6버프 요리 " + (t < nm.length ? nm[t] : String.valueOf(t)),
                    List.of("&7조리대에서 버프 요리를 만들 수 있어요", "&8연구하면 바로 쓸 수 있어요"));
            return it;
        }
        if (e.ref.equals("sort_chest")) return com.ch.play.station.SortChests.item(1);
        if (e.ref.startsWith("station:")) {
            StationType t = plugin.stationTypes().type(e.ref.substring(8));
            return t == null ? null : plugin.stationTypes().item(t, 1);
        }
        if (e.ref.startsWith("recipe:")) {
            com.ch.play.station.CraftRecipe r = plugin.recipes().get(e.ref.substring(7));
            return r == null ? null : r.result.clone();
        }
        if (e.ref.startsWith("sphere:")) {
            var sp = plugin.pals() == null ? null : plugin.pals().spheres().get(e.ref.substring(7));
            return sp == null ? null : plugin.pals().sphereItem(sp, 1);
        }
        if (e.ref.startsWith("knuckle:")) {
            var k = plugin.knuckles().all().get(e.ref.substring(8));
            return k == null ? null : plugin.knuckles().item(k);
        }
        if (e.ref.equals("foodbox")) return plugin.food().item(1);
        if (e.ref.equals("couple_ring")) return plugin.couples() == null ? null : plugin.couples().ring("couple");
        if (e.ref.equals("wedding_ring")) return plugin.couples() == null ? null : plugin.couples().ring("wedding");
        if (e.ref.equals("pal_bed")) return plugin.beds() == null ? null : plugin.beds().item(1);
        if (e.ref.equals("pal_breeder")) return plugin.breeding() == null ? null : plugin.breeding().item(1);
        if (e.ref.equals("elevator")) return plugin.elevators() == null ? null : plugin.elevators().item(1);
        if (e.ref.equals("enchant_table")) return plugin.enchants() == null ? null : plugin.enchants().item(1);
        if (e.ref.equals("cooking")) return plugin.cooking() == null ? null : plugin.cooking().item(1);
        if (e.ref.equals("campfire")) return plugin.campfire() == null ? null : plugin.campfire().item(1);
        if (e.ref.equals("guestbook")) return plugin.guestbooks() == null ? null : plugin.guestbooks().item(1);
        if (e.ref.equals("fishrod")) return plugin.fishing() == null ? null : plugin.fishing().rod(1);
        if (e.ref.equals("expedition")) return plugin.expeditions() == null ? null : plugin.expeditions().item(1);
        return e.item == null ? null : e.item.clone();
    }

    public String name(TechEntry e) {
        ItemStack it = result(e);
        if (it == null) return "&c없어진 항목 (" + e.ref + ")";
        if (it.hasItemMeta() && it.getItemMeta().hasDisplayName()) {
            return net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer.legacyAmpersand().serialize(it.getItemMeta().displayName());
        }
        return "&f" + com.ch.play.Ko.name(it.getType());
    }

    // ------------------------------------------------------------------ 플레이어

    private File file(UUID id) {
        return new File(plugin.getDataFolder(), "tech/" + id + ".yml");
    }

    public Data data(Player p) {
        return data(p.getUniqueId());
    }

    /** 오프라인 플레이어도 (파일에서 읽어요) */
    public Data data(java.util.UUID uuid) {
        return data.computeIfAbsent(uuid, id -> {
            Data d = new Data();
            File f = file(id);
            if (f.exists()) {
                YamlConfiguration y = YamlConfiguration.loadConfiguration(f);
                d.points = y.getInt("points", 0);
                d.rewarded = y.getInt("rewarded", -1);
                d.unlocked.addAll(y.getStringList("unlocked"));
                d.level = Math.max(1, y.getInt("level", 1));
                d.exp = Math.max(0, y.getLong("exp", 0));
                d.built.addAll(y.getStringList("built"));
                d.caught.addAll(y.getStringList("caught"));
                d.day = y.getString("day", "");
                var ds = y.getConfigurationSection("daily");
                if (ds != null) for (String k : ds.getKeys(false)) d.daily.put(k, ds.getInt(k));
                var cs = y.getConfigurationSection("catches");
                if (cs != null) for (String k : cs.getKeys(false)) d.catches.put(k, cs.getInt(k));
                d.dexClaimed.addAll(y.getIntegerList("dex-claimed"));
            }
            return d;
        });
    }

    public void save(UUID id) {
        Data d = data.get(id);
        if (d == null) return;
        YamlConfiguration y = new YamlConfiguration();
        y.set("points", d.points);
        y.set("rewarded", d.rewarded);
        y.set("unlocked", new ArrayList<>(d.unlocked));
        y.set("level", d.level);
        y.set("exp", d.exp);
        y.set("built", new ArrayList<>(d.built));
        y.set("caught", new ArrayList<>(d.caught));
        y.set("day", d.day);
        for (Map.Entry<String, Integer> en : d.daily.entrySet()) y.set("daily." + en.getKey(), en.getValue());
        for (Map.Entry<String, Integer> en : d.catches.entrySet()) y.set("catches." + en.getKey(), en.getValue());
        y.set("dex-claimed", new ArrayList<>(d.dexClaimed));
        try {
            file(id).getParentFile().mkdirs();
            y.save(file(id));
        } catch (IOException e) {
            plugin.getLogger().warning("기술 저장 실패: " + e.getMessage());
        }
    }

    public void unload(UUID id) {
        save(id);
        data.remove(id);
    }

    public void saveAll() {
        for (UUID id : data.keySet()) save(id);
    }

    /** 지금 레벨까지 못 받은 포인트를 줘요. 준 포인트 수 */
    public int reward(Player p, int level) {
        Data d = data(p);
        if (d.rewarded < 0) d.rewarded = 0; // 처음: 0레벨부터 지금 레벨까지
        if (level <= d.rewarded) return 0;
        int gain = (level - d.rewarded) * pointsPerLevel;
        d.points += gain;
        d.rewarded = level;
        save(p.getUniqueId());
        return gain;
    }

    // ------------------------------------------------------------------ 불러오기 · 저장

    public void load() {
        entries.clear();
        pointsPerLevel = Math.max(0, plugin.getConfig().getInt("research-points-per-level", 2));
        File f = new File(plugin.getDataFolder(), "tech.yml");
        if (!f.exists()) {
            defaults();
            save();
            return;
        }
        YamlConfiguration y = YamlConfiguration.loadConfiguration(f);
        for (String id : y.getKeys(false)) {
            ConfigurationSection s = y.getConfigurationSection(id);
            if (s == null) continue;
            TechEntry e = new TechEntry(id);
            e.ref = s.getString("ref", "item");
            e.item = s.getItemStack("item");
            e.level = Math.max(0, s.getInt("level", 1));
            e.points = Math.max(0, s.getInt("points", 1));
            e.gold = Math.max(0, s.getDouble("gold", 0));
            e.desc = s.getString("desc", "");
            ConfigurationSection ms = s.getConfigurationSection("materials");
            if (ms != null) for (String k : ms.getKeys(false)) {
                ItemStack it = ms.getItemStack(k);
                if (it != null && !it.getType().isAir()) e.materials.add(it);
            }
            entries.put(id, e);
        }
        guestbookAdded = y.getBoolean("_guestbook-added", false);
        if (!guestbookAdded) {
            if (entries.values().stream().noneMatch(x -> x.ref.equals("guestbook"))) def("guestbook", 2, 1, Material.OAK_PLANKS, 8, Material.BOOK, 1);
            guestbookAdded = true;
            save();
        }
        fishrodAdded = y.getBoolean("_fishrod-added", false);
        if (!fishrodAdded) {
            if (entries.values().stream().noneMatch(x -> x.ref.equals("fishrod"))) def("fishrod", 1, 1, Material.STICK, 3, Material.STRING, 2);
            fishrodAdded = true;
            save();
        }
        order2 = y.getBoolean("_order-v2", false);
        if (!order2) {
            // 1레벨 해금: 음식통, 하급 작업대, 낚싯대, 하급 채집장, 광산, 벌목장
            java.util.Set<String> lv1 = java.util.Set.of("foodbox", "fishrod", "station:제작_하급", "station:채집_하급", "station:채광_하급", "station:벌목_하급");
            for (TechEntry x : entries.values()) if (lv1.contains(x.ref)) x.level = 1;
            order2 = true;
            save();
        }
        benchAdded = y.getBoolean("_bench-v1", false);
        bench2 = y.getBoolean("_bench-v2", false);
        bench3 = y.getBoolean("_bench-v3", false);
        cook1 = y.getBoolean("_cook-v1", false);
        camp1 = y.getBoolean("_camp-v1", false);
        couple1 = y.getBoolean("_couple-v1", false);
        bed1 = y.getBoolean("_bed-v1", false);
        ranch1 = y.getBoolean("_ranch-v1", false);
        elev1 = y.getBoolean("_elevator-v1", false);
        bench4 = y.getBoolean("_bench-v4", false);
        gatherOff = y.getBoolean("_gather-off-v1", false);
        ench1 = y.getBoolean("_enchant-v1", false);
        palGear1 = y.getBoolean("_palgear-v1", false);
        gearLv2 = y.getBoolean("_gear-level-v2", false);
        breeder1 = y.getBoolean("_breeder-v1", false);
        rope1 = y.getBoolean("_rope-v1", false);
        matAdded = y.getBoolean("_mat-v1", false);
        if (!matAdded) {
            if (entries.values().stream().noneMatch(x -> x.ref.equals("recipe:강철"))) def("recipe:강철", 1, 1);
            if (entries.values().stream().noneMatch(x -> x.ref.equals("recipe:단단한판자"))) def("recipe:단단한판자", 1, 1);
            matAdded = true;
            save();
        }
        research3 = y.getBoolean("_research-v3", false);
        if (!research3) {
            addResearchV3();
            research3 = true;
            save();
        }
        matV2 = y.getBoolean("_mat-v2", false);
        if (!matV2) {
            // 2.61.0 새 재료 연구 (개척 레벨, 연구 포인트)
            Object[][] l = {{"숯덩어리", 1, 1}, {"정제된돌", 2, 1}, {"천", 3, 1},
                    {"금속판", 12, 2}, {"가공한보석", 15, 2}, {"튼튼한밧줄", 15, 2},
                    {"마력주괴", 30, 3}};
            for (Object[] o : l) {
                String ref = "recipe:" + o[0];
                if (entries.values().stream().noneMatch(x -> x.ref.equals(ref))) def(ref, (Integer) o[1], (Integer) o[2]);
            }
            matV2 = true;
            save();
        }
        expeditionAdded = y.getBoolean("_expedition-added", false);
        if (!expeditionAdded) {
            if (entries.values().stream().noneMatch(x -> x.ref.equals("expedition"))) def("expedition", 5, 2, Material.OAK_PLANKS, 16, Material.MAP, 1, Material.COMPASS, 1);
            expeditionAdded = true;
            save();
        }
    }

    private boolean expeditionAdded;

    private boolean order2;

    private boolean matAdded;
    private boolean matV2;
    private boolean research3;

    /** 2.63.0: 영구 강화 · 자동 분류 상자 · 심연 정수 · 스톤 합성 · 원격 확인 · 버프 요리 (없을 때만) */
    private void addResearchV3() {
        Object[][] perks = {
                {Perks.Kind.SPEED, new int[]{10, 18, 26, 34, 42}, new int[]{1, 1, 2, 2, 3}},
                {Perks.Kind.CONDITION, new int[]{8, 16, 24, 32, 40}, new int[]{1, 1, 2, 2, 3}},
                {Perks.Kind.STORAGE, new int[]{6, 14, 22, 30, 38}, new int[]{1, 1, 1, 2, 2}},
                {Perks.Kind.STATIONS, new int[]{15, 25, 35, 45}, new int[]{2, 2, 3, 3}},
                {Perks.Kind.CRYSTAL, new int[]{20, 28, 36, 44, 50}, new int[]{1, 2, 2, 3, 3}},
                {Perks.Kind.PALBOX, new int[]{10, 20, 30}, new int[]{1, 1, 2}}};
        for (Object[] o : perks) {
            Perks.Kind k = (Perks.Kind) o[0];
            int[] lv = (int[]) o[1], pt = (int[]) o[2];
            for (int i = 0; i < lv.length; i++) {
                String ref = Perks.ref(k, i + 1);
                if (!exists(ref)) def(ref, lv[i], pt[i]);
            }
        }
        if (!exists("sort_chest")) {
            def("sort_chest", 12, 2, Material.CHEST, 1);
            TechEntry e = entries.values().stream().filter(x -> x.ref.equals("sort_chest")).findFirst().orElse(null);
            if (e != null) {
                e.materials.add(com.ch.play.station.Materials.steel(2));
                e.materials.add(com.ch.play.station.Materials.refinedStone(4));
            }
        }
        if (!exists("recipe:어빌리티스톤합성")) def("recipe:어빌리티스톤합성", 30, 2);
        if (!exists("recipe:심연정수")) def("recipe:심연정수", 35, 3);
        if (!exists("remote_stations")) def("remote_stations", 5, 1);
        int[][] food = {{8, 1}, {20, 2}, {35, 3}};
        for (int i = 0; i < food.length; i++) if (!exists("buff_food:" + (i + 1))) def("buff_food:" + (i + 1), food[i][0], food[i][1]);
    }

    private boolean fishrodAdded;

    private boolean guestbookAdded;

    public void save() {
        YamlConfiguration y = new YamlConfiguration();
        if (guestbookAdded) y.set("_guestbook-added", true);
        if (fishrodAdded) y.set("_fishrod-added", true);
        if (expeditionAdded) y.set("_expedition-added", true);
        if (order2) y.set("_order-v2", true);
        if (matAdded) y.set("_mat-v1", true);
        if (matV2) y.set("_mat-v2", true);
        if (research3) y.set("_research-v3", true);
        if (benchAdded) y.set("_bench-v1", true);
        if (bench2) y.set("_bench-v2", true);
        if (bench3) y.set("_bench-v3", true);
        if (cook1) y.set("_cook-v1", true);
        if (camp1) y.set("_camp-v1", true);
        if (couple1) y.set("_couple-v1", true);
        if (bed1) y.set("_bed-v1", true);
        if (ranch1) y.set("_ranch-v1", true);
        if (elev1) y.set("_elevator-v1", true);
        if (bench4) y.set("_bench-v4", true);
        if (gatherOff) y.set("_gather-off-v1", true);
        if (ench1) y.set("_enchant-v1", true);
        if (palGear1) y.set("_palgear-v1", true);
        if (gearLv2) y.set("_gear-level-v2", true);
        if (breeder1) y.set("_breeder-v1", true);
        if (rope1) y.set("_rope-v1", true);
        for (TechEntry e : entries.values()) {
            y.set(e.id + ".ref", e.ref);
            if (e.ref.equals("item") && e.item != null) y.set(e.id + ".item", e.item);
            y.set(e.id + ".level", e.level);
            y.set(e.id + ".points", e.points);
            y.set(e.id + ".gold", e.gold);
            if (e.desc != null && !e.desc.isEmpty()) y.set(e.id + ".desc", e.desc);
            for (int i = 0; i < e.materials.size(); i++) y.set(e.id + ".materials." + i, e.materials.get(i));
        }
        try {
            plugin.getDataFolder().mkdirs();
            y.save(new File(plugin.getDataFolder(), "tech.yml"));
        } catch (IOException e) {
            plugin.getLogger().warning("tech.yml 저장 실패: " + e.getMessage());
        }
    }

    public String newId(String base) {
        String id = base.replaceAll("[.\\s:'\"&]+", "");
        if (id.isEmpty()) id = "기술";
        String b = id;
        int n = 2;
        while (entries.containsKey(id)) id = b + n++;
        return id;
    }

    private void def(String ref, int level, int points, Object... mats) {
        String id = newId(idBase(ref));
        TechEntry e = new TechEntry(id);
        e.ref = ref;
        e.level = level;
        e.points = points;
        for (int i = 0; i + 1 < mats.length; i += 2) e.materials.add(new ItemStack((Material) mats[i], (Integer) mats[i + 1]));
        entries.put(id, e);
    }

    /** 새 기술 ID 바탕 이름 */
    public static String idBase(String ref) {
        Object[] perk = Perks.parse(ref);
        if (perk != null) return ((Perks.Kind) perk[0]).korean.replace(" ", "") + perk[1];
        if (ref.equals("remote_stations")) return "원격작업장";
        if (ref.startsWith("buff_food:")) return "버프요리" + ref.substring(10);
        if (ref.equals("sort_chest")) return "자동분류상자";
        if (ref.startsWith("station:")) return ref.substring(8);
        if (ref.startsWith("recipe:")) return ref.substring(7);
        if (ref.startsWith("knuckle:")) return "너클";
        if (ref.startsWith("sphere:")) return "스피어";
        if (ref.equals("foodbox")) return "음식통";
        if (ref.equals("cooking")) return "조리대";
        if (ref.equals("campfire")) return "모닥불";
        if (ref.equals("pal_bed")) return "펠침대";
        if (ref.equals("pal_breeder")) return "펠교배장";
        if (ref.equals("elevator")) return "엘리베이터";
        if (ref.equals("enchant_table")) return "인챈트테이블";
        if (ref.equals("couple_ring")) return "커플링";
        if (ref.equals("wedding_ring")) return "약혼반지";
        return ref;
    }

    /** 레시피가 연구로 잠겨 있는지 (그 레시피를 열어 주는 기술이 있고, 아직 연구 안 했으면) */
    public boolean recipeLocked(Player p, com.ch.play.station.CraftRecipe r) {
        Data d = data(p);
        boolean any = false;
        for (TechEntry e : entries.values()) {
            boolean match = e.ref.equals("recipe:" + r.id) || (r.research != null && e.ref.equals(r.research));
            if (!match) continue;
            if (d.unlocked.contains(e.id)) return false;
            any = true;
        }
        return any;
    }

    /** 이 기술을 연구하면 제작대에서 만드는 레시피 (없으면 null = 연구소에서 바로 만들기) */
    public com.ch.play.station.CraftRecipe benchRecipe(TechEntry e) {
        if (e.ref.startsWith("recipe:")) return plugin.recipes().get(e.ref.substring(7));
        for (com.ch.play.station.CraftRecipe r : plugin.recipes().all().values()) if (e.ref.equals(r.research)) return r;
        return null;
    }

    /** 하급 제작대로 옮기기: 너클 연구 1레벨, 채석장 · 벌목장 · 채집장 2레벨, 낚싯대 · 음식통 · 하급 작업장은 하급 제작대에서 */
    private void benchV1() {
        if (benchAdded) return;
        benchAdded = true;
        if (entries.values().stream().noneMatch(x -> x.ref.startsWith("knuckle:"))) {
            var k = plugin.knuckles().all().values().stream().min(java.util.Comparator.comparingInt(x -> x.grade)).orElse(null);
            if (k != null) def("knuckle:" + k.id, 1, 1, Material.IRON_INGOT, 3, Material.LEATHER, 2);
        }
        java.util.Set<String> lv2 = java.util.Set.of("station:채광_하급", "station:벌목_하급", "station:채집_하급");
        for (TechEntry x : entries.values()) {
            if (lv2.contains(x.ref)) x.level = 2;
            if (x.ref.equals("fishrod")) x.level = 1;
        }
        boolean changed = false;
        for (String ref : List.of("foodbox", "fishrod", "station:채집_하급", "station:벌목_하급", "station:채광_하급", "station:농사_하급", "station:낚시_하급")) {
            TechEntry e = entries.values().stream().filter(x -> x.ref.equals(ref)).findFirst().orElse(null);
            if (e == null) continue;
            if (plugin.recipes().all().values().stream().anyMatch(r -> ref.equals(r.research))) continue;
            ItemStack res = result(e);
            if (res == null) continue;
            String rid = text(name(e)).replaceAll("[.\\s:'\"&]+", "");
            if (rid.isEmpty()) rid = idBase(ref);
            String b = rid;
            int n = 2;
            while (plugin.recipes().all().containsKey(rid)) rid = b + n++;
            com.ch.play.station.CraftRecipe r = new com.ch.play.station.CraftRecipe(rid, res);
            r.tier = 1;
            r.seconds = 30;
            r.research = ref;
            if (ref.equals("fishrod")) {
                r.ingredients.add(new ItemStack(Material.STICK, 3));
                r.ingredients.add(new ItemStack(Material.STRING, 2));
            } else for (ItemStack m : e.materials) r.ingredients.add(m.clone());
            plugin.recipes().all().put(rid, r);
            changed = true;
        }
        if (changed) plugin.recipes().save();
    }

    private boolean benchAdded;

    private boolean palGear1;
    /** 한 달 밸런스: 스피어 · 너클 해금 레벨 6 · 12 · 20 · 30 */
    private boolean gearLv2;
    private boolean breeder1;

    private boolean rope1;

    /** 튼튼한 밧줄 쓰는 곳: 중급 낚시 3 · 목장 3 · 벌목 2, 3등급 너클 1 · 4등급 너클 2 (한 번만) */
    private void ropeV1() {
        if (rope1 || !palGear1) return;
        rope1 = true;
        boolean rc = false;
        Map<String, Integer> st = Map.of("station:낚시_중급", 3, "station:목장_중급", 3, "station:벌목_중급", 2);
        for (var en : st.entrySet()) {
            for (TechEntry e : entries.values()) {
                if (!e.ref.equals(en.getKey())) continue;
                if (e.materials.stream().noneMatch(m -> "sturdy_rope".equals(com.ch.play.station.Materials.idOf(m))))
                    e.materials.add(com.ch.play.station.Materials.sturdyRope(en.getValue()));
            }
            rc |= addRope(en.getKey(), en.getValue());
        }
        if (plugin.knuckles() != null) for (var k : plugin.knuckles().all().values()) {
            if (k.grade == 3) rc |= addRope("knuckle:" + k.id, 1);
            if (k.grade == 4) rc |= addRope("knuckle:" + k.id, 2);
        }
        if (rc) plugin.recipes().save();
        save();
    }

    private boolean addRope(String research, int n) {
        boolean ch = false;
        for (com.ch.play.station.CraftRecipe r : plugin.recipes().all().values()) {
            if (!research.equals(r.research)) continue;
            if (r.ingredients.stream().anyMatch(m -> "sturdy_rope".equals(com.ch.play.station.Materials.idOf(m)))) continue;
            r.ingredients.add(com.ch.play.station.Materials.sturdyRope(n));
            ch = true;
        }
        return ch;
    }

    /** 등급별: 필요 개척 레벨 · 연구 포인트 · 제작대 등급 */
    private static final int[][] GEAR_TIER = {{1, 1, 1}, {6, 1, 1}, {12, 2, 2}, {20, 2, 2}, {30, 3, 3}};

    private static ItemStack[] sphereMats(int g) {
        return switch (g) {
            case 1 -> new ItemStack[]{new ItemStack(Material.COPPER_INGOT, 2), new ItemStack(Material.REDSTONE, 1)};
            case 2 -> new ItemStack[]{new ItemStack(Material.IRON_INGOT, 2), new ItemStack(Material.REDSTONE, 2), com.ch.play.station.Materials.steel(1)};
            case 3 -> new ItemStack[]{new ItemStack(Material.GOLD_INGOT, 2), com.ch.play.station.Materials.metalPlate(1), com.ch.play.station.Materials.palCrystal(1)};
            case 4 -> new ItemStack[]{new ItemStack(Material.DIAMOND, 1), com.ch.play.station.Materials.cutGem(1), com.ch.play.station.Materials.palCrystal(2)};
            default -> new ItemStack[]{new ItemStack(Material.DIAMOND, 2), com.ch.play.station.Materials.manaIngot(1), com.ch.play.station.Materials.palCrystal(3)};
        };
    }

    private static ItemStack[] knuckleMats(int g) {
        return switch (g) {
            case 1 -> new ItemStack[]{new ItemStack(Material.IRON_INGOT, 3), new ItemStack(Material.LEATHER, 2)};
            case 2 -> new ItemStack[]{com.ch.play.station.Materials.steel(2), com.ch.play.station.Materials.toughLeather(2)};
            case 3 -> new ItemStack[]{com.ch.play.station.Materials.metalPlate(2), com.ch.play.station.Materials.toughLeather(3), com.ch.play.station.Materials.sturdyRope(1)};
            case 4 -> new ItemStack[]{com.ch.play.station.Materials.metalPlate(3), com.ch.play.station.Materials.cutGem(2), com.ch.play.station.Materials.sturdyRope(2)};
            default -> new ItemStack[]{com.ch.play.station.Materials.manaIngot(2), com.ch.play.station.Materials.ancientWood(2)};
        };
    }

    /** 펠 스피어 · 타격 너클: 등급마다 연구 + 제작대 레시피 (없는 것만 추가) */
    private void palGearV1() {
        if (palGear1 || plugin.pals() == null || plugin.knuckles() == null) return;
        if (plugin.pals().spheres().isEmpty() || plugin.knuckles().all().isEmpty()) return; // 아직 안 불러왔으면 다음에
        palGear1 = true;
        boolean rc = false;
        for (var sp : plugin.pals().spheres().values()) {
            int g = Math.max(1, Math.min(5, sp.tier));
            rc |= gear("sphere:" + sp.id, plugin.pals().sphereItem(sp, 2), g, sphereMats(g), "스피어");
        }
        for (var k : plugin.knuckles().all().values()) {
            int g = Math.max(1, Math.min(5, k.grade));
            rc |= gear("knuckle:" + k.id, plugin.knuckles().item(k), g, knuckleMats(g), "너클");
        }
        if (rc) plugin.recipes().save();
        save();
    }

    /** 연구 항목 + 제작대 레시피. 레시피를 새로 만들었으면 true */
    private boolean gear(String ref, ItemStack result, int g, ItemStack[] mats, String base) {
        int[] t = GEAR_TIER[g - 1];
        TechEntry e = entries.values().stream().filter(x -> x.ref.equals(ref)).findFirst().orElse(null);
        if (e == null) {
            def(ref, t[0], t[1]);
        }
        if (plugin.recipes().all().values().stream().anyMatch(r -> ref.equals(r.research))) return false;
        String rid = base + g + "등급";
        int n = 2;
        while (plugin.recipes().all().containsKey(rid)) rid = base + g + "등급" + n++;
        com.ch.play.station.CraftRecipe r = new com.ch.play.station.CraftRecipe(rid, result);
        r.tier = t[2];
        r.seconds = 20 * g;
        r.research = ref;
        for (ItemStack m : mats) r.ingredients.add(m);
        plugin.recipes().all().put(rid, r);
        return true;
    }

    private boolean bench2;

    /** 제작대 (제작대는 연구소에서 바로 만들어요) */
    public boolean starter(TechEntry e) {
        if (!e.ref.startsWith("station:")) return false;
        StationType t = plugin.stationTypes().type(e.ref.substring(8));
        return t != null && t.work == com.ch.play.pal.WorkType.CRAFT;
    }

    /** 작업장 기술이면 제작대 레시피를 만들어 둬요 (없을 때만). 만들었으면 true */
    public boolean ensureBench(TechEntry e) {
        if (!e.ref.startsWith("station:") || starter(e) || benchRecipe(e) != null) return false;
        StationType t = plugin.stationTypes().type(e.ref.substring(8));
        ItemStack res = result(e);
        if (t == null || res == null) return false;
        String rid = text(name(e)).replaceAll("[.\\s:'\"&]+", "");
        if (rid.isEmpty()) rid = idBase(e.ref);
        String b = rid;
        int n = 2;
        while (plugin.recipes().all().containsKey(rid)) rid = b + n++;
        com.ch.play.station.CraftRecipe r = new com.ch.play.station.CraftRecipe(rid, res);
        // 작업장은 같은 등급 제작대에서
        r.tier = Math.max(1, Math.min(3, t.tier));
        r.seconds = 30 * Math.max(1, t.tier);
        r.research = e.ref;
        for (ItemStack m : e.materials) r.ingredients.add(m.clone());
        plugin.recipes().all().put(rid, r);
        return true;
    }

    /** 다른 기능(낚시 · 너클 · 레시피)이 다 켜진 뒤에 부르는 정리 */
    public void postLoad() {
        campV1();
        palGearV1();
        if (palGear1 && !gearLv2) {
            gearLv2 = true;
            int[] old = {1, 8, 16, 25, 35};
            for (TechEntry e : entries.values()) {
                if (!e.ref.startsWith("sphere:") && !e.ref.startsWith("knuckle:")) continue;
                for (int g = 0; g < 5; g++)
                    if (e.level == old[g]) {
                        e.level = GEAR_TIER[g][0];
                        break;
                    }
            }
            save();
        }
        if (!breeder1) {
            breeder1 = true;
            if (entries.values().stream().noneMatch(x -> x.ref.equals("pal_breeder"))) {
                def("pal_breeder", 10, 2);
                TechEntry e = entries.values().stream().filter(x -> x.ref.equals("pal_breeder")).findFirst().orElse(null);
                if (e != null) {
                    e.materials.add(com.ch.play.station.Materials.hardPlank(16));
                    e.materials.add(com.ch.play.station.Materials.steel(8));
                    e.materials.add(com.ch.play.station.Materials.goldenWheat(16));
                }
            }
            save();
        }
        ropeV1();
        if (benchAdded && bench2 && bench3 && cook1 && couple1 && bed1 && ranch1 && elev1 && bench4 && gatherOff && ench1) return;
        benchV1();
        benchV2();
        benchV3();
        benchV4();
        gatherOffV1();
        cookV1();
        if (!bed1 && plugin.beds() != null) {
            bed1 = true;
            if (entries.values().stream().noneMatch(x -> x.ref.equals("pal_bed")))
                def("pal_bed", 2, 1, Material.WHITE_WOOL, 3, Material.OAK_PLANKS, 3);
            if (plugin.recipes().all().values().stream().noneMatch(r -> "pal_bed".equals(r.research))) {
                String rid = "펠침대";
                int n = 2;
                while (plugin.recipes().all().containsKey(rid)) rid = "펠침대" + n++;
                com.ch.play.station.CraftRecipe r = new com.ch.play.station.CraftRecipe(rid, plugin.beds().item(1));
                r.tier = 1;
                r.seconds = 30;
                r.research = "pal_bed";
                r.ingredients.add(new ItemStack(Material.WHITE_WOOL, 3));
                r.ingredients.add(com.ch.play.station.Materials.hardPlank(2));
                plugin.recipes().all().put(rid, r);
                plugin.recipes().save();
            }
        }
        if (!ranch1) {
            ranch1 = true;
            boolean ch = false;
            Object[][] rs = {
                    {"station:목장_하급", 3, 1, new Object[]{Material.OAK_FENCE, 16, Material.HAY_BLOCK, 4}},
                    {"station:목장_중급", 12, 2, new Object[]{Material.SPRUCE_FENCE, 24, Material.HAY_BLOCK, 8, Material.IRON_INGOT, 8}},
                    {"station:목장_상급", 22, 3, new Object[]{Material.DARK_OAK_FENCE, 32, Material.HAY_BLOCK, 16, Material.GOLD_INGOT, 8, Material.DIAMOND, 2}}};
            for (Object[] r : rs) {
                String ref = (String) r[0];
                if (plugin.stationTypes().type(ref.substring(8)) == null) continue;
                TechEntry e = entries.values().stream().filter(x -> x.ref.equals(ref)).findFirst().orElse(null);
                if (e == null) {
                    def(ref, (Integer) r[1], (Integer) r[2], (Object[]) r[3]);
                    e = entries.values().stream().filter(x -> x.ref.equals(ref)).findFirst().orElse(null);
                }
                if (e != null) ch |= ensureBench(e);
            }
            if (ch) plugin.recipes().save();
        }
        if (!ench1 && plugin.enchants() != null) {
            ench1 = true;
            // 인챈트 테이블: 연구 5레벨 · 하급 제작대에서 만들어요
            if (entries.values().stream().noneMatch(x -> x.ref.equals("enchant_table")))
                def("enchant_table", 5, 2, Material.BOOK, 16, Material.LAPIS_LAZULI, 32, Material.DIAMOND, 4);
            if (plugin.recipes().all().values().stream().noneMatch(r -> "enchant_table".equals(r.research))) {
                String rid = "인챈트테이블";
                int n = 2;
                while (plugin.recipes().all().containsKey(rid)) rid = "인챈트테이블" + n++;
                com.ch.play.station.CraftRecipe r = new com.ch.play.station.CraftRecipe(rid, plugin.enchants().item(1));
                r.tier = 1;
                r.seconds = 60;
                r.research = "enchant_table";
                r.ingredients.add(new ItemStack(Material.BOOK, 3));
                r.ingredients.add(new ItemStack(Material.DIAMOND, 2));
                r.ingredients.add(new ItemStack(Material.OBSIDIAN, 4));
                r.ingredients.add(com.ch.play.station.Materials.steel(2));
                plugin.recipes().all().put(rid, r);
                plugin.recipes().save();
            }
            save();
        }
        if (!elev1 && plugin.elevators() != null) {
            elev1 = true;
            if (entries.values().stream().noneMatch(x -> x.ref.equals("elevator")))
                def("elevator", 2, 1, Material.SHROOMLIGHT, 4, Material.ENDER_PEARL, 2);
            if (plugin.recipes().all().values().stream().noneMatch(r -> "elevator".equals(r.research))) {
                String rid = "엘리베이터";
                int n = 2;
                while (plugin.recipes().all().containsKey(rid)) rid = "엘리베이터" + n++;
                com.ch.play.station.CraftRecipe r = new com.ch.play.station.CraftRecipe(rid, plugin.elevators().item(1));
                r.tier = 1;
                r.seconds = 30;
                r.research = "elevator";
                r.ingredients.add(new ItemStack(Material.SHROOMLIGHT, 1));
                r.ingredients.add(new ItemStack(Material.ENDER_PEARL, 1));
                r.ingredients.add(com.ch.play.station.Materials.steel(1));
                plugin.recipes().all().put(rid, r);
                plugin.recipes().save();
            }
        }
        if (!couple1) {
            couple1 = true;
            if (entries.values().stream().noneMatch(x -> x.ref.equals("couple_ring")))
                def("couple_ring", 5, 1, Material.GOLD_INGOT, 8, Material.DIAMOND, 1);
            if (entries.values().stream().noneMatch(x -> x.ref.equals("wedding_ring")))
                def("wedding_ring", 10, 2, Material.DIAMOND, 4, Material.GOLD_BLOCK, 2, Material.AMETHYST_SHARD, 8);
        }
        save();
    }

    private boolean couple1;
    private boolean elev1;
    private boolean bench4;
    private boolean gatherOff;
    private boolean ench1;

    /** 채집장 빼기 (연구 · 제작 레시피) · 펠먹이 레시피 빼기. 설치된 채집장은 그대로 일해요 */
    private void gatherOffV1() {
        if (gatherOff) return;
        gatherOff = true;
        entries.values().removeIf(e -> e.ref.startsWith("station:채집_"));
        boolean ch = plugin.recipes().all().values().removeIf(r -> r.research != null && r.research.startsWith("station:채집_"));
        if (ch) plugin.recipes().save();
        plugin.recipes().removeFeeds();
        save();
    }

    /** 작업장 · 제작대 재료를 강철 · 단단한 판자 · 질긴 가죽 · 섬유 위주로 (한 번만) */
    private void benchV4() {
        if (bench4) return;
        bench4 = true;
        java.util.function.BiFunction<Material, Integer, ItemStack> v = ItemStack::new;
        var S = (java.util.function.IntFunction<ItemStack>) com.ch.play.station.Materials::steel;
        var P = (java.util.function.IntFunction<ItemStack>) com.ch.play.station.Materials::hardPlank;
        var L = (java.util.function.IntFunction<ItemStack>) com.ch.play.station.Materials::toughLeather;
        var F = (java.util.function.IntFunction<ItemStack>) com.ch.play.station.Materials::fiber;
        Map<String, List<ItemStack>> mats = new LinkedHashMap<>();
        // 하급 (하급 제작대는 연구소에서 바로 · 강철이 없을 때라 바닐라 재료)
        mats.put("station:벌목_하급", List.of(v.apply(Material.OAK_LOG, 40), S.apply(5)));
        mats.put("station:채광_하급", List.of(v.apply(Material.COBBLESTONE, 64), S.apply(5)));
        mats.put("station:채집_하급", List.of(v.apply(Material.OAK_LOG, 24), P.apply(5)));
        mats.put("station:농사_하급", List.of(P.apply(5), v.apply(Material.WHEAT_SEEDS, 32)));
        mats.put("station:낚시_하급", List.of(v.apply(Material.OAK_LOG, 24), v.apply(Material.STRING, 16), S.apply(3)));
        mats.put("station:목장_하급", List.of(v.apply(Material.OAK_FENCE, 16), v.apply(Material.HAY_BLOCK, 8), P.apply(5)));
        // 중급
        mats.put("station:제작_중급", List.of(P.apply(32), S.apply(16)));
        mats.put("station:벌목_중급", List.of(v.apply(Material.SPRUCE_LOG, 64), S.apply(16), P.apply(16)));
        mats.put("station:채광_중급", List.of(v.apply(Material.COBBLED_DEEPSLATE, 64), S.apply(20)));
        mats.put("station:채집_중급", List.of(v.apply(Material.SPRUCE_LOG, 48), S.apply(12), F.apply(16)));
        mats.put("station:농사_중급", List.of(P.apply(24), S.apply(12), v.apply(Material.BONE_MEAL, 32)));
        mats.put("station:낚시_중급", List.of(P.apply(24), S.apply(12), v.apply(Material.STRING, 32)));
        mats.put("station:목장_중급", List.of(v.apply(Material.SPRUCE_FENCE, 24), v.apply(Material.HAY_BLOCK, 16), L.apply(8), S.apply(8)));
        // 상급
        mats.put("station:제작_상급", List.of(P.apply(64), S.apply(32), v.apply(Material.DIAMOND, 3)));
        mats.put("station:벌목_상급", List.of(v.apply(Material.DARK_OAK_LOG, 64), S.apply(32), v.apply(Material.DIAMOND, 3)));
        mats.put("station:채광_상급", List.of(S.apply(48), v.apply(Material.OBSIDIAN, 16), v.apply(Material.DIAMOND, 5)));
        mats.put("station:채집_상급", List.of(v.apply(Material.DARK_OAK_LOG, 64), F.apply(32), S.apply(24), v.apply(Material.DIAMOND, 2)));
        mats.put("station:농사_상급", List.of(P.apply(48), S.apply(24), v.apply(Material.GOLDEN_CARROT, 16), v.apply(Material.DIAMOND, 2)));
        mats.put("station:낚시_상급", List.of(P.apply(48), S.apply(24), v.apply(Material.PRISMARINE_SHARD, 16), v.apply(Material.DIAMOND, 2)));
        mats.put("station:목장_상급", List.of(v.apply(Material.DARK_OAK_FENCE, 32), L.apply(16), S.apply(24), v.apply(Material.DIAMOND, 2)));
        boolean changed = false;
        for (var en : mats.entrySet()) {
            String ref = en.getKey();
            for (TechEntry e : entries.values()) {
                if (!e.ref.equals(ref)) continue;
                e.materials.clear();
                for (ItemStack m : en.getValue()) e.materials.add(m.clone());
            }
            for (com.ch.play.station.CraftRecipe r : plugin.recipes().all().values()) {
                if (!ref.equals(r.research)) continue;
                r.ingredients.clear();
                for (ItemStack m : en.getValue()) r.ingredients.add(m.clone());
                changed = true;
            }
        }
        if (changed) plugin.recipes().save();
        save();
    }
    private boolean bed1;
    private boolean ranch1;

    private boolean cook1;
    private boolean camp1;

    /** 모닥불: 연구 4레벨, 하급 제작대에서 */
    private void campV1() {
        if (camp1 || plugin.campfire() == null) return;
        camp1 = true;
        if (entries.values().stream().noneMatch(x -> x.ref.equals("campfire")))
            def("campfire", 4, 1, Material.OAK_LOG, 8, Material.COAL, 4, Material.STICK, 8);
        if (plugin.recipes().all().values().stream().noneMatch(r -> "campfire".equals(r.research))) {
            String rid = "모닥불";
            int n = 2;
            while (plugin.recipes().all().containsKey(rid)) rid = "모닥불" + n++;
            com.ch.play.station.CraftRecipe r = new com.ch.play.station.CraftRecipe(rid, plugin.campfire().item(1));
            r.tier = 1;
            r.seconds = 20;
            r.research = "campfire";
            r.ingredients.add(new ItemStack(Material.OAK_LOG, 8));
            r.ingredients.add(new ItemStack(Material.COAL, 4));
            r.ingredients.add(new ItemStack(Material.STICK, 8));
            plugin.recipes().all().put(rid, r);
            plugin.recipes().save();
        }
        save();
    }

    /** 조리대: 연구 1레벨, 하급 제작대에서 */
    private void cookV1() {
        if (cook1) return;
        cook1 = true;
        if (entries.values().stream().noneMatch(x -> x.ref.equals("cooking")))
            def("cooking", 1, 1, Material.COBBLESTONE, 16, Material.OAK_LOG, 8, Material.IRON_INGOT, 2);
        if (plugin.recipes().all().values().stream().noneMatch(r -> "cooking".equals(r.research))) {
            ItemStack res = plugin.cooking() == null ? null : plugin.cooking().item(1);
            if (res == null) return;
            String rid = "조리대";
            int n = 2;
            while (plugin.recipes().all().containsKey(rid)) rid = "조리대" + n++;
            com.ch.play.station.CraftRecipe r = new com.ch.play.station.CraftRecipe(rid, res);
            r.tier = 1;
            r.seconds = 30;
            r.research = "cooking";
            r.ingredients.add(new ItemStack(Material.COBBLESTONE, 16));
            r.ingredients.add(new ItemStack(Material.OAK_LOG, 8));
            r.ingredients.add(new ItemStack(Material.IRON_INGOT, 2));
            plugin.recipes().all().put(rid, r);
            plugin.recipes().save();
        }
    }

    private boolean bench3;

    /** 제작대 레시피는 빼요 (제작대는 연구소에서), 작업장 레시피는 그 작업장 등급 제작대에서 */
    private void benchV3() {
        if (bench3) return;
        bench3 = true;
        boolean changed = plugin.recipes().all().values().removeIf(r -> {
            if (r.research == null || !r.research.startsWith("station:")) return false;
            StationType t = plugin.stationTypes().type(r.research.substring(8));
            return t != null && t.work == com.ch.play.pal.WorkType.CRAFT;
        });
        for (com.ch.play.station.CraftRecipe r : plugin.recipes().all().values()) {
            if (r.research == null || !r.research.startsWith("station:")) continue;
            StationType t = plugin.stationTypes().type(r.research.substring(8));
            if (t != null && r.tier != Math.max(1, Math.min(3, t.tier))) {
                r.tier = Math.max(1, Math.min(3, t.tier));
                changed = true;
            }
        }
        if (changed) plugin.recipes().save();
    }

    private void benchV2() {
        if (bench2) return;
        bench2 = true;
        boolean changed = false;
        for (TechEntry e : new ArrayList<>(entries.values())) changed |= ensureBench(e);
        if (changed) plugin.recipes().save();
    }

    private void defaults() {
        order2 = true;
        matAdded = true;
        def("recipe:강철", 1, 1);
        def("recipe:단단한판자", 1, 1);
        def("recipe:숯덩어리", 1, 1);
        def("recipe:정제된돌", 2, 1);
        def("recipe:천", 3, 1);
        def("recipe:금속판", 12, 2);
        def("recipe:가공한보석", 15, 2);
        def("recipe:튼튼한밧줄", 15, 2);
        def("recipe:마력주괴", 30, 3);
        matV2 = true;
        addResearchV3();
        research3 = true;
        def("foodbox", 1, 1, Material.OAK_PLANKS, 16);
        def("guestbook", 2, 1, Material.OAK_PLANKS, 8, Material.BOOK, 1);
        guestbookAdded = true;
        def("fishrod", 1, 1, Material.STICK, 3, Material.STRING, 2);
        fishrodAdded = true;
        def("expedition", 5, 2, Material.OAK_PLANKS, 16, Material.MAP, 1, Material.COMPASS, 1);
        expeditionAdded = true;
        def("station:벌목_하급", 1, 1, Material.OAK_LOG, 16, Material.COBBLESTONE, 8);
        def("station:채집_하급", 1, 1, Material.OAK_LOG, 16, Material.COBBLESTONE, 8);
        def("station:농사_하급", 3, 1, Material.OAK_LOG, 16, Material.WHEAT_SEEDS, 16);
        def("station:채광_하급", 1, 1, Material.OAK_LOG, 16, Material.COBBLESTONE, 32);
        def("station:제작_하급", 1, 1, Material.OAK_PLANKS, 32, Material.COBBLESTONE, 16);
        def("station:낚시_하급", 5, 1, Material.OAK_LOG, 16, Material.STRING, 8);

        def("station:벌목_중급", 10, 2, Material.SPRUCE_LOG, 32, Material.IRON_INGOT, 8);
        def("station:채집_중급", 10, 2, Material.SPRUCE_LOG, 32, Material.IRON_INGOT, 8);
        def("station:농사_중급", 12, 2, Material.SPRUCE_LOG, 32, Material.IRON_INGOT, 8);
        def("station:채광_중급", 12, 2, Material.SPRUCE_LOG, 32, Material.IRON_INGOT, 12);
        def("station:제작_중급", 14, 2, Material.SPRUCE_PLANKS, 48, Material.IRON_INGOT, 12);
        def("station:낚시_중급", 15, 2, Material.SPRUCE_LOG, 32, Material.IRON_INGOT, 8);

        def("station:벌목_상급", 20, 3, Material.DARK_OAK_LOG, 48, Material.GOLD_INGOT, 8, Material.DIAMOND, 2);
        def("station:채집_상급", 20, 3, Material.DARK_OAK_LOG, 48, Material.GOLD_INGOT, 8, Material.DIAMOND, 2);
        def("station:농사_상급", 22, 3, Material.DARK_OAK_LOG, 48, Material.GOLD_INGOT, 8, Material.DIAMOND, 2);
        def("station:채광_상급", 22, 3, Material.DARK_OAK_LOG, 48, Material.GOLD_INGOT, 12, Material.DIAMOND, 3);
        def("station:제작_상급", 25, 3, Material.DARK_OAK_PLANKS, 64, Material.GOLD_INGOT, 12, Material.DIAMOND, 3);
        def("station:낚시_상급", 25, 3, Material.DARK_OAK_LOG, 48, Material.GOLD_INGOT, 8, Material.DIAMOND, 2);
    }

    /** 레벨별 줄 (한 줄에 8개까지, 넘치면 같은 레벨로 한 줄 더) */
    public List<Map.Entry<Integer, List<TechEntry>>> rows() {
        TreeMap<Integer, List<TechEntry>> byLevel = new TreeMap<>();
        for (TechEntry e : entries.values()) byLevel.computeIfAbsent(e.level, k -> new ArrayList<>()).add(e);
        List<Map.Entry<Integer, List<TechEntry>>> out = new ArrayList<>();
        for (Map.Entry<Integer, List<TechEntry>> en : byLevel.entrySet()) {
            List<TechEntry> l = en.getValue();
            for (int i = 0; i < l.size(); i += 8) out.add(Map.entry(en.getKey(), new ArrayList<>(l.subList(i, Math.min(l.size(), i + 8)))));
        }
        return out;
    }

    // ------------------------------------------------------------------ 해금 · 만들기 (상자 창 · 모드 화면 공용)

    /** 설명 (비어 있으면 종류에 맞게) */
    public String description(TechEntry e) {
        if (e.desc != null && !e.desc.isEmpty()) return e.desc;
        Object[] perk = Perks.parse(e.ref);
        if (perk != null) return Perks.desc((Perks.Kind) perk[0], (Integer) perk[1]);
        if (e.ref.equals("remote_stations")) return "/작업장목록 으로 내 작업장 전체 상태(생산품 · 펠 배고픔 · 피로 · 가득 참)를 한 화면에서 봐요";
        if (e.ref.startsWith("buff_food:")) return "조리대에서 공격력 · 마력 · 체력이 오르는 버프 요리를 만들 수 있어요";
        if (e.ref.equals("sort_chest")) return "설치하면 반경 8칸 안의 내 작업장 생산품을 30초마다 이 상자로 옮겨요";
        if (e.ref.startsWith("sphere:")) return "펠을 잡는 공. 펠의 필요 등급 이상의 스피어로 잡을 수 있어요";
        if (e.ref.startsWith("knuckle:")) return "야생 펠을 때려 체력을 깎는 너클. 펠 등급보다 낮으면 피해가 25%만 들어가요";
        if (e.ref.equals("pal_breeder")) return "같은 종류 펠 두 마리로 알을 얻어요. 새끼는 부모 특성을 물려받아요";
        if (e.ref.equals("foodbox")) return "배고픈 펠이 알아서 음식을 꺼내 먹는 통";
        if (e.ref.equals("guestbook")) return "마을에 놀러 온 사람이 글을 남기는 방명록";
        if (e.ref.equals("expedition")) return "마을에 설치하고 우클릭해서 펠을 원정 보내 재료 · 골드 · 경험치를 모아요";
        if (e.ref.equals("fishrod")) return "연구하면 작업대에서 낚싯대를 만들 수 있어요. 물고기가 걸리면 L/R 을 빠르게!";
        if (e.ref.startsWith("station:")) {
            StationType t = plugin.stationTypes().type(e.ref.substring(8));
            if (t == null) return "";
            if (t.work == com.ch.play.pal.WorkType.CRAFT) return "제작 특성을 가진 펠을 배치하면 재료로 물건을 만들어 주는 건물";
            StringJoiner pj = new StringJoiner(", ");
            for (StationType.Product pr : t.products) pj.add(itemName(pr.item));
            return t.work.korean + " 특성을 가진 펠을 배치하면 " + (pj.length() == 0 ? "자원" : pj) + " 을(를) 생산하는 건물";
        }
        return "";
    }

    public static String itemName(ItemStack it) {
        if (it.hasItemMeta() && it.getItemMeta().hasDisplayName()) {
            return net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(it.getItemMeta().displayName());
        }
        return com.ch.play.Ko.name(it.getType());
    }

    public static int count(Player p, ItemStack like) {
        int n = 0;
        for (ItemStack it : p.getInventory().getStorageContents()) if (it != null && it.isSimilar(like)) n += it.getAmount();
        return n;
    }

    /** 해금. 실패하면 이유 */
    public String unlock(Player p, TechEntry e) {
        Data d = data(p);
        if (d.unlocked.contains(e.id)) return null;
        if (d.level < e.level) return "&c개척 레벨 " + e.level + "이 되어야 연구할 수 있어요.";
        Object[] perk = Perks.parse(e.ref);
        if (perk != null && (Integer) perk[1] > 1
                && Perks.tier(plugin, p.getUniqueId(), (Perks.Kind) perk[0]) < (Integer) perk[1] - 1)
            return "&c앞 단계(" + ((Perks.Kind) perk[0]).korean + " " + ((Integer) perk[1] - 1) + "단계)를 먼저 연구해야 해요.";
        if (d.points < e.points) return "&c연구 포인트가 부족해요. &7(" + d.points + "/" + e.points + ")";
        d.points -= e.points;
        d.unlocked.add(e.id);
        save(p.getUniqueId());
        p.playSound(p.getLocation(), org.bukkit.Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.6f, 1.2f);
        if (instant(e)) plugin.msg(p, "&a" + text(name(e)) + " &a연구 완료! &7효과가 바로 적용돼요.");
        else plugin.msg(p, "&a" + text(name(e)) + " &a연구 완료! &7이제 " + (benchRecipe(e) != null ? "제작대에서 " : "") + "만들 수 있어요."
                );
        if (e.ref.equals("fishrod")) plugin.fishing().discover(p);
        plugin.pioneer().sendHud(p);
        return null;
    }

    /** 만들기 (재료 · 골드). 실패하면 이유 */
    public String build(Player p, TechEntry e) {
        Data d = data(p);
        if (!d.unlocked.contains(e.id)) return "&c먼저 연구해야 해요.";
        if (instant(e)) return "&a이 연구는 만들 필요 없이 바로 적용돼요.";
        if (ensureBench(e)) plugin.recipes().save();
        com.ch.play.station.CraftRecipe bench = benchRecipe(e);
        if (bench != null) return "&e" + StationType.tierName(bench.tier) + " 제작대에서 만들 수 있어요.";
        ItemStack result = result(e);
        if (result == null) return "&c없어진 항목이에요.";
        for (ItemStack m : e.materials) {
            if (count(p, m) < m.getAmount()) return "&c재료가 부족해요: &f" + itemName(m) + " ×" + m.getAmount();
        }
        if (e.gold > 0) {
            if (!plugin.economy().ok() || plugin.economy().balance(p) < e.gold) return "&c골드가 부족해요. &7(" + Text.money(e.gold) + " 필요)";
            if (!plugin.economy().withdraw(p, e.gold)) return "&c골드를 내지 못했어요.";
        }
        for (ItemStack m : e.materials) p.getInventory().removeItem(m.clone());
        p.getInventory().addItem(result).values().forEach(r -> p.getWorld().dropItemNaturally(p.getLocation(), r));
        p.playSound(p.getLocation(), org.bukkit.Sound.BLOCK_ANVIL_USE, 0.4f, 1.4f);
        plugin.msg(p, "&a" + text(name(e)) + " &a을(를) 만들었어요.");
        if (plugin.guide() != null) plugin.guide().onBuild(p, e.ref);
        if (d.built.add(e.id)) plugin.pioneer().addExp(p, plugin.getConfig().getInt("pioneer.exp.first-build", 50), "처음 만들기");
        else save(p.getUniqueId());
        return null;
    }

    /** 만들 필요 없이 연구만으로 적용되는 것 */
    public static boolean instant(TechEntry e) {
        return e.ref.startsWith("perk:") || e.ref.equals("remote_stations") || e.ref.startsWith("buff_food:");
    }

    /** 이 ref 를 연구했는지 */
    public boolean has(java.util.UUID player, String ref) {
        Data d = data(player);
        for (TechEntry e : entries.values()) if (e.ref.equals(ref) && d.unlocked.contains(e.id)) return true;
        return false;
    }

    /** 이 ref 를 열어 주는 기술이 있는지 (없으면 잠금 없음) */
    public boolean exists(String ref) {
        for (TechEntry e : entries.values()) if (e.ref.equals(ref)) return true;
        return false;
    }

    private static int parseInt(String s) {
        try {
            return Integer.parseInt(s.trim());
        } catch (NumberFormatException e) {
            return 1;
        }
    }

    static String text(String s) {
        return Text.plainName(s);
    }
}
