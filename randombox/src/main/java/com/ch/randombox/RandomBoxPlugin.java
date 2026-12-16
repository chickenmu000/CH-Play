package com.ch.randombox;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.*;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Firework;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;

import java.io.File;
import java.io.FileWriter;
import java.io.PrintWriter;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

public final class RandomBoxPlugin extends JavaPlugin implements Listener {

    static final List<String> ANIMS = List.of("승천", "룰렛", "슬롯", "소용돌이", "즉시");
    private static final String STAND_TAG = "rbstand";
    private static final LegacyComponentSerializer AMP = LegacyComponentSerializer.legacyAmpersand();
    private static final PlainTextComponentSerializer PLAIN = PlainTextComponentSerializer.plainText();

    private final Map<String, Box> boxes = new LinkedHashMap<>();
    private final Map<UUID, Long> cooldown = new HashMap<>();
    private final HttpClient http = HttpClient.newHttpClient();
    private NamespacedKey boxKey;

    private File boxFile, drawFile, pendingFile;
    private YamlConfiguration draws, pending;

    // ======================================================================
    // lifecycle / data
    // ======================================================================

    @Override
    public void onEnable() {
        saveDefaultConfig();
        boxKey = new NamespacedKey(this, "box");
        boxFile = new File(getDataFolder(), "boxes.yml");
        drawFile = new File(getDataFolder(), "draws.yml");
        pendingFile = new File(getDataFolder(), "pending.yml");
        loadBoxes();
        draws = YamlConfiguration.loadConfiguration(drawFile);
        pending = YamlConfiguration.loadConfiguration(pendingFile);
        getServer().getPluginManager().registerEvents(this, this);

        Bukkit.getScheduler().runTaskLater(this, () -> {
            int n = clean();
            if (n > 0) fileLog("남아있던 아머스탠드 " + n + "개 제거");
        }, 100L);

        // 처음 켤 때 Skript 랜덤박스 데이터 자동 가져오기
        if (boxes.isEmpty() && !getConfig().getBoolean("_imported", false)) {
            Bukkit.getScheduler().runTaskLater(this, () -> {
                int n = importSkript();
                if (n >= 0) {
                    getConfig().set("_imported", true);
                    saveConfig();
                    if (n > 0) getLogger().info("Skript 랜덤박스 " + n + "개를 가져왔어요.");
                }
            }, 200L);
        }
    }

    @Override
    public void onDisable() {
        clean();
        saveDraws();
        savePending();
    }

    private void loadBoxes() {
        boxes.clear();
        YamlConfiguration y = YamlConfiguration.loadConfiguration(boxFile);
        ConfigurationSection root = y.getConfigurationSection("boxes");
        if (root == null) return;
        for (String name : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(name);
            if (s == null) continue;
            Box b = new Box(name, s.getString("anim", defaultAnim()));
            b.item = s.getItemStack("item");
            b.next = s.getInt("next", 1);
            b.unique = Box.Unique.of(s.getString("unique"));
            ConfigurationSection r = s.getConfigurationSection("rewards");
            if (r != null) for (String id : r.getKeys(false)) {
                ItemStack it = r.getItemStack(id + ".item");
                if (it == null) continue;
                try { b.rewards.put(Integer.parseInt(id), new Box.Reward(it, r.getDouble(id + ".chance"))); }
                catch (NumberFormatException ignored) {}
            }
            boxes.put(name, b);
        }
    }

    private void saveBoxes() {
        YamlConfiguration y = new YamlConfiguration();
        for (Box b : boxes.values()) {
            String p = "boxes." + b.name;
            y.set(p + ".item", b.item);
            y.set(p + ".next", b.next);
            y.set(p + ".anim", b.anim);
            y.set(p + ".unique", b.unique.label);
            for (Map.Entry<Integer, Box.Reward> e : b.rewards.entrySet()) {
                y.set(p + ".rewards." + e.getKey() + ".item", e.getValue().item());
                y.set(p + ".rewards." + e.getKey() + ".chance", e.getValue().chance());
            }
        }
        try { y.save(boxFile); } catch (Exception e) { getLogger().warning("boxes.yml 저장 실패: " + e.getMessage()); }
    }

    private void saveDraws() { try { draws.save(drawFile); } catch (Exception ignored) {} }
    private void savePending() { try { pending.save(pendingFile); } catch (Exception ignored) {} }

    private String defaultAnim() {
        String a = getConfig().getString("default-animation", "승천");
        return ANIMS.contains(a) ? a : "승천";
    }

    // ======================================================================
    // item helpers
    // ======================================================================

    static Component nameOf(ItemStack it) {
        ItemMeta m = it.getItemMeta();
        if (m != null && m.hasDisplayName()) return m.displayName();
        return Component.translatable(it.getType().translationKey());
    }

    static String plainName(ItemStack it) {
        ItemMeta m = it.getItemMeta();
        if (m != null && m.hasDisplayName()) return PLAIN.serialize(m.displayName());
        String n = it.getType().name().toLowerCase(Locale.ROOT).replace('_', ' ');
        return n;
    }

    static Component t(String amp) {
        return AMP.deserialize(amp).decoration(TextDecoration.ITALIC, false);
    }

    private Component msg(String amp) { return t(getConfig().getString("prefix", "") + amp); }

    static String pct(double d) { return BigDecimal.valueOf(d).stripTrailingZeros().toPlainString(); }

    /** 박스 아이템에 로어 + 태그 붙이기 */
    private void prepareBoxItem(Box b) {
        if (b.item == null) return;
        ItemStack it = b.item.clone();
        it.setAmount(1);
        ItemMeta m = it.getItemMeta();
        if (m != null) {
            m.lore(List.of(t(" "),
                    t("  &f손에들고 우클릭하여 상자를 오픈합니다.  "),
                    t("  &f손에들고 좌클릭하여 상자보상을 확인합니다.  "),
                    t(" ")));
            m.getPersistentDataContainer().set(boxKey, PersistentDataType.STRING, b.name);
            it.setItemMeta(m);
        }
        b.item = it;
    }

