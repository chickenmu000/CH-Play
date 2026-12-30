package com.ch.play.pal;

import com.ch.play.CHPlay;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 펠 특성 (traits.yml). 잡을 때 랜덤으로 0~2개 붙어요.
 *   work    작업 속도 % (+20 = 20% 빨라요)
 *   hunger  배고픔 줄어드는 양 % (-30 = 30% 덜 줄어요)
 *   luck    생산할 때 하나 더 나올 확률 %
 *   mount   탑승 속도 % 
 *   pet     쓰다듬기 효과 시간 %
 *   food    요리 효과 %
 *   job     한 가지 작업 종류 (벌목 · 채광 · 농사 · 낚시 · 제작 · 목장)  jobwork 그 작업 속도 %
 *   night   밤에 작업 속도 %  ·  day 낮에 작업 속도 %
 *   affinity 친밀도 오르는 양 %
 *   breed   교배 시간 % (-40 = 40% 빨라요)  ·  inherit 특성을 물려줄 확률 +%p
 *   weight  뽑힐 가중치 (클수록 잘 나와요)
 *   grade   1 흔함 · 2 고급 · 3 희귀 · 4 영웅 · 5 전설 (-1 = 나쁜 특성)
 */
public final class Traits {

    public static final class Trait {
        public final String id;
        public String name;
        public String desc = "";
        public int grade = 1;
        public double weight = 10;
        public double work, hunger, luck, mount, pet, food, fatigue;
        public String job = "";
        public double jobWork, night, day, affinity, breed, inherit;

        Trait(String id) {
            this.id = id;
            this.name = id;
        }

        public String color() {
            return switch (grade) {
                case -1 -> "&c";
                case 2 -> "&a";
                case 3 -> "&b";
                case 4 -> "&d";
                case 5 -> "&6";
                default -> "&f";
            };
        }

        public int rgb() {
            return switch (grade) {
                case -1 -> 0xFF7A6B;
                case 2 -> 0x7BD88F;
                case 3 -> 0x6EC6FF;
                case 4 -> 0xD58CFF;
                case 5 -> 0xFFB347;
                default -> 0xE8ECF2;
            };
        }

        /** 효과 설명 한 줄 */
        public String effects() {
            List<String> l = new ArrayList<>();
            add(l, "작업 속도", work);
            add(l, "배고픔", hunger);
            add(l, "두 배 생산", luck);
            add(l, "탑승 속도", mount);
            add(l, "쓰다듬기 시간", pet);
            add(l, "요리 효과", food);
            add(l, "피로", fatigue);
            if (!job.isEmpty()) add(l, job + " 속도", jobWork);
            add(l, "밤 작업", night);
            add(l, "낮 작업", day);
            add(l, "친밀도", affinity);
            add(l, "교배 시간", breed);
            if (inherit != 0) l.add("특성 물려주기 +" + (int) inherit + "%p");
            return String.join(", ", l);
        }

        private static void add(List<String> l, String n, double v) {
            if (v == 0) return;
            String s = (v > 0 ? "+" : "") + (v == Math.floor(v) ? String.valueOf((int) v) : String.valueOf(v)) + "%";
            l.add(n + " " + s);
        }
    }

    private final CHPlay plugin;
    private final Map<String, Trait> traits = new LinkedHashMap<>();
    /** 특성이 1개 붙을 확률 · 2개 붙을 확률 (%) */
    public double oneChance = 60, twoChance = 20;

    public Traits(CHPlay plugin) {
        this.plugin = plugin;
    }

    public Map<String, Trait> all() { return traits; }
    public Trait get(String id) { return id == null ? null : traits.get(id); }

    /** 잡을 때 특성 뽑기 */
    public List<String> roll() {
        List<String> out = new ArrayList<>();
        ThreadLocalRandom r = ThreadLocalRandom.current();
        double x = r.nextDouble() * 100;
        int n = x < twoChance ? 2 : x < twoChance + oneChance ? 1 : 0;
        for (int i = 0; i < n; i++) {
            Trait t = pick(out);
            if (t != null) out.add(t.id);
        }
        return out;
    }

    /** 돌연변이: 이미 있는 것 말고 하나 */
    public String rollOne(List<String> except) {
        Trait t = pick(except);
        return t == null ? null : t.id;
    }

