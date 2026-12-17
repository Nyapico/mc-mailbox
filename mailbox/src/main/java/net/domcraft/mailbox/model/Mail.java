package net.domcraft.mailbox.model;

import java.time.Instant;
import java.util.UUID;

/**
 * 受け取り1件。
 *
 * @param items     54 スロットぶんを直列化したもの（中身は storage 層でしか解かない）
 * @param expiresAt 無期限なら null
 * @param batchId   一括送信のまとまり。個別送信なら null
 */
public record Mail(long id, UUID recipientUuid, String recipientName, String senderName,
                   String subject, byte[] items, Instant createdAt, Instant expiresAt,
                   MailStatus status, Instant claimedAt, String lockedBy, Instant lockedAt,
                   String batchId) {

    /** 送る前（id がまだ無い）の1件。 */
    public static Mail create(UUID recipientUuid, String recipientName, String senderName,
                              String subject, byte[] items, Instant now, Instant expiresAt,
                              String batchId) {
        return new Mail(0L, recipientUuid, recipientName, senderName, subject, items,
                now, expiresAt, MailStatus.PENDING, null, null, null, batchId);
    }
}