    /** 손에 든 아이템이 어떤 박스인지 (예전 Skript 박스는 종류 + 이름으로 확인) */
    private Box boxOf(ItemStack hand) {
        if (hand == null || hand.getType().isAir()) return null;
        ItemMeta m = hand.getItemMeta();
        if (m == null) return null;
        String tag = m.getPersistentDataContainer().get(boxKey, PersistentDataType.STRING);
        if (tag != null) return boxes.get(tag);
        if (!m.hasDisplayName()) return null;
        for (Box b : boxes.values()) {
            if (b.item == null || b.item.getType() != hand.getType()) continue;
            ItemMeta bm = b.item.getItemMeta();
            if (bm != null && bm.hasDisplayName() && Objects.equals(bm.displayName(), m.displayName())) return b;
        }
        return null;
    }

    private void give(Player p, ItemStack it) {
        if (p == null || !p.isOnline()) return;
        for (ItemStack left : p.getInventory().addItem(it.clone()).values())
            p.getWorld().dropItemNaturally(p.getLocation(), left);
    }

    private void addPending(UUID id, ItemStack it) {
        List<ItemStack> list = new ArrayList<>();
        for (Object o : pending.getList(id.toString(), List.of())) if (o instanceof ItemStack s) list.add(s);
        list.add(it);
        pending.set(id.toString(), list);
        savePending();
    }

    private static void sound(Player p, Sound s, float vol, float pitch) {
        if (p != null && p.isOnline()) p.playSound(p.getLocation(), s, vol, pitch);
    }

    // ======================================================================
    // draw (중복 방지 포함)
    // ======================================================================

    private Set<Integer> drawnIds(Box b, UUID player) {
        List<Integer> l = switch (b.unique) {
            case SERVER -> draws.getIntegerList(b.name + ".server");
            case PLAYER -> draws.getIntegerList(b.name + ".players." + player);
            default -> List.of();
        };
        return new HashSet<>(l);
    }

    private void markDrawn(Box b, UUID player, int id) {
        String path = b.unique == Box.Unique.SERVER ? b.name + ".server" : b.name + ".players." + player;
        List<Integer> l = new ArrayList<>(draws.getIntegerList(path));
        l.add(id);
        draws.set(path, l);
        saveDraws();
    }

    private List<Integer> available(Box b, UUID player) {
        Set<Integer> used = drawnIds(b, player);
        List<Integer> out = new ArrayList<>();
        for (Map.Entry<Integer, Box.Reward> e : b.rewards.entrySet())
            if (e.getValue().chance() > 0 && !used.contains(e.getKey())) out.add(e.getKey());
        return out;
    }

    private Integer pick(Box b, List<Integer> ids) {
        double total = 0;
        for (int id : ids) total += b.rewards.get(id).chance();
        if (total <= 0) return null;
        double r = ThreadLocalRandom.current().nextDouble() * total;
        double cur = 0;
        Integer last = null;
        for (int id : ids) {
            last = id;
            cur += b.rewards.get(id).chance();
            if (r < cur) return id;
        }
        return last;
    }

    // ======================================================================
    // open
    // ======================================================================

    private void open(Player p, Box b, ItemStack hand) {
        if (b.rewards.isEmpty()) { p.sendMessage(msg("&c확률 데이터 없음")); return; }
        List<Integer> avail = available(b, p.getUniqueId());
        if (avail.isEmpty()) {
            p.sendMessage(msg(b.unique == Box.Unique.SERVER
                    ? "&c이 상자의 보상이 모두 나왔어요." : "&c이 상자의 보상을 이미 모두 받았어요."));
            return;
        }
        if (p.getInventory().firstEmpty() == -1) { p.sendMessage(msg("&c인벤 부족")); return; }

        Integer won = pick(b, avail);
        if (won == null) { p.sendMessage(msg("&c확률 데이터 없음")); return; }
        Box.Reward r = b.rewards.get(won);
        hand.setAmount(hand.getAmount() - 1);
        if (b.unique != Box.Unique.OFF) markDrawn(b, p.getUniqueId(), won);

        // 연출용 아이템 후보 (나올 수 있는 것들)
        List<ItemStack> pool = new ArrayList<>();
        for (int id : avail) pool.add(b.rewards.get(id).item());

        UUID uid = p.getUniqueId();
        Runnable done = () -> deliver(uid, p.getName(), b, won, r);
        switch (b.anim) {
            case "룰렛" -> animRoulette(p, b, r.item(), pool, done);
            case "슬롯" -> animSlot(p, b, r.item(), pool, done);
            case "소용돌이" -> animVortex(p, b, r.item(), done);
            case "즉시" -> done.run();
            default -> animAscend(p, b, r.item(), done);
        }
    }

