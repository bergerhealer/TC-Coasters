package com.bergerkiller.bukkit.coasters;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.logging.Level;

import com.bergerkiller.bukkit.coasters.editor.PlayerRegionViewRange;
import com.bergerkiller.bukkit.coasters.editor.TCCoastersDisplay;
import com.bergerkiller.bukkit.coasters.tracks.TrackNodeSignLookup;
import com.bergerkiller.bukkit.common.bases.IntVector3;
import com.bergerkiller.bukkit.common.map.MapDisplay;
import com.bergerkiller.bukkit.tc.rails.WorldRailLookup;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.Listener;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

import com.bergerkiller.bukkit.coasters.commands.TCCoastersCommands;
import com.bergerkiller.bukkit.coasters.csv.TrackCSV;
import com.bergerkiller.bukkit.coasters.editor.PlayerEditState;
import com.bergerkiller.bukkit.coasters.editor.PlayerEditTool;
import com.bergerkiller.bukkit.coasters.objects.TrackObjectTypeLight;
import com.bergerkiller.bukkit.coasters.signs.actions.SignActionPower;
import com.bergerkiller.bukkit.coasters.signs.actions.SignActionTrackAnimate;
import com.bergerkiller.bukkit.coasters.signs.power.NamedPowerChannel;
import com.bergerkiller.bukkit.coasters.tracks.TrackCoaster;
import com.bergerkiller.bukkit.coasters.util.QueuedTask;
import com.bergerkiller.bukkit.coasters.world.CoasterWorld;
import com.bergerkiller.bukkit.coasters.world.CoasterWorldImpl;
import com.bergerkiller.bukkit.common.AsyncTask;
import com.bergerkiller.bukkit.common.Common;
import com.bergerkiller.bukkit.common.Hastebin;
import com.bergerkiller.bukkit.common.PluginBase;
import com.bergerkiller.bukkit.common.Task;
import com.bergerkiller.bukkit.common.collections.FastIdentityHashMap;
import com.bergerkiller.bukkit.common.config.FileConfiguration;
import com.bergerkiller.bukkit.common.io.ByteArrayIOStream;
import com.bergerkiller.bukkit.common.localization.LocalizationEnum;
import com.bergerkiller.bukkit.common.map.MapResourcePack;
import com.bergerkiller.bukkit.common.utils.CommonUtil;
import com.bergerkiller.bukkit.common.wrappers.HumanHand;
import com.bergerkiller.bukkit.tc.TCConfig;
import com.bergerkiller.bukkit.tc.rails.type.RailType;
import com.bergerkiller.bukkit.tc.signactions.SignAction;

public class TCCoasters extends PluginBase {
    private static final double DEFAULT_SMOOTHNESS = 10000.0;
    private static final boolean DEFAULT_GLOWING_SELECTIONS = true;
    private static final int DEFAULT_PARTICLE_VIEW_RANGE = 64;
    private static final int DEFAULT_MAXIMUM_PARTICLE_COUNT = 3000;
    private static final boolean DEFAULT_MAXIMUM_PARTICLE_WARNING = false;
    private static final boolean DEFAULT_PLOTSQUARED_ENABLED = false;
    private static final boolean DEFAULT_LIGHTAPI_ENABLED = true;
    private static final boolean DEFAULT_LEASH_GLITCH_FIX = false;
    private Task worldUpdateTask, runQueuedTasksTask, updatePlayerEditStatesTask, autosaveTask;
    private TCCoastersCommands commands;
    private final CoasterRailType coasterRailType = new CoasterRailType(this);
    private final SignActionPower powerSignAction = new SignActionPower(this);
    private final List<SignAction> registeredSignActions = Arrays.asList(
            powerSignAction, new SignActionTrackAnimate());
    private final Hastebin hastebin = new Hastebin(this);
    private final TrackNodeSignLookup signLookup = new TrackNodeSignLookup();
    private final TCCoastersListener listener = new TCCoastersListener(this);
    private final TCCoastersInteractionListener interactionListener = new TCCoastersInteractionListener(this);
    private final Map<Player, PlayerEditState> editStates = new HashMap<Player, PlayerEditState>();
    private final FastIdentityHashMap<World, CoasterWorldImpl> worlds = new FastIdentityHashMap<World, CoasterWorldImpl>();
    private final QueuedTask<Player> noPermDebounce = QueuedTask.create(20, QueuedTask.Precondition.none(), player -> {});
    private double smoothness = DEFAULT_SMOOTHNESS;
    private boolean glowingSelections = DEFAULT_GLOWING_SELECTIONS;
    private int particleViewRange = DEFAULT_PARTICLE_VIEW_RANGE;
    private int maximumParticleViewRange = DEFAULT_PARTICLE_VIEW_RANGE;
    private int maximumParticleCount = DEFAULT_MAXIMUM_PARTICLE_COUNT;
    private boolean maximumParticleWarning = DEFAULT_MAXIMUM_PARTICLE_WARNING;
    private boolean plotSquaredEnabled = DEFAULT_PLOTSQUARED_ENABLED;
    private boolean lightAPIEnabled = DEFAULT_LIGHTAPI_ENABLED;
    private boolean fixLeashGlitch = DEFAULT_LEASH_GLITCH_FIX;
    private boolean lightAPIFound = false;
    private boolean isDisabled = false;
    private Listener plotSquaredHandler = null;
    private File importFolder, exportFolder;

