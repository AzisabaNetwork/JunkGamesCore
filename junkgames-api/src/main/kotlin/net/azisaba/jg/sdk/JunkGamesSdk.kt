package net.azisaba.jg.sdk

import net.kyori.adventure.text.Component
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.World
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import java.util.UUID

/**
 * The hub side of JunkGamesCore, as seen by SDK games (formerly the `JunkGames` plugin class).
 * Obtain it with [JunkGamesSdk.get] or, as before, `JunkGames.getPlugin()`.
 */
interface JunkGamesSdk {
    /** Registers a game. [JunkGame] does this by itself in its constructor. */
    fun register(game: IJunkGame)

    fun unregister(game: IJunkGame)

    /** The game that declared [world], or null (lobby / block-made arenas / other worlds). */
    fun getJunkGame(world: World): IJunkGame?

    fun getJunkGame(player: Player): IJunkGame?

    /** Registered games, sorted by priority (lowest first). */
    fun getJunkGames(): List<IJunkGame>

    fun getLobby(): World

    fun getSpawn(): Location

    /** Opens the game selection screen (`/junkgames`). */
    fun openMenu(player: Player)

    /** Connects a player to a game (same as clicking it in the selection screen). */
    fun connect(player: Player, game: IJunkGame)

    /** Shows [board] in the ranking menu and, in turn with others, on the podium of the lobby. */
    fun addLeaderboard(board: Leaderboard)

    /** Shows the pages of [IJunkGame.guide]. */
    fun openGuide(player: Player, game: IJunkGame)

    /** Whether [player] is still turning the pages, so that a match can wait a moment. */
    fun isReadingGuide(player: Player): Boolean

    /** Takes the guide (or any other dialog) off the screen, because the match starts now. */
    fun closeGuide(player: Player)

    /** Whether [player] sees the models of the [ResourcePack]. Show plain blocks to the others. */
    fun hasResourcePack(player: Player): Boolean

    companion object {
        @Volatile
        private var instance: JunkGamesSdk? = null

        @JvmStatic
        fun get(): JunkGamesSdk = instance ?: throw IllegalStateException("JunkGamesCore is not loaded (add `depend: [JunkGamesCore]`)")

        @JvmStatic
        fun getOrNull(): JunkGamesSdk? = instance

        /** Internal: called by the core plugin. */
        @JvmStatic
        fun set(sdk: JunkGamesSdk?) {
            instance = sdk
        }
    }
}

/**
 * A ranking of players. [top] is asked for the best ones, best first, whenever it is shown; it runs
 * on the main thread and should answer from memory. Removed when [owner] is disabled.
 */
class Leaderboard(val owner: Plugin, val id: String, val title: Component, val top: () -> List<Place>) {
    /** @property value what they reached, ready to be shown */
    class Place(val id: UUID, val name: String, val value: Component)
}

/** One page of a guide: a picture, a few big words, and a sentence or two. */
class GuidePage(val icon: Material, val heading: Component, val text: Component)
