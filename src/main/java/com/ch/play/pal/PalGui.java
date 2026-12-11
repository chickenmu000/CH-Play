package com.ch.play.pal;

import com.ch.play.CHPlay;
import com.ch.play.Mythic;
import com.ch.play.Text;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.text.SimpleDateFormat;
import java.util.*;
import java.util.function.Consumer;

/**
 * BOX     /펠 : 내 펠 상자 (이름 바꾸기 · 놓아주기)
 * TYPES   /펠관리 : 펠 종류 목록 · 새 펠 · 스피어
 * TYPE    펠 종류 편집: 이름 · 야생 몹 · 일할 때 몹 · 포획 확률 · 작업 레벨 · 아이콘
 * SPHERES 스피어: 등록(손에 든 아이템) · 배율 · 받기 · 삭제
 */
public final class PalGui implements InventoryHolder {

    public enum Page { BOX, TYPES, TYPE, SPHERES }

    public interface Action {
        void run(Player p, ClickType click);
    }

    private final CHPlay plugin;
    private final Page page;
    private final Player viewer;
    private final PalType type;
    private final Inventory inventory;
    private final Map<Integer, Action> actions = new HashMap<>();
    private int pageNo;
    private UUID releaseArmed;
    private long releaseAt;

    public PalGui(CHPlay plugin, Page page, Player viewer, PalType type) {
        this.plugin = plugin;
        this.page = page;
        this.viewer = viewer;
        this.type = type;
        String title = switch (page) {
            case BOX -> "&8펠 상자";
            case TYPES -> "&8펠 관리";
            case TYPE -> "&8펠 - " + Text.plainName(type.name);
            case SPHERES -> "&8펠 관리 - 스피어";
        };
        this.inventory = Bukkit.createInventory(this, 54, Text.c(title));
        render();
    }

    @Override
    public Inventory getInventory() { return inventory; }
    public Action action(int slot) { return actions.get(slot); }

    public void open(Player p) {
        render();
        p.openInventory(inventory);
    }

    private void go(Player p, PalGui next) {
        Bukkit.getScheduler().runTask(plugin, () -> next.open(p));
    }

    private void ask(Player p, String prompt, Consumer<String> onInput) {
        plugin.chat().ask(p, prompt, onInput, () -> open(p));
    }

    private void set(int slot, ItemStack it, Action a) {
        inventory.setItem(slot, it);
        if (a != null) actions.put(slot, a);
    }

    private void back(int slot, Runnable r) {
        set(slot, Text.item(Material.OAK_DOOR, "&7◀ 뒤로", List.of()), (p, c) -> r.run());
    }

    public void render() {
        inventory.clear();
        actions.clear();
        switch (page) {
            case BOX -> renderBox();
            case TYPES -> renderTypes();
            case TYPE -> renderType();
            case SPHERES -> renderSpheres();
        }
    }

    private ItemStack icon(PalType t) {
        ItemStack it = t != null && t.icon != null ? t.icon.clone() : new ItemStack(Material.NAME_TAG);
        it.setAmount(1);
        return it;
    }

    private static ItemStack named(ItemStack it, String name, List<String> lore) {
        ItemMeta meta = it.getItemMeta();
        meta.displayName(Text.c(name));
        List<Component> l = new ArrayList<>();
        for (String s : lore) l.add(Text.c(s));
        meta.lore(l);
        meta.addItemFlags(ItemFlag.values());
        it.setItemMeta(meta);
        return it;
    }

    // ------------------------------------------------------------------ 펠 상자

