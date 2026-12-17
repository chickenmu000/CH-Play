package com.ch.play.life;

import com.ch.play.CHPlay;
import com.ch.play.Text;
import com.ch.play.station.StationMenu;
import org.bukkit.*;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Firework;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.persistence.PersistentDataType;

import java.io.File;
import java.io.IOException;
import java.util.*;

/**
 * 커플 · 결혼 (couples.yml)
 *  - 커플링 (연구 5레벨): 들고 다른 플레이어를 우클릭 → 상대가 받기/거절 → 커플
 *  - 약혼반지 (연구 10레벨): 커플인 상대에게 우클릭 → 받으면 결혼
 *  - 커플끼리 가까이 있으면 하트가 뿅뿅
 *  /커플 : 정보 · /커플 헤어지기 · /커플 이동 (결혼한 사이) · /커플 수락 · /커플 거절
 */
public final class CoupleService implements Listener, TabExecutor {

    public static final class Couple {
        public final UUID a, b;
        public String aName, bName;
        public final long since;
        public boolean married;
        public long weddingAt;

        Couple(UUID a, UUID b, String aName, String bName, long since) {
            this.a = a;
            this.b = b;
            this.aName = aName;
            this.bName = bName;
            this.since = since;
        }

        public UUID other(UUID me) {
            return me.equals(a) ? b : a;
        }

        public String otherName(UUID me) {
            return me.equals(a) ? bName : aName;
        }

        public long days() {
            return (System.currentTimeMillis() - (married ? weddingAt : since)) / 86_400_000L + 1;
        }
    }

    private record Request(UUID from, String fromName, boolean wedding, long until) {}

    private final CHPlay plugin;
    private final Map<UUID, Couple> byMember = new HashMap<>();
    private final Map<UUID, Request> requests = new HashMap<>();
    private final Map<UUID, Long> breakArmed = new HashMap<>();
    private final Map<UUID, Long> tpCool = new HashMap<>();
    private final NamespacedKey ringKey;

    public CoupleService(CHPlay plugin) {
        this.plugin = plugin;
        this.ringKey = new NamespacedKey(plugin, "ring");
    }

    public Couple of(UUID id) { return byMember.get(id); }

    // ------------------------------------------------------------------ 반지

    /** kind: couple = 커플링, wedding = 약혼반지 */
    public ItemStack ring(String kind) {
        boolean w = kind.equals("wedding");
        ItemStack it = Text.item(w ? Material.DIAMOND : Material.GOLD_NUGGET, w ? "&d&l약혼반지" : "&d커플링", List.of(
                w ? "&7평생을 함께할 사람에게." : "&7좋아하는 사람에게 마음을 전해요.",
                "",
                w ? "&e커플인 상대를 들고 우클릭하면 청혼해요." : "&e들고 다른 플레이어를 우클릭하면 고백해요.",
                w ? "&7상대가 받으면 결혼해요!" : "&7상대가 받으면 커플이 돼요!"));
        ItemMeta m = it.getItemMeta();
        m.getPersistentDataContainer().set(ringKey, PersistentDataType.STRING, kind);
        m.setEnchantmentGlintOverride(true);
        it.setItemMeta(m);
        look(it, w);
        return it;
    }

    /**
     * 반지 모양 (config.yml)
     *   couple.ring-model    : 커플링
     *   couple.wedding-model : 약혼반지 · 결혼반지
     *   값: ia:네임스페이스:아이디 · 아이템 모델(네임스페이스:경로) · 바닐라 아이템 이름(DIAMOND 등)
     */
    @SuppressWarnings("deprecation")
    private ItemStack look(ItemStack it, boolean wedding) {
        String v = plugin.getConfig().getString(wedding ? "couple.wedding-model" : "couple.ring-model", "");
        if (v == null || v.isBlank()) return it;
        v = v.trim();
        if (com.ch.play.IA.isIa(v)) {
            com.ch.play.IA.skin(it, com.ch.play.IA.id(v));
            return it;
        }
        if (v.contains(":")) {
            org.bukkit.NamespacedKey k = org.bukkit.NamespacedKey.fromString(v.toLowerCase(Locale.ROOT));
            if (k != null) {
                ItemMeta m = it.getItemMeta();
                m.setItemModel(k);
                it.setItemMeta(m);
            }
            return it;
        }
        Material mat = Material.matchMaterial(v);
        if (mat != null && mat.isItem()) it.setType(mat);
        return it;
    }

    private String ringKind(ItemStack it) {
        if (it == null || !it.hasItemMeta()) return null;
        return it.getItemMeta().getPersistentDataContainer().get(ringKey, PersistentDataType.STRING);
    }

