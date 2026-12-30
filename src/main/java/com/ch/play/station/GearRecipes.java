package com.ch.play.station;

import com.ch.play.CHPlay;
import com.ch.play.IA;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;

/**
 * 하급 제작대: 도전자 무기 4종 · 방어구 4종 (연구 없이)
 *  결과물은 elitecreatures ItemsAdder 아이템 → CH-upgrade 가 가방에서 도전자 장비로 바꿔 줘요.
 *  ItemsAdder 가 늦게 켜지니 10초마다 확인해서 한 번만 넣어요 (.gear-recipes-v1).
 */
public final class GearRecipes {

    private static final Object[][] LIST = {
            {"도전자의검", "elitecreatures:goblin_assortment-goblin_sword", new Object[]{"steel", 3, "plank", 2}},
            {"도전자의활", "elitecreatures:goblin_assortment-goblin_crossbow", new Object[]{"plank", 3, "fiber", 4, "steel", 1}},
            {"도전자의스태프", "elitecreatures:goblin_assortment-shaman_staff", new Object[]{"plank", 2, "steel", 1, Material.LAPIS_LAZULI, 8}},
            {"도전자의힐링스태프", "elitecreatures:goblin_assortment-goblin_staff", new Object[]{"plank", 2, "steel", 1, Material.GOLD_INGOT, 4}},
            {"도전자의투구", "elitecreatures:goblin_assortment-helmet", new Object[]{"steel", 3, "leather", 1}},
            {"도전자의흉갑", "elitecreatures:goblin_assortment-chestplate", new Object[]{"steel", 5, "leather", 2}},
            {"도전자의레깅스", "elitecreatures:goblin_assortment-leggings", new Object[]{"steel", 4, "leather", 2}},
            {"도전자의부츠", "elitecreatures:goblin_assortment-boots", new Object[]{"steel", 2, "leather", 1}},
    };

    private GearRecipes() {
    }

    /** 레시피 아이디 → 보이는 이름 */
    private static String display(String id) {
        return id.replace("도전자의", "도전자의 ").replace("힐링스태프", "힐링 스태프");
    }

    /** 결과물 이름을 한글로 (이미 들어간 레시피도) */
    private static boolean rename(CHPlay plugin) {
        boolean ch = false;
        for (Object[] row : LIST) {
            CraftRecipe r = plugin.recipes().all().get((String) row[0]);
            if (r == null || r.result == null) continue;
            var m = r.result.getItemMeta();
            if (m == null) continue;
            String want = display((String) row[0]);
            String now = m.hasDisplayName() ? com.ch.play.Text.plainName(net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer.legacyAmpersand().serialize(m.displayName())) : "";
            if (want.equals(now)) continue;
            m.displayName(com.ch.play.Text.c("&f" + want).decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC, false));
            r.result.setItemMeta(m);
            ch = true;
        }
        return ch;
    }

    public static void schedule(CHPlay plugin) {
        File mark = new File(plugin.getDataFolder(), ".gear-recipes-v1");
        if (mark.exists()) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (rename(plugin)) plugin.recipes().save();
            }, 100L);
            return;
        }
        final BukkitTask[] t = new BukkitTask[1];
        final int[] tries = {0};
        t[0] = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (++tries[0] > 30) {
                plugin.getLogger().warning("[장비 제작] ItemsAdder 도전자 장비를 못 찾아서 레시피를 못 넣었어요.");
                t[0].cancel();
                return;
            }
            if (!IA.available() || IA.stack((String) LIST[0][1]) == null) return;
            int added = 0;
            for (Object[] row : LIST) {
                String id = (String) row[0];
                if (plugin.recipes().all().containsKey(id)) continue;
                ItemStack res = IA.stack((String) row[1]);
                if (res == null) continue;
                CraftRecipe r = new CraftRecipe(id, res);
                r.tier = 1;
                r.seconds = 60;
                Object[] m = (Object[]) row[2];
                for (int i = 0; i + 1 < m.length; i += 2) r.ingredients.add(mat(m[i], (Integer) m[i + 1]));
                plugin.recipes().all().put(id, r);
                added++;
            }
            rename(plugin);
            plugin.recipes().save();
            try {
                mark.getParentFile().mkdirs();
                mark.createNewFile();
            } catch (Exception ignored) {
            }
            plugin.getLogger().info("[장비 제작] 하급 제작대에 도전자 장비 레시피 " + added + "개를 넣었어요.");
            t[0].cancel();
        }, 200L, 200L);
    }

    private static ItemStack mat(Object o, int n) {
        if (o instanceof Material m) return new ItemStack(m, n);
        return switch ((String) o) {
            case "steel" -> Materials.steel(n);
            case "plank" -> Materials.hardPlank(n);
            case "fiber" -> Materials.fiber(n);
            default -> Materials.toughLeather(n);
        };
    }
}