    private void deliver(UUID uid, String rawName, Box b, int id, Box.Reward r) {
        ItemStack item = r.item();
        Player p = Bukkit.getPlayer(uid);
        String plain = plainName(item);
        if (p == null || !p.isOnline()) {
            addPending(uid, item.clone());
        } else {
            give(p, item);
            sound(p, Sound.ENTITY_PLAYER_LEVELUP, 0.5f, 1.6f);
            p.sendMessage(t("&r").append(nameOf(item)).append(t(" &7아이템을 &7x" + item.getAmount() + "&7개 획득하셨습니다.")));
        }

        String nick = nickname(p, rawName);
        if (r.chance() <= getConfig().getDouble("broadcast-chance", 1)) {
            Bukkit.broadcast(t("&f &e" + nick + "&f님께서 &r").append(nameOf(item)).append(t(" &f아이템을 획득하셨습니다!")));
            if (p != null && p.isOnline()) {
                Firework fw = p.getWorld().spawn(p.getLocation(), Firework.class, f -> {
                    FireworkMeta fm = f.getFireworkMeta();
                    fm.addEffect(FireworkEffect.builder().with(FireworkEffect.Type.BURST)
                            .withColor(Color.RED, Color.WHITE).flicker(true).trail(true).build());
                    fm.setPower(0);
                    f.setFireworkMeta(fm);
                });
                fw.setSilent(true);
                Bukkit.getScheduler().runTaskLater(this, fw::detonate, 2L);
                sound(p, Sound.ENTITY_FIREWORK_ROCKET_BLAST, 0.5f, 0.2f);
            }
            webhook(getConfig().getString("broadcast-webhook"), null, 0xf57acc,
                    "**[랜덤박스]**\n당첨유저 : **" + nick + "**\n**" + plain + "** 아이템을 획득하셨습니다!");
        }
        fileLog(rawName + "님께서 " + plain + " 아이템을 획득 " + uid + " (박스 " + b.name + ", " + pct(r.chance()) + "%)");
        webhook(getConfig().getString("log-webhook"), "랜덤박스", 0xfbd241,
                "유저 : **" + rawName + "** (" + nick + ")\n랜덤박스 : " + b.name + "\n획득 : **" + plain + "** x"
                        + item.getAmount() + "\n확률 : " + pct(r.chance()) + "%");
    }

    // ======================================================================
    // animations
    // ======================================================================

    private ArmorStand stand(Location loc, ItemStack head) {
        return loc.getWorld().spawn(loc, ArmorStand.class, a -> {
            a.setSmall(true);
            a.setVisible(false);
            a.setMarker(true);
            a.setGravity(false);
            a.setPersistent(false);
            a.addScoreboardTag(STAND_TAG);
            a.getEquipment().setHelmet(head);
        });
    }

    private Location front(Player p, double dist, double dy) {
        Location eye = p.getLocation();
        Vector dir = eye.getDirection().setY(0);
        if (dir.lengthSquared() < 1e-4) dir = new Vector(0, 0, 1);
        dir.normalize().multiply(dist);
        Location l = eye.clone().add(dir).add(0, dy, 0);
        l.setYaw(eye.getYaw() + 180);
        l.setPitch(0);
        return l;
    }

    /** 공통 마무리: 당첨 공개 + 폭죽 3초 */
    private void reveal(Player p, ArmorStand as, ItemStack item, Runnable done) {
        as.getEquipment().setHelmet(item);
        as.customName(nameOf(item).append(t(" &7x" + item.getAmount())));
        as.setCustomNameVisible(true);
        sound(p, Sound.ENTITY_FIREWORK_ROCKET_BLAST, 0.5f, 1.2f);
        sound(p, Sound.ENTITY_FIREWORK_ROCKET_LARGE_BLAST, 0.4f, 1.0f);
        sound(p, Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.3f, 1.2f);
        Location fl = as.getLocation().add(0, 0.6, 0);
        World w = fl.getWorld();
        new BukkitRunnable() {
            int n = 0;
            @Override public void run() {
                n++;
                if (n % 10 == 1) {
                    w.spawnParticle(Particle.FIREWORK, fl, 12, 0.8, 0.8, 0.8, 0.02);
                    if (n > 1) sound(p, Sound.ENTITY_FIREWORK_ROCKET_TWINKLE, 0.3f, 1.4f);
                }
                w.spawnParticle(Particle.END_ROD, fl, 1, 0, 0, 0, 0);
                if (n >= 60) {
                    cancel();
                    as.remove();
                    done.run();
                }
            }
        }.runTaskTimer(this, 1L, 1L);
    }

    /** 승천: 상자가 빙글빙글 돌며 떠오른 뒤 공개 */
    private void animAscend(Player p, Box b, ItemStack won, Runnable done) {
        Location loc = front(p, 2, -0.5);
        World w = loc.getWorld();
        ArmorStand as = stand(loc, b.item);
        sound(p, Sound.BLOCK_ENDER_CHEST_OPEN, 0.4f, 1.2f);
        sound(p, Sound.BLOCK_BEACON_ACTIVATE, 0.3f, 1.6f);
        new BukkitRunnable() {
            int n = 0;
            @Override public void run() {
                n++;
                loc.add(0, 0.07, 0);
                loc.setYaw(loc.getYaw() + 18);
                as.teleport(loc);
                double ang = Math.toRadians(n * 30);
                double py = loc.getY() + 0.6;
                w.spawnParticle(Particle.END_ROD, loc.getX() + Math.cos(ang) * 0.5, py, loc.getZ() + Math.sin(ang) * 0.5, 1, 0, 0, 0, 0);
                w.spawnParticle(Particle.GLOW, loc.getX(), py, loc.getZ(), 3, 0.4, 0.5, 0.4, 0);
                float pt = 0.8f + n / 40f;
                if (n % 4 == 0) {
                    sound(p, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.3f, pt);
                    sound(p, Sound.BLOCK_NOTE_BLOCK_BELL, 0.2f, pt);
                }
                if (n % 10 == 0) sound(p, Sound.ENTITY_FIREWORK_ROCKET_LAUNCH, 0.25f, pt);
                if (n >= 40) { cancel(); reveal(p, as, won, done); }
            }
        }.runTaskTimer(this, 1L, 1L);
    }

