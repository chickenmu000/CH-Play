package com.ch.play.life;

import com.ch.play.CHPlay;
import com.ch.play.Text;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * 안내 간판 (관리자): 맵에 떠 있는 글씨.
 *  - 글 안의 {지점} 은 보는 사람마다 그 지점까지 거리로 바뀌어요 (사람마다 따로 보이는 글씨)
 *  - 글씨는 저장되지 않는 엔티티라 재시작 · 청크 다시 불러오기에도 겹치지 않아요 (signs.yml 로 다시 만들어요)
 */
public final class SignService implements TabExecutor, Listener {

    /** 거리 간판을 사람마다 보여 주는 거리 (블록) */
    private static final double RANGE = 96;

    private static final class Sign {
        String id, world, text = "";
        double x, y, z;
        float yaw;
        boolean fixed;
        float scale = 1.5f;
        String bg = "반투명";
        boolean shadow = true;
        TextDisplay shared;
        final Map<UUID, TextDisplay> per = new HashMap<>();
        final Map<UUID, String> last = new HashMap<>();
    }

    private final CHPlay plugin;
    private final File file;
    private final NamespacedKey tag;
    private final Map<String, Sign> signs = new LinkedHashMap<>();
    private final Map<String, Location> points = new LinkedHashMap<>();
    private BukkitTask task;

