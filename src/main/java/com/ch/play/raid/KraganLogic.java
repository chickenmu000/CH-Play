package com.ch.play.raid;

import java.util.*;

/** 크라간 기믹의 계산만 모아둔 곳 (서버 없이 테스트할 수 있게 Bukkit 을 안 써요) */
final class KraganLogic {

    private KraganLogic() {}

    // ------------------------------------------------------------ 전쟁 지도

    /** 경기장 좌표(가운데 기준) → 모형 좌표. rot 은 0~3 (90도씩) */
    static double[] toMap(double x, double z, int rot, double scale) {
        double rx = x, rz = z;
        for (int i = 0; i < rot; i++) {
            double t = rx;
            rx = -rz;
            rz = t;
        }
        return new double[]{rx * scale, rz * scale};
    }

    /** 떨어질 칸 (size×size 중 약 30%), 안전한 칸은 꼭 사람 수 이상 */
    static Set<Integer> impacts(Random rnd, int size, int people) {
        int total = size * size;
        int n = Math.min(total - Math.max(4, people * 2), total * 3 / 10 + rnd.nextInt(3));
        List<Integer> all = new ArrayList<>();
        for (int i = 0; i < total; i++) all.add(i);
        Collections.shuffle(all, rnd);
        return new HashSet<>(all.subList(0, Math.max(1, n)));
    }

    // ------------------------------------------------------------ 화살비 엄폐

    /** 엄폐 기둥 (가운데 기준 블록 좌표들) */
    static Set<Long> pillars() {
        Set<Long> s = new HashSet<>();
        int[][] at = {{4, 4}, {-5, 4}, {4, -5}, {-5, -5}};
        for (int[] p : at)
            for (int i = 0; i < 2; i++)
                for (int j = 0; j < 2; j++) s.add(key(p[0] + i, p[1] + j));
        return s;
    }

    static long key(int x, int z) {
        return ((long) (x + 1000) << 20) | (z + 1000);
    }

    static final int[][] DIRS = {{1, 0}, {0, 1}, {-1, 0}, {0, -1}};

    /** (x,z) 실수 위치에서 dir 쪽으로 기둥에 가려지는지 (12칸 안) */
    static boolean covered(Set<Long> walls, double x, double z, int dir) {
        int[] d = DIRS[dir];
        for (double t = 0.3; t <= 12; t += 0.25) {
            int bx = (int) Math.floor(x + d[0] * t), bz = (int) Math.floor(z + d[1] * t);
            if (walls.contains(key(bx, bz))) return true;
        }
        return false;
    }

    // ------------------------------------------------------------ 분노 조절

    /** 붉은 구간 {처음, 끝} (때린 횟수) */
    static int[] anger(Random rnd, int people) {
        int lo = 5 + 3 * Math.max(1, people) + rnd.nextInt(4);
        int hi = lo + 4 + Math.max(1, people);
        return new int[]{lo, hi};
    }

    // ------------------------------------------------------------ 피의 제물

    /** 제단 3개의 목표 (각 1~4), 합은 사람 수에 맞춘 한도 안 */
    static int[] offering(Random rnd, int people) {
        int budget = Math.min(10, 6 + 3 * (Math.max(1, people) - 1));
        while (true) {
            int[] t = new int[3];
            int sum = 0;
            for (int i = 0; i < 3; i++) {
                t[i] = 1 + rnd.nextInt(4);
                sum += t[i];
            }
            if (sum <= budget) return t;
        }
    }
}
