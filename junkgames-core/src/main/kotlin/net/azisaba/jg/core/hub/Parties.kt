package net.azisaba.jg.core.hub

import net.azisaba.jg.core.command.msg
import org.bukkit.Bukkit
import org.bukkit.Sound
import org.bukkit.entity.Player
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Friends who play together: when the leader enters a game, everyone who is free comes along.
 * Kept in memory only; a party ends when one member is left.
 *
 * May be asked from any thread; changes are made on the global thread only.
 */
class Parties(private val hub: Hub) {
    class Party(var leader: UUID) {
        val members = CopyOnWriteArraySet<UUID>().apply { add(leader) }
        val invited: MutableSet<UUID> = ConcurrentHashMap.newKeySet()
        val online: List<Player> get() = members.mapNotNull { Bukkit.getPlayer(it) }
    }

    private val byPlayer = ConcurrentHashMap<UUID, Party>()

    fun of(p: Player): Party? = byPlayer[p.uniqueId]

    fun invite(from: Player, to: Player) = hub.global {
        if (from == to) return@global from.msg("<red>自分は招待できません")
        val party = byPlayer.getOrPut(from.uniqueId) { Party(from.uniqueId) }
        if (party.leader != from.uniqueId) return@global from.msg("<red>招待できるのはリーダーだけです")
        if (to.uniqueId in party.members) return@global from.msg("<red>${to.name} はもうパーティーにいます")
        if (party.members.size >= MAX) return@global from.msg("<red>パーティーは${MAX}人までです")
        if (!party.invited.add(to.uniqueId)) return@global from.msg("<gray>${to.name} の返事を待っています")
        from.msg("<green>${to.name} をパーティーに招待しました")
        to.playSound(to.location, Sound.BLOCK_NOTE_BLOCK_CHIME, 1f, 1.2f)
        hub.menu.invitation(from, to)
    }

    fun answer(p: Player, leader: Player?, accept: Boolean) = hub.global {
        val party = leader?.let { byPlayer[it.uniqueId] }
        if (party == null || !party.invited.remove(p.uniqueId)) return@global p.msg("<red>その招待はもう使えません")
        if (!accept) {
            leader.msg("<gray>${p.name} は招待を断りました")
            return@global dissolve(party)
        }
        if (party.members.size >= MAX) return@global p.msg("<red>パーティーがいっぱいです")
        leave(p, "が抜けました")
        party.members += p.uniqueId
        byPlayer[p.uniqueId] = party
        party.online.forEach { it.msg("<green>${p.name} がパーティーに入りました <gray>(${party.members.size}人)") }
        p.msg("<gray>リーダーの ${leader.name} がゲームに入ると、一緒に移動します")
    }

    fun leave(p: Player, why: String) = hub.global {
        val party = byPlayer.remove(p.uniqueId) ?: return@global
        party.members -= p.uniqueId
        p.msg("<gray>パーティーを抜けました")
        party.online.forEach { it.msg("<yellow>${p.name} $why") }
        if (party.leader == p.uniqueId && party.members.size > 1) {
            party.leader = party.members.first()
            party.online.forEach { it.msg("<yellow>${Bukkit.getPlayer(party.leader)?.name} が新しいリーダーになりました") }
        }
        dissolve(party)
    }

    private fun dissolve(party: Party) {
        if (party.members.size > 1 || party.invited.isNotEmpty() && party.members.isNotEmpty()) return
        party.members.forEach { byPlayer.remove(it) }
    }

    /** Takes the members along when [p] is a leader. Those in the middle of something stay. */
    fun follow(p: Player, connect: (Player) -> Unit) = hub.global {
        val party = of(p)?.takeIf { it.leader == p.uniqueId } ?: return@global
        for (m in party.online) {
            if (m == p) continue
            if (hub.isBusy(m)) m.msg("<yellow>${p.name} が次のゲームに入りました") else {
                m.msg("<green>${p.name} についていきます")
                connect(m)
            }
        }
    }

    private companion object {
        const val MAX = 16
    }
}
