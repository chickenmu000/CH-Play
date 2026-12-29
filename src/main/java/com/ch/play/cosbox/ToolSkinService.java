package com.ch.play.cosbox;

import com.ch.play.CHPlay;
import com.ch.play.IA;
import com.ch.play.Text;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

import java.io.File;
import java.util.*;

/**
 * 도구 스킨: ItemsAdder 아이템 모양을 도구 · 무기에 "바르기".
 *  - 관리자가 손에 든 ItemsAdder 아이템을 스킨으로 등록 (/도구스킨관리 등록 <종류> <등급>)
 *  - 플레이어는 치장 랜덤박스(도구 스킨 박스)에서 뽑아서 가져요 (한 번 가지면 계속 써요)
 *  - /도구스킨 : 손에 든 도구(없으면 장착한 RPG 무기)에 가진 스킨을 발라요. 원래 모습으로 되돌리기 가능
 *  - 성능은 그대로, 모양만 바뀌어요
 */
public final class ToolSkinService implements Listener, TabExecutor {

    /** 종류 (한국어 이름 → 판별) */
    static final List<String> KINDS = List.of("곡괭이", "도끼", "삽", "괭이", "낚싯대", "활", "검", "스태프");

    /** 스태프·힐링 스태프는 같은 스킨을 같이 써요 */
    static String norm(String k) {
        if (k == null) return null;
        return k.replace(" ", "").equals("힐링스태프") ? "스태프" : k;
    }

    record Skin(String id, String kind, int grade, String name, String ia) {}

    private final CHPlay plugin;
    private final NamespacedKey skinKey, origModelKey, origCmdKey;
    private final Map<String, Skin> skins = new LinkedHashMap<>();
    private final File file, dataFile;
    private YamlConfiguration data;

    public ToolSkinService(CHPlay plugin) {
        this.plugin = plugin;
        skinKey = new NamespacedKey(plugin, "toolskin");
        origModelKey = new NamespacedKey(plugin, "toolskin_orig_model");
        origCmdKey = new NamespacedKey(plugin, "toolskin_orig_cmd");
        file = new File(plugin.getDataFolder(), "toolskins.yml");
        dataFile = new File(plugin.getDataFolder(), "toolskins-data.yml");
        load();
    }

    public void load() {
        skins.clear();
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection s = y.getConfigurationSection("skins");
        if (s != null) for (String id : s.getKeys(false)) {
            ConfigurationSection c = s.getConfigurationSection(id);
            if (c == null) continue;
            String kind = norm(c.getString("kind", ""));
            if (!KINDS.contains(kind)) continue;
            skins.put(id, new Skin(id, kind, Math.max(0, Math.min(2, c.getInt("grade", 0))), c.getString("name", id), c.getString("ia", "")));
        }
        data = YamlConfiguration.loadConfiguration(dataFile);
    }

    private void saveSkins() {
        YamlConfiguration y = new YamlConfiguration();
        for (Skin s : skins.values()) {
            String q = "skins." + s.id;
            y.set(q + ".kind", s.kind);
            y.set(q + ".grade", s.grade);
            y.set(q + ".name", s.name);
            y.set(q + ".ia", s.ia);
        }
        try {
            y.save(file);
        } catch (Exception e) {
            plugin.getLogger().warning("[도구스킨] 저장 실패: " + e);
        }
    }

    private void saveData() {
        try {
            data.save(dataFile);
        } catch (Exception e) {
            plugin.getLogger().warning("[도구스킨] 저장 실패: " + e);
        }
    }

    public Collection<Skin> all() { return skins.values(); }

    public Skin get(String id) { return skins.get(id); }

    public boolean owns(UUID u, String id) {
        return data.getStringList(u + ".owned").contains(id);
    }

    public boolean unlock(UUID u, String id) {
        if (!skins.containsKey(id)) return false;
        List<String> l = new ArrayList<>(data.getStringList(u + ".owned"));
        if (l.contains(id)) return false;
        l.add(id);
        data.set(u + ".owned", l);
        saveData();
        return true;
    }

    public ItemStack icon(Skin s) {
        ItemStack st = IA.stack(s.ia);
        return st == null ? new ItemStack(Material.IRON_PICKAXE) : st.clone();
    }

    // ------------------------------------------------------------------ 종류 판별