    /** 커플 · 결혼 기념 반지 (기능 없음) */
    private ItemStack keepsake(boolean wedding, String a, String b) {
        ItemStack it = Text.item(wedding ? Material.DIAMOND : Material.GOLD_NUGGET,
                (wedding ? "&d&l결혼반지 " : "&d커플링 ") + "&f" + a + " &c♥ &f" + b,
                List.of("&7" + new java.text.SimpleDateFormat("yyyy.MM.dd").format(new Date()) + (wedding ? " 결혼" : " 시작"), "&8소중한 기념품"));
        ItemMeta m = it.getItemMeta();
        m.getPersistentDataContainer().set(ringKey, PersistentDataType.STRING, "keepsake");
        m.setEnchantmentGlintOverride(true);
        it.setItemMeta(m);
        look(it, wedding);
        return it;
    }

    // ------------------------------------------------------------------ 고백 · 청혼

    @EventHandler(priority = EventPriority.HIGH)
    public void onRightClick(PlayerInteractEntityEvent e) {
        if (e.getHand() != EquipmentSlot.HAND || !(e.getRightClicked() instanceof Player to)) return;
        Player p = e.getPlayer();
        String kind = ringKind(p.getInventory().getItemInMainHand());
        if (kind == null || kind.equals("keepsake")) return;
        if (Bukkit.getPlayer(to.getUniqueId()) == null || to.hasMetadata("NPC")) return;
        e.setCancelled(true);
        boolean wedding = kind.equals("wedding");
        Couple mine = of(p.getUniqueId()), theirs = of(to.getUniqueId());
        if (wedding) {
            if (mine == null || !mine.other(p.getUniqueId()).equals(to.getUniqueId())) {
                plugin.msg(p, "&c약혼반지는 커플인 상대에게만 줄 수 있어요. &7(먼저 커플링으로 커플이 되세요)");
                return;
            }
            if (mine.married) {
                plugin.msg(p, "&7이미 결혼한 사이예요.");
                return;
            }
        } else {
            if (mine != null) {
                plugin.msg(p, "&c이미 " + (mine.married ? "결혼한" : "커플인") + " 사람이 있어요.");
                return;
            }
            if (theirs != null) {
                plugin.msg(p, "&c" + to.getName() + " 님은 이미 짝이 있어요.");
                return;
            }
        }
        Request old = requests.get(to.getUniqueId());
        if (old != null && old.until > System.currentTimeMillis() && old.from.equals(p.getUniqueId())) {
            plugin.msg(p, "&7이미 마음을 전했어요. 대답을 기다려 주세요.");
            return;
        }
        requests.put(to.getUniqueId(), new Request(p.getUniqueId(), p.getName(), wedding, System.currentTimeMillis() + 60_000));
        plugin.msg(p, "&d" + to.getName() + " &f님에게 " + (wedding ? "청혼했어요! 💍" : "고백했어요! ♥") + " &7(60초 안에 대답해요)");
        p.getWorld().spawnParticle(Particle.HEART, to.getLocation().add(0, 2.1, 0), 3, 0.3, 0.2, 0.3, 0);
        to.playSound(to.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 0.7f, 1.4f);
        new Ask(to, p.getName(), wedding).open();
        to.sendMessage(Text.c("&d" + p.getName() + " &f님이 " + (wedding ? "청혼했어요! 💍" : "고백했어요! ♥") + " ")
                .append(Text.c("&a&l[받기]").clickEvent(net.kyori.adventure.text.event.ClickEvent.runCommand("/커플 수락")))
                .append(Text.c(" "))
                .append(Text.c("&c&l[거절]").clickEvent(net.kyori.adventure.text.event.ClickEvent.runCommand("/커플 거절"))));
    }

