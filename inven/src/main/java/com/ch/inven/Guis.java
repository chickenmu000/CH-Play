package com.ch.inven;

import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

import java.util.UUID;

/** 화면 종류 */
final class Guis {
    private Guis() {}

    /** 인벤토리 보기 (온라인: 실시간, 오프라인: 마지막 기록 + 다음 접속 때 적용) */
    static final class InvView implements InventoryHolder {
        final UUID target;
        final String name;
        final boolean online, edit;
        Inventory inv;
        long lastEdit;
        boolean changed;
        InvView(UUID target, String name, boolean online, boolean edit) {
            this.target = target;
            this.name = name;
            this.online = online;
            this.edit = edit;
        }
        @Override public Inventory getInventory() { return inv; }
    }

    /** 엔더상자 보기 (오프라인 · 보기 전용일 때) */
    static final class EnderView implements InventoryHolder {
        final UUID target;
        final String name;
        final boolean online, edit;
        Inventory inv;
        boolean changed;
        EnderView(UUID target, String name, boolean online, boolean edit) {
            this.target = target;
            this.name = name;
            this.online = online;
            this.edit = edit;
        }
        @Override public Inventory getInventory() { return inv; }
    }

    /** 백업 목록 */
    static final class ListView implements InventoryHolder {
        final UUID target;
        final String name;
        int page;
        Snapshot.Reason filter; // null = 전체
        java.util.List<Snapshot> shown = new java.util.ArrayList<>();
        Inventory inv;
        ListView(UUID target, String name) {
            this.target = target;
            this.name = name;
        }
        @Override public Inventory getInventory() { return inv; }
    }

    /** 백업 하나 보기 */
    static final class SnapView implements InventoryHolder {
        final UUID target;
        final String name;
        final Snapshot snap;
        final boolean ender;
        final ListView back;
        Inventory inv;
        SnapView(UUID target, String name, Snapshot snap, boolean ender, ListView back) {
            this.target = target;
            this.name = name;
            this.snap = snap;
            this.ender = ender;
            this.back = back;
        }
        @Override public Inventory getInventory() { return inv; }
    }
}
