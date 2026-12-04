package dev.townyeconomylaw;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import static dev.townyeconomylaw.Input.cents;
import static dev.townyeconomylaw.Input.key;
import static dev.townyeconomylaw.Input.knownPlayer;
import static dev.townyeconomylaw.Input.money;
import static dev.townyeconomylaw.Input.number;
import static dev.townyeconomylaw.Input.text;
import static dev.townyeconomylaw.Input.value;
import static dev.townyeconomylaw.State.require;

public class TownyEconomyLaw extends JavaPlugin {
    private Integrations api;
    private Market market;
    private Banks banks;
    private Auctions auctions;
    private Government government;
    private JailGuard jail;
    private Menus menus;
    private ShopMenu shopMenu;
    private Civics civics;
    private CivicCommands civicCommands;
    private CourtCases courtCases;
    private CourtMenu courtMenu;
    private BulletinMenu bulletinMenu;
    private Petitions petitions;
    private PetitionMenu petitionMenu;
    private StampRallyMenu stampRallyMenu;
    private EnterpriseCommands enterpriseCommands;
    private TransitMenu transitMenu;
    private StationRails stationRails;
    private MinecartCouplers couplers;
    private TransitRecipes transitRecipes;
    private Diplomacy diplomacy;
    private ElectionMenu electionMenu;
    private Wanted wanted;
    private ApprovalRatings approvalRatings;
    private PrivateChat privateChat;
    private BlackMarket blackMarket;
    private BlackMarketMenu blackMarketMenu;
    private GameCalendar calendar;
    private GameHerbs herbs;
    private GameIllness illness;
    private GameFoxes foxes;
    private FoxRescue foxRescue;
    private FoxAccessories foxAccessories;
    private SeasonalMarket seasonal;
    private SeasonalMarketMenu seasonalMenu;
    private FoodKitchen kitchen;
    private NewYearItems newYearItems;