    private void answer(Player to, boolean yes) {
        Request r = requests.remove(to.getUniqueId());
        if (r == null || r.until < System.currentTimeMillis()) {
            plugin.msg(to, "&7받은 고백이 없거나 시간이 지났어요.");
            return;
        }
        Player from = Bukkit.getPlayer(r.from);
        if (!yes) {
            plugin.msg(to, "&7정중하게 거절했어요.");
            if (from != null) {
                plugin.msg(from, "&7" + to.getName() + " 님이 " + (r.wedding ? "청혼" : "고백") + "을 거절했어요... 힘내요!");
                from.playSound(from.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.6f, 1f);
            }
            return;
        }
        if (from == null) {
            plugin.msg(to, "&7상대가 나가서 대답을 전하지 못했어요.");
            return;
        }
        // 반지 하나 가져가기
        String want = r.wedding ? "wedding" : "couple";
        boolean taken = false;
        ItemStack[] inv = from.getInventory().getStorageContents();
        for (int i = 0; i < inv.length; i++) {
            if (want.equals(ringKind(inv[i]))) {
                inv[i].setAmount(inv[i].getAmount() - 1);
                from.getInventory().setItem(i, inv[i].getAmount() <= 0 ? null : inv[i]);
                taken = true;
                break;
            }
        }
        if (!taken) {
            plugin.msg(to, "&7상대에게 반지가 없어서 이뤄지지 않았어요.");
            plugin.msg(from, "&c반지가 없어서 " + (r.wedding ? "결혼" : "커플") + "이 되지 못했어요.");
            return;
        }
        if (r.wedding) {
            Couple c = of(from.getUniqueId());
            if (c == null || !c.other(from.getUniqueId()).equals(to.getUniqueId())) return;
            c.married = true;
            c.weddingAt = System.currentTimeMillis();
            save();
            Bukkit.getServer().sendMessage(Text.c("&d&l[결혼] &f" + from.getName() + " &c♥ &f" + to.getName() + " &d님이 결혼했어요! 축하해 주세요! 💍"));
            for (Player pl : Bukkit.getOnlinePlayers()) pl.playSound(pl.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.5f, 1.2f);
            celebrate(from, true);
            celebrate(to, true);
        } else {
            if (of(from.getUniqueId()) != null || of(to.getUniqueId()) != null) {
                plugin.msg(to, "&7이미 짝이 있어서 이뤄지지 않았어요.");
                return;
            }
            Couple c = new Couple(from.getUniqueId(), to.getUniqueId(), from.getName(), to.getName(), System.currentTimeMillis());
            byMember.put(c.a, c);
            byMember.put(c.b, c);
            save();
            Bukkit.getServer().sendMessage(Text.c("&d[커플] &f" + from.getName() + " &c♥ &f" + to.getName() + " &d님이 커플이 됐어요!"));
            celebrate(from, false);
            celebrate(to, false);
        }
        ItemStack keep = keepsake(r.wedding, from.getName(), to.getName());
        for (Player pl : List.of(from, to)) {
            pl.getInventory().addItem(keep.clone()).values().forEach(x -> pl.getWorld().dropItemNaturally(pl.getLocation(), x));
        }
    }

    private void celebrate(Player p, boolean wedding) {
        Location l = p.getLocation();
        p.getWorld().spawnParticle(Particle.HEART, l.clone().add(0, 1.5, 0), wedding ? 30 : 15, 0.8, 0.8, 0.8, 0);
        p.playSound(l, Sound.ENTITY_PLAYER_LEVELUP, 0.7f, 1.5f);
        if (wedding) {
            Firework fw = p.getWorld().spawn(l.clone().add(0, 1, 0), Firework.class);
            FireworkMeta fm = fw.getFireworkMeta();
            fm.addEffect(FireworkEffect.builder().with(FireworkEffect.Type.BALL_LARGE)
                    .withColor(Color.fromRGB(0xFF7AB6), Color.WHITE).withFade(Color.fromRGB(0xFFD1E6)).withFlicker().build());
            fm.setPower(1);
            fw.setFireworkMeta(fm);
            fw.setSilent(false);
            fw.getPersistentDataContainer().set(new NamespacedKey(plugin, "no_damage"), PersistentDataType.BYTE, (byte) 1);
        }
        p.showTitle(net.kyori.adventure.title.Title.title(Text.c(wedding ? "&d&l결혼 축하해요! 💍" : "&d&l커플 성공! ♥"), Text.c("&f" + otherName(p))));
    }

    private String otherName(Player p) {
        Couple c = of(p.getUniqueId());
        return c == null ? "" : c.otherName(p.getUniqueId());
    }

    @EventHandler(ignoreCancelled = true)
    public void onFireworkHurt(org.bukkit.event.entity.EntityDamageByEntityEvent e) {
        if (e.getDamager() instanceof Firework f && f.getPersistentDataContainer().has(new NamespacedKey(plugin, "no_damage"), PersistentDataType.BYTE))
            e.setCancelled(true);
    }

    // ------------------------------------------------------------------ 받기 창

    private final class Ask implements InventoryHolder, StationMenu {
        private final Player viewer;
        private final Inventory inv;

