package com.ch.play.tech;

import com.ch.play.CHPlay;
import com.ch.play.Text;
import com.ch.play.station.StationMenu;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.*;
import java.util.function.BiConsumer;

/**
 * /기술 : 레벨별 줄로 보이는 기술 창 (줄 맨 앞 = 레벨)
 *   해금 전: 클릭 → 기술 포인트로 해금
 *   해금 후: 클릭 → 재료(· 골드)를 내고 만들어 받기
 * admin = true 면 /기술관리: 클릭 → 편집, 아래에 새 기술 버튼
 */
public final class TechGui implements InventoryHolder, StationMenu {

    private static final int ROWS = 5;

    private final CHPlay plugin;
    private final Player viewer;
    private final boolean admin;
    private final Inventory inventory;
    private final Map<Integer, BiConsumer<Player, ClickType>> actions = new HashMap<>();
    private int pageNo;

    public TechGui(CHPlay plugin, Player viewer, boolean admin, int pageNo) {
        this.plugin = plugin;
        this.viewer = viewer;
        this.admin = admin;
        this.pageNo = pageNo;
        this.inventory = Bukkit.createInventory(this, 54, Text.c(admin ? "&8연구소 관리" : "&8연구소"));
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

    static ItemStack decorate(ItemStack base, String name, List<String> lore, boolean glint) {
        ItemStack it = base.clone();
        it.setAmount(1);
        ItemMeta meta = it.getItemMeta();
        if (name != null) meta.displayName(Text.c(name));
        List<Component> l = new ArrayList<>();
        for (String s : lore) l.add(Text.c(s));
        meta.lore(l);
        meta.addItemFlags(ItemFlag.values());
        if (glint) meta.setEnchantmentGlintOverride(true);
        it.setItemMeta(meta);
        return it;
    }

    static String itemName(ItemStack it) {
        if (it.hasItemMeta() && it.getItemMeta().hasDisplayName()) {
            return net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(it.getItemMeta().displayName());
        }
        return it.getType().name().toLowerCase(Locale.ROOT).replace('_', ' ');
    }

    static int count(Player p, ItemStack like) {
        int n = 0;
        for (ItemStack it : p.getInventory().getStorageContents()) if (it != null && it.isSimilar(like)) n += it.getAmount();
        return n;
    }

    private void render() {
        inventory.clear();
        actions.clear();
        TechRegistry.Data d = reg().data(viewer);
        int level = d.level;
        List<Map.Entry<Integer, List<TechEntry>>> rows = reg().rows();
        int pages = Math.max(1, (rows.size() + ROWS - 1) / ROWS);
        pageNo = Math.max(0, Math.min(pageNo, pages - 1));

        for (int r = 0; r < ROWS; r++) {
            int idx = pageNo * ROWS + r;
            if (idx >= rows.size()) break;
            int lv = rows.get(idx).getKey();
            boolean reached = level >= lv;
            ItemStack badge = Text.item(reached ? Material.EXPERIENCE_BOTTLE : Material.GLASS_BOTTLE,
                    (reached ? "&a" : "&7") + "Lv." + lv, List.of(reached ? "&7해금할 수 있는 레벨이에요." : "&c개척 레벨 " + lv + "이 되면 열려요."));
            badge.setAmount(Math.max(1, Math.min(64, lv)));
            inventory.setItem(r * 9, badge);
            List<TechEntry> list = rows.get(idx).getValue();
            for (int i = 0; i < list.size(); i++) entry(r * 9 + 1 + i, list.get(i), d, level);
        }

        if (pageNo > 0) set(45, Text.item(Material.ARROW, "&7◀ 이전", List.of()), (p, c) -> { pageNo--; render(); });
        if (pageNo < pages - 1) set(53, Text.item(Material.ARROW, "&7다음 ▶", List.of()), (p, c) -> { pageNo++; render(); });
        long need = plugin.pioneer().need(level);
        inventory.setItem(49, Text.item(Material.NETHER_STAR, "&b연구 포인트 &f" + d.points, List.of(
                "&7개척 레벨이 오를 때마다 &f" + reg().pointsPerLevel + "포인트&7를 받아요.",
                "&7개척 레벨: &f" + level + (level >= plugin.pioneer().maxLevel() ? " &6(MAX)" : " &7(" + d.exp + "/" + need + ")"),
                "&7해금한 기술: &f" + d.unlocked.size() + "/" + reg().entries().size())));
        if (admin) {
            set(47, Text.item(Material.LIME_DYE, "&a새 연구: 작업장 · 음식통 · 레시피", List.of("&7아직 연구에 없는 작업장 · 음식통 · 제작대 레시피를 골라 넣어요.", "&7레시피를 넣으면 연구해야 제작대에서 만들 수 있어요.")),
                    (p, c) -> go(p, new TechAdminGui(plugin, TechAdminGui.Page.PICK, null)));
            set(51, Text.item(Material.CHEST, "&a새 기술: 손에 든 아이템", List.of("&7다른 건축물 · 가구 · 아이템도 돼요.", "&7(ItemsAdder 아이템 가능)")), (p, c) -> {
                ItemStack hand = p.getInventory().getItemInMainHand();
                if (hand.getType().isAir()) {
                    plugin.msg(p, "&c기술로 넣을 아이템을 손에 들고 클릭하세요.");
                    return;
                }
                ItemStack proto = hand.clone();
                proto.setAmount(1);
                TechEntry e = new TechEntry(reg().newId(itemName(proto)));
                e.ref = "item";
                e.item = proto;
                reg().entries().put(e.id, e);
                reg().save();
                go(p, new TechAdminGui(plugin, TechAdminGui.Page.EDIT, e));
            });
        }
    }

    private void go(Player p, TechAdminGui next) {
        Bukkit.getScheduler().runTask(plugin, () -> next.open(p));
    }

    private void entry(int slot, TechEntry e, TechRegistry.Data d, int level) {
        ItemStack result = reg().result(e);
        boolean unlocked = d.unlocked.contains(e.id);
        List<String> lore = new ArrayList<>();
        if (result == null) {
            set(slot, Text.item(Material.BARRIER, reg().name(e), List.of("&8ID: " + e.id, admin ? "&e클릭: 편집" : "")),
                    admin ? (p, c) -> go(p, new TechAdminGui(plugin, TechAdminGui.Page.EDIT, e)) : null);
            return;
        }
        if (admin) lore.add("&8ID: " + e.id);
        lore.add("&7필요 개척 레벨: " + (level >= e.level ? "&a" : "&c") + e.level);
        lore.add("&7연구 포인트: " + (unlocked ? "&a연구함" : (d.points >= e.points ? "&a" : "&c") + e.points));
        if (e.ref.startsWith("recipe:")) {
            com.ch.play.station.CraftRecipe rc = plugin.recipes().get(e.ref.substring(7));
            lore.add("&7연구하면 &f제작대&7에서 만들 수 있어요.");
            if (rc != null) {
                lore.add("&7제작대 재료:");
                for (ItemStack m : rc.ingredients) lore.add("&8- &f" + itemName(m) + " ×" + m.getAmount());
            }
            lore.add("");
            if (admin) lore.add("&e클릭: 편집");
            else if (unlocked) lore.add("&a연구함");
            else if (level < e.level) lore.add("&c개척 레벨 " + e.level + "이 되면 연구할 수 있어요.");
            else lore.add("&e클릭: 연구 (" + e.points + "포인트)");
            String nm = unlocked || admin || level >= e.level ? reg().name(e) : "&8" + TechRegistry.text(reg().name(e));
            set(slot, decorate(result, nm, lore, unlocked && !admin), (p, c) -> {
                if (admin) { go(p, new TechAdminGui(plugin, TechAdminGui.Page.EDIT, e)); return; }
                if (!unlocked) unlock(p, e, d);
                render();
            });
            return;
        }
        lore.add("&7만들 때 재료:");
        for (ItemStack m : e.materials) {
            int have = count(viewer, m);
            lore.add((have >= m.getAmount() ? "&a" : "&c") + "- " + itemName(m) + " ×" + m.getAmount() + " &7(" + have + ")");
        }
        if (e.materials.isEmpty()) lore.add("&8- 없음");
        if (e.gold > 0) lore.add("&7골드: &6" + Text.money(e.gold));
        lore.add("");
        if (admin) lore.add("&e클릭: 편집");
        else if (unlocked) lore.add("&a연구함 &7- &e클릭: 만들기");
        else if (level < e.level) lore.add("&c개척 레벨 " + e.level + "이 되면 연구할 수 있어요.");
        else lore.add("&e클릭: 연구 (" + e.points + "포인트)");

        String name = unlocked || admin || level >= e.level ? reg().name(e) : "&8" + TechRegistry.text(reg().name(e));
        set(slot, decorate(result, name, lore, unlocked && !admin), (p, c) -> {
            if (admin) {
                go(p, new TechAdminGui(plugin, TechAdminGui.Page.EDIT, e));
                return;
            }
            if (!unlocked) unlock(p, e, d);
            else build(p, e);
            render();
        });
    }

    private void unlock(Player p, TechEntry e, TechRegistry.Data d) {
        String err = reg().unlock(p, e);
        if (err != null) plugin.msg(p, err);
    }

    private void build(Player p, TechEntry e) {
        String err = reg().build(p, e);
        if (err != null) plugin.msg(p, err);
    }
}
