package com.ch.artmap;

import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.map.MapRenderer;
import org.bukkit.map.MapView;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.*;

/**
 * 캔버스 · 그림 저장소
 *  index.yml : 지도 번호 → 종류(canvas/art) · 제목 · 화가
 *  maps/<번호>.bin : 128x128 지도 색 (16384 바이트)
 */
public final class ArtStore {

    public static final class Art {
        public final int mapId;
        public boolean finished;
        public String title = "";
        public UUID artist;
        public String artistName = "";
        public long created;
        public final byte[] pixels = new byte[128 * 128];
        public volatile int version;
        boolean dirty;

        Art(int mapId) {
            this.mapId = mapId;
        }
    }

    private final ArtMapPlugin plugin;
    private final Map<Integer, Art> arts = new HashMap<>();
    private final File dir, index;

    public ArtStore(ArtMapPlugin plugin) {
        this.plugin = plugin;
        this.dir = new File(plugin.getDataFolder(), "maps");
        this.index = new File(plugin.getDataFolder(), "index.yml");
    }

    public Art get(int mapId) {
        return arts.get(mapId);
    }

    public Collection<Art> all() {
        return arts.values();
    }

    public Art byTitle(String title) {
        for (Art a : arts.values()) if (a.finished && a.title.equalsIgnoreCase(title)) return a;
        return null;
    }

    public List<Art> byArtist(UUID artist) {
        List<Art> l = new ArrayList<>();
        for (Art a : arts.values()) if (a.finished && artist.equals(a.artist)) l.add(a);
        l.sort(Comparator.comparingLong(a -> -a.created));
        return l;
    }

    public List<Art> finished() {
        List<Art> l = new ArrayList<>();
        for (Art a : arts.values()) if (a.finished) l.add(a);
        l.sort(Comparator.comparingLong(a -> -a.created));
        return l;
    }

    /** 새 캔버스 (지도 하나 만들기) */
    public Art newCanvas(World w, UUID painter, String name) {
        MapView view = Bukkit.createMap(w);
        Art a = new Art(view.getId());
        a.artist = painter;
        a.artistName = name;
        a.created = System.currentTimeMillis();
        Arrays.fill(a.pixels, Palette.BLANK);
        a.dirty = true;
        arts.put(a.mapId, a);
        attach(view, a);
        saveIndex();
        return a;
    }

    /** 지도에 그림 붙이기 (원래 그리기는 빼요) */
    public void attach(MapView view, Art a) {
        if (view == null) return;
        for (MapRenderer r : new ArrayList<>(view.getRenderers())) {
            if (!(r instanceof ArtRenderer)) view.removeRenderer(r);
        }
        boolean has = false;
        for (MapRenderer r : view.getRenderers()) if (r instanceof ArtRenderer) has = true;
        if (!has) view.addRenderer(new ArtRenderer(plugin, a));
        view.setTrackingPosition(false);
        view.setUnlimitedTracking(false);
        view.setScale(MapView.Scale.CLOSEST);
        view.setLocked(true);
    }

    /** 켤 때: 저장된 그림 지도에 다시 붙이기 */
    @SuppressWarnings("deprecation")
    public void attachAll() {
        for (Art a : arts.values()) {
            MapView v = Bukkit.getMap(a.mapId);
            if (v != null) attach(v, a);
        }
    }

    public void remove(Art a) {
        arts.remove(a.mapId);
        new File(dir, a.mapId + ".bin").delete();
        saveIndex();
    }

    public void markDirty(Art a) {
        a.dirty = true;
        a.version++;
    }

    // ------------------------------------------------------------------ 파일

    public void load() {
        arts.clear();
        YamlConfiguration y = YamlConfiguration.loadConfiguration(index);
        ConfigurationSection root = y.getConfigurationSection("maps");
        if (root == null) return;
        for (String k : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(k);
            if (s == null) continue;
            try {
                Art a = new Art(Integer.parseInt(k));
                a.finished = s.getString("type", "canvas").equals("art");
                a.title = s.getString("title", "");
                String id = s.getString("artist", "");
                a.artist = id.isEmpty() ? null : UUID.fromString(id);
                a.artistName = s.getString("artist-name", "");
                a.created = s.getLong("created", 0);
                File f = new File(dir, k + ".bin");
                if (f.exists()) {
                    byte[] b = Files.readAllBytes(f.toPath());
                    System.arraycopy(b, 0, a.pixels, 0, Math.min(b.length, a.pixels.length));
                } else Arrays.fill(a.pixels, Palette.BLANK);
                arts.put(a.mapId, a);
            } catch (Exception e) {
                plugin.getLogger().warning("그림 " + k + " 불러오기 실패: " + e.getMessage());
            }
        }
    }

    public void saveIndex() {
        YamlConfiguration y = new YamlConfiguration();
        for (Art a : arts.values()) {
            String b = "maps." + a.mapId + ".";
            y.set(b + "type", a.finished ? "art" : "canvas");
            if (!a.title.isEmpty()) y.set(b + "title", a.title);
            if (a.artist != null) y.set(b + "artist", a.artist.toString());
            y.set(b + "artist-name", a.artistName);
            y.set(b + "created", a.created);
        }
        try {
            plugin.getDataFolder().mkdirs();
            y.save(index);
        } catch (IOException e) {
            plugin.getLogger().warning("index.yml 저장 실패: " + e.getMessage());
        }
    }

    /** 바뀐 그림만 저장 */
    public void flush() {
        dir.mkdirs();
        for (Art a : arts.values()) {
            if (!a.dirty) continue;
            a.dirty = false;
            try {
                Files.write(new File(dir, a.mapId + ".bin").toPath(), a.pixels);
            } catch (IOException e) {
                plugin.getLogger().warning("그림 " + a.mapId + " 저장 실패: " + e.getMessage());
            }
        }
    }
}
