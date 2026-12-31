package com.ch.play.station;

import com.ch.play.CHPlay;
import com.ch.play.Mythic;
import com.ch.play.Text;
import com.ch.play.land.Plot;
import com.ch.play.pal.OwnedPal;
import com.ch.play.pal.PalType;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

import java.io.File;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 설치된 작업장 (stations.yml) · 1초마다 생산
 *
 * 속도 = 배치된 펠마다 (1 + (작업 레벨 - 1) × 0.15) 를 더한 값
 * 근처(32칸)에 아무도 없으면 펠 몹 · 글씨는 치우고 계산만 해요 (속도는 config station.away-speed, 기본 1 = 그대로).
 * 보관함(5칸)이 가득 차면 생산을 멈추고 "가득 찼어요" 를 띄워요.
 */
public final class StationService {

    public static final int STORAGE = 5;

    /** 작업장 종류별 보관함 칸 수 (낚시터는 물고기가 안 겹쳐서 크게) */
    public int storageSize(StationType t) {
        if (t != null && t.work == com.ch.play.pal.WorkType.FISH)
            return Math.max(STORAGE, Math.min(27, plugin.getConfig().getInt("station.fish-storage", 15)));
        return STORAGE;
    }

    /** 보관함 크기 맞추기 (줄어들 땐 넘친 아이템을 버리지 않고 그대로 둬요) */
    public void fitStorage(Station st, StationType t) {
        int want = storageSize(t) + com.ch.play.tech.Perks.tier(plugin, st.owner, com.ch.play.tech.Perks.Kind.STORAGE);
        if (st.storage.length >= want) return;
        st.storage = Arrays.copyOf(st.storage, want);
    }
    public static final int INPUT = 9;
    private static final double NEAR = 32;

    private final CHPlay plugin;
    private final Map<String, Station> stations = new LinkedHashMap<>();
    private final NamespacedKey workerKey;
    private final NamespacedKey modelKey;
    private final WorkFx fx;
    private BukkitTask task;
    private int saveTimer;
    private boolean dirty;

    public StationService(CHPlay plugin) {
        this.plugin = plugin;
        this.workerKey = new NamespacedKey(plugin, "worker");
        this.modelKey = new NamespacedKey(plugin, "station_model");
        this.fx = new WorkFx(plugin);
    }

    public Collection<Station> all() { return stations.values(); }
    public void markDirty() { dirty = true; }
    public Station get(String key) { return key == null ? null : stations.get(key); }
    public Station at(Block b) { return b == null ? null : stations.get(Station.key(b)); }

    /** 작업장 펠 몹 · 글씨인지 (야생 펠로 치지 않아요) */
    public boolean isWorker(Entity e) {
        return e != null && (e.getPersistentDataContainer().has(workerKey, PersistentDataType.BYTE)
                || e.getPersistentDataContainer().has(modelKey, PersistentDataType.STRING));
    }

    /** 일하는 펠 몹이면 그 펠 (아니면 null) */
    public Station.Worker workerOf(Entity e) {
        if (e == null || !e.getPersistentDataContainer().has(workerKey, PersistentDataType.BYTE)) return null;
        for (Station st : stations.values()) {
            for (Map.Entry<UUID, Entity> m : st.mobs.entrySet()) {
                if (m.getValue() != e && !m.getValue().getUniqueId().equals(e.getUniqueId())) continue;
                for (Station.Worker wk : st.workers) if (wk.pal().equals(m.getKey())) return wk;
            }
        }
        return null;
    }

    /** 작업장 모델 몹이면 그 작업장 */
    public Station modelStation(Entity e) {
        if (e == null) return null;
        String k = e.getPersistentDataContainer().get(modelKey, PersistentDataType.STRING);
        return k == null ? null : stations.get(k);
    }

    private StationRegistry reg() { return plugin.stationTypes(); }

    public static double speed(int level) {
        return 1 + (Math.max(1, level) - 1) * 0.15;
    }

    public int level(Station.Worker w, StationType t) {
        return levelOf(plugin.pals().type(w.type()), t);
    }

    /** 펠의 이 작업장 레벨 (목장: 생산품이 있는 펠만, 레벨 없으면 1) */
    public static int levelOf(PalType pt, StationType t) {
        if (pt == null || t == null) return 0;
        if (t.work == com.ch.play.pal.WorkType.RANCH) return pt.ranch.isEmpty() ? 0 : Math.max(1, pt.works.getOrDefault(t.work, 1));
        return pt.works.getOrDefault(t.work, 0);
    }

    public int countIn(Plot plot) {
        int n = 0;
        for (Station s : stations.values()) if (plot.world.equals(s.world) && plot.contains(s.x, s.z)) n++;
        return n;
    }

    // ------------------------------------------------------------------ 설치 · 철거

    public Station place(StationType t, Block b, Player p) {
        Station st = new Station(t.id, b.getWorld().getName(), b.getX(), b.getY(), b.getZ(), p.getUniqueId());
        fitStorage(st, t);
        stations.put(st.key, st);
        save();
        return st;
    }

