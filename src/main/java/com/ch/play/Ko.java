package com.ch.play;

import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** 바닐라 아이템 한국어 이름 (마인크래프트 ko_kr) */
public final class Ko {
    private Ko() {}

    private static Map<String, String> names;

    private static synchronized Map<String, String> names() {
        if (names != null) return names;
        names = new HashMap<>();
        try (var in = Ko.class.getClassLoader().getResourceAsStream("ko_items.txt")) {
            if (in != null) {
                BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
                String line;
                while ((line = r.readLine()) != null) {
                    int i = line.indexOf('=');
                    if (i > 0) names.put(line.substring(0, i), line.substring(i + 1));
                }
            }
        } catch (Exception ignored) {
        }
        return names;
    }

    /** 인챈트 한국어 이름 */
    public static String ench(org.bukkit.enchantments.Enchantment e) {
        String k = e.getKey().getKey();
        String n = names().get("ENCH_" + k.toUpperCase(Locale.ROOT));
        return n != null ? n : k.replace('_', ' ');
    }

    private static final String[] ROMAN = {"", "I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X"};

    public static String roman(int n) {
        return n >= 0 && n < ROMAN.length ? ROMAN[n] : String.valueOf(n);
    }

    public static String name(Material m) {
        String n = names().get(m.name());
        return n != null ? n : m.name().toLowerCase(Locale.ROOT).replace('_', ' ');
    }

    /** 아이템 이름 (붙인 이름이 있으면 그것, 아니면 한국어 기본 이름) */
    public static String name(ItemStack it) {
        if (it == null) return "";
        if (it.hasItemMeta() && it.getItemMeta().hasDisplayName())
            return net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(it.getItemMeta().displayName());
        if (it.hasItemMeta() && it.getItemMeta().hasItemName())
            return net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(it.getItemMeta().itemName());
        return name(it.getType());
    }
}
