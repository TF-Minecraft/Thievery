package net.tfminecraft.thievery;

import net.tfminecraft.thievery.publictake.PublicTakes;
import java.io.File;

import org.bukkit.Bukkit;
import net.tfminecraft.thievery.utils.ThieveryTexts;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

import net.tfminecraft.coreprotect.CoreProtect;
import net.tfminecraft.coreprotect.CoreProtectAPI;
import net.tfminecraft.thievery.cache.Cache;
import net.tfminecraft.thievery.command.CommandManager;
import net.tfminecraft.thievery.command.LockAdminCommand;
import net.tfminecraft.thievery.command.PickpocketCommand;
import net.tfminecraft.thievery.command.RobberyCommand;
import net.tfminecraft.thievery.emote.EmoteSkinListener;
import net.tfminecraft.thievery.loader.CategoryLoader;
import net.tfminecraft.thievery.loader.ConfigLoader;
import net.tfminecraft.thievery.clue.ClearCluesManager;
import net.tfminecraft.thievery.door.ContainerManager;
import net.tfminecraft.thievery.player.CooldownResetService;
import net.tfminecraft.thievery.door.DoorManager;
import net.tfminecraft.thievery.player.InventoryManager;
import net.tfminecraft.thievery.key.KeyCopyListener;
import net.tfminecraft.thievery.key.KeychainListener;
import net.tfminecraft.thievery.door.LockPickManager;
import net.tfminecraft.thievery.door.LockMinigameManager;
import net.tfminecraft.thievery.player.PickpocketManager;
import net.tfminecraft.thievery.player.PlayerManager;
import net.tfminecraft.thievery.player.RiskSetService;
import net.tfminecraft.thievery.player.TraitChecker;
import net.tfminecraft.thievery.robbery.RobberyCharacterListener;
import net.tfminecraft.thievery.robbery.RobberyManager;
import net.tfminecraft.thievery.steal.DisplayStealManager;
import net.tfminecraft.thievery.steal.FurnitureDisplayListener;
import net.tfminecraft.thievery.steal.GraveStealListener;
import net.tfminecraft.thievery.steal.StealGuiUpdater;
import net.tfminecraft.thievery.steal.StealManager;
import net.tfminecraft.thievery.steal.WornAccessorySlots;
import net.tfminecraft.thievery.estate.EstateBridge;
import net.tfminecraft.thievery.estate.LockBlocks;
import net.tfminecraft.thievery.owner.LockFileWriter;
import net.tfminecraft.thievery.owner.LockGuard;
import net.tfminecraft.thievery.owner.LockKindFile;
import net.tfminecraft.thievery.owner.LockStartup;
import net.tfminecraft.thievery.owner.LockStores;
import net.tfminecraft.thievery.timing.LagCompensation;
import net.tfminecraft.thievery.timing.PingSampler;

public class Thievery extends JavaPlugin {

    private static Thievery instance;
    private ContainerManager containerManager;
    private DoorManager doorManager;
    private RobberyManager robberyManager;
    private PickpocketManager pickpocketManager;
    private LockPickManager lockPickManager;
    private LockMinigameManager lockMinigameManager;
    private LockKindFile lockKinds;
    private StealManager stealManager;
    private StealGuiUpdater stealGuiUpdater;
    private final ConfigLoader configLoader = new ConfigLoader();
    private final CategoryLoader categoryLoader = new CategoryLoader();
    private final InventoryManager inventoryManager = new InventoryManager();
    private final PingSampler pingSampler = new PingSampler();
    private static final PlayerManager playerManager = new PlayerManager();

