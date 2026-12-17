package net.domcraft.mailbox.input;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * チャットで1回だけ入力を受け取る（ダイアログが使えないクライアント向け）。
 *
 * <p>待っている間の発言は**他の人に流さない**（横断チャットへ漏らさないため、
 * イベントごとキャンセルする）。「キャンセル」と打てば中止。
 */
public final class ChatPrompt implements Listener {

    private final JavaPlugin plugin;
    private final Map<UUID, Consumer<String>> waiting = new ConcurrentHashMap<>();

    public ChatPrompt(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    public void ask(Player player, String title, String hint, Consumer<String> callback) {
        waiting.put(player.getUniqueId(), callback);
        player.closeInventory();
        player.sendMessage(Component.text("▼ " + title + " をチャットに入力してください", NamedTextColor.YELLOW));
        if (hint != null && !hint.isBlank()) {
            player.sendMessage(Component.text("  " + hint, NamedTextColor.GRAY));
        }
        player.sendMessage(Component.text("  やめる場合は「キャンセル」と入力", NamedTextColor.GRAY));
    }

    public boolean isWaiting(Player player) {
        return waiting.containsKey(player.getUniqueId());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onChat(AsyncChatEvent event) {
        Consumer<String> callback = waiting.remove(event.getPlayer().getUniqueId());
        if (callback == null) {
            return;
        }
        // 入力待ちの発言は公開しない
        event.setCancelled(true);
        String input = PlainTextComponentSerializer.plainText().serialize(event.message()).trim();
        if (input.equalsIgnoreCase("cancel") || input.equals("キャンセル")) {
            event.getPlayer().sendMessage(Component.text("入力をやめました", NamedTextColor.GRAY));
            return;
        }
        // 以降は同期で扱う（GUI を開き直すため）
        Bukkit.getScheduler().runTask(plugin, () -> callback.accept(input));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        waiting.remove(event.getPlayer().getUniqueId());
    }
}
