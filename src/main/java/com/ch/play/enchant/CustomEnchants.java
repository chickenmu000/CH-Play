package com.ch.play.enchant;

import com.ch.play.CHPlay;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.Ageable;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDropItemEvent;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.PlayerItemDamageEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 커스텀 소켓 인챈트 (바닐라 인챈트와 같이 소켓에 붙어요)
 * 소켓 값: "ch:아이디:레벨"
 */
public final class CustomEnchants implements Listener {

    /** 붙는 장비 종류 */
    public enum Slot { SWORD, AXE, PICKAXE, SHOVEL, HOE, BOW, CROSSBOW, TRIDENT, HELMET, CHEST, LEGS, BOOTS }

    /** 희귀도: 이름 · 색 · 뽑힐 가중치 */
    public enum Rarity {
        SIMPLE("일반", "&7", 30), ELITE("고급", "&a", 22), UNIQUE("희귀", "&b", 15),
        ULTIMATE("영웅", "&e", 10), LEGENDARY("전설", "&6", 5), FABLED("신화", "&d", 2);
        public final String name, color;
        public final double weight;
        Rarity(String n, String c, double w) { name = n; color = c; weight = w; }
    }

    public record Def(String id, String name, String desc, Rarity rarity, int max, EnumSet<Slot> slots) {}

    private static final EnumSet<Slot> SWORD = EnumSet.of(Slot.SWORD);
    private static final EnumSet<Slot> MELEE = EnumSet.of(Slot.SWORD, Slot.AXE);
    private static final EnumSet<Slot> WEAPON = EnumSet.of(Slot.SWORD, Slot.AXE, Slot.TRIDENT, Slot.BOW, Slot.CROSSBOW);
    private static final EnumSet<Slot> AXE = EnumSet.of(Slot.AXE);
    private static final EnumSet<Slot> BOWS = EnumSet.of(Slot.BOW, Slot.CROSSBOW);
    private static final EnumSet<Slot> ARMOR = EnumSet.of(Slot.HELMET, Slot.CHEST, Slot.LEGS, Slot.BOOTS);
    private static final EnumSet<Slot> TOOLS = EnumSet.of(Slot.PICKAXE, Slot.SHOVEL, Slot.AXE, Slot.HOE);
    private static final EnumSet<Slot> GEAR = EnumSet.of(Slot.SWORD, Slot.AXE, Slot.TRIDENT, Slot.BOW, Slot.CROSSBOW, Slot.PICKAXE, Slot.SHOVEL, Slot.HOE);

    public static final Map<String, Def> ALL = new LinkedHashMap<>();

    private static void def(String id, String name, String desc, Rarity r, int max, EnumSet<Slot> slots) {
        ALL.put(id, new Def(id, name, desc, r, max, slots));
    }

