package com.ch.play.raid;

import java.util.*;

/** 푸라카스 · 제우스 기믹의 계산만 모아둔 곳 (서버 없이 테스트할 수 있게 Bukkit 을 안 써요) */
final class AbyssLogic {

    private AbyssLogic() {}

    // ------------------------------------------------------------ 심연의 문

    static final int TO_LEDGE = -1, TO_PIT = -2;

    /** 땅 포탈 n개의 목적지: 다른 포탈 번호 · TO_LEDGE(딱 하나) · TO_PIT(함정 2개) */
    static int[] portals(Random rnd, int n) {
        int[] to = new int[n];
        List<Integer> idx = new ArrayList<>();
        for (int i = 0; i < n; i++) idx.add(i);
        Collections.shuffle(idx, rnd);
        to[idx.get(0)] = TO_LEDGE;
        to[idx.get(1)] = TO_PIT;
        to[idx.get(2)] = TO_PIT;
        for (int k = 3; k < n; k++) {
            int i = idx.get(k), j;
            do j = rnd.nextInt(n); while (j == i);
            to[i] = j;
        }
        return to;
    }

    // ------------------------------------------------------------ 심연의 자물쇠

    static final int COLORS = 5, SLOTS = 4;

    /** 서로 다른 색 4개 */
    static int[] code(Random rnd) {
        List<Integer> c = new ArrayList<>();
        for (int i = 0; i < COLORS; i++) c.add(i);
        Collections.shuffle(c, rnd);
        int[] s = new int[SLOTS];
        for (int i = 0; i < SLOTS; i++) s[i] = c.get(i);
        return s;
    }

    /** {자리·색 모두 맞음, 색만 맞음} (같은 색이 여러 번 나와도 맞게 셈) */
    static int[] score(int[] secret, int[] guess) {
        int exact = 0;
        int[] cs = new int[COLORS], cg = new int[COLORS];
        for (int i = 0; i < SLOTS; i++) {
            if (secret[i] == guess[i]) exact++;
            else {
                cs[secret[i]]++;
                cg[guess[i]]++;
            }
        }
        int color = 0;
        for (int k = 0; k < COLORS; k++) color += Math.min(cs[k], cg[k]);
        return new int[]{exact, color};
    }

    // ------------------------------------------------------------ 번개 사슬

    /** 피뢰침까지 거리 (사람 수가 적으면 가깝게, 한 칸 간격 3.5) */
    static double rodDistance(int people) {
        return Math.max(4, Math.min(15, 3.5 * (Math.max(1, people) + 1)));
    }

    /** 제우스(0,0) → 사람들 → 피뢰침까지 reach 칸 안으로 이어지는지 (제우스와 피뢰침이 바로 닿는 일은 없게 거리를 정해요) */
    static boolean chained(double[][] people, double rx, double rz, double reach) {
        boolean[] on = reached(people, reach);
        for (int i = 0; i < people.length; i++)
            if (on[i] && Math.hypot(people[i][0] - rx, people[i][1] - rz) <= reach) return true;
        return false;
    }

    /** 제우스와 이어진 사람 (피뢰침까지 못 갔을 때 맞는 사람) */
    static boolean[] reached(double[][] people, double reach) {
        int n = people.length;
        boolean[] seen = new boolean[n];
        Deque<double[]> q = new ArrayDeque<>();
        q.add(new double[]{0, 0});
        while (!q.isEmpty()) {
            double[] c = q.poll();
            for (int i = 0; i < n; i++)
                if (!seen[i] && Math.hypot(c[0] - people[i][0], c[1] - people[i][1]) <= reach) {
                    seen[i] = true;
                    q.add(people[i]);
                }
        }
        return seen;
    }

    // ------------------------------------------------------------ 신탁의 별자리

    /** 별자리 모양 하나 (가운데 기준 x,z) · 빠져도 티가 나는 별 번호 */
    record Shape(double[][] stars, int[] canMiss) {}

    static Shape shape(Random rnd) {
        switch (rnd.nextInt(3)) {
            case 0 -> { // 3×3 격자
                double[][] s = new double[9][];
                for (int i = 0; i < 9; i++) s[i] = new double[]{(i % 3 - 1) * 4.0, (i / 3 - 1) * 4.0};
                return new Shape(s, new int[]{1, 3, 4, 5, 7}); // 모서리는 늘 남겨서 격자 크기가 보이게
            }
            case 1 -> { // 원 8개
                double[][] s = new double[8][];
                for (int i = 0; i < 8; i++) s[i] = new double[]{Math.cos(Math.PI / 4 * i) * 7, Math.sin(Math.PI / 4 * i) * 7};
                return new Shape(s, new int[]{0, 1, 2, 3, 4, 5, 6, 7});
            }
            default -> { // 십자 (가운데 + 팔 2칸씩) — 끝은 빠지면 티가 안 나서 안쪽만
                double[][] s = new double[9][];
                s[0] = new double[]{0, 0};
                int k = 1;
                for (int[] d : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}})
                    for (int j = 1; j <= 2; j++) s[k++] = new double[]{d[0] * 3.5 * j, d[1] * 3.5 * j};
                return new Shape(s, new int[]{0, 1, 3, 5, 7});
            }
        }
    }

    // ------------------------------------------------------------ 천둥 세기

    /** 기둥마다 맞는 횟수 (가장 많이 맞은 기둥이 딱 하나) → 번개 순서 */
    static List<Integer> thunder(Random rnd, int pillars, int level) {
        while (true) {
            int[] c = new int[pillars];
            int total = 0;
            for (int i = 0; i < pillars; i++) {
                c[i] = 2 + rnd.nextInt(3 + level);
                total += c[i];
            }
            int max = 0, cnt = 0, second = 0;
            for (int v : c) max = Math.max(max, v);
            for (int v : c) if (v == max) cnt++;
            for (int v : c) if (v < max) second = Math.max(second, v);
            if (cnt != 1 || max - second < 1 || total > 26) continue;
            List<Integer> seq = new ArrayList<>();
            for (int i = 0; i < pillars; i++) for (int k = 0; k < c[i]; k++) seq.add(i);
            Collections.shuffle(seq, rnd);
            return seq;
        }
    }

    static int most(List<Integer> seq, int pillars) {
        int[] c = new int[pillars];
        for (int v : seq) c[v]++;
        int best = 0;
        for (int i = 1; i < pillars; i++) if (c[i] > c[best]) best = i;
        return best;
    }

    // ------------------------------------------------------------ 올림포스의 계단

    /** 칸 9개 중 순서 (바로 같은 칸이 두 번 나오지 않아요) */
    static int[] stairs(Random rnd, int len) {
        int[] s = new int[len];
        for (int i = 0; i < len; i++) {
            int v;
            do v = rnd.nextInt(9); while (i > 0 && v == s[i - 1]);
            s[i] = v;
        }
        return s;
    }
}
