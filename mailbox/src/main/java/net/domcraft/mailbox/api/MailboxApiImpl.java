package net.domcraft.mailbox.api;

import net.domcraft.mailbox.MailboxService;
import net.domcraft.mailbox.model.Mail;
import net.domcraft.mailbox.storage.ItemCodec;
import net.domcraft.mailbox.storage.StorageException;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.List;
import java.util.UUID;

/** 公開 API の保存処理。通知の集計は既存サービスに任せる。 */
public final class MailboxApiImpl implements MailboxApi {

    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacyAmpersand();

    private final JavaPlugin plugin;
    private final MailboxService service;
    private final String header;
    private final String line;

    public MailboxApiImpl(JavaPlugin plugin, MailboxService service) {
        this.plugin = plugin;
        this.service = service;
        // JoinListener と同じ設定・既定値を使う。
        this.header = plugin.getConfig().getString("messages.notify",
                "&e[受け取りボックス] &f未受け取りが &e%count% &f件あります: &a/mailbox");
        this.line = plugin.getConfig().getString("messages.notify-subject", "&7 ・%subject%");
    }

    @Override
    public long sendSystem(UUID recipient, String recipientName, String senderName, String subject,
                           List<ItemStack> items, int expireDays) throws StorageException {
        if (Bukkit.isPrimaryThread()) {
            throw new IllegalStateException("sendSystem はメインスレッド以外から呼んでください");
        }
        if (items == null || items.isEmpty() || items.size() > ItemCodec.SIZE) {
            throw new IllegalArgumentException("items は 1〜54 個で指定してください");
        }
        ItemStack[] contents = items.toArray(ItemStack[]::new);
        if (ItemCodec.isEmpty(contents)) {
            throw new IllegalArgumentException("中身が空の郵便は送れません");
        }
        byte[] encoded = ItemCodec.encode(contents);
        Mail mail = Mail.create(recipient, recipientName, senderName, subject, encoded,
                service.clock().now(), service.clock().expiresAt(expireDays), null);
        long id = service.storage().insert(mail);
        try {
            Bukkit.getScheduler().runTask(plugin, () -> notifyRecipient(recipient));
        } catch (RuntimeException e) {
            // 保存後の通知失敗で送信自体を失敗にすると、呼び出し元の再試行で二重配布になる。
            plugin.getLogger().warning("受け取り " + id + " は保存しましたが、通知を予約できませんでした: "
                    + e.getMessage());
        }
        return id;
    }

    /** プレイヤーの検索とメッセージ送信はメインスレッドで行う。 */
    private void notifyRecipient(UUID recipient) {
        Player player = Bukkit.getPlayer(recipient);
        if (player == null || !player.isOnline()) {
            return;
        }
        service.notifyPending(player, (count, subjects) -> {
            if (!player.isOnline()) {
                return;
            }
            player.sendMessage(LEGACY.deserialize(header.replace("%count%", String.valueOf(count))));
            for (String subject : subjects) {
                player.sendMessage(LEGACY.deserialize(line.replace("%subject%", subject)));
            }
            if (count > subjects.size()) {
                player.sendMessage(Component.text("  ほか " + (count - subjects.size()) + " 件"));
            }
        });
    }
}
