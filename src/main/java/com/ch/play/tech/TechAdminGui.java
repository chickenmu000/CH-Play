package com.ch.play.tech;

import com.ch.play.CHPlay;
import com.ch.play.Text;
import com.ch.play.station.StationMenu;
import com.ch.play.station.StationType;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

import java.util.*;
import java.util.function.BiConsumer;

/**
 * 기술 편집
 *   PICK: 아직 기술에 없는 작업장 · 음식통 고르기
 *   EDIT: 필요 레벨 · 포인트 · 골드 · 재료 · (아이템이면) 아이템 바꾸기 · 삭제
 */
public final class TechAdminGui implements InventoryHolder, StationMenu {

    public enum Page { PICK, EDIT }

    private final CHPlay plugin;
    private final Page page;
    private final TechEntry entry;
    private final Inventory inventory;
    private final Map<Integer, BiConsumer<Player, ClickType>> actions = new HashMap<>();
    private boolean deleteArmed;

    public TechAdminGui(CHPlay plugin, Page page, TechEntry entry) {
        this.plugin = plugin;
        this.page = page;
        this.entry = entry;
        this.inventory = Bukkit.createInventory(this, 54, Text.c(page == Page.PICK ? "&8기술 추가" : "&8기술 - " + entry.id));
        render();
    }

    @Override
    public Inventory getInventory() { return inventory; }

    public void open(Player p) {
        render();
        p.openInventory(inventory);
    }

    @Override
    public void click(Player p, int slot, ClickType click) {
        BiConsumer<Player, ClickType> a = actions.get(slot);
        if (a != null) a.accept(p, click);
    }

    private void set(int slot, ItemStack it, BiConsumer<Player, ClickType> a) {
        inventory.setItem(slot, it);
        if (a != null) actions.put(slot, a);
    }

    private TechRegistry reg() { return plugin.tech(); }

    private void back(Player p) {
        Bukkit.getScheduler().runTask(plugin, () -> new TechGui(plugin, p, true, 0).open(p));
    }

    private void save() {
        reg().save();
        render();
    }

    private void ask(Player p, String prompt, java.util.function.Consumer<String> in) {
        plugin.chat().ask(p, prompt, text -> {
            in.accept(text);
            reg().save();
        }, () -> open(p));
    }

    private void render() {
        inventory.clear();
        actions.clear();
        if (page == Page.PICK) renderPick();
        else renderEdit();
    }

    private void renderPick() {
        Set<String> used = new HashSet<>();
        for (TechEntry e : reg().entries().values()) used.add(e.ref);
        List<String> refs = new ArrayList<>();
        if (!used.contains("foodbox")) refs.add("foodbox");
        if (!used.contains("cooking")) refs.add("cooking");
        if (!used.contains("campfire")) refs.add("campfire");
        if (!used.contains("pal_bed")) refs.add("pal_bed");
        if (!used.contains("elevator")) refs.add("elevator");
        if (!used.contains("couple_ring")) refs.add("couple_ring");
        if (!used.contains("wedding_ring")) refs.add("wedding_ring");
        for (StationType t : plugin.stationTypes().types().values()) if (!used.contains("station:" + t.id)) refs.add("station:" + t.id);
        for (String kid : plugin.knuckles().all().keySet()) if (!used.contains("knuckle:" + kid)) refs.add("knuckle:" + kid);
        for (String rid : plugin.recipes().all().keySet()) if (!used.contains("recipe:" + rid)) refs.add("recipe:" + rid);
        int slot = 0;
        for (String ref : refs) {
            if (slot >= 45) break;
            TechEntry probe = new TechEntry("?");
            probe.ref = ref;
            ItemStack it = reg().result(probe);
            if (it == null) continue;
            set(slot++, TechGui.decorate(it, reg().name(probe), List.of("&8" + ref, ref.startsWith("recipe:") ? "&7연구하면 제작대에서 이 레시피를 쓸 수 있어요." : "", "&e클릭: 기술로 넣기"), false), (p, c) -> {
                TechEntry e = new TechEntry(reg().newId(TechRegistry.idBase(ref)));
                e.ref = ref;
                reg().entries().put(e.id, e);
                if (reg().ensureBench(e)) plugin.recipes().save();
                reg().save();
                Bukkit.getScheduler().runTask(plugin, () -> new TechAdminGui(plugin, Page.EDIT, e).open(p));
            });
        }
        if (slot == 0) inventory.setItem(22, Text.item(Material.BARRIER, "&7모든 작업장 · 음식통 · 너클 · 레시피가 이미 연구에 있어요", List.of()));
        set(45, Text.item(Material.OAK_DOOR, "&7◀ 뒤로", List.of()), (p, c) -> back(p));
    }

