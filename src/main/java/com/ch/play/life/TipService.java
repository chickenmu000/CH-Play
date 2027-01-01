package com.ch.play.life;

import com.ch.play.CHPlay;
import com.ch.play.Text;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 정해진 시간마다 전체 채팅에 팁 하나 (tips.yml).
 * 팁 안에 /명령어 가 있으면 눌렀을 때 채팅창에 그 명령어가 들어가요.
 */
public final class TipService implements TabExecutor {

    private static final List<String> DEFAULTS = List.of(
            "&f/미니게임 &7명령어를 입력하여 미니게임을 사람들과 즐겨보세요!",
            "&f매일 밤 9시&7에는 낚시 대회가 열려요! 순위는 &f/낚시대회",
            "&f매일 밤 10시&7 추첨 시간에 접속해 있으면 누구나 플라이 30분 이용권을 받아요!",
            "&7내 마을 땅에서는 &f/플라이 &7로 날 수 있어요. 이용권을 우클릭해서 시간을 채우세요.",
            "&7낚시 대회 메달은 &f/낚시메달 &7교환소에서 칭호 · 재료로 바꿀 수 있어요.",
            "&7처음이라면 &f/가이드 &7퀘스트를 따라가 보세요. 단계마다 보상이 있어요!",
            "&f/의뢰 &7를 끝내면 골드와 함께 플라이 시간도 받아요.",
            "&7친구들과 파티를 맺고 &f/레이드 &7에 도전해 보세요!",
            "&7보상이 가방에 안 들어가면 &f/우편함 &7으로 가요. 가끔 확인해 주세요.",
            "&f/업적 &7을 모으면 칭호를 얻을 수 있어요.",
            "&7펠은 &6황금 밀&7을 먹어요. 작업장 근처 음식통에 넉넉히 넣어 두세요!",
            "&f/칭호 &7에서 얻은 칭호를 달 수 있어요.",
            "&f/강화 &7로 무기와 방어구를 강하게 만들고 감정으로 옵션을 붙여 보세요.");

    /** 잘 모를 만한 것들 (예전 tips.yml 에도 한 번 더해 줘요) */
    private static final List<String> EXTRA = List.of(
            "&7배경음악이 시끄러우면 &f/브금 &7으로 끌 수 있어요.",
            "&7다른 사람 악기 소리가 거슬리면 &f/연주차단 &7으로 꺼 보세요.",
            "&f/지휘자 &7를 정하면 지휘자가 연주할 때 다 같이 합주가 시작돼요!",
            "&f/채팅모드 &7로 마을 · 파티 · 전체 채팅을 오갈 수 있어요.",
            "&f/마을목록 &7에서 다른 사람 마을을 구경 갈 수 있어요.",
            "&7가끔 나타나는 떠돌이 상인에게 &f/상인 &7으로 찾아가 보세요.",
            "&7밤하늘에 유성우가 내리면 별똥별이 떨어진 자리에 &e별조각&7이 생겨요!",
            "&f/도감 &7에서 펠을 모을수록 보상이 쌓여요.",
            "&f/개척 &7레벨이 오르면 연구 포인트를 받아요. &f/연구소 &7에서 새 건물을 연구하세요.",
            "&7개척 레벨 5마다 한 땅에 설치할 수 있는 작업장 수가 2개씩 늘어요.",
            "&7음식통 하나를 같은 땅의 작업장 펠들이 모두 같이 써요.",
            "&7교배장에 같은 종류 펠 두 마리와 &6황금 밀&7을 넣으면 펠 알이 나와요!",
            "&7감정할 때 마음에 드는 옵션 줄은 잠가 두고 나머지만 다시 돌릴 수 있어요.",
            "&7레이드 보스를 처음 잡으면 골드 3배와 심연 정수를 받아요!",
            "&f/버스킹 &7으로 거리 공연을 열면 구경꾼이 박수와 팁을 줄 수 있어요.",
            "&f/인기도 &7랭킹에서 가장 인기 있는 사람을 확인해 보세요.",
            "&7친구에게 골드를 보내려면 &f/송금",
            "&f/도구스킨 &7으로 곡괭이 · 무기 모양을 바꿀 수 있어요.",
            "&f/별명 &7으로 한글 별명을 정하면 이름표에 보여요.",
            "&f/장비이름 &7으로 손에 든 장비 이름을 바꿀 수 있어요.",
            "&f/스탯 &7에서 지금 내 능력치를 한눈에 볼 수 있어요.",
            "&7스킬창은 &fY키&7로 열려요. 스킬 이펙트 · 소리는 &f/설정 &7에서 조절해요.",
            "&7연구소에서 '원격 작업장 확인'을 배우면 &f/작업장목록 &7으로 모든 작업장을 한 번에 봐요.",
            "&7모르는 게 있으면 &f/위키 &7를 눌러 치킨월드 위키를 열어 보세요!");

    private static final Pattern CMD = Pattern.compile("/[^\\s&§]+");

    private final CHPlay plugin;
    private final File file;
    private final List<String> tips = new ArrayList<>();
    private int minutes = 10;
    private boolean random = false;
    private String prefix = "&e[팁] ";
    private int index;
    private BukkitTask task;

