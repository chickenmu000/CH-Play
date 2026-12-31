package com.ch.play.life;

import com.ch.play.CHPlay;
import com.ch.play.Text;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.io.File;
import java.io.IOException;
import java.util.*;

/**
 * 업적 (achievements.yml · achievement-data/<uuid>.yml)
 *  - 기록(type): 펠 포획 · 요리 · 낚시 · 쓰다듬기 · 산책 · 원정 · 상인 · 별조각 · 의뢰 ... (의뢰 진행과 같이 세요)
 *  - 상태(type): level(개척 레벨) · dex(도감) · couple_days · married · affinity(최고 친밀도)
 *  - 달성하면 칭호(CH-RPGcore) · 골드 · 개척 경험치
 *  /업적 : 목록 · /업적관리 리로드 | 확인 <닉>
 */
public final class AchievementService implements TabExecutor {

    public static final class Ach {
        public final String id;
        public String name, desc = "", type;
        public long goal = 1;
        public String titleId = "", titleDisplay = "";
        public double gold;
        public long exp;
        public Material icon = Material.BOOK;
        public boolean hidden;

        Ach(String id, String name, String type, long goal) {
            this.id = id;
            this.name = name;
            this.type = type;
            this.goal = goal;
        }
    }

    private static final Set<String> STATE = Set.of("level", "dex", "couple", "couple_days", "married", "affinity",
            "raid_bosses", "upgrade_max", "lines_max", "workers");

    private final CHPlay plugin;
    private final Map<String, Ach> list = new LinkedHashMap<>();
    private final Map<UUID, Map<String, Long>> counts = new HashMap<>();
    private final Map<UUID, Set<String>> done = new HashMap<>();
    /** 칭호까지 받은 업적 (CH-RPGcore 가 없거나 옛 버전이라 못 받았으면 나중에 다시 줘요) */
    private final Map<UUID, Set<String>> titled = new HashMap<>();

    public AchievementService(CHPlay plugin) {
        this.plugin = plugin;
    }

    // ------------------------------------------------------------------ 기록

    private Map<String, Long> counts(UUID id) {
        if (!counts.containsKey(id)) loadPlayer(id);
        return counts.get(id);
    }

    private Set<String> done(UUID id) {
        if (!done.containsKey(id)) loadPlayer(id);
        return done.get(id);
    }

    public int doneCount(UUID id) {
        int n = 0;
        for (String a : done(id)) if (list.containsKey(a)) n++;
        return n;
    }

    public int total() {
        return list.size();
    }

    public void add(Player p, String type, long n) {
        if (p == null || n <= 0) return;
        counts(p.getUniqueId()).merge(type, n, Long::sum);
        dirty.add(p.getUniqueId());
        check(p, type);
    }

    private final Set<UUID> dirty = new HashSet<>();

    public long value(Player p, Ach a) {
        UUID id = p.getUniqueId();
        return switch (a.type) {
            case "level" -> plugin.tech().data(p).level;
            case "dex" -> plugin.tech().data(p).caught.size();
            case "couple" -> plugin.couples() != null && plugin.couples().of(id) != null ? 1 : 0;
            case "couple_days" -> {
                var c = plugin.couples() == null ? null : plugin.couples().of(id);
                yield c == null ? 0 : (System.currentTimeMillis() - c.since) / 86_400_000L + 1;
            }
            case "married" -> {
                var c = plugin.couples() == null ? null : plugin.couples().of(id);
                yield c != null && c.married ? 1 : 0;
            }
            case "affinity" -> {
                int best = 0;
                for (var op : plugin.palStorage().get(id)) best = Math.max(best, com.ch.play.pal.CompanionService.affinityLevel(op));
                yield best;
            }
            case "raid_bosses" -> plugin.raids() == null ? 0 : plugin.raids().clearedBosses(id);
            case "upgrade_max" -> gearBest(p, true);
            case "lines_max" -> gearBest(p, false);
            case "workers" -> {
                long n = 0;
                if (plugin.stations() != null)
                    for (var st : plugin.stations().all()) for (var w : st.workers) if (id.equals(w.owner())) n++;
                yield n;
            }
            default -> counts(id).getOrDefault(a.type, 0L);
        };
    }

