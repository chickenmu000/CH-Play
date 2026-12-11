package com.ch.play.land;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.generator.WorldInfo;

import java.util.Random;

/**
 * 마을 월드 생성기: 하늘 월드 + 마을 자리마다 평지 섬.
 * 청크 생성은 Paper 가 메인 스레드 밖에서 하니까, 마을을 만들 때 서버가 멈추지 않아요.
 * 마을 자리 = 가로 50칸 격자 (spacing 간격), 가운데 기준 size x size.
 */
public final class VoidGenerator extends ChunkGenerator {

    private final int size, spacing, ground;
    private final Material top;

    public VoidGenerator() {
        this(100, 1000, 64, Material.GRASS_BLOCK);
    }

    public VoidGenerator(int size, int spacing, int ground, Material top) {
        this.size = size;
        this.spacing = spacing;
        this.ground = ground;
        this.top = top;
    }

    @Override public boolean shouldGenerateNoise() { return false; }
    @Override public boolean shouldGenerateSurface() { return false; }
    @Override public boolean shouldGenerateCaves() { return false; }
    @Override public boolean shouldGenerateDecorations() { return false; }
    @Override public boolean shouldGenerateMobs() { return false; }
    @Override public boolean shouldGenerateStructures() { return false; }

    /** 이 x(또는 z)가 몇 번째 마을 칸 안인지 (-1 = 아님) */
    private int cell(int v) {
        int g = Math.floorDiv(v + size / 2, spacing);
        int min = g * spacing - size / 2;
        return v >= min && v < min + size ? g : -1;
    }

    @Override
    public void generateSurface(WorldInfo info, Random random, int chunkX, int chunkZ, ChunkData data) {
        int bx = chunkX << 4, bz = chunkZ << 4;
        for (int x = 0; x < 16; x++) {
            int gx = cell(bx + x);
            if (gx < 0 || gx >= 50) continue;
            for (int z = 0; z < 16; z++) {
                int gz = cell(bz + z);
                if (gz < 0) continue;
                data.setBlock(x, ground - 3, z, Material.BEDROCK);
                data.setBlock(x, ground - 2, z, Material.DIRT);
                data.setBlock(x, ground - 1, z, Material.DIRT);
                data.setBlock(x, ground, z, top);
            }
        }
    }

    @Override
    public Location getFixedSpawnLocation(World world, Random random) {
        return new Location(world, 0.5, ground + 1, 0.5);
    }
}