    /** 아이템 종류 (스킨을 바를 수 없으면 null) */
    public static String kindOf(ItemStack it) {
        if (it == null || it.getType().isAir()) return null;
        try {
            var wt = com.ch.rpgcore.item.RpgItems.getWeaponType(it);
            if (wt != null && KINDS.contains(norm(wt.korean()))) return norm(wt.korean());
        } catch (Throwable ignored) {
        }
        String m = it.getType().name();
        if (m.endsWith("_SWORD")) return "검";
        if (m.endsWith("_PICKAXE")) return "곡괭이";
        if (m.endsWith("_AXE")) return "도끼";
        if (m.endsWith("_SHOVEL")) return "삽";
        if (m.endsWith("_HOE")) return "괭이";
        if (it.getType() == Material.FISHING_ROD) return "낚싯대";
        return null;
    }

    // ------------------------------------------------------------------ 바르기 · 되돌리기

    @SuppressWarnings("deprecation")
    private void apply(ItemStack target, Skin s) {
        ItemMeta m = target.getItemMeta();
        PersistentDataContainer pdc = m.getPersistentDataContainer();
        // 처음 바를 때만 원래 모양을 기억해요
        if (!pdc.has(skinKey, PersistentDataType.STRING)) {
            String model = "";
            try {
                if (m.hasItemModel() && m.getItemModel() != null) model = m.getItemModel().toString();
            } catch (Throwable ignored) { }
            pdc.set(origModelKey, PersistentDataType.STRING, model);
            String cmd = "";
            try {
                if (m.hasCustomModelData()) {
                    StringJoiner j = new StringJoiner(",");
                    for (Float f : m.getCustomModelDataComponent().getFloats()) j.add(String.valueOf(f));
                    cmd = "f:" + j;
                }
            } catch (Throwable t) {
                try {
                    if (m.hasCustomModelData()) cmd = "i:" + m.getCustomModelData();
                } catch (Throwable ignored) { }
            }
            pdc.set(origCmdKey, PersistentDataType.STRING, cmd);
        }
        pdc.set(skinKey, PersistentDataType.STRING, s.id);
        target.setItemMeta(m);
        IA.skin(target, s.ia);
    }

    @SuppressWarnings("deprecation")
    private void restore(ItemStack target) {
        ItemMeta m = target.getItemMeta();
        PersistentDataContainer pdc = m.getPersistentDataContainer();
        if (!pdc.has(skinKey, PersistentDataType.STRING)) return;
        String model = pdc.getOrDefault(origModelKey, PersistentDataType.STRING, "");
        String cmd = pdc.getOrDefault(origCmdKey, PersistentDataType.STRING, "");
        try {
            m.setItemModel(model.isEmpty() ? null : NamespacedKey.fromString(model));
        } catch (Throwable ignored) { }
        try {
            if (cmd.startsWith("f:")) {
                var c = m.getCustomModelDataComponent();
                List<Float> fs = new ArrayList<>();
                for (String x : cmd.substring(2).split(",")) if (!x.isBlank()) fs.add(Float.parseFloat(x));
                c.setFloats(fs);
                c.setStrings(List.of());
                m.setCustomModelDataComponent(c);
            } else if (cmd.startsWith("i:")) {
                m.setCustomModelData(Integer.parseInt(cmd.substring(2)));
            } else {
                m.setCustomModelData(null);
            }
        } catch (Throwable ignored) { }
        pdc.remove(skinKey);
        pdc.remove(origModelKey);
        pdc.remove(origCmdKey);
        target.setItemMeta(m);
    }

    // ------------------------------------------------------------------ 내 도구 · 내 스킨

    /** 스킨을 바를 수 있는 내 도구 (인벤토리 0~35칸 + 왼손 + 장착 RPG 무기) */
    record Tool(String ref, String kind, ItemStack item) {}

    private List<Tool> tools(Player p) {
        List<Tool> out = new ArrayList<>();
        ItemStack[] c = p.getInventory().getStorageContents();
        for (int i = 0; i < c.length; i++) {
            ItemStack it = c[i];
            if (it == null || it.getType().isAir()) continue;
            try {
                if (com.ch.rpgcore.item.RpgItems.isCombatCopy(it)) continue;
            } catch (Throwable ignored) { }
            String k = kindOf(it);
            if (k != null) out.add(new Tool("inv:" + i, k, it));
        }
        ItemStack off = p.getInventory().getItemInOffHand();
        String ko = kindOf(off);
        if (ko != null) out.add(new Tool("off", ko, off));
        try {
            ItemStack w = com.ch.rpgcore.CHRPGCore.get().equipment().get(p.getUniqueId(), com.ch.rpgcore.equip.EquipSlot.WEAPON);
            String kw = kindOf(w);
            if (kw != null) out.add(0, new Tool("eq", kw, w));
        } catch (Throwable ignored) { }
        return out;
    }

