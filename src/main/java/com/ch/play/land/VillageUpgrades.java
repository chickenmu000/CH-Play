package com.ch.play.land;

import com.ch.play.CHPlay;
import com.ch.play.Text;
import com.ch.play.station.Materials;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.*;

/**
 * 마을 업그레이드: 땅 넓히기 · 인원 늘리기 (각각 단계, 돈 + 재료)
 * 꾸미기 해금: 두 업그레이드 단계 합(1단계 빼고)이 정해진 만큼이면 열려요
 *   이름 색 · 입장 글 · 입장 효과 · 시간 고정
 * 업그레이드 · 꾸미기는 '마을 설정' 관리 권한이 있는 직책만. 돈 · 재료는 누른 사람이 내요.
 */
public final class VillageUpgrades {

    public enum Kind {
        SIZE("땅 넓히기"), MEMBERS("인원 늘리기");
        public final String korean;
        Kind(String k) { this.korean = k; }
        public static Kind parse(String s) {
            if (s == null) return null;
            return switch (s.toLowerCase(Locale.ROOT)) {
                case "size", "땅", "크기", "땅넓히기" -> SIZE;
                case "members", "인원", "주민", "인원늘리기" -> MEMBERS;
                default -> null;
            };
        }
    }

    public record Step(int value, long money, LinkedHashMap<String, Integer> items) {}

    /** 이름 색 (코드 → 이름) */
    public static final LinkedHashMap<String, String> COLORS = new LinkedHashMap<>();
    /** 입장 효과 (아이디 → 이름) */
    public static final LinkedHashMap<String, String> EFFECTS = new LinkedHashMap<>();
    /** 시간 고정 (아이디 → 이름) */
    public static final LinkedHashMap<String, String> TIMES = new LinkedHashMap<>();

    static {
        COLORS.put("c", "빨강");
        COLORS.put("6", "주황");
        COLORS.put("e", "노랑");
        COLORS.put("a", "연두");
        COLORS.put("2", "초록");
        COLORS.put("b", "하늘");
        COLORS.put("9", "파랑");
        COLORS.put("d", "분홍");
        COLORS.put("5", "보라");
        COLORS.put("f", "하양");
        EFFECTS.put("heart", "하트");
        EFFECTS.put("star", "별빛");
        EFFECTS.put("petal", "꽃잎");
        EFFECTS.put("note", "음표");
        TIMES.put("day", "낮");
        TIMES.put("sunset", "노을");
        TIMES.put("night", "밤");
    }

    private final CHPlay plugin;
    /** 넓히는 중인 마을 (두 번 누르기 막기) */
    private final Set<Integer> busy = new HashSet<>();

    public VillageUpgrades(CHPlay plugin) {
        this.plugin = plugin;
    }

    // ------------------------------------------------------------------ 설정

    public List<Step> steps(Kind k) {
        String path = k == Kind.SIZE ? "village.upgrades.size" : "village.upgrades.members";
        List<Step> out = new ArrayList<>();
        for (Map<?, ?> m : plugin.getConfig().getMapList(path)) {
            int value = num(m.get("value"));
            long money = (long) num(m.get("money"));
            LinkedHashMap<String, Integer> items = new LinkedHashMap<>();
            if (m.get("items") instanceof Map<?, ?> im)
                for (Map.Entry<?, ?> en : im.entrySet()) items.put(String.valueOf(en.getKey()), num(en.getValue()));
            out.add(new Step(value, money, items));
        }
        if (out.isEmpty()) {
            // 기본값
            if (k == Kind.SIZE) {
                out.add(new Step(100, 0, new LinkedHashMap<>()));
            } else out.add(new Step(5, 0, new LinkedHashMap<>()));
        }
        // 땅 1단계 = 마을 기본 크기 (월드 생성기와 같아야 해요)
        if (k == Kind.SIZE) out.set(0, new Step(Math.max(16, plugin.getConfig().getInt("village.size", 100)), 0, new LinkedHashMap<>()));
        return out;
    }