    public SignService(CHPlay plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "signs.yml");
        this.tag = new NamespacedKey(plugin, "sign");
    }

    // ------------------------------------------------------------------ 저장

    public void load() {
        signs.clear();
        points.clear();
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection s = y.getConfigurationSection("signs");
        if (s != null) for (String id : s.getKeys(false)) {
            ConfigurationSection c = s.getConfigurationSection(id);
            if (c == null) continue;
            Sign g = new Sign();
            g.id = id;
            g.world = c.getString("world", "world");
            g.x = c.getDouble("x");
            g.y = c.getDouble("y");
            g.z = c.getDouble("z");
            g.yaw = (float) c.getDouble("yaw");
            g.text = c.getString("text", "");
            g.fixed = c.getBoolean("fixed", false);
            g.scale = (float) Math.max(0.3, Math.min(8, c.getDouble("scale", 1.5)));
            g.bg = c.getString("background", "반투명");
            g.shadow = c.getBoolean("shadow", true);
            signs.put(id, g);
        }
        ConfigurationSection p = y.getConfigurationSection("points");
        if (p != null) for (String n : p.getKeys(false)) {
            ConfigurationSection c = p.getConfigurationSection(n);
            if (c == null) continue;
            World w = Bukkit.getWorld(c.getString("world", "world"));
            // 월드가 아직 안 불러와졌어도 이름은 기억 (거리는 ? 로)
            points.put(n, new Location(w, c.getDouble("x"), c.getDouble("y"), c.getDouble("z")));
            if (w == null) pendingWorld.put(n, c.getString("world", "world"));
        }
    }

    private final Map<String, String> pendingWorld = new HashMap<>();

    private void save() {
        YamlConfiguration y = new YamlConfiguration();
        for (Sign g : signs.values()) {
            String b = "signs." + g.id + ".";
            y.set(b + "world", g.world);
            y.set(b + "x", g.x);
            y.set(b + "y", g.y);
            y.set(b + "z", g.z);
            y.set(b + "yaw", (double) g.yaw);
            y.set(b + "text", g.text);
            y.set(b + "fixed", g.fixed);
            y.set(b + "scale", (double) g.scale);
            y.set(b + "background", g.bg);
            y.set(b + "shadow", g.shadow);
        }
        for (Map.Entry<String, Location> e : points.entrySet()) {
            String b = "points." + e.getKey() + ".";
            Location l = e.getValue();
            y.set(b + "world", l.getWorld() != null ? l.getWorld().getName() : pendingWorld.getOrDefault(e.getKey(), "world"));
            y.set(b + "x", l.getX());
            y.set(b + "y", l.getY());
            y.set(b + "z", l.getZ());
        }
        try {
            y.save(file);
        } catch (IOException ex) {
            plugin.getLogger().warning("[간판] 저장 실패: " + ex.getMessage());
        }
    }

    // ------------------------------------------------------------------ 표시

    public void start() {
        // 예전에 남은 간판 글씨 정리 (저장 안 되는 엔티티라 보통 없지만 혹시 몰라서)
        for (World w : Bukkit.getWorlds()) {
            for (TextDisplay d : w.getEntitiesByClass(TextDisplay.class)) {
                if (d.getPersistentDataContainer().has(tag, PersistentDataType.STRING)) d.remove();
            }
        }
        task = Bukkit.getScheduler().runTaskTimer(plugin, (Runnable) this::tick, 20L, 10L);
    }

    public void shutdown() {
        if (task != null) task.cancel();
        for (Sign g : signs.values()) clear(g);
    }

    private void clear(Sign g) {
        if (g.shared != null) g.shared.remove();
        g.shared = null;
        for (TextDisplay d : g.per.values()) d.remove();
        g.per.clear();
        g.last.clear();
    }

    private Location loc(Sign g) {
        World w = Bukkit.getWorld(g.world);
        return w == null ? null : new Location(w, g.x, g.y, g.z, g.yaw, 0);
    }

    private void tick() {
        for (Sign g : signs.values()) {
            try {
                tick(g);
            } catch (Throwable t) {
                plugin.getLogger().warning("[간판] " + g.id + " 표시 오류: " + t);
            }
        }
    }

    private void tick(Sign g) {
        Location at = loc(g);
        if (at == null || !at.getWorld().isChunkLoaded(at.getBlockX() >> 4, at.getBlockZ() >> 4)) {
            if (g.shared != null || !g.per.isEmpty()) clear(g);
            return;
        }
        if (!SignText.dynamic(g.text)) {
            if (!g.per.isEmpty()) {
                for (TextDisplay d : g.per.values()) d.remove();
                g.per.clear();
                g.last.clear();
            }
            if (g.shared == null || !g.shared.isValid()) {
                g.shared = spawn(g, at, Text.c(g.text), true);
            }
            return;
        }
        if (g.shared != null) {
            g.shared.remove();
            g.shared = null;
        }
        // 거리 간판: 가까운 사람마다 따로
        double r2 = RANGE * RANGE;
        java.util.Set<UUID> near = new java.util.HashSet<>();
        for (Player p : at.getWorld().getPlayers()) {
            if (p.getLocation().distanceSquared(at) > r2) continue;
            near.add(p.getUniqueId());
            String txt = SignText.render(g.text, n -> distanceTo(p, n));
            TextDisplay d = g.per.get(p.getUniqueId());
            if (d == null || !d.isValid()) {
                TextDisplay nd = spawn(g, at, Text.c(txt), false);
                p.showEntity(plugin, nd);
                g.per.put(p.getUniqueId(), nd);
                g.last.put(p.getUniqueId(), txt);
            } else if (!txt.equals(g.last.get(p.getUniqueId()))) {
                d.text(Text.c(txt));
                g.last.put(p.getUniqueId(), txt);
            }
        }
        for (Iterator<Map.Entry<UUID, TextDisplay>> it = g.per.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<UUID, TextDisplay> e = it.next();
            if (near.contains(e.getKey()) && e.getValue().isValid()) continue;
            e.getValue().remove();
            g.last.remove(e.getKey());
            it.remove();
        }
    }

    private Double distanceTo(Player p, String point) {
        Location l = points.get(point);
        if (l != null && l.getWorld() == null && pendingWorld.containsKey(point)) {
            World w = Bukkit.getWorld(pendingWorld.get(point));
            if (w != null) {
                l.setWorld(w);
                pendingWorld.remove(point);
            }
        }
        if (l == null || l.getWorld() == null || l.getWorld() != p.getWorld()) return -1.0;
        double dx = l.getX() - p.getX(), dz = l.getZ() - p.getZ();
        return Math.sqrt(dx * dx + dz * dz);
    }

    private TextDisplay spawn(Sign g, Location at, net.kyori.adventure.text.Component text, boolean everyone) {
        return at.getWorld().spawn(at, TextDisplay.class, d -> {
            d.setPersistent(false);
            d.setVisibleByDefault(everyone);
            d.getPersistentDataContainer().set(tag, PersistentDataType.STRING, g.id);
            d.text(text);
            d.setBillboard(g.fixed ? Display.Billboard.FIXED : Display.Billboard.CENTER);
            d.setRotation(g.yaw, 0);
            d.setAlignment(TextDisplay.TextAlignment.CENTER);
            d.setLineWidth(400);
            d.setShadowed(g.shadow);
            d.setSeeThrough(false);
            d.setViewRange(4f);
            d.setBrightness(new Display.Brightness(15, 15));
            switch (g.bg) {
                case "없음" -> d.setBackgroundColor(Color.fromARGB(0, 0, 0, 0));
                case "검정" -> d.setBackgroundColor(Color.fromARGB(220, 0, 0, 0));
                default -> d.setBackgroundColor(Color.fromARGB(90, 0, 0, 0));
            }
            d.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(),
                    new Vector3f(g.scale, g.scale, g.scale), new AxisAngle4f()));
        });
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID u = e.getPlayer().getUniqueId();
        for (Sign g : signs.values()) {
            TextDisplay d = g.per.remove(u);
            if (d != null) d.remove();
            g.last.remove(u);
        }
    }

    // ------------------------------------------------------------------ 명령어

    private void msg(CommandSender s, String t) {
        s.sendMessage(Text.c("&6[간판] &f" + t));
    }

    private static String join(String[] a, int from) {
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < a.length; i++) {
            if (i > from) sb.append(' ');
            sb.append(a[i]);
        }
        return sb.toString();
    }

    private void help(CommandSender s) {
        msg(s, "&e/간판 설치 <ID> <글> &7- 내 자리에 간판 (줄바꿈 \\n, 색 &e&&e코드)");
        msg(s, "&e/간판 수정 <ID> <글> &7· &e이동 <ID> &7· &e삭제 <ID> &7· &e목록 &7· &e근처");
        msg(s, "&e/간판 고정 <ID> &7- 바라보는 나를 향해 고정 / 다시 하면 항상 나를 봐요");
        msg(s, "&e/간판 크기 <ID> <0.3~8> &7· &e높이 <ID> <+/-값> &7· &e배경 <ID> 없음|검정|반투명 &7· &e그림자 <ID>");
        msg(s, "&e/간판 지점 설정|삭제|목록 <이름> &7- 글에 {이름} 을 쓰면 거리로 보여요");
    }

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (!s.hasPermission("chplay.admin")) {
            msg(s, "&c권한이 없어요.");
            return true;
        }
        if (a.length == 0) {
            help(s);
            return true;
        }
        String sub = a[0];
        if (sub.equals("목록")) {
            if (signs.isEmpty()) msg(s, "&7간판이 없어요.");
            for (Sign g : signs.values()) {
                msg(s, "&e" + g.id + " &7" + g.world + " " + (int) g.x + "," + (int) g.y + "," + (int) g.z
                        + " &f" + Text.plainName(g.text.replace("\n", " / ")));
            }
            return true;
        }
        if (sub.equals("지점")) return point(s, a);
        if (!(s instanceof Player p)) {
            msg(s, "&c게임 안에서 써 주세요.");
            return true;
        }
        if (sub.equals("근처")) {
            Sign best = null;
            double bd = 30 * 30;
            for (Sign g : signs.values()) {
                Location l = loc(g);
                if (l == null || l.getWorld() != p.getWorld()) continue;
                double d = l.distanceSquared(p.getLocation());
                if (d < bd) {
                    bd = d;
                    best = g;
                }
            }
            if (best == null) msg(s, "&730칸 안에 간판이 없어요.");
            else msg(s, "&e" + best.id + " &7(" + Math.round(Math.sqrt(bd)) + "칸) &f" + Text.plainName(best.text.replace("\n", " / ")));
            return true;
        }
        if (a.length < 2) {
            help(s);
            return true;
        }
        String id = a[1];
        if (sub.equals("설치")) {
            if (!SignText.validId(id)) {
                msg(s, "&cID 는 한글 · 영문 · 숫자 · _ - 로 32자까지예요.");
                return true;
            }
            if (signs.containsKey(id)) {
                msg(s, "&c이미 있는 ID 예요. &7(/간판 수정 " + id + " <글>)");
                return true;
            }
            if (a.length < 3) {
                msg(s, "&c글을 적어 주세요.");
                return true;
            }
            Sign g = new Sign();
            g.id = id;
            g.text = SignText.fromCommand(join(a, 2));
            place(g, p);
            signs.put(id, g);
            save();
            msg(s, "&a간판 '" + id + "' 을 설치했어요." + (SignText.dynamic(g.text) ? " &7(거리 표시: " + String.join(", ", SignText.tokens(g.text)) + ")" : ""));
            warnPoints(s, g);
            return true;
        }
        Sign g = signs.get(id);
        if (g == null) {
            msg(s, "&c'" + id + "' 간판이 없어요. &7/간판 목록");
            return true;
        }
        switch (sub) {
            case "수정" -> {
                if (a.length < 3) {
                    msg(s, "&c글을 적어 주세요.");
                    return true;
                }
                g.text = SignText.fromCommand(join(a, 2));
                msg(s, "&a글을 바꿨어요.");
                warnPoints(s, g);
            }
            case "이동" -> {
                place(g, p);
                msg(s, "&a내 자리로 옮겼어요.");
            }
            case "삭제" -> {
                clear(g);
                signs.remove(id);
                save();
                msg(s, "&a'" + id + "' 간판을 지웠어요.");
                return true;
            }
            case "고정" -> {
                g.fixed = !g.fixed;
                // 바라보는 사람 쪽으로 글이 보이게
                g.yaw = p.getLocation().getYaw() + 180f;
                msg(s, g.fixed ? "&a지금 나를 향해 고정했어요." : "&a이제 항상 보는 사람 쪽으로 돌아가요.");
            }
            case "크기" -> {
                Double v = num(a, 2);
                if (v == null || v < 0.3 || v > 8) {
                    msg(s, "&c크기는 0.3 ~ 8 이에요.");
                    return true;
                }
                g.scale = v.floatValue();
                msg(s, "&a크기를 " + v + " 로 바꿨어요.");
            }
            case "높이" -> {
                Double v = num(a, 2);
                if (v == null || Math.abs(v) > 50) {
                    msg(s, "&c예: /간판 높이 " + id + " 1.5  (내리려면 -1)");
                    return true;
                }
                g.y += v;
                msg(s, "&a높이를 " + (v >= 0 ? "+" : "") + v + " 했어요.");
            }
            case "배경" -> {
                String b = a.length > 2 ? a[2] : "";
                if (!b.equals("없음") && !b.equals("검정") && !b.equals("반투명")) {
                    msg(s, "&c배경: 없음 / 검정 / 반투명");
                    return true;
                }
                g.bg = b;
                msg(s, "&a배경을 '" + b + "' 으로 바꿨어요.");
            }
            case "그림자" -> {
                g.shadow = !g.shadow;
                msg(s, "&a글자 그림자 " + (g.shadow ? "켬" : "끔"));
            }
            default -> {
                help(s);
                return true;
            }
        }
        clear(g);
        save();
        return true;
    }

    private void place(Sign g, Player p) {
        Location l = p.getLocation();
        g.world = l.getWorld().getName();
        g.x = l.getX();
        g.y = l.getY() + 1.5;
        g.z = l.getZ();
        g.yaw = l.getYaw() + 180f;
        clear(g);
    }

    private void warnPoints(CommandSender s, Sign g) {
        List<String> miss = new ArrayList<>();
        for (String t : SignText.tokens(g.text)) if (!points.containsKey(t)) miss.add(t);
        if (!miss.isEmpty()) msg(s, "&e없는 지점: &f" + String.join(", ", miss) + " &7(/간판 지점 설정 <이름> 으로 만들면 거리가 보여요, 그 전엔 ?)");
    }

    private static Double num(String[] a, int i) {
        if (a.length <= i) return null;
        try {
            double v = Double.parseDouble(a[i]);
            return Double.isFinite(v) ? v : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private boolean point(CommandSender s, String[] a) {
        String op = a.length > 1 ? a[1] : "목록";
        if (op.equals("목록")) {
            if (points.isEmpty()) msg(s, "&7지점이 없어요. &e/간판 지점 설정 <이름>");
            for (Map.Entry<String, Location> e : points.entrySet()) {
                Location l = e.getValue();
                msg(s, "&e{" + e.getKey() + "} &7" + (l.getWorld() == null ? pendingWorld.getOrDefault(e.getKey(), "?") : l.getWorld().getName())
                        + " " + (int) l.getX() + "," + (int) l.getY() + "," + (int) l.getZ());
            }
            return true;
        }
        if (a.length < 3) {
            msg(s, "&e/간판 지점 설정|삭제 <이름>");
            return true;
        }
        String n = a[2];
        if (!SignText.validId(n)) {
            msg(s, "&c이름은 한글 · 영문 · 숫자 · _ - 로 32자까지예요.");
            return true;
        }
        if (op.equals("설정")) {
            if (!(s instanceof Player p)) {
                msg(s, "&c게임 안에서 써 주세요.");
                return true;
            }
            points.put(n, p.getLocation().clone());
            pendingWorld.remove(n);
            save();
            msg(s, "&a지점 {" + n + "} 을 내 자리로 정했어요. &7글에 {" + n + "} 을 쓰면 거리가 보여요.");
        } else if (op.equals("삭제")) {
            if (points.remove(n) == null) msg(s, "&c그런 지점이 없어요.");
            else {
                pendingWorld.remove(n);
                save();
                msg(s, "&a지점 {" + n + "} 을 지웠어요.");
            }
        } else msg(s, "&e/간판 지점 설정|삭제|목록 <이름>");
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        List<String> out = new ArrayList<>();
        if (!s.hasPermission("chplay.admin")) return out;
        if (a.length == 1) {
            for (String o : List.of("설치", "수정", "이동", "삭제", "목록", "근처", "고정", "크기", "높이", "배경", "그림자", "지점")) out.add(o);
        } else if (a.length == 2) {
            if (a[0].equals("지점")) out.addAll(List.of("설정", "삭제", "목록"));
            else if (!a[0].equals("설치") && !a[0].equals("목록") && !a[0].equals("근처")) out.addAll(signs.keySet());
        } else if (a.length == 3) {
            if (a[0].equals("지점") && a[1].equals("삭제")) out.addAll(points.keySet());
            else if (a[0].equals("배경")) out.addAll(List.of("없음", "검정", "반투명"));
            else if (a[0].equals("수정")) {
                Sign g = signs.get(a[1]);
                if (g != null) out.add(g.text.replace("\n", "\\n"));
            }
        }
        String cur = a[a.length - 1].toLowerCase(Locale.ROOT);
        out.removeIf(o -> !o.toLowerCase(Locale.ROOT).startsWith(cur));
        return out;
    }

    /** 다른 곳에서 쓸 일 있을 때: 이 엔티티가 간판인지 */
    public boolean isSign(Entity e) {
        return e instanceof TextDisplay && e.getPersistentDataContainer().has(tag, PersistentDataType.STRING);
    }
}