    @Override
    public void onEnable() {
        // Listeners below check this flag on every event; locks stay frozen until the gates at the end pass.
        LockGuard.enter("starting up");
        // Lock saves are fsynced on a writer thread; a failed write's cache cleanup comes back to the main thread.
        LockFileWriter.start(Bukkit.getLogger(), this::onMainThread);
        if (!TraitChecker.detectCharacterApi()) {
            getLogger().warning("TLibs is older than 2.3.0, so lockpicking, robbery and pickpocketing that need"
                    + " character traits are denied. Locks and doors stay protected. Update TLibs and restart.");
        }
        instance = this;
        createConfigs();
        loadConfigs();
        setPlugins();
        containerManager = new ContainerManager(net.tfminecraft.thievery.door.FeedbackPreferences.load(
                getDataFolder().toPath().resolve("feedback-off.txt"), getLogger()));
        stealManager = new StealManager();
        lockPickManager = new LockPickManager();
        doorManager = new DoorManager(lockPickManager);
        lockMinigameManager = new LockMinigameManager(lockPickManager);
        Targeting targeting = new Targeting(this::busy);
        getServer().getPluginManager().registerEvents(targeting, this);
        getServer().getScheduler().runTaskTimer(this, () -> targeting.tick(System.currentTimeMillis()), 20L, 20L);
        robberyManager = new RobberyManager(targeting);
        pickpocketManager = new PickpocketManager(lockMinigameManager, targeting);
        if (getServer().getPluginManager().isPluginEnabled("ItemsAdder")) {
            getServer().getPluginManager().registerEvents(new EmoteSkinListener(this), this);
        }
        stealGuiUpdater = new StealGuiUpdater(stealManager);
        stealGuiUpdater.start();
        CooldownResetService cooldownResetService = new CooldownResetService(lockPickManager);
        RiskSetService riskSetService = new RiskSetService();
        ClearCluesManager clearCluesManager = new ClearCluesManager(targeting);

        LockAdminCommand lockAdminCommand = new LockAdminCommand(
                getDataFolder().toPath().resolve("logs").resolve("locks-audit.log"), getLogger());
        CommandManager commandManager = new CommandManager(containerManager, inventoryManager, cooldownResetService,
                riskSetService, clearCluesManager, lockAdminCommand);
        getCommand("thievery").setExecutor(commandManager);
        getCommand("thievery").setTabCompleter(commandManager);
        getCommand("storage").setExecutor((sender, command, label, args) ->
                commandManager.onCommand(sender, command, label, new String[] {"storage"}));
        getCommand("storage").setTabCompleter((sender, command, alias, args) -> java.util.List.of());
        getCommand("robbery").setExecutor(new RobberyCommand(robberyManager));
        getCommand("robbery").setTabCompleter(new RobberyCommand(robberyManager));
        getCommand("pickpocket").setExecutor(new PickpocketCommand(pickpocketManager));
        getCommand("pickpocket").setTabCompleter(new PickpocketCommand(pickpocketManager));

        getServer().getPluginManager().registerEvents(stealManager, this);
        getServer().getPluginManager().registerEvents(new GraveStealListener(), this);
        getServer().getPluginManager().registerEvents(clearCluesManager, this);
        getServer().getPluginManager().registerEvents(containerManager, this);
        getServer().getPluginManager().registerEvents(new net.tfminecraft.thievery.door.LockMenu(), this);
        getServer().getPluginManager().registerEvents(lockMinigameManager, this);
        getServer().getPluginManager().registerEvents(doorManager, this);
        getServer().getPluginManager().registerEvents(robberyManager, this);
        if (TraitChecker.characterApiAvailable()) {
            getServer().getPluginManager().registerEvents(new RobberyCharacterListener(robberyManager), this);
        }
        getServer().getPluginManager().registerEvents(pickpocketManager, this);
        getServer().getPluginManager().registerEvents(playerManager, this);
        getServer().getPluginManager().registerEvents(inventoryManager, this);
        getServer().getPluginManager().registerEvents(new KeychainListener(), this);
        getServer().getPluginManager().registerEvents(new KeyCopyListener(), this);
        DisplayStealManager displayStealManager = new DisplayStealManager(lockPickManager);
        getServer().getPluginManager().registerEvents(displayStealManager, this);
        if (Cache.interactibleFurniture) {
            getServer().getPluginManager().registerEvents(new FurnitureDisplayListener(displayStealManager), this);
        }

        playerManager.start();
        // Lockpick clicks are judged on each thief's usual ping, sampled once a second.
        LagCompensation.configure(pingSampler,
                getDataFolder().toPath().resolve("logs").resolve("minigame-timing.log"), getLogger());
        getServer().getPluginManager().registerEvents(pingSampler, this);
        pingSampler.start(this);

        // Every lock listener is registered by now, in guard mode. The gates and the migration run here, on the
        // main thread before anyone can join; a failed gate keeps the guard on until a restart.
        LockStores stores = LockStores.defaults(getDataFolder());
        if (LockStartup.start(stores, getLogger())) {
            // What was seen of locked blocks before the restart; chunk loads add to it, saved at most once a minute
            // off the main thread.
            lockKinds = new LockKindFile(stores, getDataFolder().toPath().resolve(LockKindFile.FILE), getLogger(),
                    task -> Bukkit.getScheduler().runTaskAsynchronously(this, task));
            lockKinds.load();
            getServer().getPluginManager().registerEvents(new LockBlocks(), this);
            Bukkit.getScheduler().runTaskTimer(this, lockKinds::saveIfChanged, 1200L, 1200L);
        }
        // What outsiders took from public containers, saved every minute and on disable.
        PublicTakes publicTakes = PublicTakes.open(getDataFolder().toPath().resolve("public-takes.json"), getLogger());
        getServer().getPluginManager().registerEvents(publicTakes, this);
        Bukkit.getScheduler().runTaskTimer(this, publicTakes::save, 1200L, 1200L);
        // Only now, with the locks loaded, can the estate service ask Thievery to settle.
        EstateBridge.register(this, getLogger());

        Bukkit.getOnlinePlayers().forEach(player -> {
            if (player.hasPermission("thievery.admin")) {
                containerManager.enableFeedback(player);
            }
        });

        getLogger().info("Thievery Plugin Enabled!");
        if (!net.tfminecraft.advancedcrafting.utils.ThieveryBridge.isPluginReady()) {
            getLogger().warning("AdvancedCrafting is not available; AC categories and valuation will be limited.");
        }
    }