    /** 작업장을 없애요. 펠은 주인 상자로 돌아가고, drop 이면 작업장 아이템 · 보관함을 떨어뜨려요. */
    public void remove(Station st, boolean drop) {
        despawn(st);
        removeModel(st);
        purgeModel(st);
        for (Station.Worker w : new ArrayList<>(st.workers)) release(w, st.hunger(w.pal()));
        st.workers.clear();
        st.hunger.clear();
        stations.remove(st.key);
        Location c = st.center();
        if (drop && c != null) {
            StationType t = reg().type(st.typeId);
            if (t != null) c.getWorld().dropItemNaturally(c, reg().item(t, 1));
            for (ItemStack it : st.storage) if (it != null && !it.getType().isAir()) c.getWorld().dropItemNaturally(c, it);
            for (ItemStack it : st.input) if (it != null && !it.getType().isAir()) c.getWorld().dropItemNaturally(c, it);
        }
        Arrays.fill(st.storage, null);
        Arrays.fill(st.input, null);
        save();
    }

    // ------------------------------------------------------------------ 펠 배치

    /** 배치 가능하면 null, 아니면 이유 */
    public String canAssign(Station st, OwnedPal pal) {
        StationType t = reg().type(st.typeId);
        if (t == null) return "&c없어진 작업장 종류예요.";
        if (st.workers.size() >= t.slots) return "&c펠 칸이 꽉 찼어요.";
        if (pal.station != null && !pal.station.isEmpty()) return "&c이미 다른 작업장에서 일하고 있어요.";
        if (plugin.expeditions().awayAny(pal.id)) return "&c원정 중인 펠은 배치할 수 없어요.";
        PalType pt = plugin.pals().type(pal.type);
        int lv = levelOf(pt, t);
        if (t.work == com.ch.play.pal.WorkType.RANCH && lv <= 0) return "&c목장에서 지낼 수 있는 펠이 아니에요. &7(목장 펠만 배치할 수 있어요)";
        if (lv < t.level) return "&c" + t.work.korean + " " + t.level + "레벨 이상인 펠만 배치할 수 있어요.";
        return null;
    }

    public boolean assign(Station st, OwnedPal pal, UUID owner) {
        if (canAssign(st, pal) != null) return false;
        plugin.fatigue().settle(pal);
        pal.station = st.key;
        st.workers.add(new Station.Worker(pal.id, owner, pal.type));
        st.hunger.put(pal.id, pal.hunger);
        plugin.palStorage().save(owner);
        save();
        return true;
    }

    public void unassign(Station st, Station.Worker w) {
        st.workers.remove(w);
        Entity m = st.mobs.remove(w.pal());
        if (m != null) m.remove();
        release(w, st.hunger(w.pal()));
        st.hunger.remove(w.pal());
        save();
    }

    /** 펠을 주인 상자로 돌려보내요 (주인이 없으면 파일만 고쳐요) */
    private void release(Station.Worker w, double hunger) {
        plugin.fatigue().leaveBed(w.pal());
        List<OwnedPal> list = plugin.palStorage().get(w.owner());
        for (OwnedPal p : list) if (p.id.equals(w.pal())) {
            p.station = "";
            p.hunger = hunger;
        }
        if (Bukkit.getPlayer(w.owner()) == null) plugin.palStorage().unload(w.owner());
        else plugin.palStorage().save(w.owner());
    }

    /** 작업장이 없어진 펠은 풀어줘요 */
    public void fixPal(OwnedPal p) {
        if (p.station != null && !p.station.isEmpty()) {
            Station st = stations.get(p.station);
            boolean there = false;
            if (st != null) for (Station.Worker w : st.workers) if (w.pal().equals(p.id)) there = true;
            if (!there) p.station = "";
        }
        plugin.fatigue().settle(p);
    }

    /** 펠의 지금 배고픔 (일하는 중이면 작업장 값) */
    public double hungerOf(OwnedPal p) {
        Station st = p.station == null ? null : stations.get(p.station);
        return st != null ? st.hunger(p.id) : p.hunger;
    }

    public String stationName(String key) {
        Station st = stations.get(key);
        StationType t = st == null ? null : reg().type(st.typeId);
        return t == null ? "작업장" : Text.plainName(t.name);
    }

    // ------------------------------------------------------------------ 보관함

    private static boolean fits(ItemStack[] storage, ItemStack it) {
        for (ItemStack s : storage) {
            if (s == null || s.getType().isAir()) return true;
            if (s.isSimilar(it) && s.getAmount() < s.getMaxStackSize()) return true;
        }
        return false;
    }

    private static void add(ItemStack[] storage, ItemStack it) {
        int left = it.getAmount();
        for (ItemStack s : storage) {
            if (left <= 0) return;
            if (s != null && s.isSimilar(it) && s.getAmount() < s.getMaxStackSize()) {
                int put = Math.min(left, s.getMaxStackSize() - s.getAmount());
                s.setAmount(s.getAmount() + put);
                left -= put;
            }
        }
        for (int i = 0; i < storage.length && left > 0; i++) {
            if (storage[i] == null || storage[i].getType().isAir()) {
                ItemStack c = it.clone();
                int put = Math.min(left, c.getMaxStackSize());
                c.setAmount(put);
                storage[i] = c;
                left -= put;
            }
        }
    }

    /** 낚시터가 내가 등록한 물고기를 잡는지 */
    public boolean customFish(StationType t) {
        return t != null && t.work == com.ch.play.pal.WorkType.FISH && plugin.fishing() != null && plugin.getConfig().getBoolean("station.fish-custom", true);
    }

