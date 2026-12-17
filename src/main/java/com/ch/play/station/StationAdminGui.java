package com.ch.play.station;

import com.ch.play.CHPlay;
import com.ch.play.Text;
import com.ch.play.pal.WorkType;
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
 * /작업장관리
 *   LIST: 작업장 종류 목록 · 새 작업장
 *   EDIT: 이름 · 작업 · 등급 · 블록 · 펠 칸 · 필요 레벨 · 생산 시간 · 생산품 · 아이템 받기 · 삭제
 */
public final class StationAdminGui implements InventoryHolder, StationMenu {

    public enum Page { LIST, EDIT, RECIPES, RECIPE }

    private final CHPlay plugin;
    private final Page page;
    private final StationType type;
    private final CraftRecipe recipe;
    private final Inventory inventory;
    private final Map<Integer, BiConsumer<Player, ClickType>> actions = new HashMap<>();
    private UUID deleteArmed;

    public StationAdminGui(CHPlay plugin, Page page, StationType type) {
        this(plugin, page, type, null);
    }

    public StationAdminGui(CHPlay plugin, Page page, StationType type, CraftRecipe recipe) {
        this.plugin = plugin;
        this.page = page;
        this.type = type;
        this.recipe = recipe;
        String title = switch (page) {
            case LIST -> "&8작업장 관리";
            case EDIT -> "&8작업장 - " + Text.plainName(type.name);
            case RECIPES -> "&8제작 레시피";
            case RECIPE -> "&8레시피 - " + recipe.id;
        };
        this.inventory = Bukkit.createInventory(this, 54, Text.c(title));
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

    private void go(Player p, StationAdminGui next) {
        Bukkit.getScheduler().runTask(plugin, () -> next.open(p));
    }

    private void ask(Player p, String prompt, Consumer<String> onInput) {
        plugin.chat().ask(p, prompt, text -> {
            onInput.accept(text);
            plugin.stationTypes().save();
        }, () -> open(p));
    }

    private void save() {
        plugin.stationTypes().save();
        render();
    }

    private void render() {
        inventory.clear();
        actions.clear();
        switch (page) {
            case LIST -> renderList();
            case EDIT -> renderEdit();
            case RECIPES -> renderRecipes();
            case RECIPE -> renderRecipe();
        }
    }

    // ------------------------------------------------------------------ LIST

    private void renderList() {
        List<StationType> list = new ArrayList<>(plugin.stationTypes().types().values());
        list.sort(Comparator.comparing((StationType t) -> t.work.ordinal()).thenComparingInt(t -> t.tier));
        for (int i = 0; i < Math.min(45, list.size()); i++) {
            StationType t = list.get(i);
            set(i, Text.item(t.block, t.name, List.of(
                    "&8ID: " + t.id,
                    "&7" + StationType.tierName(t.tier) + " " + t.work.korean + " 작업장",
                    "&7펠 " + t.slots + "칸 · " + t.work.korean + " " + t.level + "레벨 이상",
                    "&7" + t.seconds() + "초마다 · 생산품 " + t.products.size() + "개",
                    "",
                    "&e좌클릭: 편집", "&e우클릭: 작업장 아이템 받기")), (p, c) -> {
                if (c.isRightClick()) p.getInventory().addItem(plugin.stationTypes().item(t, 1));
                else go(p, new StationAdminGui(plugin, Page.EDIT, t));
            });
        }
        set(49, Text.item(Material.CRAFTING_TABLE, "&a새 작업장", List.of("&7클릭 후 채팅에 이름 입력", "&8예: 하급 벌목장")), (p, c) ->
                plugin.chat().ask(p, "&f새 작업장 이름을 입력하세요. &7(예: 하급 벌목장)", text -> {
                    String id = text.trim().replaceAll("[.\\s:'\"&]+", "_");
                    if (id.isEmpty()) return;
                    String base = id;
                    int n = 2;
                    while (plugin.stationTypes().types().containsKey(id)) id = base + "_" + n++;
                    StationType t = new StationType(id);
                    t.name = "&f" + text.trim();
                    plugin.stationTypes().types().put(id, t);
                    plugin.stationTypes().save();
                    Bukkit.getScheduler().runTask(plugin, () -> new StationAdminGui(plugin, Page.EDIT, t).open(p));
                }, null));
        set(47, Text.item(Material.WRITABLE_BOOK, "&e제작 레시피", List.of("&7레시피 " + plugin.recipes().all().size() + "개 (모든 제작대 공용)", "", "&e클릭: 열기")),
                (p, c) -> go(p, new StationAdminGui(plugin, Page.RECIPES, null)));
        set(50, Text.item(Material.BREAD, "&6음식 설정", List.of("&7음식통에 넣을 음식 · 포만감", "&7배고픔 속도 · 먹기 시작 값", "", "&e클릭: 열기")),
                (p, c) -> Bukkit.getScheduler().runTask(plugin, () -> new FoodGui(plugin).open(p)));
        set(48, Text.item(plugin.food().block, "&6음식통 받기", List.of("&7펠이 배고프면 여기서 먹어요.", "&8값·배고픔 속도: plugins/CH-Play/food.yml", "", "&e좌클릭: 1개  &e우클릭: 16개")),
                (p, c) -> p.getInventory().addItem(plugin.food().item(c.isRightClick() ? 16 : 1)));
        inventory.setItem(51, Text.item(Material.KNOWLEDGE_BOOK, "&7사용법", List.of(
                "&f1. &7작업장 종류를 만들고 생산품을 넣어요",
                "&f2. &7우클릭으로 작업장 아이템을 받아요",
                "&8   (/작업장관리 지급 <ID> [개수] [닉])",
                "&f3. &7플레이어가 자기 땅에 설치 → 우클릭 → 펠 배치",
                "",
                "&7속도 = 펠마다 1 + (작업 레벨 - 1) × 0.15",
                "&7근처 32칸에 아무도 없으면 1/10 속도")));
    }

    // ------------------------------------------------------------------ EDIT

    private void renderEdit() {
        StationType t = type;
        set(10, Text.item(Material.NAME_TAG, "&e이름 " + t.name, List.of("", "&e클릭: 바꾸기 (& 색코드)")), (p, c) ->
                ask(p, "&f이름을 입력하세요.", text -> t.name = text.contains("&") ? text : StationType.tierColor(t.tier) + text));

        set(11, Text.item(t.work.icon, "&e작업 &f" + t.work.korean, List.of("&7이 작업 레벨이 있는 펠만 배치돼요.", "", "&e클릭: 다음 작업")), (p, c) -> {
            WorkType[] all = WorkType.values();
            int i = t.work.ordinal();
            i = (i + (c.isRightClick() ? all.length - 1 : 1)) % all.length;
            t.work = all[i];
            save();
        });

        ItemStack tier = Text.item(Material.EXPERIENCE_BOTTLE, "&e등급 " + StationType.tierColor(t.tier) + StationType.tierName(t.tier), List.of(
                "&7등급을 바꾸면 펠 칸 · 필요 레벨 · 시간이", "&7기본값(하급 1칸·1레벨·60초 / 중급 2칸·4레벨·50초 / 상급 3칸·7레벨·40초)으로 바뀌어요.",
                "", "&e좌클릭: 올리기  &e우클릭: 내리기"));
        tier.setAmount(t.tier);
        set(12, tier, (p, c) -> {
            int nt = Math.max(1, Math.min(3, t.tier + (c.isRightClick() ? -1 : 1)));
            if (nt == t.tier) return;
            t.tier = nt;
            t.slots = nt;
            t.level = nt == 1 ? 1 : nt == 2 ? 4 : 7;
            t.seconds = nt == 1 ? 60 : nt == 2 ? 50 : 40;
            save();
        });

        set(13, Text.item(t.block, "&e블록 &f" + t.block.name(), List.of("&7설치하면 이 블록이 돼요.", "",
                "&e클릭: 손에 든 블록으로", "&b손에 ItemsAdder 가구를 들고 클릭하면 &7그 가구 모양으로")), (p, c) -> {
            ItemStack hand = p.getInventory().getItemInMainHand();
            String ia = com.ch.play.IA.idOf(hand);
            if (ia != null) {
                t.model = com.ch.play.IA.PREFIX + ia;
                plugin.msg(p, "&a모양을 ItemsAdder 가구 &f" + ia + " &a로 했어요. &7이미 설치된 작업장도 바뀌어요.");
                save();
                return;
            }
            Material m = hand.getType();
            if (m.isAir() || !m.isBlock()) {
                plugin.msg(p, "&c블록이나 ItemsAdder 가구를 손에 들고 클릭하세요.");
                return;
            }
            t.block = m;
            if (t.hasModel()) {
                t.model = "";
                plugin.msg(p, "&a가구 모양을 없애고 블록 &f" + m.name() + " &a로 했어요.");
            }
            save();
        });

        ItemStack slots = Text.item(Material.ARMOR_STAND, "&e펠 칸 &f" + t.slots, List.of("", "&e좌클릭: +1  &e우클릭: -1 &8(1~3)"));
        slots.setAmount(t.slots);
        set(14, slots, (p, c) -> {
            t.slots = Math.max(1, Math.min(3, t.slots + (c.isRightClick() ? -1 : 1)));
            save();
        });

        ItemStack lv = Text.item(Material.ENCHANTED_BOOK, "&e필요 작업 레벨 &f" + t.level, List.of(
                "&7" + t.work.korean + " 레벨이 이 이상인 펠만 배치돼요.", "", "&e좌클릭: +1  &e우클릭: -1 &8(1~10)"));
        lv.setAmount(t.level);
        set(15, lv, (p, c) -> {
            t.level = Math.max(1, Math.min(10, t.level + (c.isRightClick() ? -1 : 1)));
            save();
        });

        set(16, Text.item(Material.CLOCK, "&e생산 시간 &f" + t.seconds() + "초", List.of("&7속도 ×1 기준 한 번 생산하는 시간", "", "&e클릭: 입력")), (p, c) ->
                ask(p, "&f생산 시간(초)을 입력하세요.", text -> t.seconds = Math.max(1, Integer.parseInt(text.replace("초", "").trim()))));

        set(20, Text.item(Material.ARMOR_STAND, "&e모양 (모델) " + (t.hasModel() ? "&f" + t.model : "&8없음"), List.of(
                "&7MythicMobs 몹 이름 (ModelEngine 모델)이나",
                "&bItemsAdder 가구 &7(ia:네임스페이스:아이디)를 넣으면",
                "&7블록 대신 그 모양이 보여요.",
                "&7ItemsAdder 가구면 작업장 아이템 아이콘도 그 모양이 돼요.",
                "&8(자리에는 보이지 않는 방벽이 놓여요)",
                "&7모델 작업장: 우클릭 열기, 웅크리고 좌클릭 회수",
                "", "&e클릭: 입력 (- = 없애기)")), (p, c) ->
                ask(p, "&fMythicMobs 몹 이름 또는 &bia:네임스페이스:아이디 &f를 입력하세요. &7(- = 없애기)", text -> {
                    String m = text.trim();
                    if (m.equals("-")) {
                        t.model = "";
                        return;
                    }
                    if (com.ch.play.IA.isIa(m) || (m.contains(":") && !m.startsWith("ia:"))) {
                        if (!m.startsWith("ia:")) m = "ia:" + m;
                        if (com.ch.play.IA.available() && !com.ch.play.IA.exists(com.ch.play.IA.id(m))) {
                            plugin.msg(p, "&cItemsAdder 에 그런 아이템이 없어요: " + com.ch.play.IA.id(m));
                            return;
                        }
                        t.model = m;
                        plugin.msg(p, "&a모양을 ItemsAdder 가구로 했어요. &7이미 설치된 작업장도 바뀌어요. 아이템은 새로 받은 것부터 아이콘이 바뀌어요.");
                        return;
                    }
                    if (com.ch.play.Mythic.available() && !com.ch.play.Mythic.exists(m)) {
                        plugin.msg(p, "&cMythicMobs 에 그런 몹이 없어요: " + m);
                        return;
                    }
                    t.model = m;
                }));
        if (t.work == WorkType.CRAFT) {
            inventory.setItem(22, Text.item(Material.WRITABLE_BOOK, "&f제작대예요", List.of(
                    "&7만들 수 있는 것은 &e제작 레시피&7에서 정해요.",
                    "&7레시피마다 필요한 제작대 등급이 있어요.")));
            set(31, Text.item(Material.BOOK, "&e제작 레시피 열기", List.of()), (p, c) -> go(p, new StationAdminGui(plugin, Page.RECIPES, null)));
            set(47, Text.item(t.block, "&a작업장 아이템 받기", List.of("&7좌클릭: 1개  &7우클릭: 16개")), (p, c) ->
                    p.getInventory().addItem(plugin.stationTypes().item(t, c.isRightClick() ? 16 : 1)));
            deleteButton(t);
            set(45, Text.item(Material.OAK_DOOR, "&7◀ 뒤로", List.of()), (p, c) -> go(p, new StationAdminGui(plugin, Page.LIST, null)));
            return;
        }
        // 생산품 27~44
        for (int i = 0; i < Math.min(18, t.products.size()); i++) {
            StationType.Product pr = t.products.get(i);
            ItemStack it = pr.item.clone();
            ItemMeta meta = it.getItemMeta();
            List<Component> lore = new ArrayList<>();
            if (meta.lore() != null) lore.addAll(meta.lore());
            lore.add(Text.c(""));
            lore.add(Text.c("&7개수 &f" + pr.item.getAmount() + " &7· 확률 &f" + Text.money(pr.chance) + "%"));
            lore.add(Text.c("&e좌클릭: 확률 입력  &e우클릭: 개수 입력"));
            lore.add(Text.c("&c쉬프트+우클릭: 빼기"));
            meta.lore(lore);
            meta.addItemFlags(ItemFlag.values());
            it.setItemMeta(meta);
            set(27 + i, it, (p, c) -> {
                if (c == ClickType.SHIFT_RIGHT) {
                    t.products.remove(pr);
                    save();
                } else if (c.isRightClick()) {
                    ask(p, "&f개수를 입력하세요. &7(1~64)", text -> pr.item.setAmount(Math.max(1, Math.min(pr.item.getMaxStackSize(), Integer.parseInt(text.trim())))));
                } else {
                    ask(p, "&f확률(%)을 입력하세요. &7(0~100)", text -> pr.chance = Math.max(0, Math.min(100, Double.parseDouble(text.replace("%", "").trim()))));
                }
            });
        }
        inventory.setItem(22, Text.item(Material.HOPPER, "&f생산품 ↓", List.of(
                "&7생산할 때마다 각 생산품이 확률로 나와요.", "&7보관함 5칸이 가득 차면 멈춰요.")));
        set(49, Text.item(Material.LIME_DYE, "&a손에 든 아이템을 생산품으로", List.of(
                "&7개수 = 손에 든 개수, 확률 100%", "&7(ItemsAdder 아이템도 돼요)")), (p, c) -> {
            ItemStack hand = p.getInventory().getItemInMainHand();
            if (hand.getType().isAir()) {
                plugin.msg(p, "&c생산품으로 쓸 아이템을 손에 들고 클릭하세요.");
                return;
            }
            if (t.products.size() >= 18) {
                plugin.msg(p, "&c생산품은 18개까지예요.");
                return;
            }
            t.products.add(new StationType.Product(hand.clone(), 100));
            save();
        });
        set(47, Text.item(t.block, "&a작업장 아이템 받기", List.of("&7좌클릭: 1개  &7우클릭: 16개")), (p, c) ->
                p.getInventory().addItem(plugin.stationTypes().item(t, c.isRightClick() ? 16 : 1)));
        deleteButton(t);
        set(45, Text.item(Material.OAK_DOOR, "&7◀ 뒤로", List.of()), (p, c) -> go(p, new StationAdminGui(plugin, Page.LIST, null)));
    }

    private void deleteButton(StationType t) {
        set(53, Text.item(Material.BARRIER, "&c작업장 종류 삭제", List.of(
                "&7쉬프트+우클릭 두 번으로 삭제",
                "&8이미 설치된 작업장은 일을 멈춰요 (부수면 펠이 돌아와요)")), (p, c) -> {
            if (c != ClickType.SHIFT_RIGHT) return;
            if (deleteArmed == null) {
                deleteArmed = p.getUniqueId();
                plugin.msg(p, "&c한 번 더 쉬프트+우클릭하면 삭제해요.");
                return;
            }
            plugin.stationTypes().types().remove(t.id);
            plugin.stationTypes().save();
            go(p, new StationAdminGui(plugin, Page.LIST, null));
        });
    }

    // ------------------------------------------------------------------ 레시피

    private static String itemName(ItemStack it) {
        if (it.hasItemMeta() && it.getItemMeta().hasDisplayName()) {
            return net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(it.getItemMeta().displayName());
        }
        return it.getType().name().toLowerCase(Locale.ROOT).replace('_', ' ');
    }

    private static ItemStack decorate(ItemStack base, String name, List<String> extra) {
        ItemStack it = base.clone();
        ItemMeta meta = it.getItemMeta();
        if (name != null) meta.displayName(Text.c(name));
        List<Component> lore = new ArrayList<>();
        if (name == null && meta.lore() != null) lore.addAll(meta.lore());
        for (String s : extra) lore.add(Text.c(s));
        meta.lore(lore);
        meta.addItemFlags(ItemFlag.values());
        it.setItemMeta(meta);
        return it;
    }

    private void renderRecipes() {
        List<CraftRecipe> list = new ArrayList<>(plugin.recipes().all().values());
        list.sort(Comparator.comparingInt(r -> r.tier));
        for (int i = 0; i < Math.min(45, list.size()); i++) {
            CraftRecipe r = list.get(i);
            List<String> lore = new ArrayList<>();
            lore.add("&8ID: " + r.id);
            lore.add("&7재료:");
            for (ItemStack ing : r.ingredients) lore.add("&8- &f" + itemName(ing) + " ×" + ing.getAmount());
            lore.add("&7시간 &f" + r.seconds() + "초 &7· 필요 제작대 &f" + StationType.tierName(r.tier) + " 이상");
            lore.add("");
            lore.add("&e클릭: 편집");
            set(i, decorate(r.result, "&f" + itemName(r.result) + " ×" + r.result.getAmount(), lore),
                    (p, c) -> go(p, new StationAdminGui(plugin, Page.RECIPE, null, r)));
        }
        set(49, Text.item(Material.LIME_DYE, "&a손에 든 아이템으로 새 레시피", List.of(
                "&7손에 든 아이템(개수 포함)이 결과물이 돼요.", "&7그다음 재료를 넣어요.")), (p, c) -> {
            ItemStack hand = p.getInventory().getItemInMainHand();
            if (hand.getType().isAir()) {
                plugin.msg(p, "&c만들 아이템을 손에 들고 클릭하세요.");
                return;
            }
            String id = itemName(hand).replaceAll("[.\\s:'\"&]+", "");
            if (id.isEmpty()) id = hand.getType().name();
            String base = id;
            int n = 2;
            while (plugin.recipes().all().containsKey(id)) id = base + n++;
            CraftRecipe r = new CraftRecipe(id, hand.clone());
            plugin.recipes().all().put(id, r);
            plugin.recipes().save();
            go(p, new StationAdminGui(plugin, Page.RECIPE, null, r));
        });
        set(45, Text.item(Material.OAK_DOOR, "&7◀ 뒤로", List.of()), (p, c) -> go(p, new StationAdminGui(plugin, Page.LIST, null)));
    }

    private void saveRecipe() {
        plugin.recipes().save();
        render();
    }

    private void renderRecipe() {
        CraftRecipe r = recipe;
        set(4, decorate(r.result, "&e결과: &f" + itemName(r.result) + " ×" + r.result.getAmount(), List.of(
                "", "&e클릭: 손에 든 아이템으로 바꾸기 (개수 포함)")), (p, c) -> {
            ItemStack hand = p.getInventory().getItemInMainHand();
            if (hand.getType().isAir()) {
                plugin.msg(p, "&c아이템을 손에 들고 클릭하세요.");
                return;
            }
            r.result = hand.clone();
            saveRecipe();
        });
        set(11, Text.item(Material.CLOCK, "&e시간 &f" + r.seconds() + "초", List.of("&7속도 ×1 기준 하나 만드는 시간", "", "&e클릭: 입력")), (p, c) ->
                plugin.chat().ask(p, "&f시간(초)을 입력하세요.", text -> {
                    r.seconds = Math.max(1, Integer.parseInt(text.replace("초", "").trim()));
                    plugin.recipes().save();
                }, () -> open(p)));
        ItemStack tier = Text.item(Material.CRAFTING_TABLE, "&e필요 제작대 " + StationType.tierColor(r.tier) + StationType.tierName(r.tier) + " 이상", List.of(
                "", "&e좌클릭: 올리기  &e우클릭: 내리기"));
        tier.setAmount(r.tier);
        set(15, tier, (p, c) -> {
            r.tier = Math.max(1, Math.min(3, r.tier + (c.isRightClick() ? -1 : 1)));
            saveRecipe();
        });
        inventory.setItem(22, Text.item(Material.HOPPER, "&f재료 ↓", List.of("&7같은 아이템은 한 줄로 넣어 주세요.")));
        for (int i = 0; i < Math.min(9, r.ingredients.size()); i++) {
            ItemStack ing = r.ingredients.get(i);
            set(27 + i, decorate(ing, null, List.of("", "&7개수 &f" + ing.getAmount(), "&e우클릭: 개수 입력", "&c쉬프트+우클릭: 빼기")), (p, c) -> {
                if (c == ClickType.SHIFT_RIGHT) {
                    r.ingredients.remove(ing);
                    saveRecipe();
                } else if (c.isRightClick()) {
                    plugin.chat().ask(p, "&f개수를 입력하세요.", text -> {
                        ing.setAmount(Math.max(1, Math.min(ing.getMaxStackSize(), Integer.parseInt(text.trim()))));
                        plugin.recipes().save();
                    }, () -> open(p));
                }
            });
        }
        set(49, Text.item(Material.LIME_DYE, "&a손에 든 아이템을 재료로", List.of("&7개수 = 손에 든 개수 (최대 9종)")), (p, c) -> {
            ItemStack hand = p.getInventory().getItemInMainHand();
            if (hand.getType().isAir()) {
                plugin.msg(p, "&c재료 아이템을 손에 들고 클릭하세요.");
                return;
            }
            for (ItemStack ing : r.ingredients) if (ing.isSimilar(hand)) {
                ing.setAmount(Math.min(ing.getMaxStackSize(), ing.getAmount() + hand.getAmount()));
                saveRecipe();
                return;
            }
            if (r.ingredients.size() >= 9) {
                plugin.msg(p, "&c재료는 9종까지예요.");
                return;
            }
            r.ingredients.add(hand.clone());
            saveRecipe();
        });
        set(53, Text.item(Material.BARRIER, "&c레시피 삭제", List.of("&7쉬프트+우클릭 두 번으로 삭제")), (p, c) -> {
            if (c != ClickType.SHIFT_RIGHT) return;
            if (deleteArmed == null) {
                deleteArmed = p.getUniqueId();
                plugin.msg(p, "&c한 번 더 쉬프트+우클릭하면 삭제해요.");
                return;
            }
            plugin.recipes().all().remove(r.id);
            plugin.recipes().save();
            go(p, new StationAdminGui(plugin, Page.RECIPES, null));
        });
        set(45, Text.item(Material.OAK_DOOR, "&7◀ 뒤로", List.of()), (p, c) -> go(p, new StationAdminGui(plugin, Page.RECIPES, null)));
    }
}
