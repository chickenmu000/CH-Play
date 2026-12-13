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
    public final long caughtAt;

    public OwnedPal(UUID id, String type, long caughtAt) {
        this.id = id;
        this.type = type;
        this.caughtAt = caughtAt;
    }
}