    private Trait pick(List<String> except) {
        double total = 0;
        for (Trait t : traits.values()) if (!except.contains(t.id)) total += Math.max(0, t.weight);
        if (total <= 0) return null;
        double x = ThreadLocalRandom.current().nextDouble() * total;
        for (Trait t : traits.values()) {
            if (except.contains(t.id)) continue;
            x -= Math.max(0, t.weight);
            if (x <= 0) return t;
        }
        return null;
    }

    // ------------------------------------------------------------------ 효과 (1 = 그대로)

    private double sum(OwnedPal p, java.util.function.ToDoubleFunction<Trait> f) {
        if (p == null || p.traits.isEmpty()) return 0;
        double s = 0;
        for (String id : p.traits) {
            Trait t = traits.get(id);
            if (t != null) s += f.applyAsDouble(t);
        }
        return s;
    }

    public double work(OwnedPal p) { return Math.max(0.1, 1 + sum(p, t -> t.work) / 100.0); }
    public double hunger(OwnedPal p) { return Math.max(0, 1 + sum(p, t -> t.hunger) / 100.0); }
    public double luck(OwnedPal p) { return Math.max(0, sum(p, t -> t.luck) / 100.0); }
    public double mount(OwnedPal p) { return Math.max(0.1, 1 + sum(p, t -> t.mount) / 100.0); }
    public double pet(OwnedPal p) { return Math.max(0.1, 1 + sum(p, t -> t.pet) / 100.0); }
    public double food(OwnedPal p) { return Math.max(0, 1 + sum(p, t -> t.food) / 100.0); }
    public double fatigue(OwnedPal p) { return Math.max(0.1, 1 + sum(p, t -> t.fatigue) / 100.0); }
    public double affinity(OwnedPal p) { return Math.max(0, 1 + sum(p, t -> t.affinity) / 100.0); }
    public double breed(OwnedPal p) { return Math.max(0.1, 1 + sum(p, t -> t.breed) / 100.0); }
    public double inherit(OwnedPal p) { return sum(p, t -> t.inherit); }

    /** 작업장 속도: 기본 + 그 작업 종류 + 밤/낮 */
    public double workAt(OwnedPal p, WorkType work, org.bukkit.World w) {
        if (p == null || p.traits.isEmpty()) return 1;
        boolean night = w != null && (w.getTime() % 24000) >= 13000 && (w.getTime() % 24000) < 23000;
        String job = work == null ? "" : work.korean;
        double s = sum(p, t -> t.work + (!t.job.isEmpty() && t.job.equals(job) ? t.jobWork : 0) + (night ? t.night : t.day));
        return Math.max(0.1, 1 + s / 100.0);
    }

    /** "&a부지런함 &b장인" 같은 글자 (없으면 "") */
    public String text(OwnedPal p) {
        StringJoiner j = new StringJoiner(" ");
        for (String id : p.traits) {
            Trait t = traits.get(id);
            if (t != null) j.add(t.color() + t.name);
        }
        return j.toString();
    }

    /** GUI 설명 줄 */
    public List<String> lore(OwnedPal p) {
        List<String> l = new ArrayList<>();
        for (String id : p.traits) {
            Trait t = traits.get(id);
            if (t == null) continue;
            l.add(t.color() + "◆ " + t.name + " &7" + t.effects());
        }
        if (l.isEmpty()) l.add("&8특성 없음");
        return l;
    }

    // ------------------------------------------------------------------ 불러오기

    public void load() {
        traits.clear();
        File f = new File(plugin.getDataFolder(), "traits.yml");
        if (!f.exists()) {
            defaults();
            save();
            return;
        }
        YamlConfiguration y = YamlConfiguration.loadConfiguration(f);
        fatigueV1 = y.getBoolean("_fatigue-v1", false);
        breedV1 = y.getBoolean("_breed-v1", false);
        oneChance = y.getDouble("chance.one", 60);
        twoChance = y.getDouble("chance.two", 20);
        ConfigurationSection root = y.getConfigurationSection("traits");
        if (root != null) for (String id : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(id);
            if (s == null) continue;
            Trait t = new Trait(id);
            t.name = s.getString("name", id);
            t.desc = s.getString("desc", "");
            t.grade = s.getInt("grade", 1);
            t.weight = s.getDouble("weight", 10);
            t.work = s.getDouble("work", 0);
            t.hunger = s.getDouble("hunger", 0);
            t.luck = s.getDouble("luck", 0);
            t.mount = s.getDouble("mount", 0);
            t.pet = s.getDouble("pet", 0);
            t.food = s.getDouble("food", 0);
            t.fatigue = s.getDouble("fatigue", 0);
            t.job = s.getString("job", "");
            t.jobWork = s.getDouble("jobwork", 0);
            t.night = s.getDouble("night", 0);
            t.day = s.getDouble("day", 0);
            t.affinity = s.getDouble("affinity", 0);
            t.breed = s.getDouble("breed", 0);
            t.inherit = s.getDouble("inherit", 0);
            traits.put(id, t);
        }
        if (!fatigueV1) {
            fatigueAdd();
            save();
        }
        if (!breedV1) {
            breedAdd();
            save();
        }
    }

