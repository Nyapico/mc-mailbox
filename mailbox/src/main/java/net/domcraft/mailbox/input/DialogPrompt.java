package net.domcraft.mailbox.input;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.time.Duration;
import java.util.List;
import java.util.function.Consumer;

/**
 * Paper のフォーム入力。
 *
 * <p>1.21.6 以上のクライアントでないと出ない。出せなかったときは false を返し、
 * 呼び出し側（{@link Prompt}）がチャット入力へ落とす。
 */
final class DialogPrompt {

    private static final ClickCallback.Options ONCE = ClickCallback.Options.builder()
            .uses(1)
            .lifetime(Duration.ofMinutes(5))
            .build();

    private final JavaPlugin plugin;

    DialogPrompt(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    boolean text(Player player, String title, String hint, String current, Consumer<String> callback) {
        try {
            Dialog dialog = Dialog.create(factory -> factory.empty()
                    .base(DialogBase.builder(Component.text(title))
                            .body(hint == null || hint.isBlank() ? List.of()
                                    : List.of(DialogBody.plainMessage(
                                            Component.text(hint, NamedTextColor.GRAY))))
                            .inputs(List.of(DialogInput.text("value", Component.text(title))
                                    .initial(current == null ? "" : current)
                                    .maxLength(128)
                                    .width(300)
                                    .build()))
                            .build())
                    .type(DialogType.notice(button("決定", (view, audience) -> {
                        String value = view.getText("value");
                        if (value != null && !value.isBlank()) {
                            run(() -> callback.accept(value.trim()));
                        }
                    }))));
            player.showDialog(dialog);
            return true;
        } catch (Throwable t) {
            // 対応していないクライアント・API が変わった等。チャット入力へ落とす
            plugin.getLogger().fine("ダイアログを出せませんでした: " + t);
            return false;
        }
    }

    boolean number(Player player, String title, String hint, int min, int max, int current,
                   Consumer<Integer> callback) {
        try {
            Dialog dialog = Dialog.create(factory -> factory.empty()
                    .base(DialogBase.builder(Component.text(title))
                            .body(hint == null || hint.isBlank() ? List.of()
                                    : List.of(DialogBody.plainMessage(
                                            Component.text(hint, NamedTextColor.GRAY))))
                            .inputs(List.of(DialogInput
                                    .numberRange("value", Component.text(title), min, max)
                                    .initial((float) current)
                                    .step(1f)
                                    .width(300)
                                    .build()))
                            .build())
                    .type(DialogType.notice(button("決定", (view, audience) -> {
                        Float value = view.getFloat("value");
                        if (value != null) {
                            run(() -> callback.accept(Math.round(value)));
                        }
                    }))));
            player.showDialog(dialog);
            return true;
        } catch (Throwable t) {
            plugin.getLogger().fine("ダイアログを出せませんでした: " + t);
            return false;
        }
    }

    private ActionButton button(String label,
                                io.papermc.paper.registry.data.dialog.action.DialogActionCallback callback) {
        return ActionButton.create(Component.text(label), null, 100,
                DialogAction.customClick(callback, ONCE));
    }

    /** 画面を触るので必ずメインスレッドへ戻す。 */
    private void run(Runnable runnable) {
        Bukkit.getScheduler().runTask(plugin, runnable);
    }
}
