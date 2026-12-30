package com.ch.play.station;

import com.ch.play.CHPlay;
import com.ch.play.Net;
import com.ch.play.Text;
import com.ch.play.pal.CaptureService;
import com.ch.play.pal.OwnedPal;
import com.ch.play.pal.PalType;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.*;

/**
 * 작업장 · 제작대 모드 화면 (클라 모드가 있으면 상자 창 대신)
 *  서버 → 클라: st|... · stpick|... · strec|...
 *  클라 → 서버: st_take|i · st_takeall · st_out|i · st_pick · st_assign|펠ID · st_recipes · st_recipe|ID · st_fill · st_in|i · st_close
 *  목록 구분 ¦ · 항목 칸 구분 ¤
 */
public final class StationNet {

    private static final String L = "¦", F = "¤";

    private final CHPlay plugin;
    private final Map<UUID, String> viewing = new HashMap<>();
    private final Map<UUID, String> last = new HashMap<>();
    private final Set<UUID> opening = new HashSet<>();

    public StationNet(CHPlay plugin) {
        this.plugin = plugin;
    }

    private static String c(String s) {
        if (s == null) return "";
        return s.replace("|", "/").replace(L, " ").replace(F, " ").replace("¨", " ").replace("¸", " ").replace("\n", " ");
    }

    /** 이름: 이름 붙은 아이템만 (아니면 클라가 번역 이름을 써요) */
    private static String nameOf(ItemStack it) {
        if (it != null && it.hasItemMeta() && it.getItemMeta().hasDisplayName())
            return c(net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer.legacyAmpersand().serialize(it.getItemMeta().displayName()));
        return "";
    }

    private static String item(ItemStack it) {
        if (it == null || it.getType().isAir()) return "";
        return c(CaptureService.spec(it)) + F + it.getAmount() + F + nameOf(it);
    }

    /** 모드 있으면 모드 화면. 열었으면 true */
    public boolean open(Player p, Station st) {
        if (!Net.modded(p)) return false;
        viewing.put(p.getUniqueId(), st.key);
        last.remove(p.getUniqueId());
        opening.add(p.getUniqueId());
        send(p, st);
        return true;
    }

    public void close(Player p) {
        viewing.remove(p.getUniqueId());
        last.remove(p.getUniqueId());
    }

    /** 1초마다: 보고 있는 사람에게 새 상태 */
    public void tick() {
        for (Map.Entry<UUID, String> e : new ArrayList<>(viewing.entrySet())) {
            Player p = Bukkit.getPlayer(e.getKey());
            Station st = plugin.stations().get(e.getValue());
            if (p == null || st == null) {
                viewing.remove(e.getKey());
                if (p != null) Net.send(p, "st_gone");
                continue;
            }
            send(p, st);
        }
    }

