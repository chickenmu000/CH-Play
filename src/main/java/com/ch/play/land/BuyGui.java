package com.ch.play.land;

import com.ch.play.CHPlay;
import com.ch.play.Text;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

import java.time.Duration;
import java.util.List;

/** 땅 구매 확인 창: [구매] [취소] */
public final class BuyGui implements InventoryHolder {

    public static final int YES = 11, INFO = 13, NO = 15;

    private final CHPlay plugin;
    private final Plot plot;
    private final Inventory inventory;

    public BuyGui(CHPlay plugin, Plot plot) {
        this.plugin = plugin;
        this.plot = plot;
        this.inventory = Bukkit.createInventory(this, 27, Text.c("&8땅 구매 " + plot.label()));
        ItemStack pane = Text.item(Material.GRAY_STAINED_GLASS_PANE, " ", List.of());
        for (int i = 0; i < 27; i++) inventory.setItem(i, pane);
        inventory.setItem(INFO, Text.item(Material.FILLED_MAP, "&e땅 " + plot.label(), List.of(
                "&7크기: &f" + plot.sizeX() + " x " + plot.sizeZ(),
                "&7위치: &f" + plot.minX + ", " + plot.minZ + " ~ " + plot.maxX + ", " + plot.maxZ,
                "&7필요: &f땅문서 1장" + (plot.price > 0 ? " &7+ &6" + Text.money(plot.price) + " 골드" : ""))));
        inventory.setItem(YES, Text.item(Material.LIME_WOOL, "&a구매하기", List.of("&7땅문서 1장을 써요.")));
        inventory.setItem(NO, Text.item(Material.RED_WOOL, "&c취소", List.of()));
    }

    @Override
    public Inventory getInventory() { return inventory; }
    public Plot plot() { return plot; }

    public void open(Player p) {
        p.openInventory(inventory);
    }

    /** 구매 처리 */
    public void buy(Player p) {
        p.closeInventory();
        if (plot.owned()) {
            plugin.msg(p, "&c그새 다른 사람이 샀어요.");
            return;
        }
        int max = plugin.getConfig().getInt("max-plots", 1);
        if (max > 0 && plugin.plots().ownedBy(p.getUniqueId()).size() >= max && !p.hasPermission("chplay.admin")) {
            plugin.msg(p, "&c땅은 " + max + "개까지 가질 수 있어요.");
            return;
        }
        int slot = -1;
        ItemStack[] inv = p.getInventory().getStorageContents();
        for (int i = 0; i < inv.length; i++) {
            if (plugin.deed().is(inv[i])) {
                slot = i;
                break;
            }
        }
        if (slot < 0) {
            plugin.msg(p, "&c땅문서가 없어요.");
            return;
        }
        if (plot.price > 0 && plugin.economy().ok() && plugin.economy().balance(p) < plot.price) {
            plugin.msg(p, "&c골드가 부족해요. &7(" + Text.money(plot.price) + " 골드)");
            return;
        }
        if (plot.price > 0) plugin.economy().withdraw(p, plot.price);
        ItemStack d = inv[slot];
        d.setAmount(d.getAmount() - 1);
        p.getInventory().setItem(slot, d.getAmount() <= 0 ? null : d);

        plot.owner = p.getUniqueId();
        plot.ownerName = p.getName();
        plot.trusted.clear();
        plot.home = null;
        plugin.plots().save();

        p.showTitle(Title.title(Text.c("&a땅 구매 완료"), Text.c("&f" + plot.label() + " &7(" + plot.sizeX() + "x" + plot.sizeZ() + ")"),
                Title.Times.times(Duration.ofMillis(200), Duration.ofMillis(1800), Duration.ofMillis(400))));
        p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.6f, 1.2f);
        plugin.msg(p, "&a" + plot.label() + " 땅을 샀어요! &7/땅 으로 관리할 수 있어요.");
    }
}
