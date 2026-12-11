package com.ch.play.land;

import com.ch.play.CHPlay;
import com.ch.play.Text;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.io.File;
import java.io.IOException;
import java.util.List;

/**
 * 땅문서 아이템. 들고 빈 땅을 우클릭하면 그 땅을 사요.
 * 모양은 관리자가 손에 든 아이템으로 바꿀 수 있어요 (/거주구역 땅문서모양).
 */
public final class Deed {

    private final CHPlay plugin;
    private final NamespacedKey key;
    private ItemStack template;

    public Deed(CHPlay plugin) {
        this.plugin = plugin;
        this.key = new NamespacedKey(plugin, "deed");
        load();
    }

    private File file() {
        return new File(plugin.getDataFolder(), "deed.yml");
    }

    private void load() {
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file());
        template = y.getItemStack("item");
        if (template == null) {
            template = Text.item(Material.PAPER, "&6땅문서", List.of(
                    "&7거주구역의 빈 땅을 살 수 있는 문서",
                    "",
                    "&e들고 빈 땅을 우클릭: 구매"));
        }
    }

    /** 손에 든 아이템을 땅문서 모양으로 */
    public void setTemplate(ItemStack item) {
        ItemStack t = item.clone();
        t.setAmount(1);
        ItemMeta meta = t.getItemMeta();
        meta.getPersistentDataContainer().remove(key);
        t.setItemMeta(meta);
        template = t;
        YamlConfiguration y = new YamlConfiguration();
        y.set("item", template);
        try {
            plugin.getDataFolder().mkdirs();
            y.save(file());
        } catch (IOException e) {
            plugin.getLogger().warning("deed.yml 저장 실패: " + e.getMessage());
        }
    }

    public ItemStack create(int amount) {
        ItemStack it = template.clone();
        ItemMeta meta = it.getItemMeta();
        meta.getPersistentDataContainer().set(key, PersistentDataType.BYTE, (byte) 1);
        it.setItemMeta(meta);
        it.setAmount(Math.max(1, Math.min(it.getMaxStackSize(), amount)));
        return it;
    }

    public boolean is(ItemStack it) {
        return it != null && !it.getType().isAir() && it.hasItemMeta()
                && it.getItemMeta().getPersistentDataContainer().has(key, PersistentDataType.BYTE);
    }
}