        Ask(Player viewer, String from, boolean wedding) {
            this.viewer = viewer;
            this.inv = Bukkit.createInventory(this, 27, Text.c(wedding ? "&8💍 청혼을 받을까요?" : "&8♥ 고백을 받을까요?"));
            ItemStack bg = Text.item(Material.PINK_STAINED_GLASS_PANE, " ", List.of());
            for (int i = 0; i < 27; i++) inv.setItem(i, bg);
            ItemStack head = new ItemStack(Material.PLAYER_HEAD);
            SkullMeta sm = (SkullMeta) head.getItemMeta();
            OfflinePlayer op = Bukkit.getOfflinePlayer(from);
            sm.setOwningPlayer(op);
            sm.displayName(Text.c("&d" + from));
            sm.lore(Text.lines(List.of(wedding ? "&f저랑 결혼해 줄래요? 💍" : "&f저랑 사귈래요? ♥", "&760초 안에 골라 주세요.")));
            head.setItemMeta(sm);
            inv.setItem(13, head);
            inv.setItem(11, Text.item(Material.LIME_WOOL, "&a&l받기", List.of(wedding ? "&7결혼해요!" : "&7커플이 돼요!")));
            inv.setItem(15, Text.item(Material.RED_WOOL, "&c&l거절", List.of("&7정중하게 거절해요.")));
        }

        @Override
        public Inventory getInventory() { return inv; }

        void open() {
            viewer.openInventory(inv);
        }

        @Override
        public void click(Player p, int slot, ClickType click) {
            if (slot != 11 && slot != 15) return;
            p.closeInventory();
            answer(p, slot == 11);
        }
    }

    // ------------------------------------------------------------------ 하트 뿅뿅