    public void unloadWorld(World world) {
        CoasterWorldImpl coasterWorld = worlds.get(world);
        if (coasterWorld != null) {
            coasterWorld.unload();
            worlds.remove(world);
        }
    }

    /**
     * Resolves the config folder for a world, matching its name case-insensitively
     * and its UUID exactly.
     *
     * @param world World to resolve the config folder for
     * @return Existing matching folder, or the exact path for a new folder
     */
    public File resolveWorldConfigFolder(World world) {
        File dataFolder = getDataFolder();
        String worldName = world.getName();
        String suffix = "_" + world.getUID();
        File exact = new File(dataFolder, worldName + suffix);
        if (exact.exists()) {
            return exact;
        }

        File[] entries = dataFolder.listFiles();
        if (entries == null) {
            if (dataFolder.isDirectory()) {
                getLogger().warning("Could not list world config folders in " + dataFolder);
            }
            return exact;
        }

        File match = null;
        boolean ambiguous = false;
        for (File entry : entries) {
            String name = entry.getName();
            if (entry.isDirectory() && name.endsWith(suffix)
                    && name.substring(0, name.length() - suffix.length()).equalsIgnoreCase(worldName)) {
                if (match == null) {
                    match = entry;
                } else {
                    ambiguous = true;
                    if (name.compareTo(match.getName()) < 0) {
                        match = entry;
                    }
                }
            }
        }
        if (ambiguous) {
            getLogger().warning("Multiple case-insensitive world config folders match " + exact
                    + "; using " + match);
        }
        return match == null ? exact : match;
    }

    public CoasterRailType getRailType() {
        return this.coasterRailType;
    }

    /**
     * Gets the by-node-sign-key sign lookup. All TCC signs are registered here, mapped to
     * their unique key.
     *
     * @return TCC Sign Lookup
     */
    public TrackNodeSignLookup getSignLookup() {
        return signLookup;
    }

    /**
     * Gets all the coaster information stored for a particular World
     * 
     * @param world
     * @return world coaster information
     */
    public CoasterWorld getCoasterWorld(World world) {
        CoasterWorldImpl coasterWorld = this.worlds.get(world);
        if (coasterWorld == null) {
            if (this.isDisabled) {
                throw new IllegalStateException("TC-Coasters is disabled");
            }
            coasterWorld = new CoasterWorldImpl(this, world);
            this.worlds.put(world, coasterWorld);
            coasterWorld.load();
            if (isEnabled()) {
                coasterWorld.enable();
            }
        }
        return coasterWorld;
    }

    /**
     * Gets all the coaster worlds on which coaster information is stored
     * 
     * @return coaster worlds
     */
    public Collection<CoasterWorld> getCoasterWorlds() {
        return CommonUtil.unsafeCast(this.worlds.values());
    }

    /**
     * Gets the resource pack used when drawing icons and 3d models
     * 
     * @return resource pack
     */
    public MapResourcePack getResourcePack() {
        return TCConfig.resourcePack; // return TrainCarts' RP
    }