    /** 룰렛: 제자리에서 보상들이 빠르게 바뀌다가 점점 느려지며 멈춤 */
    private void animRoulette(Player p, Box b, ItemStack won, List<ItemStack> pool, Runnable done) {
        Location loc = front(p, 2, 0.2);
        World w = loc.getWorld();
        ArmorStand as = stand(loc, b.item);
        sound(p, Sound.BLOCK_ENDER_CHEST_OPEN, 0.4f, 1.0f);
        // 바뀌는 간격 (틱): 점점 느려짐
        int[] gaps = {1,1,1,1,1,1,1,1,2,2,2,2,2,3,3,3,4,4,5,6,8,10};
        new BukkitRunnable() {
            int step = 0, wait = 0;
            @Override public void run() {
                loc.setYaw(loc.getYaw() + 12);
                as.teleport(loc);
                w.spawnParticle(Particle.ENCHANT, loc.clone().add(0, 0.6, 0), 4, 0.3, 0.3, 0.3, 0.5);
                if (wait-- > 0) return;
                if (step >= gaps.length) { cancel(); reveal(p, as, won, done); return; }
                ItemStack show = pool.get(ThreadLocalRandom.current().nextInt(pool.size()));
                as.getEquipment().setHelmet(show);
                as.customName(nameOf(show));
                as.setCustomNameVisible(true);
                sound(p, Sound.BLOCK_NOTE_BLOCK_HAT, 0.3f, 1.0f + step * 0.04f);
                wait = gaps[step++] - 1;
            }
        }.runTaskTimer(this, 1L, 1L);
    }

    /** 소용돌이: 빛 입자가 주위를 돌며 모여들다가 터지며 공개 */
    private void animVortex(Player p, Box b, ItemStack won, Runnable done) {
        Location c = front(p, 2, 0);
        World w = c.getWorld();
        sound(p, Sound.BLOCK_BEACON_POWER_SELECT, 0.3f, 1.4f);
        new BukkitRunnable() {
            int n = 0;
            @Override public void run() {
                n++;
                double radius = 2.0 * (1 - n / 50.0) + 0.2;
                for (int arm = 0; arm < 3; arm++) {
                    double ang = Math.toRadians(n * 20 + arm * 120);
                    w.spawnParticle(Particle.END_ROD, c.getX() + Math.cos(ang) * radius, c.getY() + 0.8 + n * 0.01,
                            c.getZ() + Math.sin(ang) * radius, 1, 0, 0, 0, 0);
                    w.spawnParticle(Particle.WITCH, c.getX() + Math.cos(ang + 0.5) * radius, c.getY() + 0.6,
                            c.getZ() + Math.sin(ang + 0.5) * radius, 1, 0, 0, 0, 0);
                }
                if (n % 5 == 0) sound(p, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.3f, 0.6f + n / 50f);
                if (n >= 50) {
                    cancel();
                    w.spawnParticle(Particle.EXPLOSION, c.clone().add(0, 1, 0), 1, 0, 0, 0, 0);
                    w.spawnParticle(Particle.FIREWORK, c.clone().add(0, 1, 0), 40, 0.2, 0.2, 0.2, 0.15);
                    ArmorStand as = stand(c.clone().add(0, 0.3, 0), won);
                    reveal(p, as, won, done);
                }
            }
        }.runTaskTimer(this, 1L, 1L);
    }

    /** 슬롯: 상자 GUI 가운데 줄이 옆으로 굴러가다 가운데 칸에 멈춤 */
    private void animSlot(Player p, Box b, ItemStack won, List<ItemStack> pool, Runnable done) {
        Menu menu = new Menu(Menu.Kind.SLOT, b.name, 0);
        Inventory inv = Bukkit.createInventory(menu, 27, t("&8[ " + b.name + " ] 오픈 중..."));
        menu.inv = inv;
        ItemStack glass = pane(Material.BLACK_STAINED_GLASS_PANE, " ");
        for (int i = 0; i < 27; i++) inv.setItem(i, glass);
        ItemStack arrow = pane(Material.HOPPER, "&e▼ 당첨 ▼");
        inv.setItem(4, arrow);
        inv.setItem(22, pane(Material.HOPPER, "&e▲ 당첨 ▲"));

        int steps = 38;
        ItemStack[] strip = new ItemStack[steps + 9];
        for (int i = 0; i < strip.length; i++) strip[i] = pool.get(ThreadLocalRandom.current().nextInt(pool.size()));
        strip[steps - 1 + 4] = won; // 마지막 단계에 가운데(13번 칸)
        p.openInventory(inv);
        sound(p, Sound.BLOCK_CHEST_OPEN, 0.4f, 1.0f);

        new BukkitRunnable() {
            int step = 0, wait = 0;
            @Override public void run() {
                if (wait-- > 0) return;
                for (int i = 0; i < 9; i++) inv.setItem(9 + i, strip[step + i]);
                sound(p, Sound.UI_BUTTON_CLICK, 0.25f, 1.6f);
                step++;
                if (step >= steps) {
                    cancel();
                    sound(p, Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.3f, 1.2f);
                    for (int i = 0; i < 27; i++) if (i < 9 || i > 17) inv.setItem(i, pane(Material.LIME_STAINED_GLASS_PANE, "&a당첨!"));
                    Bukkit.getScheduler().runTaskLater(RandomBoxPlugin.this, () -> {
                        if (p.isOnline() && p.getOpenInventory().getTopInventory().getHolder() == menu) p.closeInventory();
                        done.run();
                    }, 40L);
                    return;
                }
                int left = steps - step;
                wait = left > 15 ? 0 : left > 8 ? 1 : left > 4 ? 3 : left > 2 ? 5 : 8;
            }
        }.runTaskTimer(this, 5L, 1L);
    }

    private static ItemStack pane(Material m, String name) {
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        meta.displayName(t(name));
        it.setItemMeta(meta);
        return it;
    }

    // ======================================================================
    // GUI (페이지)
    // ======================================================================

    private static final int PER_PAGE = 45;