    /** 장비창 + 가방에서 가장 높은 강화 수치 (upgrade) 또는 감정 옵션 줄 수 */
    private long gearBest(Player p, boolean upgrade) {
        try {
            com.ch.rpgcore.CHRPGCore core = com.ch.rpgcore.CHRPGCore.get();
            if (core == null) return 0;
            List<ItemStack> items = new ArrayList<>(core.equipment().get(p.getUniqueId()).values());
            for (ItemStack it : p.getInventory().getContents()) if (it != null) items.add(it);
            long best = 0;
            for (ItemStack it : items) {
                if (it == null || it.getType().isAir()) continue;
                long v = upgrade ? com.ch.rpgcore.item.RpgItems.getEnhance(it) : com.ch.rpgcore.item.RpgItems.getOptions(it).size();
                best = Math.max(best, v);
            }
            return best;
        } catch (Throwable t) {
            return 0;
        }
    }

    /** type 이 null 이면 상태 업적 전부 */
    public void check(Player p, String type) {
        Set<String> d = done(p.getUniqueId());
        for (Ach a : list.values()) {
            if (d.contains(a.id)) continue;
            if (type != null && !a.type.equals(type)) continue;
            if (type == null && !STATE.contains(a.type)) continue;
            if (value(p, a) >= a.goal) complete(p, a);
        }
    }

