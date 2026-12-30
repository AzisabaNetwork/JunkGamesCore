package net.azisaba.jg.plugin.pack

import net.azisaba.packed.Packed
import net.azisaba.packed.dsl.PackedBuilder
import net.kyori.adventure.text.Component
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** The finished zip, and the hash clients recognise it by. */
class PackFile(val bytes: ByteArray) {
    val sha1: String = MessageDigest.getInstance("SHA-1").digest(bytes).joinToString("") { "%02x".format(it) }

    companion object {
        // Minecraft 26.3
        private const val FORMAT_MAJOR = 97
        private const val FORMAT_MINOR = 1

        /** [sources] add what belongs into the pack; later ones win. */
        fun build(sources: PackedBuilder.() -> Unit): PackFile {
            val packed = Packed {
                metadata {
                    minFormat(FORMAT_MAJOR, 0)
                    maxFormat(FORMAT_MAJOR, FORMAT_MINOR)
                    describe(Component.text("JunkGames (c) Azisaba Network"))
                }
                sources()
            }
            val temp = Files.createTempFile("junkpack-", ".zip")
            try {
                packed.exportZip(temp)
                return PackFile(steady(temp))
            } finally {
                Files.deleteIfExists(temp)
            }
        }

        /** The same content gives the same bytes, so that nobody downloads it again after every restart. */
        private fun steady(zip: Path): ByteArray {
            val out = ByteArrayOutputStream()
            ZipFile(zip.toFile()).use { from ->
                ZipOutputStream(out).use { to ->
                    for (entry in from.entries().asSequence().sortedBy { it.name }) {
                        to.putNextEntry(ZipEntry(entry.name).apply { time = 315_532_800_000L })
                        from.getInputStream(entry).use { it.copyTo(to) }
                        to.closeEntry()
                    }
                }
            }
            return out.toByteArray()
        }
    }
}
