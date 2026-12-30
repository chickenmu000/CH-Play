package com.ch.play.land;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

/**
 * 땅 한 칸. 관리자가 정한 범위(x·z, 위아래 전체).
 * 주인이 없으면 땅문서로 살 수 있어요.
 */
public final class Plot {

    public final int id;
    public final String world;
    /** 마을 땅 넓히기 때 바뀌어요 (PlotManager.resize) */
    public int minX, minZ, maxX, maxZ;
    public double price;

    public UUID owner;
    public String ownerName = "";
    public final Set<UUID> trusted = new LinkedHashSet<>();
    /** 주인이 정한 집 위치 (없으면 가운데 땅 위) */
    public Location home;
    /** 바닥 높이: 이 높이 이하는 부술 수 없고, 바닥 + build-height 칸까지만 쌓아요 (null = 제한 없음) */
    public Integer floor;
    /** 지면에서 쌓을 수 있는 칸 수 (null = config build-height) */
    public Integer height;

    // ---- 마을
    public boolean village;
    public String name = "";
    /** 다른 사람이 /마을목록 에서 방문할 수 있는지 */
    public boolean open = true;
    public long created;
    /** 받은 좋아요 (누적) · 이번 주 좋아요 (주간 랭킹) · 주 키 */
    public int likes;
    public int weekLikes;
    public String week = "";
    /** 주민별 권한 (없으면 전부) */
    public final java.util.Map<UUID, java.util.EnumSet<Perm>> perms = new java.util.HashMap<>();
    /** 방문자 권한 */
    public java.util.EnumSet<Perm> visitor = java.util.EnumSet.noneOf(Perm.class);

    // ---- 마을 직책
    /** 주민 직책 (없으면 마을원) */
    public final java.util.Map<UUID, VillageRole> roles = new java.util.HashMap<>();
    /** 이장이 바꾼 직책 이름 */
    public final java.util.Map<VillageRole, String> roleNames = new java.util.EnumMap<>(VillageRole.class);
    /** 직책별 땅 권한 · 관리 권한 (없으면 기본값) */
    public final java.util.Map<VillageRole, java.util.EnumSet<Perm>> rolePerms = new java.util.EnumMap<>(VillageRole.class);
    public final java.util.Map<VillageRole, java.util.EnumSet<VillageRole.Duty>> roleDuties = new java.util.EnumMap<>(VillageRole.class);
    // ---- 마을 업그레이드 · 꾸미기 (VillageUpgrades)
    /** 땅 단계 · 인원 단계 (1부터, 0 = 아직 안 정함 → 처음 볼 때 지금 크기 · 인원에 맞춰요) */
    public int sizeLv, memberLv;
    /** 이름 색 (색 코드 한 글자, 빈칸 = 기본) · 입장 글 · 입장 효과 · 시간 고정 */
    public String nameColor = "", enterMsg = "", enterFx = "", timeLock = "";

    /** 색 붙인 마을 이름 (& 코드) */
    public String colored(String def) {
        return (nameColor == null || nameColor.isEmpty() ? def : "&" + nameColor) + name;
    }

    /** 알바 끝나는 시각 */
    public final java.util.Map<UUID, Long> partUntil = new java.util.HashMap<>();

    public VillageRole roleOf(UUID id) {
        if (id == null) return null;
        if (id.equals(owner)) return VillageRole.CHIEF;
        if (!trusted.contains(id)) return null;
        VillageRole r = roles.getOrDefault(id, VillageRole.MEMBER);
        return r == VillageRole.CHIEF ? VillageRole.VICE : r;
    }

    public String roleName(VillageRole r) {
        String n = roleNames.get(r);
        return n == null || n.isBlank() ? r.korean : n;
    }

    public java.util.EnumSet<Perm> permsOf(VillageRole r) {
        if (r == VillageRole.CHIEF) return Perm.all();
        return rolePerms.computeIfAbsent(r, k -> k.defaultPerms());
    }

    public java.util.EnumSet<VillageRole.Duty> dutiesOf(VillageRole r) {
        if (r == VillageRole.CHIEF) return java.util.EnumSet.allOf(VillageRole.Duty.class);
        return roleDuties.computeIfAbsent(r, k -> k.defaultDuties());
    }

    /** 마을 관리 권한이 있는지 */
    public boolean duty(UUID id, VillageRole.Duty d) {
        VillageRole r = roleOf(id);
        return r != null && dutiesOf(r).contains(d);
    }

    /** 이 사람이 여기서 이 일을 할 수 있는지 */
    public boolean can(UUID id, Perm perm) {
        if (id == null || owner == null) return false;
        if (id.equals(owner)) return true;
        if (trusted.contains(id)) {
            if (village) return permsOf(roleOf(id)).contains(perm);
            return perms.getOrDefault(id, Perm.all()).contains(perm);
        }
        return visitor.contains(perm);
    }

    public java.util.EnumSet<Perm> permsOf(UUID id) {
        return perms.computeIfAbsent(id, k -> Perm.all());
    }

    public String title() {
        return village && name != null && !name.isEmpty() ? name : label();
    }

    public Plot(int id, String world, int x1, int z1, int x2, int z2, double price) {
        this.id = id;
        this.world = world;
        this.minX = Math.min(x1, x2);
        this.maxX = Math.max(x1, x2);
        this.minZ = Math.min(z1, z2);
        this.maxZ = Math.max(z1, z2);
        this.price = price;
    }

    public boolean contains(Location l) {
        return l != null && l.getWorld() != null && l.getWorld().getName().equals(world)
                && contains(l.getBlockX(), l.getBlockZ());
    }

    public boolean contains(int x, int z) {
        return x >= minX && x <= maxX && z >= minZ && z <= maxZ;
    }

    public boolean overlaps(String w, int x1, int z1, int x2, int z2) {
        if (!world.equals(w)) return false;
        return Math.min(x1, x2) <= maxX && Math.max(x1, x2) >= minX && Math.min(z1, z2) <= maxZ && Math.max(z1, z2) >= minZ;
    }

    public int sizeX() { return maxX - minX + 1; }
    public int sizeZ() { return maxZ - minZ + 1; }

    public boolean owned() { return owner != null; }

    /** 주인이거나 같이 쓰는 사람 */
    public boolean member(UUID id) {
        return id != null && (id.equals(owner) || trusted.contains(id));
    }

    /** 집 (없으면 가운데 가장 높은 블록 위) */
    public Location spawn() {
        if (home != null && home.getWorld() != null) return home.clone();
        World w = Bukkit.getWorld(world);
        if (w == null) return null;
        int cx = (minX + maxX) / 2, cz = (minZ + maxZ) / 2;
        int y = w.getHighestBlockYAt(cx, cz) + 1;
        return new Location(w, cx + 0.5, y, cz + 0.5);
    }

    public String label() {
        return "#" + id;
    }
}
