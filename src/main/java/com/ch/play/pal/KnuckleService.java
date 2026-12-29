package com.ch.play.pal;

import com.ch.play.CHPlay;
import com.ch.play.Text;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;

import java.io.File;
import java.io.IOException;
import java.util.*;

/**
 * 펠 타격 너클 (knuckles.yml): 야생 펠은 이 너클로만 때릴 수 있어요.
 *   grade     등급 1~5 (펠의 필요 스피어 등급보다 낮으면 피해 25%)
 *   damage    한 번 때릴 때 피해
 *   durability 내구도 (한 번 때릴 때 1, 0 이 되면 부서져요)
 *   item      모양 (/펠관리 너클모양 <ID> : 손에 든 아이템)
 * 너클로 체력이 0 이 되면 펠은 쓰러져요 (포획 기회를 놓쳐요).
 */
public final class KnuckleService implements Listener {

    public static final class Knuckle {
        public final String id;
        public String name;
        public int grade;
        public double damage;
        public int durability;
        public ItemStack item;

        Knuckle(String id, String name, int grade, double damage, int durability, ItemStack item) {
            this.id = id;
            this.name = name;
            this.grade = grade;
            this.damage = damage;
            this.durability = durability;
            this.item = item;
        }
    }

    private final CHPlay plugin;
    private final Map<String, Knuckle> knuckles = new LinkedHashMap<>();
    private final NamespacedKey idKey, duraKey;

    public KnuckleService(CHPlay plugin) {
        this.plugin = plugin;
        this.idKey = new NamespacedKey(plugin, "knuckle");
        this.duraKey = new NamespacedKey(plugin, "knuckle_dura");
    }

    public Map<String, Knuckle> all() { return knuckles; }

    // ------------------------------------------------------------------ 아이템

    public ItemStack item(Knuckle k) {
        return item(k, k.durability);
    }