    /**
     * Gets the hastebin configuration
     *
     * @return hastebin
     */
    public Hastebin getHastebin() {
        return this.hastebin;
    }

    /**
     * Gets whether the leash glitching fix for MC 1.17 and later is enabled in the configuration
     *
     * @return True if enabled
     */
    public boolean isLeashGlitchFixEnabled() {
        return this.fixLeashGlitch;
    }

    public synchronized void forAllEditStates(Consumer<PlayerEditState> function) {
        for (PlayerEditState editState : editStates.values()) {
            function.accept(editState);
        }
    }

    public synchronized List<Player> getPlayersWithEditStates() {
        return new ArrayList<Player>(editStates.keySet());
    }

    public synchronized PlayerEditState getEditState(Player player) {
        PlayerEditState state = editStates.get(player);
        if (state == null) {
            if (isDisabled) {
                throw new IllegalStateException("TC-Coasters is disabled");
            }
            state = new PlayerEditState(this, player);
            editStates.put(player, state);
            state.load();
        }
        return state;
    }

    public synchronized void logoutPlayer(Player player) {
        PlayerEditState state = editStates.get(player);
        if (state != null) {
            state.save();
            editStates.remove(player);
        }

        // Ensure particle state is reset, otherwise when player rejoins the player can't
        // see particles spawn in anymore
        CoasterWorld world = this.getCoasterWorld(player.getWorld());
        world.getParticles().hideAllFor(player);
    }

    public FileConfiguration getPlayerConfig(Player player) {
        File folder = new File(this.getDataFolder(), "players");
        if (!folder.exists()) {
            folder.mkdirs();
        }
        return new FileConfiguration(new File(folder, player.getUniqueId().toString() + ".yml"));
    }

    /**
     * Attempts to find the coaster by a given name
     * 
     * @param name
     * @return coaster
     */
    public TrackCoaster findCoaster(String name) {
        for (CoasterWorld world : this.worlds.values()) {
            TrackCoaster coaster = world.getTracks().findCoaster(name);
            if (coaster != null) {
                return coaster;
            }
        }
        return null;
    }

    /**
     * Comes up with a coaster name that does not yet exist
     * 
     * @return free coaster name
     */
    public String generateNewCoasterName() {
        for (int i = 1;;i++) {
            String name = "coaster" + i;
            if (findCoaster(name) == null) {
                return name;
            }
        }
    }

    /**
     * Looks up a named power channel on any of the loaded worlds. If the same state is used
     * in more than one place, the returned power state controls both. If no power states
     * by this name could be found, returns null.
     *
     * @param name Name of the power state
     * @return Found sign named power channel, or null if not found
     */
    public NamedPowerChannel findGlobalPowerState(String name) {
        // First see if the name starts with a world name prefix of one of the worlds
        // If so, find a state on that world specifically.
        CoasterWorld matchedWorld = findCoasterWorldByPrefix(name);
        if (matchedWorld != null) {
            NamedPowerChannel state = matchedWorld.getNamedPowerChannels().findIfExists(
                    name.substring(matchedWorld.getBukkitWorld().getName().length() + 1));
            if (state != null) {
                return state;
            }
        }

        List<NamedPowerChannel> results = new ArrayList<>();
        for (CoasterWorld world : this.worlds.values()) {
            NamedPowerChannel state = world.getNamedPowerChannels().findIfExists(name);
            if (state != null) {
                results.add(state);
            }
        }
        return NamedPowerChannel.multiple(results);
    }

    /**
     * Looks for a CoasterWorld that is loaded and where the input text starts
     * with this world's name (case sensitive) followed by a '.'
     *
     * @param text Input text
     * @return Matched CoasterWorld, or <i>null</i> if none match
     */
    public CoasterWorld findCoasterWorldByPrefix(String text) {
        for (CoasterWorld world : this.worlds.values()) {
            World loadedWorld = world.getBukkitWorld();
            if (loadedWorld == null) {
                continue;
            }
            String worldName = loadedWorld.getName();
            if (text.length() > worldName.length()
                    && text.startsWith(worldName)
                    && text.charAt(worldName.length()) == '.'
            ) {
                return world;
            }
        }

        return null;
    }

