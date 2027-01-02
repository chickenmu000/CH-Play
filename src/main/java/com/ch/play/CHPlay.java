package com.ch.play;

import com.ch.play.land.*;
import com.ch.play.pal.*;
import com.ch.play.station.*;
import com.ch.play.tech.*;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.List;

/**
 * CH-Play: 거주구역 · (다음 단계) 펠 · 채광 · 채집 · 낚시 · 벌목 · 제작
 *
 * 1단계 거주구역
 *   관리자가 범위를 땅으로 만들고(/거주구역), 플레이어는 땅문서를 들고 빈 땅을 우클릭해서 사요.
 */
public final class CHPlay extends JavaPlugin {

    private static CHPlay instance;

    private PlotManager plots;
    private WorldCopies copies;
    private VillageService villages;
    private Deed deed;
    private LandListener land;
    private ChatInput chat;
    private final Economy economy = new Economy();
    private PalRegistry pals;
    private PalStorage palStorage;
    private CaptureService capture;
    private PalListener palListener;
    private PalBoxNet palBox;
    private MountService mounts;
    private WildPalService wildPals;
    private KnuckleService knuckles;
    private com.ch.play.pal.Traits traits;
    private com.ch.play.life.CookingService cooking;
    private com.ch.play.life.MerchantService merchant;
    private com.ch.play.life.CoupleService couples;
    private com.ch.play.pal.CompanionService companions;
    private com.ch.play.life.AchievementService achievements;
    private com.ch.play.life.MeteorService meteor;
    private com.ch.play.pal.FatigueService fatigue;
    private com.ch.play.life.PalBedService beds;
    private com.ch.play.life.ElevatorService elevators;
    private com.ch.play.life.JoinService joins;
    private com.ch.play.shop.ShopService shop;
    private com.ch.play.station.StationNet stationNet;
    private String channel;
    private StationRegistry stationTypes;
    private StationService stations;
    private RecipeRegistry recipes;
    private FoodService food;
    private TechRegistry tech;
    private PioneerService pioneer;
    private com.ch.play.life.PetService pets;
    private com.ch.play.life.GuestbookService guestbooks;
    private com.ch.play.life.DailyService daily;
    private com.ch.play.fish.FishService fishing;
    private com.ch.play.life.ExpeditionService expeditions;
    private com.ch.play.fish.FishSellGui fishSell;
    private ResearchNet research;

    public static CHPlay get() { return instance; }
    private com.ch.play.life.TitlePack titlePack;
    public com.ch.play.life.TitlePack titlePack() { return titlePack; }
    private com.ch.play.cosbox.CosBoxService cosBox;
    private com.ch.play.cosbox.ToolSkinService toolSkins;
    private com.ch.play.mail.MailService mail;
    private com.ch.play.furniture.FurnitureShop furniture;
    public com.ch.play.furniture.FurnitureShop furniture() { return furniture; }
    private com.ch.play.guide.GuideService guide;
    public com.ch.play.guide.GuideService guide() { return guide; }
    private com.ch.play.itemdb.ItemDbService itemDb;
    public com.ch.play.itemdb.ItemDbService itemDb() { return itemDb; }
    public com.ch.play.mail.MailService mail() { return mail; }
    public com.ch.play.cosbox.ToolSkinService toolSkins() { return toolSkins; }
    public com.ch.play.cosbox.CosBoxService cosBox() { return cosBox; }

    private com.ch.play.life.SignService signs;

    /** 한 달 운영 밸런스 (한 번만 · 예전 기본값일 때만 바꿔요) */
    private void balanceMonthV1() {
        var c = getConfig();
        if (c.getBoolean("_balance-month-v1", false)) return;
        if (c.getDouble("pioneer.base", 100) == 100) c.set("pioneer.base", 60);
        if (c.getDouble("pioneer.exponent", 2) == 2) c.set("pioneer.exponent", 1.4);
        // 박스가 config 에 적혀 있을 때만 (없으면 기본 박스가 이미 새 가격)
        if (c.isConfigurationSection("cosbox.boxes.title") && c.getDouble("cosbox.boxes.title.price", 20000) == 20000)
            c.set("cosbox.boxes.title.price", 10000);
        for (String b : new String[]{"skin", "cosmetic", "toolskin"})
            if (c.isConfigurationSection("cosbox.boxes." + b) && c.getDouble("cosbox.boxes." + b + ".price", 50000) == 50000)
                c.set("cosbox.boxes." + b + ".price", 30000);
        c.set("_balance-month-v1", true);
        saveConfig();
        getLogger().info("한 달 밸런스를 적용했어요 (개척 곡선 · 치장 박스 가격).");
    }

    /** 레이드 4명 필수 (한 번만) */
    private void raidFourV1() {
        var c = getConfig();
        if (c.getBoolean("_raid-four-v1", false)) return;
        if (c.getInt("raid.min-party", 2) == 2) c.set("raid.min-party", 4);
        if (!c.contains("raid.fail-alive")) c.set("raid.fail-alive", 2);
        c.set("_raid-four-v1", true);
        saveConfig();
    }

