package com.ch.play.station;

import com.ch.play.CHPlay;
import com.ch.play.Text;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;

/** /작업장목록 (연구 remote_stations): 내 작업장 전체 상태 보기 (보기 전용) */
public final class RemoteStations implements CommandExecutor, Listener {
    private final CHPlay plugin;

    public RemoteStations(CHPlay plugin) {
        this.plugin = plugin;
    }

    private static final class Holder implements InventoryHolder {
        Inventory inv;

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!(sender instanceof Player p)) return true;
        if (plugin.tech().exists("remote_stations") && !plugin.tech().has(p.getUniqueId(), "remote_stations")) {
            plugin.msg(p, "&c연구소에서 '원격 작업장 확인'을 먼저 연구해야 해요.");
            return true;
        }
        List<Station> mine = new ArrayList<>();
        for (Station st : plugin.stations().all()) if (p.getUniqueId().equals(st.owner)) mine.add(st);
        Holder h = new Holder();
        int size = Math.min(54, Math.max(9, (mine.size() + 8) / 9 * 9));
        h.inv = Bukkit.createInventory(h, size, Text.c("&8내 작업장 " + mine.size() + "개"));
        int slot = 0;
        for (Station st : mine) {
            if (slot >= size) break;
            StationType t = plugin.stationTypes().type(st.typeId);
            ItemStack icon = t == null ? new ItemStack(Material.BARRIER) : plugin.stationTypes().item(t, 1);
            int items = 0;
            for (ItemStack it : st.storage) if (it != null && !it.getType().isAir()) items += it.getAmount();
            List<String> lore = new ArrayList<>();
            lore.add("&7위치: &f" + st.world + " " + st.x + ", " + st.y + ", " + st.z);
            lore.add("&7펠: &f" + st.workers.size() + "/" + (t == null ? 0 : t.slots));
            lore.add("&7상태: " + plugin.stations().status(st, t));
            if (st.hungry) lore.add("&c배고픈 펠이 있어요");
            if (st.sleeping > 0) lore.add("&9자는 펠 " + st.sleeping + "마리");
            lore.add("&7보관함: &f" + items + "개" + (st.full ? " &c(가득)" : ""));
            h.inv.setItem(slot++, Text.item(icon.getType(), t == null ? "&c없어진 작업장" : t.name, lore));
            ItemStack shown = h.inv.getItem(slot - 1);
            if (shown != null && icon.hasItemMeta() && icon.getItemMeta().hasItemModel()) {
                var m = shown.getItemMeta();
                m.setItemModel(icon.getItemMeta().getItemModel());
                shown.setItemMeta(m);
            }
        }
        if (mine.isEmpty()) h.inv.setItem(4, Text.item(Material.BARRIER, "&7설치한 작업장이 없어요", List.of()));
        p.openInventory(h.inv);
        return true;
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (e.getInventory().getHolder() instanceof Holder) e.setCancelled(true);
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getInventory().getHolder() instanceof Holder) e.setCancelled(true);
    }
}
