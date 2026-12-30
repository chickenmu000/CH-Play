package com.ch.play.life;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 간판 글 처리 (순수 로직: 테스트 가능) */
public final class SignText {

    private static final Pattern TOKEN = Pattern.compile("\\{([^{}\\s]{1,32})}");

    private SignText() {}

    /** 명령어에서 받은 글: \n → 줄바꿈 */
    public static String fromCommand(String s) {
        return s == null ? "" : s.replace("\\n", "\n");
    }

    /** 글 안의 {지점} 이름들 */
    public static Set<String> tokens(String text) {
        Set<String> out = new LinkedHashSet<>();
        if (text == null) return out;
        Matcher m = TOKEN.matcher(text);
        while (m.find()) out.add(m.group(1));
        return out;
    }

    public static boolean dynamic(String text) {
        return !tokens(text).isEmpty();
    }

    /** 거리 글: 999m 까지 m, 그 위는 1.2km. 음수(다른 월드 · 없는 지점) → ? */
    public static String distance(double meters) {
        if (meters < 0 || Double.isNaN(meters) || Double.isInfinite(meters)) return "?";
        long m = Math.round(meters);
        if (m < 1000) return m + "m";
        return String.format(Locale.ROOT, "%.1fkm", meters / 1000.0);
    }

    /** {지점} → 거리. dist 는 지점 이름 → 미터 (모르면 -1) */
    public static String render(String text, Function<String, Double> dist) {
        if (text == null) return "";
        Matcher m = TOKEN.matcher(text);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            Double d = dist.apply(m.group(1));
            m.appendReplacement(sb, Matcher.quoteReplacement(distance(d == null ? -1 : d)));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    /** ID: 한글 · 영문 · 숫자 · _ - 만, 32자 */
    public static boolean validId(String id) {
        return id != null && id.matches("[0-9A-Za-z가-힣_\\-]{1,32}");
    }
}
