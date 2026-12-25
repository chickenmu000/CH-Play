package com.ch.play.raid;

import com.ch.play.CHPlay;
import com.ch.play.Text;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.*;
import java.util.function.Consumer;

/**
 * 레이드 설정 GUI (/레이드관리)
 *  첫 화면: 레이드 11개 + 전체 설정 (하루 횟수 · 최소 인원 · 앞 단계 필요 · 횟수 초기화)
 *  레이드 화면: 경기장 · 보스 위치 · 포탈 막대기 · 이동 · 체력 · 줄 · 권장 레벨 · 골드 · 시간 · 보상 · 테스트 입장 · 강제 종료
 */
public final class RaidAdmin implements Listener {

    private static final Material[] ICONS = {Material.SCULK_SHRIEKER, Material.WITHER_SKELETON_SKULL, Material.DRAGON_HEAD,
            Material.SKELETON_SKULL, Material.SPIDER_EYE, Material.MAGMA_CREAM, Material.COBBLESTONE, Material.GOLD_BLOCK,
            Material.NETHERITE_AXE, Material.CRYING_OBSIDIAN, Material.LIGHTNING_ROD};

    private static final class Holder implements InventoryHolder {
        Inventory inv;
        String raid; // null = 첫 화면

        @Override
        public Inventory getInventory() {
            return inv;
        }
    }

    private final CHPlay plugin;
    private final RaidService raids;
    private final NamespacedKey wandKey;
    private final Map<UUID, Consumer<String>> asking = new HashMap<>();

    public RaidAdmin(CHPlay plugin, RaidService raids) {
        this.plugin = plugin;
        this.raids = raids;
        this.wandKey = new NamespacedKey(plugin, "raid_portal_wand");
    }

    private static ItemStack icon(Material m, String name, List<String> lore) {
        ItemStack it = Text.item(m, name, lore);
        ItemMeta meta = it.getItemMeta();
        meta.addItemFlags(org.bukkit.inventory.ItemFlag.values());
        it.setItemMeta(meta);
        return it;
    }

    private static String loc(Location l) {
        return l == null || l.getWorld() == null ? "&c설정 안 됨" : "&f" + l.getWorld().getName() + " " + l.getBlockX() + ", " + l.getBlockY() + ", " + l.getBlockZ();
    }

    // ------------------------------------------------------------------ 첫 화면

    public void openMain(Player p) {
        Holder h = new Holder();
        h.inv = Bukkit.createInventory(h, 54, Text.c("&8레이드 관리"));
        int i = 0;
        for (RaidService.Def d : raids.defs.values()) {
            if (i >= 36) break;
            boolean ready = d.arena != null && d.bossAt != null && raids.portalReady();
            List<String> lore = new ArrayList<>();
            lore.add("&7보스: &f" + d.boss);
            lore.add("&7체력 &f" + String.format("%,d", (long) d.hp) + " &8· &7" + d.lines + "줄 &8· &7권장 " + gearText(d));
            lore.add("&7골드 &f" + String.format("%,d", (long) d.gold) + " &8· &7제한 " + d.time / 60 + "분 &8· &7보상 " + d.rewards.size() + "개");
            lore.add("");
            lore.add((d.arena != null ? "&a✔" : "&c✘") + " &7경기장  " + (d.bossAt != null ? "&a✔" : "&c✘") + " &7보스 위치");
            if (raids.runs.containsKey(d.id)) lore.add("&6● 지금 진행 중");
            lore.add("");
            lore.add("&e클릭해서 설정");
            h.inv.setItem(i, icon(ICONS[i % ICONS.length], (ready ? "&a" : "&c") + d.order + ". " + d.stage, lore));
            i++;
        }
        ItemStack glass = icon(Material.GRAY_STAINED_GLASS_PANE, " ", List.of());
        for (int s = 36; s < 45; s++) h.inv.setItem(s, glass);
        var c = plugin.getConfig();
        h.inv.setItem(45, icon(Material.CLOCK, "&e하루 클리어 횟수 &f" + raids.dailyMax(), List.of("&7좌클릭 +1 · 우클릭 -1", "&8실패는 안 세요")));
        h.inv.setItem(46, icon(Material.PLAYER_HEAD, "&e최소 파티 인원 &f" + raids.minParty(), List.of("&7좌클릭 +1 · 우클릭 -1", "&8최대 4명")));
        boolean prev = c.getBoolean("raid.require-previous", true);
        h.inv.setItem(47, icon(prev ? Material.LIME_DYE : Material.GRAY_DYE, "&e앞 단계 클리어해야 다음 입장 " + (prev ? "&a켜짐" : "&7꺼짐"), List.of("&7클릭해서 바꾸기")));
        h.inv.setItem(49, icon(Material.BARRIER, "&c닫기", List.of()));
        String gp = !raids.portalReady() ? "&c설정 안 됨" : "&f" + raids.portalWorld + " " + Arrays.toString(raids.portal1) + " ~ " + Arrays.toString(raids.portal2);
        h.inv.setItem(51, icon(Material.END_PORTAL_FRAME, "&d통합 입장 포탈", List.of(gp, "", "&7클릭: 포탈 막대기 받기",
                "&7막대기로 블록 좌클릭 = 모서리 1, 우클릭 = 모서리 2", "&8모든 레이드가 이 포탈 하나로 들어가요")));
        h.inv.setItem(53, icon(Material.WATER_BUCKET, "&b플레이어 오늘 횟수 초기화", List.of("&7클릭 → 채팅에 이름 입력")));
        p.openInventory(h.inv);
    }