    @Override
    public void onEnable() {
        instance = this;
        saveDefaultConfig();
        balanceMonthV1();
        raidFourV1();
        EconStats.init(getDataFolder());
        getServer().getScheduler().runTaskTimerAsynchronously(this, EconStats::save, 20L * 300, 20L * 300);
        PluginCommand econCmd = getCommand("경제통계");
        if (econCmd != null) { EconStats ec = new EconStats(); econCmd.setExecutor(ec); econCmd.setTabCompleter(ec); }
        plots = new PlotManager(this);
        plots.load();
        copies = new WorldCopies(this);
        copies.load();
        getServer().getPluginManager().registerEvents(copies, this);
        getServer().getPluginManager().registerEvents(new Facing(), this);
        villageUpgrades = new com.ch.play.land.VillageUpgrades(this);
        villages = new VillageService(this);
        if ("chplay_villages".equals(getConfig().getString("village.world")) && villages.all().isEmpty()) {
            getConfig().set("village.world", "town");
            saveConfig();
            getLogger().info("마을 월드 이름을 town 으로 바꿨어요.");
        }
        getServer().getPluginManager().registerEvents(new VillageListener(this), this);
        getServer().getPluginManager().registerEvents(new com.ch.play.land.DeathSpawn(this), this);
        com.ch.play.bgm.BgmService bgm = new com.ch.play.bgm.BgmService(this);
        getServer().getPluginManager().registerEvents(bgm, this);
        if (getCommand("브금") != null) getCommand("브금").setExecutor(bgm);
        getServer().getPluginManager().registerEvents(new com.ch.play.bgm.ZoneBanners(this), this);
        villageNet = new com.ch.play.land.VillageNet(this);
        VillageCommands vc = new VillageCommands(this);
        getServer().getPluginManager().registerEvents(new com.ch.play.land.VillageChatListener(this), this);
        for (String n : new String[]{"마을", "마을목록", "마을관리", "마을채팅"}) {
            PluginCommand pc = getCommand(n);
            if (pc != null) {
                pc.setExecutor(vc);
                pc.setTabCompleter(vc);
            }
        }
        Bukkit.getScheduler().runTask(this, () -> {
            World vw = villages.world();
            getLogger().info("마을 월드: " + (vw == null ? "만들지 못함" : vw.getName()) + " (마을 " + villages.all().size() + "개)");
        });
        deed = new Deed(this);
        land = new LandListener(this);
        chat = new ChatInput(this);
        getServer().getPluginManager().registerEvents(land, this);
        getServer().getPluginManager().registerEvents(chat, this);
        getServer().getPluginManager().registerEvents(new GuiListener(this), this);

        // 2단계 펠
        pals = new PalRegistry(this);
        pals.load();
        pals.fillCubeeIcons();
        traits = new com.ch.play.pal.Traits(this);
        traits.load();
        fatigue = new com.ch.play.pal.FatigueService(this);
        stationNet = new com.ch.play.station.StationNet(this);
        getServer().getScheduler().runTaskTimer(this, () -> stationNet.tick(), 40, 20);
        beds = new com.ch.play.life.PalBedService(this);
        beds.load();
        getServer().getPluginManager().registerEvents(beds, this);
        breeding = new com.ch.play.pal.BreedService(this);
        getServer().getPluginManager().registerEvents(breeding, this);
        elevators = new com.ch.play.life.ElevatorService(this);
        getServer().getPluginManager().registerEvents(elevators, this);
        portal = new com.ch.play.travel.PortalService(this);
        getServer().getPluginManager().registerEvents(portal, this);
        getCommand("포탈관리").setExecutor(portal);
        getCommand("포탈관리").setTabCompleter(portal);
        getServer().getPluginManager().registerEvents(new com.ch.play.life.FarmRules(this), this);
        campfire = new com.ch.play.life.CampfireService(this);
        party = new com.ch.play.raid.PartyService(this);
        getServer().getPluginManager().registerEvents(party, this);
        getCommand("파티").setExecutor(party);
        getCommand("파티").setTabCompleter(party);
        if (getCommand("파티채팅") != null) getCommand("파티채팅").setExecutor(party);
        if (getServer().getPluginManager().getPlugin("MythicMobs") != null)
            getServer().getPluginManager().registerEvents(new com.ch.play.raid.RaidWarn(this), this);
        raids = new com.ch.play.raid.RaidService(this);
        getServer().getPluginManager().registerEvents(raids, this);
        raidAdmin = new com.ch.play.raid.RaidAdmin(this, raids);
        getServer().getPluginManager().registerEvents(raidAdmin, this);
        for (String c : new String[]{"레이드", "레이드관리"}) {
            getCommand(c).setExecutor(raids);
            getCommand(c).setTabCompleter(raids);
        }
        music = new com.ch.play.life.MusicService(this);
        getServer().getPluginManager().registerEvents(music, this);
        for (String c : new String[]{"악기", "악보연주", "악보정지", "연주차단", "지휘자"}) {
            getCommand(c).setExecutor(music);
            getCommand(c).setTabCompleter(music);
        }
        getServer().getPluginManager().registerEvents(campfire, this);
        titlePack = new com.ch.play.life.TitlePack(this);
        getServer().getPluginManager().registerEvents(titlePack, this);
        getCommand("칭호쿠폰").setExecutor(titlePack);
        getCommand("칭호쿠폰").setTabCompleter(titlePack);
        // 가구 상점
        furniture = new com.ch.play.furniture.FurnitureShop(this);
        getServer().getPluginManager().registerEvents(furniture, this);
        for (String n : new String[]{"가구상점", "가구상점관리"}) {
            PluginCommand pc = getCommand(n);
            if (pc != null) {
                pc.setExecutor(furniture);
                pc.setTabCompleter(furniture);
            }
        }
        // 경매장은 없앴어요: 예전 물건 돌려주기
        com.ch.play.auction.AuctionRefund.run(this);
        // 아이템 DB (관리자)
        itemDb = new com.ch.play.itemdb.ItemDbService(this);
        getServer().getPluginManager().registerEvents(itemDb, this);
        PluginCommand idbCmd = getCommand("아이템DB");
        if (idbCmd != null) {
            idbCmd.setExecutor(itemDb);
            idbCmd.setTabCompleter(itemDb);
        }
        // 가이드 퀘스트
        guide = new com.ch.play.guide.GuideService(this);
        getServer().getPluginManager().registerEvents(guide, this);
        for (String n : new String[]{"가이드", "가이드관리"}) {
            PluginCommand pc = getCommand(n);
            if (pc != null) {
                pc.setExecutor(guide);
                pc.setTabCompleter(guide);
            }
        }
        // 우편함
        mail = new com.ch.play.mail.MailService(this);
        getServer().getPluginManager().registerEvents(mail, this);
        for (String n : new String[]{"우편함", "우편관리"}) {
            PluginCommand pc = getCommand(n);
            if (pc != null) {
                pc.setExecutor(mail);
                pc.setTabCompleter(mail);
            }
        }
        // 모루: 합치기 · 이름 바꾸기 금지
        getServer().getPluginManager().registerEvents(new com.ch.play.life.AnvilGuard(this), this);
        // 도구 스킨
        toolSkins = new com.ch.play.cosbox.ToolSkinService(this);
        getServer().getPluginManager().registerEvents(toolSkins, this);
        for (String n : new String[]{"도구스킨", "도구스킨관리"}) {
            PluginCommand pc = getCommand(n);
            if (pc != null) {
                pc.setExecutor(toolSkins);
                pc.setTabCompleter(toolSkins);
            }
        }
        // 치장 랜덤박스
        cosBox = new com.ch.play.cosbox.CosBoxService(this);
        getServer().getPluginManager().registerEvents(cosBox, this);
        for (String n : new String[]{"치장상점", "랜덤박스관리"}) {
            PluginCommand pc = getCommand(n);
            if (pc != null) {
                pc.setExecutor(cosBox);
                pc.setTabCompleter(cosBox);
            }
        }
        playerMenu = new com.ch.play.life.PlayerMenuService(this);
        getServer().getPluginManager().registerEvents(playerMenu, this);
        com.ch.play.life.TradeService trades = new com.ch.play.life.TradeService(this, playerMenu);
        playerMenu.setTrade(trades);
        getServer().getPluginManager().registerEvents(trades, this);
        this.trades = trades;
        popularity = new com.ch.play.life.PopularityService(this);
        getServer().getPluginManager().registerEvents(popularity, this);
        getCommand("인기도").setExecutor(popularity);
        getCommand("인기도").setTabCompleter(popularity);
        chatMode = new com.ch.play.life.ChatModeService(this);
        getServer().getPluginManager().registerEvents(chatMode, this);
        for (String c : new String[]{"채팅모드", "채팅확인"}) {
            getCommand(c).setExecutor(chatMode);
            getCommand(c).setTabCompleter(chatMode);
        }
        busking = new com.ch.play.life.BuskingService(this);
        getServer().getPluginManager().registerEvents(busking, this);
        for (String c : new String[]{"버스킹", "버스킹관리"}) {
            getCommand(c).setExecutor(busking);
            getCommand(c).setTabCompleter(busking);
        }
        for (String c : new String[]{"거래", "송금", "거래수락", "거래거절"}) {
            getCommand(c).setExecutor(playerMenu);
            getCommand(c).setTabCompleter(playerMenu);
        }
        com.ch.play.life.BasicCommands basic = new com.ch.play.life.BasicCommands(this);
        for (String c : new String[]{"스폰", "귓속말"}) {
            getCommand(c).setExecutor(basic);
            getCommand(c).setTabCompleter(basic);
        }
        enchants = new com.ch.play.enchant.EnchantService(this);
        getServer().getPluginManager().registerEvents(enchants, this);
        customEnchants = new com.ch.play.enchant.CustomEnchants(this);
        getServer().getPluginManager().registerEvents(customEnchants, this);
        getServer().getPluginManager().registerEvents(new com.ch.play.enchant.VanillaLock(this), this);
        joins = new com.ch.play.life.JoinService(this);
        getServer().getPluginManager().registerEvents(joins, this);
        {
            PluginCommand pc = getCommand("아이디");
            if (pc != null) pc.setExecutor((s, c, l, a) -> {
                if (!(s instanceof org.bukkit.entity.Player p)) return true;
                org.bukkit.inventory.ItemStack hand = p.getInventory().getItemInMainHand();
                if (hand.getType().isAir()) {
                    msg(p, "&c아이템을 손에 들고 쓰세요.");
                    return true;
                }
                String ia = IA.idOf(hand);
                String text = ia != null ? IA.PREFIX + ia : hand.getType().name();
                net.kyori.adventure.text.Component line = Text.c(ia != null ? "&bItemsAdder &f" : "&7바닐라 블록/아이템 &f")
                        .append(net.kyori.adventure.text.Component.text(text)
                                .color(net.kyori.adventure.text.format.NamedTextColor.YELLOW)
                                .decorate(net.kyori.adventure.text.format.TextDecoration.UNDERLINED)
                                .clickEvent(net.kyori.adventure.text.event.ClickEvent.copyToClipboard(text))
                                .hoverEvent(net.kyori.adventure.text.event.HoverEvent.showText(Text.c("&a클릭하면 복사돼요"))))
                        .append(Text.c(" &7(클릭: 복사)"));
                p.sendMessage(line);
                return true;
            });
        }
        shop = new com.ch.play.shop.ShopService(this);
        shop.load();
        com.ch.play.shop.MusicArtShop.setup(this);
        if (cosBox() != null) cosBox().setupCouponShop();
        PluginCommand couponCmd = getCommand("치장쿠폰");
        if (couponCmd != null) couponCmd.setExecutor((sender, c, l, a) -> {
            if (sender instanceof org.bukkit.entity.Player pl && shop() != null) shop().open(pl, com.ch.play.cosbox.CosBoxService.COUPON_SHOP);
            return true;
        });
        getServer().getPluginManager().registerEvents(shop, this);
        getServer().getPluginManager().registerEvents(new com.ch.play.shop.NpcLinks(this), this);
        getServer().getPluginManager().registerEvents(new com.ch.play.shop.NpcAnchor(this), this);
        getServer().getScheduler().runTaskTimer(this, shop::tick, 20, 20);
        getServer().getScheduler().runTaskTimer(this, shop::saveLimits, 600, 600);
        for (String n : new String[]{"상점", "상점열기"}) {
            PluginCommand pc = getCommand(n);
            if (pc != null) {
                pc.setExecutor(shop);
                pc.setTabCompleter(shop);
            }
        }
        palStorage = new PalStorage(this);
        capture = new CaptureService(this);
        palBox = new PalBoxNet(this);
        mounts = new MountService(this);
        getServer().getPluginManager().registerEvents(mounts, this);
        wildPals = new WildPalService(this);
        getServer().getPluginManager().registerEvents(wildPals, this);
        wildPals.start();
        palSpawner = new com.ch.play.pal.PalSpawner(this);
        palSpawner.start();
        knuckles = new KnuckleService(this);
        knuckles.load();
        getServer().getPluginManager().registerEvents(knuckles, this);
        signs = new com.ch.play.life.SignService(this);
        signs.load();
        signs.start();
        getServer().getPluginManager().registerEvents(signs, this);
        if (getCommand("간판") != null) {
            getCommand("간판").setExecutor(signs);
            getCommand("간판").setTabCompleter(signs);
        }
        palListener = new PalListener(this);
        getServer().getPluginManager().registerEvents(palListener, this);
        channel = Net.channel();
        if (channel != null) getServer().getMessenger().registerIncomingPluginChannel(this, channel, palListener);
        PalCommands pcmd = new PalCommands(this);
        for (String n : new String[]{"펠", "펠관리"}) {
            PluginCommand pc = getCommand(n);
            if (pc != null) {
                pc.setExecutor(pcmd);
                pc.setTabCompleter(pcmd);
            }
        }

        // 3단계 작업장
        stationTypes = new StationRegistry(this);
        stationTypes.load();
        recipes = new RecipeRegistry(this);
        recipes.load();
        com.ch.play.station.GearRecipes.schedule(this);
        food = new FoodService(this);
        food.load();
        FoodListener foodListener = new FoodListener(this);
        getServer().getPluginManager().registerEvents(foodListener, this);
        stations = new StationService(this);
        stations.load();
        StationListener stationListener = new StationListener(this);
        getServer().getPluginManager().registerEvents(stationListener, this);
        getServer().getPluginManager().registerEvents(new com.ch.play.station.SortChests(this), this);
        com.ch.play.station.RemoteStations remote = new com.ch.play.station.RemoteStations(this);
        getServer().getPluginManager().registerEvents(remote, this);
        if (getCommand("작업장목록") != null) getCommand("작업장목록").setExecutor(remote);
        // ItemsAdder 가구 (작업장 · 음식통). ItemsAdder 가 늦게 켜져도 되게 다음 틱에
        getServer().getScheduler().runTask(this, () -> IA.listen(this, (p, ent, br) ->
                stationListener.furniture(p, ent, br) || foodListener.furniture(p, ent, br)
                        || (cooking != null && cooking.furniture(p, ent, br))
                        || (campfire != null && campfire.furniture(p, ent, br))
                        || (beds != null && beds.furniture(p, ent, br))
                        || (breeding != null && breeding.furniture(p, ent, br))
                        || (enchants != null && enchants.furniture(p, ent, br))));
        PluginCommand sc = getCommand("작업장관리");
        if (sc != null) {
            StationCommands scmd = new StationCommands(this);
            sc.setExecutor(scmd);
            sc.setTabCompleter(scmd);
        }
        stations.start();

        // 기술 (레벨업 → 포인트 → 해금 → 만들기)
        tech = new TechRegistry(this);
        tech.load();
        pioneer = new PioneerService(this);
        getServer().getPluginManager().registerEvents(pioneer, this);
        research = new ResearchNet(this);

        // 힐링 콘텐츠: 쓰다듬기 · 방명록 · 일일 의뢰
        pets = new com.ch.play.life.PetService(this);
        getServer().getPluginManager().registerEvents(pets, this);
        guestbooks = new com.ch.play.life.GuestbookService(this);
        guestbooks.load();
        getServer().getPluginManager().registerEvents(guestbooks, this);
        daily = new com.ch.play.life.DailyService(this);
        daily.load();
        daily.start();
        getServer().getPluginManager().registerEvents(daily, this);
        getServer().getPluginManager().registerEvents(new com.ch.play.station.FeedCleanup(this), this);
        fly = new com.ch.play.life.FlyService(this);
        fly.load();
        fly.start();
        getServer().getPluginManager().registerEvents(fly, this);
        fishContest = new com.ch.play.mini.FishContest(this);
        fishContest.load();
        fishContest.start();
        getServer().getPluginManager().registerEvents(fishContest, this);
        fishMedals = new com.ch.play.mini.FishMedals(this);
        fishMedals.load();
        getServer().getPluginManager().registerEvents(fishMedals, this);
        PluginCommand medalCmd = getCommand("낚시메달");
        if (medalCmd != null) { medalCmd.setExecutor(fishMedals); medalCmd.setTabCompleter(fishMedals); }
        PluginCommand wikiCmd = getCommand("위키");
        if (wikiCmd != null) wikiCmd.setExecutor((sender, c, l, a) -> {
            String url = getConfig().getString("wiki-url", "https://chicken-5.gitbook.io/chicken-docs");
            sender.sendMessage(Text.c("&b[위키] &f치킨월드 위키 ").append(Text.c("&e&n여기를 눌러서 열기")
                    .clickEvent(net.kyori.adventure.text.event.ClickEvent.openUrl(url))
                    .hoverEvent(net.kyori.adventure.text.event.HoverEvent.showText(Text.c("&7" + url)))));
            return true;
        });
        com.ch.play.life.HiddenHeads hidden = new com.ch.play.life.HiddenHeads(this);
        hidden.load();
        getServer().getPluginManager().registerEvents(hidden, this);
        PluginCommand hiddenCmd = getCommand("숨은머리");
        if (hiddenCmd != null) { hiddenCmd.setExecutor(hidden); hiddenCmd.setTabCompleter(hidden); }
        tpsBar = new com.ch.play.life.TpsBar(this);
        tpsBar.load();
        getServer().getPluginManager().registerEvents(tpsBar, this);
        PluginCommand tpsCmd = getCommand("tpsbar");
        if (tpsCmd != null) { tpsCmd.setExecutor(tpsBar); tpsCmd.setTabCompleter(tpsBar); }
        tpsBar.start();
        statues = new com.ch.play.life.Statues(this);
        statues.load();
        getServer().getPluginManager().registerEvents(statues, this);
        PluginCommand statueCmd = getCommand("동상");
        if (statueCmd != null) { statueCmd.setExecutor(statues); statueCmd.setTabCompleter(statues); }
        statues.start();
        tips = new com.ch.play.life.TipService(this);
        tips.load();
        PluginCommand tipCmd = getCommand("팁관리");
        if (tipCmd != null) { tipCmd.setExecutor(tips); tipCmd.setTabCompleter(tips); }
        miniGames = new com.ch.play.mini.MiniGames(this);
        miniGames.load();
        getServer().getPluginManager().registerEvents(miniGames, this);
        for (String mg : new String[]{"미니게임", "미니게임관리"}) {
            PluginCommand pc = getCommand(mg);
            if (pc != null) { pc.setExecutor(miniGames); pc.setTabCompleter(miniGames); }
        }
        try {
            com.ch.rpgcore.api.Suppress.set(pl -> miniGames.playing(pl));
        } catch (Throwable t) {
            getLogger().warning("CH-RPGcore 가 예전 버전이라 미니게임 중 스킬 막기가 꺼져 있어요: " + t);
        }
        miniGames.start();
        lottery = new com.ch.play.mini.Lottery(this);
        lottery.load();
        lottery.start();
        for (String mc : new String[]{"낚시대회", "추첨", "추첨관리"}) {
            PluginCommand pc = getCommand(mc);
            if (pc == null) continue;
            org.bukkit.command.TabExecutor ex = mc.equals("낚시대회") ? fishContest : lottery;
            pc.setExecutor(ex); pc.setTabCompleter(ex);
        }
        for (String fc : new String[]{"플라이", "플라이쿠폰", "플라이초기화", "플라이시간추가"}) {
            PluginCommand pc = getCommand(fc);
            if (pc != null) { pc.setExecutor(fly); pc.setTabCompleter(fly); }
        }
        PluginCommand dexCmd = getCommand("도감");
        if (dexCmd != null) dexCmd.setExecutor(new com.ch.play.life.DexGui.Cmd(this));
        // 펠 원정
        expeditions = new com.ch.play.life.ExpeditionService(this);
        expeditions.load();
        expeditions.start();
        getServer().getPluginManager().registerEvents(expeditions, this);

        // 낚시
        fishing = new com.ch.play.fish.FishService(this);
        fishing.load();
        // 업적 · 유성우
        achievements = new com.ch.play.life.AchievementService(this);
        achievements.load();
        getServer().getScheduler().runTaskTimer(this, achievements::tick, 1200, 1200);
        meteor = new com.ch.play.life.MeteorService(this);
        meteor.load();
        getServer().getPluginManager().registerEvents(meteor, this);
        meteor.start();
        for (String n : new String[]{"업적", "업적관리"}) {
            PluginCommand pc = getCommand(n);
            if (pc != null) {
                pc.setExecutor(achievements);
                pc.setTabCompleter(achievements);
            }
        }
        for (String n : new String[]{"유성우관리"}) {
            PluginCommand pc = getCommand(n);
            if (pc != null) {
                pc.setExecutor(meteor);
                pc.setTabCompleter(meteor);
            }
        }
        // 요리 · 떠돌이 상인
        cooking = new com.ch.play.life.CookingService(this);
        cooking.load();
        getServer().getPluginManager().registerEvents(cooking, this);
        getServer().getScheduler().runTaskTimer(this, cooking::tick, 20, 20);
        merchant = new com.ch.play.life.MerchantService(this);
        merchant.load();
        getServer().getPluginManager().registerEvents(merchant, this);
        merchant.start();
        companions = new com.ch.play.pal.CompanionService(this);
        getServer().getPluginManager().registerEvents(companions, this);
        companions.start();
        couples = new com.ch.play.life.CoupleService(this);
        couples.load();
        getServer().getPluginManager().registerEvents(couples, this);
        getServer().getScheduler().runTaskTimer(this, couples::tick, 20, 20);
        for (String n : new String[]{"커플", "커플관리"}) {
            PluginCommand pc = getCommand(n);
            if (pc != null) {
                pc.setExecutor(couples);
                pc.setTabCompleter(couples);
            }
        }
        com.ch.play.life.LifeCommands lifeCmd = new com.ch.play.life.LifeCommands(this);
        for (String n : new String[]{"상인", "상인관리", "요리관리"}) {
            PluginCommand pc = getCommand(n);
            if (pc != null) {
                pc.setExecutor(lifeCmd);
                pc.setTabCompleter(lifeCmd);
            }
        }
        tech.postLoad();
        fishing.registerRecipe();
        fishing.start();
        fishSell = new com.ch.play.fish.FishSellGui(this, fishing);
        getServer().getPluginManager().registerEvents(fishing, this);
        getServer().getPluginManager().registerEvents(fishSell, this);
        for (String n : new String[]{"물고기판매", "물고기저장", "물고기관리"}) {
            PluginCommand pc = getCommand(n);
            if (pc != null) {
                pc.setExecutor(fishing);
                pc.setTabCompleter(fishing);
            }
        }
        for (String n : new String[]{"의뢰", "의뢰관리"}) {
            PluginCommand pc = getCommand(n);
            if (pc != null) {
                pc.setExecutor(daily);
                pc.setTabCompleter(daily);
            }
        }
        getServer().getPluginManager().registerEvents(new TechListener(this), this);
        TechCommands tcmd = new TechCommands(this);
        for (String n : new String[]{"기술", "기술관리", "연구소", "개척"}) {
            PluginCommand pc = getCommand(n);
            if (pc != null) {
                pc.setExecutor(tcmd);
                pc.setTabCompleter(tcmd);
            }
        }

        LandCommands lc = new LandCommands(this);
        for (String n : new String[]{"거주구역", "땅"}) {
            PluginCommand pc = getCommand(n);
            if (pc != null) {
                pc.setExecutor(lc);
                pc.setTabCompleter(lc);
            }
        }
        Bukkit.getScheduler().runTaskLater(this, () -> {
            if (copies.all().isEmpty()) return;
            plots.save();
            int n = copies.syncWorldGuard();
            getLogger().info("채널 월드 복사: " + copies.all() + (n >= 0 ? ", 월드가드 구역 " + n + "개" : ""));
        }, 100L);
        if (getServer().getPluginManager().getPlugin("PlaceholderAPI") != null) {
            try {
                new com.ch.play.Placeholders(this).register();
                getLogger().info("PlaceholderAPI 연결 (%chplay_village% 등)");
            } catch (Throwable t) {
                getLogger().warning("PlaceholderAPI 연결 실패: " + t.getMessage());
            }
        }
        Bukkit.getScheduler().runTask(this, () -> {
            economy.hook();
            getLogger().info("Vault 경제 " + (economy.ok() ? "연결" : "없음 (땅 가격 골드는 안 써요)"));
        });
        getLogger().info("CH-Play 켜짐 (땅 " + plots.all().size() + "개, 펠 " + pals.types().size() + "종, 작업장 "
                + stations.all().size() + "개, 클라 모드 "
                + (channel == null ? "연결 안 됨 - 스피어는 우클릭으로" : "연결") + ")");
    }

