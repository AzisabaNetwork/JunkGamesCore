package net.azisaba.jg.plugin.quickmenu;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.plugin.bootstrap.BootstrapContext;
import io.papermc.paper.plugin.bootstrap.PluginBootstrap;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import io.papermc.paper.registry.RegistryKey;
import io.papermc.paper.registry.TypedKey;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import io.papermc.paper.registry.event.RegistryEvents;
import io.papermc.paper.registry.keys.DialogKeys;
import io.papermc.paper.registry.keys.tags.DialogTagKeys;
import io.papermc.paper.tag.TagEntry;
import java.util.List;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.nbt.api.BinaryTagHolder;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;

/**
 * Dialogs behind the G key and the pause menu are part of the registries sent at login, so they are
 * the same for everybody. This one only holds the entrances; each sends the click
 * {@code junkgames:menu}, to which JunkGamesCore answers with a live page.
 */
public final class QuickMenuBootstrap implements PluginBootstrap {
    private static final Key CLICK = Key.key("junkgames", "menu");
    private static final TypedKey<Dialog> MENU = DialogKeys.create(Key.key("junkgames", "quick_menu"));

    @Override
    public void bootstrap(final BootstrapContext context) {
        context.getLifecycleManager().registerEventHandler(RegistryEvents.DIALOG.compose(), event ->
            event.registry().register(MENU, builder -> builder
                .base(DialogBase.builder(Component.text("JunkGames"))
                    .externalTitle(Component.text("JunkGames メニュー", NamedTextColor.GREEN))
                    .canCloseWithEscape(true)
                    .pause(false)
                    .afterAction(DialogBase.DialogAfterAction.CLOSE)
                    .build())
                .type(DialogType.multiAction(List.of(
                    button("ゲームを選ぶ", NamedTextColor.GREEN, "home"),
                    button("おまかせで参加", NamedTextColor.LIGHT_PURPLE, "random"),
                    button("パーティー", NamedTextColor.AQUA, "party"),
                    button("ランキング", NamedTextColor.GOLD, "rankings"),
                    button("ロビーに戻る", NamedTextColor.RED, "leave")
                ), ActionButton.builder(Component.text("閉じる")).build(), 1))));

        context.getLifecycleManager().registerEventHandler(LifecycleEvents.TAGS.preFlatten(RegistryKey.DIALOG), event -> {
            event.registrar().addToTag(DialogTagKeys.QUICK_ACTIONS, List.of(TagEntry.valueEntry(MENU)));
            event.registrar().addToTag(DialogTagKeys.PAUSE_SCREEN_ADDITIONS, List.of(TagEntry.valueEntry(MENU)));
        });
    }

    private static ActionButton button(final String label, final NamedTextColor color, final String action) {
        return ActionButton.builder(Component.text(label, color))
            .width(200)
            .action(DialogAction.customClick(CLICK, BinaryTagHolder.binaryTagHolder("{a:\"" + action + "\",v:\"\"}")))
            .build();
    }
}
