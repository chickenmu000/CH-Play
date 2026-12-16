package com.ch.play.life;

import com.ch.play.CHPlay;
import com.ch.play.Text;
import com.ch.play.pal.OwnedPal;
import com.ch.play.pal.PalType;
import com.ch.play.station.Station;
import com.ch.play.station.StationMenu;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 일하는 펠 쓰다듬기: 일하는 펠 우클릭 → 창 → 쓰다듬기
 *   잠깐 작업 속도 × life.pet.boost (기본 1.5) , life.pet.seconds (기본 180초)
 *   같은 펠은 life.pet.cooldown (기본 300초) 뒤에 다시 쓰다듬을 수 있어요. 누구나 쓰다듬을 수 있어요.
 */
public final class PetService implements Listener {

    private final CHPlay plugin;
    /** 펠 → 빨라진 게 끝나는 시각 */
    private final Map<UUID, Long> boostUntil = new HashMap<>();
    /** 펠 → 다시 쓰다듬을 수 있는 시각 */
    private final Map<UUID, Long> readyAt = new HashMap<>();

    public PetService(CHPlay plugin) {
        this.plugin = plugin;
    }

    private double boostRate() { return Math.max(1, plugin.getConfig().getDouble("life.pet.boost", 1.5)); }
    private int seconds() { return Math.max(1, plugin.getConfig().getInt("life.pet.seconds", 180)); }
    private int cooldown() { return Math.max(0, plugin.getConfig().getInt("life.pet.cooldown", 300)); }

    /** 작업 속도 배율 (쓰다듬은 펠이면 boost) */
    public double boost(UUID pal) {
        Long until = boostUntil.get(pal);
        if (until == null) return 1;
        if (until < System.currentTimeMillis()) {
            boostUntil.remove(pal);
            return 1;
        }
        return boostRate();
    }

    public long boostLeft(UUID pal) {
        Long until = boostUntil.get(pal);
        return until == null ? 0 : Math.max(0, (until - System.currentTimeMillis()) / 1000);
    }

    public long cooldownLeft(UUID pal) {
        Long at = readyAt.get(pal);
        return at == null ? 0 : Math.max(0, (at - System.currentTimeMillis()) / 1000);
    }

    @EventHandler(priority = EventPriority.NORMAL)
    public void onTouch(PlayerInteractEntityEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        Station.Worker wk = plugin.stations().workerOf(e.getRightClicked());
        if (wk == null) return;
        e.setCancelled(true);
        new Menu(e.getPlayer(), e.getRightClicked(), wk).open();
    }

    public boolean pet(Player p, Entity mob, Station.Worker wk) {
        long cd = cooldownLeft(wk.pal());
        if (cd > 0) {
            p.sendActionBar(Text.c("&7아직 기분이 좋아요. &f" + Text.time(cd) + " &7뒤에 다시 쓰다듬을 수 있어요."));
            return false;
        }
        long now = System.currentTimeMillis();
        double petMul = plugin.traits().pet(plugin.palStorage().find(wk.owner(), wk.pal()));
        boostUntil.put(wk.pal(), now + (long) (seconds() * 1000L * petMul));
        readyAt.put(wk.pal(), now + cooldown() * 1000L);
        var l = mob.getLocation().add(0, mob.getHeight() + 0.3, 0);
        mob.getWorld().spawnParticle(Particle.HEART, l, 6, 0.4, 0.3, 0.4, 0);
        mob.getWorld().playSound(l, Sound.ENTITY_CAT_PURREOW, 0.2f, 1.3f);
        p.sendActionBar(Text.c("&d♥ &f기분이 좋아졌어요! &7작업 속도 &ax" + Text.money(boostRate()) + " &7(" + Text.time(seconds()) + ")"));
        plugin.daily().progress(p, "pet", 1);
        return true;
    }

    /** 일하는 펠 창 */
    private final class Menu implements InventoryHolder, StationMenu {
        private final Player viewer;
        private final Entity mob;
        private final Station.Worker wk;
        private final Inventory inv;

        Menu(Player viewer, Entity mob, Station.Worker wk) {
            this.viewer = viewer;
            this.mob = mob;
            this.wk = wk;
            this.inv = Bukkit.createInventory(this, 27, Text.c("&8일하는 펠"));
        }

        @Override
        public Inventory getInventory() { return inv; }

        void open() {
            render();
            viewer.openInventory(inv);
        }

        void render() {
            inv.clear();
            OwnedPal op = plugin.palStorage().find(wk.owner(), wk.pal());
            PalType t = plugin.pals().type(wk.type());
            String name = op != null && !op.nick.isEmpty() ? "&f" + op.nick : t == null ? "&f펠" : t.name;
            String owner = Bukkit.getOfflinePlayer(wk.owner()).getName();
            var icon = t != null && t.icon != null ? t.icon.clone() : new org.bukkit.inventory.ItemStack(Material.NAME_TAG);
            var meta = icon.getItemMeta();
            meta.displayName(Text.c(name + (op == null ? "" : " &bLv." + op.level)));
            meta.lore(Text.lines(List.of(
                    "&7주인: &f" + (owner == null ? "?" : owner),
                    "&7배고픔: &f" + (op == null ? "?" : (int) Math.ceil(plugin.stations().hungerOf(op))) + "/100")));
            icon.setItemMeta(meta);
            inv.setItem(11, icon);

            long left = boostLeft(wk.pal());
            long cd = cooldownLeft(wk.pal());
            inv.setItem(15, Text.item(cd > 0 ? Material.GRAY_DYE : Material.PINK_DYE, cd > 0 ? "&7쓰다듬기 &8(" + Text.time(cd) + ")" : "&d♥ 쓰다듬기",
                    List.of("&7잠깐 작업 속도가 &ax" + Text.money(boostRate()) + "&7 이 돼요. &8(" + Text.time(seconds()) + ")",
                            left > 0 ? "&a지금 신나게 일하는 중! &7(" + Text.time(left) + " 남음)" : "",
                            cd > 0 ? "" : "&e클릭: 쓰다듬기")));
        }

        @Override
        public void click(Player p, int slot, ClickType click) {
            if (slot != 15) return;
            if (!mob.isValid()) {
                p.closeInventory();
                return;
            }
            if (pet(p, mob, wk)) p.closeInventory();
            else render();
        }
    }
}