    private com.ch.play.life.CampfireService campfire;
    public com.ch.play.life.CampfireService campfire() { return campfire; }
    private com.ch.play.life.MusicService music;
    public com.ch.play.life.MusicService music() { return music; }
    private com.ch.play.life.BuskingService busking;
    private com.ch.play.life.ChatModeService chatMode;
    public com.ch.play.life.ChatModeService chatMode() { return chatMode; }
    public com.ch.play.life.BuskingService busking() { return busking; }
    private com.ch.play.raid.PartyService party;
    private com.ch.play.raid.RaidService raids;
    public com.ch.play.raid.PartyService party() { return party; }
    public com.ch.play.raid.RaidService raids() { return raids; }
    private com.ch.play.raid.RaidAdmin raidAdmin;
    public com.ch.play.raid.RaidAdmin raidAdmin() { return raidAdmin; }

    @Override
    public void onDisable() {
        try { if (signs != null) signs.shutdown(); } catch (Throwable ignored) {}
        if (campfire != null) campfire.shutdown();
        try { if (guide != null) guide.shutdown(); } catch (Throwable ignored) {}
        try { if (popularity != null) popularity.save(); } catch (Throwable ignored) {}
        try { if (breeding != null) breeding.shutdown(); } catch (Throwable ignored) {}
        try { if (busking != null) busking.shutdown(); } catch (Throwable ignored) {}
        if (music != null) music.shutdown();
        if (raids != null) raids.shutdown();
        try { if (trades != null) trades.cancelAll(); } catch (Throwable ignored) {}
        try { if (portal != null) portal.saveLast(); } catch (Throwable ignored) {}
        try { if (customEnchants != null) customEnchants.restoreLava(); } catch (Throwable ignored) {}
        try { if (food() != null) food().removeLabels(); } catch (Throwable ignored) {}
        for (Player p : Bukkit.getOnlinePlayers()) {
            Object h = p.getOpenInventory().getTopInventory().getHolder();
            if (h instanceof BuyGui || h instanceof LandAdminGui || h instanceof PalGui || h instanceof StationMenu) p.closeInventory();
        }
        if (shop != null) shop.saveLimits();
        if (mounts != null) mounts.endAll();
        if (merchant != null) merchant.stop();
        if (companions != null) companions.stop();
        if (meteor != null) meteor.stop();
        if (achievements != null) achievements.saveAll();
        if (cooking != null) cooking.save();
        try { if (food() != null) food().removeLabels(); } catch (Throwable ignored) {}
        if (wildPals != null) wildPals.stop();
        if (palSpawner != null) palSpawner.stop();
        if (stations != null) {
            stations.stop();
            stations.save();
        }
        if (food != null) {
            for (FoodBox b : food.all()) for (var v : new java.util.ArrayList<>(b.getInventory().getViewers())) v.closeInventory();
            food.save();
        }
        if (tech != null) tech.saveAll();
        if (daily != null) daily.saveAll();
        if (miniGames != null) miniGames.shutdown();
        if (tips != null) tips.shutdown();
        EconStats.save();
        if (statues != null) statues.shutdown();
        if (tpsBar != null) tpsBar.shutdown();
        if (fly != null) fly.shutdown();
        if (fishContest != null) fishContest.shutdown();
        if (lottery != null) lottery.shutdown();
        if (plots != null) plots.save();
        if (palStorage != null) palStorage.saveAll();
        if (channel != null) getServer().getMessenger().unregisterIncomingPluginChannel(this, channel);
        instance = null;
    }

