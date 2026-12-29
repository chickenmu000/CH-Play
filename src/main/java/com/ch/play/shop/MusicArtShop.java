package com.ch.play.shop;

import com.ch.play.CHPlay;
import com.ch.play.life.MusicService;
import org.bukkit.Bukkit;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 악기 · 그림 상점 ("악기") : 서버가 켜질 때 없으면 자동으로 만들어요. 가격은 /상점 으로 바꿀 수 있어요. */
public final class MusicArtShop {
    private MusicArtShop() {
    }

    private static final Map<String, Long> PRICE = Map.of(
            "inst_guitar", 10000L, "inst_handbell", 10000L, "inst_flute", 10000L,
            "inst_elecguitar", 15000L, "inst_violin", 15000L, "inst_launchpad", 15000L,
            "inst_piano", 20000L, "inst_drum", 20000L);

    public static void setup(CHPlay plugin) {
        // CH-ArtMap 이 늦게 켜질 수 있어서 조금 기다렸다 만들어요
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            ShopService shop = plugin.shop();
            if (shop == null || shop.exists("악기")) return;
            List<Object[]> rows = new ArrayList<>();
            for (MusicService.Inst i : MusicService.ALL)
                rows.add(new Object[]{MusicService.item(i), PRICE.getOrDefault(i.id(), 10000L)});
            rows.add(new Object[]{MusicService.sample(), 100L});
            Plugin art = Bukkit.getPluginManager().getPlugin("CH-ArtMap");
            if (art != null && art.isEnabled()) {
                try {
                    rows.add(new Object[]{(ItemStack) art.getClass().getMethod("easelItem", int.class).invoke(art, 1), 5000L});
                    rows.add(new Object[]{(ItemStack) art.getClass().getMethod("blankCanvas", int.class).invoke(art, 1), 200L});
                } catch (Throwable t) {
                    plugin.getLogger().warning("CH-ArtMap 이젤 아이템을 못 가져왔어요: " + t);
                }
            } else {
                plugin.getLogger().warning("CH-ArtMap 이 없어서 악기 상점에 이젤 · 캔버스를 빼고 만들었어요.");
            }
            shop.putBuyShopIfAbsent("악기", "&8악기 · 그림 상점", rows);
            plugin.getLogger().info("악기 · 그림 상점을 만들었어요 (" + rows.size() + "개)");
        }, 60L);
    }
}