    private boolean fatigueV1;
    private boolean breedV1;

    /** 교배 업데이트: 새 특성 15개 */
    private void breedAdd() {
        breedV1 = true;
        String[][] jobs = {{"lumberjack", "나무꾼", "벌목", "나무만 보면 신나요"}, {"miner", "광부", "채광", "반짝이는 돌을 좋아해요"},
                {"farmer", "농사꾼", "농사", "흙냄새가 좋아요"}, {"angler", "어부", "낚시", "물고기 박사"},
                {"chef", "요리사", "제작", "손끝이 야무져요"}, {"shepherd", "목동", "목장", "동물 친구가 많아요"}};
        for (String[] j : jobs) {
            if (traits.containsKey(j[0])) continue;
            Trait t = def(j[0], j[1], 2, 7, j[3]);
            t.job = j[2];
            t.jobWork = 40;
        }
        if (!traits.containsKey("night_owl")) def("night_owl", "올빼미", 2, 7, "밤이 되면 눈이 반짝").night = 35;
        if (!traits.containsKey("sunflower")) def("sunflower", "해바라기", 2, 7, "해가 뜨면 힘이 나요").day = 35;
        if (!traits.containsKey("friendly")) def("friendly", "붙임성", 2, 8, "금방 친해져요").affinity = 100;
        if (!traits.containsKey("fertile")) def("fertile", "다산", 3, 4, "알을 금방 낳아요").breed = -40;
        if (!traits.containsKey("superior_gene")) def("superior_gene", "우월한 유전자", 4, 1.5, "좋은 점을 꼭 물려줘요").inherit = 25;
        if (!traits.containsKey("meticulous")) {
            Trait t = def("meticulous", "꼼꼼이", 3, 4, "무리하지 않고 꾸준히");
            t.fatigue = -15;
            t.hunger = -15;
        }
        if (!traits.containsKey("coward")) def("coward", "겁쟁이", -1, 6, "작은 소리에도 깜짝 놀라요").work = -15;
        if (!traits.containsKey("slacker")) {
            Trait t = def("slacker", "게으름뱅이", -1, 5, "일은 천천히, 쉬는 건 확실히");
            t.work = -25;
            t.fatigue = -30;
        }
        if (!traits.containsKey("lucky_star")) def("lucky_star", "행운의 별", 5, 0.5, "별이 내려준 행운").luck = 30;
    }

    /** 피로 특성 추가 */
    private void fatigueAdd() {
        fatigueV1 = true;
        Trait s = traits.get("sleepy");
        if (s != null && s.fatigue == 0) s.fatigue = 40;
        Trait w = traits.get("workaholic");
        if (w != null && w.fatigue == 0) w.fatigue = 25;
        if (!traits.containsKey("early_bird")) def("early_bird", "아침형", 2, 8, "일찍 일어나는 펠이 일도 잘해요").fatigue = -30;
        if (!traits.containsKey("tireless")) {
            Trait t = def("tireless", "지치지 않는", 4, 1.5, "아무리 일해도 쌩쌩");
            t.fatigue = -60;
            t.work = 10;
        }
    }

