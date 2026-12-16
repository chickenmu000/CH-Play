package com.ch.play.pal;

import java.util.UUID;

/** 플레이어가 잡은 펠 한 마리 */
public final class OwnedPal {
    public final UUID id;
    public final String type;
    public String nick = "";
    /** 일하는 작업장 (없으면 "") */
    public String station = "";
    /** 배고픔 (100 = 배부름) */
    public double hunger = 100;
    /** 탑승 속도 1~100 (0 = 아직 안 정함) */
    public int speed;
    /** 잡을 때의 레벨 (높을수록 배고픔이 천천히 줄어요) */
    public int level = 1;
    /** 친밀도 (산책 · 쓰다듬기, 100마다 1레벨, 최대 1000) */
    public int affinity;
    /** 피로도 0~100 · 자는 중 · 마지막으로 계산한 때 */
    public double fatigue;
    public boolean sleeping;
    public long fatigueAt;
    public final long caughtAt;
    /** 특성 (traits.yml 의 ID) */
    public final java.util.List<String> traits = new java.util.ArrayList<>();

    public OwnedPal(UUID id, String type, long caughtAt) {
        this.id = id;
        this.type = type;
        this.caughtAt = caughtAt;
    }
}
