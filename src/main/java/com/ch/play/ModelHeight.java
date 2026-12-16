package com.ch.play;

import org.bukkit.Bukkit;
import org.bukkit.entity.Entity;

import java.lang.reflect.Method;
import java.util.Map;

/** ModelEngine 모델 키 (없으면 엔티티 키). 머리 위 글씨 높이용 */
public final class ModelHeight {
    private ModelHeight() {}

    private static Method get;
    private static boolean tried;

    private static void init() {
        if (tried) return;
        tried = true;
        if (Bukkit.getPluginManager().getPlugin("ModelEngine") == null) return;
        try {
            Class<?> api = Class.forName("com.ticxo.modelengine.api.ModelEngineAPI");
            try {
                get = api.getMethod("getModeledEntity", Entity.class);
            } catch (NoSuchMethodException e) {
                get = api.getMethod("getModeledEntity", java.util.UUID.class);
            }
        } catch (Throwable ignored) {
            get = null;
        }
    }

    public static double of(Entity e) {
        init();
        if (get != null) {
            try {
                Object modeled = get.getParameterTypes()[0] == Entity.class ? get.invoke(null, e) : get.invoke(null, e.getUniqueId());
                if (modeled != null) {
                    Object models = modeled.getClass().getMethod("getModels").invoke(modeled);
                    if (models instanceof Map<?, ?> map && !map.isEmpty()) {
                        double best = -1;
                        for (Object active : map.values()) {
                            Object bp = active.getClass().getMethod("getBlueprint").invoke(active);
                            Object hb = bp.getClass().getMethod("getMainHitbox").invoke(bp);
                            double h = ((Number) hb.getClass().getMethod("getHeight").invoke(hb)).doubleValue() * scale(active);
                            if (h > best) best = h;
                        }
                        if (best > 0) return best;
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return e.getHeight();
    }

    private static double scale(Object active) {
        for (String n : new String[]{"getScale", "getModelScale", "getHitboxScale"}) {
            try {
                Object v = active.getClass().getMethod(n).invoke(active);
                if (v instanceof Number num && num.doubleValue() > 0) return num.doubleValue();
            } catch (Throwable ignored) {
            }
        }
        return 1;
    }
}
