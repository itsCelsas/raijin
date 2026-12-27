package dev.skyblock.platform.sdk

/**
 * Top-level ClickGUI category columns shown in the floating catalog.
 */
enum class FeatureCategory(val displayName: String) {
    DUNGEONS("Dungeons"),
    KUUDRA("Kuudra"),
    SLAYERS("Slayers"),
    ECONOMY_HUD("Economy & HUD"),
    FARMING("Farming"),
    MINING("Mining"),
    GENERAL("General"),
}

/**
 * Curated canonical feature slot definition.
 * Only one provider per mutually exclusive canonical slot stays active at a time,
 * and shared HUD anchor keys are preserved across provider swaps.
 */
data class CanonicalSlotDefinition(
    val id: String,
    val displayName: String,
    val category: FeatureCategory,
    val description: String,
    val sharedHudAnchors: List<String> = emptyList(),
    val mutuallyExclusive: Boolean = true,
    val promotedAliases: Set<String> = emptySet(),
)

/**
 * Metadata describing a feature provided by a module.
 */
data class FeatureDescriptor(
    val id: String,
    val canonical: Boolean,
    val name: String,
    val description: String,
    val category: FeatureCategory,
    val hudAnchors: List<String> = emptyList(),
    val requiredPermissions: Set<String> = emptySet(),
    val defaultKeybind: String? = null,
)

/**
 * Curated platform registry of canonical SkyBlock feature slots and promoted aliases.
 */
object CanonicalSlots {
    val DUNGEON_MAP = CanonicalSlotDefinition(
        id = "dungeon.map",
        displayName = "Dungeon Map",
        category = FeatureCategory.DUNGEONS,
        description = "Live Catacombs room map with secrets and player markers.",
        sharedHudAnchors = listOf("dungeon.map.main"),
    )
    val DUNGEON_TERMINAL_SOLVERS = CanonicalSlotDefinition(
        id = "dungeon.terminal_solvers",
        displayName = "Terminal Solvers",
        category = FeatureCategory.DUNGEONS,
        description = "Visual overlays for Floor 7 and Master 7 terminal puzzles.",
    )
    val DUNGEON_STARRED_MOBS = CanonicalSlotDefinition(
        id = "dungeon.starred_mobs",
        displayName = "Starred Mobs",
        category = FeatureCategory.DUNGEONS,
        description = "Highlight starred dungeon mobs through host entity hooks.",
    )
    val DUNGEON_SECRET_WAYPOINTS = CanonicalSlotDefinition(
        id = "dungeon.secret_waypoints",
        displayName = "Secret Waypoints",
        category = FeatureCategory.DUNGEONS,
        description = "3D room waypoints for dungeon secrets.",
    )
    val DUNGEON_PARTY_FINDER = CanonicalSlotDefinition(
        id = "dungeon.party_finder",
        displayName = "Party Finder",
        category = FeatureCategory.DUNGEONS,
        description = "Party finder tooltip stats and class filtering.",
    )
    val DUNGEON_SPIRIT_LEAP = CanonicalSlotDefinition(
        id = "dungeon.spirit_leap",
        displayName = "Spirit Leap Menu",
        category = FeatureCategory.DUNGEONS,
        description = "Quick teammate display overlay in the Spirit Leap container.",
    )
    val DUNGEON_BLOOD_CAMP_TIMER = CanonicalSlotDefinition(
        id = "dungeon.blood_camp_timer",
        displayName = "Blood Camp Timer",
        category = FeatureCategory.DUNGEONS,
        description = "Watcher spawn countdown HUD.",
        sharedHudAnchors = listOf("dungeon.blood_camp.timer"),
    )
    val DUNGEON_PUZZLE_SOLVERS = CanonicalSlotDefinition(
        id = "dungeon.puzzle_solvers",
        displayName = "Puzzle Solvers",
        category = FeatureCategory.DUNGEONS,
        description = "Visual solvers for Catacombs puzzle rooms.",
    )
    val DUNGEON_RUN_SPLITS = CanonicalSlotDefinition(
        id = "dungeon.run_splits",
        displayName = "Run Splits",
        category = FeatureCategory.DUNGEONS,
        description = "Catacombs phase split timer HUD.",
        sharedHudAnchors = listOf("dungeon.run_splits.main"),
    )
    val DUNGEON_CHEST_PROFIT = CanonicalSlotDefinition(
        id = "dungeon.chest_profit",
        displayName = "Dungeon Chest Profit",
        category = FeatureCategory.DUNGEONS,
        description = "Profit breakdown overlay for Catacombs reward chests.",
        sharedHudAnchors = listOf("dungeon.chest_profit.main"),
    )
    val DUNGEON_SCORE_CALCULATOR = CanonicalSlotDefinition(
        id = "dungeon.score_calculator",
        displayName = "Score Calculator",
        category = FeatureCategory.DUNGEONS,
        description = "Tracks dungeon skill, exploration, speed, and bonus score with 270/300 alerts.",
        sharedHudAnchors = listOf("dungeon.score_calculator.main"),
    )
    val DUNGEON_F7_DRAGONS = CanonicalSlotDefinition(
        id = "dungeon.f7_dragons",
        displayName = "M7 Wither Dragons",
        category = FeatureCategory.DUNGEONS,
        description = "Dragon spawn timers, priority callouts, and statue bounding boxes.",
        sharedHudAnchors = listOf("dungeon.f7_dragons.main"),
    )