    /**
     * Gets the smoothness of the tracks created
     * 
     * @return smoothness, higher values is smoother
     */
    public double getSmoothness() {
        return this.smoothness;
    }

    /**
     * Sets a new smoothness value
     *
     * @param value Smoothness
     */
    public void setSmoothness(double value) {
        if (this.smoothness != value) {
            this.smoothness = value;

            // Update config.yml
            {
                FileConfiguration config = new FileConfiguration(this);
                config.load();
                config.set("smoothness", this.smoothness);
                config.save();
            }
        }
    }

    /**
     * Gets whether selections should be glowing
     *
     * @return true if selections should glow
     */
    public boolean getGlowingSelections() {
        return this.glowingSelections;
    }

    /**
     * Sets whether selections should be glowing
     *
     * @param enabled New option
     */
    public void setGlowingSelections(boolean enabled) {
        if (this.glowingSelections != enabled) {
            this.glowingSelections = enabled;

            // Update config.yml
            {
                FileConfiguration config = new FileConfiguration(this);
                config.load();
                config.set("glowing-selections", this.glowingSelections);
                config.save();
            }
        }
    }

    /**
     * Whether PlotSquared is enabled in the configuration and the plugin is loaded
     * 
     * @return True if plot squared is enabled
     */
    public boolean isPlotSquaredEnabled() {
        return this.plotSquaredEnabled && this.plotSquaredHandler != null;
    }

    /**
     * Gets the default particle view range. Players can see particles when
     * below this distance away from a particle. Players can set a different
     * view range for themselves too, so this is a default/initial value.
     * 
     * @return particle view range
     */
    public int getParticleViewRange() {
        return this.particleViewRange;
    }

    /**
     * Gets the maximum particle view range players can set for themselves.
     *
     * @return maximum particle view range
     * @see #getParticleViewRange()
     */
    public int getMaximumParticleViewRange() {
        return this.maximumParticleViewRange;
    }

    /**
     * Gets the maximum number of particles that can be visible to a player at once
     * 
     * @return maximum particle count
     */
    public int getMaximumParticleCount() {
        return this.maximumParticleCount;
    }

    /**
     * Gets whether a message is sent to the player when (first) exceeding the maximum
     * particle limit
     *
     * @return show maximum particle warning
     */
    public boolean isMaximumParticleWarningEnabled() {
        return maximumParticleWarning;
    }

    /**
     * Gets the folder where coasters csv files are exported to when using
     * the export command
     *
     * @return Export folder
     */
    public File getExportFolder() {
        return this.exportFolder;
    }

