package com.ch.play.land;

import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldguard.WorldGuard;
import com.sk89q.worldguard.domains.DefaultDomain;
import com.sk89q.worldguard.protection.flags.Flag;
import com.sk89q.worldguard.protection.managers.RegionManager;
import com.sk89q.worldguard.protection.regions.GlobalProtectedRegion;
import com.sk89q.worldguard.protection.regions.ProtectedCuboidRegion;
import com.sk89q.worldguard.protection.regions.ProtectedPolygonalRegion;
import com.sk89q.worldguard.protection.regions.ProtectedRegion;
import com.sk89q.worldguard.protection.regions.RegionContainer;
import org.bukkit.World;

import java.util.*;

/** 월드가드 구역을 원본 월드 → 복사 월드로 똑같이 맞춰요 (WorldGuard 가 있을 때만 불러요) */
final class WgBridge {

    private WgBridge() {}

    /** 복사한 구역 수 */
    static int copy(World from, World to) throws Exception {
        RegionContainer rc = WorldGuard.getInstance().getPlatform().getRegionContainer();
        RegionManager src = rc.get(BukkitAdapter.adapt(from));
        RegionManager dst = rc.get(BukkitAdapter.adapt(to));
        if (src == null || dst == null) return 0;

        Map<String, ProtectedRegion> regions = src.getRegions();
        // 원본에 없는 구역은 지워요
        for (String id : new ArrayList<>(dst.getRegions().keySet())) {
            if (!regions.containsKey(id) && !id.equalsIgnoreCase("__global__")) dst.removeRegion(id);
        }
        Map<String, ProtectedRegion> made = new HashMap<>();
        for (ProtectedRegion r : regions.values()) {
            ProtectedRegion c;
            if (r instanceof GlobalProtectedRegion) {
                ProtectedRegion g = dst.getRegion(r.getId());
                c = g != null ? g : new GlobalProtectedRegion(r.getId());
            } else if (r instanceof ProtectedPolygonalRegion poly) {
                c = new ProtectedPolygonalRegion(r.getId(), poly.getPoints(), r.getMinimumPoint().getBlockY(), r.getMaximumPoint().getBlockY());
            } else if (r instanceof ProtectedCuboidRegion) {
                c = new ProtectedCuboidRegion(r.getId(), r.getMinimumPoint(), r.getMaximumPoint());
            } else {
                continue;
            }
            c.setPriority(r.getPriority());
            c.setFlags(new HashMap<Flag<?>, Object>(r.getFlags()));
            c.setOwners(new DefaultDomain(r.getOwners()));
            c.setMembers(new DefaultDomain(r.getMembers()));
            dst.addRegion(c);
            made.put(r.getId().toLowerCase(Locale.ROOT), c);
        }
        // 부모 구역
        for (ProtectedRegion r : regions.values()) {
            ProtectedRegion c = made.get(r.getId().toLowerCase(Locale.ROOT));
            if (c == null) continue;
            ProtectedRegion parent = r.getParent() == null ? null : made.get(r.getParent().getId().toLowerCase(Locale.ROOT));
            try {
                c.setParent(parent);
            } catch (Exception ignored) {
            }
        }
        dst.save();
        return made.size();
    }
}