    val KUUDRA_SUPPLY_WAYPOINTS = CanonicalSlotDefinition(
        id = "kuudra.supply_waypoints",
        displayName = "Supply Waypoints",
        category = FeatureCategory.KUUDRA,
        description = "3D beacons and waypoints for Kuudra supplies.",
    )
    val KUUDRA_FRESH_TOOLS = CanonicalSlotDefinition(
        id = "kuudra.fresh_tools",
        displayName = "Fresh Tools Timer",
        category = FeatureCategory.KUUDRA,
        description = "Countdown timer for Fresh Tools build buff.",
        sharedHudAnchors = listOf("kuudra.fresh_tools.timer"),
    )
    val KUUDRA_BUILD_PROGRESS = CanonicalSlotDefinition(
        id = "kuudra.build_progress",
        displayName = "Build Progress",
        category = FeatureCategory.KUUDRA,
        description = "Ballista build completion overlay.",
        sharedHudAnchors = listOf("kuudra.build_progress.hud"),
    )
    val KUUDRA_CRATE_BEAM = CanonicalSlotDefinition(
        id = "kuudra.crate_beam",
        displayName = "Crate Beam",
        category = FeatureCategory.KUUDRA,
        description = "Through-wall beacon beam over dropped Kuudra crates.",
    )
    val KUUDRA_CHEST_PROFIT = CanonicalSlotDefinition(
        id = "kuudra.chest_profit",
        displayName = "Chest Profit",
        category = FeatureCategory.KUUDRA,
        description = "Estimated profit breakdown on Kuudra reward chests.",
    )
    val KUUDRA_VANQUISHER_PING = CanonicalSlotDefinition(
        id = "kuudra.vanquisher_ping",
        displayName = "Vanquisher Ping",
        category = FeatureCategory.KUUDRA,
        description = "Alert and coordinates ping when a Vanquisher spawns.",
    )
    val KUUDRA_STUN_PHASE = CanonicalSlotDefinition(
        id = "kuudra.stun_phase",
        displayName = "Stun Phase Alert",
        category = FeatureCategory.KUUDRA,
        description = "Visual cue for Kuudra stun timing.",
    )