    @Override
    public void onLoad() {
        // Load configuration
        FileConfiguration config = new FileConfiguration(this);
        config.load();
        config.setHeader("smoothness", "\nSpecifies how smoothly trains drive over the tracks, especially in curves");
        config.addHeader("smoothness", "Very high values may cause performance issues");
        this.smoothness = config.get("smoothness", DEFAULT_SMOOTHNESS);
        config.setHeader("glowing-selections", "\nSpecifies if selected nodes should be glowing.");
        config.addHeader("glowing-selections", "Glowing nodes are visible through walls.");
        this.glowingSelections = config.get("glowing-selections", DEFAULT_GLOWING_SELECTIONS);
        config.setHeader("fixLeashGlitch", "\nSince Minecraft 1.17 this bug exists: https://bugs.mojang.com/browse/MC-212629");
        config.addHeader("fixLeashGlitch", "This 'fix' fixes this bug by spawning an armorstand with wooden button that 'attracts' the glitched leash");
        config.addHeader("fixLeashGlitch", "If enables, this fix will be applied for clients on MC 1.17 and later. 1.16 and before are unaffected.");
        config.addHeader("fixLeashGlitch", "If you incorporate a resource pack with a texture fix for this, this can be turned off");
        config.addHeader("fixLeashGlitch", "Be aware that this fix can cause a whole lot more client lag!");
        config.addHeader("fixLeashGlitch", "This fix will not fix it for Optifine clients.");
        this.fixLeashGlitch = config.get("fixLeashGlitch", DEFAULT_LEASH_GLITCH_FIX);
        config.setHeader("hastebinServer", "\nThe hastebin server which is used to upload coaster tracks");
        config.addHeader("hastebinServer", "This will be used when using the /tcc export command");
        this.hastebin.setServer(config.get("hastebinServer", "https://paste.traincarts.net"));
        config.setHeader("particleViewRange", "\nMaximum block distance away from particles where players can see them by default");
        config.addHeader("particleViewRange", "Lowering this range may help reduce lag in the client if a lot of particles are displayed");
        config.addHeader("particleViewRange", "Players can change this default value for themselves using /tcc option particleviewrange");
        this.particleViewRange = config.get("particleViewRange", DEFAULT_PARTICLE_VIEW_RANGE);
        config.setHeader("maximumParticleViewRange", "\nMaximum value for particleViewRange players can set using /tcc option particleviewrange");
        this.maximumParticleViewRange = config.get("maximumParticleViewRange", this.particleViewRange);
        config.setHeader("maximumParticleCount", "\nMaximum number of particles that can be visible to a player at one time");
        config.addHeader("maximumParticleCount", "When more particles are visible than this, the player sees a warning, and some particles are hidden");
        config.addHeader("maximumParticleCount", "This can be used to prevent a total lag-out of the client when accidentally creating a lot of track");
        this.maximumParticleCount = config.get("maximumParticleCount", DEFAULT_MAXIMUM_PARTICLE_COUNT);
        config.setHeader("maximumParticleWarning", "\nWhether to send a warning message to the player when the maximum number of particles is exceeded");
        this.maximumParticleWarning = config.get("maximumParticleWarning", DEFAULT_MAXIMUM_PARTICLE_WARNING);
        config.setHeader("plotSquaredEnabled", "\nWhether track editing permission integration with PlotSquared is enabled");
        config.addHeader("plotSquaredEnabled", "Players will be unable to edit coasters outside of their personal plot");
        config.addHeader("plotSquaredEnabled", "Give players the 'train.coasters.plotsquared.use' permission to use TCC in their plots");
        this.plotSquaredEnabled = config.get("plotSquaredEnabled", DEFAULT_PLOTSQUARED_ENABLED);
        config.setHeader("lightAPIEnabled", "\nWhether the light track object is made available when LightAPI is detected");
        this.lightAPIEnabled = config.get("lightAPIEnabled", DEFAULT_LIGHTAPI_ENABLED);
        config.setHeader("priority", "\nWhether TC-Coasters track have priority over other rail types, like vanilla track");
        boolean priority = config.get("priority", false);
        config.save();

        // Might be important if in the future some rogue plugin management plugin re-uses the constructed class or something
        isDisabled = false;

        // Signs must be made available by their unique key as soon as possible
        signLookup.register();

        // Magic! Done early before trains are initialized that need this rails.
        RailType.register(this.coasterRailType, priority);

        // More magic! Done early so signs are activated on spawn.
        registeredSignActions.forEach(SignAction::register);

        // Loads/activates the tcc-power signs
        powerSignAction.initPowerMeta();

        // Before loading coasters, detect LightAPI
        // We don't know yet it has enabled, but we'll assume that it will.
        // Check this isnt the legacy LightAPI as it does not work at all
        {
            Plugin plugin = Bukkit.getPluginManager().getPlugin("LightAPI");
            if (plugin != null && !plugin.getDescription().getMain().equals("ru.beykerykt.minecraft.lightapi.bukkit.impl.BukkitPlugin")) {
                this.updateDependency(plugin, plugin.getName(), true);
            }
        }

        // When API is supported, make the tcc-max-view available
        if (Common.hasCapability("Module:RegionFlagTracker")) {
            enableTCCMaxViewRegionFlagTracker();
        }
    }

    private void enableTCCMaxViewRegionFlagTracker() {
        PlayerRegionViewRange.register(this);
    }