    private ItemStack get(Player p, String ref) {
        if (ref.equals("off")) return p.getInventory().getItemInOffHand();
        if (ref.equals("eq")) {
            try {
                return com.ch.rpgcore.CHRPGCore.get().equipment().get(p.getUniqueId(), com.ch.rpgcore.equip.EquipSlot.WEAPON);
            } catch (Throwable t) {
                return null;
            }
        }
        if (ref.startsWith("inv:")) {
            try {
                return p.getInventory().getItem(Integer.parseInt(ref.substring(4)));
            } catch (RuntimeException e) {
                return null;
            }
        }
        return null;
    }

    private void set(Player p, String ref, ItemStack it) {
        if (ref.equals("off")) p.getInventory().setItemInOffHand(it);
        else if (ref.equals("eq")) {
            try {
                com.ch.rpgcore.CHRPGCore.get().equipment().set(p.getUniqueId(), com.ch.rpgcore.equip.EquipSlot.WEAPON, it);
            } catch (Throwable ignored) { }
        } else if (ref.startsWith("inv:")) p.getInventory().setItem(Integer.parseInt(ref.substring(4)), it);
    }

    private List<Skin> owned(Player p) {
        List<Skin> l = new ArrayList<>();
        for (Skin s : skins.values()) if (owns(p.getUniqueId(), s.id)) l.add(s);
        l.sort(Comparator.comparingInt((Skin s) -> KINDS.indexOf(s.kind)).thenComparingInt(s -> -s.grade).thenComparing(s -> s.name));
        return l;
    }

    private String skinOf(ItemStack it) {
        return it != null && it.hasItemMeta() ? it.getItemMeta().getPersistentDataContainer().get(skinKey, PersistentDataType.STRING) : null;
    }

    /** 바르기 (성공하면 true) */
    private boolean applyTo(Player p, String ref, String skinId) {
        ItemStack it = get(p, ref);
        Skin s = skins.get(skinId);
        if (it == null || it.getType().isAir() || s == null) {
            tell(p, "&c도구를 찾지 못했어요. 다시 열어 주세요.");
            return false;
        }
        if (!owns(p.getUniqueId(), skinId)) return false;
        String k = kindOf(it);
        if (!s.kind.equals(k)) {
            tell(p, "&c" + s.name + "&c 은(는) " + s.kind + " 스킨이에요.");
            return false;
        }
        ItemStack c = it.clone();
        apply(c, s);
        set(p, ref, c);
        p.playSound(p.getLocation(), Sound.ITEM_DYE_USE, 0.5f, 1.2f);
        tell(p, "&a" + s.name + " &a스킨을 발랐어요!");
        return true;
    }

    private void resetAt(Player p, String ref) {
        ItemStack it = get(p, ref);
        if (it == null || it.getType().isAir() || skinOf(it) == null) return;
        ItemStack c = it.clone();
        restore(c);
        set(p, ref, c);
        p.playSound(p.getLocation(), Sound.ITEM_BRUSH_BRUSHING_GENERIC, 0.4f, 1.0f);
        tell(p, "&7원래 모습으로 되돌렸어요.");
    }

    // ------------------------------------------------------------------ 모드 화면
    //  서버 → 클라  ts|열기|도구들|스킨들    도구: ref¤종류¤이름¤spec¤바른스킨id   스킨: id¤종류¤이름¤등급¤spec
    //               ts_msg|글
    //  클라 → 서버  ts_apply|ref|skin · ts_reset|ref · ts_close

    private static final String L = "¦", F = "¤";
    private final Set<UUID> modView = new HashSet<>();

    private static String c(String s) {
        if (s == null) return "";
        return s.replace("|", "/").replace(L, " ").replace(F, " ");
    }

    private static String itemName(ItemStack it) {
        if (it.hasItemMeta() && it.getItemMeta().hasDisplayName())
            return net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(it.getItemMeta().displayName());
        String n = it.getType().name().toLowerCase(Locale.ROOT).replace('_', ' ');
        return Character.toUpperCase(n.charAt(0)) + n.substring(1);
    }

