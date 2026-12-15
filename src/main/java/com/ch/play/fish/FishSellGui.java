package com.ch.play.fish;

import com.ch.play.CHPlay;
import com.ch.play.Text;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.List;
import java.util.Map;

/**
 * 물고기 판매 (fish_sell.sk 를 플러그인으로)
 *   /물고기판매 : 위 45칸에 물고기를 올리고 [판매하기]
 *   무역 상점: 콘솔 "물고기판매 <닉> 무역" → 판매가 × fishing.sell.trade-mult (기본 1.5)
 *   가격 = 등급 기본가 × (1 + 길이 / fishing.sell.length-divisor(150))
 */
public final class FishSellGui implements Listener {

    private final CHPlay plugin;
    private final FishService fish;

    public FishSellGui(CHPlay plugin, FishService fish) {
        this.plugin = plugin;
        this.fish = fish;
    }

    private static final class Holder implements InventoryHolder {
        final boolean trade;
        Inventory inv;

        Holder(boolean trade) {
            this.trade = trade;
        }

        @Override
        public Inventory getInventory() { return inv; }
    }

    public void open(Player p, boolean trade) {
        Holder h = new Holder(trade);
        h.inv = Bukkit.createInventory(h, 54, Text.c(trade ? "&9[무역 물고기 판매]" : "&9[물고기 판매]"));
        for (int i = 45; i < 54; i++) h.inv.setItem(i, Text.item(Material.BLACK_STAINED_GLASS_PANE, " ", List.of()));
        button(h, 0);
        p.openInventory(h.inv);
    }

    private ItemStack paper(String name, List<String> lore) {
        ItemStack it = Text.item(Material.PAPER, name, lore);
        int cmd = plugin.getConfig().getInt("fishing.sell.button-model", 10193);
        if (cmd > 0) {
            ItemMeta m = it.getItemMeta();
            m.setCustomModelData(cmd);
            it.setItemMeta(m);
        }
        return it;
    }

    private void button(Holder h, long total) {
        double mult = mult(h);
        if (total > 1) h.inv.setItem(49, paper("&a[판매하기]", List.of("&7클릭 시 판매", "", "&f예상 판매가: &a" + Text.money(total) + "원")));
        else h.inv.setItem(49, paper("&a[판매하기]", h.trade
                ? List.of("&7물고기를 위에 올리고 클릭하세요!", "&6무역상점 전용 &f판매가 x" + Text.money(mult))
                : List.of("&7물고기를 위에 올리고 클릭하세요!")));
    }

    private double mult(Holder h) {
        return h.trade ? plugin.getConfig().getDouble("fishing.sell.trade-mult", 1.5) : 1;
    }

    // ------------------------------------------------------------------ 가격

    private static String plain(net.kyori.adventure.text.Component c) {
        return c == null ? "" : PlainTextComponentSerializer.plainText().serialize(c);
    }

    /** 물고기면 등급 (아니면 null) - 플러그인 물고기는 저장값, 예전 Skript 물고기는 설명 줄로 */
    String grade(ItemStack it) {
        if (it == null || !it.hasItemMeta()) return null;
        ItemMeta m = it.getItemMeta();
        String g = m.getPersistentDataContainer().get(fish.gradeKey, PersistentDataType.STRING);
        if (g != null) return g;
        List<net.kyori.adventure.text.Component> lore = m.lore();
        if (lore == null || lore.size() < 3 || !plain(lore.get(2)).contains("길이")) return null;
        String l1 = plain(lore.get(0));
        if (l1.contains("")) return "언커먼";
        if (l1.contains("")) return "레어";
        if (l1.contains("")) return "에픽";
        if (l1.contains("")) return "레전더리";
        return "커먼";
    }

    int length(ItemStack it) {
        ItemMeta m = it.getItemMeta();
        Integer l = m.getPersistentDataContainer().get(fish.lengthKey, PersistentDataType.INTEGER);
        if (l != null) return l;
        try {
            String s = plain(m.lore().get(2)).replace(" ", "").replace("길이:", "").replace("cm", "");
            return (int) Double.parseDouble(s);
        } catch (RuntimeException e) {
            return 0;
        }
    }

    long price(String grade, int length) {
        double base = plugin.getConfig().getDouble("fishing.sell.base." + grade, switch (grade) {
            case "언커먼" -> 14;
            case "레어" -> 40;
            case "에픽" -> 200;
            case "레전더리" -> 3000;
            default -> 5;
        });
        double div = Math.max(1, plugin.getConfig().getDouble("fishing.sell.length-divisor", 150));
        return (long) Math.floor(base * (1 + length / div));
    }

    private long total(Holder h) {
        long sum = 0;
        for (int i = 0; i < 45; i++) {
            ItemStack it = h.inv.getItem(i);
            String g = grade(it);
            if (g == null) continue;
            sum += (long) Math.floor(price(g, length(it)) * mult(h)) * it.getAmount();
        }
        return sum;
    }

    // ------------------------------------------------------------------ 이벤트

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getInventory().getHolder() instanceof Holder h) || !(e.getWhoClicked() instanceof Player p)) return;
        int raw = e.getRawSlot();
        if (raw >= 45 && raw < 54) {
            e.setCancelled(true);
            if (raw == 49) sell(p, h);
            return;
        }
        Bukkit.getScheduler().runTask(plugin, () -> button(h, total(h)));
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (!(e.getInventory().getHolder() instanceof Holder h)) return;
        for (int s : e.getRawSlots()) if (s >= 45 && s < 54) {
            e.setCancelled(true);
            return;
        }
        Bukkit.getScheduler().runTask(plugin, () -> button(h, total(h)));
    }

    private void sell(Player p, Holder h) {
        long sum = 0;
        int count = 0;
        for (int i = 0; i < 45; i++) {
            ItemStack it = h.inv.getItem(i);
            String g = grade(it);
            if (g == null) continue;
            sum += (long) Math.floor(price(g, length(it)) * mult(h)) * it.getAmount();
            count += it.getAmount();
            h.inv.setItem(i, null);
        }
        if (sum > 0) {
            plugin.economy().deposit(p, sum);
            plugin.msg(p, "&f물고기 " + count + "마리를 판매하여 총 &a" + Text.money(sum) + "원&f 수익을 얻었습니다.");
            p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.5f, 1.2f);
            plugin.daily().progress(p, "fishsell", count);
        } else {
            plugin.msg(p, "&c판매할 물고기가 없습니다!");
            p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.5f, 1f);
        }
        button(h, 0);
    }

    /** 팔지 않고 닫으면 돌려줘요 */
    @EventHandler
    public void onClose(InventoryCloseEvent e) {
        if (!(e.getInventory().getHolder() instanceof Holder h) || !(e.getPlayer() instanceof Player p)) return;
        int back = 0;
        for (int i = 0; i < 45; i++) {
            ItemStack it = h.inv.getItem(i);
            if (it == null || it.getType().isAir()) continue;
            Map<Integer, ItemStack> left = p.getInventory().addItem(it);
            left.values().forEach(r -> p.getWorld().dropItemNaturally(p.getLocation(), r));
            h.inv.setItem(i, null);
            back++;
        }
        if (back > 0) plugin.msg(p, "&7판매하지 않은 물고기를 인벤토리로 돌려받았습니다.");
    }
}
