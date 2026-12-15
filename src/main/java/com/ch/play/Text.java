package com.ch.play;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Material;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.List;

/** 글자 · 아이템 도구 */
public final class Text {

    private static final LegacyComponentSerializer AMP = LegacyComponentSerializer.builder()
            .character('&').hexColors().useUnusualXRepeatedCharacterHexFormat().build();

    private Text() {}

    public static Component c(String s) {
        return AMP.deserialize(s == null ? "" : s).decoration(TextDecoration.ITALIC, false);
    }

    public static ItemStack item(Material m, String name, List<String> lore) {
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        meta.displayName(c(name));
        List<Component> l = new ArrayList<>();
        for (String s : lore) l.add(c(s));
        meta.lore(l);
        meta.addItemFlags(ItemFlag.values());
        it.setItemMeta(meta);
        return it;
    }

    /** 색코드 뺀 이름 */
    public static String plainName(String s) {
        return net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(c(s));
    }

    public static String money(double v) {
        java.math.BigDecimal bd = java.math.BigDecimal.valueOf(v).setScale(2, java.math.RoundingMode.HALF_UP).stripTrailingZeros();
        java.text.DecimalFormat df = new java.text.DecimalFormat(bd.scale() <= 0 ? "#,##0" : "#,##0.##",
                java.text.DecimalFormatSymbols.getInstance(java.util.Locale.ROOT));
        return df.format(bd);
    }

    public static List<Component> lines(List<String> l) {
        List<Component> out = new ArrayList<>();
        for (String s : l) out.add(c(s));
        return out;
    }

    /** 초 → "3분 20초" */
    public static String time(long sec) {
        sec = Math.max(0, sec);
        long h = sec / 3600, m = sec % 3600 / 60, s = sec % 60;
        if (h > 0) return h + "시간 " + m + "분";
        if (m > 0) return s > 0 ? m + "분 " + s + "초" : m + "분";
        return s + "초";
    }
}
