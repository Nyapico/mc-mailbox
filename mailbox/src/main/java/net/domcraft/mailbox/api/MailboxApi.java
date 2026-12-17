package net.domcraft.mailbox.api;

import net.domcraft.mailbox.storage.StorageException;
import org.bukkit.inventory.ItemStack;

import java.util.List;
import java.util.UUID;

/** 他プラグインからシステム郵便を送るための公開 API。Bukkit の ServicesManager から取得する。 */
public interface MailboxApi {

    /**
     * 郵便を保存し、同じサーバーにいる受取人へ未受け取りを通知する。
     * 呼び出し元で用意したアイテムを渡すこと（プレイヤーの持ち物は変更しない）。
     *
     * @param items 1〜54 スロットぶんのアイテム。中身が空の郵便は送れない
     * @param expireDays 期限の日数。0 以下なら無期限
     * @return 保存した郵便の ID
     * @throws IllegalStateException メインスレッドから呼んだ場合
     * @throws IllegalArgumentException items が null、空、54 超、または中身が空の場合
     * @throws StorageException 保存できなかった場合
     */
    long sendSystem(UUID recipient, String recipientName, String senderName, String subject,
                    List<ItemStack> items, int expireDays) throws StorageException;
}
