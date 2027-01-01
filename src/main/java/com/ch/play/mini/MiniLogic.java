package com.ch.play.mini;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/** 미니게임 계산만 (서버 없이 테스트할 수 있게) */
final class MiniLogic {

    private MiniLogic() {}

    /** 섞어서 번갈아 두 팀으로 (인원 차이 최대 1) */
    static <T> List<List<T>> teams(List<T> players, Random r) {
        List<T> l = new ArrayList<>(players);
        Collections.shuffle(l, r);
        List<T> a = new ArrayList<>(), b = new ArrayList<>();
        for (int i = 0; i < l.size(); i++) (i % 2 == 0 ? a : b).add(l.get(i));
        return List.of(a, b);
    }

    /** 처음 술래 수: 5명당 1명 (최소 1, 도망자는 최소 1명 남게) */
    static int taggers(int n) {
        if (n <= 1) return n;
        return Math.max(1, Math.min(n - 1, n / 5));
    }

    /** 눈싸움 결과: 1 = 빨강 승, 2 = 파랑 승, 0 = 무승부 */
    static int snowWinner(int red, int blue) {
        return red > blue ? 1 : blue > red ? 2 : 0;
    }

    /** 술래잡기: 시간이 다 됐거나 도망자가 0명이면 끝. 반환 1 = 도망자 승, 2 = 술래 승, 0 = 아직 */
    static int tagResult(int runnersLeft, boolean timeUp) {
        if (runnersLeft <= 0) return 2;
        return timeUp ? 1 : 0;
    }

    /** 오늘 보상 받을 수 있는지 */
    static boolean canReward(int playedToday, int limit) {
        return limit <= 0 || playedToday < limit;
    }
}