    val SLAYER_BOSS_TIMER = CanonicalSlotDefinition(
        id = "slayer.boss_timer",
        displayName = "Boss Kill Timer",
        category = FeatureCategory.SLAYERS,
        description = "Live slayer boss timer and phase progress bar.",
        sharedHudAnchors = listOf("slayer.boss_timer.main"),
    )
    val SLAYER_VOIDGLOOM_BEACONS = CanonicalSlotDefinition(
        id = "slayer.voidgloom_beacons",
        displayName = "Voidgloom Beacons",
        category = FeatureCategory.SLAYERS,
        description = "Highlights Yang Glyph beacons during Voidgloom Seraph.",
    )
    val SLAYER_BLAZE_ATTUNEMENT = CanonicalSlotDefinition(
        id = "slayer.blaze_attunement",
        displayName = "Blaze Attunement",
        category = FeatureCategory.SLAYERS,
        description = "Highlights Inferno Demonlord attunement states.",
    )
    val SLAYER_MINIBOSS_ALERT = CanonicalSlotDefinition(
        id = "slayer.miniboss_alert",
        displayName = "Miniboss Alert",
        category = FeatureCategory.SLAYERS,
        description = "HUD alert when a slayer miniboss spawns nearby.",
    )
    val SLAYER_VAMPIRE_STEAK = CanonicalSlotDefinition(
        id = "slayer.vampire_steak",
        displayName = "Vampire Steak",
        category = FeatureCategory.SLAYERS,
        description = "Visual indicator when Riftstalker Bloodfiend is steakable.",
    )
    val SLAYER_RNG_METER = CanonicalSlotDefinition(
        id = "slayer.rng_meter",
        displayName = "RNG Meter HUD",
        category = FeatureCategory.SLAYERS,
        description = "Tracks active slayer RNG meter XP progress.",
        sharedHudAnchors = listOf("slayer.rng_meter.main"),
    )
    val SLAYER_PHASE_INDICATOR = CanonicalSlotDefinition(
        id = "slayer.phase_indicator",
        displayName = "Phase Indicator",
        category = FeatureCategory.SLAYERS,
        description = "Shows current slayer boss phase and hitshield.",
    )
    val SLAYER_PROFIT_TRACKER = CanonicalSlotDefinition(
        id = "slayer.profit_tracker",
        displayName = "Slayer Profit Tracker",
        category = FeatureCategory.SLAYERS,
        description = "Tracks slayer drops, mob kill coins, quest spawn costs, and hourly profit.",
        sharedHudAnchors = listOf("slayer.profit_tracker.main"),
    )

    val AUCTION_PRICE_TOOLTIP = CanonicalSlotDefinition(
        id = "auction.price_tooltip",
        displayName = "AH Price Tooltip",
        category = FeatureCategory.ECONOMY_HUD,
        description = "Displays lowest BIN and average price lines on item tooltips.",
    )
    val HUD_STATS_BAR = CanonicalSlotDefinition(
        id = "hud.stats_bar",
        displayName = "Stats Bar",
        category = FeatureCategory.ECONOMY_HUD,
        description = "Compact HP, Defense, and Mana HUD bar.",
        sharedHudAnchors = listOf("hud.stats_bar.main"),
    )
    val ECONOMY_BAZAAR_ORDERS = CanonicalSlotDefinition(
        id = "economy.bazaar_orders",
        displayName = "Bazaar Orders",
        category = FeatureCategory.ECONOMY_HUD,
        description = "Tracks active Bazaar buy and sell order fills.",
        sharedHudAnchors = listOf("economy.bazaar_orders.main"),
    )
    val HUD_HIDE_VANILLA_HEARTS = CanonicalSlotDefinition(
        id = "hud.hide_vanilla_hearts",
        displayName = "Hide Vanilla Hearts",
        category = FeatureCategory.ECONOMY_HUD,
        description = "Hides vanilla health and armor bars when using custom stats HUD.",
    )
    val ECONOMY_PET_TRACKER = CanonicalSlotDefinition(
        id = "economy.pet_tracker",
        displayName = "Pet Tracker",
        category = FeatureCategory.ECONOMY_HUD,
        description = "Displays active pet level and XP rate.",
        sharedHudAnchors = listOf("economy.pet_tracker.main"),
    )
    val HUD_SCOREBOARD_THEME = CanonicalSlotDefinition(
        id = "hud.scoreboard_theme",
        displayName = "Scoreboard Theme",
        category = FeatureCategory.ECONOMY_HUD,
        description = "Repositions and themes the Hypixel SkyBlock scoreboard.",
        sharedHudAnchors = listOf("hud.scoreboard.main"),
    )
    val HUD_PARTY_LIST = CanonicalSlotDefinition(
        id = "hud.party_list",
        displayName = "Party HUD",
        category = FeatureCategory.ECONOMY_HUD,
        description = "Displays active party members, roles, and online states.",
        sharedHudAnchors = listOf("hud.party_list.main"),
    )
    val HUD_BLESSINGS = CanonicalSlotDefinition(
        id = "hud.blessings",
        displayName = "Blessings Display",
        category = FeatureCategory.DUNGEONS,
        description = "Displays active Catacombs blessing levels.",
        sharedHudAnchors = listOf("hud.blessings.main"),
    )
    val HUD_MASK_TIMERS = CanonicalSlotDefinition(
        id = "hud.mask_timers",
        displayName = "Mask Timers",
        category = FeatureCategory.ECONOMY_HUD,
        description = "Tracks Bonzo Mask, Spirit Mask, and Phoenix Pet cooldowns.",
        sharedHudAnchors = listOf("hud.mask_timers.main"),
    )

