package com.ch.play.life;

import com.ch.play.CHPlay;
import com.ch.play.Text;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.block.data.Ageable;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.util.*;

/**
 * 픽셀아트 칭호 50개
 *  - CH-RPGcore 칭호 목록에 자동으로 넣어요 (그림 = ItemsAdder ch_titles 글리프)
 *  - 업적 칭호 33개 · 쿠폰 칭호 17개 (상점 · 랜덤박스에 쿠폰을 넣어 주세요)
 *  - 업적 기록: mine 광석 · harvest 작물 수확 (+ enchant · trade 는 각 기능에서)
 *  /칭호쿠폰 <칭호ID|전체> [개수] [플레이어]
 */
public final class TitlePack implements Listener, TabExecutor {

    private final CHPlay plugin;
    private final NamespacedKey key;

    public TitlePack(CHPlay plugin) {
        this.plugin = plugin;
        this.key = new NamespacedKey(plugin, "title_coupon");
        Bukkit.getScheduler().runTaskLater(plugin, this::register, 100L);
    }

    static TitleData.T get(String id) {
        for (TitleData.T t : TitleData.ALL) if (t.id().equals(id)) return t;
        return null;
    }

    /** 쿠폰(상점·랜덤박스) 칭호 아이디 목록 */
    public static List<String> couponIds() {
        List<String> r = new ArrayList<>();
        for (TitleData.T t : TitleData.ALL) if (t.coupon()) r.add(t.id());
        return r;
    }

    /** 칭호 이름 */
    public static String titleName(String id) {
        TitleData.T t = get(id);
        return t == null ? id : t.name();
    }

    /** 칭호 바로 주기 (이미 있으면 false) */
    public boolean give(Player p, String id) {
        TitleData.T t = get(id);
        return t != null && grant(p, t);
    }

    /** 이미 가진 칭호인지 */
    public boolean has(Player p, String id) {
        Object s = social();
        if (s == null) return false;
        try {
            Object d = s.getClass().getMethod("data", UUID.class).invoke(s, p.getUniqueId());
            Object owned = d.getClass().getField("owned").get(d);
            return owned instanceof Set<?> set && set.contains(id);
        } catch (Throwable e) {
            return false;
        }
    }

    /** 칭호 그림 글자 (업적 등에서 써요) */
    public static String glyph(String id) {
        TitleData.T t = get(id);
        return t == null ? null : String.valueOf(t.glyph());
    }

    // ------------------------------------------------------------------ CH-RPGcore 칭호 등록

    private Object social() {
        Plugin rpg = Bukkit.getPluginManager().getPlugin("CH-RPGcore");
        if (rpg == null || !rpg.isEnabled()) return null;
        try {
            return rpg.getClass().getMethod("social").invoke(rpg);
        } catch (Throwable t) {
            return null;
        }
    }

    @SuppressWarnings("unchecked")
    private void register() {
        Object s = social();
        if (s == null) {
            plugin.getLogger().warning("[칭호] CH-RPGcore 가 없어서 칭호를 못 넣었어요.");
            return;
        }
        try {
            Map<String, Object> titles = (Map<String, Object>) s.getClass().getMethod("titles").invoke(s);
            Class<?> tc = Class.forName("com.ch.rpgcore.social.SocialService$Title", true, s.getClass().getClassLoader());
            var ctor = tc.getDeclaredConstructor(String.class, String.class);
            ctor.setAccessible(true);
            int changed = 0;
            for (TitleData.T t : TitleData.ALL) {
                String disp = String.valueOf(t.glyph());
                Object title = titles.get(t.id());
                if (title == null) {
                    title = ctor.newInstance(t.id(), disp);
                    titles.put(t.id(), title);
                    changed++;
                }
                if (!disp.equals(tc.getField("display").get(title))) {
                    tc.getField("display").set(title, disp);
                    changed++;
                }
                String desc = t.name() + " · " + t.how();
                if (!desc.equals(tc.getField("desc").get(title))) {
                    tc.getField("desc").set(title, desc);
                    changed++;
                }
            }
            if (changed > 0) {
                s.getClass().getMethod("saveTitles").invoke(s);
                plugin.getLogger().info("[칭호] 픽셀아트 칭호 " + TitleData.ALL.length + "개를 맞췄어요.");
            }
        } catch (Throwable e) {
            plugin.getLogger().warning("[칭호] 칭호 등록 실패: " + e);
        }
    }

    private boolean grant(Player p, TitleData.T t) {
        Object s = social();
        if (s == null) return false;
        try {
            Object r = s.getClass().getMethod("grant", UUID.class, String.class, String.class, String.class)
                    .invoke(s, p.getUniqueId(), t.id(), String.valueOf(t.glyph()), t.name() + " · " + t.how());
            return Boolean.TRUE.equals(r);
        } catch (Throwable e) {
            return false;
        }
    }