    private void complete(Player p, Ach a) {
        done(p.getUniqueId()).add(a.id);
        dirty.add(p.getUniqueId());
        savePlayer(p.getUniqueId());
        p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.7f, 1.1f);
        p.showTitle(net.kyori.adventure.title.Title.title(Text.c("&6업적 달성!"), Text.c("&f" + a.name)));
        List<String> got = new ArrayList<>();
        if (a.gold > 0 && plugin.economy().ok()) {
            plugin.economy().deposit(p, a.gold);
            got.add("&6" + Text.money(a.gold) + " 골드");
        }
        if (a.exp > 0) {
            plugin.pioneer().addExp(p, a.exp, "업적");
            got.add("&b개척 경험치 " + a.exp);
        }
        if (!a.titleId.isEmpty() && grantTitle(p, a)) {
            got.add("&d칭호 " + a.titleDisplay);
            titled(p.getUniqueId()).add(a.id);
        }
        plugin.msg(p, "&6&l업적 달성! &f" + a.name + (got.isEmpty() ? "" : " &7→ " + String.join("&7, ", got)));
        if (plugin.getConfig().getBoolean("achievements.announce", true) && (!a.titleId.isEmpty())) {
            Bukkit.getServer().sendMessage(Text.c("&6[업적] &f" + p.getName() + " &7님이 &e" + a.name + " &7업적을 달성했어요!"));
        }
    }

    /** CH-RPGcore 칭호 주기 (없으면 만들어요) */
    private boolean grantTitle(Player p, Ach a) {
        var core = Bukkit.getPluginManager().getPlugin("CH-RPGcore");
        if (core == null || !core.isEnabled()) return false;
        try {
            Object social = core.getClass().getMethod("social").invoke(core);
            if (social == null) return false;
            social.getClass().getMethod("grant", UUID.class, String.class, String.class, String.class)
                    .invoke(social, p.getUniqueId(), a.titleId, a.titleDisplay, a.name + " 업적");
            return true;
        } catch (Throwable t) {
            plugin.getLogger().warning("칭호 지급 실패 (CH-RPGcore 버전 확인): " + t);
            return false;
        }
    }

    private Set<String> titled(UUID id) {
        if (!titled.containsKey(id)) loadPlayer(id);
        return titled.get(id);
    }

    /** 달성했는데 칭호를 못 받은 업적 → 다시 주기 */
    private void retryTitles(Player p) {
        Set<String> d = done(p.getUniqueId()), t = titled(p.getUniqueId());
        for (String id : d) {
            Ach a = list.get(id);
            if (a == null || a.titleId.isEmpty() || t.contains(id)) continue;
            if (!grantTitle(p, a)) return;
            t.add(id);
            dirty.add(p.getUniqueId());
        }
    }

    /** 1분마다: 상태 업적 · 못 받은 칭호 · 저장 */
    public void tick() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            check(p, null);
            retryTitles(p);
        }
        for (UUID id : new ArrayList<>(dirty)) savePlayer(id);
        dirty.clear();
    }

    // ------------------------------------------------------------------ 창

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (command.getName().equals("업적관리")) {
            if (!sender.hasPermission("chplay.admin")) return true;
            if (args.length >= 1 && args[0].equals("리로드")) {
                load();
                plugin.msg(sender, "&a업적을 다시 불러왔어요. (" + list.size() + "개)");
            } else if (args.length >= 2 && args[0].equals("확인")) {
                Player t = Bukkit.getPlayerExact(args[1]);
                if (t != null) {
                    check(t, null);
                    for (Ach a : list.values()) if (!STATE.contains(a.type)) check(t, a.type);
                    plugin.msg(sender, "&a" + t.getName() + " 업적을 다시 확인했어요.");
                }
            } else plugin.msg(sender, "&7/업적관리 리로드 · /업적관리 확인 <닉>");
            return true;
        }
        if (sender instanceof Player p) {
            check(p, null);
            new Gui(p, 0).open();
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!command.getName().equals("업적관리")) return List.of();
        if (args.length == 1) return List.of("리로드", "확인");
        List<String> out = new ArrayList<>();
        if (args.length == 2) Bukkit.getOnlinePlayers().forEach(p -> out.add(p.getName()));
        return out;
    }

    private final class Gui implements InventoryHolder, com.ch.play.station.StationMenu {
        private final Player viewer;
        private final int page;
        private final Inventory inv;

        Gui(Player viewer, int page) {
            this.viewer = viewer;
            this.page = page;
            this.inv = Bukkit.createInventory(this, 54, Text.c("&8업적"));
        }

        @Override
        public Inventory getInventory() { return inv; }

        void open() {
            render();
            viewer.openInventory(inv);
        }

        private List<Ach> shown() {
            Set<String> d = done(viewer.getUniqueId());
            List<Ach> l = new ArrayList<>();
            for (Ach a : list.values()) if (!a.hidden || d.contains(a.id)) l.add(a);
            return l;
        }

        void render() {
            inv.clear();
            Set<String> d = done(viewer.getUniqueId());
            List<Ach> l = shown();
            int per = 45;
            for (int i = 0; i < per; i++) {
                int idx = page * per + i;
                if (idx >= l.size()) break;
                Ach a = l.get(idx);
                boolean ok = d.contains(a.id);
                long v = Math.min(a.goal, value(viewer, a));
                int pct = (int) (v * 100 / Math.max(1, a.goal));
                List<String> lore = new ArrayList<>();
                if (!a.desc.isEmpty()) lore.add("&7" + a.desc);
                lore.add("");
                lore.add(ok ? "&a달성!" : com.ch.play.station.StationService.bar(pct) + " &f" + Text.money(v) + "&7/" + Text.money(a.goal));
                lore.add("");
                lore.add("&f보상:");
                if (!a.titleId.isEmpty()) lore.add("&7 · 칭호 " + a.titleDisplay);
                if (a.gold > 0) lore.add("&7 · &6" + Text.money(a.gold) + " 골드");
                if (a.exp > 0) lore.add("&7 · &b개척 경험치 " + a.exp);
                ItemStack it = Text.item(ok ? a.icon : Material.GRAY_DYE, (ok ? "&a✔ " : "&f") + a.name, lore);
                if (ok) {
                    ItemMeta m = it.getItemMeta();
                    m.setEnchantmentGlintOverride(true);
                    it.setItemMeta(m);
                }
                inv.setItem(i, it);
            }
            ItemStack line = Text.item(Material.BLACK_STAINED_GLASS_PANE, " ", List.of());
            for (int i = 45; i < 54; i++) inv.setItem(i, line);
            int got = 0;
            for (Ach a : list.values()) if (d.contains(a.id)) got++;
            inv.setItem(49, Text.item(Material.GOLDEN_HELMET, "&6업적 " + got + "&7/" + list.size(), List.of(
                    "&7업적을 달성하면 칭호를 받아요.", "&7칭호는 &f/칭호 &7에서 달 수 있어요.")));
            if (page > 0) inv.setItem(45, Text.item(Material.ARROW, "&e◀ 이전", List.of()));
            if ((page + 1) * per < l.size()) inv.setItem(53, Text.item(Material.ARROW, "&e다음 ▶", List.of()));
        }

        @Override
        public void click(Player p, int slot, ClickType click) {
            if (slot == 45 && page > 0) new Gui(p, page - 1).open();
            else if (slot == 53 && (page + 1) * 45 < shown().size()) new Gui(p, page + 1).open();
        }
    }

    // ------------------------------------------------------------------ 저장

    private File file(UUID id) {
        return new File(plugin.getDataFolder(), "achievement-data/" + id + ".yml");
    }

    private void loadPlayer(UUID id) {
        Map<String, Long> c = new HashMap<>();
        Set<String> d = new HashSet<>();
        Set<String> ti = new HashSet<>();
        File f = file(id);
        if (f.exists()) {
            YamlConfiguration y = YamlConfiguration.loadConfiguration(f);
            ConfigurationSection cs = y.getConfigurationSection("counts");
            if (cs != null) for (String k : cs.getKeys(false)) c.put(k, cs.getLong(k));
            d.addAll(y.getStringList("done"));
            ti.addAll(y.getStringList("titled"));
        }
        counts.put(id, c);
        done.put(id, d);
        titled.put(id, ti);
    }

    public void savePlayer(UUID id) {
        if (!counts.containsKey(id)) return;
        YamlConfiguration y = new YamlConfiguration();
        for (Map.Entry<String, Long> e : counts.get(id).entrySet()) y.set("counts." + e.getKey(), e.getValue());
        y.set("done", new ArrayList<>(done.get(id)));
        y.set("titled", new ArrayList<>(titled.getOrDefault(id, Set.of())));
        try {
            file(id).getParentFile().mkdirs();
            y.save(file(id));
        } catch (IOException e) {
            plugin.getLogger().warning("업적 저장 실패: " + e.getMessage());
        }
    }

    public void unload(UUID id) {
        savePlayer(id);
        counts.remove(id);
        done.remove(id);
        titled.remove(id);
    }

    public void saveAll() {
        for (UUID id : new ArrayList<>(counts.keySet())) savePlayer(id);
    }

    public void load() {
        list.clear();
        File f = new File(plugin.getDataFolder(), "achievements.yml");
        if (!f.exists()) {
            defaults();
            titlePack();
            combatPack();
            save();
            return;
        }
        YamlConfiguration y = YamlConfiguration.loadConfiguration(f);
        ConfigurationSection root = y.getConfigurationSection("achievements");
        if (root != null) for (String id : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(id);
            if (s == null) continue;
            Ach a = new Ach(id, s.getString("name", id), s.getString("type", "capture"), Math.max(1, s.getLong("goal", 1)));
            a.desc = s.getString("desc", "");
            a.titleId = s.getString("title.id", "");
            a.titleDisplay = s.getString("title.display", "");
            a.gold = s.getDouble("gold", 0);
            a.exp = s.getLong("exp", 0);
            a.hidden = s.getBoolean("hidden", false);
            Material m = Material.matchMaterial(s.getString("icon", "BOOK"));
            a.icon = m == null ? Material.BOOK : m;
            list.put(id, a);
        }
        boolean ch = titlePack();
        ch |= combatPack();
        // 펠이 34종뿐이라 도감 50종은 못 깨요 → 30종
        Ach master = list.get("dex_50");
        if (master != null && master.goal == 50) {
            master.goal = 30;
            master.desc = "도감에 펠 30종류";
            ch = true;
        }
        if (ch) save();
    }

    /** 픽셀아트 칭호: 새 업적을 넣고, 칭호 표시를 그림으로 바꿔요. 바뀌었으면 true */
    private boolean titlePack() {
        boolean ch = false;
        Object[][] add = {
            {"fish_1", "첫 입질", "물고기를 처음 낚아요", "fish", 1L, Material.COD, "nibble", 500.0, 50L},
            {"fish_300", "꼬마 강태공", "물고기를 300마리 낚아요", "fish", 300L, Material.TROPICAL_FISH, "little_angler", 8000.0, 800L},
            {"cook_1000", "냠냠 대장", "요리를 1000번 완성해요", "cook", 1000L, Material.CAKE, "yum_chief", 30000.0, 3000L},
            {"kill_100", "몬스터 퇴치반", "몬스터를 100마리 잡아요", "kill", 100L, Material.IRON_SWORD, "monster_buster", 3000.0, 300L},
            {"kill_1000", "용감한 병아리", "몬스터를 1000마리 잡아요", "kill", 1000L, Material.DIAMOND_SWORD, "brave_chick", 20000.0, 2000L},
            {"mine_500", "반짝반짝 광부", "광석을 500개 캐요", "mine", 500L, Material.IRON_PICKAXE, "sparkle_miner", 5000.0, 500L},
            {"mine_3000", "두더지 왕", "광석을 3000개 캐요", "mine", 3000L, Material.DIAMOND_PICKAXE, "mole_king", 25000.0, 2500L},
            {"harvest_300", "새싹 농부", "다 자란 작물을 300번 수확해요", "harvest", 300L, Material.WHEAT_SEEDS, "sprout_farmer", 3000.0, 300L},
            {"harvest_3000", "황금 들판", "다 자란 작물을 3000번 수확해요", "harvest", 3000L, Material.HAY_BLOCK, "golden_field", 20000.0, 2000L},
            {"enchant_10", "반짝이 마법사", "인챈트를 10번 부여해요", "enchant", 10L, Material.ENCHANTING_TABLE, "sparkle_mage", 5000.0, 500L},
            {"camp_30", "모닥불 친구", "친구와 모닥불 곁에서 30분 쉬어요", "camp", 30L, Material.CAMPFIRE, "", 3000.0, 300L},
            {"camp_300", "캠핑 마스터", "친구와 모닥불 곁에서 300분 쉬어요", "camp", 300L, Material.SOUL_CAMPFIRE, "", 20000.0, 2000L},
            {"marshmallow_50", "마시멜로 장인", "마시멜로를 50번 맛있게 구워요", "marshmallow", 50L, Material.COOKIE, "", 5000.0, 500L},
            {"note_1000", "꼬마 음악가", "악기로 음을 1000번 연주해요", "note", 1000L, Material.NOTE_BLOCK, "", 3000.0, 300L},
            {"ensemble_30", "우리는 합주단", "다른 사람과 함께 30분 합주해요", "ensemble", 30L, Material.JUKEBOX, "", 10000.0, 1000L},
            {"raid_1", "첫 레이드", "레이드를 처음 클리어해요", "raid", 1L, Material.IRON_SWORD, "", 5000.0, 500L},
            {"raid_50", "레이드 베테랑", "레이드를 50번 클리어해요", "raid", 50L, Material.NETHERITE_SWORD, "", 50000.0, 5000L},
            {"trade_10", "꼬마 상인", "다른 사람과 10번 거래해요", "trade", 10L, Material.EMERALD, "little_merchant", 3000.0, 300L},
        };
        for (Object[] r : add) {
            if (list.containsKey((String) r[0])) continue;
            Ach a = new Ach((String) r[0], (String) r[1], (String) r[3], (Long) r[4]);
            a.desc = (String) r[2];
            a.icon = (Material) r[5];
            a.titleId = (String) r[6];
            a.gold = (Double) r[7];
            a.exp = (Long) r[8];
            list.put(a.id, a);
            ch = true;
        }
        for (Ach a : list.values()) {
            String g = a.titleId.isEmpty() ? null : TitlePack.glyph(a.titleId);
            if (g != null && !g.equals(a.titleDisplay)) {
                a.titleDisplay = g;
                ch = true;
            }
        }
        return ch;
    }

    /** 전투 · 성장 업적 (레이드 · 강화 · 감정 · 작업장 · 의뢰 · 가이드). 없는 것만 넣어요. 바뀌었으면 true */
    private boolean combatPack() {
        boolean ch = false;
        Object[][] add = {
            // id, 이름, 설명, type, goal, 아이콘, 칭호ID, 칭호, 골드, 경험치, 숨김
            {"raid_all", "심연 정복자", "레이드 보스 11마리를 모두 클리어해요", "raid_bosses", 11L, Material.DRAGON_HEAD, "abyss_conqueror", "&5[심연 정복자]", 100000.0, 10000L, false},
            {"upgrade_100", "강화 중독", "장비 강화를 100번 시도해요", "upgrade", 100L, Material.ANVIL, "upgrade_addict", "&7[강화 중독]", 10000.0, 1000L, false},
            {"upgrade_10", "대장장이의 친구", "+10 장비를 만들어요", "upgrade_max", 10L, Material.IRON_INGOT, "smith_friend", "&e[대장장이의 친구]", 10000.0, 1000L, false},
            {"upgrade_20", "전설의 대장장이", "+20 장비를 만들어요", "upgrade_max", 20L, Material.NETHERITE_INGOT, "legend_smith", "&6[전설의 대장장이]", 50000.0, 5000L, false},
            {"appraise_50", "감정사", "장비를 50번 감정해요", "appraise", 50L, Material.AMETHYST_CLUSTER, "appraiser", "&d[감정사]", 20000.0, 2000L, false},
            {"lines_5", "완벽주의자", "감정 옵션 5줄 장비를 만들어요", "lines_max", 5L, Material.END_CRYSTAL, "perfectionist", "&d[완벽주의자]", 50000.0, 5000L, true},
            {"collect_1000", "작업반장", "작업장 생산품을 1000개 받아요", "collect", 1000L, Material.CHEST, "foreman", "&a[작업반장]", 10000.0, 1000L, false},
            {"workers_10", "공장장", "펠 10마리를 동시에 일 시켜요", "workers", 10L, Material.BLAST_FURNACE, "factory_boss", "&a[공장장]", 20000.0, 2000L, false},
            {"daily_100", "의뢰 해결사", "의뢰를 100개 완료해요", "daily", 100L, Material.KNOWLEDGE_BOOK, "fixer", "&e[의뢰 해결사]", 20000.0, 2000L, false},
            {"guide_done", "모범생", "가이드 퀘스트를 끝까지 마쳐요", "guide", 1L, Material.BOOK, "model_student", "&a[모범생]", 3000.0, 300L, false},
            {"catch_1000", "펠 사냥왕", "펠을 1000마리 잡아요", "capture", 1000L, Material.NETHER_STAR, "pal_king", "&b[펠 사냥왕]", 50000.0, 5000L, false},
        };
        for (Object[] r : add) {
            if (list.containsKey((String) r[0])) continue;
            Ach a = new Ach((String) r[0], (String) r[1], (String) r[3], (Long) r[4]);
            a.desc = (String) r[2];
            a.icon = (Material) r[5];
            a.titleId = (String) r[6];
            a.titleDisplay = (String) r[7];
            a.gold = (Double) r[8];
            a.exp = (Long) r[9];
            a.hidden = (Boolean) r[10];
            list.put(a.id, a);
            ch = true;
        }
        // 예전 레이드 업적에 칭호 붙이기 (칭호가 비어 있을 때만)
        String[][] titles = {{"raid_1", "raid_rookie", "&c[레이드 입문]"}, {"raid_50", "raid_veteran", "&4[베테랑]"}};
        for (String[] t : titles) {
            Ach a = list.get(t[0]);
            if (a != null && a.titleId.isEmpty()) {
                a.titleId = t[1];
                a.titleDisplay = t[2];
                ch = true;
            }
        }
        return ch;
    }

    public void save() {
        YamlConfiguration y = new YamlConfiguration();
        y.options().setHeader(List.of("업적. 바꾼 뒤 /업적관리 리로드",
                "type (기록): capture 펠 포획 · cook 요리 · fish 낚시 · fishsell 물고기 판매 · pet 쓰다듬기 · walk 산책(칸)",
                "              expedition 원정 · merchant 상인 구매 · stardust 별조각 · daily 의뢰 완료 · guestbook 방명록 · like 좋아요 · kill 처치",
                "              craft 제작 · collect 생산품 받기 · mine 광석 · harvest 작물 수확 · enchant 인챈트 · trade 거래 · camp 친구와 모닥불(분) · marshmallow 마시멜로 굽기 · note 악기 음 · ensemble 합주(분) · raid 레이드 클리어 · upgrade 강화 시도 · appraise 감정 · guide 가이드 완료",
                "type (상태): level 개척 레벨 · dex 도감 · couple 커플 · couple_days 커플 일수 · married 결혼 · affinity 최고 친밀도",
                "              raid_bosses 클리어한 레이드 보스 수 · upgrade_max 최고 강화 · lines_max 최고 감정 줄 수 · workers 동시에 일하는 펠",
                "title.id / title.display: CH-RPGcore 칭호 (없으면 자동으로 만들어요)"));
        for (Ach a : list.values()) {
            String b = "achievements." + a.id + ".";
            y.set(b + "name", a.name);
            y.set(b + "desc", a.desc);
            y.set(b + "type", a.type);
            y.set(b + "goal", a.goal);
            y.set(b + "icon", a.icon.name());
            if (!a.titleId.isEmpty()) {
                y.set(b + "title.id", a.titleId);
                y.set(b + "title.display", a.titleDisplay);
            }
            if (a.gold > 0) y.set(b + "gold", a.gold);
            if (a.exp > 0) y.set(b + "exp", a.exp);
            if (a.hidden) y.set(b + "hidden", true);
        }
        try {
            plugin.getDataFolder().mkdirs();
            y.save(new File(plugin.getDataFolder(), "achievements.yml"));
        } catch (IOException e) {
            plugin.getLogger().warning("achievements.yml 저장 실패: " + e.getMessage());
        }
    }

    private Ach def(String id, String name, String desc, String type, long goal, Material icon, String tid, String tdisp, double gold, long exp) {
        Ach a = new Ach(id, name, type, goal);
        a.desc = desc;
        a.icon = icon;
        a.titleId = tid;
        a.titleDisplay = tdisp;
        a.gold = gold;
        a.exp = exp;
        list.put(id, a);
        return a;
    }

    private void defaults() {
        def("first_catch", "첫 만남", "펠을 처음 잡아요", "capture", 1, Material.SNOWBALL, "", "", 500, 50);
        def("catch_50", "펠 수집가", "펠을 50마리 잡아요", "capture", 50, Material.ENDER_PEARL, "collector", "&a[펠 수집가]", 3000, 300);
        def("catch_300", "펠 사냥꾼", "펠을 300마리 잡아요", "capture", 300, Material.ENDER_EYE, "hunter", "&b[펠 사냥꾼]", 15000, 1000);
        def("dex_20", "펠 박사", "도감에 펠 20종류", "dex", 20, Material.BOOK, "pal_doctor", "&b[펠 박사]", 5000, 500);
        def("dex_50", "펠 마스터", "도감에 펠 30종류", "dex", 30, Material.ENCHANTED_BOOK, "pal_master", "&d[펠 마스터]", 20000, 2000);
        def("level_10", "개척자", "개척 레벨 10", "level", 10, Material.COMPASS, "pioneer", "&b[개척자]", 5000, 0);
        def("level_30", "전설의 개척자", "개척 레벨 30", "level", 30, Material.RECOVERY_COMPASS, "legend_pioneer", "&6[전설의 개척자]", 30000, 0);
        def("cook_50", "요리사", "요리를 50번 완성해요", "cook", 50, Material.SMOKER, "chef", "&6[요리사]", 3000, 300);
        def("cook_300", "마을 셰프", "요리를 300번 완성해요", "cook", 300, Material.CAKE, "master_chef", "&6[마을 셰프]", 15000, 1000);
        def("fish_100", "낚시왕", "물고기를 100마리 낚아요", "fish", 100, Material.FISHING_ROD, "angler", "&3[낚시왕]", 3000, 300);
        def("fish_1000", "바다의 주인", "물고기를 1000마리 낚아요", "fish", 1000, Material.HEART_OF_THE_SEA, "sea_lord", "&9[바다의 주인]", 20000, 2000);
        def("pet_100", "펠 바라기", "일하는 펠을 100번 쓰다듬어요", "pet", 100, Material.BONE, "pal_lover", "&d[펠 바라기]", 2000, 200);
        def("walk_5000", "산책왕", "펠과 5000칸 산책해요", "walk", 5000, Material.LEAD, "walker", "&a[산책왕]", 5000, 500);
        def("affinity_10", "단짝", "펠 한 마리와 친밀도 10레벨", "affinity", 10, Material.POPPY, "best_friend", "&d[단짝]", 10000, 1000);
        def("expedition_30", "모험가", "원정을 30번 다녀와요", "expedition", 30, Material.MAP, "adventurer", "&e[모험가]", 5000, 500);
        def("merchant_20", "단골손님", "떠돌이 상인에게 20번 사요", "merchant", 20, Material.EMERALD, "regular", "&2[단골손님]", 3000, 300);
        def("daily_30", "성실한 일꾼", "의뢰를 30개 완료해요", "daily", 30, Material.WRITABLE_BOOK, "hard_worker", "&e[성실한 일꾼]", 5000, 500);
        def("star_10", "별 줍는 사람", "별조각을 10개 주워요", "stardust", 10, Material.AMETHYST_SHARD, "star_picker", "&e[별 줍는 사람]", 2000, 200);
        def("star_100", "별의 아이", "별조각을 100개 주워요", "stardust", 100, Material.NETHER_STAR, "star_child", "&#FFE066[별의 아이]", 15000, 1500);
        def("couple", "사랑꾼", "커플이 돼요", "couple", 1, Material.POPPY, "sweetheart", "&c[사랑꾼]", 1000, 100);
        def("couple_100", "백일 커플", "커플 100일", "couple_days", 100, Material.ROSE_BUSH, "day100", "&#FF7AB6[백일]", 10000, 500);
        def("married", "신혼부부", "결혼해요", "married", 1, Material.DIAMOND, "newlywed", "&#FF7AB6[신혼부부]", 5000, 500);
        Ach h = def("star_night", "소원을 빌어요", "유성우의 밤에 별조각을 한 번에 5개 이상 모아요", "star_night", 1, Material.FIREWORK_STAR, "wisher", "&#B9A7FF[소원]", 3000, 300);
        h.hidden = true;
    }
}
