package com.ch.play.life;

import com.ch.play.CHPlay;
import com.ch.play.Net;
import com.ch.play.Text;
import org.bukkit.*;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.messaging.PluginMessageListener;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.util.*;

/**
 * 포토존
 *  - 관리자가 스폰 곳곳에 포토존을 만들어요 (서 있을 자리 + 바라볼 방향)
 *  - 포토존 위에서 웅크리면 3 · 2 · 1 찰칵! → 클라 모드가 화면을 찍어서(UI 숨김, 앞에서 보는 시점)
 *    서버로 보내고, 그 사진이 지도 아이템(CH-ArtMap)으로 나와요. 액자에 걸 수 있어요.
 *  - 원본 사진은 내 컴퓨터 screenshots 폴더에도 저장돼요
 *  - 친구들이 옆에 서 있으면 단체 사진!
 *
 *  /포토존 생성 <ID> <이름...> (지금 자리 · 바라보는 방향) · 삭제 · 목록 · 이동 · 이름 · 위치
 */
public final class PhotoService implements Listener, TabExecutor, PluginMessageListener {

    public static final String CHANNEL = "chplay:photo";

    static final class Zone {
        final String id;
        String name;
        String world;
        double x, y, z;
        float yaw, pitch;

        Zone(String id) {
            this.id = id;
        }

        Location loc() {
            World w = Bukkit.getWorld(world);
            return w == null ? null : new Location(w, x, y, z, yaw, pitch);
        }
    }

    /** 받는 중인 사진 */
    static final class Shot {
        final Zone zone;
        final int token;
        final byte[] rgb = new byte[128 * 128 * 3];
        final boolean[] got = new boolean[4];
        final long started = System.currentTimeMillis();

        Shot(Zone z, int token) {
            this.zone = z;
            this.token = token;
        }
    }

    private final CHPlay plugin;
    private final File file;
    private final LinkedHashMap<String, Zone> zones = new LinkedHashMap<>();
    private final Map<UUID, Shot> shots = new HashMap<>();
    private final Map<UUID, Long> cooldown = new HashMap<>();
    private final Set<UUID> counting = new HashSet<>();
    private final BukkitTask task;
    private final Random random = new Random();

