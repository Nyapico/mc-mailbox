package net.domcraft.mailbox.input;

import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.function.Consumer;

/**
 * 入力の窓口。呼ぶ側は「ダイアログかチャットか」を気にしない。
 *
 * <p>ダイアログ（Paper のフォーム）は 1.21.6 以上のクライアント向け。
 * 本番は ViaBackwards で古いクライアントも入れるので、**送れなかったらチャット入力へ落とす**。
 * クライアントの版を自前で判定しないのは、次の版が出るたびに嘘になるため。
 */
public final class Prompt {

    private final JavaPlugin plugin;
    private final ChatPrompt chat;
    private final DialogPrompt dialog;
    private final boolean dialogEnabled;

    public Prompt(JavaPlugin plugin, ChatPrompt chat, boolean dialogEnabled) {
        this.plugin = plugin;
        this.chat = chat;
        this.dialog = new DialogPrompt(plugin);
        this.dialogEnabled = dialogEnabled;
    }

    /** 文字を1つ受け取る。キャンセルされたら callback は呼ばれない。 */
    public void text(Player player, String title, String hint, String current, Consumer<String> callback) {
        if (dialogEnabled && dialog.text(player, title, hint, current, callback)) {
            return;
        }
        chat.ask(player, title, hint, callback);
    }

    /** 数値を1つ受け取る。 */
    public void number(Player player, String title, String hint, int min, int max, int current,
                       Consumer<Integer> callback) {
        if (dialogEnabled && dialog.number(player, title, hint, min, max, current, callback)) {
            return;
        }
        chat.ask(player, title, hint, input -> {
            try {
                int value = Integer.parseInt(input.trim());
                callback.accept(Math.max(min, Math.min(max, value)));
            } catch (NumberFormatException e) {
                player.sendMessage(net.kyori.adventure.text.Component.text("数字を入れてください"));
            }
        });
    }

    public ChatPrompt chat() {
        return chat;
    }
}