    private static int num(Object o) {
        if (o instanceof Number n) return n.intValue();
        try {
            return o == null ? 0 : Integer.parseInt(String.valueOf(o).trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    public int unlockAt(String deco) {
        int def = switch (deco) {
            case "color" -> 2;
            case "message" -> 4;
            case "effect" -> 6;
            default -> 8;
        };
        return plugin.getConfig().getInt("village.decorate-unlock." + deco, def);
    }

    // ------------------------------------------------------------------ 단계

    /** 처음 볼 때 지금 크기 · 인원에 맞춰 단계를 정해요 (예전 마을) */
    public void fix(Plot v) {
        boolean changed = false;
        if (v.sizeLv <= 0) {
            List<Step> s = steps(Kind.SIZE);
            int lv = 1;
            for (int i = 0; i < s.size(); i++) if (v.sizeX() >= s.get(i).value()) lv = i + 1;
            v.sizeLv = lv;
            changed = true;
        }
        if (v.memberLv <= 0) {
            List<Step> s = steps(Kind.MEMBERS);
            int people = v.trusted.size() + 1, lv = s.size();
            for (int i = 0; i < s.size(); i++) if (s.get(i).value() >= people) { lv = i + 1; break; }
            v.memberLv = lv;
            changed = true;
        }
        if (changed) plugin.plots().save();
    }

    public int level(Plot v, Kind k) {
        fix(v);
        int max = steps(k).size();
        return Math.max(1, Math.min(max, k == Kind.SIZE ? v.sizeLv : v.memberLv));
    }

    /** 최대 인원 (이장 포함) */
    public int people(Plot v) {
        return steps(Kind.MEMBERS).get(level(v, Kind.MEMBERS) - 1).value();
    }

    /** 다음 단계 (없으면 null) */
    public Step next(Plot v, Kind k) {
        List<Step> s = steps(k);
        int lv = level(v, k);
        return lv < s.size() ? s.get(lv) : null;
    }

    /** 꾸미기 해금에 쓰는 단계 합 */
    public int total(Plot v) {
        return level(v, Kind.SIZE) - 1 + level(v, Kind.MEMBERS) - 1;
    }

    public boolean unlocked(Plot v, String deco) {
        return total(v) >= unlockAt(deco);
    }

    // ------------------------------------------------------------------ 재료

    public static ItemStack itemOf(String id) {
        ItemStack it = Materials.byId(id, 1);
        if (it != null) return it;
        Material m = Material.matchMaterial(id);
        return new ItemStack(m != null && m.isItem() ? m : Material.BARRIER);
    }

    public static String itemName(String id) {
        ItemStack it = itemOf(id);
        if (it.hasItemMeta() && it.getItemMeta().hasDisplayName())
            return net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(it.getItemMeta().displayName());
        return id;
    }

    private static boolean same(ItemStack it, String id) {
        if (it == null || it.getType().isAir()) return false;
        String mid = Materials.idOf(it);
        if (mid != null) return mid.equals(id) || mid.equals(Materials.idOf(Materials.byId(id, 1)));
        if (Materials.byId(id, 1) != null) return false;
        if (com.ch.play.IA.idOf(it) != null) return false;
        Material m = Material.matchMaterial(id);
        return m != null && it.getType() == m && (!it.hasItemMeta() || !it.getItemMeta().hasDisplayName());
    }

    public static int count(Player p, String id) {
        int n = 0;
        for (ItemStack it : p.getInventory().getStorageContents()) if (same(it, id)) n += it.getAmount();
        return n;
    }

    private static void take(Player p, String id, int n) {
        ItemStack[] inv = p.getInventory().getStorageContents();
        for (int i = 0; i < inv.length && n > 0; i++) {
            ItemStack it = inv[i];
            if (!same(it, id)) continue;
            int t = Math.min(n, it.getAmount());
            it.setAmount(it.getAmount() - t);
            n -= t;
            if (it.getAmount() <= 0) inv[i] = null;
        }
        p.getInventory().setStorageContents(inv);
    }

    // ------------------------------------------------------------------ 업그레이드

    /** 성공하면 null, 아니면 이유 */
    public String upgrade(Player p, Plot v, Kind k) {
        if (v == null || !v.village) return "마을이 없어요.";
        if (!v.duty(p.getUniqueId(), VillageRole.Duty.SETTINGS)) return "'마을 설정' 권한이 있어야 업그레이드할 수 있어요.";
        Step st = next(v, k);
        if (st == null) return "이미 마지막 단계예요.";
        if (busy.contains(v.id)) return "땅을 넓히는 중이에요. 잠시만 기다려 주세요.";
        boolean eco = plugin.economy() != null && plugin.economy().ok();
        if (st.money() > 0 && (!eco || plugin.economy().balance(p) < st.money()))
            return "돈이 모자라요. &7(" + Text.money(st.money()) + "원 필요)";
        for (Map.Entry<String, Integer> en : st.items().entrySet())
            if (count(p, en.getKey()) < en.getValue())
                return itemName(en.getKey()) + "이(가) 모자라요. &7(" + count(p, en.getKey()) + "/" + en.getValue() + ")";
        World w = Bukkit.getWorld(v.world);
        int nx1 = 0, nz1 = 0;
        if (k == Kind.SIZE) {
            if (w == null) return "마을 월드를 찾을 수 없어요.";
            int spacing = plugin.getConfig().getInt("village.spacing", 1000);
            if (st.value() > spacing - 32) return "마을 사이 간격이 좁아서 더 넓힐 수 없어요. 관리자에게 알려 주세요.";
            int cx = v.minX + v.sizeX() / 2, cz = v.minZ + v.sizeZ() / 2;
            nx1 = cx - st.value() / 2;
            nz1 = cz - st.value() / 2;
            if (plugin.plots().overlapsOther(v, v.world, nx1, nz1, nx1 + st.value() - 1, nz1 + st.value() - 1))
                return "옆 땅과 겹쳐서 넓힐 수 없어요. 관리자에게 알려 주세요.";
        }
        // 내기
        if (st.money() > 0 && !plugin.economy().withdraw(p, st.money())) return "돈을 내지 못했어요.";
        for (Map.Entry<String, Integer> en : st.items().entrySet()) take(p, en.getKey(), en.getValue());
        String who = p.getName();
        if (k == Kind.SIZE) {
            int oldX1 = v.minX, oldZ1 = v.minZ, oldX2 = v.maxX, oldZ2 = v.maxZ;
            v.sizeLv = level(v, Kind.SIZE) + 1;
            plugin.plots().resize(v, nx1, nz1, nx1 + st.value() - 1, nz1 + st.value() - 1);
            busy.add(v.id);
            int size = st.value();
            fillRing(w, v, oldX1, oldZ1, oldX2, oldZ2, () -> {
                busy.remove(v.id);
                announce(v, "&a" + who + "님이 마을 땅을 넓혔어요! &f" + size + "x" + size + " &7(" + v.sizeLv + "단계)");
            });
            plugin.msg(p, "&a땅을 넓히는 중이에요...");
        } else {
            v.memberLv = level(v, Kind.MEMBERS) + 1;
            plugin.plots().save();
            announce(v, "&a" + who + "님이 마을 인원을 늘렸어요! &f최대 " + people(v) + "명 &7(" + v.memberLv + "단계)");
        }
        plugin.getLogger().info("[마을 업그레이드] " + p.getName() + " " + v.name + " " + k + " -> " + (k == Kind.SIZE ? v.sizeLv : v.memberLv));
        checkUnlock(v, total(v) - 1);
        p.playSound(p.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 0.2f, 1.2f);
        return null;
    }

    private void checkUnlock(Plot v, int before) {
        int now = total(v);
        for (String d : List.of("color", "message", "effect", "time")) {
            int at = unlockAt(d);
            if (before < at && now >= at) announce(v, "&d✦ 마을 꾸미기가 열렸어요: &f" + decoName(d) + " &7(/마을 꾸미기)");
        }
    }

    public static String decoName(String d) {
        return switch (d) {
            case "color" -> "이름 색";
            case "message" -> "입장 글";
            case "effect" -> "입장 효과";
            default -> "시간 고정";
        };
    }

    private void announce(Plot v, String msg) {
        for (Player o : Bukkit.getOnlinePlayers()) if (v.member(o.getUniqueId())) plugin.msg(o, msg);
    }

    /** 새로 생긴 땅(예전 범위 밖)에 지면 깔기. 한 틱에 청크 하나씩, 빈칸에만 */
    private void fillRing(World w, Plot v, int ox1, int oz1, int ox2, int oz2, Runnable done) {
        int ground = v.floor == null ? plugin.getConfig().getInt("village.ground-y", 64) : v.floor;
        Material m = Material.matchMaterial(plugin.getConfig().getString("village.top-block", "GRASS_BLOCK"));
        Material top = m != null && m.isBlock() ? m : Material.GRASS_BLOCK;
        List<int[]> chunks = new ArrayList<>();
        for (int cx = v.minX >> 4; cx <= v.maxX >> 4; cx++)
            for (int cz = v.minZ >> 4; cz <= v.maxZ >> 4; cz++) {
                int bx0 = cx << 4, bz0 = cz << 4;
                // 예전 범위 안에 통째로 있는 청크는 건너뛰어요
                if (bx0 >= ox1 && bx0 + 15 <= ox2 && bz0 >= oz1 && bz0 + 15 <= oz2) continue;
                chunks.add(new int[]{cx, cz});
            }
        Iterator<int[]> it = chunks.iterator();
        Runnable[] step = new Runnable[1];
        step[0] = () -> {
            if (!it.hasNext()) {
                done.run();
                return;
            }
            int[] ch = it.next();
            w.getChunkAtAsync(ch[0], ch[1]).thenAccept(chunk -> {
                int bx0 = Math.max(v.minX, ch[0] << 4), bx1 = Math.min(v.maxX, (ch[0] << 4) + 15);
                int bz0 = Math.max(v.minZ, ch[1] << 4), bz1 = Math.min(v.maxZ, (ch[1] << 4) + 15);
                for (int x = bx0; x <= bx1; x++)
                    for (int z = bz0; z <= bz1; z++) {
                        if (x >= ox1 && x <= ox2 && z >= oz1 && z <= oz2) continue;
                        if (!w.getBlockAt(x, ground, z).getType().isAir()) continue;
                        w.getBlockAt(x, ground - 3, z).setType(Material.BEDROCK, false);
                        w.getBlockAt(x, ground - 2, z).setType(Material.DIRT, false);
                        w.getBlockAt(x, ground - 1, z).setType(Material.DIRT, false);
                        w.getBlockAt(x, ground, z).setType(top, false);
                    }
                Bukkit.getScheduler().runTask(plugin, step[0]);
            }).exceptionally(ex -> {
                Bukkit.getScheduler().runTask(plugin, step[0]);
                return null;
            });
        };
        step[0].run();
    }

    // ------------------------------------------------------------------ 꾸미기

    /** 성공하면 null, 아니면 이유 */
    public String decorate(Player p, Plot v, String what, String value) {
        if (v == null || !v.village) return "마을이 없어요.";
        if (!v.duty(p.getUniqueId(), VillageRole.Duty.SETTINGS)) return "'마을 설정' 권한이 있어야 꾸밀 수 있어요.";
        String val = value == null ? "" : value.trim();
        boolean off = val.isEmpty() || val.equals("끄기") || val.equals("없음") || val.equals("off");
        switch (what) {
            case "color" -> {
                if (!unlocked(v, "color")) return lockMsg(v, "color");
                if (off) v.nameColor = "";
                else {
                    String code = byValue(COLORS, val);
                    if (code == null) return "색: " + String.join(", ", COLORS.values());
                    v.nameColor = code;
                }
                plugin.msg(p, "&a마을 이름: " + v.colored("&f"));
            }
            case "message" -> {
                if (!unlocked(v, "message")) return lockMsg(v, "message");
                String m = val.replaceAll("[§|¦¤]", "").replaceAll("(?i)&[k-o]", "");
                if (Text.plainName(m).length() > 30) return "입장 글은 30글자까지예요.";
                v.enterMsg = off ? "" : m;
                plugin.msg(p, off ? "&7입장 글을 지웠어요." : "&a입장 글: &f" + m);
            }
            case "effect" -> {
                if (!unlocked(v, "effect")) return lockMsg(v, "effect");
                if (off) v.enterFx = "";
                else {
                    String id = byValue(EFFECTS, val);
                    if (id == null) return "효과: " + String.join(", ", EFFECTS.values());
                    v.enterFx = id;
                }
                plugin.msg(p, v.enterFx.isEmpty() ? "&7입장 효과를 껐어요." : "&a입장 효과: &f" + EFFECTS.get(v.enterFx));
            }
            case "time" -> {
                if (!unlocked(v, "time")) return lockMsg(v, "time");
                if (off) v.timeLock = "";
                else {
                    String id = byValue(TIMES, val);
                    if (id == null) return "시간: " + String.join(", ", TIMES.values());
                    v.timeLock = id;
                }
                plugin.msg(p, v.timeLock.isEmpty() ? "&7시간 고정을 껐어요." : "&a마을 시간: &f" + TIMES.get(v.timeLock));
                for (Player o : Bukkit.getOnlinePlayers()) if (v.contains(o.getLocation())) applyTime(o, v);
            }
            default -> {
                return "꾸미기: 색, 입장글, 효과, 시간";
            }
        }
        plugin.plots().save();
        return null;
    }

    private String lockMsg(Plot v, String d) {
        return decoName(d) + "은(는) 업그레이드 단계 합 " + unlockAt(d) + "에 열려요. &7(지금 " + total(v) + ")";
    }

    /** 키나 한글 이름으로 찾기 */
    private static String byValue(Map<String, String> map, String v) {
        if (map.containsKey(v)) return v;
        for (Map.Entry<String, String> en : map.entrySet()) if (en.getValue().equals(v)) return en.getKey();
        return null;
    }

    // ------------------------------------------------------------------ 들어갈 때 (LandListener)

    /** 땅이 바뀔 때마다 불러요 (plot = 새 땅, 없으면 null) */
    public void moved(Player p, Plot plot, boolean fromOutsideVillage) {
        if (plot == null || !plot.village) {
            if (timed.remove(p.getUniqueId())) p.resetPlayerTime();
            return;
        }
        applyTime(p, plot);
        if (!fromOutsideVillage) return;
        boolean member = plot.member(p.getUniqueId());
        if (!member && !plot.enterMsg.isEmpty())
            p.showTitle(net.kyori.adventure.title.Title.title(Text.c(plot.colored("&a")), Text.c("&f" + plot.enterMsg),
                    net.kyori.adventure.title.Title.Times.times(java.time.Duration.ofMillis(300), java.time.Duration.ofMillis(2200), java.time.Duration.ofMillis(600))));
        if (!plot.enterFx.isEmpty()) effect(p, plot.enterFx);
    }

    private final Set<UUID> timed = new HashSet<>();

    private void applyTime(Player p, Plot v) {
        long t = switch (v.timeLock) {
            case "day" -> 6000;
            case "sunset" -> 12500;
            case "night" -> 18000;
            default -> -1;
        };
        if (t < 0) {
            if (timed.remove(p.getUniqueId())) p.resetPlayerTime();
            return;
        }
        p.setPlayerTime(t, false);
        timed.add(p.getUniqueId());
    }

    public void effect(Player p, String fx) {
        var l = p.getLocation().add(0, 1, 0);
        World w = p.getWorld();
        switch (fx) {
            case "heart" -> {
                w.spawnParticle(Particle.HEART, l, 12, 0.6, 0.6, 0.6, 0);
                w.playSound(l, Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.2f, 1.6f);
            }
            case "star" -> {
                w.spawnParticle(Particle.END_ROD, l, 30, 0.6, 0.8, 0.6, 0.05);
                w.playSound(l, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.2f, 1.4f);
            }
            case "petal" -> {
                w.spawnParticle(Particle.CHERRY_LEAVES, l.clone().add(0, 1, 0), 40, 1.0, 0.6, 1.0, 0);
                w.playSound(l, Sound.BLOCK_CHERRY_LEAVES_BREAK, 0.2f, 1.2f);
            }
            case "note" -> {
                for (int i = 0; i < 10; i++)
                    w.spawnParticle(Particle.NOTE, l.clone().add(Math.random() - 0.5, 0.5 + Math.random(), Math.random() - 0.5), 0, Math.random(), 0, 0, 1);
                w.playSound(l, Sound.BLOCK_NOTE_BLOCK_BELL, 0.2f, 1.2f);
            }
            default -> { }
        }
    }
}