    /** 생산품 목록에 보일 아이콘 (내가 등록한 물고기) */
    public static ItemStack customFishIcon() {
        return com.ch.play.Text.item(org.bukkit.Material.TROPICAL_FISH, "&b물고기 (등록한 물고기 중 랜덤)", java.util.List.of("&7등급이 높은 낚시터일수록 좋은 물고기가 잘 나와요"));
    }

    private boolean full(Station st, StationType t) {
        if (t.work == com.ch.play.pal.WorkType.CRAFT) {
            CraftRecipe r = plugin.recipes().get(st.recipe);
            return r != null && !fits(st.storage, r.result);
        }
        if (t.work == com.ch.play.pal.WorkType.FISH && plugin.fishing() != null && plugin.getConfig().getBoolean("station.fish-custom", true)) {
            for (ItemStack it : st.storage) if (it == null || it.getType().isAir()) return false;
            return true;
        }
        if (t.products.isEmpty()) return false;
        for (StationType.Product p : t.products) if (p.item != null && fits(st.storage, p.item)) return false;
        return true;
    }

    /** 보관함이 바뀌었을 때 (꺼냈을 때) */
    public void changed(Station st) {
        StationType t = reg().type(st.typeId);
        st.full = t != null && full(st, t);
        dirty = true;
    }

    // ------------------------------------------------------------------ 제작대

    private static int count(ItemStack[] items, ItemStack like) {
        int n = 0;
        for (ItemStack it : items) if (Materials.matches(it, like)) n += it.getAmount();
        return n;
    }

    public static boolean hasIngredients(ItemStack[] input, CraftRecipe r) {
        for (ItemStack ing : r.ingredients) if (count(input, ing) < ing.getAmount()) return false;
        return true;
    }

    private static void consume(ItemStack[] input, CraftRecipe r) {
        for (ItemStack ing : r.ingredients) {
            int left = ing.getAmount();
            for (int i = 0; i < input.length && left > 0; i++) {
                ItemStack it = input[i];
                if (!Materials.matches(it, ing)) continue;
                int take = Math.min(left, it.getAmount());
                it.setAmount(it.getAmount() - take);
                if (it.getAmount() <= 0) input[i] = null;
                left -= take;
            }
        }
    }

    /** 재료 칸에 넣기 (남은 아이템, 다 들어가면 null) */
    public ItemStack putInput(Station st, ItemStack it) {
        ItemStack[] tmp = st.input;
        int before = it.getAmount();
        ItemStack copy = it.clone();
        int left = copy.getAmount();
        for (ItemStack s : tmp) {
            if (left <= 0) break;
            if (s != null && s.isSimilar(copy) && s.getAmount() < s.getMaxStackSize()) {
                int put = Math.min(left, s.getMaxStackSize() - s.getAmount());
                s.setAmount(s.getAmount() + put);
                left -= put;
            }
        }
        for (int i = 0; i < tmp.length && left > 0; i++) {
            if (tmp[i] == null || tmp[i].getType().isAir()) {
                ItemStack c = copy.clone();
                int put = Math.min(left, c.getMaxStackSize());
                c.setAmount(put);
                tmp[i] = c;
                left -= put;
            }
        }
        dirty = true;
        if (left == before) return it;
        if (left <= 0) return null;
        ItemStack rest = it.clone();
        rest.setAmount(left);
        return rest;
    }

    /** 만들 개수 정하기 (0 = 계속). 만든 개수는 처음부터 다시 세요 */
    public void setGoal(Station st, int goal) {
        st.goal = Math.max(0, Math.min(999, goal));
        st.made = 0;
        changed(st);
    }

    /** 목표까지 더 만들 개수 (계속 모드면 -1) */
    public static int remaining(Station st) {
        return st.goal <= 0 ? -1 : Math.max(0, st.goal - st.made);
    }

    /** 이 제작대에서 지금 만들 수 없는 이유 (만들 수 있으면 null) */
    private String craftBlocked(Station st, StationType t) {
        CraftRecipe r = plugin.recipes().get(st.recipe);
        if (r == null) return "&e레시피를 고르세요";
        if (r.tier > t.tier) return "&c이 제작대 등급으로는 못 만들어요";
        if (st.goal > 0 && st.made >= st.goal) return "&a" + st.goal + "개를 다 만들었어요";
        if (!hasIngredients(st.input, r)) return "&e재료가 부족해요";
        return null;
    }

    /** 펠 결정: 일하는 펠마다 희귀도별 확률 (일반 0.5% ~ 전설 3%) */
    private void palCrystal(Station st) {
        if (!plugin.getConfig().getBoolean("station.pal-crystal.enabled", true)) return;
        double per = plugin.getConfig().getDouble("station.pal-crystal.per-rarity", 0.5)
                * (1 + 0.2 * com.ch.play.tech.Perks.tier(plugin, st.owner, com.ch.play.tech.Perks.Kind.CRYSTAL));
        ThreadLocalRandom r = ThreadLocalRandom.current();
        for (Station.Worker w : st.workers) {
            PalType pt = plugin.pals().type(w.type());
            int rar = pt == null ? 1 : Math.max(1, Math.min(6, pt.rarity));
            if (r.nextDouble() * 100 < per * rar) add(st.storage, Materials.palCrystal(1));
        }
    }