    @Override
    public void onEnable() {
        try {
            saveDefaultConfig();
            State state = new State(getDataFolder().toPath(), getLogger());
            api = new Integrations();
            market = new Market(state, api);
            banks = new Banks(state, api);
            government = new Government(state, api);
            Alliances alliances = new Alliances(state, api, government);
            diplomacy = new Diplomacy(state, api, government, alliances);
            auctions = new Auctions(state, api, diplomacy);
            getServer().getPluginManager().registerEvents(diplomacy, this);
            jail = new JailGuard(government);
            calendar = new GameCalendar(state);
            calendar.start();
            herbs = new GameHerbs(this, state, government);
            herbs.register();
            seasonal = new SeasonalMarket(this, state, api, calendar, government, diplomacy);
            seasonalMenu = new SeasonalMarketMenu(this, government, seasonal);
            herbs.setHarvestBrand(seasonal::brandSpecialty);
            FoodCatalog foodCatalog = new FoodCatalog(this);
            kitchen = new FoodKitchen(this, state, government, herbs, foodCatalog);
            kitchen.setHarvestBrand(seasonal::brandSpecialty);
            kitchen.register();
            newYearItems = new NewYearItems(this, government, foodCatalog, state, api);
            newYearItems.register();
            foxAccessories = new FoxAccessories(this);
            foxAccessories.register();
            illness = new GameIllness(this, state, calendar, herbs, government);
            foxes = new GameFoxes(this, government, herbs, illness, calendar);
            foxes.attachBreeding(foodCatalog, calendar, foxAccessories::kind);
            foxRescue = new FoxRescue(this, state, api, government, foxes);
            foxes.loadExisting();
            GameEmergency emergency = new GameEmergency(state, api, government, illness);
            ReligiousSites religiousSites = new ReligiousSites(state, api, government);
            getServer().getPluginManager().registerEvents(calendar, this);
            getServer().getPluginManager().registerEvents(herbs, this);
            getServer().getPluginManager().registerEvents(illness, this);
            getServer().getPluginManager().registerEvents(foxes, this);
            getServer().getPluginManager().registerEvents(foxRescue, this);
            getServer().getPluginManager().registerEvents(foxAccessories, this);
            getServer().getPluginManager().registerEvents(seasonal, this);
            getServer().getPluginManager().registerEvents(seasonalMenu, this);
            getServer().getPluginManager().registerEvents(kitchen, this);
            getServer().getPluginManager().registerEvents(newYearItems, this);
            getServer().getPluginManager().registerEvents(emergency, this);
            getServer().getScheduler().runTaskTimer(this, calendar::tick, 20L, 20L);
            getServer().getScheduler().runTaskTimer(this, illness::tick, 20L, 20L);
            getServer().getScheduler().runTaskTimer(this, foxes::tick, 20L, 20L);
            wanted = new Wanted(state, api, government);
            approvalRatings = new ApprovalRatings(this, state, api, government);
            BasicIncome basicIncome = new BasicIncome(state, api, government);
            PlotRent rent = new PlotRent(state, api);
            rent.registerAccess(this);
            Spies spies = new Spies(state, api, government, getLogger());
            blackMarket = new BlackMarket(state, api, diplomacy);
            blackMarketMenu = new BlackMarketMenu(this, blackMarket, government);
            getServer().getPluginManager().registerEvents(approvalRatings, this);
            getServer().getPluginManager().registerEvents(basicIncome, this);
            getServer().getPluginManager().registerEvents(blackMarketMenu, this);
            getServer().getScheduler().runTaskTimer(this, approvalRatings::refreshIncumbents, 1L, 20L);
            getServer().getScheduler().runTaskTimer(this, basicIncome::tick, 20L, 20L * 60);
            getServer().getScheduler().runTaskTimer(this, rent::tick, 20L, 20L * 60);
            getServer().getScheduler().runTaskTimer(this, spies::tick, 20L, 20L * 60);
            Enterprises firms = new Enterprises(state, api);
            EnterpriseLots lots = new EnterpriseLots(state, api, firms);
            Transit transit = new Transit(this, state, api, firms, lots);
            RailTimetable timetable = new RailTimetable(state, firms, transit, calendar);
            transitMenu = new TransitMenu(this, government, transit, timetable);
            stampRallyMenu = new StampRallyMenu(this, new StampRally(this, state, api, lots), government);
            TransitGates gates = new TransitGates(this, state, government, firms, lots, transit);
            couplers = new MinecartCouplers(this, government, api);
            transitRecipes = new TransitRecipes(this, couplers);
            transitRecipes.register();
            stationRails = new StationRails(state, lots, firms, couplers);
            couplers.setHeldCheck(stationRails::held);
            EnterpriseLoans loans = new EnterpriseLoans(state, api, firms);
            enterpriseCommands = new EnterpriseCommands(firms, lots, transit, transitMenu, gates, stationRails, loans, timetable);
            getServer().getPluginManager().registerEvents(transitMenu, this);
            getServer().getPluginManager().registerEvents(stampRallyMenu, this);
            getServer().getPluginManager().registerEvents(gates, this);
            getServer().getPluginManager().registerEvents(couplers, this);
            getServer().getPluginManager().registerEvents(stationRails, this);
            getServer().getScheduler().runTaskTimer(this, stationRails::tick, 1L, 1L);
            Territory territory = new Territory(state, api, government);
            api.guardLocalDepartures(this, territory::registeredLocal);
            civics = new Civics(state, api, government, territory);
            CivicMenu civicMenu = new CivicMenu(government);
            electionMenu = new ElectionMenu(this, civics, government);
            courtCases = new CourtCases(state, api, government, civics, jail);
            courtMenu = new CourtMenu(this, courtCases, government);
            petitions = new Petitions(state, api, government);
            petitionMenu = new PetitionMenu(this, petitions, government);
            bulletinMenu = new BulletinMenu(this, api, government, civics, emergency, firms, lots, transit);
            PartyFinance partyFinance = new PartyFinance(state, api, civics, government);
            civicCommands = new CivicCommands(civics, government, territory, civicMenu, electionMenu, partyFinance, diplomacy,
                alliances, basicIncome, rent, wanted, spies, emergency, religiousSites);
            privateChat = new PrivateChat(this, state, api, government, civics, alliances, spies);
            getServer().getPluginManager().registerEvents(privateChat, this);
            getServer().getPluginManager().registerEvents(electionMenu, this);
            getServer().getPluginManager().registerEvents(civicMenu, this);
            getServer().getPluginManager().registerEvents(courtMenu, this);
            getServer().getPluginManager().registerEvents(petitionMenu, this);
            getServer().getPluginManager().registerEvents(bulletinMenu, this);
            getServer().getScheduler().runTaskTimer(this, civics::closeElections, 1L, 20L);
            long refresh = Math.clamp(getConfig().getLong("market-refresh-ms", 125), 50, 60_000);
            menus = new Menus(this, market, auctions, government, refresh);
            shopMenu = new ShopMenu(this, api, government);
            getServer().getPluginManager().registerEvents(menus, this);
            getServer().getPluginManager().registerEvents(shopMenu, this);
            getServer().getPluginManager().registerEvents(jail, this);
            getServer().getScheduler().runTaskTimer(this, menus::tick, 1L, 1L);
            getServer().getScheduler().runTaskTimer(this, auctions::finishExpired, 1L, 20L);
            getServer().getScheduler().runTaskTimer(this, jail::enforce, 1L, 10L);
        } catch (Exception error) {
            getLogger().log(Level.SEVERE, "TownyEconomyLaw could not start", error);
            getServer().getPluginManager().disablePlugin(this);
        }
    }

