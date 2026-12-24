package net.azisaba.jg.plugin.arcade

import io.papermc.paper.dialog.Dialog
import io.papermc.paper.registry.data.dialog.ActionButton
import io.papermc.paper.registry.data.dialog.DialogBase
import io.papermc.paper.registry.data.dialog.DialogBase.DialogAfterAction
import io.papermc.paper.registry.data.dialog.action.DialogAction
import io.papermc.paper.registry.data.dialog.body.DialogBody
import io.papermc.paper.registry.data.dialog.input.DialogInput
import io.papermc.paper.registry.data.dialog.type.DialogType
import net.kyori.adventure.key.Key
import net.kyori.adventure.nbt.api.BinaryTagHolder
import net.kyori.adventure.text.Component
import org.bukkit.Material
import org.bukkit.entity.Player

/** The box answers are typed into. Clicks come back through [ArcadeListener] to [Match.onAnswer]. */
object AnswerDialog {
    val KEY = Key.key("junkgames", "answer")
    const val ITEM = "<yellow>答える <gray>(右クリック)"
    val MATERIAL = Material.NAME_TAG
    private const val WIDTH = 300

    /** [question] tells which question is answered, so that late answers do not count for the next one. */
    fun show(p: Player, question: Int, title: String, body: Component, typed: String = "") {
        val base = DialogBase.builder(mm(title)).canCloseWithEscape(true).pause(false).afterAction(DialogAfterAction.NONE)
            .body(listOf(DialogBody.plainMessage(body, WIDTH)))
            .inputs(listOf(DialogInput.text("q", Component.text("答え")).width(WIDTH).maxLength(LENGTH).initial(typed.take(LENGTH)).build()))
            .build()
        val send = ActionButton.create(mm("<green>答える"), null, 150, DialogAction.customClick(KEY, payload("answer", question)))
        val close = ActionButton.create(mm("閉じる"), null, 150, DialogAction.customClick(KEY, payload("close", question)))
        p.showDialog(Dialog.create { it.empty().base(base).type(DialogType.confirmation(send, close)) })
    }

    private const val LENGTH = 60

    private fun payload(action: String, question: Int) = BinaryTagHolder.binaryTagHolder("{a:\"$action\",v:\"$question\"}")
}