    private void sendView(Player p, boolean open) {
        StringJoiner tj = new StringJoiner(L);
        for (Tool t : tools(p)) {
            String cur = skinOf(t.item);
            tj.add(String.join(F, t.ref, t.kind, c(itemName(t.item)), c(com.ch.play.pal.CaptureService.spec(t.item)), cur == null ? "" : cur));
        }
        StringJoiner sj = new StringJoiner(L);
        for (Skin s : owned(p))
            sj.add(String.join(F, c(s.id), s.kind, c(s.name), String.valueOf(s.grade), c(com.ch.play.pal.CaptureService.spec(icon(s)))));
        com.ch.play.Net.send(p, String.join("|", "ts", open ? "1" : "0", tj.toString(), sj.toString()));
    }

    private void tell(Player p, String msg) {
        if (modView.contains(p.getUniqueId()) && com.ch.play.Net.modded(p)) com.ch.play.Net.send(p, "ts_msg|" + c(msg));
        else plugin.msg(p, msg);
    }

    public void onMessage(Player p, String text) {
        String[] a = text.split("\\|", -1);
        switch (a[0]) {
            case "ts_close" -> modView.remove(p.getUniqueId());
            case "ts_apply" -> {
                if (a.length > 2) applyTo(p, a[1], a[2]);
                sendView(p, false);
            }
            case "ts_reset" -> {
                if (a.length > 1) resetAt(p, a[1]);
                sendView(p, false);
            }
            default -> { }
        }
    }

    public void open(Player p) {
        if (com.ch.play.Net.modded(p)) {
            modView.add(p.getUniqueId());
            sendView(p, true);
            return;
        }
        p.openInventory(new Gui(p).getInventory());
    }

    // ------------------------------------------------------------------ 상자 창 (모드 없을 때): 가진 스킨 전부 → 손에 든 도구에 바르기

    final class Gui implements InventoryHolder {
        final Inventory inv;
        final Map<Integer, Skin> slots = new HashMap<>();

        Gui(Player p) {
            inv = Bukkit.createInventory(this, 54, Text.c("도구 스킨 · 손에 든 도구에 발라요"));
            ItemStack hand = p.getInventory().getItemInMainHand();
            String hk = kindOf(hand);
            String cur = skinOf(hand);
            int i = 0;
            for (Skin s : owned(p)) {
                if (i >= 45) break;
                boolean fit = s.kind.equals(hk);
                ItemStack look = icon(s);
                ItemStack ic = Text.item(Material.PAPER, CosBoxService.GCOL[s.grade] + s.name, List.of(
                        "&7" + s.kind + " 스킨 · " + CosBoxService.GCOL[s.grade] + CosBoxService.GRADE[s.grade],
                        s.id.equals(cur) ? "&a✔ 지금 바른 스킨" : fit ? "&e클릭 &f손에 든 " + hk + "에 바르기" : "&8" + s.kind + "을(를) 들면 바를 수 있어요"));
                look.setItemMeta(ic.getItemMeta());
                inv.setItem(i, look);
                slots.put(i++, s);
            }
            ItemStack glass = Text.item(Material.GRAY_STAINED_GLASS_PANE, " ", List.of());
            for (int k = 45; k < 54; k++) inv.setItem(k, glass);
            inv.setItem(49, Text.item(Material.BARRIER, "&c원래 모습으로", List.of("&7손에 든 도구의 스킨을 지워요")));
            if (slots.isEmpty()) inv.setItem(22, Text.item(Material.BOOK, "&7가진 도구 스킨이 없어요", List.of(
                    "&7치장 상점의 &f도구 스킨 박스&7에서 뽑을 수 있어요", "&8(/치장상점)")));
        }

