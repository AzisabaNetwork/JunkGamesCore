package net.azisaba.jg.sdk

import java.util.UUID

/**
 * The resource pack of the server, sent by the JunkPack plugin. Files under `assets/` in the jar of a plugin that
 * depends on JunkGamesCore become part of it. Players may decline it: see [JunkGamesSdk.hasResourcePack].
 */
object ResourcePack {
    val ID: UUID = UUID.nameUUIDFromBytes("junkgames:resource_pack".toByteArray())
}