    // ------------------------------------------------------------------ 레이드 화면

    void openRaid(Player p, RaidService.Def d) {
        Holder h = new Holder();
        h.raid = d.id;
        h.inv = Bukkit.createInventory(h, 54, Text.c("&8레이드 · " + d.stage));
        ItemStack glass = icon(Material.GRAY_STAINED_GLASS_PANE, " ", List.of());
        for (int s = 0; s < 9; s++) h.inv.setItem(s, glass);
        for (int s = 45; s < 54; s++) h.inv.setItem(s, glass);
        h.inv.setItem(4, icon(ICONS[Math.max(0, d.order - 1) % ICONS.length], "&6" + d.order + ". " + d.stage, List.of("&7보스: &f" + d.boss, "&8MythicMobs: " + d.mob)));

        h.inv.setItem(10, icon(Material.RED_BED, "&e경기장 위치", List.of(loc(d.arena), "", "&7좌클릭: 지금 내 위치로 저장", "&7우클릭: 거기로 이동")));
        h.inv.setItem(11, icon(Material.WITHER_ROSE, "&e보스 위치", List.of(loc(d.bossAt), "", "&7좌클릭: 지금 내 위치로 저장", "&7우클릭: 거기로 이동")));
        h.inv.setItem(12, icon(Material.END_PORTAL_FRAME, "&7입장 포탈", List.of("&7모든 레이드가 통합 포탈 하나를 써요", "&8첫 화면 '통합 입장 포탈' 에서 정해요")));

        h.inv.setItem(19, num(Material.RED_DYE, "체력", String.format("%,d", (long) d.hp), "50,000"));
        h.inv.setItem(20, num(Material.PAPER, "체력바 줄 수", d.lines + "줄", "5"));
        h.inv.setItem(21, icon(Material.NETHERITE_CHESTPLATE, "&e권장 장비 &f" + gearText(d), List.of(
                "&7장비 5개(무기 + 방어구 4) 평균이 이보다 낮으면", "&7피해량 · 치유량이 줄어요 (1점당 3%, 최대 90%)",
                "&8점수: 등급 × 20 + 강화 (숙련자 +10 = 30)", "", "&7좌클릭 +1 · 우클릭 -1",
                "&7쉬프트 클릭: 채팅에 입력 (예: 숙련자 10, 0 = 끄기)")));
        h.inv.setItem(22, num(Material.GOLD_INGOT, "클리어 골드 (1인)", String.format("%,d", (long) d.gold), "1,000"));
        h.inv.setItem(23, num(Material.CLOCK, "제한 시간", d.time / 60 + "분 " + d.time % 60 + "초", "60초"));
        h.inv.setItem(24, num(Material.AMETHYST_SHARD, "장신구 목걸이 확률 (1인)", fmtPct(d.neckChance), "5%"));
        h.inv.setItem(25, num(Material.GOLD_NUGGET, "장신구 반지 확률 (1인)", fmtPct(d.ringChance), "5%"));
        h.inv.setItem(26, icon(Material.EMERALD, "&d장신구 미리 받기", List.of("&7이 레이드 장신구 (목걸이 + 반지) 를", "&7랜덤 옵션으로 하나씩 받아요 (확인용)")));

        h.inv.setItem(15, icon(Material.TARGET, "&a테스트 입장", List.of("&7혼자 바로 들어가요", "&7(인원 · 하루 횟수 · 앞 단계 무시)", "&8클리어해도 횟수 · 보상 없음")));
        boolean running = raids.runs.containsKey(d.id);
        h.inv.setItem(16, icon(running ? Material.TNT : Material.GRAY_DYE, running ? "&c강제 종료" : "&7진행 중 아님", List.of(running ? "&7클릭하면 실패로 끝내요" : "")));

        h.inv.setItem(27, icon(Material.CHEST, "&6보상 아이템 &7(아래 칸)", List.of("&7아이템을 들고 빈칸을 클릭하면 추가",
                "&7좌클릭 +10% · 우클릭 -10%", "&7쉬프트 클릭: 삭제", "&8골드는 위에서 따로 정해요")));
        for (int i = 0; i < 16; i++) {
            int slot = i < 8 ? 28 + i : 37 + (i - 8);
            if (i < d.rewards.size()) {
                RaidService.Reward r = d.rewards.get(i);
                ItemStack show = r.item.clone();
                ItemMeta m = show.getItemMeta();
                List<net.kyori.adventure.text.Component> lore = m.lore() == null ? new ArrayList<>() : new ArrayList<>(m.lore());
                lore.add(Text.c(""));
                lore.add(Text.c("&e확률 " + trim(r.chance) + "%"));
                lore.add(Text.c("&7좌클릭 +10% · 우클릭 -10% · 쉬프트 클릭 삭제"));
                m.lore(lore);
                show.setItemMeta(m);
                h.inv.setItem(slot, show);
            }
        }
        h.inv.setItem(49, icon(Material.ARROW, "&f뒤로", List.of()));
        p.openInventory(h.inv);
    }

