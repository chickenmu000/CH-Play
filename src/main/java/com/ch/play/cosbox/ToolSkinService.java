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
    static final List<String> KINDS = List.of("곡괭이", "도끼", "삽", "괭이", "낚싯대", "활", "검", "스태프", "힐링 스태프");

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
            String kind = c.getString("kind", "");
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
            if (wt != null && KINDS.contains(wt.korean())) return wt.korean();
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

    // ------------------------------------------------------------------ 창

    /** 어느 아이템에 바를지: 손 (없으면 장착 무기) */
    private record Target(ItemStack item, boolean equipped) {}

    private Target target(Player p) {
        ItemStack hand = p.getInventory().getItemInMainHand();
        boolean combatCopy = false;
        try {
            combatCopy = com.ch.rpgcore.item.RpgItems.isCombatCopy(hand);
        } catch (Throwable ignored) { }
        if (!combatCopy && kindOf(hand) != null) return new Target(hand, false);
        try {
            ItemStack w = com.ch.rpgcore.CHRPGCore.get().equipment().get(p.getUniqueId(), com.ch.rpgcore.equip.EquipSlot.WEAPON);
            if (kindOf(w) != null) return new Target(w, true);
        } catch (Throwable ignored) { }
        return null;
    }

    private void putBack(Player p, Target t, ItemStack changed) {
        if (t.equipped) {
            try {
                com.ch.rpgcore.CHRPGCore.get().equipment().set(p.getUniqueId(), com.ch.rpgcore.equip.EquipSlot.WEAPON, changed);
            } catch (Throwable ignored) { }
        } else p.getInventory().setItemInMainHand(changed);
    }

    final class Gui implements InventoryHolder {
        final Inventory inv;
        final Map<Integer, Skin> slots = new HashMap<>();
        final String kind;

        Gui(Player p, Target t) {
            kind = kindOf(t.item);
            inv = Bukkit.createInventory(this, 54, Text.c("도구 스킨 · " + kind + (t.equipped ? " (장착 무기)" : "")));
            String cur = t.item.hasItemMeta() ? t.item.getItemMeta().getPersistentDataContainer().get(skinKey, PersistentDataType.STRING) : null;
            int i = 0;
            for (Skin s : skins.values()) {
                if (!s.kind.equals(kind) || !owns(p.getUniqueId(), s.id) || i >= 45) continue;
                ItemStack ic = Text.item(Material.PAPER, CosBoxService.GCOL[s.grade] + s.name, List.of(
                        CosBoxService.GCOL[s.grade] + "[" + CosBoxService.GRADE[s.grade] + "]",
                        s.id.equals(cur) ? "&a✔ 지금 바른 스킨" : "&e클릭 &f이 스킨 바르기"));
                ItemStack look = icon(s);
                look.setItemMeta(ic.getItemMeta());
                inv.setItem(i, look);
                slots.put(i++, s);
            }
            ItemStack glass = Text.item(Material.GRAY_STAINED_GLASS_PANE, " ", List.of());
            for (int k = 45; k < 54; k++) inv.setItem(k, glass);
            inv.setItem(49, Text.item(Material.BARRIER, "&c원래 모습으로", List.of("&7바른 스킨을 지워요", "&8(스킨은 계속 가지고 있어요)")));
            if (slots.isEmpty()) inv.setItem(22, Text.item(Material.BOOK, "&7가진 " + kind + " 스킨이 없어요", List.of(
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
        Target t = target(p);
        if (t == null || !g.kind.equals(kindOf(t.item))) {
            p.closeInventory();
            plugin.msg(p, "&c스킨을 바를 도구를 다시 들어 주세요.");
            return;
        }
        ItemStack it = t.item.clone();
        if (raw == 49) {
            restore(it);
            putBack(p, t, it);
            plugin.msg(p, "&7원래 모습으로 되돌렸어요.");
            p.playSound(p.getLocation(), Sound.ITEM_BRUSH_BRUSHING_GENERIC, 0.4f, 1.0f);
            p.openInventory(new Gui(p, target(p)).getInventory());
            return;
        }
        Skin s = g.slots.get(raw);
        if (s == null) return;
        apply(it, s);
        putBack(p, t, it);
        plugin.msg(p, "&a" + s.name + " &a스킨을 발랐어요!");
        p.playSound(p.getLocation(), Sound.ITEM_DYE_USE, 0.5f, 1.2f);
        p.openInventory(new Gui(p, target(p)).getInventory());
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof Gui) e.setCancelled(true);
    }

    // ------------------------------------------------------------------ 명령어

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (cmd.getName().equals("도구스킨")) {
            if (!(s instanceof Player p)) return true;
            Target t = target(p);
            if (t == null) {
                plugin.msg(p, "&c스킨을 바를 도구를 손에 들어 주세요. &7(검 · 곡괭이 · 도끼 · 삽 · 괭이 · 낚싯대 · RPG 무기)");
                return true;
            }
            p.openInventory(new Gui(p, t).getInventory());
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
                    plugin.msg(s, "&7종류: " + String.join(", ", KINDS).replace("힐링 스태프", "힐링스태프"));
                    return true;
                }
                String kind = a[1].equals("힐링스태프") ? "힐링 스태프" : a[1];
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
