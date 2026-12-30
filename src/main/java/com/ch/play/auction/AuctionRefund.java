package com.ch.play.auction;

import com.ch.play.CHPlay;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;

import java.io.File;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

/** 경매장을 없앴어요: 예전에 올라가 있던 물건을 판매자 우편함으로 돌려주고 파일 이름을 바꿔 둬요 (한 번만) */
public final class AuctionRefund {
    private AuctionRefund() {
    }

    public static void run(CHPlay plugin) {
        File f = new File(plugin.getDataFolder(), "auction.yml");
        if (!f.exists()) return;
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (plugin.mail() == null) return;
            YamlConfiguration y = YamlConfiguration.loadConfiguration(f);
            ConfigurationSection s = y.getConfigurationSection("listings");
            int n = 0;
            if (s != null) for (String k : s.getKeys(false)) {
                try {
                    ConfigurationSection c = s.getConfigurationSection(k);
                    UUID seller = UUID.fromString(c.getString("seller", ""));
                    ItemStack it = ItemStack.deserializeBytes(Base64.getDecoder().decode(c.getString("item", "")));
                    plugin.mail().send(seller, "시스템", "경매장 종료", "경매장이 없어져서 올렸던 물건을 돌려드려요.", 0, List.of(it));
                    n++;
                } catch (Exception ex) {
                    plugin.getLogger().warning("[경매장 종료] #" + k + " 을(를) 못 돌려줬어요: " + ex.getMessage());
                }
            }
            File done = new File(plugin.getDataFolder(), "auction-returned-" + System.currentTimeMillis() + ".yml");
            if (!f.renameTo(done)) plugin.getLogger().warning("[경매장 종료] auction.yml 이름을 못 바꿨어요. 직접 지워 주세요.");
            plugin.getLogger().info("[경매장 종료] 물건 " + n + "개를 판매자 우편함으로 돌려줬어요.");
        }, 100L);
    }
}