    static {
        // 근접 무기
        def("lifesteal", "흡혈", "공격 시 확률로 준 피해 일부만큼 회복", Rarity.LEGENDARY, 5, SWORD);
        def("double_strike", "연타", "확률로 한 번 더 때려 피해 2배", Rarity.LEGENDARY, 3, SWORD);
        def("critical", "치명", "치명타(점프 공격) 피해 증가", Rarity.ELITE, 3, SWORD);
        def("beastslayer", "괴수 사냥꾼", "적대 몹에게 피해 증가", Rarity.LEGENDARY, 4, MELEE);
        def("bone_crusher", "뼈 분쇄", "스켈레톤류에게 피해 증가", Rarity.SIMPLE, 3, MELEE);
        def("death_punch", "좀비 사냥", "좀비류에게 피해 증가", Rarity.SIMPLE, 5, MELEE);
        def("immolate", "거미 퇴치", "거미류에게 피해 증가", Rarity.ELITE, 3, MELEE);
        def("night_owl", "올빼미", "밤에 몹에게 피해 +20%", Rarity.ULTIMATE, 1, SWORD);
        def("blind", "실명", "확률로 상대를 실명시켜요", Rarity.ELITE, 3, SWORD);
        def("ice_aspect", "얼음", "확률로 상대를 느리게 해요", Rarity.ULTIMATE, 3, SWORD);
        def("poison", "독", "확률로 상대에게 독", Rarity.ELITE, 3, MELEE);
        def("bleed", "출혈", "확률로 상대가 3초간 피를 흘려요", Rarity.ULTIMATE, 6, AXE);
        def("thunderlord", "천둥 군주", "같은 상대를 3번 연속 때리면 번개", Rarity.LEGENDARY, 3, WEAPON);
        def("ambit", "휩쓸기", "주변 몹에게도 피해 일부", Rarity.ULTIMATE, 7, MELEE);
        def("inquisitive", "탐구", "몹이 경험치를 더 떨어뜨려요", Rarity.LEGENDARY, 4, SWORD);
        def("rebound", "회복", "몹을 잡으면 체력 회복", Rarity.LEGENDARY, 3, WEAPON);
        def("devour", "포식", "몹을 잡으면 확률로 배고픔 회복", Rarity.UNIQUE, 3, WEAPON);
        def("decapitation", "참수", "몹을 잡으면 확률로 머리를 떨어뜨려요", Rarity.SIMPLE, 3, MELEE);
        // 활
        def("archer", "명궁", "활 피해 증가", Rarity.ULTIMATE, 4, EnumSet.of(Slot.BOW));
        def("marksman", "사수", "쇠뇌 피해 증가", Rarity.ELITE, 4, EnumSet.of(Slot.CROSSBOW));
        def("sniper", "저격", "머리를 맞히면 피해 증가", Rarity.ULTIMATE, 5, BOWS);
        def("explosive", "폭발 화살", "확률로 화살이 터져요 (블록은 안 부서져요)", Rarity.UNIQUE, 5, BOWS);
        def("poseidon", "포세이돈", "삼지창 피해 증가", Rarity.ELITE, 4, EnumSet.of(Slot.TRIDENT));
        // 방어구
        def("angelic", "천사", "맞으면 확률로 체력 회복", Rarity.ULTIMATE, 5, ARMOR);
        def("dodge", "회피", "확률로 공격을 피해요 (웅크리면 2배)", Rarity.ULTIMATE, 5, ARMOR);
        def("molten", "용암 갑옷", "확률로 때린 상대에게 불", Rarity.UNIQUE, 4, ARMOR);
        def("frozen", "냉기", "확률로 때린 상대를 느리게", Rarity.ELITE, 3, ARMOR);
        def("poisoned", "독가시", "확률로 때린 상대에게 독", Rarity.ELITE, 4, ARMOR);
        def("safeguard", "수호", "맞으면 확률로 저항", Rarity.ULTIMATE, 2, ARMOR);
        def("obsidianshield", "흑요석 방패", "착용 중 화염 저항", Rarity.ULTIMATE, 1, ARMOR);
        def("immortal", "불멸", "확률로 방어구 내구도가 안 닳아요", Rarity.FABLED, 4, ARMOR);
        def("glowing", "야간 투시", "착용 중 야간 투시", Rarity.SIMPLE, 1, EnumSet.of(Slot.HELMET));
        def("aquatic", "수중 호흡", "착용 중 물속에서 숨쉬기", Rarity.SIMPLE, 1, EnumSet.of(Slot.HELMET));
        def("implants", "영양 공급", "가끔 배고픔이 차요", Rarity.ULTIMATE, 3, EnumSet.of(Slot.HELMET));
        def("phoenix", "불사조", "죽을 때 확률로 부활 (5분에 한 번)", Rarity.FABLED, 3, EnumSet.of(Slot.CHEST));
        def("extinguish", "소화", "불이 붙으면 확률로 꺼져요", Rarity.ELITE, 3, EnumSet.of(Slot.LEGS));
        def("gears", "질주", "착용 중 신속", Rarity.LEGENDARY, 3, EnumSet.of(Slot.BOOTS));
        def("springs", "도약", "착용 중 점프 강화", Rarity.ELITE, 3, EnumSet.of(Slot.BOOTS));
        def("lava_walker", "용암 걷기", "용암 위를 걸을 수 있어요 (잠깐 굳어요)", Rarity.LEGENDARY, 1, EnumSet.of(Slot.BOOTS));
        def("jelly_legs", "젤리 다리", "확률로 낙하 피해를 안 받아요", Rarity.ULTIMATE, 3, EnumSet.of(Slot.BOOTS));
        // 도구
        def("experience", "경험", "광석을 캐면 경험치를 더 줘요", Rarity.SIMPLE, 5, TOOLS);
        def("hasten", "가속", "블록을 캐면 확률로 성급함", Rarity.SIMPLE, 3, TOOLS);
        def("telepathy", "텔레파시", "캔 블록이 바로 인벤토리로", Rarity.UNIQUE, 1, TOOLS);
        def("smelting", "제련", "확률로 광석이 바로 주괴로", Rarity.SIMPLE, 3, EnumSet.of(Slot.PICKAXE));
        def("vein_miner", "광맥 채굴", "붙어 있는 같은 광석을 한 번에", Rarity.ELITE, 3, EnumSet.of(Slot.PICKAXE));
        def("timber", "벌목", "확률로 나무 한 그루를 한 번에", Rarity.ULTIMATE, 3, AXE);
        def("trench", "광역 채굴", "확률로 3x3 으로 캐요", Rarity.ULTIMATE, 3, EnumSet.of(Slot.PICKAXE, Slot.SHOVEL));
        def("replanter", "자동 심기", "다 자란 작물을 캐면 다시 심어요", Rarity.UNIQUE, 1, EnumSet.of(Slot.HOE));
        // 공통
        def("reforged", "단련", "확률로 내구도가 안 닳아요", Rarity.ELITE, 5, GEAR);
        def("soulbound", "영혼 결속", "죽어도 확률로 이 장비를 지켜요", Rarity.FABLED, 3, GEAR);
        def("unbreakable", "파괴 불가", "내구도가 닳지 않아요", Rarity.FABLED, 1, GEAR);
    }

