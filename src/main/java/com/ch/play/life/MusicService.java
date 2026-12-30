package com.ch.play.life;

import com.ch.play.CHPlay;
import com.ch.play.Text;
import com.ch.play.station.Materials;
import org.bukkit.*;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BookMeta;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;

import java.util.*;

/**
 * 악기 · 악보 · 합주
 * 원작: BlankInMusic (ksw26141, https://github.com/ksw26141/BlankInMusic) 을 고쳐 만들었어요.
 *
 *  - 악기를 들고 우클릭 → 연주. 고개 위아래로 음 높이(15칸), 웅크리면 반음 올림(♯)
 *  - 악보: 책과 깃펜에 "음 틱 음 틱 ..." (원작 양식). 왼손에 악보, 오른손에 악기 → /악보연주
 *      예) 4 8 4 8 8 8 8 8 9 8 9 8 8 16   · 4# = 반음 올림 · 4b = 반음 내림 · 4+8+11 = 화음 · - = 쉼표 · // 뒤는 무시
 *  - /지휘자 <이름>: 그 사람이 /악보연주 하면 나도 같이 시작 (합주)
 *  - 근처에서 2명 이상이 같이 연주하면 듣는 사람 모두 회복 · 행운 (3명+ 서두름)
 *  - /연주차단: 남의 악기 소리 안 듣기
 */
public final class MusicService implements Listener, TabExecutor {

    /** 악기 */
    public record Inst(String id, String name, String sound, boolean drum, String desc) {}

    public static final Inst[] ALL = {
            new Inst("inst_guitar", "통기타", "block.note_block.guitar", false, "따뜻한 나무 소리"),
            new Inst("inst_elecguitar", "일렉기타", "chmusic:elecguitar", false, "찌릿찌릿 신나는 소리"),
            new Inst("inst_piano", "피아노", "chmusic:piano", false, "맑고 부드러운 건반 소리"),
            new Inst("inst_violin", "바이올린", "chmusic:violin", false, "길게 울리는 현 소리"),
            new Inst("inst_handbell", "핸드벨", "block.note_block.bell", false, "딸랑딸랑 맑은 종소리"),
            new Inst("inst_flute", "플루트", "block.note_block.flute", false, "바람 같은 피리 소리"),
            new Inst("inst_launchpad", "런치패드", "block.note_block.bit", false, "뿅뿅 전자 소리"),
            new Inst("inst_drum", "드럼", null, true, "둥 · 탁 · 칙 (아래 · 가운데 · 위)"),
    };

    private static final String[][] NAMES = {
            {"F♯ 파♯", "G 솔", "A 라", "B 시", "C 도", "D 레", "E 미", "F 파", "G 솔", "A 라", "B 시", "C 도", "D 레", "E 미", "F 파"},
            {"F♯ 파♯", "G♯ 솔♯", "A♯ 라♯", "B♯ 시♯", "C♯ 도♯", "D♯ 레♯", "E♯ 미♯", "F♯ 파♯", "G♯ 솔♯", "A♯ 라♯", "B♯ 시♯", "C♯ 도♯", "D♯ 레♯", "E♯ 미♯", "F♯ 파♯"},
            {"F♯ 파♯", "G♭ 솔♭", "A♭ 라♭", "B♭ 시♭", "C♭ 도♭", "D♭ 레♭", "E♭ 미♭", "F♭ 파♭", "G♭ 솔♭", "A♭ 라♭", "B♭ 시♭", "C♭ 도♭", "D♭ 레♭", "E♭ 미♭", "F♭ 파♭"}};
    private static final float[][] PITCH = {
            {0.5f, 0.529732f, 0.594604f, 0.667420f, 0.707107f, 0.793701f, 0.890899f, 0.943874f, 1.059463f, 1.189207f, 1.334840f, 1.414214f, 1.587401f, 1.781797f, 1.887749f},
            {0.5f, 0.561231f, 0.629961f, 0.707107f, 0.749154f, 0.840896f, 0.943874f, 1f, 1.122462f, 1.259921f, 1.414214f, 1.498307f, 1.681793f, 1.887749f, 2f},
            {0.5f, 0.5f, 0.561231f, 0.629961f, 0.667420f, 0.749154f, 0.840896f, 0.890899f, 1f, 1.122462f, 1.259921f, 1.334840f, 1.498307f, 1.681793f, 1.781797f}};