    private void produce(Station st, StationType t) {
        if (st.active) fx.done(st, t, st.bukkitWorld());
        palCrystal(st);
        if (t.work == com.ch.play.pal.WorkType.CRAFT) {
            CraftRecipe cr = plugin.recipes().get(st.recipe);
            if (cr != null && hasIngredients(st.input, cr)) {
                consume(st.input, cr);
                if (st.goal > 0) st.made++;
                add(st.storage, cr.result.clone());
                if (st.luck > 0 && ThreadLocalRandom.current().nextDouble() < st.luck) add(st.storage, cr.result.clone());
            }
            st.full = full(st, t);
            return;
        }
        ThreadLocalRandom r = ThreadLocalRandom.current();
        if (t.work == com.ch.play.pal.WorkType.RANCH) {
            // 목장: 일하는 펠마다 자기 생산품
            for (String type : st.producing) {
                PalType pt = plugin.pals().type(type);
                if (pt == null) continue;
                for (PalType.RanchDrop d : pt.ranch) {
                    if (r.nextDouble() * 100 >= d.chance()) continue;
                    ItemStack it = plugin.pals().ranchItem(d);
                    if (it == null) continue;
                    it.setAmount(Math.min(it.getMaxStackSize(), d.min() + (d.max() > d.min() ? r.nextInt(d.max() - d.min() + 1) : 0)));
                    add(st.storage, it);
                    if (st.luck > 0 && r.nextDouble() < st.luck) add(st.storage, it.clone());
                }
            }
            st.full = full(st, t);
            return;
        }
        if (t.work == com.ch.play.pal.WorkType.FISH && plugin.fishing() != null && plugin.getConfig().getBoolean("station.fish-custom", true)) {
            String owner = Bukkit.getOfflinePlayer(st.owner).getName();
            ItemStack fish = plugin.fishing().stationCatch(t.tier, owner == null ? "?" : owner);
            if (fish != null) {
                add(st.storage, fish);
                if (st.luck > 0 && r.nextDouble() < st.luck) {
                    ItemStack more = plugin.fishing().stationCatch(t.tier, owner == null ? "?" : owner);
                    if (more != null) add(st.storage, more);
                }
                st.full = full(st, t);
                return;
            }
        }
        for (StationType.Product p : t.products) {
            if (p.item == null || p.item.getType().isAir()) continue;
            if (r.nextDouble() * 100 >= p.chance) continue;
            add(st.storage, p.item.clone());
            if (st.luck > 0 && r.nextDouble() < st.luck) add(st.storage, p.item.clone());
        }
        st.full = full(st, t);
    }

    // ------------------------------------------------------------------ 1초마다