    public static Slot slotOf(Material m) {
        String n = m.name();
        if (n.endsWith("_SWORD")) return Slot.SWORD;
        if (n.endsWith("_PICKAXE")) return Slot.PICKAXE;
        if (n.endsWith("_AXE")) return Slot.AXE;
        if (n.endsWith("_SHOVEL")) return Slot.SHOVEL;
        if (n.endsWith("_HOE")) return Slot.HOE;
        if (n.endsWith("_HELMET") || m == Material.TURTLE_HELMET) return Slot.HELMET;
        if (n.endsWith("_CHESTPLATE")) return Slot.CHEST;
        if (n.endsWith("_LEGGINGS")) return Slot.LEGS;
        if (n.endsWith("_BOOTS")) return Slot.BOOTS;
        return switch (m) {
            case BOW -> Slot.BOW;
            case CROSSBOW -> Slot.CROSSBOW;
            case TRIDENT -> Slot.TRIDENT;
            default -> null;
        };
    }

    // ------------------------------------------------------------------ 읽기

    private final CHPlay plugin;
    private final NamespacedKey slotsKey, arrowKey;

    public CustomEnchants(CHPlay plugin) {
        this.plugin = plugin;
        this.slotsKey = new NamespacedKey(plugin, "socket_enchants");
        this.arrowKey = new NamespacedKey(plugin, "arrow_enchants");
        Bukkit.getScheduler().runTaskTimer(plugin, this::passive, 40, 40);
        Bukkit.getScheduler().runTaskTimer(plugin, this::melt, 10, 10);
    }

    /** 이 아이템의 커스텀 인챈트 (아이디 → 레벨) */
    public Map<String, Integer> of(ItemStack it) {
        if (it == null || !it.hasItemMeta()) return Map.of();
        String s = it.getItemMeta().getPersistentDataContainer().get(slotsKey, PersistentDataType.STRING);
        return parse(s);
    }

    private static Map<String, Integer> parse(String s) {
        if (s == null || s.isEmpty() || !s.contains("ch:")) return Map.of();
        Map<String, Integer> out = new HashMap<>();
        for (String part : s.split(",")) {
            if (!part.startsWith("ch:")) continue;
            String[] a = part.split(":");
            if (a.length < 3) continue;
            try {
                out.merge(a[1], Integer.parseInt(a[2]), Math::max);
            } catch (NumberFormatException ignored) {
            }
        }
        return out;
    }

    /** 입은 방어구 전부 합친 레벨 */
    private Map<String, Integer> armor(LivingEntity p) {
        if (p.getEquipment() == null) return Map.of();
        Map<String, Integer> out = new HashMap<>();
        for (ItemStack it : p.getEquipment().getArmorContents())
            for (Map.Entry<String, Integer> e : of(it).entrySet()) out.merge(e.getKey(), e.getValue(), Integer::sum);
        return out;
    }

    private boolean disabled(String id) {
        return plugin.getConfig().getStringList("enchant.custom-disabled").contains(id);
    }

    private int lv(Map<String, Integer> m, String id) {
        if (disabled(id)) return 0;
        return m.getOrDefault(id, 0);
    }

    private static boolean chance(double percent) {
        return ThreadLocalRandom.current().nextDouble() * 100 < percent;
    }

    private static boolean night(World w) {
        long t = w.getTime();
        return t >= 13000 && t <= 23000;
    }

    // ------------------------------------------------------------------ 공격 · 방어