    private void openList(Player p, Box b, Menu.Kind kind, int page) {
        List<Integer> ids = new ArrayList<>(b.rewards.keySet());
        int pages = Math.max(1, (ids.size() + PER_PAGE - 1) / PER_PAGE);
        page = Math.max(0, Math.min(page, pages - 1));
        Menu menu = new Menu(kind, b.name, page);
        String title = kind == Menu.Kind.SELECT ? "보상 선택" : "보상 목록";
        Inventory inv = Bukkit.createInventory(menu, 54,
                t("&8[ " + b.name + " " + title + " ] " + (pages > 1 ? (page + 1) + "/" + pages : "")));
        menu.inv = inv;

        Set<Integer> used = kind == Menu.Kind.PREVIEW ? drawnIds(b, p.getUniqueId()) : Set.of();
        double total = 0;
        for (Box.Reward r : b.rewards.values()) total += r.chance();

        for (int i = 0; i < PER_PAGE; i++) {
            int idx = page * PER_PAGE + i;
            if (idx >= ids.size()) break;
            int id = ids.get(idx);
            Box.Reward r = b.rewards.get(id);
            ItemStack show = r.item().clone();
            ItemMeta m = show.getItemMeta();
            if (m != null) {
                String chance = "&7확률: &e" + pct(r.chance()) + "&7%";
                boolean skin = PLAIN.serialize(nameOf(show)).contains("[데미지 스킨]");
                if (kind == Menu.Kind.SELECT) chance = "&7" + id + "번 · " + chance.substring(2);
                if (skin) {
                    // 데미지 스킨은 로어를 건드리면 폰트가 깨지므로 이름에 표시
                    m.displayName(nameOf(show).append(t(" &7(" + chance.replace("&7확률: ", "확률: ") + "&7)")));
                } else {
                    List<Component> lore = m.hasLore() ? new ArrayList<>(m.lore()) : new ArrayList<>();
                    lore.add(t(chance));
                    if (used.contains(id)) lore.add(t(b.unique == Box.Unique.SERVER ? "&c이미 누군가 뽑은 보상" : "&c이미 받은 보상"));
                    m.lore(lore);
                }
                show.setItemMeta(m);
            }
            if (used.contains(id) && show.getType() != Material.AIR) {
                // 이미 나온 보상은 회색 유리로 표시
                ItemStack gray = pane(Material.GRAY_STAINED_GLASS_PANE, "");
                ItemMeta gm = gray.getItemMeta();
                gm.displayName(show.getItemMeta() != null ? nameOf(show).decoration(TextDecoration.STRIKETHROUGH, true) : t("&7?"));
                gm.lore(show.getItemMeta() != null ? show.getItemMeta().lore() : null);
                gray.setItemMeta(gm);
                show = gray;
            }
            inv.setItem(i, show);
            menu.slotToId.put(i, id);
        }

        ItemStack bar = pane(Material.GRAY_STAINED_GLASS_PANE, " ");
        for (int i = 45; i < 54; i++) inv.setItem(i, bar);
        if (page > 0) inv.setItem(45, pane(Material.ARROW, "&e◀ 이전 페이지"));
        if (page < pages - 1) inv.setItem(53, pane(Material.ARROW, "&e다음 페이지 ▶"));
        ItemStack info = pane(Material.BOOK, "&f" + (page + 1) + " / " + pages + " 페이지");
        ItemMeta im = info.getItemMeta();
        List<Component> lore = new ArrayList<>();
        lore.add(t("&7보상 " + ids.size() + "개"));
        if (b.unique != Box.Unique.OFF) {
            int left = available(b, p.getUniqueId()).size();
            lore.add(t("&7중복 방지: &e" + b.unique.label + " &7(남은 보상 " + left + "개)"));
        }
        if (kind == Menu.Kind.SELECT) lore.add(t("&7클릭하면 그 보상 1세트 지급"));
        im.lore(lore);
        info.setItemMeta(im);
        inv.setItem(49, info);
        p.openInventory(inv);
    }