    private void renderBox() {
        List<OwnedPal> pals = plugin.palStorage().get(viewer.getUniqueId());
        int per = 45;
        int pages = Math.max(1, (pals.size() + per - 1) / per);
        pageNo = Math.max(0, Math.min(pageNo, pages - 1));
        SimpleDateFormat df = new SimpleDateFormat("yyyy.MM.dd");
        for (int i = 0; i < per; i++) {
            int idx = pageNo * per + i;
            if (idx >= pals.size()) break;
            OwnedPal pal = pals.get(idx);
            plugin.stations().fixPal(pal);
            boolean working = pal.station != null && !pal.station.isEmpty();
            PalType t = plugin.pals().type(pal.type);
            String name = pal.nick.isEmpty() ? (t == null ? pal.type : t.name) : "&f" + pal.nick;
            boolean armed = pal.id.equals(releaseArmed) && System.currentTimeMillis() - releaseAt < 3000;
            List<String> lore = new ArrayList<>();
            lore.add("&7종류: &f" + (t == null ? "&c없어진 종류 (" + pal.type + ")" : Text.plainName(t.name)));
            if (t != null) lore.add("&7작업: &f" + t.worksText());
            lore.add("&7잡은 날: &f" + df.format(new Date(pal.caughtAt)));
            if (working) lore.add("&a일하는 중: &f" + plugin.stations().stationName(pal.station));
            double hg = plugin.stations().hungerOf(pal);
            lore.add("&7배고픔: " + com.ch.play.station.StationService.bar((int) hg) + " &f" + (int) Math.ceil(hg) + "/100");
            lore.add("");
            lore.add("&e좌클릭: 이름 바꾸기");
            lore.add(armed ? "&c&l한 번 더 쉬프트+우클릭하면 놓아줘요" : "&c쉬프트+우클릭: 놓아주기");
            set(i, named(icon(t), name, lore), (p, c) -> {
                if (c == ClickType.SHIFT_RIGHT && working) {
                    plugin.msg(p, "&c일하는 펠은 놓아줄 수 없어요. 작업장에서 먼저 빼 주세요.");
                    return;
                }
                if (c == ClickType.SHIFT_RIGHT) {
                    if (pal.id.equals(releaseArmed) && System.currentTimeMillis() - releaseAt < 3000) {
                        pals.remove(pal);
                        plugin.palStorage().save(p.getUniqueId());
                        plugin.msg(p, "&7" + Text.plainName(name) + " 을(를) 놓아줬어요.");
                        releaseArmed = null;
                    } else {
                        releaseArmed = pal.id;
                        releaseAt = System.currentTimeMillis();
                    }
                    render();
                } else if (c.isLeftClick()) {
                    ask(p, "&f새 이름을 입력하세요. &7(- = 원래 이름)", text -> {
                        pal.nick = text.trim().equals("-") ? "" : text.trim();
                        plugin.palStorage().save(p.getUniqueId());
                    });
                }
            });
        }
        if (pals.isEmpty()) {
            inventory.setItem(22, Text.item(Material.SNOWBALL, "&7잡은 펠이 없어요", List.of(
                    "&7야생 펠을 보고 &fQ 꾹&7 → 확률 보기",
                    "&fQ 한 번 더&7 → 스피어 던지기, &f우클릭&7 → 취소",
                    "&7체력이 적을수록 잘 잡혀요.")));
        }
        if (pageNo > 0) set(48, Text.item(Material.ARROW, "&7◀ 이전 쪽", List.of()), (p, c) -> { pageNo--; render(); });
        if (pageNo < pages - 1) set(50, Text.item(Material.ARROW, "&7다음 쪽 ▶", List.of()), (p, c) -> { pageNo++; render(); });
        inventory.setItem(49, Text.item(Material.BOOK, "&f펠 " + pals.size() + "마리", List.of(
                "&7내 땅의 작업장을 우클릭해서 배치해요.")));
    }

    // ------------------------------------------------------------------ 펠 종류 목록

