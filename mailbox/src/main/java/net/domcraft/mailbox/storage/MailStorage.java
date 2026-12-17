package net.domcraft.mailbox.storage;

import net.domcraft.mailbox.model.Mail;
import net.domcraft.mailbox.model.LockRule;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** 受け取りの保存先。全サーバーで同じ DB を向ける前提。 */
public interface MailStorage {

    /** @return 採番された id */
    long insert(Mail mail) throws StorageException;

    /**
     * まとめて入れる。「全員」宛だと 1,500 件規模になるので、1件ずつ投げない。
     *
     * @return 入った件数
     */
    int insertAll(List<Mail> mails) throws StorageException;

    /** 未受け取りの一覧（中身つき）。 */
    List<Mail> pending(UUID recipient) throws StorageException;

    /** 未受け取りの件数。ログイン時の通知に使う。 */
    int countPending(UUID recipient) throws StorageException;

    /** 状態を問わない一覧（運営の確認用）。 */
    List<Mail> history(UUID recipient, int limit) throws StorageException;

    Optional<Mail> findById(long id) throws StorageException;

    /** 最近送ったもの（送信履歴の画面用）。 */
    List<Mail> recent(int limit) throws StorageException;

    /**
     * 開くために鍵を取る。取れたときだけ中身つきで返す。
     * 期限切れ・受け取り済みのものは取れない。
     *
     * <p>取れるのは鍵が空いているか古くなっているときだけ。**同じサーバーの鍵でも取り直せない**
     * （1.2.1 までは取り直せたため、同じ台で同じ受け取りを2回開けて二重に受け取れた）。
     *
     * @param token この1回の開封の札（{@link LockRule#newToken}）
     */
    Optional<Mail> lock(long id, String token, Instant now, LockRule rule) throws StorageException;

    /**
     * 開いている間の鍵の更新。自分の札の鍵のときだけ時刻を新しくする。
     *
     * @return 更新できたら true（false なら鍵を失っている）
     */
    boolean refreshLock(long id, String token, Instant now) throws StorageException;

    /** 中身を変えずに鍵だけ外す（開けなかったとき用）。自分の札の鍵のときだけ。 */
    void unlock(long id, String token) throws StorageException;

    /**
     * 残った中身を書き戻して鍵を外す。空になっていれば CLAIMED にする。
     * **自分が持っている鍵のときだけ書き戻す**（横取りされていたら何もしない）。
     *
     * @return 書き戻せたら true
     */
    boolean writeBackAndUnlock(long id, byte[] items, boolean empty, String token, Instant now)
            throws StorageException;

    /**
     * 鍵を失っていたときの強制上書き。鍵の持ち主・状態を問わず、持ち帰った結果で中身を上書きする。
     * 空なら CLAIMED にする。空でなければ状態はそのまま（期限切れ・取り消し済みでも、
     * 再送で受け取った分がもう一度届かないよう中身だけは減らす）。
     * 鍵の列には触らない（いま別の開封が持っている鍵を外さないため）。
     *
     * @return 上書きした件数（0 ならその受け取りが無い）
     */
    int forceWriteBack(long id, byte[] items, boolean empty, Instant now) throws StorageException;

    /**
     * 期限切れを片付ける。**いま開いている最中（鍵が新しい）のものは避ける**
     * （取り消しと同じ扱い。閉じたあとの次の片付けで処理される）。
     *
     * @return 件数
     */
    int sweepExpired(Instant now, LockRule rule) throws StorageException;

    /**
     * 未受け取りのものを取り消す。**受け取り済みには触らない。**
     * いま誰かが開いている（鍵がかかっている）ものも避ける。
     *
     * @return 取り消した件数
     */
    int revoke(long id, Instant now, LockRule rule) throws StorageException;

    /** 一括送信ぶんをまとめて取り消す。 @return 取り消した件数 */
    int revokeBatch(String batchId, Instant now, LockRule rule) throws StorageException;

    /** その一括送信のうち、まだ未受け取りの件数。 */
    int countPendingInBatch(String batchId) throws StorageException;

    /**
     * 直近の一括送信を新しい順にまとめて返す。
     *
     * <p>履歴は「1人に1通」の粒度なので、1446 人へ送ると同じ件名が 1446 行並ぶ。
     * まとめて取り消したいときに一覧として使えないため、batch_id ごとに畳んだものを別に返す。
     */
    List<BatchSummary> recentBatches(int limit) throws StorageException;

    /** 宛先の名簿を更新する（sendall 用）。 */
    void touchPlayer(UUID uuid, String name, Instant now) throws StorageException;

    /** since 以降にログインした人。null なら全員。 */
    List<PlayerRef> playersSeenSince(Instant since) throws StorageException;

    /** 出入りを記録する（期間指定の材料）。 */
    void recordJoin(UUID uuid, String name, String server, Instant now) throws StorageException;

    void recordQuit(UUID uuid, String server, Instant now) throws StorageException;

    /** 落ちたまま開きっぱなしになっている行を閉じる。起動時に1回呼ぶ。 */
    void closeDanglingSessions(String server, Instant now) throws StorageException;

    /** その期間に接続していた人（自前の記録ぶん）。 */
    List<PlayerRef> playersInPeriod(Instant from, Instant to) throws StorageException;

    void close();

    /** 一括送信 1回ぶんのまとめ。件名と差出人は同じ batch_id なら全行同じ。 */
    record BatchSummary(String batchId, String subject, String senderName, Instant createdAt,
                        int pending, int claimed, int total) {
    }

    record PlayerRef(UUID uuid, String name) {
    }
}