    private final Map<UUID, UUID> lastTarget = new HashMap<>();
    private final Map<UUID, Integer> streak = new HashMap<>();
    private final Set<UUID> splashing = new HashSet<>();
    private final Map<UUID, Long> phoenixAt = new HashMap<>();

    @EventHandler
    public void onShoot(EntityShootBowEvent e) {
        if (!(e.getEntity() instanceof Player) || e.getBow() == null) return;
        String s = e.getBow().hasItemMeta() ? e.getBow().getItemMeta().getPersistentDataContainer().get(slotsKey, PersistentDataType.STRING) : null;
        if (s != null && s.contains("ch:")) e.getProjectile().getPersistentDataContainer().set(arrowKey, PersistentDataType.STRING, s);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent e) {
        if (!(e.getEntity() instanceof LivingEntity target)) return;
        Player p = null;
        Map<String, Integer> en = Map.of();
        boolean ranged = false;
        if (e.getDamager() instanceof Player pl) {
            if (splashing.contains(pl.getUniqueId())) return;
            p = pl;
            en = of(pl.getInventory().getItemInMainHand());
        } else if (e.getDamager() instanceof Projectile pr && pr.getShooter() instanceof Player pl) {
            p = pl;
            ranged = true;
            en = parse(pr.getPersistentDataContainer().get(arrowKey, PersistentDataType.STRING));
            if (pr instanceof Trident) en = of(pl.getInventory().getItemInMainHand());
        }
        if (p != null && !en.isEmpty() && target != p) attack(e, p, target, en, ranged);
        if (target instanceof Player def) defend(e, def);
    }