    public PhotoService(CHPlay plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "photozones.yml");
        load();
        Bukkit.getMessenger().registerIncomingPluginChannel(plugin, CHANNEL, this);
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 40L, 20L);
    }

    public void shutdown() {
        task.cancel();
        Bukkit.getMessenger().unregisterIncomingPluginChannel(plugin, CHANNEL);
    }

    // ------------------------------------------------------------------ 저장

    private void load() {
        zones.clear();
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection s = y.getConfigurationSection("zones");
        if (s == null) return;
        for (String id : s.getKeys(false)) {
            ConfigurationSection c = s.getConfigurationSection(id);
            Zone z = new Zone(id);
            z.name = c.getString("name", id);
            z.world = c.getString("world", "world");
            z.x = c.getDouble("x");
            z.y = c.getDouble("y");
            z.z = c.getDouble("z");
            z.yaw = (float) c.getDouble("yaw");
            z.pitch = (float) c.getDouble("pitch");
            zones.put(id, z);
        }
    }

    private void save() {
        YamlConfiguration y = new YamlConfiguration();
        for (Zone z : zones.values()) {
            String b = "zones." + z.id + ".";
            y.set(b + "name", z.name);
            y.set(b + "world", z.world);
            y.set(b + "x", z.x);
            y.set(b + "y", z.y);
            y.set(b + "z", z.z);
            y.set(b + "yaw", z.yaw);
            y.set(b + "pitch", z.pitch);
        }
        try {
            y.save(file);
        } catch (IOException e) {
            plugin.getLogger().warning("photozones.yml 저장 실패: " + e.getMessage());
        }
    }

    private Zone at(Location l) {
        for (Zone z : zones.values()) {
            if (!z.world.equals(l.getWorld().getName())) continue;
            double dx = z.x - l.getX(), dz = z.z - l.getZ();
            if (dx * dx + dz * dz <= 1.6 * 1.6 && Math.abs(z.y - l.getY()) < 1.5) return z;
        }
        return null;
    }

    // ------------------------------------------------------------------ 표시 (1초마다)

    private void tick() {
        for (Zone z : zones.values()) {
            Location l = z.loc();
            if (l == null || !l.isChunkLoaded()) continue;
            // 바닥에 반짝이 동그라미
            for (int i = 0; i < 6; i++) {
                double a = Math.PI * 2 * i / 6 + (System.currentTimeMillis() % 6000) / 6000.0 * Math.PI * 2;
                l.getWorld().spawnParticle(Particle.END_ROD, l.clone().add(Math.cos(a) * 0.9, 0.1, Math.sin(a) * 0.9), 1, 0, 0, 0, 0);
            }
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (counting.contains(p.getUniqueId())) continue;
            Zone z = at(p.getLocation());
            if (z != null) p.sendActionBar(Text.c("&b📷 " + z.name + " &7· &f웅크리면 찰칵!"));
        }
        long now = System.currentTimeMillis();
        shots.entrySet().removeIf(e -> now - e.getValue().started > 30000);
    }

    // ------------------------------------------------------------------ 찍기

    @EventHandler
    public void onSneak(PlayerToggleSneakEvent e) {
        if (!e.isSneaking()) return;
        Player p = e.getPlayer();
        Zone z = at(p.getLocation());
        if (z == null || counting.contains(p.getUniqueId())) return;
        if (!Net.modded(p)) {
            p.sendActionBar(Text.c("&c사진은 치킨월드 런처(클라 모드)로 접속해야 찍을 수 있어요."));
            return;
        }
        long cd = plugin.getConfig().getLong("photo.cooldown", 20) * 1000L;
        Long last = cooldown.get(p.getUniqueId());
        if (last != null && System.currentTimeMillis() - last < cd && !p.hasPermission("chplay.admin")) {
            p.sendActionBar(Text.c("&7잠시 뒤에 다시 찍을 수 있어요. &8(" + ((cd - (System.currentTimeMillis() - last)) / 1000 + 1) + "초)"));
            return;
        }
        double cost = plugin.getConfig().getDouble("photo.cost", 0);
        if (cost > 0) {
            if (plugin.economy() == null || !plugin.economy().ok() || !plugin.economy().withdraw(p, cost)) {
                p.sendActionBar(Text.c("&c사진 인화비 " + (long) cost + "골드가 필요해요."));
                return;
            }
        }
        cooldown.put(p.getUniqueId(), System.currentTimeMillis());
        counting.add(p.getUniqueId());
        Location stand = z.loc();
        if (stand != null) p.teleport(stand);
        int[] n = {3};
        Bukkit.getScheduler().runTaskTimer(plugin, t -> {
            if (!p.isOnline()) {
                t.cancel();
                counting.remove(p.getUniqueId());
                return;
            }
            if (n[0] > 0) {
                p.showTitle(net.kyori.adventure.title.Title.title(Text.c("&f" + n[0]), Text.c("&b📷 " + z.name + " &7· 웃어요!"),
                        net.kyori.adventure.title.Title.Times.times(java.time.Duration.ZERO, java.time.Duration.ofMillis(900), java.time.Duration.ZERO)));
                p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_HAT, 0.2f, 1.6f);
                n[0]--;
                return;
            }
            t.cancel();
            p.clearTitle();
            int token = random.nextInt(Integer.MAX_VALUE);
            shots.put(p.getUniqueId(), new Shot(z, token));
            Net.send(p, "photo|" + token);
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                counting.remove(p.getUniqueId());
                if (!p.isOnline()) return;
                p.playSound(p.getLocation(), Sound.ITEM_SPYGLASS_USE, 0.2f, 2f);
                p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_SNARE, 0.2f, 2f);
                for (Player o : p.getWorld().getPlayers())
                    if (o.getLocation().distanceSquared(p.getLocation()) < 100)
                        o.spawnParticle(Particle.END_ROD, p.getLocation().add(0, 1.2, 0), 25, 0.5, 0.6, 0.5, 0.08);
            }, 6L);
        }, 0L, 20L);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        shots.remove(e.getPlayer().getUniqueId());
        counting.remove(e.getPlayer().getUniqueId());
    }

    /** 클라 → 서버: [VarInt 길이][int token][byte 조각(0~3)][32줄 x 128 x RGB] */
    @Override
    public void onPluginMessageReceived(String channel, Player p, byte[] msg) {
        if (!CHANNEL.equals(channel)) return;
        Shot s = shots.get(p.getUniqueId());
        if (s == null) return;
        int pos = 0;
        while (pos < msg.length && (msg[pos] & 0x80) != 0) pos++;
        pos++;
        if (msg.length - pos < 5 + 32 * 128 * 3) return;
        int token = ((msg[pos] & 0xFF) << 24) | ((msg[pos + 1] & 0xFF) << 16) | ((msg[pos + 2] & 0xFF) << 8) | (msg[pos + 3] & 0xFF);
        int part = msg[pos + 4];
        if (token != s.token || part < 0 || part > 3 || s.got[part]) return;
        System.arraycopy(msg, pos + 5, s.rgb, part * 32 * 128 * 3, 32 * 128 * 3);
        s.got[part] = true;
        for (boolean g : s.got) if (!g) return;
        shots.remove(p.getUniqueId());
        develop(p, s);
    }

    @SuppressWarnings({"deprecation", "removal"})
    private void develop(Player p, Shot s) {
        byte[] px = new byte[128 * 128];
        for (int i = 0; i < px.length; i++)
            px[i] = org.bukkit.map.MapPalette.matchColor(s.rgb[i * 3] & 0xFF, s.rgb[i * 3 + 1] & 0xFF, s.rgb[i * 3 + 2] & 0xFF);
        Plugin art = Bukkit.getPluginManager().getPlugin("CH-ArtMap");
        if (art == null || !art.isEnabled()) {
            plugin.msg(p, "&c사진을 인화하려면 CH-ArtMap 플러그인이 필요해요.");
            return;
        }
        try {
            String title = s.zone.name + " " + new java.text.SimpleDateFormat("MM.dd HH:mm:ss").format(new Date());
            ItemStack it = (ItemStack) art.getClass().getMethod("photo", World.class, UUID.class, String.class, String.class, byte[].class)
                    .invoke(art, p.getWorld(), p.getUniqueId(), p.getName(), title, px);
            p.getInventory().addItem(it).values().forEach(l -> p.getWorld().dropItemNaturally(p.getLocation(), l));
            p.sendActionBar(Text.c("&b📷 사진이 나왔어요! &7액자에 걸어 보세요"));
            p.playSound(p.getLocation(), Sound.ENTITY_ITEM_PICKUP, 0.2f, 1.4f);
            if (plugin.achievements() != null) plugin.achievements().add(p, "photo", 1);
        } catch (Throwable e) {
            plugin.getLogger().warning("[포토존] 사진 만들기 실패: " + e);
            plugin.msg(p, "&c사진을 만들지 못했어요.");
        }
    }

    // ------------------------------------------------------------------ 명령어

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (!s.hasPermission("chplay.admin")) {
            plugin.msg(s, "&c권한이 없어요.");
            return true;
        }
        if (a.length == 0) {
            plugin.msg(s, "&e/포토존 생성 <ID> <이름> &7· 지금 자리에, 지금 바라보는 쪽이 카메라 방향");
            plugin.msg(s, "&e/포토존 위치 <ID> &7· 지금 자리 · 방향으로 옮기기");
            plugin.msg(s, "&e/포토존 이름 <ID> <이름> · 삭제 <ID> · 목록 · 이동 <ID>");
            plugin.msg(s, "&7팁: 배경을 등지고 서서, 사진에 찍힐 쪽(카메라)을 바라보고 만드세요.");
            return true;
        }
        Player p = s instanceof Player pp ? pp : null;
        if (a[0].equals("목록")) {
            if (zones.isEmpty()) plugin.msg(s, "&7포토존이 없어요.");
            for (Zone z : zones.values()) plugin.msg(s, "&e" + z.id + " &f" + z.name + " &7(" + z.world + " " + (int) z.x + "," + (int) z.y + "," + (int) z.z + ")");
            return true;
        }
        if (a.length < 2) {
            plugin.msg(s, "&cID를 적어 주세요.");
            return true;
        }
        String id = a[1];
        String rest = a.length >= 3 ? String.join(" ", Arrays.copyOfRange(a, 2, a.length)) : "";
        Zone z = zones.get(id);
        switch (a[0]) {
            case "생성" -> {
                if (p == null) return true;
                if (z != null) {
                    plugin.msg(s, "&c이미 있는 ID예요.");
                    return true;
                }
                z = new Zone(id);
                z.name = rest.isEmpty() ? "포토존" : rest;
                place(z, p.getLocation());
                zones.put(id, z);
                save();
                plugin.msg(s, "&a포토존 &f" + z.name + " &a을 만들었어요. 웅크려서 찍어 보세요!");
            }
            case "삭제" -> {
                if (zones.remove(id) == null) plugin.msg(s, "&c그런 포토존이 없어요.");
                else {
                    save();
                    plugin.msg(s, "&7포토존을 지웠어요.");
                }
            }
            case "위치", "이름", "이동" -> {
                if (z == null) {
                    plugin.msg(s, "&c그런 포토존이 없어요: " + id);
                    return true;
                }
                if (a[0].equals("이동")) {
                    if (p != null && z.loc() != null) p.teleport(z.loc());
                    return true;
                }
                if (a[0].equals("위치")) {
                    if (p == null) return true;
                    place(z, p.getLocation());
                } else if (!rest.isEmpty()) z.name = rest;
                save();
                plugin.msg(s, "&a바꿨어요: &f" + z.name);
            }
            default -> plugin.msg(s, "&c모르는 명령이에요. /포토존");
        }
        return true;
    }

    private static void place(Zone z, Location l) {
        z.world = l.getWorld().getName();
        z.x = l.getBlockX() + 0.5;
        z.y = l.getY();
        z.z = l.getBlockZ() + 0.5;
        z.yaw = l.getYaw();
        z.pitch = 0;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        List<String> out = new ArrayList<>();
        if (a.length == 1) out.addAll(List.of("생성", "위치", "이름", "삭제", "목록", "이동"));
        else if (a.length == 2 && !a[0].equals("생성")) out.addAll(zones.keySet());
        return out;
    }
}