    public void start() {
        stop();
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20, 20);
    }

    public void stop() {
        if (task != null) task.cancel();
        task = null;
        for (Station st : stations.values()) {
            despawn(st);
            removeModel(st);
        }
    }

    private void tick() {
        plugin.fatigue().newTick();
        List<Station> dead = new ArrayList<>();
        for (Station st : stations.values()) {
            Plot plot = plugin.plots().at(st.world, st.x, st.z);
            if (plot == null || !plot.owned() || !plot.member(st.owner)) {
                dead.add(st);
                continue;
            }
            StationType t = reg().type(st.typeId);
            World w = st.bukkitWorld();
            boolean loaded = w != null && w.isChunkLoaded(st.x >> 4, st.z >> 4);
            st.active = loaded && playerNear(w, st);

            boolean craft = t != null && t.work == com.ch.play.pal.WorkType.CRAFT;
            if (t != null) fitStorage(st, t);
            if (t != null) st.full = full(st, t);
            st.blocked = craft ? craftBlocked(st, t) : null;
            boolean working = t != null && !st.full && st.blocked == null;
            FoodService food = plugin.food();
            // 연구: 작업장 속도 · 펠 컨디션 (작업장 주인 기준)
            double perkSpeed = 1 + 0.05 * com.ch.play.tech.Perks.tier(plugin, st.owner, com.ch.play.tech.Perks.Kind.SPEED);
            double perkCond = Math.max(0, 1 - 0.05 * com.ch.play.tech.Perks.tier(plugin, st.owner, com.ch.play.tech.Perks.Kind.CONDITION));
            double away = st.active ? 1 : awaySpeed();
            double drain = food.perMinute / 60.0 * away * perkCond;

            double rate = 0;
            double luck = 0;
            int sleeping = 0;
            st.producing.clear();
            boolean hungry = false;
            if (t != null) for (Station.Worker wk : st.workers) {
                int lv = level(wk, t);
                if (lv < t.level) continue;
                double h = st.hunger(wk.pal());
                OwnedPal op = plugin.palStorage().find(wk.owner(), wk.pal());
                Entity pm = st.mobs.get(wk.pal());
                if (pm != null && !pm.isValid()) pm = null; // 치워진 몹: 계산으로만 (근처에 아무도 없을 때도 음식통에서 먹어요)
                // 밤: 침대에 가서 자요 (침대 하나에 하나). 아침이면 일어나요
                Location bedAt = plugin.fatigue().bed(op, plot, w);
                boolean inBed = bedAt != null;
                if (inBed) {
                    if (!fx.inBed(pm) && !fx.walking(pm)) fx.goSleep(pm, bedAt, fx.walkSpeed(op));
                } else if (fx.inBed(pm)) fx.wake(pm);
                double nightMul = !inBed && plugin.fatigue().bedless(op, w) ? plugin.fatigue().noBedMultiplier() : 1;
                if (working && !inBed) h -= drain * food.appetite(plugin.pals().type(wk.type()), op) * plugin.traits().hunger(op) * nightMul;
                int tier = food.needTier(plugin.pals().type(wk.type()), op);
                if (inBed) {
                    // 자는 중엔 안 먹어요
                } else if (fx.waiting(pm)) {
                    // 음식통 앞에서 기다리는 중: 밥이 들어오면 배부를 때까지 먹고 돌아가요
                    double got = food.eatFull(plot, h, food.eatUntil, tier);
                    if (got > 0) {
                        h += got;
                        for (ItemStack e : food.eaten) plugin.cooking().palAte(wk.pal(), e, op);
                        fx.fed(pm, food.eaten);
                    }
                } else if (h < food.eatBelow && !fx.walking(pm)) {
                    double got = food.eatFull(plot, h, food.eatUntil, tier);
                    if (got > 0) {
                        h += got;
                        for (ItemStack e : food.eaten) plugin.cooking().palAte(wk.pal(), e, op);
                        fx.goEat(pm, food.lastBox, food.eaten, fx.walkSpeed(op));
                    } else if (h <= 0 && pm != null) {
                        // 배가 텅 비면 음식통 앞에 가서 기다려요
                        Location bx = food.nearestBox(plot, pm.getLocation());
                        if (bx != null) fx.goWait(pm, bx, fx.walkSpeed(op));
                    }
                }
                h = Math.max(0, Math.min(100, h));
                st.hunger.put(wk.pal(), h);
                if (h <= 0 && !inBed) {
                    hungry = true;
                    continue;
                }
                double awake = plugin.fatigue().tick(op, plot, w, working, st.active || awayFull(), inBed, perkCond);
                if (awake <= 0) {
                    sleeping++;
                    continue;
                }
                st.producing.add(wk.type());
                rate += awake * speed(lv) * plugin.pets().boost(wk.pal()) * plugin.traits().workAt(op, t.work, w) * plugin.cooking().buff(wk.pal()) * plugin.companions().workBonus(op);
                luck += plugin.traits().luck(op);
            }
            st.hungry = hungry;
            st.sleeping = sleeping;
            st.luck = st.workers.isEmpty() ? 0 : Math.min(1, luck / st.workers.size());
            rate *= perkSpeed;
            rate *= away;
            st.rate = rate;

            int seconds = t == null ? 1 : craft ? recipeSeconds(st) : t.seconds();
            if (working && rate > 0) {
                st.progress += rate;
                int guard = 0;
                while (st.progress >= seconds && guard++ < 50) {
                    produce(st, t);
                    st.progress -= seconds;
                    if (st.full || (craft && craftBlocked(st, t) != null)) {
                        st.progress = Math.min(st.progress, seconds);
                        if (craft && !st.full) st.progress = 0;
                        break;
                    }
                }
                dirty = true;
            }
            if (st.active) {
                show(st, t, w);
                if (working && rate > 0) fx.animate(st, t, w);
            } else despawn(st);
            if (loaded && t != null && t.hasModel()) {
                Block bb = w.getBlockAt(st.x, st.y, st.z);
                if (bb.getType() == t.block && t.block != Material.BARRIER) bb.setType(Material.BARRIER);
                showModel(st, t, w);
            } else {
                if (loaded && t != null && !t.hasModel()) {
                    Block bb = w.getBlockAt(st.x, st.y, st.z);
                    if (bb.getType() == Material.BARRIER) bb.setType(t.block);
                }
                removeModel(st);
            }
        }
        for (Station st : dead) {
            plugin.getLogger().info("땅이 없어져서 작업장을 치웠어요: " + st.key);
            World w = st.bukkitWorld();
            if (w != null) {
                Block b = w.getBlockAt(st.x, st.y, st.z);
                StationType t = reg().type(st.typeId);
                if (t != null && (b.getType() == t.block || b.getType() == t.placed())) b.setType(org.bukkit.Material.AIR);
            }
            remove(st, true);
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.getOpenInventory().getTopInventory().getHolder() instanceof StationGui g) g.refresh();
        }
        plugin.food().updateLabels();
        if (++saveTimer >= 60) {
            saveTimer = 0;
            if (dirty) save();
            plugin.food().cleanup();
            plugin.food().saveIfDirty();
        }
    }

    /** 근처에 아무도 없을 때 속도 배수 (기본 1 = 그대로 일해요) */
    public double awaySpeed() {
        return Math.max(0, Math.min(1, plugin.getConfig().getDouble("station.away-speed", 1.0)));
    }

    public boolean awayFull() {
        return awaySpeed() >= 1;
    }

    private static boolean playerNear(World w, Station st) {
        double cx = st.x + 0.5, cy = st.y + 0.5, cz = st.z + 0.5;
        for (Player p : w.getPlayers()) {
            Location l = p.getLocation();
            double dx = l.getX() - cx, dy = l.getY() - cy, dz = l.getZ() - cz;
            if (dx * dx + dy * dy + dz * dz <= NEAR * NEAR) return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ 글씨 · 펠 몹

    public int recipeSeconds(Station st) {
        CraftRecipe r = plugin.recipes().get(st.recipe);
        return r == null ? 1 : r.seconds();
    }

    public String status(Station st, StationType t) {
        if (t == null) return "&c없어진 작업장 종류";
        if (st.full) return "&c&l가득 찼어요!";
        if (st.workers.isEmpty()) return "&7펠을 배치하세요";
        if (st.blocked != null) return st.blocked;
        if (st.rate <= 0 && st.hungry) return "&c배고파서 쉬는 중 &7(음식통을 채워 주세요)";
        if (st.rate <= 0 && st.sleeping > 0) return "&9zZ 펠들이 자는 중 &7(" + st.sleeping + "마리)";
        if (st.rate <= 0) return "&c일할 수 있는 펠이 없어요";
        int sec = t.work == com.ch.play.pal.WorkType.CRAFT ? recipeSeconds(st) : t.seconds();
        int pct = (int) Math.floor(st.progress * 100 / sec);
        return "&a작업 중 " + bar(pct) + " &f" + pct + "%";
    }

    public static String bar(int pct) {
        int n = Math.max(0, Math.min(10, pct / 10));
        return "&a" + "■".repeat(n) + "&8" + "■".repeat(10 - n);
    }

    private void show(Station st, StationType t, World w) {
        String text = (t == null ? "&c?" : t.name) + "\n"
                + "&7펠 " + st.workers.size() + "/" + (t == null ? 0 : t.slots) + "\n"
                + status(st, t)
                + (st.hungry && st.rate > 0 ? "\n&c배고픈 펠이 있어요" : "");
        if (st.display == null || !st.display.isValid()) {
            Location l = new Location(w, st.x + 0.5, st.y + 1.45, st.z + 0.5);
            st.display = w.spawn(l, TextDisplay.class, d -> {
                d.setPersistent(false);
                d.setBillboard(Display.Billboard.CENTER);
                d.setAlignment(TextDisplay.TextAlignment.CENTER);
                d.setShadowed(true);
                d.getPersistentDataContainer().set(workerKey, PersistentDataType.BYTE, (byte) 1);
            });
        }
        st.display.text(Text.c(text));

        // 빠진 펠의 몹 치우기
        Set<UUID> ids = new HashSet<>();
        for (Station.Worker wk : st.workers) ids.add(wk.pal());
        st.mobs.entrySet().removeIf(e -> {
            if (!ids.contains(e.getKey()) || !e.getValue().isValid()) {
                if (e.getValue().isValid()) e.getValue().remove();
                return true;
            }
            return false;
        });
        if (!Mythic.available()) return;
        List<Location> spots = null;
        double far = plugin.getConfig().getDouble("station.worker-leash", 6);
        Location center = new Location(w, st.x + 0.5, st.y, st.z + 0.5);
        for (int i = 0; i < st.workers.size(); i++) {
            Station.Worker wk = st.workers.get(i);
            Entity have = st.mobs.get(wk.pal());
            if (have != null) {
                if (fx.walking(have)) continue; // 밥 먹으러 가는 중
                // 작업장에서 너무 멀어지거나 벽에 끼면 제자리로
                boolean away = have.getWorld() != w || have.getLocation().distanceSquared(center) > far * far;
                boolean stuck = !have.getLocation().getBlock().isPassable();
                if (away || stuck) {
                    if (spots == null) spots = spots(w, st);
                    have.teleport(spots.get(i % spots.size()));
                }
                if (have.getFireTicks() > 0) have.setFireTicks(0);
                continue;
            }
            PalType pt = plugin.pals().type(wk.type());
            if (pt == null || pt.workMob() == null || pt.workMob().isEmpty()) continue;
            if (spots == null) spots = spots(w, st);
            Location at = spots.get(i % spots.size());
            Entity m = Mythic.spawn(pt.workMob(), at);
            if (m == null) continue;
            m.setPersistent(false);
            m.getPersistentDataContainer().set(workerKey, PersistentDataType.BYTE, (byte) 1);
            m.setInvulnerable(true);
            if (m instanceof LivingEntity le) {
                le.setAI(false);
                le.setRemoveWhenFarAway(false);
                le.setCollidable(false);
            }
            m.teleport(at);
            st.mobs.put(wk.pal(), m);
        }
        labels(st, t, w);
    }

    private static final String[] ZZ = {"z", "zZ", "zZz", "zZ"};

    /** 일하는 펠 머리 위: 이름 · 무슨 작업 중 · 배고픔 */
    private void labels(Station st, StationType t, World w) {
        if (!plugin.getConfig().getBoolean("station.worker-labels", true)) {
            clearLabels(st);
            return;
        }
        st.labels.entrySet().removeIf(e -> {
            Entity mob = st.mobs.get(e.getKey());
            if (mob == null || !mob.isValid() || !e.getValue().isValid()) {
                if (e.getValue().isValid()) e.getValue().remove();
                st.heights.remove(e.getKey());
                return true;
            }
            return false;
        });
        for (Station.Worker wk : st.workers) {
            Entity mob = st.mobs.get(wk.pal());
            if (mob == null || !mob.isValid()) continue;
            OwnedPal op = plugin.palStorage().find(wk.owner(), wk.pal());
            PalType pt = plugin.pals().type(wk.type());
            String name = op != null && op.nick != null && !op.nick.isEmpty() ? "&f" + op.nick : pt == null ? "&f?" : pt.name;
            int lv = level(wk, t);
            double h = st.hunger(wk.pal());
            String state;
            if (t == null) state = "&c?";
            else if (lv < t.level) state = "&c" + t.work.korean + " 레벨이 부족해요";
            else if (h <= 0) {
                int need = plugin.food().needTier(pt, op);
                state = "&c배고파요! " + com.ch.play.station.Materials.FEED_NAME[need] + " 먹이 이상 필요";
            }
            else if (op != null && op.sleeping) state = "&9" + ZZ[(int) ((System.currentTimeMillis() / 1000) % ZZ.length)] + " 자는 중";
            else if (st.full) state = "&c보관함이 가득 찼어요";
            else if (st.blocked != null) state = "&7쉬는 중";
            else state = (t.work == com.ch.play.pal.WorkType.RANCH ? "&e목장에서 노는 중" : "&e" + t.work.korean + " 중") + (plugin.pets().boost(wk.pal()) > 1 ? " &d♥" : "") + (plugin.cooking().buff(wk.pal()) > 1 ? " &6🍲" : "");
            String hc = h <= 20 ? "&c" : h <= 50 ? "&e" : "&a";
            String text = name + "\n" + state + "\n&7배고픔 " + hc + (int) Math.ceil(h)
                    + (plugin.fatigue().enabled() && op != null ? " &8· " + plugin.fatigue().text(op) : "");
            double height = st.heights.computeIfAbsent(wk.pal(), k -> com.ch.play.ModelHeight.of(mob));
            Location at = mob.getLocation().add(0, height + 0.25, 0);
            TextDisplay td = st.labels.get(wk.pal());
            if (td == null || !td.isValid()) {
                td = w.spawn(at, TextDisplay.class, d -> {
                    d.setPersistent(false);
                    d.setBillboard(Display.Billboard.CENTER);
                    d.setAlignment(TextDisplay.TextAlignment.CENTER);
                    d.setShadowed(true);
                    d.setViewRange(0.4f);
                    d.setBackgroundColor(org.bukkit.Color.fromARGB(0x40, 0, 0, 0));
                    d.getPersistentDataContainer().set(workerKey, PersistentDataType.BYTE, (byte) 1);
                });
                st.labels.put(wk.pal(), td);
            } else if (td.getLocation().distanceSquared(at) > 0.01) td.teleport(at);
            td.text(Text.c(text));
        }
    }

    private void clearLabels(Station st) {
        for (TextDisplay td : st.labels.values()) if (td.isValid()) td.remove();
        st.labels.clear();
        st.heights.clear();
    }

    /** 다른 기능(산책 등)에서 일하는 펠처럼 표시 */
    public void tagWorker(Entity e) {
        e.getPersistentDataContainer().set(workerKey, PersistentDataType.BYTE, (byte) 1);
    }

    private static final int[][] AROUND = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {-1, -1}, {1, -1}, {-1, 1}};

    /** 작업장 옆에 펠이 설 자리 (작업장을 바라보게) */
    private static List<Location> spots(World w, Station st) {
        List<Location> out = new ArrayList<>();
        Vector center = new Vector(st.x + 0.5, st.y + 0.5, st.z + 0.5);
        for (int[] d : AROUND) {
            Block feet = w.getBlockAt(st.x + d[0], st.y, st.z + d[1]);
            if (!feet.isPassable() || !feet.getRelative(0, 1, 0).isPassable() || !feet.getRelative(0, -1, 0).getType().isSolid()) continue;
            Location l = feet.getLocation().add(0.5, 0, 0.5);
            l.setDirection(center.clone().subtract(l.toVector()));
            out.add(l);
        }
        if (out.isEmpty()) out.add(new Location(w, st.x + 0.5, st.y + 1, st.z + 0.5));
        java.util.Collections.shuffle(out); // 펠이 한쪽에만 서지 않게
        return out;
    }

    /** 작업장 모양 모델 (청크가 불러와져 있는 동안) */
    private void showModel(Station st, StationType t, World w) {
        if (st.model != null && st.model.isValid()) return;
        Location at = new Location(w, st.x + 0.5, st.y, st.z + 0.5);
        at.setYaw(com.ch.play.Facing.yaw(w.getBlockAt(st.x, st.y, st.z)));
        if (com.ch.play.IA.isIa(t.model)) {
            // ItemsAdder 가구: 남아 있던 게 있으면 그걸 써요
            if (!com.ch.play.IA.available()) return;
            if (!w.getChunkAt(st.x >> 4, st.z >> 4).isEntitiesLoaded()) return;
            for (Entity e : w.getNearbyEntities(at, 1, 1.5, 1)) {
                if (st.key.equals(e.getPersistentDataContainer().get(modelKey, PersistentDataType.STRING))) {
                    st.model = e;
                    return;
                }
            }
            Entity f = com.ch.play.IA.spawn(com.ch.play.IA.id(t.model), at);
            if (f == null) return;
            f.getPersistentDataContainer().set(modelKey, PersistentDataType.STRING, st.key);
            st.model = f;
            return;
        }
        if (!Mythic.available()) return;
        Entity m = Mythic.spawn(t.model, at);
        if (m == null) return;
        m.setPersistent(false);
        m.getPersistentDataContainer().set(modelKey, PersistentDataType.STRING, st.key);
        // 무적으로 두면 좌클릭(회수)이 안 들어와서, 피해는 이벤트에서 막아요
        m.setSilent(true);
        m.setGravity(false);
        if (m instanceof LivingEntity le) {
            le.setAI(false);
            le.setRemoveWhenFarAway(false);
            le.setCollidable(false);
        }
        m.teleport(at);
        com.ch.play.Facing.apply(m, at.getYaw());
        st.model = m;
    }

    private void removeModel(Station st) {
        if (st.model != null && st.model.isValid()) {
            if (com.ch.play.IA.available()) com.ch.play.IA.remove(st.model);
            else st.model.remove();
        }
        st.model = null;
    }

    /** 작업장 자리에 남은 모양 (ItemsAdder 가구 등) 모두 치우기 */
    private void purgeModel(Station st) {
        World w = st.bukkitWorld();
        if (w == null || !w.isChunkLoaded(st.x >> 4, st.z >> 4)) return;
        for (Entity e : w.getNearbyEntities(new Location(w, st.x + 0.5, st.y, st.z + 0.5), 1, 1.5, 1)) {
            if (st.key.equals(e.getPersistentDataContainer().get(modelKey, PersistentDataType.STRING))) {
                if (com.ch.play.IA.available()) com.ch.play.IA.remove(e);
                else e.remove();
            }
        }
    }

    private void despawn(Station st) {
        if (st.display != null && st.display.isValid()) st.display.remove();
        st.display = null;
        for (Entity e : st.mobs.values()) if (e.isValid()) e.remove();
        st.mobs.clear();
        clearLabels(st);
    }

    // ------------------------------------------------------------------ 저장

    public void load() {
        stations.clear();
        YamlConfiguration y = YamlConfiguration.loadConfiguration(new File(plugin.getDataFolder(), "stations.yml"));
        ConfigurationSection root = y.getConfigurationSection("stations");
        if (root == null) return;
        for (String k : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(k);
            if (s == null) continue;
            try {
                Station st = new Station(s.getString("type", ""), s.getString("world", ""), s.getInt("x"), s.getInt("y"), s.getInt("z"),
                        UUID.fromString(s.getString("owner", "")));
                st.progress = s.getDouble("progress", 0);
                for (String line : s.getStringList("pals")) {
                    String[] a = line.split("\\|", 3);
                    if (a.length == 3) st.workers.add(new Station.Worker(UUID.fromString(a[0]), UUID.fromString(a[1]), a[2]));
                }
                fitStorage(st, reg().type(st.typeId));
                for (int i = 0; i < 27; i++) {
                    ItemStack it = s.getItemStack("storage." + i);
                    if (it == null) continue;
                    if (i >= st.storage.length) st.storage = Arrays.copyOf(st.storage, i + 1);
                    st.storage[i] = it;
                }
                for (int i = 0; i < INPUT; i++) st.input[i] = s.getItemStack("input." + i);
                st.recipe = s.getString("recipe", "");
                st.goal = Math.max(0, s.getInt("goal", 0));
                st.made = Math.max(0, s.getInt("made", 0));
                ConfigurationSection hs = s.getConfigurationSection("hunger");
                if (hs != null) for (String hk : hs.getKeys(false)) st.hunger.put(UUID.fromString(hk), hs.getDouble(hk));
                stations.put(st.key, st);
            } catch (IllegalArgumentException e) {
                plugin.getLogger().warning("작업장 불러오기 실패: " + k);
            }
        }
    }

    public void save() {
        dirty = false;
        YamlConfiguration y = new YamlConfiguration();
        int i = 0;
        for (Station st : stations.values()) {
            String b = "stations." + (i++) + ".";
            y.set(b + "type", st.typeId);
            y.set(b + "world", st.world);
            y.set(b + "x", st.x);
            y.set(b + "y", st.y);
            y.set(b + "z", st.z);
            y.set(b + "owner", st.owner.toString());
            y.set(b + "progress", st.progress);
            List<String> pals = new ArrayList<>();
            for (Station.Worker w : st.workers) pals.add(w.pal() + "|" + w.owner() + "|" + w.type());
            y.set(b + "pals", pals);
            for (int s = 0; s < st.storage.length; s++) if (st.storage[s] != null) y.set(b + "storage." + s, st.storage[s]);
            for (int s = 0; s < INPUT; s++) if (st.input[s] != null) y.set(b + "input." + s, st.input[s]);
            if (st.recipe != null && !st.recipe.isEmpty()) y.set(b + "recipe", st.recipe);
            if (st.goal > 0) {
                y.set(b + "goal", st.goal);
                y.set(b + "made", st.made);
            }
            for (Map.Entry<UUID, Double> h : st.hunger.entrySet()) y.set(b + "hunger." + h.getKey(), Math.round(h.getValue() * 100) / 100.0);
        }
        try {
            plugin.getDataFolder().mkdirs();
            y.save(new File(plugin.getDataFolder(), "stations.yml"));
        } catch (IOException e) {
            plugin.getLogger().warning("stations.yml 저장 실패: " + e.getMessage());
        }
    }
}