    public PlotManager plots() { return plots; }
    public WorldCopies copies() { return copies; }
    public VillageService villages() { return villages; }
    private com.ch.play.land.VillageUpgrades villageUpgrades;
    public com.ch.play.land.VillageUpgrades villageUpgrades() { return villageUpgrades; }

    /** Multiverse 등에서 -g CH-Play 로 마을 월드(하늘 월드)를 만들 때 */
    @Override
    public org.bukkit.generator.ChunkGenerator getDefaultWorldGenerator(String worldName, String id) {
        return villages != null ? villages.generator() : new VoidGenerator();
    }
    public Deed deed() { return deed; }
    public LandListener land() { return land; }
    public ChatInput chat() { return chat; }
    public Economy economy() { return economy; }
    public PalRegistry pals() { return pals; }
    public PalStorage palStorage() { return palStorage; }
    public CaptureService capture() { return capture; }
    public PalListener palListener() { return palListener; }
    public PalBoxNet palBox() { return palBox; }
    public MountService mounts() { return mounts; }
    public WildPalService wildPals() { return wildPals; }
    private com.ch.play.pal.PalSpawner palSpawner;
    public com.ch.play.pal.PalSpawner palSpawner() { return palSpawner; }
    public KnuckleService knuckles() { return knuckles; }
    public com.ch.play.pal.Traits traits() { return traits; }
    public com.ch.play.life.CookingService cooking() { return cooking; }
    public com.ch.play.life.MerchantService merchant() { return merchant; }
    public com.ch.play.life.CoupleService couples() { return couples; }
    public com.ch.play.pal.CompanionService companions() { return companions; }
    public com.ch.play.life.AchievementService achievements() { return achievements; }
    public com.ch.play.life.MeteorService meteor() { return meteor; }
    public com.ch.play.pal.FatigueService fatigue() { return fatigue; }
    public com.ch.play.life.PalBedService beds() { return beds; }
    private com.ch.play.pal.BreedService breeding;
    public com.ch.play.pal.BreedService breeding() { return breeding; }
    private com.ch.play.land.VillageNet villageNet;
    public com.ch.play.land.VillageNet villageNet() { return villageNet; }
    public com.ch.play.life.ElevatorService elevators() { return elevators; }