    private void send(Player p, Station st) {
        StationService svc = plugin.stations();
        StationType t = plugin.stationTypes().type(st.typeId);
        if (t == null) return;
        boolean craft = t.work == com.ch.play.pal.WorkType.CRAFT;
        boolean ranch = t.work == com.ch.play.pal.WorkType.RANCH;
        int sec = craft ? svc.recipeSeconds(st) : t.seconds();
        int pct = (int) Math.max(0, Math.min(100, Math.floor(st.progress * 100 / Math.max(1, sec))));

        StringJoiner workers = new StringJoiner(L);
        for (Station.Worker w : st.workers) {
            PalType pt = plugin.pals().type(w.type());
            OwnedPal op = plugin.palStorage().find(w.owner(), w.pal());
            String name = op != null && !op.nick.isEmpty() ? op.nick : pt == null ? w.type() : pt.name;
            int lv = svc.level(w, t);
            double h = st.hunger(w.pal());
            String state = h <= 0 ? "배고파요! " + Materials.FEED_NAME[plugin.food().needTier(pt, op)] + " 먹이 이상" : op != null && op.sleeping ? "zZ 자는 중"
                    : lv < t.level ? "레벨 부족" : st.full ? "보관함 가득" : st.blocked != null ? "쉬는 중" : ranch ? "목장에서 노는 중" : t.work.korean + " 중";
            String sub = (ranch && pt != null ? "생산: " + pt.ranchText() : t.work.korean + " Lv " + lv + " · 속도 x" + Text.money(StationService.speed(lv)))
                    + " · 먹이 " + Materials.FEED_NAME[plugin.food().needTier(pt, op)] + "↑";
            workers.add(c(w.pal().toString()) + F + c(name) + F + c(pt == null ? "" : CaptureService.iconSpec(pt)) + F + c(sub)
                    + F + (int) Math.ceil(h) + F + (op == null ? 100 : com.ch.play.pal.FatigueService.stamina(op)) + F + c(state)
                    + F + (plugin.pets().boost(w.pal()) > 1 ? "1" : "0") + F + (plugin.cooking().buff(w.pal()) > 1 ? "1" : "0"));
        }
        StringJoiner store = new StringJoiner(L);
        for (ItemStack it : st.storage) store.add(item(it));
        StringJoiner info = new StringJoiner(L);
        if (!craft) {
            if (ranch) {
                Set<String> seen = new LinkedHashSet<>();
                for (Station.Worker w : st.workers) {
                    PalType pt = plugin.pals().type(w.type());
                    if (pt != null && seen.add(pt.id)) info.add(c(Text.plainName(pt.name) + ": " + pt.ranchText()));
                }
                if (seen.isEmpty()) info.add("목장 펠마다 생산품이 달라요");
            } else if (plugin.stations().customFish(t)) {
                info.add(item(StationService.customFishIcon()) + F + Text.money(100));
            } else for (StationType.Product pr : t.products) {
                info.add(item(pr.item) + F + Text.money(pr.chance));
            }
        }
        String recipe = "", ings = "";
        StringJoiner inputs = new StringJoiner(L);
        if (craft) {
            CraftRecipe r = plugin.recipes().get(st.recipe);
            if (r != null) {
                recipe = c(r.id) + F + item(r.result) + F + r.seconds();
                StringJoiner ij = new StringJoiner(L);
                for (ItemStack ing : r.ingredients) {
                    int have = 0;
                    for (ItemStack it : st.input) if (Materials.matches(it, ing)) have += it.getAmount();
                    ij.add(item(ing) + F + have);
                }
                ings = ij.toString();
            }
            for (ItemStack it : st.input) inputs.add(item(it));
        }
        String msg = String.join("|",
                "st", c(st.key), c(t.name), c(StationType.tierName(t.tier) + " " + (ranch ? "목장" : craft ? "제작대" : t.work.korean + " 작업장")),
                c(svc.status(st, t)), Text.money(st.rate()), (st.active() || svc.awayFull()) ? "1" : "0", String.valueOf(pct), st.full() ? "1" : "0",
                craft ? "1" : ranch ? "2" : "0", String.valueOf(t.slots), String.valueOf(sec),
                workers.toString(), store.toString(), info.toString(), recipe, ings, inputs.toString(),
                c(CaptureService.spec(t.icon(t.name, java.util.List.of()))));
        boolean open = opening.remove(p.getUniqueId());
        if (!open && msg.equals(last.get(p.getUniqueId()))) return;
        last.put(p.getUniqueId(), msg);
        Net.send(p, msg + "|" + (open ? "1" : "0") + "|" + st.goal + "|" + st.made);
    }

    // ------------------------------------------------------------------ 클라 → 서버

