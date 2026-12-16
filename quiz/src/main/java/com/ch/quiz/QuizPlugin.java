package com.ch.quiz;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.milkbowl.vault.economy.Economy;
import org.bukkit.Bukkit;
import org.bukkit.Sound;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.lang.reflect.Method;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

public final class QuizPlugin extends JavaPlugin {

    record Question(String category, String text, List<String> answers, Set<String> norm) {}

    private static final MiniMessage MM = MiniMessage.miniMessage();

    private final Map<String, List<Question>> bank = new LinkedHashMap<>();
    private final Map<String, Deque<Question>> decks = new HashMap<>();
    private final Map<UUID, Long> cooldown = new HashMap<>();

    private Question current;
    private long startedAt;
    private BukkitTask hintTask, endTask, cycleTask;
    private Economy economy;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        File qf = new File(getDataFolder(), "questions.yml");
        try {
            // 예전 문제 파일이면 백업하고 새 문제(각 100개)로 교체
            if (qf.exists() && !java.nio.file.Files.readString(qf.toPath()).startsWith("# questions-v2")) {
                java.nio.file.Files.move(qf.toPath(), new File(getDataFolder(), "questions_old.yml").toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Exception e) { getLogger().warning("문제 파일 확인 실패: " + e.getMessage()); }
        if (!qf.exists()) saveResource("questions.yml", false);
        loadAll();
        Bukkit.getScheduler().runTask(this, this::hookVault);
    }

    @Override
    public void onDisable() {
        cancelRound();
        if (cycleTask != null) cycleTask.cancel();
    }

    // ---------- load ----------

    private void loadAll() {
        reloadConfig();
        bank.clear();
        decks.clear();
        YamlConfiguration y = YamlConfiguration.loadConfiguration(new File(getDataFolder(), "questions.yml"));
        List<String> allowed = getConfig().getStringList("categories");
        int total = 0;
        for (String cat : y.getKeys(false)) {
            if (!allowed.isEmpty() && !allowed.contains(cat)) continue;
            List<Question> list = new ArrayList<>();
            for (Map<?, ?> m : y.getMapList(cat)) {
                Object q = m.get("q");
                Object a = m.get("a");
                if (q == null || a == null) continue;
                List<String> answers = new ArrayList<>();
                if (a instanceof List<?> l) for (Object o : l) answers.add(String.valueOf(o));
                else answers.add(String.valueOf(a));
                if (answers.isEmpty()) continue;
                Set<String> norm = new HashSet<>();
                for (String s : answers) norm.add(normalize(s));
                list.add(new Question(cat, String.valueOf(q), answers, norm));
            }
            if (!list.isEmpty()) {
                bank.put(cat, list);
                total += list.size();
            }
        }
        getLogger().info("문제 " + total + "개 / 주제 " + bank.size() + "개 불러옴");

        if (cycleTask != null) cycleTask.cancel();
        long period = Math.max(1, getConfig().getLong("interval-minutes", 10)) * 60L * 20L;
        cycleTask = Bukkit.getScheduler().runTaskTimer(this, this::cycle, period, period);
    }

    private void hookVault() {
        if (Bukkit.getPluginManager().getPlugin("Vault") == null) return;
        RegisteredServiceProvider<Economy> rsp = Bukkit.getServicesManager().getRegistration(Economy.class);
        if (rsp != null) economy = rsp.getProvider();
        if (economy == null) getLogger().warning("Vault 경제 플러그인을 못 찾았어요. 보상이 지급되지 않아요.");
    }

    // ---------- round ----------

    private void cycle() {
        if (current != null || bank.isEmpty()) return;
        if (Bukkit.getOnlinePlayers().size() < getConfig().getInt("min-players", 2)) return;
        if (ThreadLocalRandom.current().nextInt(100) >= getConfig().getInt("chance", 50)) return;
        start(null);
    }

    private Question draw(String category) {
        String cat = category;
        if (cat == null) {
            // 주제를 문제 수 비율로 고르기
            int total = 0;
            for (List<Question> l : bank.values()) total += l.size();
            int r = ThreadLocalRandom.current().nextInt(total);
            for (Map.Entry<String, List<Question>> e : bank.entrySet()) {
                r -= e.getValue().size();
                if (r < 0) { cat = e.getKey(); break; }
            }
        }
        List<Question> pool = bank.get(cat);
        if (pool == null) return null;
        Deque<Question> deck = decks.computeIfAbsent(cat, k -> new ArrayDeque<>());
        if (deck.isEmpty()) {
            List<Question> copy = new ArrayList<>(pool);
            Collections.shuffle(copy);
            deck.addAll(copy);
        }
        return deck.poll();
    }

    private boolean start(String category) {
        if (current != null) return false;
        Question q = draw(category);
        if (q == null) return false;
        current = q;
        startedAt = System.currentTimeMillis();
        cooldown.clear();

        String blank = "<gray>[" + "O".repeat(normalize(q.answers().get(0)).length()) + "]</gray>";
        broadcast("<yellow>퀴즈가 시작됐어요!</yellow> <gray>주제:</gray> <aqua>" + esc(q.category()) + "</aqua>");
        broadcast("<white>Q. " + esc(q.text()) + "</white> " + blank);
        broadcast("<gray>정답은</gray> <green>/정답 \\<답></green> <gray>으로 말해 주세요.</gray>");
        for (Player p : Bukkit.getOnlinePlayers()) p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.2f, 1.2f);

        int hint = getConfig().getInt("hint-seconds", 90);
        int dur = Math.max(10, getConfig().getInt("duration-seconds", 180));
        if (hint > 0 && hint < dur) {
            hintTask = Bukkit.getScheduler().runTaskLater(this, () -> {
                if (current != q) return;
                String a = normalize(q.answers().get(0));
                String h = a.substring(0, 1) + "O".repeat(a.length() - 1);
                broadcast("<gold>힌트:</gold> <white>" + esc(h) + "</white>");
            }, hint * 20L);
        }
        endTask = Bukkit.getScheduler().runTaskLater(this, () -> {
            if (current != q) return;
            broadcast("<red>아무도 못 맞혔어요.</red> <gray>정답:</gray> <white>" + esc(q.answers().get(0)) + "</white>");
            cancelRound();
        }, dur * 20L);
        return true;
    }