    val ALL: List<CanonicalSlotDefinition> = listOf(
        DUNGEON_MAP,
        DUNGEON_TERMINAL_SOLVERS,
        DUNGEON_STARRED_MOBS,
        DUNGEON_SECRET_WAYPOINTS,
        DUNGEON_PARTY_FINDER,
        DUNGEON_SPIRIT_LEAP,
        DUNGEON_BLOOD_CAMP_TIMER,
        DUNGEON_PUZZLE_SOLVERS,
        DUNGEON_RUN_SPLITS,
        DUNGEON_CHEST_PROFIT,
        DUNGEON_SCORE_CALCULATOR,
        DUNGEON_F7_DRAGONS,
        HUD_BLESSINGS,
        KUUDRA_SUPPLY_WAYPOINTS,
        KUUDRA_FRESH_TOOLS,
        KUUDRA_BUILD_PROGRESS,
        KUUDRA_CRATE_BEAM,
        KUUDRA_CHEST_PROFIT,
        KUUDRA_VANQUISHER_PING,
        KUUDRA_STUN_PHASE,
        SLAYER_BOSS_TIMER,
        SLAYER_VOIDGLOOM_BEACONS,
        SLAYER_BLAZE_ATTUNEMENT,
        SLAYER_MINIBOSS_ALERT,
        SLAYER_VAMPIRE_STEAK,
        SLAYER_RNG_METER,
        SLAYER_PHASE_INDICATOR,
        SLAYER_PROFIT_TRACKER,
        AUCTION_PRICE_TOOLTIP,
        HUD_STATS_BAR,
        ECONOMY_BAZAAR_ORDERS,
        HUD_HIDE_VANILLA_HEARTS,
        ECONOMY_PET_TRACKER,
        HUD_SCOREBOARD_THEME,
        HUD_PARTY_LIST,
        HUD_MASK_TIMERS,
    )

    private val byId: MutableMap<String, CanonicalSlotDefinition> = ALL.associateBy { it.id }.toMutableMap()
    private val aliasToCanonical: MutableMap<String, String> = mutableMapOf()

    init {
        for (slot in ALL) {
            for (alias in slot.promotedAliases) {
                aliasToCanonical[alias] = slot.id
            }
        }
    }

    fun find(slotOrAliasId: String): CanonicalSlotDefinition? {
        byId[slotOrAliasId]?.let { return it }
        val canonicalId = aliasToCanonical[slotOrAliasId] ?: return null
        return byId[canonicalId]
    }

    fun resolveCanonicalId(slotOrAliasId: String): String = aliasToCanonical[slotOrAliasId] ?: slotOrAliasId

    fun isCanonical(slotId: String): Boolean = find(slotId) != null

    fun byCategory(category: FeatureCategory): List<CanonicalSlotDefinition> =
        byId.values.filter { it.category == category }

    /**
     * Registers a promoted custom feature ID alias mapping to a canonical slot
     * so existing configs and HUD anchors migrate seamlessly.
     */
    fun registerAlias(customFeatureId: String, canonicalSlotId: String) {
        require(byId.containsKey(canonicalSlotId)) { "Unknown canonical slot: $canonicalSlotId" }
        aliasToCanonical[customFeatureId] = canonicalSlotId
    }
}