    public void onMessage(Player p, String text) {
        String[] a = text.split("\\|", -1);
        if (a[0].equals("st_close")) {
            close(p);
            return;
        }
        Station st = plugin.stations().get(viewing.get(p.getUniqueId()));
        if (st == null) return;
        StationService svc = plugin.stations();
        StationType t = plugin.stationTypes().type(st.typeId);
        if (t == null) return;
        int idx = a.length > 1 ? parse(a[1]) : -1;
        switch (a[0]) {
            case "st_take" -> {
                if (idx >= 0 && idx < st.storage.length) take(p, st, t, idx);
            }
            case "st_takeall" -> {
                for (int i = 0; i < st.storage.length; i++) if (!take(p, st, t, i)) break;
            }
            case "st_out" -> {
                if (idx < 0 || idx >= st.workers.size()) return;
                svc.unassign(st, st.workers.get(idx));
                plugin.msg(p, "&7펠을 작업장에서 뺐어요. 주인의 펠 상자로 돌아갔어요.");
            }
            case "st_pick" -> sendPick(p, st, t);
            case "st_assign" -> {
                if (a.length < 2) return;
                for (OwnedPal pal : plugin.palStorage().get(p.getUniqueId())) {
                    if (!pal.id.toString().equals(a[1])) continue;
                    String why = svc.canAssign(st, pal);
                    if (why != null) {
                        plugin.msg(p, why);
                        return;
                    }
                    svc.assign(st, pal, p.getUniqueId());
                    p.playSound(p.getLocation(), org.bukkit.Sound.ENTITY_ITEM_PICKUP, 0.6f, 1.3f);
                }
            }
            case "st_recipes" -> sendRecipes(p, t);
            case "st_recipe" -> {
                CraftRecipe r = a.length > 1 ? plugin.recipes().get(a[1]) : null;
                if (r == null || r.tier > t.tier || plugin.tech().recipeLocked(p, r)) return;
                if (!r.id.equals(st.recipe)) {
                    st.progress = 0;
                    st.made = 0;
                }
                st.recipe = r.id;
                svc.changed(st);
            }
            case "st_fill" -> fill(p, st);
            case "st_goal" -> svc.setGoal(st, idx < 0 ? 0 : idx);
            case "st_in" -> {
                if (idx < 0 || idx >= StationService.INPUT || st.input[idx] == null) return;
                Map<Integer, ItemStack> left = p.getInventory().addItem(st.input[idx].clone());
                st.input[idx] = left.isEmpty() ? null : left.values().iterator().next();
                svc.changed(st);
            }
            default -> { }
        }
        last.remove(p.getUniqueId());
        send(p, st);
    }

    private static int parse(String s) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private boolean take(Player p, Station st, StationType t, int idx) {
        ItemStack it = st.storage[idx];
        if (it == null || it.getType().isAir()) return true;
        int before = it.getAmount();
        Map<Integer, ItemStack> left = p.getInventory().addItem(it.clone());
        st.storage[idx] = left.isEmpty() ? null : left.values().iterator().next();
        plugin.stations().changed(st);
        int took = before - (left.isEmpty() ? 0 : left.values().iterator().next().getAmount());
        plugin.pioneer().onCollect(p, took, t.work == com.ch.play.pal.WorkType.CRAFT);
        if (took > 0) p.playSound(p.getLocation(), org.bukkit.Sound.ENTITY_ITEM_PICKUP, 0.5f, 1.1f);
        if (!left.isEmpty()) {
            plugin.msg(p, "&c인벤토리가 가득 찼어요.");
            return false;
        }
        return true;
    }

