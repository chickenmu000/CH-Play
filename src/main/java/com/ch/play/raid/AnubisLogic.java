package com.ch.play.raid;

import java.util.*;

/** 아누비스 기믹의 계산만 모아둔 곳 (서버 없이 테스트할 수 있게 Bukkit 을 안 써요) */
final class AnubisLogic {

    private AnubisLogic() {}

    // ------------------------------------------------------------ 모래시계

    /** 모래시계 하나: 전체 시간 · 남은 시간 (ms) */
    static final class Glass {
        final long total;
        long left;

        Glass(long total, long left) {
            this.total = total;
            this.left = left;
        }

        /** 뒤집기: 남은 = 전체 − 남은 */
        void flip() {
            left = total - left;
        }

        /** 시간이 흘러요. 다 떨어지면 true */
        boolean run(long ms) {
            left -= ms;
            return left <= 0;
        }
    }

    /** 사람 수에 맞춘 반지름 (혼자면 가깝게) */
    static double glassRadius(int people) {
        return people <= 1 ? 4 : 5;
    }

    /** 사람 수에 맞춘 모래시계들 */
    static List<Glass> glasses(Random rnd, int people) {
        List<Glass> l = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            long total = people <= 1 ? 19000 + rnd.nextInt(4) * 1000L : 17000 + rnd.nextInt(5) * 1000L;
            long left = total * (70 + rnd.nextInt(31)) / 100;
            l.add(new Glass(total, left));
        }
        return l;
    }

    // ------------------------------------------------------------ 상형문자 짝맞추기

    /** 타일 12장 → 그림 번호 (0~5 가 두 번씩) */
    static int[] deck(Random rnd) {
        List<Integer> l = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            l.add(i);
            l.add(i);
        }
        Collections.shuffle(l, rnd);
        int[] d = new int[12];
        for (int i = 0; i < 12; i++) d[i] = l.get(i);
        return d;
    }

    // ------------------------------------------------------------ 스핑크스 수열

    /** 보여주는 높이들 · 정답 · 보기 4개 (정답 포함, 서로 다름) */
    record Riddle(int[] shown, int answer, int[] options) {}

    static final int MAX_H = 16;

    static Riddle riddle(Random rnd, int level) {
        for (int tries = 0; tries < 10000; tries++) {
            int[] seq = makeSeq(rnd, level);
            if (seq == null) continue;
            boolean ok = true;
            for (int v : seq) if (v < 1 || v > MAX_H) ok = false;
            if (!ok) continue;
            int[] shown = Arrays.copyOf(seq, seq.length - 1);
            int ans = seq[seq.length - 1];
            // 다른 규칙으로도 맞아 보이는 값은 보기에서 빼요 (정답이 하나만 되게)
            Set<Integer> other = predictions(shown);
            other.remove(ans);
            Set<Integer> opts = new LinkedHashSet<>();
            opts.add(ans);
            int[] near = {ans - 1, ans + 1, ans - 2, ans + 2, shown[shown.length - 1], shown[shown.length - 1] + (shown[shown.length - 1] - shown[shown.length - 2]), ans + 3, ans - 3};
            List<Integer> cand = new ArrayList<>();
            for (int v : near) if (v >= 1 && v <= MAX_H && v != ans && !other.contains(v)) cand.add(v);
            Collections.shuffle(cand, rnd);
            for (int v : cand) {
                if (opts.size() >= 4) break;
                opts.add(v);
            }
            if (opts.size() < 4) continue;
            List<Integer> o = new ArrayList<>(opts);
            Collections.shuffle(o, rnd);
            int[] options = new int[4];
            for (int i = 0; i < 4; i++) options[i] = o.get(i);
            return new Riddle(shown, ans, options);
        }
        throw new IllegalStateException("수열을 못 만들었어요");
    }

    /** 보여준 값에 딱 맞는 여러 규칙이 내놓는 다음 값들 */
    static Set<Integer> predictions(int[] s) {
        Set<Integer> p = new HashSet<>();
        int n = s.length;
        // 같은 차이
        boolean ar = true;
        for (int i = 2; i < n; i++) if (s[i] - s[i - 1] != s[1] - s[0]) ar = false;
        if (ar) p.add(s[n - 1] + (s[1] - s[0]));
        // 같은 비율
        boolean ge = s[0] != 0;
        for (int i = 1; i < n && ge; i++) if (s[i - 1] == 0 || s[i] * s[0] != s[i - 1] * s[1] || s[i] % s[i - 1] != 0) ge = false;
        if (ge && s[0] != 0 && s[1] % s[0] == 0) p.add(s[n - 1] * (s[1] / s[0]));
        // 앞 두 개의 합
        if (n >= 3) {
            boolean fb = true;
            for (int i = 2; i < n; i++) if (s[i] != s[i - 1] + s[i - 2]) fb = false;
            if (fb) p.add(s[n - 1] + s[n - 2]);
        }
        // 차이가 번갈아
        if (n >= 4) {
            boolean al = true;
            for (int i = 3; i < n; i++) if (s[i] - s[i - 1] != s[i - 2] - s[i - 3]) al = false;
            if (al) p.add(s[n - 1] + (s[n - 2] - s[n - 3]));
        }
        // 차이가 일정하게 늘어요
        if (n >= 3) {
            boolean sd = true;
            for (int i = 3; i < n; i++) if ((s[i] - s[i - 1]) - (s[i - 1] - s[i - 2]) != (s[2] - s[1]) - (s[1] - s[0])) sd = false;
            if (sd) p.add(s[n - 1] + (s[n - 1] - s[n - 2]) + ((s[2] - s[1]) - (s[1] - s[0])));
        }
        return p;
    }

    /** 마지막 값이 정답. 단계가 올라갈수록 어려운 종류 */
    private static int[] makeSeq(Random rnd, int level) {
        int[] pick = level <= 1 ? new int[]{0, 1} : level == 2 ? new int[]{0, 2, 3} : new int[]{2, 3, 4};
        int kind = pick[rnd.nextInt(pick.length)];
        switch (kind) {
            case 0 -> { // 같은 만큼 늘기 · 줄기
                int d = (1 + rnd.nextInt(3)) * (rnd.nextBoolean() ? 1 : -1);
                int a = d > 0 ? 1 + rnd.nextInt(3) : 10 + rnd.nextInt(6);
                return new int[]{a, a + d, a + 2 * d, a + 3 * d, a + 4 * d};
            }
            case 1 -> { // 두 배 (4개 보여줘서 다른 규칙과 헷갈리지 않게)
                return new int[]{1, 2, 4, 8, 16};
            }
            case 2 -> { // 피보나치
                int a = 1 + rnd.nextInt(2), b = a + rnd.nextInt(2);
                int[] s = new int[5];
                s[0] = a;
                s[1] = b;
                for (int i = 2; i < 5; i++) s[i] = s[i - 1] + s[i - 2];
                return s;
            }
            case 3 -> { // +1, +2 번갈아
                int a = 1 + rnd.nextInt(2);
                int x = 1 + rnd.nextInt(2), y = x + 1;
                return new int[]{a, a + x, a + x + y, a + 2 * x + y, a + 2 * x + 2 * y, a + 3 * x + 2 * y};
            }
            default -> { // 늘어나는 차이 (+1, +2, +3, ...)
                int a = 1 + rnd.nextInt(2);
                return new int[]{a, a + 1, a + 3, a + 6, a + 10};
            }
        }
    }

    // ------------------------------------------------------------ 미라 행렬

    /** 줄 하나: 미라 위치들(줄 방향 좌표, 길이 LEN 안에서 돌아요) · 속도(칸/초, 부호가 방향) */
    record Lane(double[] start, double speed) {
        double at(int i, double sec) {
            return wrap(start[i] + speed * sec);
        }
    }

    static final double LEN = 22; // 줄 길이 (−11 ~ +11)
    static final double HIT = 0.8;

    static double wrap(double x) {
        double v = (x + LEN / 2) % LEN;
        if (v < 0) v += LEN;
        return v - LEN / 2;
    }

    static List<Lane> lanes(Random rnd, int count) {
        List<Lane> l = new ArrayList<>();
        for (int k = 0; k < count; k++) {
            int n = 2 + rnd.nextInt(2);           // 미라 2~3마리
            double spd = (1.6 + rnd.nextDouble() * 1.2) * (k % 2 == 0 ? 1 : -1);
            double[] s = new double[n];
            double off = rnd.nextDouble() * LEN;
            for (int i = 0; i < n; i++) s[i] = wrap(off + LEN * i / n);
            l.add(new Lane(s, spd));
        }
        return l;
    }

    /** x 자리에서 sec 초에 미라와 부딪히는지 */
    static boolean hit(Lane lane, double x, double sec) {
        for (int i = 0; i < lane.start().length; i++) {
            double d = Math.abs(lane.at(i, sec) - x);
            d = Math.min(d, LEN - d);
            if (d < HIT) return true;
        }
        return false;
    }
}