    @Override
    public void onDisable() {
        if (foxRescue != null) foxRescue.releaseAll();
        if (foxAccessories != null) foxAccessories.unregister();
        if (stationRails != null) stationRails.releaseAll();
        if (transitRecipes != null) transitRecipes.unregister();
        if (newYearItems != null) newYearItems.unregister();
        if (kitchen != null) kitchen.unregister();
        if (herbs != null) herbs.unregister();
        if (illness != null) illness.shutdown();
        if (calendar != null) calendar.stop();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            if (command.getName().equals("tel") && args.length > 0 && args[0].equalsIgnoreCase("illness")) {
                run(sender, () -> illness(sender, args));
            } else if (command.getName().equals("tel") && args.length == 3
                    && action(args, 0).equals("jail") && action(args, 1).equals("release")) {
                run(sender, () -> {
                    government.release(sender, knownPlayer(args[2]));
                    sender.sendMessage("拘禁を解除しました。");
                });
            } else {
                sender.sendMessage("ゲーム内のプレイヤーが実行してください。");
            }
            return true;
        }
        run(player, () -> {
            require(!government.jailed(player), "拘禁中はコマンドを使用できません。");
            if (command.getName().equals("shopaverage")) {
                if (args.length == 0) {
                    shopMenu.open(player);
                } else {
                    require(args.length == 1 && args[0].equalsIgnoreCase("hand"), "使い方 /shopavg [hand]");
                    List<Integrations.ShopPrices> prices = api.prices(player);
                    require(!prices.isEmpty(), "このワールドに一致するショップがありません。");
                    prices.forEach(price -> player.sendMessage(price.display()));
                }
            } else if (command.getName().equals("election")) {
                require(args.length == 0 || (args.length == 1 && args[0].equalsIgnoreCase("gui")), "使い方 /election GUI");
                electionMenu.open(player);
            } else if (command.getName().equals("approval_rating")) {
                require(args.length == 0 || (args.length == 1 && args[0].equalsIgnoreCase("gui")), "使い方 /approval_rating GUI");
                approvalRatings.open(player);
            } else if (command.getName().equals("request")) {
                diplomacy.request(player, args);
            } else if (command.getName().equals("company") || command.getName().equals("corporation")) {
                enterpriseCommands.execute(player, Enterprises.Kind.valueOf(command.getName().toUpperCase(Locale.ROOT)), args);
            } else {
                dispatch(player, args);
            }
        });
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!(sender instanceof Player player) || government.jailed(player)) return List.of();
        if ((command.getName().equals("company") || command.getName().equals("corporation"))
                && args.length > 1 && action(args, 0).equals("train")) {
            String prefix = args[args.length - 1].toLowerCase(Locale.ROOT);
            if (args.length == 2) return List.of("route", "timetable").stream().filter(item -> item.startsWith(prefix)).toList();
            if (args.length == 3 && action(args, 1).equals("timetable")) {
                return List.of("set", "list", "delay", "cancel", "resume", "remove").stream()
                    .filter(item -> item.startsWith(prefix)).toList();
            }
        }
        if (command.getName().equals("tel") && args.length == 2) {
            List<String> options = switch (action(args, 0)) {
                case "court" -> List.of("gui", "create", "charge", "judge", "execute", "show");
                case "bulletin", "train_planner", "departures" -> List.of("gui");
                case "petition" -> List.of("gui", "draft", "submit", "sign", "decide", "show");
                case "stamp", "stamp_rally" -> List.of("gui", "create", "add", "publish", "archive", "join", "collect", "reward", "show");
                case "seasonal" -> List.of("gui", "open", "close", "sell", "buy", "cancel", "claim", "inspect");
                case "newyear" -> List.of("pochi");
                case "fox" -> List.of("call", "info", "lost", "found", "recover", "lost_list", "lost_cancel", "reward");
                default -> List.of();
            };
            String prefix = args[1].toLowerCase(Locale.ROOT);
            return options.stream().filter(option -> option.startsWith(prefix)).toList();
        }
        if (args.length != 1) return List.of();
        String prefix = args[0].toLowerCase(Locale.ROOT);
        if (command.getName().equals("shopaverage")) return "hand".startsWith(prefix) ? List.of("hand") : List.of();
        if (command.getName().equals("election") || command.getName().equals("approval_rating")) return "gui".startsWith(prefix) ? List.of("GUI") : List.of();
        if (command.getName().equals("request")) {
            return List.of("passport", "visa", "status").stream().filter(item -> item.startsWith(prefix)).toList();
        }
        if (command.getName().equals("company") || command.getName().equals("corporation")) {
            return List.of("help", "list", "create", "remove", "edit", "use", "invite", "join", "leave",
                "transfer", "plot", "train", "station", "machine", "settlement", "gate", "collect", "set", "loan").stream().filter(item -> item.startsWith(prefix)).toList();
        }
        return List.of("help", "market", "buy", "sell", "company", "crypto", "auction", "bank",
            "law", "role", "tax", "plot", "court", "jail", "nation", "town", "bulletin", "job", "constitution", "regulations",
            "political_party", "train_route", "train_planner", "ic", "ticket", "coupler", "borrow", "repayment", "blackmarket",
            "chat", "season", "illness", "fox", "departures", "stamp", "petition", "seasonal", "newyear").stream()
            .filter(item -> item.startsWith(prefix)).toList();
    }

    void run(CommandSender sender, Runnable operation) {
        try {
            operation.run();
        } catch (State.Rejected error) {
            sender.sendMessage(error.getMessage());
        } catch (RuntimeException error) {
            getLogger().log(Level.SEVERE, "Operation failed for " + sender.getName(), error);
            sender.sendMessage("処理に失敗しました。管理者に連絡してください。");
        }
    }

    private void dispatch(Player player, String[] args) {
        if (args.length == 0 || action(args, 0).equals("help")) {
            help(player, args.length > 1 ? action(args, 1) : "");
            return;
        }
        switch (action(args, 0)) {
            case "market" -> menus.open(player, Menus.Screen.MARKET);
            case "buy", "sell" -> market.trade(player, key(value(args, 1)), number(value(args, 2), 1, 1_000_000),
                action(args, 0).equals("buy"));
            case "crypto" -> {
                require(action(args, 1).equals("create"), "使い方 /tel crypto create <銘柄> <初値>");
                market.mint(player, key(value(args, 2)), basePrice(args, 3));
                player.sendMessage("暗号資産を作成しました。作成手数料 100000.00");
            }
            case "company" -> company(player, args);
            case "train_route" -> enterpriseCommands.routeMap(player, value(args, 1));
            case "train_planner" -> {
                require(guiArgument(args), "使い方 /tel train_planner [GUI]");
                transitMenu.routePlanner(player);
            }
            case "departures" -> {
                require(guiArgument(args), "使い方 /tel departures [GUI]");
                transitMenu.departures(player);
            }
            case "stamp", "stamp_rally" -> stampRallyMenu.command(player, args);
            case "petition" -> {
                if (guiArgument(args)) petitionMenu.open(player);
                else if (args.length == 3 && action(args, 1).equals("gui")) {
                    petitionMenu.open(player, Petitions.Scope.parse(args[2]));
                } else petitions.command(player, args);
            }
            case "seasonal" -> {
                if (guiArgument(args)) seasonalMenu.open(player);
                else seasonal.command(player, args);
            }
            case "newyear" -> {
                require(args.length == 3 && action(args, 1).equals("pochi"), "使い方 /tel newyear pochi <金額>");
                newYearItems.fillPochiBag(player, cents(args[2], 1, Input.MAX_CASH));
            }
            case "bulletin" -> {
                require(guiArgument(args), "使い方 /tel bulletin [GUI]");
                bulletinMenu.open(player);
            }
            case "ic" -> enterpriseCommands.ic(player, args);
            case "ticket" -> enterpriseCommands.ticket(player, args);
            case "coupler" -> couplers.issue(player);
            case "borrow" -> enterpriseCommands.borrow(player, args);
            case "repayment" -> enterpriseCommands.repay(player, args);
            case "blackmarket", "black_market" -> blackMarket(player, args);
            case "chat" -> privateChat.command(player, args);
            case "season" -> {
                GameCalendar.Date date = calendar.current(player.getWorld());
                player.sendMessage(player.getWorld().getName() + " / " + date.year() + "年" + date.month() + "月" + date.day()
                    + "日 / " + date.season().label);
            }
            case "illness" -> illness(player, args);
            case "fox" -> {
                switch (action(args, 1)) {
                    case "call" -> foxes.call(player, text(args, 2, 80));
                    case "info" -> foxes.info(player);
                    case "lost", "found", "recover", "lost_list", "lost_cancel", "reward" -> foxRescue.command(player, args);
                    default -> throw new State.Rejected("使い方 /tel fox <call|info|lost|found|recover|lost_list|lost_cancel|reward>");
                }
            }
            case "auction" -> auction(player, args);
            case "bank" -> bank(player, args);
            case "law" -> {
                if (args.length == 1 || action(args, 1).equals("gui")) civicCommands.gui(player, Civics.Document.LAW);
                else law(player, args);
            }
            case "nation" -> civicCommands.nation(player, args);
            case "town" -> civicCommands.town(player, args);
            case "job" -> civicCommands.job(player, args);
            case "constitution" -> civicCommands.gui(player, Civics.Document.CONSTITUTION);
            case "regulations" -> civicCommands.gui(player, Civics.Document.REGULATION);
            case "political_party", "potilical_party" -> civicCommands.party(player, args);
            case "role" -> role(player, args);
            case "tax" -> tax(player, args);
            case "plot" -> civicCommands.plot(player, args);
            case "court" -> court(player, args);
            case "jail" -> jail(player, args);
            default -> throw new State.Rejected("不明なコマンドです。 /tel help");
        }
    }

    private void court(Player player, String[] args) {
        if (args.length == 1) {
            require(player.teleport(government.court(player)), "法廷へ移動できませんでした。");
            player.sendMessage("自国の法廷へ移動しました。");
        } else if (guiArgument(args)) {
            courtMenu.open(player);
        } else {
            courtCases.command(player, args);
        }
    }

    private boolean guiArgument(String[] args) {
        return args.length == 1 || (args.length == 2 && args[1].equalsIgnoreCase("gui"));
    }

    private void company(Player player, String[] args) {
        String action = action(args, 1);
        if (action.equals("list")) {
            show(player, market.companies());
            return;
        }
        String id = key(value(args, 2));
        switch (action) {
            case "create" -> market.createCompany(player, id, text(args, 3, 80));
            case "info" -> {
                player.sendMessage(market.company(id));
                return;
            }
            case "invite" -> market.invite(player, id, knownPlayer(value(args, 3)).getUniqueId());
            case "join" -> market.join(player, id);
            case "leave" -> market.leave(player, id);
            case "transfer" -> market.transfer(player, id, knownPlayer(value(args, 3)).getUniqueId());
            case "ipo" -> market.list(player, id, key(value(args, 3)), basePrice(args, 4));
            default -> throw new State.Rejected("使い方 /tel help company");
        }
        player.sendMessage("組織情報を更新しました。 " + id);
    }

    private void illness(CommandSender sender, String[] args) {
        String operation = args.length > 1 ? action(args, 1) : "status";
        if (operation.equals("status") && args.length <= 2 && sender instanceof Player player) {
            illness.status(sender, player);
            return;
        }
        require(List.of("status", "seed", "clear").contains(operation), "使い方 /tel illness <status|seed|clear>");
        require(sender.hasPermission("townyeconomylaw.illness.manage"), "病気システムの管理権限が必要です。");
        Player target = Bukkit.getPlayerExact(value(args, 2));
        require(target != null, "オンラインの対象プレイヤーが見つかりません。");
        if (operation.equals("status")) illness.status(sender, target);
        else if (operation.equals("seed")) illness.seed(target, value(args, 3));
        else illness.clear(target, value(args, 3));
    }

    private void blackMarket(Player player, String[] args) {
        switch (args.length == 1 ? "gui" : action(args, 1)) {
            case "gui" -> blackMarketMenu.open(player);
            case "list" -> blackMarket.list(player, cents(value(args, 2), 1, Input.MAX_CASH));
            case "trade" -> blackMarket.trade(player, knownPlayer(value(args, 2)).getUniqueId(), cents(value(args, 3), 1, Input.MAX_CASH));
            case "buy" -> blackMarket.buy(player, value(args, 2));
            case "cancel" -> blackMarket.cancel(player, value(args, 2));
            case "claims" -> show(player, blackMarket.claims(player.getUniqueId()));
            case "claim" -> blackMarket.claim(player, value(args, 2));
            default -> throw new State.Rejected("使い方 /tel blackmarket <GUI|list|trade|buy|cancel|claims|claim>");
        }
    }

    private void auction(Player player, String[] args) {
        if (args.length == 1 || action(args, 1).equals("gui")) {
            menus.open(player, Menus.Screen.AUCTION);
            return;
        }
        switch (action(args, 1)) {
            case "list" -> auctions.list(player, cash(args, 2), number(value(args, 3), 1, 10_080));
            case "bid" -> auctions.bid(player, key(value(args, 2)), cash(args, 3));
            case "cancel" -> auctions.cancel(player, key(value(args, 2)));
            case "claims" -> show(player, auctions.claims(player.getUniqueId()));
            case "claim" -> auctions.claim(player, key(value(args, 2)));
            default -> throw new State.Rejected("使い方 /tel help auction");
        }
    }

    private void bank(Player player, String[] args) {
        String action = action(args, 1);
        if (action.equals("list")) {
            show(player, banks.ids());
            return;
        }
        String id = key(value(args, 2));
        switch (action) {
            case "create" -> {
                banks.create(player, id, text(args, 3, 80));
                player.sendMessage("銀行を開設しました。 " + id);
            }
            case "info" -> banks.info(player, id);
            case "deposit", "withdraw" -> banks.move(player, id, cash(args, 3), action.equals("deposit"));
            case "fee" -> {
                banks.fee(player, id, cents(value(args, 3), 0, 1_000));
                player.sendMessage("入金手数料を設定しました。");
            }
            case "collect" -> banks.collect(player, id);
            default -> throw new State.Rejected("使い方 /tel help bank");
        }
    }

    private void law(Player player, String[] args) {
        switch (action(args, 1)) {
            case "list" -> {
                List<Civics.Entry> laws = civics.documents(player, Civics.Document.LAW);
                if (laws.isEmpty()) player.sendMessage("登録された法律がありません。");
                for (Civics.Entry law : laws) player.sendMessage(law.id() + " / " + law.title());
            }
            case "show" -> {
                String selector = text(args, 2, 80);
                Civics.Entry law = civics.documents(player, Civics.Document.LAW).stream()
                    .filter(entry -> entry.id().equalsIgnoreCase(selector) || entry.title().equalsIgnoreCase(selector))
                    .findFirst().orElseThrow(() -> new State.Rejected("指定の法律が見つかりません。"));
                player.sendMessage(law.title() + " / " + law.body());
                if (!law.penalty().isEmpty()) player.sendMessage("罰則 " + law.penalty());
                if (!law.note().isEmpty()) player.sendMessage("追記 " + law.note());
            }
            case "set", "remove" -> {
                boolean set = action(args, 1).equals("set");
                civics.changeLegacyLaw(player, key(value(args, 2)), set ? text(args, 3, 400) : null);

            }
            default -> throw new State.Rejected("使い方 /tel help law");
        }
    }

    private void role(Player player, String[] args) {
        String action = action(args, 1);
        if (action.equals("mine")) {
            show(player, government.roles(player));
            return;
        }
        require(action.equals("grant") || action.equals("revoke"), "使い方 /tel help law");
        government.grant(player, knownPlayer(value(args, 2)).getUniqueId(),
            parse(Government.Role.class, value(args, 3)), action.equals("grant"));
        player.sendMessage("国内の役職を更新しました。");
    }

    private void tax(Player player, String[] args) {
        String action = args.length == 1 ? "show" : action(args, 1);
        switch (action) {
            case "show" -> player.sendMessage(government.tax(player));
            case "set" -> {
                long rate = cents(value(args, 2), 0, 10_000);
                government.tax(player, rate);
                player.sendMessage("証券税を " + money(rate) + "% に設定しました。");
            }
            case "collect" -> government.collect(player);
            default -> throw new State.Rejected("使い方 /tel tax [show|set <割合>|collect]");
        }
    }

    private void jail(Player player, String[] args) {
        String action = action(args, 1);
        switch (action) {
            case "arrest" -> {
                Player target = Bukkit.getPlayerExact(value(args, 2));
                require(target != null, "オンラインの対象プレイヤーが見つかりません。");
                String lawId = value(args, 4).toLowerCase(Locale.ROOT);
                require(lawId.matches("[a-z0-9_-]{2,36}"), "法令 ID が無効です。");
                long reward = government.jail(player, target, number(value(args, 3), 1, 10_080), lawId, wanted);
                target.closeInventory();
                jail.sendToJail(target);
                player.sendMessage(target.getName() + " を拘禁しました。");
                if (reward > 0) player.sendMessage("指名手配の懸賞金 " + money(reward) + " を受け取りました。");
            }
            case "release" -> {
                OfflinePlayer target = knownPlayer(value(args, 2));
                government.release(player, target);
                player.sendMessage("拘禁を解除しました。");
            }
            default -> throw new State.Rejected("使い方 /tel help law");
        }
    }

    private void help(Player player, String topic) {
        String[] lines = switch (topic) {
            case "company" -> new String[]{
                "/tel company create <ID> <名前>",
                "/tel company list | info <ID>",
                "/tel company invite <ID> <プレイヤー> | join <ID> | leave <ID>",
                "/tel company transfer <ID> <メンバー>",
                "/tel company ipo <ID> <銘柄> <初値>"};
            case "auction" -> new String[]{
                "/tel auction — GUI",
                "/tel auction list <開始価格> <分> — メインハンドを出品",
                "/tel auction bid <ID> <金額> | cancel <ID>",
                "/tel auction claims | claim <ID>"};
            case "bank" -> new String[]{
                "/tel bank create <ID> <名前> | list | info <ID>",
                "/tel bank deposit <ID> <金額> | withdraw <ID> <金額>",
                "/tel bank fee <ID> <割合> | collect <ID>"};
            case "train" -> new String[]{
                "/tel train_route <企業コード> / /tel coupler",
                "/tel train_planner — 乗換案内。切符の一括購入は券売機から",
                "/tel departures / /company train timetable <set|list|delay|cancel|resume|remove>",
                "/tel ic balance / /tel ic charge <金額> / /tel ticket use",
                "/company gate set [both|entry|exit] | remove",
                "/company settlement <set|remove>",
                "/company station rail set [秒] | remove",
                "法人は /corporation を使います。"};
            case "world" -> new String[]{
                "/tel season / /tel illness status",
                "/tel fox call <名前> / /tel fox info",
                "/tel fox <lost|found|recover|lost_list|lost_cancel|reward>",
                "/tel stamp GUI / /tel seasonal GUI",
                "/tel newyear pochi <金額> — 空のポチ袋にお年玉を入れる",
                "/tel plot set religious / /tel plot religious <set|show|list|remove>",
                "/tel nation lockdown <on|off|status> / /tel town lockdown <on|off|status>",
                "/tel nation emergency <declare|clear|status> / /tel town emergency <declare|clear|status>"};
            case "nation" -> new String[]{
                "/tel bulletin — 所属国・所属町のお知らせ",
                "/tel nation wanted <create|revoke|list> / /approval_rating GUI",
                "/tel nation set basic_income <金額> / /tel plot rent <add|set|remove|accept|leave|show>",
                "/tel nation <reaty|alliance|ES|spy> / /tel chat <チャンネル|public> [本文]",
                "/tel blackmarket <GUI|list|trade|buy|cancel|claims|claim>"};
            case "civics" -> new String[]{
                "/tel nation set <MDSA|EA> <制度>",
                "/tel petition [GUI] — 町と国の住民請願",
                "/election GUI / /tel nation election <start|list|show|stand|vote>",
                "/tel nation <impeachment|no_confidence> start <後任のMCID> [理由]",
                "/request <passport|visa|status> / /tel nation <passport|visa|fta|tariffs|border>",
                "/tel nation set PFPP <金額> / /tel political_party <bank|deposit|withdrawal|history|grant>",
                "/tel nation constitution|law <add|remove> / /tel town regulations <add|edit|remove>",
                "/tel constitution GUI / /tel law GUI / /tel regulations GUI",
                "/tel job set <MCID> <judge|prosecutor|policeman|politician>",
                "/tel plot <set|show|puppet|decentralization> / /tel nation puppet <join|rebel|release|status>",
                "/tel political_party <create|remove|add|join|leave|GUI>"};
            case "law" -> new String[]{
                "/tel law list | show <ID> | set <ID> <本文> | remove <ID>",
                "/tel role mine | grant <プレイヤー> <役職> | revoke <プレイヤー> <役職>",
                "役職 minister / legislator / judge / warden / treasurer",
                "/tel tax show | set <割合> | collect",
                "/tel plot set <jail|courthouse|police|legislature> | /tel court",
                "/tel court GUI / /tel help court",
                "/tel jail arrest <プレイヤー> <分> <法律ID> | release <プレイヤー>"};
            case "court" -> new String[]{
                "/tel court GUI — 事件記録と裁判の操作",
                "/tel court create <MCID> [件名]",
                "/tel court charge <事件ID> <法律IDまたは題名>",
                "/tel court judge <事件ID> <acquit|fine|jail|both> [金額] [分] [理由]",
                "/tel court execute <事件ID> / /tel court show <事件ID>"};
            case "fox" -> new String[]{
                "/tel fox call <名前> / /tel fox info",
                "飼い主が近くの成体2匹に油揚げを右クリックで与えると繁殖します。",
                "白狐には赤い前掛けと狐の尾編みを右クリックで付けます。",
                "/tel fox lost <名前またはID> [謝礼] / /tel fox lost_list [ページ]",
                "/tel fox found / /tel fox recover — 現地でキツネに照準を合わせます。",
                "/tel fox lost_cancel <名前またはID> / /tel fox reward [ID]"};
            default -> new String[]{
                "/shopavg [hand] — ショップ価格 GUI / 手持ちの平均単価",
                "/tel market — 証券市場 GUI",
                "/tel buy <銘柄> <数量> | /tel sell <銘柄> <数量>",
                "/tel crypto create <銘柄> <初値> — 手数料 100000",
                "/tel borrow <企業コード> <金額> | info / /tel repayment <企業コード> <金額>",
                "/tel bulletin / /tel court GUI / /tel train_planner",
                "/tel help <company|auction|bank|law|court|civics|train|nation|world>"};
        };
        player.sendMessage(lines);
    }

    private void show(Player player, Collection<String> values) {
        if (values.isEmpty()) {
            player.sendMessage("該当する情報がありません。");
            return;
        }
        List<String> sorted = values.stream().sorted().toList();
        for (int start = 0; start < sorted.size(); start += 8) {
            player.sendMessage(String.join(", ", sorted.subList(start, Math.min(start + 8, sorted.size()))));
        }
    }

    private String action(String[] args, int index) {
        return value(args, index).toLowerCase(Locale.ROOT);
    }

    private long basePrice(String[] args, int index) {
        return cents(value(args, index), 1, 1_000_000);
    }

    private long cash(String[] args, int index) {
        return cents(value(args, index), 1, Input.MAX_CASH);
    }

    private <T extends Enum<T>> T parse(Class<T> type, String value) {
        try {
            return Enum.valueOf(type, value.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException error) {
            throw new State.Rejected("使い方 /tel help law");
        }
    }
}