    @Override
    public void enable() {
        // Check before enabling
        if (!Common.hasCapability("Common:MapDisplay:CustomItemType")) {
            throw new RuntimeException("BKCommonLib is too old! Please update BKCommonLib!");
        }

        // Annoying little hack, this is the best way to avoid complete horrible breakage for people...
        try {
            WorldRailLookup.class.getMethod("redetectRailsAtBlock", IntVector3.class);
        } catch (NoSuchMethodException ex) {
            throw new RuntimeException("TrainCarts is too old! Please update to the latest version.");
        }

        this.listener.enable();
        this.interactionListener.enable();

        // LightAPI may not have enabled right, correct for this
        {
            Plugin plugin = Bukkit.getPluginManager().getPlugin("LightAPI");
            if (plugin != null) {
                this.updateDependency(plugin, plugin.getName(), plugin.isEnabled());
            }
        }

        // Load all coasters from csv
        // Note that if between onLoad and enable rails are queried, these worlds
        // may have been loaded earlier. These implicit loads only have an effect
        // when there's no trains on the worlds.
        for (World world : Bukkit.getWorlds()) {
            this.getCoasterWorld(world);
        }

        // Start firing off any scheduled pulse changes
        for (CoasterWorldImpl world : new ArrayList<>(worlds.values())) {
            world.enable();
        }

        // Schedule some background tasks
        this.worldUpdateTask = (new WorldUpdateTask()).start(1, 1);
        this.runQueuedTasksTask = (new RunQueuedTasksTask()).start(1, 1);
        this.updatePlayerEditStatesTask = (new UpdatePlayerEditStatesTask()).start(1, 1);

        // Import/export folders
        this.importFolder = this.getDataFile("import");
        this.exportFolder = this.getDataFile("export");
        this.importFolder.mkdirs();
        this.exportFolder.mkdirs();

        // Autosave every 30 seconds approximately
        this.autosaveTask = new AutosaveTask(this).start(30*20, 30*20);

        // Update worlds right away
        this.worldUpdateTask.run();

        // Commands
        this.commands = new TCCoastersCommands();
        this.commands.enable(this);
    }

    @Override
    public void disable() {
        try {
            this.listener.disable();
            this.interactionListener.disable();
            Task.stop(this.worldUpdateTask);
            Task.stop(this.runQueuedTasksTask);
            Task.stop(this.updatePlayerEditStatesTask);
            Task.stop(this.autosaveTask);

            // Log off all players
            for (Player player : getPlayersWithEditStates()) {
                this.logoutPlayer(player);
            }

            // Unregister ourselves
            powerSignAction.deinitPowerMeta();
            registeredSignActions.forEach(SignAction::unregister);
            RailType.unregister(this.coasterRailType);
            signLookup.unregister();

            // Clean up when disabling (save dirty coasters + despawn particles)
            for (World world : Bukkit.getWorlds()) {
                unloadWorld(world);
            }
        } finally {
            // At this point everything is disabled
            // Guarantee nobody will touch TCC again by explicitly CLEARING all worlds
            isDisabled = true;
            worlds.clear();
            editStates.clear();
        }
    }

    /**
     * Performs a soft reload: saves all data to disk, de-initializes partially and re-initializes
     * from disk.
     */
    public void reload() {
        // First, log out all players to guarantee their state is saved and then reset
        for (Player player : getPlayersWithEditStates()) {
            logoutPlayer(player);
        }

        // Unload all coasters, saving coasters that have open changes first
        // The load command should only be used to load new coasters / reload existing ones
        for (World world : Bukkit.getWorlds()) {
            unloadWorld(world);
        }

        // Reload all coasters, getCoasterWorld() will automatically load them
        for (World world : Bukkit.getWorlds()) {
            getCoasterWorld(world);
        }

        // Ensure that tcc-power signs hook back up to their named power channel again
        powerSignAction.reloadAllRecipients();

        // For all players holding the editor map, reload it
        for (TCCoastersDisplay display : MapDisplay.getAllDisplays(TCCoastersDisplay.class)) {
            display.restartDisplay();
        }
    }

    @Override
    public boolean command(CommandSender sender, String command, String[] args) {
        return false; // Not used, we use Cloud now
    }

