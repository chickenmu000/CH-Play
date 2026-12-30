package com.ch.play.raid;

import java.util.*;

/** 암석룡 기믹의 계산만 모아둔 곳 (서버 없이 테스트할 수 있게 Bukkit 을 안 써요) */
final class RockLogic {

    private RockLogic() {}

    // ------------------------------------------------------------ 땅굴 야바위

    /** 한 번에 바꾸는 자리 짝들 (같은 번에 겹치는 자리는 없어요) */
    static List<int[][]> shuffle(Random rnd, int slots, int moves, boolean doubleSwap) {
        List<int[][]> l = new ArrayList<>();
        for (int i = 0; i < moves; i++) {
            List<Integer> s = new ArrayList<>();
            for (int k = 0; k < slots; k++) s.add(k);
            Collections.shuffle(s, rnd);
            if (doubleSwap && slots >= 4 && rnd.nextBoolean())
                l.add(new int[][]{{s.get(0), s.get(1)}, {s.get(2), s.get(3)}});
            else
                l.add(new int[][]{{s.get(0), s.get(1)}});
        }
        return l;
    }

    /** pos[무더기] = 자리 를 한 번 섞기만큼 바꿔요 */
    static void apply(int[] pos, int[][] move) {
        for (int k = 0; k < pos.length; k++)
            for (int[] p : move) {
                if (pos[k] == p[0]) { pos[k] = p[1]; break; }
                if (pos[k] == p[1]) { pos[k] = p[0]; break; }
            }
    }

    /** 섞은 뒤 처음 slot 에 있던 것이 어디로 갔는지 */
    static int follow(int slot, List<int[][]> moves) {
        int at = slot;
        for (int[][] m : moves)
            for (int[] p : m) {
                if (at == p[0]) { at = p[1]; break; }
                if (at == p[1]) { at = p[0]; break; }
            }
        return at;
    }

    // ------------------------------------------------------------ 돌 저울

    /** 진짜 발판마다 필요한 인원 (각 1~4, 합 = 사람 수). 진짜 발판은 1~3개 */
    static int[] scale(Random rnd, int people) {
        if (people <= 0) return new int[]{1};
        int minPads = Math.max(1, (people + 3) / 4);
        int maxPads = Math.min(3, people);
        int m = minPads + rnd.nextInt(maxPads - minPads + 1);
        int[] t = new int[m];
        Arrays.fill(t, 1);
        int left = people - m;
        while (left > 0) {
            int i = rnd.nextInt(m);
            if (t[i] < 4) {
                t[i]++;
                left--;
            }
        }
        return t;
    }

    // ------------------------------------------------------------ 지진 예측

    static final int[][] STEPS = {{1, 1}, {1, -1}, {-1, 1}, {-1, -1}, {2, 1}, {1, 2}, {-2, 1}, {-1, 2}, {2, -1}, {1, -2},
            {-2, -1}, {-1, -2}, {2, 0}, {0, 2}, {-2, 0}, {0, -2}, {1, 0}, {0, 1}, {-1, 0}, {0, -1}};

    /** 줄마다 칸 CELLS개: 앞 SHOWN개는 보여주고, 나머지가 예측해서 피할 칸. 모든 칸이 판 안이고 서로 안 겹쳐요 */
    static final int CELLS = 5, SHOWN = 3;

    static List<int[][]> quake(Random rnd, int size, int lines) {
        for (int tries = 0; tries < 10000; tries++) {
            List<int[][]> l = new ArrayList<>();
            Set<Integer> used = new HashSet<>();
            Set<String> rules = new HashSet<>();
            boolean ok = true;
            for (int k = 0; k < lines && ok; k++) {
                int[] st = STEPS[rnd.nextInt(STEPS.length)];
                if (!rules.add(st[0] + "," + st[1])) { ok = false; break; }
                int sx = rnd.nextInt(size), sz = rnd.nextInt(size);
                int[][] cells = new int[CELLS][];
                for (int i = 0; i < CELLS; i++) {
                    int x = sx + st[0] * i, z = sz + st[1] * i;
                    if (x < 0 || z < 0 || x >= size || z >= size || !used.add(x * 100 + z)) { ok = false; break; }
                    cells[i] = new int[]{x, z};
                }
                if (ok) l.add(cells);
            }
            if (ok && l.size() == lines) return l;
        }
        throw new IllegalStateException("지진 줄을 못 만들었어요");
    }

    // ------------------------------------------------------------ 암석 모자이크

    /** 밝은 칸 true. 정답과 시작 판은 서로 달라요 */
    static boolean[][] mosaic(Random rnd, int size) {
        boolean[][] m = new boolean[size][size];
        int bright;
        do {
            bright = 0;
            for (int x = 0; x < size; x++)
                for (int z = 0; z < size; z++) {
                    m[x][z] = rnd.nextBoolean();
                    if (m[x][z]) bright++;
                }
        } while (bright < 3 || bright > size * size - 3);
        return m;
    }

    static int mismatch(boolean[][] a, boolean[][] b) {
        int n = 0;
        for (int x = 0; x < a.length; x++)
            for (int z = 0; z < a[x].length; z++) if (a[x][z] != b[x][z]) n++;
        return n;
    }
}