    private void attack(EntityDamageByEntityEvent e, Player p, LivingEntity target, Map<String, Integer> en, boolean ranged) {
        double mul = 1;
        boolean mob = target instanceof Monster;
        int l;
        if ((l = lv(en, "beastslayer")) > 0 && mob) mul += 0.05 * l;
        if ((l = lv(en, "bone_crusher")) > 0 && target instanceof AbstractSkeleton) mul += 0.10 * l;
        if ((l = lv(en, "death_punch")) > 0 && target instanceof Zombie) mul += 0.08 * l;
        if ((l = lv(en, "immolate")) > 0 && target instanceof Spider) mul += 0.10 * l;
        if (lv(en, "night_owl") > 0 && !(target instanceof Player) && night(target.getWorld())) mul += 0.20;
        if ((l = lv(en, "critical")) > 0 && !ranged && p.getFallDistance() > 0 && !p.isOnGround()) mul += 0.10 * l;
        if (ranged) {
            if ((l = lv(en, "archer")) > 0) mul += 0.07 * l;
            if ((l = lv(en, "marksman")) > 0) mul += 0.07 * l;
            if ((l = lv(en, "poseidon")) > 0) mul += 0.07 * l;
            if ((l = lv(en, "sniper")) > 0 && e.getDamager().getLocation().getY() >= target.getEyeLocation().getY() - 0.35) {
                mul += 0.20 * l;
                p.playSound(p.getLocation(), Sound.ENTITY_ARROW_HIT_PLAYER, 0.2f, 1.6f);
            }
            if ((l = lv(en, "explosive")) > 0 && chance(4 * l))
                target.getWorld().createExplosion(target.getLocation(), 1.5f, false, false, p);
        } else if ((l = lv(en, "poseidon")) > 0) mul += 0.07 * l;
        if ((l = lv(en, "double_strike")) > 0 && !ranged && chance(3 * l)) {
            mul *= 2;
            target.getWorld().playSound(target.getLocation(), Sound.ENTITY_PLAYER_ATTACK_SWEEP, 0.2f, 1.4f);
        }
        e.setDamage(e.getDamage() * mul);
        double dmg = e.getDamage();

        if ((l = lv(en, "lifesteal")) > 0 && chance(4 * l)) heal(p, Math.max(1, dmg * 0.25));
        if ((l = lv(en, "blind")) > 0 && chance(5 * l)) target.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, 40, 0));
        if ((l = lv(en, "ice_aspect")) > 0 && chance(6 * l)) target.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 40, 1));
        if ((l = lv(en, "poison")) > 0 && chance(6 * l)) target.addPotionEffect(new PotionEffect(PotionEffectType.POISON, 60, 0));
        if ((l = lv(en, "bleed")) > 0 && chance(4 * l)) bleed(target, p);
        if ((l = lv(en, "thunderlord")) > 0) {
            UUID id = p.getUniqueId();
            int n = target.getUniqueId().equals(lastTarget.get(id)) ? streak.getOrDefault(id, 0) + 1 : 1;
            lastTarget.put(id, target.getUniqueId());
            if (n >= 3) {
                n = 0;
                target.getWorld().strikeLightningEffect(target.getLocation());
                e.setDamage(e.getDamage() + 2.0 * l);
            }
            streak.put(id, n);
        }
        if ((l = lv(en, "ambit")) > 0 && !ranged) {
            double r = 1 + 0.4 * l;
            double splash = dmg * 0.2;
            splashing.add(p.getUniqueId());
            try {
                for (Entity near : target.getNearbyEntities(r, 1.5, r)) {
                    if (near instanceof Monster m && near != target) m.damage(splash, p);
                }
            } finally {
                splashing.remove(p.getUniqueId());
            }
        }
    }

    private void bleed(LivingEntity target, Player by) {
        for (int i = 1; i <= 3; i++) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (!target.isValid() || target.isDead()) return;
                target.damage(1.0);
                target.getWorld().spawnParticle(Particle.BLOCK, target.getLocation().add(0, 1, 0), 8, 0.2, 0.3, 0.2, 0, Material.REDSTONE_BLOCK.createBlockData());
            }, i * 20L);
        }
    }

    private static void heal(Player p, double amount) {
        var a = p.getAttribute(Attribute.MAX_HEALTH);
        double max = a == null ? 20 : a.getValue();
        p.setHealth(Math.min(max, p.getHealth() + amount));
    }

    private void defend(EntityDamageByEntityEvent e, Player p) {
        Map<String, Integer> en = armor(p);
        if (en.isEmpty()) return;
        Entity src = e.getDamager() instanceof Projectile pr && pr.getShooter() instanceof Entity sh ? sh : e.getDamager();
        int l;
        if ((l = lv(en, "molten")) > 0 && chance(5 * l)) src.setFireTicks(60);
        if (src instanceof LivingEntity att) {
            if ((l = lv(en, "frozen")) > 0 && chance(5 * l)) att.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 40, 1));
            if ((l = lv(en, "poisoned")) > 0 && chance(5 * l)) att.addPotionEffect(new PotionEffect(PotionEffectType.POISON, 60, 0));
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamaged(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p)) return;
        Map<String, Integer> en = armor(p);
        if (en.isEmpty()) return;
        int l;
        if (e.getCause() == EntityDamageEvent.DamageCause.FALL && (l = lv(en, "jelly_legs")) > 0 && chance(25 * l)) {
            e.setCancelled(true);
            p.getWorld().spawnParticle(Particle.ITEM_SLIME, p.getLocation(), 8, 0.3, 0.1, 0.3, 0);
            return;
        }
        if ((e.getCause() == EntityDamageEvent.DamageCause.FIRE_TICK || e.getCause() == EntityDamageEvent.DamageCause.FIRE)
                && (l = lv(en, "extinguish")) > 0 && chance(20 * l)) {
            p.setFireTicks(0);
        }
        if (e instanceof EntityDamageByEntityEvent && (l = lv(en, "dodge")) > 0 && chance(1.5 * l * (p.isSneaking() ? 2 : 1))) {
            e.setCancelled(true);
            p.getWorld().playSound(p.getLocation(), Sound.ENTITY_BREEZE_JUMP, 0.2f, 1.6f);
            p.sendActionBar(com.ch.play.Text.c("&b회피!"));
            return;
        }
        if ((l = lv(en, "angelic")) > 0 && chance(5 * l)) heal(p, 1 + 0.5 * l);
        if ((l = lv(en, "safeguard")) > 0 && chance(5 * l)) p.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, 60, 0));
        // 불사조: 죽을 피해면 확률로 버텨요
        if ((l = lv(en, "phoenix")) > 0 && e.getFinalDamage() >= p.getHealth()) {
            long now = System.currentTimeMillis();
            Long at = phoenixAt.get(p.getUniqueId());
            if ((at == null || now - at > 5 * 60_000L) && chance(10 * l)) {
                phoenixAt.put(p.getUniqueId(), now);
                e.setCancelled(true);
                p.setHealth(Math.min(8, p.getHealth() + 8));
                p.setFireTicks(0);
                p.getWorld().spawnParticle(Particle.FLAME, p.getLocation().add(0, 1, 0), 60, 0.4, 0.8, 0.4, 0.1);
                p.getWorld().playSound(p.getLocation(), Sound.ITEM_TOTEM_USE, 0.2f, 1.2f);
                p.sendActionBar(com.ch.play.Text.c("&6불사조의 힘으로 다시 일어났어요!"));
            }
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onKill(EntityDeathEvent e) {
        Player p = e.getEntity().getKiller();
        if (p == null || e.getEntity() instanceof Player) return;
        Map<String, Integer> en = of(p.getInventory().getItemInMainHand());
        if (en.isEmpty()) return;
        int l;
        if ((l = lv(en, "inquisitive")) > 0) e.setDroppedExp((int) Math.round(e.getDroppedExp() * (1 + 0.25 * l)));
        if ((l = lv(en, "rebound")) > 0) heal(p, l);
        if ((l = lv(en, "devour")) > 0 && chance(10 * l)) p.setFoodLevel(Math.min(20, p.getFoodLevel() + 2));
        if ((l = lv(en, "decapitation")) > 0 && chance(5 * l)) {
            Material head = switch (e.getEntityType()) {
                case ZOMBIE -> Material.ZOMBIE_HEAD;
                case SKELETON -> Material.SKELETON_SKULL;
                case WITHER_SKELETON -> Material.WITHER_SKELETON_SKULL;
                case CREEPER -> Material.CREEPER_HEAD;
                case PIGLIN -> Material.PIGLIN_HEAD;
                default -> null;
            };
            if (head != null) e.getDrops().add(new ItemStack(head));
        }
    }

    // ------------------------------------------------------------------ 착용 효과 (2초마다)

    private int passiveTick;

    private void passive() {
        passiveTick++;
        for (Player p : Bukkit.getOnlinePlayers()) {
            Map<String, Integer> en = armor(p);
            if (en.isEmpty()) continue;
            int l;
            if (lv(en, "glowing") > 0) give(p, PotionEffectType.NIGHT_VISION, 0, 300);
            if (lv(en, "aquatic") > 0) give(p, PotionEffectType.WATER_BREATHING, 0, 100);
            if (lv(en, "obsidianshield") > 0) give(p, PotionEffectType.FIRE_RESISTANCE, 0, 100);
            if ((l = lv(en, "gears")) > 0) give(p, PotionEffectType.SPEED, Math.min(2, l - 1), 100);
            if ((l = lv(en, "springs")) > 0) give(p, PotionEffectType.JUMP_BOOST, Math.min(2, l - 1), 100);
            if ((l = lv(en, "implants")) > 0 && passiveTick % 5 == 0 && chance(20 * l) && p.getFoodLevel() < 20)
                p.setFoodLevel(Math.min(20, p.getFoodLevel() + 1));
        }
    }

    private static void give(Player p, PotionEffectType t, int amp, int ticks) {
        PotionEffect now = p.getPotionEffect(t);
        if (now != null && (now.getAmplifier() > amp || (now.getAmplifier() == amp && now.getDuration() > ticks - 50))) return;
        p.addPotionEffect(new PotionEffect(t, ticks, amp, true, false, true));
    }

    // ------------------------------------------------------------------ 용암 걷기

    /** 잠깐 굳힌 용암 (블록 → 다시 녹을 시각) */
    private final Map<Block, Long> hardened = new HashMap<>();

    @EventHandler(ignoreCancelled = true)
    public void onMove(org.bukkit.event.player.PlayerMoveEvent e) {
        if (e.getTo() == null || e.getFrom().getBlockX() == e.getTo().getBlockX()
                && e.getFrom().getBlockY() == e.getTo().getBlockY() && e.getFrom().getBlockZ() == e.getTo().getBlockZ()) return;
        Player p = e.getPlayer();
        if (p.isFlying() || p.isInsideVehicle()) return;
        ItemStack boots = p.getInventory().getBoots();
        if (lv(of(boots), "lava_walker") <= 0) return;
        Block under = e.getTo().getBlock().getRelative(BlockFace.DOWN);
        long until = System.currentTimeMillis() + 3000;
        for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) {
            if (dx * dx + dz * dz > 5) continue;
            Block b = under.getRelative(dx, 0, dz);
            if (hardened.containsKey(b)) {
                hardened.put(b, until);
                continue;
            }
            if (b.getType() != Material.LAVA) continue;
            if (!(b.getBlockData() instanceof org.bukkit.block.data.Levelled lvl) || lvl.getLevel() != 0) continue;
            if (!b.getRelative(BlockFace.UP).getType().isAir()) continue;
            b.setType(Material.MAGMA_BLOCK, false);
            hardened.put(b, until);
        }
    }

    private void melt() {
        if (hardened.isEmpty()) return;
        long now = System.currentTimeMillis();
        hardened.entrySet().removeIf(en -> {
            if (en.getValue() > now) return false;
            Block b = en.getKey();
            // 위에 사람이 서 있으면 조금 더 버텨요
            for (Entity near : b.getWorld().getNearbyEntities(b.getLocation().add(0.5, 1, 0.5), 0.8, 0.6, 0.8)) {
                if (near instanceof Player) {
                    en.setValue(now + 1000);
                    return false;
                }
            }
            if (b.getType() == Material.MAGMA_BLOCK) b.setType(Material.LAVA, false);
            return true;
        });
    }

    /** 플러그인 끌 때: 굳힌 용암 되돌리기 */
    public void restoreLava() {
        for (Block b : hardened.keySet()) if (b.getType() == Material.MAGMA_BLOCK) b.setType(Material.LAVA, false);
        hardened.clear();
    }

    @EventHandler(ignoreCancelled = true)
    public void onBreakHardened(BlockBreakEvent e) {
        if (hardened.containsKey(e.getBlock())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onMagma(EntityDamageEvent e) {
        if (e.getCause() != EntityDamageEvent.DamageCause.HOT_FLOOR || !(e.getEntity() instanceof Player p)) return;
        if (lv(of(p.getInventory().getBoots()), "lava_walker") > 0) e.setCancelled(true);
    }

    // ------------------------------------------------------------------ 내구도 · 죽음

    @EventHandler(ignoreCancelled = true)
    public void onItemDamage(PlayerItemDamageEvent e) {
        Map<String, Integer> en = of(e.getItem());
        if (en.isEmpty()) return;
        int l;
        if ((l = lv(en, "reforged")) > 0 && chance(10 * l)) e.setCancelled(true);
        else if ((l = lv(en, "immortal")) > 0 && chance(12 * l)) e.setCancelled(true);
    }

    private final Map<UUID, List<ItemStack>> kept = new HashMap<>();

    @EventHandler(priority = EventPriority.HIGH)
    public void onDeath(PlayerDeathEvent e) {
        if (e.getKeepInventory()) return;
        List<ItemStack> keep = new ArrayList<>();
        Iterator<ItemStack> it = e.getDrops().iterator();
        while (it.hasNext()) {
            ItemStack d = it.next();
            int l = lv(of(d), "soulbound");
            if (l > 0 && chance(25 * l)) {
                keep.add(d);
                it.remove();
            }
        }
        if (!keep.isEmpty()) kept.computeIfAbsent(e.getEntity().getUniqueId(), k -> new ArrayList<>()).addAll(keep);
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        List<ItemStack> keep = kept.remove(e.getPlayer().getUniqueId());
        if (keep == null) return;
        Bukkit.getScheduler().runTask(plugin, () -> {
            for (ItemStack i : keep) for (ItemStack left : e.getPlayer().getInventory().addItem(i).values())
                e.getPlayer().getWorld().dropItemNaturally(e.getPlayer().getLocation(), left);
            plugin.msg(e.getPlayer(), "&d영혼 결속으로 장비 " + keep.size() + "개를 지켰어요.");
        });
    }

    // ------------------------------------------------------------------ 채굴

    private final Set<UUID> mining = new HashSet<>();

    private static boolean ore(Material m) {
        String n = m.name();
        return n.endsWith("_ORE") || m == Material.ANCIENT_DEBRIS;
    }

    private static boolean log(Material m) {
        String n = m.name();
        return n.endsWith("_LOG") || n.endsWith("_STEM");
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Player p = e.getPlayer();
        if (mining.contains(p.getUniqueId())) return;
        Map<String, Integer> en = of(p.getInventory().getItemInMainHand());
        if (en.isEmpty()) return;
        Block b = e.getBlock();
        int l;
        if ((l = lv(en, "experience")) > 0 && e.getExpToDrop() > 0 && chance(10 * l)) e.setExpToDrop(e.getExpToDrop() + 2 * l);
        if ((l = lv(en, "hasten")) > 0 && chance(5 * l)) give(p, PotionEffectType.HASTE, 1, 100);
        List<Block> more = new ArrayList<>();
        if ((l = lv(en, "vein_miner")) > 0 && ore(b.getType())) connected(b, b.getType(), 4 + 4 * l, more, false);
        else if ((l = lv(en, "timber")) > 0 && log(b.getType()) && chance(30 * l)) connected(b, null, 64, more, true);
        else if ((l = lv(en, "trench")) > 0 && chance(33 * l) && !b.getType().isAir()) square(p, b, more);
        if (more.isEmpty()) return;
        Bukkit.getScheduler().runTask(plugin, () -> {
            mining.add(p.getUniqueId());
            try {
                for (Block x : more) {
                    if (!p.isOnline() || p.getInventory().getItemInMainHand().getType().isAir()) break;
                    if (x.getType().isAir() || x.getType().getHardness() < 0) continue;
                    p.breakBlock(x); // 보호 구역 · 내구도 다 적용돼요
                }
            } finally {
                mining.remove(p.getUniqueId());
            }
        });
    }

    private static final BlockFace[] SIX = {BlockFace.UP, BlockFace.DOWN, BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST};

    private static void connected(Block start, Material type, int limit, List<Block> out, boolean logs) {
        Deque<Block> q = new ArrayDeque<>();
        Set<Block> seen = new HashSet<>();
        q.add(start);
        seen.add(start);
        while (!q.isEmpty() && out.size() < limit) {
            Block c = q.poll();
            for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dy == 0 && dz == 0) continue;
                if (!logs && Math.abs(dx) + Math.abs(dy) + Math.abs(dz) != 1) continue;
                Block n = c.getRelative(dx, dy, dz);
                if (seen.contains(n)) continue;
                boolean ok = logs ? log(n.getType()) : n.getType() == type;
                if (!ok) continue;
                seen.add(n);
                out.add(n);
                q.add(n);
                if (out.size() >= limit) break;
            }
        }
    }

    private static void square(Player p, Block b, List<Block> out) {
        float pitch = p.getLocation().getPitch();
        boolean vertical = Math.abs(pitch) > 50;
        BlockFace facing = p.getFacing();
        for (int a = -1; a <= 1; a++) for (int c = -1; c <= 1; c++) {
            if (a == 0 && c == 0) continue;
            Block n;
            if (vertical) n = b.getRelative(a, 0, c);
            else if (facing == BlockFace.NORTH || facing == BlockFace.SOUTH) n = b.getRelative(a, c, 0);
            else n = b.getRelative(0, c, a);
            if (!n.getType().isAir() && n.getType().getHardness() >= 0 && n.getType().getHardness() <= 50) out.add(n);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onDrops(BlockDropItemEvent e) {
        Player p = e.getPlayer();
        Map<String, Integer> en = of(p.getInventory().getItemInMainHand());
        if (en.isEmpty()) return;
        int l;
        if ((l = lv(en, "smelting")) > 0 && chance(33 * l)) {
            for (Item it : e.getItems()) {
                ItemStack s = it.getItemStack();
                Material to = switch (s.getType()) {
                    case RAW_IRON -> Material.IRON_INGOT;
                    case RAW_GOLD -> Material.GOLD_INGOT;
                    case RAW_COPPER -> Material.COPPER_INGOT;
                    case ANCIENT_DEBRIS -> Material.NETHERITE_SCRAP;
                    default -> null;
                };
                if (to != null) {
                    s.setType(to);
                    it.setItemStack(s);
                    p.getWorld().spawnParticle(Particle.FLAME, it.getLocation(), 4, 0.1, 0.1, 0.1, 0.01);
                }
            }
        }
        BlockState st = e.getBlockState();
        if (lv(en, "replanter") > 0 && st.getBlockData() instanceof Ageable age && age.getAge() >= age.getMaximumAge()) {
            Material seed = switch (st.getType()) {
                case WHEAT -> Material.WHEAT_SEEDS;
                case CARROTS -> Material.CARROT;
                case POTATOES -> Material.POTATO;
                case BEETROOTS -> Material.BEETROOT_SEEDS;
                case NETHER_WART -> Material.NETHER_WART;
                default -> null;
            };
            if (seed != null) {
                for (Iterator<Item> iter = e.getItems().iterator(); iter.hasNext(); ) {
                    Item it = iter.next();
                    ItemStack s = it.getItemStack();
                    if (s.getType() != seed) continue;
                    if (s.getAmount() <= 1) iter.remove();
                    else {
                        s.setAmount(s.getAmount() - 1);
                        it.setItemStack(s);
                    }
                    Material crop = st.getType();
                    Block b = e.getBlock();
                    Bukkit.getScheduler().runTask(plugin, () -> {
                        if (b.getType().isAir()) b.setType(crop);
                    });
                    break;
                }
            }
        }
        if (lv(en, "telepathy") > 0) {
            Iterator<Item> it = e.getItems().iterator();
            while (it.hasNext()) {
                Item item = it.next();
                Map<Integer, ItemStack> left = p.getInventory().addItem(item.getItemStack());
                if (left.isEmpty()) it.remove();
                else item.setItemStack(left.values().iterator().next());
            }
        }
    }
}