    /** 고른 레시피 재료를 내 인벤토리에서 재료 칸으로 (들어가는 만큼) */
    private void fill(Player p, Station st) {
        CraftRecipe r = plugin.recipes().get(st.recipe);
        if (r == null) {
            plugin.msg(p, "&c먼저 만들 것을 고르세요.");
            return;
        }
        int moved = 0;
        int times = StationService.remaining(st);
        if (times == 0) {
            // 목표를 다 만든 상태면 새로 시작
            st.made = 0;
            times = st.goal;
        }
        ItemStack[] inv = p.getInventory().getStorageContents();
        for (ItemStack ing : r.ingredients) {
            // 목표 개수가 있으면 그만큼만 (이미 넣은 재료는 빼고)
            int want = Integer.MAX_VALUE;
            if (times >= 0) {
                int have = 0;
                for (ItemStack s : st.input) if (Materials.matches(s, ing)) have += s.getAmount();
                want = Math.max(0, ing.getAmount() * times - have);
            }
            for (int i = 0; i < inv.length && want > 0; i++) {
                ItemStack it = inv[i];
                if (!Materials.matches(it, ing)) continue;
                ItemStack give = it.clone();
                give.setAmount(Math.min(want, it.getAmount()));
                ItemStack rest = plugin.stations().putInput(st, give);
                int put = give.getAmount() - (rest == null ? 0 : rest.getAmount());
                moved += put;
                want -= put;
                it.setAmount(it.getAmount() - put);
                p.getInventory().setItem(i, it.getAmount() <= 0 ? null : it);
                if (rest != null && rest.getAmount() > 0) break;
            }
        }
        if (moved > 0) {
            p.playSound(p.getLocation(), org.bukkit.Sound.ITEM_BUNDLE_INSERT, 0.7f, 1.1f);
            plugin.msg(p, "&a재료 " + moved + "개를 넣었어요.");
        } else {
            StringBuilder need = new StringBuilder();
            for (ItemStack ing : r.ingredients) {
                int have = 0;
                for (ItemStack s : st.input) if (Materials.matches(s, ing)) have += s.getAmount();
                for (ItemStack s : p.getInventory().getStorageContents()) if (Materials.matches(s, ing)) have += s.getAmount();
                if (have < ing.getAmount()) need.append(need.length() == 0 ? "" : ", ").append(com.ch.play.Ko.name(ing)).append(" ").append(ing.getAmount() - have).append("개");
            }
            plugin.msg(p, need.length() > 0 ? "&c모자란 재료: &f" + need : "&7재료 칸이 가득 찼어요.");
        }
    }

    private void sendPick(Player p, Station st, StationType t) {
        StringJoiner j = new StringJoiner(L);
        boolean ranch = t.work == com.ch.play.pal.WorkType.RANCH;
        for (OwnedPal pal : plugin.palStorage().get(p.getUniqueId())) {
            plugin.stations().fixPal(pal);
            if (pal.station != null && !pal.station.isEmpty()) continue;
            if (plugin.expeditions().away(p.getUniqueId(), pal.id)) continue;
            PalType pt = plugin.pals().type(pal.type);
            if (pt == null) continue;
            int lv = StationService.levelOf(pt, t);
            if (lv <= 0 || lv < t.level) continue;
            String name = pal.nick.isEmpty() ? pt.name : pal.nick;
            String sub = ranch ? "생산: " + pt.ranchText() : t.work.korean + " Lv " + lv + " · 속도 x" + Text.money(StationService.speed(lv));
            j.add(c(pal.id.toString()) + F + c(name) + F + c(CaptureService.iconSpec(pt)) + F + c(sub)
                    + F + com.ch.play.pal.FatigueService.stamina(pal) + F + c(Text.plainName(plugin.traits().text(pal))));
        }
        Net.send(p, "stpick|" + j);
    }

    private void sendRecipes(Player p, StationType t) {
        StringJoiner j = new StringJoiner(L);
        for (CraftRecipe r : plugin.recipes().all().values()) {
            if (r.tier > t.tier) continue; // 이 제작대 등급으로 못 만드는 건 안 보여요
            boolean tierOk = r.tier <= t.tier;
            boolean locked = plugin.tech().recipeLocked(p, r);
            StringJoiner ing = new StringJoiner("¨");
            for (ItemStack it : r.ingredients) ing.add(item(it).replace(F, "¸"));
            j.add(c(r.id) + F + item(r.result) + F + (locked ? 2 : tierOk ? 0 : 1) + F + c(ing.toString()) + F + r.seconds()
                    + F + c(StationType.tierName(r.tier)));
        }
        Net.send(p, "strec|" + j);
    }
}