    @Override
    public void updateDependency(Plugin plugin, String pluginName, boolean enabled) {
        if (pluginName.equals("PlotSquared")) {
            boolean available = enabled && this.plotSquaredEnabled;
            if (available != (this.plotSquaredHandler != null)) {
                if (available) {
                    // Version 4 or version 5?
                    // Could inspect plugin description, but this is more reliable
                    int plotsquared_version;
                    try {
                        Class<?> locationClass = Class.forName("com.plotsquared.core.location.Location");
                        try {
                            locationClass.getDeclaredMethod("at", String.class, int.class, int.class, int.class);
                            plotsquared_version = 6; // Immutable Location with static at method since v6
                        } catch (Throwable t) {
                            plotsquared_version = 5; // Mutable Location with constructor
                        }
                    } catch (Throwable t) {
                        plotsquared_version = 4;
                    }

                    if (plotsquared_version == 6) {
                        this.plotSquaredHandler = new PlotSquaredHandler_v6(this);
                    } else if (plotsquared_version == 5) {
                        this.plotSquaredHandler = new PlotSquaredHandler_v5(this);
                    } else {
                        this.plotSquaredHandler = new PlotSquaredHandler_v4(this);
                    }
                    this.register(this.plotSquaredHandler);
                    this.log(Level.INFO, "PlotSquared support enabled!");
                } else {
                    CommonUtil.unregisterListener(this.plotSquaredHandler);
                    this.plotSquaredHandler = null;
                    this.log(Level.INFO, "PlotSquared support disabled!");
                }
            }
        } else if (pluginName.equals("LightAPI") && ((enabled && lightAPIEnabled) != lightAPIFound)) {
            lightAPIFound = (enabled && lightAPIEnabled);
            if (lightAPIFound) {
                log(Level.INFO, "LightAPI detected, the Light track object is now available");
                TrackCSV.registerEntry(TrackObjectTypeLight.CSVEntry::new);
            } else {
                log(Level.INFO, "LightAPI disabled, the Light track object is no longer available");
                TrackCSV.unregisterEntry(TrackObjectTypeLight.CSVEntry::new);
            }
        }
    }

    @Override
    public void permissions() {
        this.loadPermissions(TCCoastersPermissions.class);
    }

    @Override
    public void localization() {
        this.loadLocales(TCCoastersLocalization.class);
    }

    public void rebuildAll() {
        for (CoasterWorld coasterWorld : this.getCoasterWorlds()) {
            coasterWorld.getTracks().rebuild();
        }
    }

    /**
     * Sends a 'no permission' message to a player, which includes debouncing to prevent spam
     * 
     * @param player
     * @param message
     */
    public void sendNoPermissionMessage(Player player, LocalizationEnum message) {
        boolean scheduled = noPermDebounce.isScheduled(player);
        noPermDebounce.schedule(player);
        if (!scheduled) {
            message.message(player);
        }
    }

    public boolean hasUsePermission(CommandSender sender) {
        if (!TCCoastersPermissions.USE.has(sender)) {
            if (!this.isPlotSquaredEnabled() || !TCCoastersPermissions.PLOTSQUARED_USE.has(sender)) {
                return false;
            }
        }
        return true;
    }

    public PlayerEditTool getHeldTool(Player player) {
        if (!hasUsePermission(player)) {
            return PlayerEditTool.NONE;
        }

        ItemStack mainItem = HumanHand.getItemInMainHand(player);
        for (PlayerEditTool tool : PlayerEditTool.values()) {
            if (tool.isItem(this, player, mainItem)) {
                return tool;
            }
        }
        return PlayerEditTool.NONE;
    }