    public TipService(CHPlay plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "tips.yml");
    }

    public void load() {
        if (!file.exists()) {
            YamlConfiguration y = new YamlConfiguration();
            y.set("interval-minutes", 10);
            y.set("random", false);
            y.set("prefix", "&e[팁] ");
            List<String> all = new ArrayList<>(DEFAULTS);
            all.addAll(EXTRA);
            y.set("tips", all);
            y.set("tips-v3", true);
            try {
                y.save(file);
            } catch (IOException e) {
                plugin.getLogger().warning("tips.yml 저장 실패: " + e.getMessage());
            }
        }
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        if (!y.getBoolean("tips-v3", false)) {
            List<String> l = new ArrayList<>(y.getStringList("tips"));
            for (String t : EXTRA) if (!l.contains(t)) l.add(t);
            y.set("tips", l);
            y.set("tips-v3", true);
            try {
                y.save(file);
            } catch (IOException e) {
                plugin.getLogger().warning("tips.yml 저장 실패: " + e.getMessage());
            }
        }
        minutes = Math.max(1, y.getInt("interval-minutes", 10));
        random = y.getBoolean("random", false);
        prefix = y.getString("prefix", "&e[팁] ");
        tips.clear();
        for (String t : y.getStringList("tips")) if (t != null && !t.isBlank()) tips.add(t);
        index = 0;
        restart();
    }

    private void save() {
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        y.set("tips", tips);
        try {
            y.save(file);
        } catch (IOException e) {
            plugin.getLogger().warning("tips.yml 저장 실패: " + e.getMessage());
        }
    }

    private void restart() {
        if (task != null) task.cancel();
        long t = minutes * 60L * 20L;
        task = Bukkit.getScheduler().runTaskTimer(plugin, this::next, t, t);
    }

    public void shutdown() {
        if (task != null) task.cancel();
    }

    private void next() {
        if (tips.isEmpty() || Bukkit.getOnlinePlayers().isEmpty()) return;
        int i = random ? java.util.concurrent.ThreadLocalRandom.current().nextInt(tips.size()) : index++ % tips.size();
        send(tips.get(i));
    }

    /** 팁 한 줄 (명령어가 있으면 눌러서 채팅창에 넣기) */
    private void send(String tip) {
        Component c = Text.c(prefix + tip);
        Matcher m = CMD.matcher(tip.replaceAll("[&§][0-9a-fk-orA-FK-OR]", ""));
        if (m.find()) {
            String cmd = m.group();
            c = c.clickEvent(ClickEvent.suggestCommand(cmd)).hoverEvent(HoverEvent.showText(Text.c("&f눌러서 &e" + cmd + " &f입력하기")));
        }
        for (Player p : Bukkit.getOnlinePlayers()) p.sendMessage(c);
    }

    // ------------------------------------------------------------------ /팁관리

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (!s.hasPermission("chplay.admin")) {
            plugin.msg(s, "&c권한이 없어요.");
            return true;
        }
        String sub = a.length > 0 ? a[0] : "";
        switch (sub) {
            case "추가" -> {
                if (a.length < 2) {
                    plugin.msg(s, "&7/팁관리 추가 <내용> &8(색코드 &a 같은 것도 돼요)");
                    return true;
                }
                tips.add(String.join(" ", java.util.Arrays.copyOfRange(a, 1, a.length)));
                save();
                plugin.msg(s, "&a팁을 추가했어요. &7(" + tips.size() + "번)");
            }
            case "목록" -> {
                plugin.msg(s, "&e[팁] &f" + minutes + "분마다 " + (random ? "랜덤" : "순서대로") + " · " + tips.size() + "개");
                for (int i = 0; i < tips.size(); i++) plugin.msg(s, "&7" + (i + 1) + ". &r" + tips.get(i));
            }
            case "삭제" -> {
                try {
                    int i = Integer.parseInt(a[1]) - 1;
                    String t = tips.remove(i);
                    save();
                    plugin.msg(s, "&a지웠어요: &r" + t);
                } catch (RuntimeException e) {
                    plugin.msg(s, "&7/팁관리 삭제 <번호> &8(번호는 /팁관리 목록)");
                }
            }
            case "시간" -> {
                try {
                    minutes = Math.max(1, Integer.parseInt(a[1]));
                    YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
                    y.set("interval-minutes", minutes);
                    y.save(file);
                    restart();
                    plugin.msg(s, "&a이제 " + minutes + "분마다 팁을 보내요.");
                } catch (Exception e) {
                    plugin.msg(s, "&7/팁관리 시간 <분>");
                }
            }
            case "지금" -> next();
            case "리로드" -> {
                load();
                plugin.msg(s, "&atips.yml 을 다시 불러왔어요. &7(" + tips.size() + "개)");
            }
            default -> {
                plugin.msg(s, "&e[팁 관리] &7" + minutes + "분마다 · " + tips.size() + "개");
                plugin.msg(s, "&7/팁관리 목록 · 추가 <내용> · 삭제 <번호> · 시간 <분> · 지금 · 리로드");
            }
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        if (a.length == 1 && s.hasPermission("chplay.admin"))
            return List.of("목록", "추가", "삭제", "시간", "지금", "리로드").stream().filter(x -> x.startsWith(a[0])).toList();
        return List.of();
    }
}