    private com.ch.play.enchant.EnchantService enchants;
    private com.ch.play.travel.PortalService portal;
    private com.ch.play.life.PlayerMenuService playerMenu;
    private com.ch.play.life.TradeService trades;

    public com.ch.play.life.PlayerMenuService playerMenu() { return playerMenu; }
    private com.ch.play.life.PopularityService popularity;
    public com.ch.play.life.PopularityService popularity() { return popularity; }

    public com.ch.play.travel.PortalService portal() { return portal; }
    private com.ch.play.enchant.CustomEnchants customEnchants;

    public com.ch.play.enchant.EnchantService enchants() { return enchants; }
    public com.ch.play.life.JoinService joins() { return joins; }
    public com.ch.play.shop.ShopService shop() { return shop; }
    public com.ch.play.station.StationNet stationNet() { return stationNet; }

    /**
     * 다른 플러그인(디스코드 !정보 등)용 프로필. 오프라인 플레이어도 돼요. 메인 스레드에서 불러 주세요.
     * 키: village · role · level · exp · pals · dex · partner · couple_days · married · achievements · best_pal
     */
    public java.util.Map<String, String> profile(java.util.UUID id) {
        java.util.Map<String, String> m = new java.util.LinkedHashMap<>();
        var v = villages().of(id);
        m.put("village", v == null ? "" : Text.plainName(v.name));
        m.put("role", v == null ? "" : id.equals(v.owner) ? "촌장" : "주민");
        var d = tech().data(id);
        m.put("level", String.valueOf(d.level));
        m.put("exp", String.valueOf(d.exp));
        var pals = palStorage().get(id);
        m.put("pals", String.valueOf(pals.size()));
        m.put("dex", String.valueOf(d.caught.size()));
        m.put("dex_total", String.valueOf(pals().types().size()));
        var c = couples() == null ? null : couples().of(id);
        m.put("partner", c == null ? "" : c.otherName(id));
        m.put("couple_days", c == null ? "" : String.valueOf(c.days()));
        m.put("married", c != null && c.married ? "true" : "false");
        m.put("achievements", achievements() == null ? "0" : achievements().doneCount(id) + "/" + achievements().total());
        com.ch.play.pal.OwnedPal best = null;
        for (var op : pals) if (best == null || op.level > best.level) best = op;
        if (best != null) {
            var t = pals().type(best.type);
            String n = best.nick != null && !best.nick.isEmpty() ? best.nick : t == null ? best.type : Text.plainName(t.name);
            String tr = Text.plainName(traits().text(best));
            m.put("best_pal", n + " Lv." + best.level + (tr.isEmpty() ? "" : " (" + tr + ")"));
        } else m.put("best_pal", "");
        return m;
    }
    public StationRegistry stationTypes() { return stationTypes; }
    public StationService stations() { return stations; }
    public RecipeRegistry recipes() { return recipes; }
    public FoodService food() { return food; }
    public TechRegistry tech() { return tech; }
    public PioneerService pioneer() { return pioneer; }
    public com.ch.play.life.PetService pets() { return pets; }
    public com.ch.play.life.GuestbookService guestbooks() { return guestbooks; }
    public com.ch.play.life.DailyService daily() { return daily; }
    private com.ch.play.life.FlyService fly;
    private com.ch.play.mini.FishContest fishContest;
    private com.ch.play.mini.Lottery lottery;
    public com.ch.play.mini.FishContest fishContest() { return fishContest; }
    private com.ch.play.mini.FishMedals fishMedals;
    private com.ch.play.mini.MiniGames miniGames;
    private com.ch.play.life.TipService tips;
    private com.ch.play.life.Statues statues;
    private com.ch.play.life.TpsBar tpsBar;
    public com.ch.play.mini.MiniGames miniGames() { return miniGames; }
    public com.ch.play.mini.FishMedals fishMedals() { return fishMedals; }
    public com.ch.play.life.FlyService fly() { return fly; }
    public com.ch.play.fish.FishService fishing() { return fishing; }
    public com.ch.play.life.ExpeditionService expeditions() { return expeditions; }
    public com.ch.play.fish.FishSellGui fishSell() { return fishSell; }
    public ResearchNet research() { return research; }

    /** 땅 밖에서도 아무것도 못 하게 막는 월드 (거주구역 월드) */
    public boolean protectedWorld(World w) {
        if (w == null) return false;
        if (villages != null && villages.isVillageWorld(w)) return true;
        List<String> list = getConfig().getStringList("protected-worlds");
        if (list.contains(w.getName())) return true;
        String src = copies == null ? null : copies.sourceOf(w.getName());
        return src != null && list.contains(src);
    }

    public void msg(CommandSender to, String text) {
        to.sendMessage(Text.c("&6[거주구역] &f" + text));
    }
}