    public CompletableFuture<Hastebin.DownloadResult> importFileOrURL(final String fileOrURL) {
        final File importFile;
        if (fileOrURL.startsWith("import/") || fileOrURL.startsWith("import\\")) {
            importFile = (new File(this.getDataFolder(), fileOrURL)).getAbsoluteFile();
        } else if (fileOrURL.startsWith("export/") || fileOrURL.startsWith("export\\")) {
            importFile = (new File(this.getDataFolder(), fileOrURL)).getAbsoluteFile();
        } else {
            importFile = (new File(this.importFolder, fileOrURL)).getAbsoluteFile();
        }
        if (importFile.exists()) {
            // Only allow files below the TC-Coasters folder (security)
            boolean validLocation;
            try {
                File a = importFile.getCanonicalFile();
                File b = this.getDataFolder().getAbsoluteFile().getCanonicalFile();
                validLocation = a.toPath().startsWith(b.toPath());
            } catch (IOException ex) {
                validLocation = false;
            }
            if (!validLocation) {
                return CompletableFuture.completedFuture(Hastebin.DownloadResult.error(fileOrURL,
                        "File is not within the TC-Coasters plugin directory, access disallowed"));
            }

            // File exists inside the import folder, load it asynchronously
            // Ideally I'd use some async I/O api for this, but meh
            final CompletableFuture<Hastebin.DownloadResult> future = new CompletableFuture<Hastebin.DownloadResult>();
            new AsyncTask() {
                @Override
                public void run() {
                    try (FileInputStream fs = new FileInputStream(importFile)) {
                        ByteArrayIOStream contentBuffer = new ByteArrayIOStream(fs.available());
                        contentBuffer.readFrom(fs);
                        future.complete(Hastebin.DownloadResult.content(fileOrURL, contentBuffer));
                    } catch (FileNotFoundException ex) {
                        future.complete(Hastebin.DownloadResult.error(fileOrURL, "File not found"));
                    } catch (IOException ex) {
                        future.complete(Hastebin.DownloadResult.error(fileOrURL, "File I/O error: " + ex.getMessage()));
                    }
                }
            }.start();
            return future.thenApplyAsync(result -> result, CommonUtil.getPluginExecutor(this));
        }

        // Treat as Hastebin URL
        return this.hastebin.download(fileOrURL);
    }

    private static class AutosaveTask extends Task {

        public AutosaveTask(JavaPlugin plugin) {
            super(plugin);
        }

        @Override
        public void run() {
            for (CoasterWorldImpl coasterWorld : ((TCCoasters) this.getPlugin()).worlds.values()) {
                coasterWorld.saveChanges();
            }

            TCCoasters plugin = (TCCoasters) this.getPlugin();
            synchronized (plugin) {
                Iterator<PlayerEditState> iter = plugin.editStates.values().iterator();
                while (iter.hasNext()) {
                    PlayerEditState state = iter.next();
                    state.save();
                    if (!TCCoastersUtil.isPlayerConnected(state.getPlayer())) {
                        iter.remove();
                    }
                }
            }
        }
    }

    /**
     * Escapes a name so it is suitable for saving as a file name
     * 
     * @param name to escape
     * @return escaped name
     */
    public static String escapeName(String name) {
        final char[] illegalChars = {'%', '\\', '/', ':', '"', '*', '?', '<', '>', '|'};
        for (char illegal : illegalChars) {
            int idx = 0;
            String repl = null;
            while ((idx = name.indexOf(illegal, idx)) != -1) {
                if (repl == null) {
                    repl = String.format("%%%02X", (int) illegal);
                }
                name = name.substring(0, idx) + repl + name.substring(idx + 1);
                idx += repl.length() - 1;
            }
        }
        return name;
    }

    /**
     * Undoes escaping of a file name, returning the original name it was saved as
     * 
     * @param escapedName
     * @return un-escaped escapedName
     */
    public static String unescapeName(String escapedName) {
        try {
            return URLDecoder.decode(escapedName, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            return escapedName;
        }
    }

    @Override
    public int getMinimumLibVersion() {
        return Common.VERSION;
    }

    private class WorldUpdateTask extends Task {
        public WorldUpdateTask() {
            super(TCCoasters.this);
        }

        @Override
        public void run() {
            for (CoasterWorldImpl coasterWorld : worlds.values()) {
                coasterWorld.updateAll();
            }
        }
    }

    private class RunQueuedTasksTask extends Task {
        public RunQueuedTasksTask() {
            super(TCCoasters.this);
        }

        @Override
        public void run() {
            QueuedTask.runAll();
        }
    }

    private class UpdatePlayerEditStatesTask extends Task {
        public UpdatePlayerEditStatesTask() {
            super(TCCoasters.this);
        }

        @Override
        public void run() {
            synchronized (TCCoasters.this) {
                Iterator<PlayerEditState> iter = editStates.values().iterator();
                while (iter.hasNext()) {
                    PlayerEditState state = iter.next();
                    if (TCCoastersUtil.isPlayerConnected(state.getPlayer())) {
                        state.update();
                    } else {
                        iter.remove();
                    }
                }
            }
        }
    }
}