    private void renderTypes() {
        List<PalType> list = new ArrayList<>(plugin.pals().types().values());
        for (int i = 0; i < Math.min(45, list.size()); i++) {
            PalType t = list.get(i);
            boolean ok = Mythic.exists(t.mob);
            set(i, named(icon(t), "&f" + t.name, List.of(
                    "&8ID: " + t.id,
                    "&7야생 몹: &f" + (t.mob.isEmpty() ? "&c없음" : t.mob + (ok ? "" : " &c(MythicMobs 에 없음)")),
                    "&7작업: &f" + t.worksText(),
                    "&7기본 포획 확률: &f" + Text.money(t.capture) + "%",
                    "&7필요 스피어: &f" + plugin.pals().sphereNameForTier(t.requiredTier()) + " 이상 &8(등급 " + t.requiredTier() + ")",
                    "",
                    "&e클릭: 편집")), (p, c) -> go(p, new PalGui(plugin, Page.TYPE, p, t)));
        }
        set(46, Text.item(Material.EGG, "&a새 펠", List.of("&7클릭 후 채팅에 펠 이름 입력", "&7그다음 야생 펠 몹을 우클릭해서 연결")),
                (p, c) -> ask(p, "&f새 펠 이름을 입력하세요. &7(예: 꿀꿀이)", text -> {
                    String id = text.trim().replaceAll("[.\\s:'\"&]+", "_");
                    if (id.isEmpty()) return;
                    String base = id;
                    int n = 2;
                    while (plugin.pals().types().containsKey(id)) id = base + "_" + n++;
                    PalType t = new PalType(id);
                    t.name = "&f" + text.trim();
                    plugin.pals().types().put(id, t);
                    plugin.pals().saveTypes();
                    plugin.msg(p, "&a펠을 만들었어요. &e야생 펠 몹을 우클릭하세요. &7(30초)");
                    Bukkit.getScheduler().runTask(plugin, () -> {
                        p.closeInventory();
                        plugin.palListener().startLink(p, ent -> linkWild(p, t, ent));
                    });
                }));
        set(48, Text.item(Material.SNOWBALL, "&b스피어 관리", List.of("&7스피어 " + plugin.pals().spheres().size() + "종", "", "&e클릭: 열기")),
                (p, c) -> go(p, new PalGui(plugin, Page.SPHERES, p, null)));
        inventory.setItem(50, Text.item(Material.KNOWLEDGE_BOOK, "&7사용법", List.of(
                "&f1. &7MythicMobs 로 야생 펠 몹을 만들어 소환",
                "&f2. &7새 펠 → 이름 → 그 몹 우클릭",
                "&f3. &7작업 레벨 · 포획 확률 · 아이콘 설정",
                "",
                "&7확률 = 기본 × 스피어 배율 × (1 + 2 × 잃은 체력 비율)",
                "&7체력이 거의 없으면 3배")));
    }

    private void linkWild(Player p, PalType t, Entity ent) {
        String mythic = Mythic.type(ent);
        if (mythic == null) {
            plugin.msg(p, "&cMythicMobs 몹이 아니에요.");
            return;
        }
        t.mob = mythic;
        plugin.pals().saveTypes();
        plugin.msg(p, "&a야생 몹 연결: &f" + mythic);
        new PalGui(plugin, Page.TYPE, p, t).open(p);
    }

    // ------------------------------------------------------------------ 펠 종류 편집