    public void tick() {
        Set<Couple> done = new HashSet<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            Couple c = of(p.getUniqueId());
            if (c == null || !done.add(c)) continue;
            Player o = Bukkit.getPlayer(c.other(p.getUniqueId()));
            if (o == null || !o.getWorld().equals(p.getWorld())) continue;
            if (o.getLocation().distanceSquared(p.getLocation()) > 6 * 6) continue;
            if (p.getGameMode() == GameMode.SPECTATOR || o.getGameMode() == GameMode.SPECTATOR) continue;
            if (p.isInvisible() || o.isInvisible()) continue;
            int n = c.married ? 2 : 1;
            for (Player x : List.of(p, o)) {
                x.getWorld().spawnParticle(Particle.HEART, x.getLocation().add(0, 2.2, 0), n, 0.35, 0.15, 0.35, 0);
            }
            if (c.married) {
                Location mid = p.getLocation().add(o.getLocation()).multiply(0.5).add(0, 1.4, 0);
                p.getWorld().spawnParticle(Particle.CHERRY_LEAVES, mid, 3, 0.6, 0.4, 0.6, 0);
            }
        }
        long now = System.currentTimeMillis();
        requests.values().removeIf(r -> r.until < now);
    }

    // ------------------------------------------------------------------ 명령어

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (command.getName().equals("커플관리")) {
            if (!sender.hasPermission("chplay.admin")) return true;
            if (args.length >= 2 && args[0].equals("해제")) {
                OfflinePlayer op = Bukkit.getOfflinePlayer(args[1]);
                Couple c = of(op.getUniqueId());
                if (c == null) plugin.msg(sender, "&7짝이 없어요.");
                else {
                    split(c);
                    plugin.msg(sender, "&a" + c.aName + " ♥ " + c.bName + " 관계를 해제했어요.");
                }
            } else if (args.length >= 2 && args[0].equals("반지")) {
                Player to = Bukkit.getPlayerExact(args[1]);
                String kind = args.length >= 3 && args[2].equals("약혼") ? "wedding" : "couple";
                if (to != null) to.getInventory().addItem(ring(kind));
            } else plugin.msg(sender, "&7/커플관리 해제 <닉> · /커플관리 반지 <닉> [커플|약혼]");
            return true;
        }
        if (!(sender instanceof Player p)) return true;
        String sub = args.length == 0 ? "" : args[0];
        switch (sub) {
            case "수락" -> answer(p, true);
            case "거절" -> answer(p, false);
            case "헤어지기", "이혼" -> {
                Couple c = of(p.getUniqueId());
                if (c == null) {
                    plugin.msg(p, "&7짝이 없어요.");
                    return true;
                }
                Long armed = breakArmed.get(p.getUniqueId());
                if (armed == null || armed < System.currentTimeMillis()) {
                    breakArmed.put(p.getUniqueId(), System.currentTimeMillis() + 10_000);
                    plugin.msg(p, "&c정말 " + (c.married ? "이혼" : "헤어지기") + "할까요? &710초 안에 한 번 더 입력하면 돼요. &8(" + "/커플 " + sub + ")");
                    return true;
                }
                breakArmed.remove(p.getUniqueId());
                split(c);
                plugin.msg(p, "&7" + c.otherName(p.getUniqueId()) + " 님과 " + (c.married ? "이혼했어요." : "헤어졌어요."));
                Player o = Bukkit.getPlayer(c.other(p.getUniqueId()));
                if (o != null) plugin.msg(o, "&7" + p.getName() + " 님과 " + (c.married ? "이혼했어요." : "헤어졌어요."));
            }
            case "이동" -> {
                Couple c = of(p.getUniqueId());
                if (c == null || !c.married) {
                    plugin.msg(p, "&7결혼한 사이만 서로에게 갈 수 있어요.");
                    return true;
                }
                Player o = Bukkit.getPlayer(c.other(p.getUniqueId()));
                if (o == null) {
                    plugin.msg(p, "&7" + c.otherName(p.getUniqueId()) + " 님이 접속해 있지 않아요.");
                    return true;
                }
                long cd = tpCool.getOrDefault(p.getUniqueId(), 0L) - System.currentTimeMillis();
                if (cd > 0) {
                    plugin.msg(p, "&7조금 뒤에 다시 갈 수 있어요. &8(" + Text.time(cd / 1000 + 1) + ")");
                    return true;
                }
                tpCool.put(p.getUniqueId(), System.currentTimeMillis() + 5 * 60_000L);
                p.teleport(o.getLocation());
                plugin.msg(p, "&d" + o.getName() + " &f님 곁으로 왔어요. ♥");
                plugin.msg(o, "&d" + p.getName() + " &f님이 곁으로 왔어요. ♥");
            }
            default -> {
                Couple c = of(p.getUniqueId());
                if (c == null) {
                    plugin.msg(p, "&7아직 짝이 없어요. &8(커플링을 들고 좋아하는 사람을 우클릭해 보세요)");
                    return true;
                }
                Player o = Bukkit.getPlayer(c.other(p.getUniqueId()));
                plugin.msg(p, (c.married ? "&d&l💍 결혼 " : "&d♥ 커플 ") + "&f" + c.otherName(p.getUniqueId())
                        + (o != null ? " &a(접속 중)" : " &8(오프라인)") + " &7· &dD+" + c.days());
                plugin.msg(p, "&7/커플 헤어지기" + (c.married ? " &8· &7/커플 이동 (5분마다)" : " &8· 약혼반지(연구 10레벨)로 청혼할 수 있어요"));
            }
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            if (command.getName().equals("커플관리")) out.addAll(List.of("해제", "반지"));
            else out.addAll(List.of("수락", "거절", "헤어지기", "이동"));
        } else if (args.length == 2) Bukkit.getOnlinePlayers().forEach(p -> out.add(p.getName()));
        String last = args.length == 0 ? "" : args[args.length - 1];
        out.removeIf(s -> !s.startsWith(last));
        return out;
    }

    private void split(Couple c) {
        byMember.remove(c.a);
        byMember.remove(c.b);
        save();
    }

    // ------------------------------------------------------------------ 저장

    public void load() {
        byMember.clear();
        YamlConfiguration y = YamlConfiguration.loadConfiguration(new File(plugin.getDataFolder(), "couples.yml"));
        ConfigurationSection root = y.getConfigurationSection("couples");
        if (root == null) return;
        for (String k : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(k);
            if (s == null) continue;
            try {
                Couple c = new Couple(UUID.fromString(s.getString("a", "")), UUID.fromString(s.getString("b", "")),
                        s.getString("a-name", "?"), s.getString("b-name", "?"), s.getLong("since"));
                c.married = s.getBoolean("married", false);
                c.weddingAt = s.getLong("wedding", 0);
                byMember.put(c.a, c);
                byMember.put(c.b, c);
            } catch (IllegalArgumentException ignored) {
            }
        }
    }

    public void save() {
        YamlConfiguration y = new YamlConfiguration();
        int n = 0;
        for (Couple c : new LinkedHashSet<>(byMember.values())) {
            String b = "couples." + (n++) + ".";
            y.set(b + "a", c.a.toString());
            y.set(b + "b", c.b.toString());
            y.set(b + "a-name", c.aName);
            y.set(b + "b-name", c.bName);
            y.set(b + "since", c.since);
            y.set(b + "married", c.married);
            if (c.married) y.set(b + "wedding", c.weddingAt);
        }
        try {
            plugin.getDataFolder().mkdirs();
            y.save(new File(plugin.getDataFolder(), "couples.yml"));
        } catch (IOException e) {
            plugin.getLogger().warning("couples.yml 저장 실패: " + e.getMessage());
        }
    }
}