    private final CHPlay plugin;
    private final Set<UUID> muted = new HashSet<>();
    private final Map<UUID, Long> lastPlay = new HashMap<>();
    private final Map<UUID, BukkitTask> playing = new HashMap<>();
    /** 나 → 지휘자 */
    private final Map<UUID, UUID> follow = new HashMap<>();
    private final Map<UUID, Integer> ensembleSec = new HashMap<>();
    private final Map<UUID, Integer> notes = new HashMap<>();
    private final BukkitTask task;

    public MusicService(CHPlay plugin) {
        this.plugin = plugin;
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 40L, 40L);
    }

    public void shutdown() {
        task.cancel();
        playing.values().forEach(BukkitTask::cancel);
        playing.clear();
    }

    /** 마지막으로 소리를 낸 시각 (없으면 0) */
    public long lastPlayed(UUID id) {
        return lastPlay.getOrDefault(id, 0L);
    }

    /** 이 아이템이 악기인지 */
    public static boolean isInstrument(ItemStack it) {
        return inst(it) != null;
    }

    static Inst inst(ItemStack it) {
        String id = Materials.idOf(it);
        if (id == null) return null;
        for (Inst i : ALL) if (i.id.equals(id)) return i;
        return null;
    }

    static Inst byName(String s) {
        for (Inst i : ALL) if (i.id.equals(s) || i.id.equals("inst_" + s) || i.name.equals(s)) return i;
        return null;
    }

    public static ItemStack item(Inst i) {
        return Materials.make(Material.KNOWLEDGE_BOOK, i.id, "&b♪ &f" + i.name, List.of(
                "&7" + i.desc,
                "",
                "&e우클릭 &7연주 · &e고개 위아래 &7음 높이",
                "&e웅크리고 우클릭 &7반음 올림(♯)",
                "&7왼손에 악보(책) + &e/악보연주",
                "&8원작 BlankInMusic · ksw26141"), 1);
    }

    // ------------------------------------------------------------------ 소리 내기

    /** level 0~14, semi 0 보통 · 1 ♯ · 2 ♭. 연주했으면 true */
    private boolean play(Player p, Inst i, int level, int semi) {
        level = Math.max(0, Math.min(14, level));
        semi = Math.max(0, Math.min(2, semi));
        Location at = p.getLocation().add(0, 1, 0);
        at.add(at.getDirection().multiply(0.8));
        String sound;
        float pitch;
        String label;
        if (i.drum) {
            int zone = level / 5;
            sound = zone == 0 ? "block.note_block.basedrum" : zone == 1 ? "block.note_block.snare" : "block.note_block.hat";
            pitch = 0.8f + (level % 5) * 0.1f;
            label = zone == 0 ? "둥" : zone == 1 ? "탁" : "칙";
        } else {
            sound = i.sound;
            pitch = PITCH[semi][level];
            label = level + " &b" + NAMES[semi][level];
        }
        float vol = (float) plugin.getConfig().getDouble("music.volume", 1.0);
        for (Player o : p.getWorld().getPlayers()) {
            if (o.getLocation().distanceSquared(at) > 48 * 48) continue;
            if (o != p && muted.contains(o.getUniqueId())) continue;
            o.playSound(at, sound, SoundCategory.RECORDS, vol, pitch);
        }
        p.getWorld().spawnParticle(Particle.NOTE, p.getLocation().add(0, 2.3, 0), 0, level / 24.0, 0, 0, 1);
        p.sendActionBar(Text.c("&b♪ &f" + i.name + " &7· &e" + label));
        lastPlay.put(p.getUniqueId(), System.currentTimeMillis());
        int n = notes.merge(p.getUniqueId(), 1, Integer::sum);
        if (n >= 20) {
            notes.put(p.getUniqueId(), 0);
            if (plugin.achievements() != null) plugin.achievements().add(p, "note", 20);
        }
        return true;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onUse(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) return;
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Inst i = inst(e.getItem());
        if (i == null) return;
        e.setCancelled(true);
        Player p = e.getPlayer();
        if (playing.containsKey(p.getUniqueId())) return;
        int level = (int) ((-p.getLocation().getPitch() + 90) / 12.857143);
        play(p, i, level, p.isSneaking() ? 1 : 0);
    }

    // ------------------------------------------------------------------ 합주 (2초마다)

    private void tick() {
        long now = System.currentTimeMillis();
        List<Player> active = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            Long t = lastPlay.get(p.getUniqueId());
            if (t != null && now - t < 3000) active.add(p);
        }
        Set<Player> buffed = new HashSet<>();
        for (Player p : active) {
            List<Player> band = new ArrayList<>();
            for (Player o : active)
                if (o.getWorld() == p.getWorld() && o.getLocation().distanceSquared(p.getLocation()) <= 100) band.add(o);
            if (band.size() < 2) continue;
            int n = band.size();
            for (Player l : p.getWorld().getPlayers()) {
                if (l.getLocation().distanceSquared(p.getLocation()) > 144 || !buffed.add(l)) continue;
                l.addPotionEffect(new PotionEffect(PotionEffectType.REGENERATION, 100, 0, true, false, true));
                l.addPotionEffect(new PotionEffect(PotionEffectType.LUCK, 100, 0, true, false, true));
                if (n >= 3) l.addPotionEffect(new PotionEffect(PotionEffectType.HASTE, 100, 0, true, false, true));
                if (!band.contains(l)) l.sendActionBar(Text.c("&d♫ 합주가 들려요 &7· 마음이 편안해져요"));
            }
            int s = ensembleSec.merge(p.getUniqueId(), 2, Integer::sum);
            if (s >= 60) {
                ensembleSec.put(p.getUniqueId(), s - 60);
                if (plugin.achievements() != null) plugin.achievements().add(p, "ensemble", 1);
            }
            p.getWorld().spawnParticle(Particle.NOTE, p.getLocation().add(0, 2.6, 0), 2, 0.6, 0.3, 0.6, 1);
        }
    }

    // ------------------------------------------------------------------ 악보

    /** 책 → 토큰 (원작 양식: 음 틱 음 틱 ...) */
    private static List<String> parse(ItemStack book) {
        if (book == null || !(book.getItemMeta() instanceof BookMeta bm)) return null;
        List<String> out = new ArrayList<>();
        for (net.kyori.adventure.text.Component c : bm.pages()) {
            String page = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(c);
            for (String line : page.split("\n")) {
                int cm = line.indexOf("//");
                if (cm >= 0) line = line.substring(0, cm);
                if (line.trim().startsWith("[")) continue;
                for (String w : line.trim().split("\\s+")) if (!w.isBlank()) out.add(w);
            }
        }
        return out;
    }

    private boolean playToken(Player p, Inst i, String tok) {
        for (String part : tok.split("\\+")) {
            if (part.isEmpty() || part.startsWith("-")) continue;
            int semi = 0;
            StringBuilder num = new StringBuilder();
            for (char ch : part.toCharArray()) {
                if (ch == '#') semi = 1;
                else if (ch == 'b') semi = 2;
                else if (Character.isDigit(ch)) num.append(ch);
            }
            if (num.length() == 0) continue;
            play(p, i, Integer.parseInt(num.toString()), semi);
        }
        return true;
    }

    private void startSheet(Player p, boolean lead) {
        ItemStack book = p.getInventory().getItemInOffHand();
        List<String> sheet = parse(book);
        if (sheet == null || sheet.isEmpty()) {
            plugin.msg(p, "&c왼손에 악보(책)를 들어주세요.");
            return;
        }
        if (inst(p.getInventory().getItemInMainHand()) == null) {
            plugin.msg(p, "&c오른손에 악기를 들어주세요.");
            return;
        }
        stop(p);
        int[] idx = {0};
        int[] wait = {0};
        BukkitTask t = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (!p.isOnline()) {
                stop(p);
                return;
            }
            if (wait[0] > 0) {
                wait[0]--;
                return;
            }
            Inst i = inst(p.getInventory().getItemInMainHand());
            if (i == null) {
                plugin.msg(p, "&c악기를 놓쳐서 연주를 멈췄어요.");
                stop(p);
                return;
            }
            if (idx[0] >= sheet.size()) {
                plugin.msg(p, "&a♪ 연주 끝! 짝짝짝");
                stop(p);
                return;
            }
            try {
                playToken(p, i, sheet.get(idx[0]));
                wait[0] = idx[0] + 1 < sheet.size() ? Math.max(0, Integer.parseInt(sheet.get(idx[0] + 1).replaceAll("[^0-9]", "")) - 1) : 0;
            } catch (NumberFormatException ex) {
                plugin.msg(p, "&c악보 " + (idx[0] + 1) + "번째 칸이 이상해요: &f" + sheet.get(Math.min(idx[0] + 1, sheet.size() - 1)));
                stop(p);
                return;
            }
            idx[0] += 2;
        }, 1L, 1L);
        playing.put(p.getUniqueId(), t);
        plugin.msg(p, "&a♪ 악보 연주를 시작해요. &7(/악보정지)");
        if (lead) for (Map.Entry<UUID, UUID> f : follow.entrySet()) {
            if (!f.getValue().equals(p.getUniqueId())) continue;
            Player m = Bukkit.getPlayer(f.getKey());
            if (m != null && m.getWorld() == p.getWorld() && m.getLocation().distanceSquared(p.getLocation()) < 64 * 64) startSheet(m, false);
        }
    }

    private void stop(Player p) {
        BukkitTask t = playing.remove(p.getUniqueId());
        if (t != null) t.cancel();
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        stop(e.getPlayer());
        lastPlay.remove(id);
        follow.remove(id);
        ensembleSec.remove(id);
        notes.remove(id);
    }

    public static ItemStack sample() {
        ItemStack b = new ItemStack(Material.WRITTEN_BOOK);
        BookMeta m = (BookMeta) b.getItemMeta();
        m.setTitle("반짝반짝 작은별");
        m.setAuthor("치킨월드");
        m.addPages(
                net.kyori.adventure.text.Component.text("[반짝반짝 작은별]\n4 8 4 8 8 8 8 8\n9 8 9 8 8 16\n7 8 7 8 6 8 6 8\n5 8 5 8 4 16\n// 음 틱 음 틱...\n// 4# 반음올림\n// 4+8 화음"),
                net.kyori.adventure.text.Component.text("8 8 8 8 7 8 7 8\n6 8 6 8 5 16\n8 8 8 8 7 8 7 8\n6 8 6 8 5 16\n4 8 4 8 8 8 8 8\n9 8 9 8 8 16\n7 8 7 8 6 8 6 8\n5 8 5 8 4 20"));
        b.setItemMeta(m);
        return b;
    }

    // ------------------------------------------------------------------ 명령어

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        String c = cmd.getName();
        if (c.equals("악기")) {
            if (!s.hasPermission("chplay.admin")) {
                plugin.msg(s, "&c권한이 없어요.");
                return true;
            }
            if (a.length == 0) {
                StringJoiner j = new StringJoiner("&7, &f");
                for (Inst i : ALL) j.add(i.name);
                plugin.msg(s, "&7/악기 <이름|전체|악보> [플레이어] &8· &f" + j);
                return true;
            }
            Player to = a.length >= 2 ? Bukkit.getPlayer(a[1]) : s instanceof Player p ? p : null;
            if (to == null) {
                plugin.msg(s, "&c받을 플레이어가 없어요.");
                return true;
            }
            List<ItemStack> give = new ArrayList<>();
            if (a[0].equals("전체")) for (Inst i : ALL) give.add(item(i));
            else if (a[0].equals("악보")) give.add(sample());
            else {
                Inst i = byName(a[0]);
                if (i == null) {
                    plugin.msg(s, "&c그런 악기가 없어요: " + a[0]);
                    return true;
                }
                give.add(item(i));
            }
            for (ItemStack it : give)
                to.getInventory().addItem(it).values().forEach(l -> to.getWorld().dropItemNaturally(to.getLocation(), l));
            plugin.msg(s, "&a" + to.getName() + "에게 줬어요.");
            return true;
        }
        if (!(s instanceof Player p)) return true;
        switch (c) {
            case "악보연주" -> startSheet(p, true);
            case "악보정지" -> {
                stop(p);
                plugin.msg(p, "&7연주를 멈췄어요.");
            }
            case "연주차단" -> {
                if (muted.remove(p.getUniqueId())) plugin.msg(p, "&a다른 사람의 악기 소리가 다시 들려요.");
                else {
                    muted.add(p.getUniqueId());
                    plugin.msg(p, "&7다른 사람의 악기 소리를 껐어요. &8(다시 /연주차단)");
                }
            }
            case "지휘자" -> {
                if (a.length == 0) {
                    follow.remove(p.getUniqueId());
                    plugin.msg(p, "&7지휘자를 그만 따라가요.");
                    return true;
                }
                Player lead = Bukkit.getPlayer(a[0]);
                if (lead == null || lead == p) {
                    plugin.msg(p, "&c그 사람을 찾을 수 없어요.");
                    return true;
                }
                follow.put(p.getUniqueId(), lead.getUniqueId());
                plugin.msg(p, "&a" + lead.getName() + "&7님이 /악보연주 하면 같이 시작해요. &8(왼손에 악보, 오른손에 악기)");
                plugin.msg(lead, "&b" + p.getName() + "&7님이 합주에 들어왔어요.");
            }
            default -> {
            }
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        List<String> out = new ArrayList<>();
        if (cmd.getName().equals("악기") && a.length == 1) {
            out.add("전체");
            out.add("악보");
            for (Inst i : ALL) out.add(i.name);
        } else if ((cmd.getName().equals("악기") && a.length == 2) || (cmd.getName().equals("지휘자") && a.length == 1))
            Bukkit.getOnlinePlayers().forEach(p -> out.add(p.getName()));
        return out;
    }
}
