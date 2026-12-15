package com.ch.play.life;

import com.ch.play.CHPlay;
import com.ch.play.Text;
import com.ch.play.pal.PalType;
import com.ch.play.station.StationMenu;
import com.ch.play.tech.TechRegistry;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** /도감 : 펠 도감 (잡은 종류 · 종류별 잡은 수 · 모으기 보상) */
public final class DexGui implements InventoryHolder, StationMenu {

    public static final class Cmd implements CommandExecutor {
        private final CHPlay plugin;

        public Cmd(CHPlay plugin) {
            this.plugin = plugin;
        }

        @Override
        public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
            if (sender instanceof Player p) new DexGui(plugin, p, 0).open();
            return true;
        }
    }

    private final CHPlay plugin;
    private final Player viewer;
    private int page;
    private final Inventory inv;

    public DexGui(CHPlay plugin, Player viewer, int page) {
        this.plugin = plugin;
        this.viewer = viewer;
        this.page = page;
        this.inv = Bukkit.createInventory(this, 54, Text.c("&8펠 도감"));
    }

    @Override
    public Inventory getInventory() { return inv; }

    public void open() {
        render();
        viewer.openInventory(inv);
    }

    private List<PalType> list() {
        List<PalType> l = new ArrayList<>(plugin.pals().types().values());
        l.sort(Comparator.comparingInt((PalType t) -> t.rarity).thenComparing(t -> t.id));
        return l;
    }

    private void render() {
        inv.clear();
        TechRegistry.Data d = plugin.tech().data(viewer);
        int limit = plugin.pioneer().captureLimit();
        List<PalType> l = list();
        int from = page * 45;
        for (int i = 0; i < 45 && from + i < l.size(); i++) {
            PalType t = l.get(from + i);
            String rar = PalType.RARITY[Math.max(1, Math.min(6, t.rarity))];
            if (d.caught.contains(t.id)) {
                int n = d.catches.getOrDefault(t.id, 1);
                int num = from + i + 1;
                ItemStack it = t.icon == null ? new ItemStack(Material.NAME_TAG) : t.icon.clone();
                it.editMeta(m -> {
                    m.displayName(Text.c("&f#" + num + " " + t.name));
                    m.lore(Text.lines(List.of(
                            "&7희귀도: " + rar,
                            "&7잡은 수: &f" + n + (n >= limit ? " &8(경험치 다 받음)" : " &8(경험치 " + n + "/" + limit + ")"))));
                });
                inv.setItem(i, it);
            } else {
                inv.setItem(i, Text.item(Material.GRAY_DYE, "&8#" + (from + i + 1) + " ???", List.of("&7희귀도: " + rar, "&8아직 못 잡았어요")));
            }
        }
        for (int i = 45; i < 54; i++) inv.setItem(i, Text.item(Material.BLACK_STAINED_GLASS_PANE, " ", List.of()));
        if (page > 0) inv.setItem(45, Text.item(Material.ARROW, "&f이전", List.of()));
        if (from + 45 < l.size()) inv.setItem(53, Text.item(Material.ARROW, "&f다음", List.of()));

        List<String> lore = new ArrayList<>();
        for (var en : plugin.pioneer().dexRewards().entrySet()) {
            boolean got = d.dexClaimed.contains(en.getKey());
            lore.add((got ? "&a✔ " : d.caught.size() >= en.getKey() ? "&e● " : "&8○ ") + "&f" + en.getKey() + "종 &7- "
                    + (en.getValue()[0] > 0 ? "&6" + Text.money(en.getValue()[0]) + "G " : "")
                    + (en.getValue()[1] > 0 ? "&b경험치 " + en.getValue()[1] : ""));
        }
        lore.add("");
        lore.add("&7같은 펠은 " + limit + "마리까지 개척 경험치를 줘요.");
        inv.setItem(49, Text.item(Material.KNOWLEDGE_BOOK, "&d도감 " + d.caught.size() + " / " + l.size() + "종", lore));
    }

    @Override
    public void click(Player p, int slot, ClickType click) {
        if (slot == 45 && page > 0) {
            page--;
            render();
        } else if (slot == 53 && (page + 1) * 45 < list().size()) {
            page++;
            render();
        }
    }
}