    private void renderType() {
        PalType t = type;
        set(10, Text.item(Material.NAME_TAG, "&e이름 &f" + t.name, List.of("", "&e클릭: 바꾸기 (& 색코드)")),
                (p, c) -> ask(p, "&f이름을 입력하세요.", text -> {
                    t.name = text.contains("&") ? text : "&f" + text;
                    plugin.pals().saveTypes();
                }));
        set(12, Text.item(Material.ZOMBIE_SPAWN_EGG, "&e야생 몹 &f" + (t.mob.isEmpty() ? "&c없음" : t.mob), List.of(
                        "&7이 MythicMobs 몹을 스피어로 잡을 수 있어요.", "",
                        "&e좌클릭: 몹을 직접 우클릭해서 연결", "&e우클릭: 채팅으로 몹 이름 입력")),
                (p, c) -> {
                    if (c.isRightClick()) {
                        ask(p, "&fMythicMobs 몹 내부 이름을 입력하세요.", text -> {
                            t.mob = text.trim();
                            plugin.pals().saveTypes();
                        });
                        return;
                    }
                    p.closeInventory();
                    plugin.msg(p, "&e야생 펠 몹을 우클릭하세요. &7(30초)");
                    plugin.palListener().startLink(p, ent -> linkWild(p, t, ent));
                });
        set(14, Text.item(Material.ARMOR_STAND, "&e일할 때 몹 &f" + (t.workMob.isEmpty() ? "&7야생 몹과 같음" : t.workMob), List.of(
                        "&7거주구역에서 일할 때 소환할 MythicMobs 몹", "&8(야생과 다른 AI·모델을 쓰고 싶을 때)", "",
                        "&e클릭: 입력 (- = 야생 몹과 같음)")),
                (p, c) -> ask(p, "&f일할 때 쓸 MythicMobs 몹 이름을 입력하세요. &7(- = 같음)", text -> {
                    t.workMob = text.trim().equals("-") ? "" : text.trim();
                    plugin.pals().saveTypes();
                }));
        set(16, Text.item(Material.SNOWBALL, "&e기본 포획 확률 &f" + Text.money(t.capture) + "%", List.of(
                        "&7체력이 꽉 찼을 때 · 기본 스피어 기준", "&7체력이 거의 없으면 3배", "", "&e클릭: 입력")),
                (p, c) -> ask(p, "&f기본 포획 확률(%)을 입력하세요.", text -> {
                    t.capture = Math.max(0, Math.min(100, Double.parseDouble(text.replace("%", "").trim())));
                    plugin.pals().saveTypes();
                }));

        int slot = 28;
        for (WorkType w : WorkType.values()) {
            int lv = t.works.getOrDefault(w, 0);
            ItemStack it = Text.item(lv > 0 ? w.icon : Material.GRAY_DYE, (lv > 0 ? "&a" : "&7") + w.korean + " " + (lv > 0 ? lv + "레벨" : "없음"), List.of(
                    "&7레벨이 높을수록 작업이 빨라요 (최대 10)", "",
                    "&e좌클릭: +1  &e우클릭: -1", "&e쉬프트+클릭: 채팅으로 입력"));
            it.setAmount(Math.max(1, lv));
            set(slot++, it, (p, c) -> {
                int cur = t.works.getOrDefault(w, 0);
                if (c.isShiftClick()) {
                    ask(p, "&f" + w.korean + " 레벨을 입력하세요. &7(0~10, 0 = 없음)", text -> {
                        setWork(t, w, Integer.parseInt(text.trim()));
                        plugin.pals().saveTypes();
                    });
                    return;
                }
                setWork(t, w, cur + (c.isRightClick() ? -1 : 1));
                plugin.pals().saveTypes();
                render();
            });
        }

        int need = t.requiredTier();
        ItemStack gb = Text.item(Material.ENDER_EYE, "&d필요 스피어 등급 &f" + need + (t.grade == 0 ? " &7(자동)" : ""), List.of(
                "&7이 등급 이상의 스피어로만 잡을 수 있어요.",
                "&7지금: &f" + plugin.pals().sphereNameForTier(need) + " 이상",
                "",
                "&7자동 = 가장 높은 작업 레벨로",
                "&8 1~2 → 1, 3~4 → 2, 5~6 → 3, 7~8 → 4, 9~10 → 5",
                "",
                "&e좌클릭: +1  &e우클릭: -1 &8(0 = 자동)"));
        gb.setAmount(need);
        set(22, gb, (p, c) -> {
            t.grade = Math.max(0, Math.min(5, t.grade + (c.isRightClick() ? -1 : 1)));
            plugin.pals().saveTypes();
            render();
        });

        ItemStack ic = icon(t);
        set(40, named(ic, "&e펠 아이콘 &7(" + (t.icon == null ? "없음" : "설정됨") + ")", List.of(
                "&7펠 상자 · 포획 확률 창에 보여요.", "",
                "&e아이템을 커서에 들고 클릭: 그 아이템으로",
                "&e그냥 클릭: 손에 든 아이템으로",
                "&c쉬프트+우클릭: 아이콘 없애기")), (p, c) -> {
            if (c == ClickType.SHIFT_RIGHT) {
                t.icon = null;
                plugin.pals().saveTypes();
                render();
                return;
            }
            ItemStack cursor = p.getItemOnCursor();
            if (cursor == null || cursor.getType().isAir()) cursor = p.getInventory().getItemInMainHand();
            if (cursor == null || cursor.getType().isAir()) {
                plugin.msg(p, "&c아이콘으로 쓸 아이템을 손에 들거나 커서에 들고 클릭하세요.");
                return;
            }
            ItemStack copy = cursor.clone();
            copy.setAmount(1);
            t.icon = copy;
            plugin.pals().saveTypes();
            render();
        });

        set(53, Text.item(Material.BARRIER, "&c펠 종류 삭제", List.of("&7쉬프트+우클릭으로 삭제", "&8이미 잡은 펠은 '없어진 종류'로 남아요")), (p, c) -> {
            if (c != ClickType.SHIFT_RIGHT) return;
            plugin.pals().types().remove(t.id);
            plugin.pals().saveTypes();
            go(p, new PalGui(plugin, Page.TYPES, p, null));
        });
        back(45, () -> go(viewer, new PalGui(plugin, Page.TYPES, viewer, null)));
    }