    private void cancelRound() {
        current = null;
        if (hintTask != null) { hintTask.cancel(); hintTask = null; }
        if (endTask != null) { endTask.cancel(); endTask = null; }
    }

    private void answer(Player p, String raw) {
        Question q = current;
        if (q == null) { send(p, "<gray>지금은 진행 중인 퀴즈가 없어요.</gray>"); return; }
        long now = System.currentTimeMillis();
        long cd = getConfig().getLong("answer-cooldown", 2) * 1000L;
        Long last = cooldown.get(p.getUniqueId());
        if (last != null && now - last < cd) {
            send(p, "<gray>잠시 후 다시 말해 주세요.</gray>");
            return;
        }
        if (!q.norm().contains(normalize(raw))) {
            cooldown.put(p.getUniqueId(), now);
            send(p, "<red>땡! 틀렸어요.</red>");
            return;
        }
        cancelRound();

        int min = getConfig().getInt("reward.min", 100);
        int max = Math.max(min, getConfig().getInt("reward.max", 500));
        int gold = ThreadLocalRandom.current().nextInt(min, max + 1);
        boolean paid = economy != null && economy.depositPlayer(p, gold).transactionSuccess();

        double sec = (now - startedAt) / 1000.0;
        broadcast("<green>" + esc(displayName(p)) + "</green><white> 님이 정답을 맞혔어요!</white> <gray>("
                + String.format("%.1f", sec) + "초)</gray>");
        broadcast("<gray>정답:</gray> <white>" + esc(q.answers().get(0)) + "</white>"
                + (paid ? " <gray>/ 보상</gray> <gold>" + gold + "G</gold>" : ""));
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.2f, 1.0f);
        addAchievement(p);
    }

    // ---------- integrations (reflection, 없어도 동작) ----------

    private String displayName(Player p) {
        try {
            Plugin rpg = Bukkit.getPluginManager().getPlugin("CH-RPGcore");
            if (rpg != null && rpg.isEnabled()) {
                Object social = rpg.getClass().getMethod("social").invoke(rpg);
                if (social != null) {
                    Object n = social.getClass().getMethod("shortName", Player.class).invoke(social, p);
                    if (n != null && !n.toString().isBlank()) return n.toString();
                }
            }
        } catch (Throwable ignored) {}
        return p.getName();
    }

    private void addAchievement(Player p) {
        try {
            Plugin play = Bukkit.getPluginManager().getPlugin("CH-Play");
            if (play == null || !play.isEnabled()) return;
            Object ach = play.getClass().getMethod("achievements").invoke(play);
            if (ach == null) return;
            Method add = ach.getClass().getMethod("add", Player.class, String.class, long.class);
            add.invoke(ach, p, "quiz", 1L);
        } catch (Throwable ignored) {}
    }

    // ---------- commands ----------

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] args) {
        if (cmd.getName().equals("정답")) {
            if (!(s instanceof Player p)) return true;
            if (args.length == 0) { send(s, "<gray>/정답 \\<답></gray>"); return true; }
            answer(p, String.join("", args));
            return true;
        }
        if (!s.hasPermission("chquiz.admin")) return true;
        String sub = args.length == 0 ? "정보" : args[0];
        switch (sub) {
            case "시작" -> {
                String cat = args.length > 1 ? args[1] : null;
                if (cat != null && !bank.containsKey(cat)) {
                    send(s, "<red>없는 주제예요.</red> <gray>" + esc(String.join(", ", bank.keySet())) + "</gray>");
                } else if (!start(cat)) {
                    send(s, "<red>이미 퀴즈가 진행 중이거나 문제가 없어요.</red>");
                }
            }
            case "종료" -> {
                if (current == null) { send(s, "<gray>진행 중인 퀴즈가 없어요.</gray>"); break; }
                broadcast("<gray>퀴즈가 종료됐어요. 정답:</gray> <white>" + esc(current.answers().get(0)) + "</white>");
                cancelRound();
            }
            case "리로드" -> {
                cancelRound();
                loadAll();
                send(s, "<green>설정과 문제를 다시 불러왔어요.</green>");
            }
            default -> {
                send(s, "<yellow>CH-Quiz</yellow> <gray>— 주제별 문제 수</gray>");
                for (Map.Entry<String, List<Question>> e : bank.entrySet())
                    send(s, " <gray>-</gray> <aqua>" + esc(e.getKey()) + "</aqua> <white>" + e.getValue().size() + "개</white>");
                send(s, "<gray>진행 중:</gray> " + (current == null ? "<white>없음</white>"
                        : "<white>" + esc(current.text()) + "</white>"));
                send(s, "<gray>/퀴즈 시작 [주제] · 종료 · 리로드</gray>");
            }
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String alias, String[] args) {
        if (!cmd.getName().equals("퀴즈")) return List.of();
        if (args.length == 1) return filter(List.of("시작", "종료", "리로드", "정보"), args[0]);
        if (args.length == 2 && args[0].equals("시작")) return filter(new ArrayList<>(bank.keySet()), args[1]);
        return List.of();
    }

    private static List<String> filter(List<String> list, String prefix) {
        List<String> out = new ArrayList<>();
        for (String s : list) if (s.startsWith(prefix)) out.add(s);
        return out;
    }

    // ---------- util ----------

    static String normalize(String s) {
        StringBuilder b = new StringBuilder();
        for (char c : s.toLowerCase(Locale.ROOT).toCharArray()) if (!Character.isWhitespace(c)) b.append(c);
        return b.toString();
    }

    private static String esc(String s) { return MM.escapeTags(s); }

    private Component msg(String body) {
        return MM.deserialize(getConfig().getString("prefix", "") + body);
    }

    private void send(CommandSender s, String body) { s.sendMessage(msg(body)); }

    private void broadcast(String body) { Bukkit.broadcast(msg(body)); }
}