    private ItemStack item(Knuckle k, int dura) {
        ItemStack it = k.item == null ? new ItemStack(Material.FLINT) : k.item.clone();
        it.setAmount(1);
        ItemMeta meta = it.getItemMeta();
        meta.displayName(Text.c(k.name).decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC, false));
        meta.getPersistentDataContainer().set(idKey, PersistentDataType.STRING, k.id);
        meta.getPersistentDataContainer().set(duraKey, PersistentDataType.INTEGER, dura);
        meta.setMaxStackSize(1);
        meta.lore(lore(k, dura));
        meta.addItemFlags(org.bukkit.inventory.ItemFlag.values());
        it.setItemMeta(meta);
        return it;
    }

    private static List<net.kyori.adventure.text.Component> lore(Knuckle k, int dura) {
        List<String> l = List.of(
                "&7펠 타격 너클 &8· &f" + k.grade + "등급",
                "&7피해: &c" + Text.money(k.damage),
                "&7내구도: " + (dura * 4 <= k.durability ? "&c" : "&f") + dura + "&7/" + k.durability,
                "",
                "&8야생 펠은 이 너클로만 때릴 수 있어요.",
                "&8펠 등급이 더 높으면 피해가 1/4 이에요.",
                "&8너무 세게 때리면 쓰러져요. 약해졌을 때 스피어를!");
        List<net.kyori.adventure.text.Component> out = new ArrayList<>();
        for (String s : l) out.add(Text.c(s).decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC, false));
        return out;
    }

    public Knuckle of(ItemStack it) {
        if (it == null || !it.hasItemMeta()) return null;
        String id = it.getItemMeta().getPersistentDataContainer().get(idKey, PersistentDataType.STRING);
        return id == null ? null : knuckles.get(id);
    }

    // ------------------------------------------------------------------ 때리기

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent e) {
        PalType t = e.getEntity() instanceof LivingEntity le ? plugin.capture().wildType(le) : null;
        if (t == null) {
            // 너클은 야생 펠한테만 (몬스터 · 동물 · 플레이어 · 일하는 펠 X)
            if (e.getDamager() instanceof Player hitter && of(hitter.getInventory().getItemInMainHand()) != null) {
                e.setCancelled(true);
                hitter.sendActionBar(Text.c("&7펠 타격 너클은 &f야생 펠&7한테만 쓸 수 있어요."));
            }
            return;
        }
        LivingEntity pal = (LivingEntity) e.getEntity();
        e.setCancelled(true); // 펠은 너클 말고는 안 맞아요 (스킬 · 화살 · 다른 무기)
        Entity d = e.getDamager();
        Player p = d instanceof Player pp ? pp : d instanceof Projectile pr && pr.getShooter() instanceof Player ps ? ps : null;
        if (p == null) return;
        if (d != p) {
            p.sendActionBar(Text.c("&7펠은 &f펠 타격 너클&7로만 때릴 수 있어요."));
            return;
        }
        ItemStack hand = p.getInventory().getItemInMainHand();
        Knuckle k = of(hand);
        if (k == null) {
            p.sendActionBar(Text.c("&7펠은 &f펠 타격 너클&7로만 때릴 수 있어요."));
            return;
        }
        if (p.getAttackCooldown() < 0.9f) return; // 연타 막기
        double hp = pal.getHealth();
        boolean weak = k.grade < t.requiredTier();
        double dmg = k.damage * (weak ? 0.25 : 1.0);
        if (hp - dmg <= 0) {
            pal.setKiller(p);
            pal.setHealth(0); // 너클로 쓰러뜨릴 수도 있어요
            useDurability(p, hand, k);
            return;
        }
        pal.setHealth(hp - dmg);
        pal.playHurtAnimation(p.getLocation().getYaw());
        pal.getWorld().playSound(pal.getLocation(), Sound.ENTITY_PLAYER_ATTACK_STRONG, 0.6f, 1.2f);
        pal.getWorld().spawnParticle(Particle.CRIT, pal.getLocation().add(0, pal.getHeight() * 0.6, 0), 8, 0.3, 0.3, 0.3, 0.1);
        Vector kb = pal.getLocation().toVector().subtract(p.getLocation().toVector()).setY(0);
        if (kb.lengthSquared() > 1e-4) pal.setVelocity(kb.normalize().multiply(0.35).setY(0.2));
        if (weak) p.sendActionBar(Text.c("&c너클 등급이 낮아서 피해가 약해요. &7(펠 " + t.requiredTier() + "등급)"));
        useDurability(p, hand, k);
    }

    private void useDurability(Player p, ItemStack hand, Knuckle k) {
        ItemMeta meta = hand.getItemMeta();
        int dura = meta.getPersistentDataContainer().getOrDefault(duraKey, PersistentDataType.INTEGER, k.durability) - 1;
        if (dura <= 0) {
            p.getInventory().setItemInMainHand(null);
            p.playSound(p.getLocation(), Sound.ENTITY_ITEM_BREAK, 0.8f, 1f);
            p.sendActionBar(Text.c("&c" + Text.plainName(k.name) + " 이(가) 부서졌어요."));
            return;
        }
        meta.getPersistentDataContainer().set(duraKey, PersistentDataType.INTEGER, dura);
        meta.lore(lore(k, dura));
        hand.setItemMeta(meta);
    }

    // ------------------------------------------------------------------ 저장

    public void load() {
        knuckles.clear();
        File f = new File(plugin.getDataFolder(), "knuckles.yml");
        if (!f.exists()) {
            String[][] d = {
                    {"너클1", "&f펠 타격 너클", "1", "2", "150"},
                    {"너클2", "&a단단한 펠 타격 너클", "2", "4", "250"},
                    {"너클3", "&b묵직한 펠 타격 너클", "3", "7", "400"},
                    {"너클4", "&d대담한 펠 타격 너클", "4", "11", "600"},
                    {"너클5", "&6황홀한 펠 타격 너클", "5", "16", "900"}};
            for (String[] r : d) {
                knuckles.put(r[0], new Knuckle(r[0], r[1], Integer.parseInt(r[2]), Double.parseDouble(r[3]), Integer.parseInt(r[4]),
                        new ItemStack(Material.FLINT)));
            }
            save();
            return;
        }
        YamlConfiguration y = YamlConfiguration.loadConfiguration(f);
        for (String id : y.getKeys(false)) {
            ConfigurationSection s = y.getConfigurationSection(id);
            if (s == null) continue;
            ItemStack it = s.getItemStack("item");
            knuckles.put(id, new Knuckle(id, s.getString("name", "&f" + id), Math.max(1, Math.min(5, s.getInt("grade", 1))),
                    s.getDouble("damage", 2), Math.max(1, s.getInt("durability", 100)), it == null ? new ItemStack(Material.FLINT) : it));
        }
    }

    public void save() {
        YamlConfiguration y = new YamlConfiguration();
        for (Knuckle k : knuckles.values()) {
            y.set(k.id + ".name", k.name);
            y.set(k.id + ".grade", k.grade);
            y.set(k.id + ".damage", k.damage);
            y.set(k.id + ".durability", k.durability);
            y.set(k.id + ".item", k.item);
        }
        try {
            plugin.getDataFolder().mkdirs();
            y.save(new File(plugin.getDataFolder(), "knuckles.yml"));
        } catch (IOException ex) {
            plugin.getLogger().warning("knuckles.yml 저장 실패: " + ex.getMessage());
        }
    }

    // ------------------------------------------------------------------ 인챈트 막기

    @org.bukkit.event.EventHandler(ignoreCancelled = true)
    public void onPrepareEnchant(org.bukkit.event.enchantment.PrepareItemEnchantEvent e) {
        if (of(e.getItem()) != null) e.setCancelled(true);
    }

    @org.bukkit.event.EventHandler(ignoreCancelled = true)
    public void onEnchant(org.bukkit.event.enchantment.EnchantItemEvent e) {
        if (of(e.getItem()) != null) e.setCancelled(true);
    }

    @org.bukkit.event.EventHandler
    public void onAnvil(org.bukkit.event.inventory.PrepareAnvilEvent e) {
        var inv = e.getInventory();
        if (of(inv.getItem(0)) != null || of(inv.getItem(1)) != null) e.setResult(null);
    }
}