        @Override
        public Inventory getInventory() { return inv; }
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder() instanceof Gui g)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p)) return;
        int raw = e.getRawSlot();
        String ref = "inv:" + p.getInventory().getHeldItemSlot();
        if (raw == 49) resetAt(p, ref);
        else {
            Skin s = g.slots.get(raw);
            if (s == null) return;
            if (kindOf(p.getInventory().getItemInMainHand()) == null) {
                plugin.msg(p, "&c" + s.kind + "을(를) 손에 들고 다시 열어 주세요.");
                return;
            }
            applyTo(p, ref, s.id);
        }
        p.openInventory(new Gui(p).getInventory());
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof Gui) e.setCancelled(true);
    }

    @EventHandler
    public void onQuitTs(org.bukkit.event.player.PlayerQuitEvent e) {
        modView.remove(e.getPlayer().getUniqueId());
    }

    // ------------------------------------------------------------------ 명령어

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (cmd.getName().equals("도구스킨")) {
            if (s instanceof Player p) open(p);
            return true;
        }
        if (!s.hasPermission("chplay.admin")) {
            plugin.msg(s, "&c권한이 없어요.");
            return true;
        }
        String sub = a.length > 0 ? a[0] : "";
        switch (sub) {
            case "등록" -> {
                if (!(s instanceof Player p) || a.length < 3) {
                    plugin.msg(s, "&7ItemsAdder 아이템을 들고: /도구스킨관리 등록 <종류> <일반|희귀|전설> [이름]");
                    plugin.msg(s, "&7종류: " + String.join(", ", KINDS) + " (힐링 스태프도 스태프로 등록)");
                    return true;
                }
                String kind = norm(a[1]);
                int grade = Arrays.asList(CosBoxService.GRADE).indexOf(a[2]);
                if (!KINDS.contains(kind) || grade < 0) {
                    plugin.msg(s, "&c종류나 등급이 틀렸어요.");
                    return true;
                }
                String ia = IA.idOf(p.getInventory().getItemInMainHand());
                if (ia == null) {
                    plugin.msg(s, "&c손에 ItemsAdder 아이템을 들어 주세요.");
                    return true;
                }
                String name = a.length > 3 ? String.join(" ", Arrays.copyOfRange(a, 3, a.length))
                        : Text.plainName(p.getInventory().getItemInMainHand().getItemMeta().hasDisplayName()
                        ? net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer.legacyAmpersand()
                        .serialize(p.getInventory().getItemInMainHand().getItemMeta().displayName()) : ia);
                String id = ia.replace(":", "_");
                skins.put(id, new Skin(id, kind, grade, name, ia));
                saveSkins();
                if (plugin.cosBox() != null) plugin.cosBox().load();
                plugin.msg(s, "&a도구 스킨 등록: &f" + name + " &7(" + kind + ", " + CosBoxService.GRADE[grade] + ", 아이디 " + id + ")");
            }
            case "삭제" -> {
                if (a.length < 2 || skins.remove(a[1]) == null) {
                    plugin.msg(s, "&7/도구스킨관리 삭제 <아이디>");
                    return true;
                }
                saveSkins();
                if (plugin.cosBox() != null) plugin.cosBox().load();
                plugin.msg(s, "&a지웠어요: " + a[1]);
            }
            case "목록" -> {
                if (skins.isEmpty()) plugin.msg(s, "&7등록된 도구 스킨이 없어요.");
                for (Skin k : skins.values())
                    plugin.msg(s, CosBoxService.GCOL[k.grade] + "[" + CosBoxService.GRADE[k.grade] + "] &f" + k.name + " &7(" + k.kind + ") &8" + k.id);
            }
            case "지급" -> {
                Player to = a.length > 2 ? Bukkit.getPlayer(a[1]) : null;
                if (to == null || !skins.containsKey(a[2])) {
                    plugin.msg(s, "&7/도구스킨관리 지급 <플레이어> <아이디>");
                    return true;
                }
                plugin.msg(s, unlock(to.getUniqueId(), a[2]) ? "&a줬어요." : "&7이미 가지고 있어요.");
            }
            default -> {
                plugin.msg(s, "&e/도구스킨관리 등록 <종류> <일반|희귀|전설> [이름] &7- 든 ItemsAdder 아이템을 스킨으로");
                plugin.msg(s, "&e/도구스킨관리 삭제 <아이디> &7· &e목록 &7· &e지급 <플레이어> <아이디>");
            }
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        List<String> out = new ArrayList<>();
        if (!cmd.getName().equals("도구스킨관리")) return out;
        if (a.length == 1) out.addAll(List.of("등록", "삭제", "목록", "지급"));
        else if (a.length == 2 && a[0].equals("등록")) for (String k : KINDS) out.add(k.replace(" ", ""));
        else if (a.length == 3 && a[0].equals("등록")) out.addAll(List.of(CosBoxService.GRADE));
        else if (a.length == 2 && a[0].equals("삭제")) out.addAll(skins.keySet());
        else if (a.length == 2 && a[0].equals("지급")) Bukkit.getOnlinePlayers().forEach(p -> out.add(p.getName()));
        else if (a.length == 3 && a[0].equals("지급")) out.addAll(skins.keySet());
        String last = a.length == 0 ? "" : a[a.length - 1];
        out.removeIf(x -> !x.startsWith(last));
        return out;
    }
}