    private static void setWork(PalType t, WorkType w, int lv) {
        lv = Math.max(0, Math.min(10, lv));
        if (lv == 0) t.works.remove(w);
        else t.works.put(w, lv);
    }

    // ------------------------------------------------------------------ 스피어

    private void renderSpheres() {
        int i = 0;
        for (PalRegistry.Sphere s : new ArrayList<>(plugin.pals().spheres().values())) {
            if (i >= 45) break;
            ItemStack it = s.item.clone();
            it.setAmount(1);
            set(i++, named(it, "&f" + s.id + " &7등급 " + s.tier + " · ×" + Text.money(s.power), List.of(
                    "&7등급 &f" + s.tier + " &7(이 등급 이하 펠을 잡아요)",
                    "&7포획 확률 배율 ×" + Text.money(s.power), "",
                    "&e좌클릭: 배율·등급 입력", "&e우클릭: 16개 받기",
                    "&e쉬프트+좌클릭: 손에 든 아이템 모양으로", "&c쉬프트+우클릭: 삭제")), (p, c) -> {
                if (c == ClickType.SHIFT_LEFT) {
                    ItemStack hand = p.getInventory().getItemInMainHand();
                    if (hand.getType().isAir()) {
                        plugin.msg(p, "&c모양으로 쓸 아이템을 손에 들어 주세요.");
                        return;
                    }
                    ItemStack proto = hand.clone();
                    proto.setAmount(1);
                    s.item = proto;
                    plugin.pals().saveSpheres();
                    render();
                } else if (c == ClickType.SHIFT_RIGHT) {
                    plugin.pals().spheres().remove(s.id);
                    plugin.pals().saveSpheres();
                    render();
                } else if (c.isRightClick()) {
                    p.getInventory().addItem(plugin.pals().sphereItem(s, 16));
                } else {
                    ask(p, "&f" + s.id + " &f<배율> [등급] 을 입력하세요. &7(예: 1.5 2)", text -> {
                        String[] a = text.trim().split("\\s+");
                        s.power = Math.max(0, Double.parseDouble(a[0]));
                        if (a.length > 1) s.tier = Math.max(1, Math.min(5, Integer.parseInt(a[1])));
                        plugin.pals().saveSpheres();
                    });
                }
            });
        }
        set(49, Text.item(Material.HOPPER, "&a손에 든 아이템을 스피어로 등록", List.of(
                "&7클릭 후 채팅에 &f<이름> <배율>", "&8예: 단단한 펠 스피어 1.5", "&8같은 이름이면 모양·배율을 바꿔요")), (p, c) -> {
            ItemStack hand = p.getInventory().getItemInMainHand();
            if (hand.getType().isAir()) {
                plugin.msg(p, "&c스피어로 쓸 아이템을 손에 들고 클릭하세요.");
                return;
            }
            ItemStack proto = hand.clone();
            proto.setAmount(1);
            ask(p, "&f<이름> <배율> 을 입력하세요. &7(예: 단단한 펠 스피어 1.5)", text -> {
                // 마지막 숫자 = 배율, 앞은 이름 (띄어쓰기 가능, ID 는 띄어쓰기 빼고)
                String t = text.trim();
                int sp = t.lastIndexOf(' ');
                double power = 1;
                String name = t;
                if (sp > 0) {
                    try {
                        power = Double.parseDouble(t.substring(sp + 1));
                        name = t.substring(0, sp).trim();
                    } catch (NumberFormatException ignored) {
                    }
                }
                String id = name.replaceAll("\\s+", "");
                PalRegistry.Sphere prev = plugin.pals().spheres().get(id);
                PalRegistry.Sphere ns = new PalRegistry.Sphere(id, proto, power);
                ns.tier = prev != null ? prev.tier : 1;
                plugin.pals().spheres().put(id, ns);
                plugin.pals().saveSpheres();
                plugin.msg(p, "&a스피어 등록: &f" + id + " ×" + Text.money(power));
            });
        });
        back(45, () -> go(viewer, new PalGui(plugin, Page.TYPES, viewer, null)));
    }
}