    private void renderEdit() {
        TechEntry e = entry;
        ItemStack result = reg().result(e);
        List<String> rl = new ArrayList<>();
        rl.add("&8" + e.ref);
        if (e.ref.equals("item")) {
            rl.add("");
            rl.add("&e클릭: 손에 든 아이템으로 바꾸기");
        }
        set(4, result == null ? Text.item(Material.BARRIER, reg().name(e), rl) : TechGui.decorate(result, reg().name(e), rl, false), (p, c) -> {
            if (!e.ref.equals("item")) return;
            ItemStack hand = p.getInventory().getItemInMainHand();
            if (hand.getType().isAir()) {
                plugin.msg(p, "&c아이템을 손에 들고 클릭하세요.");
                return;
            }
            ItemStack proto = hand.clone();
            proto.setAmount(1);
            e.item = proto;
            save();
        });

        ItemStack lv = Text.item(Material.EXPERIENCE_BOTTLE, "&e필요 레벨 &f" + e.level, List.of(
                "&7이 레벨이 되어야 해금할 수 있어요. (기술 창의 줄)", "", "&e좌클릭: +1  &e우클릭: -1", "&e쉬프트+클릭: 입력"));
        lv.setAmount(Math.max(1, Math.min(64, e.level)));
        set(19, lv, (p, c) -> {
            if (c.isShiftClick()) {
                ask(p, "&f필요 레벨을 입력하세요.", t -> e.level = Math.max(0, Integer.parseInt(t.trim())));
                return;
            }
            e.level = Math.max(0, e.level + (c.isRightClick() ? -1 : 1));
            save();
        });
        ItemStack pt = Text.item(Material.NETHER_STAR, "&e해금 포인트 &f" + e.points, List.of("", "&e좌클릭: +1  &e우클릭: -1"));
        pt.setAmount(Math.max(1, Math.min(64, e.points)));
        set(21, pt, (p, c) -> {
            e.points = Math.max(0, e.points + (c.isRightClick() ? -1 : 1));
            save();
        });
        set(23, Text.item(Material.GOLD_NUGGET, "&e만들 때 골드 &6" + Text.money(e.gold), List.of("&70 = 골드 없음", "", "&e클릭: 입력")), (p, c) ->
                ask(p, "&f골드를 입력하세요. &7(0 = 없음)", t -> e.gold = Math.max(0, Double.parseDouble(t.replace(",", "").trim()))));

        inventory.setItem(31, Text.item(Material.HOPPER, "&f만들 때 재료 ↓", List.of("&7해금한 뒤 만들 때마다 들어요.")));
        for (int i = 0; i < Math.min(9, e.materials.size()); i++) {
            ItemStack m = e.materials.get(i);
            set(36 + i, TechGui.decorate(m, "&f" + TechGui.itemName(m) + " ×" + m.getAmount(), List.of(
                    "&e우클릭: 개수 입력", "&c쉬프트+우클릭: 빼기"), false), (p, c) -> {
                if (c == ClickType.SHIFT_RIGHT) {
                    e.materials.remove(m);
                    save();
                } else if (c.isRightClick()) {
                    ask(p, "&f개수를 입력하세요.", t -> m.setAmount(Math.max(1, Integer.parseInt(t.trim()))));
                }
            });
        }
        set(49, Text.item(Material.LIME_DYE, "&a손에 든 아이템을 재료로", List.of("&7개수 = 손에 든 개수 (최대 9종)")), (p, c) -> {
            ItemStack hand = p.getInventory().getItemInMainHand();
            if (hand.getType().isAir()) {
                plugin.msg(p, "&c재료 아이템을 손에 들고 클릭하세요.");
                return;
            }
            for (ItemStack m : e.materials) if (m.isSimilar(hand)) {
                m.setAmount(m.getAmount() + hand.getAmount());
                save();
                return;
            }
            if (e.materials.size() >= 9) {
                plugin.msg(p, "&c재료는 9종까지예요.");
                return;
            }
            e.materials.add(hand.clone());
            save();
        });
        set(53, Text.item(Material.BARRIER, "&c기술 삭제", List.of("&7쉬프트+우클릭 두 번으로 삭제", "&8이미 해금한 사람의 기록도 의미가 없어져요")), (p, c) -> {
            if (c != ClickType.SHIFT_RIGHT) return;
            if (!deleteArmed) {
                deleteArmed = true;
                plugin.msg(p, "&c한 번 더 쉬프트+우클릭하면 삭제해요.");
                return;
            }
            reg().entries().remove(e.id);
            reg().save();
            back(p);
        });
        set(45, Text.item(Material.OAK_DOOR, "&7◀ 뒤로", List.of()), (p, c) -> back(p));
    }
}