    public void save() {
        YamlConfiguration y = new YamlConfiguration();
        y.options().setHeader(List.of(
                "펠 특성. 잡을 때 랜덤으로 붙어요. (chance.one = 1개 붙을 확률 %, chance.two = 2개 붙을 확률 %)",
                "work 작업 속도% · hunger 배고픔% (마이너스 = 덜 줄어요) · luck 두 배 생산 확률% · mount 탑승 속도%",
                "pet 쓰다듬기 시간% · food 요리 효과% · fatigue 피로 쌓이는 양% · weight 뽑힐 가중치 · grade 1흔함 2고급 3희귀 4영웅 5전설 -1나쁨",
                "바꾼 뒤 /펠관리 리로드"));
        if (fatigueV1) y.set("_fatigue-v1", true);
        if (breedV1) y.set("_breed-v1", true);
        y.set("chance.one", oneChance);
        y.set("chance.two", twoChance);
        for (Trait t : traits.values()) {
            String b = "traits." + t.id + ".";
            y.set(b + "name", t.name);
            y.set(b + "desc", t.desc);
            y.set(b + "grade", t.grade);
            y.set(b + "weight", t.weight);
            if (t.work != 0) y.set(b + "work", t.work);
            if (t.hunger != 0) y.set(b + "hunger", t.hunger);
            if (t.luck != 0) y.set(b + "luck", t.luck);
            if (t.mount != 0) y.set(b + "mount", t.mount);
            if (t.pet != 0) y.set(b + "pet", t.pet);
            if (t.food != 0) y.set(b + "food", t.food);
            if (t.fatigue != 0) y.set(b + "fatigue", t.fatigue);
            if (!t.job.isEmpty()) y.set(b + "job", t.job);
            if (t.jobWork != 0) y.set(b + "jobwork", t.jobWork);
            if (t.night != 0) y.set(b + "night", t.night);
            if (t.day != 0) y.set(b + "day", t.day);
            if (t.affinity != 0) y.set(b + "affinity", t.affinity);
            if (t.breed != 0) y.set(b + "breed", t.breed);
            if (t.inherit != 0) y.set(b + "inherit", t.inherit);
        }
        try {
            plugin.getDataFolder().mkdirs();
            y.save(new File(plugin.getDataFolder(), "traits.yml"));
        } catch (IOException e) {
            plugin.getLogger().warning("traits.yml 저장 실패: " + e.getMessage());
        }
    }

    private Trait def(String id, String name, int grade, double weight, String desc) {
        Trait t = new Trait(id);
        t.name = name;
        t.grade = grade;
        t.weight = weight;
        t.desc = desc;
        traits.put(id, t);
        return t;
    }

    private void defaults() {
        // 작업
        def("diligent", "부지런함", 1, 14, "쉬지 않고 꼼지락꼼지락").work = 15;
        def("handy", "손재주", 2, 9, "뭐든 척척 만들어요").work = 25;
        Trait t = def("workaholic", "일벌레", 3, 5, "일이 제일 좋아! 대신 배가 금방 고파요");
        t.work = 40; t.hunger = 30;
        def("artisan", "장인", 4, 2, "한 땀 한 땀 정성스럽게").work = 60;
        t = def("legend_worker", "전설의 일꾼", 5, 0.6, "마을의 자랑");
        t.work = 100; t.luck = 10;
        // 배고픔
        def("light_eater", "소식가", 1, 12, "조금만 먹어도 배불러요").hunger = -25;
        t = def("big_eater", "대식가", 2, 8, "많이 먹고 많이 일해요");
        t.hunger = 50; t.work = 30;
        def("iron_stomach", "강철 위장", 3, 4, "배가 잘 안 고파요").hunger = -55;
        // 행운
        def("lucky", "행운아", 2, 8, "가끔 하나 더 나와요").luck = 8;
        def("treasure", "보물 사냥꾼", 3, 4, "좋은 건 다 찾아내요").luck = 18;
        t = def("golden_paw", "황금 발바닥", 5, 0.6, "만지는 것마다 두 배");
        t.luck = 35; t.work = 20;
        // 탑승
        def("breezy", "바람돌이", 1, 10, "발이 빨라요").mount = 15;
        def("sprinter", "질주 본능", 3, 4, "달리는 게 제일 좋아").mount = 35;
        t = def("thunder", "번개다리", 4, 1.5, "눈 깜짝할 새");
        t.mount = 60; t.work = 10;
        // 애교 · 미식
        def("cuddly", "애교쟁이", 1, 10, "쓰다듬어 주면 오래오래 신나요").pet = 100;
        def("gourmet", "미식가", 2, 8, "요리를 먹으면 힘이 더 나요").food = 50;
        t = def("chef_friend", "요리사의 친구", 3, 4, "맛있는 걸 정말 좋아해요");
        t.food = 100; t.hunger = -15;
        // 나쁜 특성
        def("lazy", "게으름", -1, 10, "조금만 쉬었다 할게요...").work = -15;
        t = def("sleepy", "잠꾸러기", -1, 8, "꾸벅꾸벅");
        t.work = -10; t.hunger = -20;
        t = def("picky", "편식쟁이", -1, 7, "아무거나 안 먹어요");
        t.hunger = 25; t.food = -30;
        t = def("clumsy", "덤벙이", -1, 7, "자주 넘어져요");
        t.mount = -20; t.work = -5;
        fatigueAdd();
        breedAdd();
    }
}
