package com.ch.play.land;

import com.ch.play.CHPlay;
import com.ch.play.Text;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;

/** 거주구역 관리: 땅 목록 (이동 · 가격 · 주인 초기화 · 삭제) */
public final class LandAdminGui implements InventoryHolder {

    private final CHPlay plugin;
    private final Inventory inventory;
    private int page;
    private final List<Integer> ids = new ArrayList<>();

    public LandAdminGui(CHPlay plugin, int page) {
        this.plugin = plugin;
        this.page = page;
        this.inventory = Bukkit.createInventory(this, 54, Text.c("&8거주구역 관리"));
        render();
    }

    @Override
    public Inventory getInventory() { return inventory; }

    public void render() {
        inventory.clear();
        ids.clear();
        List<Plot> all = new ArrayList<>(plugin.plots().all());
        int pages = Math.max(1, (all.size() + 44) / 45);
        page = Math.max(0, Math.min(page, pages - 1));
        for (int i = 0; i < 45; i++) {
            int idx = page * 45 + i;
            if (idx >= all.size()) break;
            Plot p = all.get(idx);
            ids.add(p.id);
            inventory.setItem(i, Text.item(p.owned() ? Material.FILLED_MAP : Material.MAP, (p.owned() ? "&a" : "&e") + "땅 " + p.label(), List.of(
                    "&7주인: &f" + (p.owned() ? p.ownerName : "없음 (판매 중)"),
                    "&7크기: &f" + p.sizeX() + " x " + p.sizeZ() + "  &7월드: &f" + p.world,
                    "&7위치: &f" + p.minX + ", " + p.minZ + " ~ " + p.maxX + ", " + p.maxZ,
                    "&7가격: &f땅문서 1장" + (p.price > 0 ? " + " + Text.money(p.price) + " 골드" : ""),
                    "",
                    "&e좌클릭: 이동",
                    "&e우클릭: 가격 입력",
                    "&e쉬프트+좌클릭: 주인 없애기 (다시 판매)",
                    "&c쉬프트+우클릭: 땅 삭제")));
        }
        if (page > 0) inventory.setItem(48, Text.item(Material.ARROW, "&7◀ 이전 쪽", List.of()));
        if (page < pages - 1) inventory.setItem(50, Text.item(Material.ARROW, "&7다음 쪽 ▶", List.of()));
        long owned = all.stream().filter(Plot::owned).count();
        inventory.setItem(49, Text.item(Material.KNOWLEDGE_BOOK, "&f땅 " + all.size() + "개 &7(팔림 " + owned + ")", List.of(
                "&7/거주구역 도구 → 모서리 두 곳 클릭",
                "&7/거주구역 생성 [가격] : 그 범위를 땅 하나로",
                "&7/거주구역 나누기 <칸크기> [길폭] [가격] : 여러 칸으로",
                "&7/거주구역 땅문서 [개수] [닉] : 땅문서 지급",
                "&7/거주구역 땅문서모양 : 손에 든 아이템 모양으로")));
    }

    public void click(Player p, int slot, ClickType click) {
        if (slot == 48) { page--; render(); return; }
        if (slot == 50) { page++; render(); return; }
        if (slot < 0 || slot >= ids.size()) return;
        Plot plot = plugin.plots().get(ids.get(slot));
        if (plot == null) return;
        switch (click) {
            case SHIFT_RIGHT -> {
                plugin.plots().remove(plot);
                plugin.plots().save();
                plugin.msg(p, "땅 " + plot.label() + " 을(를) 지웠어요.");
                render();
            }
            case SHIFT_LEFT -> {
                plot.owner = null;
                plot.ownerName = "";
                plot.trusted.clear();
                plot.home = null;
                plugin.plots().save();
                plugin.msg(p, "땅 " + plot.label() + " 의 주인을 없앴어요. (다시 판매)");
                render();
            }
            case RIGHT -> plugin.chat().ask(p, "&f" + plot.label() + " 가격(골드)을 입력하세요. &7(0 = 땅문서만)", t -> {
                plot.price = Math.max(0, Double.parseDouble(t.replace(",", "")));
                plugin.plots().save();
            }, () -> { render(); p.openInventory(inventory); });
            default -> {
                org.bukkit.Location l = plot.spawn();
                if (l != null) {
                    p.closeInventory();
                    p.teleport(l);
                }
            }
        }
    }
}
