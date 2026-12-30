package com.ch.play.raid;

import java.util.*;

/** 엠버클로 기믹의 계산만 모아둔 곳 (서버 없이 테스트할 수 있게 Bukkit 을 안 써요) */
final class EmberLogic {

    private EmberLogic() {}

    // ------------------------------------------------------------ 분출 리듬

    /** 분출구 박자 · 보여주는 박 수 · 마지막 박 */
    record Rhythm(int[] periods, int shown, int finalBeat) {
        boolean erupts(int vent, int beat) {
            return beat % periods[vent] == 0;
        }

        int safeCount() {
            int n = 0;
            for (int v = 0; v < periods.length; v++) if (!erupts(v, finalBeat)) n++;
            return n;
        }
    }

    static Rhythm rhythm(Random rnd) {
        int[] pool = {2, 3, 4, 5, 6};
        for (int tries = 0; tries < 1000; tries++) {
            List<Integer> l = new ArrayList<>();
            for (int p : pool) l.add(p);
            Collections.shuffle(l, rnd);
            int[] per = {l.get(0), l.get(1), l.get(2), l.get(3)};
            int shown = 7 + rnd.nextInt(3);      // 7~9박 보여주고
            int hidden = 2 + rnd.nextInt(3);     // 2~4박 조용히
            int fin = shown + hidden + 1;
            Rhythm r = new Rhythm(per, shown, fin);
            int safe = r.safeCount();
            // 하나 이상 터지고, 하나 이상은 안전해야 해요
            if (safe >= 1 && safe <= 3) return r;
        }
        return new Rhythm(new int[]{2, 3, 4, 5}, 8, 11); // 11: 모두 안 터짐 → 위에서 걸러지지만 만일을 위해
    }

    // ------------------------------------------------------------ 냉각 파이프

    static final int N = 1, E = 2, S = 4, W = 8;

    static int rotate(int mask) {
        return ((mask << 1) | (mask >> 3)) & 15;
    }

    static boolean straight(int mask) {
        return mask == (N | S) || mask == (E | W);
    }

    /** 파이프 판 (size×size), 물은 왼쪽 inRow 칸의 서쪽으로 들어와서 오른쪽 outRow 칸의 동쪽으로 나가야 해요 */
    static final class Pipes {
        final int size, inRow, outRow;
        final int[][] mask;
        final boolean[][] cracked;
        final boolean[][] onPath;
        /** 정답 모양 (테스트용) */
        final int[][] answer;

        Pipes(int size, int inRow, int outRow) {
            this.size = size;
            this.inRow = inRow;
            this.outRow = outRow;
            mask = new int[size][size];
            cracked = new boolean[size][size];
            onPath = new boolean[size][size];
            answer = new int[size][size];
        }

        void rotate(int x, int z) {
            mask[x][z] = EmberLogic.rotate(mask[x][z]);
        }

        /** 물이 끝까지 가면 true */
        boolean solved() {
            int x = 0, z = inRow, from = W;
            Set<Integer> seen = new HashSet<>();
            while (true) {
                if (x < 0 || z < 0 || x >= size || z >= size) return false;
                if (!seen.add(x * 100 + z)) return false;
                int m = mask[x][z];
                if ((m & from) == 0) return false;
                int out = m & ~from;
                if (Integer.bitCount(out) != 1) return false;
                if (x == size - 1 && z == outRow && out == E) return true;
                switch (out) {
                    case N -> { z--; from = S; }
                    case S -> { z++; from = N; }
                    case E -> { x++; from = W; }
                    case W -> { x--; from = E; }
                    default -> { return false; }
                }
            }
        }