    // ------------------------------------------------------------------ 업적 기록

    private static final Set<Material> CROPS = EnumSet.of(Material.WHEAT, Material.CARROTS, Material.POTATOES,
            Material.BEETROOTS, Material.NETHER_WART, Material.COCOA, Material.TORCHFLOWER_CROP, Material.PITCHER_CROP);

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        if (plugin.achievements() == null || e.getPlayer().getGameMode() == org.bukkit.GameMode.CREATIVE) return;
        Material m = e.getBlock().getType();
        if (m.name().endsWith("_ORE") || m == Material.ANCIENT_DEBRIS) plugin.achievements().add(e.getPlayer(), "mine", 1);
        else if (CROPS.contains(m) && e.getBlock().getBlockData() instanceof Ageable a && a.getAge() >= a.getMaximumAge())
            plugin.achievements().add(e.getPlayer(), "harvest", 1);
    }

    // ------------------------------------------------------------------ 쿠폰

    public ItemStack coupon(TitleData.T t, int n) {
        ItemStack it = Text.item(Material.NAME_TAG, "&d칭호 쿠폰 &f" + t.glyph(), List.of(
                "&7우클릭하면 칭호를 얻어요",
                "&f" + t.glyph() + " &7" + t.name(),
                "",
                "&8/칭호 에서 달 수 있어요"));
        ItemMeta m = it.getItemMeta();
        m.getPersistentDataContainer().set(key, PersistentDataType.STRING, t.id());
        m.setEnchantmentGlintOverride(true);
        it.setItemMeta(m);
        it.setAmount(Math.max(1, Math.min(64, n)));
        return it;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onUse(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        if (e.getHand() != EquipmentSlot.HAND) return;
        ItemStack it = e.getItem();
        if (it == null || !it.hasItemMeta()) return;
        String id = it.getItemMeta().getPersistentDataContainer().get(key, PersistentDataType.STRING);
        if (id == null) return;
        e.setCancelled(true);
        Player p = e.getPlayer();
        TitleData.T t = get(id);
        if (t == null) {
            plugin.msg(p, "&c없어진 칭호예요.");
            return;
        }
        if (!grant(p, t)) {
            plugin.msg(p, "&7이미 가진 칭호예요: &f" + t.glyph());
            return;
        }
        it.setAmount(it.getAmount() - 1);
        p.getInventory().setItemInMainHand(it.getAmount() <= 0 ? null : it);
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.2f, 1.6f);
        p.getWorld().spawnParticle(org.bukkit.Particle.HEART, p.getLocation().add(0, 2.1, 0), 6, 0.4, 0.2, 0.4, 0);
    }

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (!s.hasPermission("chplay.admin")) {
            plugin.msg(s, "&c권한이 없어요.");
            return true;
        }
        if (a.length < 1) {
            plugin.msg(s, "&7/칭호쿠폰 <칭호ID|전체> [개수] [플레이어]");
            StringJoiner j = new StringJoiner("&7, &f");
            for (TitleData.T t : TitleData.ALL) if (t.coupon()) j.add(t.id());
            plugin.msg(s, "&7쿠폰 칭호: &f" + j);
            return true;
        }
        int n = 1;
        if (a.length >= 2) try { n = Integer.parseInt(a[1]); } catch (NumberFormatException ignored) {}
        Player to = a.length >= 3 ? Bukkit.getPlayer(a[2]) : s instanceof Player p ? p : null;
        if (to == null) {
            plugin.msg(s, "&c받을 플레이어가 없어요.");
            return true;
        }
        List<TitleData.T> list = new ArrayList<>();
        if (a[0].equals("전체")) {
            for (TitleData.T t : TitleData.ALL) if (t.coupon()) list.add(t);
        } else {
            TitleData.T t = get(a[0]);
            if (t == null) {
                plugin.msg(s, "&c그런 칭호가 없어요: " + a[0]);
                return true;
            }
            list.add(t);
        }
        for (TitleData.T t : list)
            for (ItemStack left : to.getInventory().addItem(coupon(t, n)).values()) to.getWorld().dropItemNaturally(to.getLocation(), left);
        plugin.msg(s, "&a칭호 쿠폰 " + list.size() + "종을 " + to.getName() + "에게 줬어요.");
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        List<String> out = new ArrayList<>();
        if (a.length == 1) {
            out.add("전체");
            for (TitleData.T t : TitleData.ALL) if (t.id().startsWith(a[0])) out.add(t.id());
        } else if (a.length == 3) Bukkit.getOnlinePlayers().forEach(p -> out.add(p.getName()));
        return out;
    }
}