    private static String trim(double v) {
        return v == Math.floor(v) ? String.valueOf((long) v) : String.format("%.1f", v);
    }

    private static String fmtPct(double v) {
        return (v == Math.rint(v) ? String.valueOf((long) v) : String.valueOf(v)) + "%";
    }

    private static ItemStack num(Material m, String name, String value, String step) {
        return icon(m, "&e" + name + " &f" + value, List.of("&7좌클릭 +" + step + " · 우클릭 -" + step, "&7쉬프트 클릭: 채팅에 숫자 입력"));
    }

    /** 보상 칸 슬롯 → 번호 */
    private static int rewardIndex(int slot) {
        if (slot >= 28 && slot <= 35) return slot - 28;
        if (slot >= 37 && slot <= 44) return 8 + slot - 37;
        return -1;
    }

    // ------------------------------------------------------------------ 클릭

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof Holder) e.setCancelled(true);
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder() instanceof Holder h)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p) || !p.hasPermission("chplay.admin")) return;
        if (e.getClickedInventory() != e.getView().getTopInventory()) return;
        int slot = e.getRawSlot();
        ClickType ct = e.getClick();
        var c = plugin.getConfig();
        if (h.raid == null) {
            List<RaidService.Def> list = new ArrayList<>(raids.defs.values());
            if (slot < list.size() && slot < 36) {
                openRaid(p, list.get(slot));
                return;
            }
            switch (slot) {
                case 45 -> {
                    c.set("raid.daily-clears", Math.max(1, raids.dailyMax() + (ct.isRightClick() ? -1 : 1)));
                    plugin.saveConfig();
                    openMain(p);
                }
                case 46 -> {
                    c.set("raid.min-party", Math.max(1, Math.min(4, raids.minParty() + (ct.isRightClick() ? -1 : 1))));
                    plugin.saveConfig();
                    openMain(p);
                }
                case 47 -> {
                    c.set("raid.require-previous", !c.getBoolean("raid.require-previous", true));
                    plugin.saveConfig();
                    openMain(p);
                }
                case 49 -> p.closeInventory();
                case 51 -> {
                    p.getInventory().addItem(wand());
                    p.closeInventory();
                    plugin.msg(p, "&e통합 포탈 막대기를 받았어요. &7블록 좌클릭 = 모서리 1, 우클릭 = 모서리 2");
                }
                case 53 -> ask(p, "&b오늘 횟수를 초기화할 플레이어 이름을 채팅에 입력하세요. &7(취소: 취소)", text -> {
                    OfflinePlayer op = Bukkit.getOfflinePlayer(text.trim());
                    raids.data.set(op.getUniqueId() + ".count", 0);
                    raids.saveData();
                    plugin.msg(p, "&a" + text.trim() + "의 오늘 횟수를 초기화했어요.");
                    openMain(p);
                });
                default -> {
                }
            }
            return;
        }
        RaidService.Def d = raids.defs.get(h.raid);
        if (d == null) {
            openMain(p);
            return;
        }
        int ri = rewardIndex(slot);
        if (ri >= 0) {
            ItemStack cursor = e.getCursor();
            if (ri < d.rewards.size()) {
                RaidService.Reward r = d.rewards.get(ri);
                if (ct.isShiftClick()) d.rewards.remove(ri);
                else {
                    double ch = Math.max(1, Math.min(100, r.chance + (ct.isRightClick() ? -10 : 10)));
                    d.rewards.set(ri, new RaidService.Reward(r.item, ch));
                }
            } else if (cursor != null && !cursor.getType().isAir()) {
                d.rewards.add(new RaidService.Reward(cursor.clone(), 100));
                plugin.msg(p, "&a보상을 추가했어요. &7(확률 100%, 클릭해서 조절)");
            } else return;
            raids.save();
            openRaid(p, d);
            return;
        }
        int sign = ct.isRightClick() ? -1 : 1;
        switch (slot) {
            case 10, 11 -> {
                if (ct.isRightClick()) {
                    Location l = slot == 10 ? d.arena : d.bossAt;
                    if (l != null && l.getWorld() != null) {
                        p.closeInventory();
                        p.teleport(l);
                    }
                    return;
                }
                if (slot == 10) d.arena = p.getLocation();
                else d.bossAt = p.getLocation();
                raids.save();
                plugin.msg(p, "&a" + (slot == 10 ? "경기장" : "보스") + " 위치를 저장했어요.");
                openRaid(p, d);
            }
            case 19 -> number(p, d, ct, "체력", v -> d.hp = Math.max(1000, v), () -> d.hp = Math.max(1000, d.hp + sign * 50000));
            case 20 -> number(p, d, ct, "줄 수", v -> d.lines = (int) Math.max(1, v), () -> d.lines = Math.max(1, d.lines + sign * 5));
            case 21 -> {
                if (ct.isShiftClick()) {
                    ask(p, "&b" + d.stage + " · 권장 장비 &7를 채팅에 입력하세요. 예) &f숙련자 10 &7/ 끄기: &f0 &7(취소: 취소)", text -> {
                        int v = raids.gearCheck == null ? -1 : raids.gearCheck.parse(text);
                        if (v < 0) plugin.msg(p, "&c못 읽었어요. 예) 숙련자 10");
                        else {
                            d.gear = v;
                            raids.save();
                            plugin.msg(p, "&a저장했어요: " + gearText(d));
                        }
                        openRaid(p, d);
                    });
                    return;
                }
                d.gear = Math.max(0, d.gear + sign);
                raids.save();
                openRaid(p, d);
            }
            case 22 -> number(p, d, ct, "골드", v -> d.gold = Math.max(0, v), () -> d.gold = Math.max(0, d.gold + sign * 1000));
            case 23 -> number(p, d, ct, "제한 시간(초)", v -> d.time = (int) Math.max(60, v), () -> d.time = Math.max(60, d.time + sign * 60));
            case 26 -> {
                if (raids.accessories == null) {
                    plugin.msg(p, "&cCH-RPGcore 가 없어서 장신구를 만들 수 없어요.");
                    return;
                }
                p.getInventory().addItem(raids.accessories.make(d, true), raids.accessories.make(d, false));
                plugin.msg(p, "&a" + d.stage + " 장신구를 받았어요.");
            }
            case 24 -> number(p, d, ct, "목걸이 확률(%)", v -> d.neckChance = Math.max(0, Math.min(100, v)), () -> d.neckChance = Math.max(0, Math.min(100, d.neckChance + sign * 5)));
            case 25 -> number(p, d, ct, "반지 확률(%)", v -> d.ringChance = Math.max(0, Math.min(100, v)), () -> d.ringChance = Math.max(0, Math.min(100, d.ringChance + sign * 5)));
            case 15 -> {
                if (raids.runs.containsKey(d.id)) {
                    plugin.msg(p, "&c지금 다른 파티가 진행 중이에요.");
                    return;
                }
                if (d.arena == null || d.bossAt == null) {
                    plugin.msg(p, "&c경기장과 보스 위치를 먼저 정해 주세요.");
                    return;
                }
                if (raids.inRaid(p.getUniqueId())) return;
                p.closeInventory();
                raids.start(d, List.of(p), true);
                plugin.msg(p, "&a테스트 입장! &7(/레이드 떠나기 로 나가요)");
            }
            case 16 -> {
                RaidService.Run r = raids.runs.get(d.id);
                if (r != null) {
                    raids.finish(r, false, "관리자가 종료했어요", false);
                    plugin.msg(p, "&7강제 종료했어요.");
                }
                openRaid(p, d);
            }
            case 49 -> openMain(p);
            default -> {
            }
        }
    }

    private void number(Player p, RaidService.Def d, ClickType ct, String what, java.util.function.DoubleConsumer set, Runnable step) {
        if (ct.isShiftClick()) {
            ask(p, "&b" + d.stage + " · " + what + " &7값을 채팅에 숫자로 입력하세요. (취소: 취소)", text -> {
                try {
                    set.accept(Double.parseDouble(text.replace(",", "").trim()));
                    raids.save();
                    plugin.msg(p, "&a저장했어요.");
                } catch (NumberFormatException ex) {
                    plugin.msg(p, "&c숫자가 아니에요.");
                }
                openRaid(p, d);
            });
            return;
        }
        step.run();
        raids.save();
        openRaid(p, d);
    }

    private void ask(Player p, String prompt, Consumer<String> then) {
        asking.put(p.getUniqueId(), then);
        p.closeInventory();
        plugin.msg(p, prompt);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onChat(AsyncChatEvent e) {
        Consumer<String> c = asking.remove(e.getPlayer().getUniqueId());
        if (c == null) return;
        e.setCancelled(true);
        String text = PlainTextComponentSerializer.plainText().serialize(e.message());
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (text.trim().equals("취소")) {
                plugin.msg(e.getPlayer(), "&7취소했어요.");
                return;
            }
            c.accept(text);
        });
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        asking.remove(e.getPlayer().getUniqueId());
    }

    // ------------------------------------------------------------------ 포탈 막대기

    private ItemStack wand() {
        ItemStack it = Text.item(Material.BLAZE_ROD, "&6레이드 통합 포탈 막대기", List.of("&7블록 좌클릭: 모서리 1", "&7블록 우클릭: 모서리 2", "&8다 쓰면 버리세요"));
        ItemMeta m = it.getItemMeta();
        m.getPersistentDataContainer().set(wandKey, PersistentDataType.STRING, "*");
        m.setEnchantmentGlintOverride(true);
        it.setItemMeta(m);
        return it;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onWand(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND || e.getItem() == null || !e.getItem().hasItemMeta()) return;
        String id = e.getItem().getItemMeta().getPersistentDataContainer().get(wandKey, PersistentDataType.STRING);
        if (id == null) return;
        e.setCancelled(true);
        Player p = e.getPlayer();
        Block b = e.getClickedBlock();
        if (b == null || !p.hasPermission("chplay.admin")) return;
        int[] pos = {b.getX(), b.getY(), b.getZ()};
        raids.portalWorld = b.getWorld().getName();
        boolean first = e.getAction() == Action.LEFT_CLICK_BLOCK;
        if (first) raids.portal1 = pos;
        else if (e.getAction() == Action.RIGHT_CLICK_BLOCK) raids.portal2 = pos;
        else return;
        raids.save();
        p.sendActionBar(Text.c("&a통합 포탈 모서리 " + (first ? 1 : 2) + ": &f" + Arrays.toString(pos)));
        p.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, b.getLocation().add(0.5, 1.1, 0.5), 10, 0.3, 0.2, 0.3, 0);
    }

    private String gearText(RaidService.Def d) {
        if (d.gear <= 0) return "&7없음";
        return raids.gearCheck == null ? String.valueOf(d.gear) : raids.gearCheck.text(d.gear);
    }
}