    @Override
    public void onDisable() {
        try {
            if (lockMinigameManager != null) {
                lockMinigameManager.cancelAll();
            }
            if (stealGuiUpdater != null) {
                stealGuiUpdater.stop();
            }
            playerManager.unloadAll();
            playerManager.stop();
            pingSampler.stop();
        } finally {
            // Every queued lock write is on disk before the server goes on, even when a step above failed, and a
            // re-enable starts a fresh writer.
            LockFileWriter.stop();
        }
        if (lockKinds != null) {
            lockKinds.saveNow();
        }
        PublicTakes.get().save();
    }

    // A write that fails while the plugin is disabling has nothing left to clean up: its caches go with the plugin.
    void onMainThread(Runnable task) {
        if (isEnabled()) {
            Bukkit.getScheduler().runTask(this, task);
        }
    }

    public void loadPlayers() {
        playerManager.loadAll();
    }

    public void reload() {
        // Running picks would carry on under the new settings; end them without a penalty, as a shutdown does.
        lockMinigameManager.cancelAll();
        playerManager.unloadAll();
        loadConfigs();
        setPlugins();
        playerManager.start();
    }

    public void reloadMessage(Player player) {
        player.sendMessage(ThieveryTexts.msg(ThieveryTexts.SUCCESS + "[Thievery]" + ThieveryTexts.WARN + " Reloading plugin..."));
        reload();
        player.sendMessage(ThieveryTexts.msg(ThieveryTexts.SUCCESS + "[Thievery]" + ThieveryTexts.WARN + " Reloading complete!"));
    }

    public static Thievery getInstance() {
        return instance;
    }

    public LockPickManager getLockPickManager() {
        return lockPickManager;
    }

    public LockMinigameManager getLockMinigameManager() {
        return lockMinigameManager;
    }

    public ContainerManager getContainerManager() {
        return containerManager;
    }

    public static PlayerManager getPlayerManager() {
        return playerManager;
    }

    public void createConfigs() {
        String[] files = {
                "config.yml",
                "categories.yml"
        };
        for (String s : files) {
            File newConfigFile = new File(getDataFolder(), s);
            if (!newConfigFile.exists()) {
                newConfigFile.getParentFile().mkdirs();
                saveResource(s, false);
            }
        }
    }

    public void loadConfigs() {
        configLoader.loadConfig(new File(getDataFolder(), "config.yml"));
        categoryLoader.load(new File(getDataFolder(), "categories.yml"));
        WornAccessorySlots.load(getServer().getPluginManager().getPlugin("MMOInventory"), getLogger());
    }

    public void setPlugins() {
        Cache.coreProtect = false;
        Plugin plugin = getServer().getPluginManager().getPlugin("CoreProtect");

        if (plugin != null && plugin.isEnabled() && plugin instanceof CoreProtect) {
            Cache.coreProtect = true;
        }

        Plugin furniture = getServer().getPluginManager().getPlugin("InteractibleFurniture");
        Cache.interactibleFurniture = furniture != null && furniture.isEnabled();
    }

    public static CoreProtectAPI getCoreProtect() {
        Plugin coreProtect = getInstance().getServer().getPluginManager().getPlugin("CoreProtect");

        if (coreProtect == null || !(coreProtect instanceof CoreProtect)) {
            return null;
        }

        CoreProtectAPI CoreProtect = ((CoreProtect) coreProtect).getAPI();
        if (CoreProtect.isEnabled() == false) {
            return null;
        }

        if (CoreProtect.APIVersion() < 10) {
            return null;
        }

        return CoreProtect;
    }

    boolean busy(java.util.UUID id) {
        return lockMinigameManager.isPlaying(id) || stealManager.hasSession(id) || robberyManager.isVictimRestrained(id);
    }

}
