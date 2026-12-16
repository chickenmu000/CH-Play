package com.ch.artmap;

import org.bukkit.entity.Player;
import org.bukkit.map.*;

import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

/** 그림 지도 그리기 (바뀐 때만) + 그리는 사람에게 커서 */
public final class ArtRenderer extends MapRenderer {

    private final ArtMapPlugin plugin;
    private final ArtStore.Art art;
    private final Map<MapCanvas, Integer> drawn = new WeakHashMap<>();

    public ArtRenderer(ArtMapPlugin plugin, ArtStore.Art art) {
        super(true);
        this.plugin = plugin;
        this.art = art;
    }

    @Override
    @SuppressWarnings({"deprecation", "removal"})
    public void render(MapView map, MapCanvas canvas, Player player) {
        Integer v = drawn.get(canvas);
        if (v == null || v != art.version) {
            byte[] px = art.pixels;
            for (int y = 0; y < 128; y++) for (int x = 0; x < 128; x++) canvas.setPixel(x, y, px[y * 128 + x]);
            drawn.put(canvas, art.version);
        }
        // 커서: 이 캔버스에 앉아서 그리는 사람에게만
        MapCursorCollection cursors = new MapCursorCollection();
        PaintSession s = plugin.sessions().of(player.getUniqueId());
        if (s != null && s.mapId() == art.mapId && s.cursorX() >= 0) {
            int res = plugin.resolution(), cell = 128 / res;
            int cx = s.cursorX() * cell + cell / 2, cy = s.cursorY() * cell + cell / 2;
            byte mx = (byte) Math.max(-128, Math.min(127, cx * 2 - 128));
            byte my = (byte) Math.max(-128, Math.min(127, cy * 2 - 128));
            cursors.addCursor(new MapCursor(mx, my, (byte) 8, MapCursor.Type.TARGET_POINT, true));
        }
        canvas.setCursors(cursors);
    }

    public UUID artist() {
        return art.artist;
    }
}
