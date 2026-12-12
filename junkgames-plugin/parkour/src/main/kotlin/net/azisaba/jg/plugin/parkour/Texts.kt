package net.azisaba.jg.plugin.parkour

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer
import org.bukkit.Sound
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import java.util.Locale

/**
 * Text helpers. Course names carry legacy `§` color codes (they are also the
 * file names of the course data), so messages are written with `§` codes and converted here.
 */
private val LEGACY = LegacyComponentSerializer.legacySection()
private val AMPERSAND = LegacyComponentSerializer.legacyAmpersand()

/** `§`-coded text → Component. */
fun legacy(text: String): Component = LEGACY.deserialize(text)

/** `&`-coded text (command input) → `§`-coded text. */
fun translateAmpersand(text: String): String = LEGACY.serialize(AMPERSAND.deserialize(text))

/** `§`-coded text without its codes. */
fun stripCodes(text: String): String = text.replace(Regex("(?i)§[0-9A-FK-ORX]"), "")

/** Item names and lore are not italic. */
fun itemText(text: String): Component = legacy(text).decoration(TextDecoration.ITALIC, false)

/** Japanese for Japanese clients, English for everyone else. */
val Player.japanese: Boolean get() = locale().language == Locale.JAPANESE.language

fun Player.tr(ja: String, en: String): String = if (japanese) ja else en

fun Player.chat(ja: String, en: String) = sendMessage(legacy(tr(ja, en)))

fun Player.actionBar(ja: String, en: String) = sendActionBar(legacy(tr(ja, en)))

fun CommandSender.info(text: String) = sendMessage(legacy("§b$text"))

fun CommandSender.warn(text: String) = sendMessage(legacy("§c$text"))

fun Player.play(sound: Sound, volume: Float, pitch: Float) = playSound(location, sound, volume, pitch)

fun ItemStack.named(name: String, lore: List<String> = emptyList()): ItemStack = apply {
    editMeta { meta ->
        meta.displayName(itemText(name))
        if (lore.isNotEmpty()) meta.lore(lore.map(::itemText))
    }
}

fun ItemStack.glowing(glow: Boolean = true): ItemStack = apply {
    editMeta { it.setEnchantmentGlintOverride(if (glow) true else null) }
}

/** `mm:ss.SSS`, or `HH:mm:ss.SSS` from one hour. */
fun formatTime(millis: Long): String {
    val ms = millis % 1000
    val totalSeconds = millis / 1000
    val s = totalSeconds % 60
    val m = (totalSeconds / 60) % 60
    val h = totalSeconds / 3600
    return if (h == 0L) "%02d:%02d.%03d".format(m, s, ms) else "%02d:%02d:%02d.%03d".format(h, m, s, ms)
}