    @EventHandler(ignoreCancelled = false)
    public void onClick(InventoryClickEvent e) {
        if (!(e.getInventory().getHolder() instanceof Menu menu)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p)) return;
        if (menu.kind == Menu.Kind.SLOT) return;
        int raw = e.getRawSlot();
        if (raw < 0 || raw >= 54) return;
        Box b = boxes.get(menu.box);
        if (b == null) { p.closeInventory(); return; }
        if (raw == 45 && menu.page > 0) { openList(p, b, menu.kind, menu.page - 1); return; }
        if (raw == 53) {
            ItemStack it = e.getCurrentItem();
            if (it != null && it.getType() == Material.ARROW) openList(p, b, menu.kind, menu.page + 1);
            return;
        }
        if (menu.kind != Menu.Kind.SELECT || !p.hasPermission("chrandombox.admin")) return;
        Integer id = menu.slotToId.get(raw);
        if (id == null) return;
        Box.Reward r = b.rewards.get(id);
        if (r == null) { p.sendMessage(msg("&c그 보상은 이미 삭제되었습니다.")); return; }
        give(p, r.item());
        sound(p, Sound.ENTITY_ITEM_PICKUP, 0.5f, 1.4f);
        p.sendMessage(t("&a" + b.name + " &7- &r").append(nameOf(r.item())).append(t(" &7x" + r.item().getAmount() + " &a지급받았습니다.")));
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getInventory().getHolder() instanceof Menu) e.setCancelled(true);
    }

    // ======================================================================
    // interact / join
    // ======================================================================

    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        Action a = e.getAction();
        if (a == Action.PHYSICAL) return;
        Player p = e.getPlayer();
        ItemStack hand = p.getInventory().getItemInMainHand();
        Box b = boxOf(hand);
        if (b == null) return;
        e.setCancelled(true);
        if (a == Action.LEFT_CLICK_AIR || a == Action.LEFT_CLICK_BLOCK) {
            openList(p, b, Menu.Kind.PREVIEW, 0);
            return;
        }
        long now = System.currentTimeMillis();
        Long last = cooldown.get(p.getUniqueId());
        if (last != null && now - last < 250) return;
        cooldown.put(p.getUniqueId(), now);
        open(p, b, hand);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        String key = p.getUniqueId().toString();
        if (!pending.contains(key)) return;
        Bukkit.getScheduler().runTaskLater(this, () -> {
            if (!p.isOnline()) return;
            List<?> list = pending.getList(key, List.of());
            pending.set(key, null);
            savePending();
            for (Object o : list) if (o instanceof ItemStack s) {
                give(p, s);
                p.sendMessage(msg("&a접속 종료 중이던 랜덤박스 보상을 지급받았습니다."));
            }
        }, 40L);
    }

    // ======================================================================
    // misc
    // ======================================================================

    private int clean() {
        int c = 0;
        for (World w : Bukkit.getWorlds())
            for (Entity en : w.getEntitiesByClass(ArmorStand.class))
                if (en.getScoreboardTags().contains(STAND_TAG)) { en.remove(); c++; }
        return c;
    }

    private String nickname(Player p, String fallback) {
        if (p == null) return fallback;
        try {
            Plugin rpg = Bukkit.getPluginManager().getPlugin("CH-RPGcore");
            if (rpg != null && rpg.isEnabled()) {
                Object social = rpg.getClass().getMethod("social").invoke(rpg);
                Object n = social.getClass().getMethod("shortName", Player.class).invoke(social, p);
                if (n != null && !n.toString().isBlank()) return n.toString();
            }
        } catch (Throwable ignored) {}
        return p.getName();
    }

    private void fileLog(String line) {
        File f = new File(getDataFolder(), "랜덤박스.log");
        String ts = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"));
        Bukkit.getScheduler().runTaskAsynchronously(this, () -> {
            synchronized (this) {
                try (PrintWriter w = new PrintWriter(new FileWriter(f, java.nio.charset.StandardCharsets.UTF_8, true))) {
                    w.println("[" + ts + "] " + line);
                } catch (Exception ignored) {}
            }
        });
    }

    private void webhook(String url, String title, int color, String text) {
        if (url == null || url.isBlank()) return;
        StringBuilder body = new StringBuilder("{\"embeds\":[{");
        if (title != null) body.append("\"title\":\"").append(json(title)).append("\",");
        body.append("\"description\":\"").append(json(text)).append("\",\"color\":").append(color).append("}]}");
        try {
            http.sendAsync(HttpRequest.newBuilder(URI.create(url)).header("Content-Type", "application/json")
                    .timeout(Duration.ofSeconds(10)).POST(HttpRequest.BodyPublishers.ofString(body.toString())).build(),
                    HttpResponse.BodyHandlers.discarding());
        } catch (Exception e) { getLogger().warning("웹후크 실패: " + e.getMessage()); }
    }

    private static String json(String s) {
        StringBuilder b = new StringBuilder();
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> b.append("\\\"");
                case '\\' -> b.append("\\\\");
                case '\n' -> b.append("\\n");
                default -> b.append(c < 0x20 ? ' ' : c);
            }
        }
        return b.toString();
    }

    // ======================================================================
    // Skript 데이터 가져오기
    // ======================================================================

    /** @return 가져온 박스 수, Skript 가 없으면 -1 */
    @SuppressWarnings("unchecked")
    private int importSkript() {
        Plugin sk = Bukkit.getPluginManager().getPlugin("Skript");
        if (sk == null || !sk.isEnabled()) return -1;
        Method get;
        try {
            Class<?> c = sk.getClass().getClassLoader().loadClass("ch.njol.skript.variables.Variables");
            get = c.getMethod("getVariable", String.class, org.bukkit.event.Event.class, boolean.class);
        } catch (Throwable t) {
            getLogger().warning("Skript 변수에 접근할 수 없어요: " + t);
            return -1;
        }
        java.util.function.Function<String, Object> var = name -> {
            try { return get.invoke(null, name, null, false); } catch (Throwable t) { return null; }
        };
        Object list = var.apply("rb::boxes::*");
        if (!(list instanceof Map<?, ?> boxMap)) return 0;
        int count = 0;
        for (Object key : boxMap.keySet()) {
            if (key == null) continue;
            String name = key.toString();
            if (boxes.containsKey(name) || name.contains(".")) continue;
            Box b = new Box(name, defaultAnim());
            b.item = toItem(var.apply("rb::" + name + "::item"));
            Object next = var.apply("rb::" + name + "::next");
            if (next instanceof Number n) b.next = n.intValue();
            Object rl = var.apply("rb::" + name + "::ritem::*");
            if (rl instanceof Map<?, ?> rm) {
                for (Map.Entry<?, ?> e : rm.entrySet()) {
                    if (e.getKey() == null) continue;
                    ItemStack it = toItem(e.getValue());
                    Object ch = var.apply("rb::" + name + "::rchance::" + e.getKey());
                    if (it == null || !(ch instanceof Number cn)) continue;
                    try {
                        int id = (int) Double.parseDouble(e.getKey().toString());
                        b.rewards.put(id, new Box.Reward(it, cn.doubleValue()));
                        if (id >= b.next) b.next = id + 1;
                    } catch (NumberFormatException ignored) {}
                }
            }
            prepareBoxItem(b);
            boxes.put(name, b);
            count++;
        }
        // 접속 종료로 못 받은 보상
        Object pl = var.apply("rb::pending::*");
        if (pl instanceof Map<?, ?> pm) {
            for (Object k : pm.keySet()) {
                if (k == null) continue;
                Object items = var.apply("rb::pending::" + k + "::*");
                if (!(items instanceof Map<?, ?> im)) continue;
                try {
                    UUID id = UUID.fromString(k.toString());
                    for (Object v : im.values()) { ItemStack it = toItem(v); if (it != null) addPending(id, it); }
                } catch (IllegalArgumentException ignored) {}
            }
        }
        saveBoxes();
        return count;
    }

    private static ItemStack toItem(Object o) {
        if (o instanceof ItemStack s) return s.clone();
        if (o == null) return null;
        try { // Skript ItemType
            Object r = o.getClass().getMethod("getRandom").invoke(o);
            if (r instanceof ItemStack s) return s;
        } catch (Throwable ignored) {}
        return null;
    }

    // ======================================================================
    // commands
    // ======================================================================

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (cmd.getName().equals("랜덤박스청소")) {
            s.sendMessage(msg("&a남아있던 연출 아머스탠드 " + clean() + "개를 제거했습니다."));
            return true;
        }
        Player p = s instanceof Player pl ? pl : null;
        if (a.length == 0) { help(s); return true; }
        String sub = a[0];
        String name = a.length > 1 ? a[1] : null;

        switch (sub) {
            case "목록" -> {
                if (name == null) {
                    if (boxes.isEmpty()) { s.sendMessage(msg("&c등록된 랜덤박스가 없습니다.")); return true; }
                    s.sendMessage(t("&6[랜덤박스 목록]"));
                    for (Box b : boxes.values())
                        s.sendMessage(t("&e- " + b.name + " &7(보상 " + b.rewards.size() + "개 · 연출 " + b.anim + " · 중복방지 " + b.unique.label + ")"));
                    return true;
                }
                Box b = boxes.get(name);
                if (b == null) { s.sendMessage(msg("&c존재하지 않는 박스입니다.")); return true; }
                s.sendMessage(t("&6[" + b.name + " 보상 목록]"));
                double sum = 0;
                for (Map.Entry<Integer, Box.Reward> e : b.rewards.entrySet()) {
                    Box.Reward r = e.getValue();
                    sum += r.chance();
                    s.sendMessage(t("&e" + e.getKey() + "번 &f").append(nameOf(r.item()))
                            .append(t(" &7x" + r.item().getAmount() + " &8- &e" + pct(r.chance()) + "&7%")));
                }
                s.sendMessage(t("&7확률 합계 : &e" + pct(sum) + "&7% &8(100% 가 아니어도 비율로 계산됩니다)"));
                return true;
            }
            case "가져오기" -> {
                int n = importSkript();
                s.sendMessage(msg(n < 0 ? "&cSkript 가 켜져 있지 않아요." : "&aSkript 랜덤박스 " + n + "개를 가져왔어요. (이미 있는 이름은 건너뜀)"));
                return true;
            }
            case "리로드" -> {
                reloadConfig();
                loadBoxes();
                s.sendMessage(msg("&a다시 불러왔어요."));
                return true;
            }
        }

        if (name == null) { s.sendMessage(msg("&c박스 이름 입력")); return true; }

        if (sub.equals("생성")) {
            if (name.contains(".")) { s.sendMessage(msg("&c이름에 . 은 쓸 수 없어요.")); return true; }
            if (boxes.containsKey(name)) { s.sendMessage(msg("&c이미 존재하는 박스입니다.")); return true; }
            Box b = new Box(name, defaultAnim());
            boxes.put(name, b);
            if (p != null && !p.getInventory().getItemInMainHand().getType().isAir()) {
                b.item = p.getInventory().getItemInMainHand().clone();
                prepareBoxItem(b);
                s.sendMessage(msg("&a박스 생성 완료 &7(손에 든 아이템을 박스 아이템으로 지정)"));
            } else {
                s.sendMessage(msg("&a박스 생성 완료 &7(손에 아이템을 들고 /랜덤박스 설정 " + name + " 로 박스 아이템을 지정하세요)"));
            }
            saveBoxes();
            return true;
        }

        Box b = boxes.get(name);
        if (b == null) { s.sendMessage(msg("&c존재하지 않는 박스입니다.")); return true; }

        switch (sub) {
            case "설정" -> {
                if (p == null || p.getInventory().getItemInMainHand().getType().isAir()) { s.sendMessage(msg("&c손에 아이템 들어")); break; }
                b.item = p.getInventory().getItemInMainHand().clone();
                prepareBoxItem(b);
                saveBoxes();
                s.sendMessage(msg("&a박스 아이템 설정 완료 &7(예전에 나눠준 박스도 이름이 같으면 그대로 열려요)"));
            }
            case "추가" -> {
                if (a.length < 3) { s.sendMessage(msg("&c/랜덤박스 추가 [박스] [확률]")); break; }
                double c;
                try { c = Double.parseDouble(a[2]); } catch (NumberFormatException e) { s.sendMessage(msg("&c확률은 숫자로 적어 주세요.")); break; }
                double min = getConfig().getDouble("min-chance", 0.001);
                if (c < min) { s.sendMessage(msg("&c확률은 최소 " + pct(min) + "% 입니다.")); break; }
                if (c > 100) { s.sendMessage(msg("&c확률은 최대 100% 입니다.")); break; }
                if (p == null || p.getInventory().getItemInMainHand().getType().isAir()) { s.sendMessage(msg("&c아이템 들고 해")); break; }
                int id = b.next++;
                b.rewards.put(id, new Box.Reward(p.getInventory().getItemInMainHand().clone(), c));
                saveBoxes();
                s.sendMessage(msg("&a보상 추가 완료 &7(번호 " + id + " / 확률 " + pct(c) + "%)"));
            }
            case "삭제" -> {
                if (a.length < 3) {
                    boxes.remove(name);
                    draws.set(name, null);
                    saveDraws();
                    saveBoxes();
                    s.sendMessage(msg("&c박스 삭제 완료"));
                    break;
                }
                int id = parseInt(a[2]);
                if (b.rewards.remove(id) == null) { s.sendMessage(msg("&c" + a[2] + "번 보상이 없습니다. (/랜덤박스 목록 " + name + ")")); break; }
                saveBoxes();
                s.sendMessage(msg("&c" + id + "번 보상 삭제 완료"));
            }
            case "받기" -> {
                if (p == null) break;
                if (b.item == null) { s.sendMessage(msg("&c박스 아이템이 설정되지 않았습니다. (/랜덤박스 설정 " + name + ")")); break; }
                int n = Math.max(1, a.length > 2 ? parseInt(a[2]) : 1);
                Player target = a.length > 3 ? Bukkit.getPlayerExact(a[3]) : p;
                if (target == null) { s.sendMessage(msg("&c그 플레이어는 접속 중이 아니에요.")); break; }
                ItemStack it = b.item.clone();
                for (int i = 0; i < n; i++) give(target, it);
                s.sendMessage(msg("&a" + name + " 랜덤박스 " + n + "개를 " + (target == p ? "지급받았습니다." : target.getName() + " 님에게 지급했습니다.")));
            }
            case "선택" -> {
                if (p == null) break;
                if (b.rewards.isEmpty()) { s.sendMessage(msg("&c등록된 보상이 없습니다.")); break; }
                if (a.length > 2) {
                    Box.Reward r = b.rewards.get(parseInt(a[2]));
                    if (r == null) { s.sendMessage(msg("&c" + a[2] + "번 보상이 없습니다. (/랜덤박스 목록 " + name + ")")); break; }
                    give(p, r.item());
                    sound(p, Sound.ENTITY_ITEM_PICKUP, 0.5f, 1.4f);
                    p.sendMessage(t("&a" + name + " &7- &e" + a[2] + "번 &r").append(nameOf(r.item())).append(t(" &7x" + r.item().getAmount() + " &a지급받았습니다.")));
                    break;
                }
                openList(p, b, Menu.Kind.SELECT, 0);
                p.sendMessage(msg("&f받고 싶은 보상을 클릭하세요. &7(클릭 1번 = 그 보상 1세트 지급)"));
            }
            case "보기" -> { if (p != null) openList(p, b, Menu.Kind.PREVIEW, 0); }
            case "연출" -> {
                if (a.length < 3 || !ANIMS.contains(a[2])) {
                    s.sendMessage(msg("&7현재 연출: &e" + b.anim + " &7/ 고를 수 있는 연출: &e" + String.join(", ", ANIMS)));
                    break;
                }
                b.anim = a[2];
                saveBoxes();
                s.sendMessage(msg("&a" + name + " 연출을 &e" + b.anim + "&a(으)로 바꿨어요."));
            }
            case "중복" -> {
                if (a.length < 3) {
                    s.sendMessage(msg("&7현재: &e" + b.unique.label + " &7/ &e끔&7: 계속 나옴 · &e개인&7: 한 사람이 같은 보상을 두 번 못 받음 · &e서버&7: 서버 전체에서 한 번 나온 보상은 다시 안 나옴"));
                    break;
                }
                Box.Unique u = Box.Unique.of(a[2]);
                if (!u.label.equals(a[2]) && !List.of("켜기", "켬", "on").contains(a[2])) {
                    s.sendMessage(msg("&c끔 / 개인 / 서버 중에 골라 주세요."));
                    break;
                }
                b.unique = u;
                saveBoxes();
                s.sendMessage(msg("&a" + name + " 중복 방지: &e" + u.label));
            }
            case "초기화" -> {
                if (a.length > 2) {
                    OfflinePlayer op = Bukkit.getOfflinePlayer(a[2]);
                    draws.set(name + ".players." + op.getUniqueId(), null);
                    s.sendMessage(msg("&a" + a[2] + " 님의 " + name + " 뽑기 기록을 지웠어요."));
                } else {
                    draws.set(name, null);
                    s.sendMessage(msg("&a" + name + " 의 뽑기 기록을 모두 지웠어요. (다시 모든 보상이 나와요)"));
                }
                saveDraws();
            }
            default -> s.sendMessage(msg("&c알 수 없는 명령입니다. /랜덤박스 로 도움말 확인"));
        }
        return true;
    }

    private static int parseInt(String s) {
        try { return (int) Double.parseDouble(s); } catch (NumberFormatException e) { return -1; }
    }

    private void help(CommandSender s) {
        s.sendMessage(msg("&7확률 최소 : " + pct(getConfig().getDouble("min-chance", 0.001)) + "%"));
        for (String l : List.of(
                "&e/랜덤박스 생성 이름 &7- 박스 생성 (손에 든 아이템이 박스 아이템이 됨)",
                "&e/랜덤박스 설정 이름 &7- 손에 든 아이템을 박스 아이템으로 지정",
                "&e/랜덤박스 추가 이름 확률 &7- 손에 든 아이템을 보상으로 추가",
                "&e/랜덤박스 삭제 이름 [번호] &7- 번호가 없으면 박스 삭제, 있으면 보상 삭제",
                "&e/랜덤박스 받기 이름 [개수] [플레이어] &7- 랜덤박스 지급",
                "&e/랜덤박스 선택 이름 [번호] &7- 보상 중 클릭(또는 번호로) 바로 지급",
                "&e/랜덤박스 목록 [이름] &7- 박스 목록 / 보상 목록",
                "&e/랜덤박스 보기 이름 &7- 보상 목록 GUI",
                "&e/랜덤박스 연출 이름 [승천|룰렛|슬롯|소용돌이|즉시] &7- 오픈 연출",
                "&e/랜덤박스 중복 이름 [끔|개인|서버] &7- 한 번 나온 보상 다시 안 나오게",
                "&e/랜덤박스 초기화 이름 [플레이어] &7- 중복 방지 기록 지우기",
                "&e/랜덤박스 가져오기 &7- 예전 Skript 랜덤박스 데이터 가져오기",
                "&e/랜덤박스청소 &7- 남은 연출 아머스탠드 제거"))
            s.sendMessage(t(l));
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String alias, String[] a) {
        if (!cmd.getName().equals("랜덤박스")) return List.of();
        List<String> opts = switch (a.length) {
            case 1 -> List.of("생성", "설정", "추가", "삭제", "받기", "선택", "목록", "보기", "연출", "중복", "초기화", "가져오기", "리로드");
            case 2 -> a[0].equals("생성") || a[0].equals("가져오기") ? List.of() : new ArrayList<>(boxes.keySet());
            case 3 -> switch (a[0]) {
                case "연출" -> ANIMS;
                case "중복" -> List.of("끔", "개인", "서버");
                default -> List.of();
            };
            default -> List.of();
        };
        List<String> out = new ArrayList<>();
        for (String o : opts) if (o.startsWith(a[a.length - 1])) out.add(o);
        return out;
    }
}