        /** 물이 지나가는 칸 (보여주기용) */
        List<int[]> flow() {
            List<int[]> l = new ArrayList<>();
            int x = 0, z = inRow, from = W;
            Set<Integer> seen = new HashSet<>();
            while (x >= 0 && z >= 0 && x < size && z < size && seen.add(x * 100 + z)) {
                int m = mask[x][z];
                if ((m & from) == 0) break;
                l.add(new int[]{x, z});
                int out = m & ~from;
                if (Integer.bitCount(out) != 1) break;
                switch (out) {
                    case N -> { z--; from = S; }
                    case S -> { z++; from = N; }
                    case E -> { x++; from = W; }
                    case W -> { x--; from = E; }
                    default -> { return l; }
                }
            }
            return l;
        }
    }

    static Pipes pipes(Random rnd, int size, int crackedCount) {
        while (true) {
            int in = rnd.nextInt(size), out = rnd.nextInt(size);
            List<int[]> path = new ArrayList<>();
            boolean[][] used = new boolean[size][size];
            if (!walk(rnd, size, 0, in, out, used, path, 0)) continue;
            if (path.size() < size + 2) continue; // 너무 쉬운 길은 다시
            Pipes p = new Pipes(size, in, out);
            int[][] dirs = {{0, -1, N}, {1, 0, E}, {0, 1, S}, {-1, 0, W}};
            for (int i = 0; i < path.size(); i++) {
                int[] c = path.get(i);
                int m = 0;
                // 들어오는 쪽
                if (i == 0) m |= W;
                else m |= dirTo(c, path.get(i - 1), dirs);
                // 나가는 쪽
                if (i == path.size() - 1) m |= E;
                else m |= dirTo(c, path.get(i + 1), dirs);
                p.mask[c[0]][c[1]] = m;
                p.onPath[c[0]][c[1]] = true;
            }
            for (int x = 0; x < size; x++)
                for (int z = 0; z < size; z++) {
                    if (p.mask[x][z] == 0) p.mask[x][z] = rnd.nextBoolean() ? (N | S) : (N | E);
                    p.answer[x][z] = p.mask[x][z];
                    int turns = rnd.nextInt(4);
                    for (int t = 0; t < turns; t++) p.rotate(x, z);
                }
            if (p.solved()) continue; // 처음부터 풀려 있으면 다시
            // 금 간 파이프: 길 위의 칸 중에서
            List<int[]> cand = new ArrayList<>(path);
            Collections.shuffle(cand, rnd);
            for (int i = 0; i < Math.min(crackedCount, cand.size()); i++) p.cracked[cand.get(i)[0]][cand.get(i)[1]] = true;
            return p;
        }
    }

    private static int dirTo(int[] a, int[] b, int[][] dirs) {
        for (int[] d : dirs) if (a[0] + d[0] == b[0] && a[1] + d[1] == b[1]) return d[2];
        throw new IllegalStateException("이웃이 아니에요");
    }

    /** 왼쪽 (0,in) 에서 오른쪽 (size-1,out) 까지 무작위 길 */
    private static boolean walk(Random rnd, int size, int x, int z, int out, boolean[][] used, List<int[]> path, int depth) {
        if (x < 0 || z < 0 || x >= size || z >= size || used[x][z]) return false;
        used[x][z] = true;
        path.add(new int[]{x, z});
        if (x == size - 1 && z == out) return true;
        List<int[]> d = new ArrayList<>(List.of(new int[]{1, 0}, new int[]{0, 1}, new int[]{0, -1}, new int[]{-1, 0}));
        Collections.shuffle(d, rnd);
        for (int[] s : d) if (walk(rnd, size, x + s[0], z + s[1], out, used, path, depth + 1)) return true;
        used[x][z] = false;
        path.remove(path.size() - 1);
        return false;
    }

    // ------------------------------------------------------------ 식는 돌다리

    /** 0 마그마(뜨거움) · 1 현무암(식는 중) · 2 흑암(식음) · 3 현무암(달궈지는 중) */
    static int heat(long t, long period, long offset) {
        long ph = Math.floorMod(t + offset, period);
        return (int) (ph * 4 / period);
    }

    static boolean hot(int state) {
        return state == 0;
    }
}
