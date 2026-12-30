package com.ch.play.station;

import com.ch.play.CHPlay;
import com.ch.play.Text;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.*;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * /작업장관리 → 음식 설정
 *   음식통에 넣을 수 있는 음식 · 포만감, 배고픔이 줄어드는 속도, 먹기 시작하는 배고픔
 */
public final class FoodGui implements InventoryHolder, StationMenu {

    private final CHPlay plugin;
    private final Inventory inventory;
    private final Map<Integer, BiConsumer<Player, ClickType>> actions = new HashMap<>();

    public FoodGui(CHPlay plugin) {
        this.plugin = plugin;
        this.inventory = Bukkit.createInventory(this, 54, Text.c("&8음식 설정 (펠 포만감)"));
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

    private FoodService food() { return plugin.food(); }

    private void ask(Player p, String prompt, Consumer<Double> in) {
        plugin.chat().ask(p, prompt, text -> {
            in.accept(Double.parseDouble(text.replace(",", "").replace("%", "").trim()));
            food().saveSettings();
        }, () -> open(p));
    }

    private static ItemStack lore(ItemStack base, List<String> extra) {
        ItemStack it = base.clone();
        it.setAmount(1);
        ItemMeta meta = it.getItemMeta();
        List<Component> l = new ArrayList<>();
        if (meta.lore() != null) l.addAll(meta.lore());
        for (String s : extra) l.add(Text.c(s));
        meta.lore(l);
        meta.addItemFlags(ItemFlag.values());
        it.setItemMeta(meta);
        return it;
    }

    private void render() {
        inventory.clear();
        actions.clear();
        int slot = 0;
        // 일반 음식 (아이템 종류)
        List<Material> mats = new ArrayList<>(food().values().keySet());
        mats.sort(Comparator.comparingDouble(m -> food().values().get(m)));
        for (Material m : mats) {
            if (slot >= 45) break;
            double v = food().values().get(m);
            set(slot++, lore(new ItemStack(m), List.of("", "&7포만감 &a+" + Text.money(v),
                    "&e좌클릭: 포만감 입력", "&c쉬프트+우클릭: 빼기")), (p, c) -> {
                if (c == ClickType.SHIFT_RIGHT) {
                    food().values().remove(m);
                    food().saveSettings();
                    render();
                } else if (c.isLeftClick()) {
                    ask(p, "&f" + m.name() + " 포만감을 입력하세요. &7(0~100)", d -> food().values().put(m, Math.max(0, Math.min(100, d))));
                }
            });
        }
        // 커스텀 음식 (ItemsAdder 등)
        for (FoodService.Custom cf : new ArrayList<>(food().custom())) {
            if (slot >= 45) break;
            set(slot++, lore(cf.item, List.of("", "&d커스텀 음식", "&7포만감 &a+" + Text.money(cf.value),
                    "&e좌클릭: 포만감 입력", "&c쉬프트+우클릭: 빼기")), (p, c) -> {
                if (c == ClickType.SHIFT_RIGHT) {
                    food().custom().remove(cf);
                    food().saveSettings();
                    render();
                } else if (c.isLeftClick()) {
                    ask(p, "&f포만감을 입력하세요. &7(0~100)", d -> cf.value = Math.max(0, Math.min(100, d)));
                }
            });
        }

        ItemStack line = Text.item(Material.BLACK_STAINED_GLASS_PANE, " ", List.of());
        for (int i = 45; i < 54; i++) inventory.setItem(i, line);
        set(45, Text.item(Material.OAK_DOOR, "&7◀ 작업장 관리", List.of()), (p, c) ->
                Bukkit.getScheduler().runTask(plugin, () -> new StationAdminGui(plugin, StationAdminGui.Page.LIST, null).open(p)));
        set(46, Text.item(Material.CLOCK, "&e배고픔 줄어드는 속도 &f" + Text.money(food().perMinute) + "/분", List.of(
                "&7일할 때 1분에 줄어드는 배고픔 (100 = 배부름)", "&8근처에 아무도 없어도 그대로 줄어요", "", "&e클릭: 입력")), (p, c) ->
                ask(p, "&f1분에 줄어드는 배고픔을 입력하세요. &7(예: 2)", d -> food().perMinute = Math.max(0, d)));
        set(47, Text.item(Material.BOWL, "&e먹기 시작 &f" + Text.money(food().eatBelow) + " 아래", List.of(
                "&7배고픔이 이 값보다 낮아지면 음식통에서 먹어요", "", "&e클릭: 입력")), (p, c) ->
                ask(p, "&f먹기 시작하는 배고픔을 입력하세요. &7(0~100, 예: 60)", d -> food().eatBelow = Math.max(0, Math.min(100, d))));
        set(48, Text.item(Material.COOKED_BEEF, "&e목록에 없는 음식 &a+" + Text.money(food().otherFood), List.of(
                "&7위 목록에 없지만 먹을 수 있는 아이템의 포만감", "&80 = 목록에 있는 음식만 음식통에 넣을 수 있어요", "", "&e클릭: 입력")), (p, c) ->
                ask(p, "&f목록에 없는 음식의 포만감을 입력하세요. &7(0 = 안 받기)", d -> food().otherFood = Math.max(0, Math.min(100, d))));
        set(49, Text.item(Material.LIME_DYE, "&a손에 든 아이템을 음식으로", List.of(
                "&7클릭 후 채팅에 포만감 입력",
                "&7일반 아이템은 그 종류 전부, 커스텀 아이템(ItemsAdder 등)은 그 아이템만",
                "&7먹을 수 없는 아이템도 펠 먹이로 넣을 수 있어요")), (p, c) -> {
            ItemStack hand = p.getInventory().getItemInMainHand();
            if (hand.getType().isAir()) {
                plugin.msg(p, "&c음식으로 쓸 아이템을 손에 들고 클릭하세요.");
                return;
            }
            ItemStack proto = hand.clone();
            plugin.chat().ask(p, "&f포만감을 입력하세요. &7(0~100)", text -> {
                double d = Math.max(0, Math.min(100, Double.parseDouble(text.replace(",", "").trim())));
                food().put(proto, d);
            }, () -> open(p));
        });
        set(52, Text.item(Material.ARMOR_STAND, "&e음식통 모양 " + (com.ch.play.IA.isIa(food().model) ? "&f" + food().model : "&8블록"), List.of(
                "&bItemsAdder 가구 &7(ia:네임스페이스:아이디)를 넣으면",
                "&7음식통이 그 가구 모양이 되고, 아이템 아이콘도 바뀌어요.",
                "&8(자리에는 보이지 않는 방벽이 놓여요)",
                "&7가구 음식통: 우클릭 열기, 웅크리고 좌클릭 회수",
                "&7새로 설치하는 음식통부터 적용돼요.",
                "", "&e클릭: 입력 (- = 블록으로)")), (p, c) ->
                plugin.chat().ask(p, "&fItemsAdder 가구 아이디를 입력하세요. &7(예: ia:chicken:food_box, - = 블록)", text -> {
                    String m = text.trim();
                    if (m.equals("-")) {
                        food().model = "";
                        food().saveSettings();
                        return;
                    }
                    if (!m.startsWith("ia:")) m = "ia:" + m;
                    if (com.ch.play.IA.available() && !com.ch.play.IA.exists(com.ch.play.IA.id(m))) {
                        plugin.msg(p, "&cItemsAdder 에 그런 아이템이 없어요: " + com.ch.play.IA.id(m));
                        return;
                    }
                    food().model = m;
                    food().saveSettings();
                    plugin.msg(p, "&a음식통 모양을 ItemsAdder 가구로 했어요.");
                }, () -> open(p)));
        inventory.setItem(53, Text.item(Material.BOOK, "&7안내", List.of(
                "&7펠 배고픔: 100 = 배부름, 0 = 배고파서 쉬어요",
                "&7일하면 줄고, &f" + Text.money(food().eatBelow) + "&7 아래가 되면",
                "&7같은 마을(땅)의 음식통에서 하나씩 먹어요",
                "&7음식이 아닌 건 음식통에 넣으면 돌려줘요")));
    }
}
