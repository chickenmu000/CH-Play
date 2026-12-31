package com.ch.play.mini;

import com.ch.play.CHPlay;
import com.ch.play.Text;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * 낚시 메달: 낚시 대회 1 · 2 · 3등이 받고, /낚시메달 교환소에서 바꿔요.
 * 메달은 아이템이 아니라 기록으로 남아서 잃어버리거나 복사될 일이 없어요.
 */
public final class FishMedals implements TabExecutor, Listener {

    private final CHPlay plugin;
    private final File file;
    private final Map<UUID, Integer> medals = new HashMap<>();

    /** 교환 목록: 칸 · 값 · 보여줄 아이템 · 받는 것 */
    private record Offer(int slot, int cost, String name, Material icon, String desc, Kind kind, long amount, Supplier<ItemStack> item,
                         String titleId, String titleDisp) {}

    private enum Kind { GOLD, ITEM, TITLE }

    private final List<Offer> offers = new ArrayList<>();

    public FishMedals(CHPlay plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "fish_medals.yml");
        offers.add(new Offer(10, 3, "&6골드 2만", Material.GOLD_INGOT, "&7골드 20,000", Kind.GOLD, 20000, null, null, null));
        offers.add(new Offer(11, 4, "&b플라이 이용권 3시간", Material.FEATHER, "&7우클릭하면 플라이 3시간", Kind.ITEM, 0,
                () -> plugin.fly() == null ? null : plugin.fly().coupon(3 * 3600), null, null));
        offers.add(new Offer(12, 5, "&5심연 조각 x5", Material.ECHO_SHARD, "&7강화 · 레이드 재료", Kind.ITEM, 0,
                () -> com.ch.play.station.Materials.abyssShard(5), null, null));
        offers.add(new Offer(13, 12, "&5&l심연 정수 x1", Material.ECHO_SHARD, "&7최상급 재료", Kind.ITEM, 0,
                () -> com.ch.play.station.Materials.abyssEssence(1), null, null));
        offers.add(new Offer(14, 15, "&e치장 선택쿠폰", Material.PAPER, "&7원하는 치장 하나 고르기", Kind.ITEM, 0,
                () -> plugin.cosBox() == null ? null : plugin.cosBox().coupon(1), null, null));
        offers.add(new Offer(15, 10, "&b칭호 [낚시왕]", Material.NAME_TAG, "&7한 번만 바꿀 수 있어요", Kind.TITLE, 0, null,
                "fish_king", "&b[낚시왕]"));
        offers.add(new Offer(16, 40, "&6칭호 [전설의 강태공]", Material.NAME_TAG, "&7한 번만 바꿀 수 있어요", Kind.TITLE, 0, null,
                "fish_legend", "&6[전설의 강태공]"));
    }

    // ------------------------------------------------------------------ 저장

    public void load() {
        medals.clear();
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        for (String k : y.getKeys(false)) {
            try {
                medals.put(UUID.fromString(k), Math.max(0, y.getInt(k)));
            } catch (IllegalArgumentException ignored) {
            }
        }
    }

    private void save() {
        YamlConfiguration y = new YamlConfiguration();
        for (Map.Entry<UUID, Integer> e : medals.entrySet()) if (e.getValue() > 0) y.set(e.getKey().toString(), e.getValue());
        try {
            y.save(file);
        } catch (IOException e) {
            plugin.getLogger().warning("fish_medals.yml 저장 실패: " + e.getMessage());
        }
    }

    public int get(UUID id) {
        return medals.getOrDefault(id, 0);
    }

    public void add(UUID id, int n) {
        if (n == 0) return;
        medals.merge(id, n, Integer::sum);
        if (medals.get(id) <= 0) medals.remove(id);
        save();
    }

    // ------------------------------------------------------------------ 교환소

    private static final class Holder implements InventoryHolder {
        Inventory inv;

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }

    public void open(Player p) {
        Holder h = new Holder();
        Inventory inv = Bukkit.createInventory(h, 27, Text.c("&8낚시 메달 교환소"));
        h.inv = inv;
        ItemStack pane = Text.item(Material.BLACK_STAINED_GLASS_PANE, " ", List.of());
        for (int i = 0; i < 27; i++) inv.setItem(i, pane);
        int have = get(p.getUniqueId());
        for (Offer o : offers) {
            String c = have >= o.cost() ? "&a" : "&c";
            inv.setItem(o.slot(), Text.item(o.icon(), o.name(), List.of(o.desc(), "", c + "메달 " + o.cost() + "개", "&7클릭해서 바꾸기")));
        }
        inv.setItem(22, Text.item(Material.HEART_OF_THE_SEA, "&b내 낚시 메달: &f" + have + "개",
                List.of("&7낚시 대회(매일 " + plugin.getConfig().getString("fish-contest.time", "21:00") + ")",
                        "&71등 " + medalFor(1) + "개 · 2등 " + medalFor(2) + "개 · 3등 " + medalFor(3) + "개")));
        p.openInventory(inv);
    }

    int medalFor(int rank) {
        int[] def = {5, 3, 1};
        return Math.max(0, plugin.getConfig().getInt("fish-contest.medals." + rank, def[rank - 1]));
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getInventory().getHolder() instanceof Holder)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p) || e.getClickedInventory() != e.getInventory()) return;
        Offer o = null;
        for (Offer x : offers) if (x.slot() == e.getRawSlot()) o = x;
        if (o == null) return;
        UUID id = p.getUniqueId();
        if (get(id) < o.cost()) {
            plugin.msg(p, "&b[낚시 메달] &c메달이 부족해요. &7(" + get(id) + " / " + o.cost() + ")");
            p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.2f, 1f);
            return;
        }
        switch (o.kind()) {
            case GOLD -> {
                add(id, -o.cost());
                plugin.economy().deposit(p, o.amount());
            }
            case ITEM -> {
                ItemStack it = o.item().get();
                if (it == null) {
                    plugin.msg(p, "&c지금은 바꿀 수 없는 상품이에요.");
                    return;
                }
                add(id, -o.cost());
                com.ch.play.mail.MailService.give(p, "낚시 메달 교환", it);
            }
            case TITLE -> {
                add(id, -o.cost());
                if (!grant(id, o.titleId(), o.titleDisp())) {
                    add(id, o.cost()); // 이미 가진 칭호면 돌려줘요
                    plugin.msg(p, "&b[낚시 메달] &7이미 가진 칭호예요. 메달은 그대로예요.");
                    return;
                }
            }
        }
        plugin.msg(p, "&b[낚시 메달] &f" + o.name() + " &f(으)로 바꿨어요. &7남은 메달 " + get(id) + "개");
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.2f, 1.4f);
        open(p);
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getInventory().getHolder() instanceof Holder) e.setCancelled(true);
    }

    private boolean grant(UUID id, String tid, String disp) {
        try {
            com.ch.rpgcore.CHRPGCore core = com.ch.rpgcore.CHRPGCore.get();
            return core != null && core.social() != null && core.social().grant(id, tid, disp, "낚시 메달 교환");
        } catch (Throwable t) {
            plugin.getLogger().warning("[낚시 메달] 칭호 지급 실패: " + t);
            return false;
        }
    }

    // ------------------------------------------------------------------ 명령어

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (a.length >= 3 && s.hasPermission("chplay.admin") && (a[0].equals("지급") || a[0].equals("회수"))) {
            OfflinePlayer t = Bukkit.getOfflinePlayer(a[1]);
            int n;
            try {
                n = Math.max(1, Integer.parseInt(a[2]));
            } catch (NumberFormatException ex) {
                plugin.msg(s, "&7/낚시메달 지급|회수 <플레이어> <개수>");
                return true;
            }
            if (a[0].equals("회수")) n = -Math.min(n, get(t.getUniqueId()));
            add(t.getUniqueId(), n);
            plugin.msg(s, "&b[낚시 메달] &f" + a[1] + " 님 메달: " + get(t.getUniqueId()) + "개");
            return true;
        }
        if (s instanceof Player p) open(p);
        else plugin.msg(s, "&7/낚시메달 지급|회수 <플레이어> <개수>");
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        if (!s.hasPermission("chplay.admin")) return List.of();
        if (a.length == 1) return List.of("지급", "회수").stream().filter(x -> x.startsWith(a[0])).toList();
        if (a.length == 2) return Bukkit.getOnlinePlayers().stream().map(Player::getName).filter(x -> x.startsWith(a[1])).toList();
        return List.of();
    }
}
