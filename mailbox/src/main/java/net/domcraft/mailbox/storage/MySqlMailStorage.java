package net.domcraft.mailbox.storage;

import net.domcraft.mailbox.model.LockRule;
import net.domcraft.mailbox.model.Mail;
import net.domcraft.mailbox.model.MailStatus;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * MySQL 保存。**箱の中身はここが正**で、どのサーバーから開いても同じものを見る。
 *
 * <p>接続まわりは loginbonus / cooking と同じ作り
 * （caching_sha2_password のための allowPublicKeyRetrieval、借りるたびに isValid で確かめる）。
 * ⚠ characterEncoding は UTF-8。utf8mb4 と書くと接続できない。
 */
public final class MySqlMailStorage implements MailStorage {

    private final JavaPlugin plugin;
    private final String url;
    private final String username;
    private final String password;
    private final String mails;
    private final String players;
    private final String sessions;

    private final Deque<Connection> pool = new ArrayDeque<>();
    private volatile boolean closed = false;

    public MySqlMailStorage(JavaPlugin plugin) {
        this.plugin = plugin;
        FileConfiguration config = plugin.getConfig();
        String host = config.getString("database.host", "localhost");
        int port = config.getInt("database.port", 3306);
        String db = config.getString("database.database", "minecraft");
        String prefix = config.getString("database.table-prefix", "mailbox_");
        this.mails = prefix + "mails";
        this.players = prefix + "players";
        this.sessions = prefix + "sessions";

        boolean useSsl = config.getBoolean("database.useSSL", false);
        boolean allowPublicKeyRetrieval = config.getBoolean("database.allowPublicKeyRetrieval", true);
        String charset = config.getString("database.characterEncoding", "UTF-8");
        String timezone = config.getString("database.serverTimezone", "Asia/Tokyo");

        this.url = "jdbc:mysql://" + host + ":" + port + "/" + db
                + "?useSSL=" + useSsl
                + "&allowPublicKeyRetrieval=" + allowPublicKeyRetrieval
                + "&useUnicode=true"
                + "&characterEncoding=" + charset
                + "&serverTimezone=" + timezone;
        this.username = config.getString("database.username", "root");
        this.password = config.getString("database.password", "");
    }

    public boolean init() {
        try {
            Class.forName("com.mysql.cj.jdbc.Driver");
        } catch (ClassNotFoundException e) {
            plugin.getLogger().info("MySQL ドライバを明示ロードできませんでした。ServiceLoader に任せます。");
        }
        Connection conn = null;
        try {
            conn = borrow();
            try (Statement stmt = conn.createStatement()) {
                stmt.execute("CREATE TABLE IF NOT EXISTS " + mails + " ("
                        + "id BIGINT AUTO_INCREMENT PRIMARY KEY,"
                        + "recipient_uuid CHAR(36) NOT NULL,"
                        + "recipient_name VARCHAR(32) NOT NULL,"
                        + "sender_name VARCHAR(32) NOT NULL,"
                        + "subject VARCHAR(128) NOT NULL,"
                        + "items MEDIUMBLOB NOT NULL,"
                        + "created_at TIMESTAMP NOT NULL,"
                        + "expires_at TIMESTAMP NULL,"
                        + "status VARCHAR(16) NOT NULL,"
                        + "claimed_at TIMESTAMP NULL,"
                        + "locked_by VARCHAR(64) NULL,"
                        + "locked_at TIMESTAMP NULL,"
                        + "batch_id CHAR(36) NULL,"
                        + "INDEX idx_recipient (recipient_uuid, status),"
                        + "INDEX idx_expiry (status, expires_at)"
                        + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
                stmt.execute("CREATE TABLE IF NOT EXISTS " + sessions + " ("
                        + "id BIGINT AUTO_INCREMENT PRIMARY KEY,"
                        + "uuid CHAR(36) NOT NULL,"
                        + "name VARCHAR(32) NOT NULL,"
                        + "server VARCHAR(64) NOT NULL,"
                        + "joined_at TIMESTAMP NOT NULL,"
                        + "quit_at TIMESTAMP NULL,"
                        + "INDEX idx_range (joined_at, quit_at),"
                        + "INDEX idx_uuid (uuid)"
                        + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
                stmt.execute("CREATE TABLE IF NOT EXISTS " + players + " ("
                        + "uuid CHAR(36) NOT NULL PRIMARY KEY,"
                        + "name VARCHAR(32) NOT NULL,"
                        + "last_seen TIMESTAMP NOT NULL,"
                        + "INDEX idx_seen (last_seen)"
                        + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
            }
            return true;
        } catch (Exception e) {
            plugin.getLogger().severe("MySQL に繋げませんでした: " + e);
            return false;
        } finally {
            release(conn);
        }
    }

    @Override
    public long insert(Mail mail) throws StorageException {
        Connection conn = null;
        try {
            conn = borrow();
            try (PreparedStatement insert = conn.prepareStatement("INSERT INTO " + mails
                    + " (recipient_uuid, recipient_name, sender_name, subject, items,"
                    + " created_at, expires_at, status, batch_id)"
                    + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)", Statement.RETURN_GENERATED_KEYS)) {
                insert.setString(1, mail.recipientUuid().toString());
                insert.setString(2, mail.recipientName());
                insert.setString(3, mail.senderName());
                insert.setString(4, mail.subject());
                insert.setBytes(5, mail.items());
                insert.setTimestamp(6, Timestamp.from(mail.createdAt()));
                setTimestampOrNull(insert, 7, mail.expiresAt());
                insert.setString(8, mail.status().name());
                insert.setString(9, mail.batchId());
                insert.executeUpdate();
                try (ResultSet keys = insert.getGeneratedKeys()) {
                    return keys.next() ? keys.getLong(1) : 0L;
                }
            }
        } catch (SQLException e) {
            throw new StorageException("受け取りを保存できませんでした", e);
        } finally {
            release(conn);
        }
    }

    @Override
    public int insertAll(List<Mail> mails) throws StorageException {
        if (mails.isEmpty()) {
            return 0;
        }
        Connection conn = null;
        boolean restoreAutoCommit = false;
        try {
            conn = borrow();
            // **途中で落ちたら1通も残さない。** 100 件ごとの executeBatch だけだと、
            // 1446 件の途中で切れたときに数百通は入ったまま sent=0 が返り、
            // 手元にも戻る＝複製になる
            conn.setAutoCommit(false);
            restoreAutoCommit = true;
            try (PreparedStatement insert = conn.prepareStatement("INSERT INTO " + this.mails
                    + " (recipient_uuid, recipient_name, sender_name, subject, items,"
                    + " created_at, expires_at, status, batch_id)"
                    + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
                int queued = 0;
                int done = 0;
                for (Mail mail : mails) {
                    insert.setString(1, mail.recipientUuid().toString());
                    insert.setString(2, mail.recipientName());
                    insert.setString(3, mail.senderName());
                    insert.setString(4, mail.subject());
                    insert.setBytes(5, mail.items());
                    insert.setTimestamp(6, Timestamp.from(mail.createdAt()));
                    setTimestampOrNull(insert, 7, mail.expiresAt());
                    insert.setString(8, mail.status().name());
                    insert.setString(9, mail.batchId());
                    insert.addBatch();
                    // 大きな blob を抱えたまま溜め込みすぎない
                    if (++queued % 100 == 0) {
                        done += count(insert.executeBatch());
                    }
                }
                done += count(insert.executeBatch());
                conn.commit();
                return done;
            }
        } catch (SQLException e) {
            rollbackQuietly(conn);
            throw new StorageException("まとめて保存できませんでした", e);
        } catch (RuntimeException e) {
            rollbackQuietly(conn);
            throw e;
        } finally {
            if (restoreAutoCommit && conn != null) {
                // 接続は使い回すので、必ず戻してから返す
                try {
                    conn.setAutoCommit(true);
                } catch (SQLException e) {
                    closeQuietly(conn);
                    conn = null;
                }
            }
            release(conn);
        }
    }

    /** 巻き戻し。ここで失敗しても投げ直さない（元の例外を潰さないため）。 */
    private void rollbackQuietly(Connection conn) {
        if (conn == null) {
            return;
        }
        try {
            conn.rollback();
        } catch (SQLException e) {
            plugin.getLogger().warning("巻き戻せませんでした: " + e.getMessage());
        }
    }

    private static int count(int[] results) {
        int done = 0;
        for (int result : results) {
            if (result >= 0 || result == Statement.SUCCESS_NO_INFO) {
                done++;
            }
        }
        return done;
    }

    @Override
    public List<Mail> pending(UUID recipient) throws StorageException {
        return query("SELECT * FROM " + mails + " WHERE recipient_uuid = ? AND status = 'PENDING'"
                + " ORDER BY created_at ASC", recipient, 0);
    }

    @Override
    public int countPending(UUID recipient) throws StorageException {
        Connection conn = null;
        try {
            conn = borrow();
            try (PreparedStatement select = conn.prepareStatement("SELECT COUNT(*) FROM " + mails
                    + " WHERE recipient_uuid = ? AND status = 'PENDING'")) {
                select.setString(1, recipient.toString());
                try (ResultSet rs = select.executeQuery()) {
                    return rs.next() ? rs.getInt(1) : 0;
                }
            }
        } catch (SQLException e) {
            throw new StorageException("件数を数えられませんでした", e);
        } finally {
            release(conn);
        }
    }

    @Override
    public List<Mail> history(UUID recipient, int limit) throws StorageException {
        return query("SELECT * FROM " + mails + " WHERE recipient_uuid = ?"
                + " ORDER BY created_at DESC LIMIT " + Math.max(1, limit), recipient, 0);
    }

    @Override
    public List<Mail> recent(int limit) throws StorageException {
        Connection conn = null;
        try {
            conn = borrow();
            try (PreparedStatement select = conn.prepareStatement("SELECT * FROM " + mails
                    + " ORDER BY id DESC LIMIT " + Math.max(1, Math.min(54, limit)));
                 ResultSet rs = select.executeQuery()) {
                List<Mail> found = new ArrayList<>();
                while (rs.next()) {
                    found.add(read(rs));
                }
                return found;
            }
        } catch (SQLException e) {
            throw new StorageException("履歴を読めませんでした", e);
        } finally {
            release(conn);
        }
    }

    @Override
    public List<BatchSummary> recentBatches(int limit) throws StorageException {
        Connection conn = null;
        try {
            conn = borrow();
            // 件名と差出人は同じ batch_id なら全行同じなので MIN で1つ取り出す
            try (PreparedStatement select = conn.prepareStatement("SELECT batch_id,"
                    + " MIN(subject) AS subject, MIN(sender_name) AS sender_name,"
                    + " MIN(created_at) AS created_at,"
                    + " SUM(status = 'PENDING') AS pending,"
                    + " SUM(status = 'CLAIMED') AS claimed,"
                    + " COUNT(*) AS total"
                    + " FROM " + mails + " WHERE batch_id IS NOT NULL"
                    + " GROUP BY batch_id ORDER BY MIN(created_at) DESC, batch_id"
                    + " LIMIT " + Math.max(1, Math.min(100, limit)));
                 ResultSet rs = select.executeQuery()) {
                List<BatchSummary> found = new ArrayList<>();
                while (rs.next()) {
                    Timestamp created = rs.getTimestamp("created_at");
                    found.add(new BatchSummary(
                            rs.getString("batch_id"),
                            rs.getString("subject"),
                            rs.getString("sender_name"),
                            created == null ? null : created.toInstant(),
                            rs.getInt("pending"),
                            rs.getInt("claimed"),
                            rs.getInt("total")));
                }
                return found;
            }
        } catch (SQLException e) {
            throw new StorageException("一括送信の一覧を読めませんでした", e);
        } finally {
            release(conn);
        }
    }

    @Override
    public Optional<Mail> findById(long id) throws StorageException {
        List<Mail> found = query("SELECT * FROM " + mails + " WHERE id = ?", null, id);
        return found.isEmpty() ? Optional.empty() : Optional.of(found.get(0));
    }

    @Override
    public Optional<Mail> lock(long id, String token, Instant now, LockRule rule) throws StorageException {
        Connection conn = null;
        try {
            conn = borrow();
            // 鍵が空いているか、古くなっているものだけ取れる。**自分のサーバーの鍵でも取り直さない**
            // （同じ台で2回開けると二重に受け取れるため）。
            // 1回の UPDATE にしてあるので、2つの開封が同時に来ても片方しか通らない
            try (PreparedStatement update = conn.prepareStatement("UPDATE " + mails
                    + " SET locked_by = ?, locked_at = ?"
                    + " WHERE id = ? AND status = 'PENDING'"
                    + " AND (locked_by IS NULL OR locked_at IS NULL OR locked_at < ?)")) {
                update.setString(1, token);
                update.setTimestamp(2, Timestamp.from(now));
                update.setLong(3, id);
                update.setTimestamp(4, Timestamp.from(now.minus(rule.staleAfter())));
                if (update.executeUpdate() == 0) {
                    return Optional.empty();
                }
            }
            // 取った直後に読む。札で絞るので、別の開封の中身を読むことはない
            try (PreparedStatement select = conn.prepareStatement("SELECT * FROM " + mails
                    + " WHERE id = ? AND locked_by = ?")) {
                select.setLong(1, id);
                select.setString(2, token);
                try (ResultSet rs = select.executeQuery()) {
                    return rs.next() ? Optional.of(read(rs)) : Optional.empty();
                }
            }
        } catch (SQLException e) {
            throw new StorageException("受け取りを開けませんでした", e);
        } finally {
            release(conn);
        }
    }

    @Override
    public boolean refreshLock(long id, String token, Instant now) throws StorageException {
        Connection conn = null;
        try {
            conn = borrow();
            try (PreparedStatement update = conn.prepareStatement("UPDATE " + mails
                    + " SET locked_at = ? WHERE id = ? AND locked_by = ? AND status = 'PENDING'")) {
                update.setTimestamp(1, Timestamp.from(now));
                update.setLong(2, id);
                update.setString(3, token);
                return update.executeUpdate() > 0;
            }
        } catch (SQLException e) {
            throw new StorageException("鍵を更新できませんでした", e);
        } finally {
            release(conn);
        }
    }

    @Override
    public void unlock(long id, String token) throws StorageException {
        Connection conn = null;
        try {
            conn = borrow();
            try (PreparedStatement update = conn.prepareStatement("UPDATE " + mails
                    + " SET locked_by = NULL, locked_at = NULL WHERE id = ? AND locked_by = ?")) {
                update.setLong(1, id);
                update.setString(2, token);
                update.executeUpdate();
            }
        } catch (SQLException e) {
            throw new StorageException("鍵を外せませんでした", e);
        } finally {
            release(conn);
        }
    }

    @Override
    public int forceWriteBack(long id, byte[] items, boolean empty, Instant now) throws StorageException {
        Connection conn = null;
        try {
            conn = borrow();
            // 1.2.1 は writeBackAndUnlock に null を渡して「locked_by = NULL」で照合していたため、
            // SQL では必ず 0 件になり、上書きが一度も効いていなかった。鍵の条件を付けずに id だけで上書きする
            try (PreparedStatement update = conn.prepareStatement("UPDATE " + mails
                    + " SET items = ?,"
                    + " status = CASE WHEN ? THEN 'CLAIMED' ELSE status END,"
                    + " claimed_at = CASE WHEN ? THEN ? ELSE claimed_at END"
                    + " WHERE id = ?")) {
                update.setBytes(1, items);
                update.setBoolean(2, empty);
                update.setBoolean(3, empty);
                update.setTimestamp(4, Timestamp.from(now));
                update.setLong(5, id);
                return update.executeUpdate();
            }
        } catch (SQLException e) {
            throw new StorageException("中身を上書きできませんでした", e);
        } finally {
            release(conn);
        }
    }

    @Override
    public boolean writeBackAndUnlock(long id, byte[] items, boolean empty, String token, Instant now)
            throws StorageException {
        Connection conn = null;
        try {
            conn = borrow();
            try (PreparedStatement update = conn.prepareStatement("UPDATE " + mails
                    + " SET items = ?, status = ?, claimed_at = ?, locked_by = NULL, locked_at = NULL"
                    + " WHERE id = ? AND locked_by = ?")) {
                update.setBytes(1, items);
                update.setString(2, empty ? MailStatus.CLAIMED.name() : MailStatus.PENDING.name());
                setTimestampOrNull(update, 3, empty ? now : null);
                update.setLong(4, id);
                update.setString(5, token);
                return update.executeUpdate() > 0;
            }
        } catch (SQLException e) {
            throw new StorageException("中身を書き戻せませんでした", e);
        } finally {
            release(conn);
        }
    }

    @Override
    public int sweepExpired(Instant now, LockRule rule) throws StorageException {
        Connection conn = null;
        try {
            conn = borrow();
            // 開いている最中（鍵が新しい）のものは避ける。片付けると閉じたときの書き戻しが
            // 0 件になり、取り出した分が保存されないまま「期限切れ」になる（再送で二重に届く）
            try (PreparedStatement update = conn.prepareStatement("UPDATE " + mails
                    + " SET status = 'EXPIRED', locked_by = NULL, locked_at = NULL"
                    + " WHERE status = 'PENDING' AND expires_at IS NOT NULL AND expires_at < ?"
                    + " AND (locked_by IS NULL OR locked_at IS NULL OR locked_at < ?)")) {
                update.setTimestamp(1, Timestamp.from(now));
                update.setTimestamp(2, Timestamp.from(now.minus(rule.staleAfter())));
                return update.executeUpdate();
            }
        } catch (SQLException e) {
            throw new StorageException("期限切れを片付けられませんでした", e);
        } finally {
            release(conn);
        }
    }

    @Override
    public int revoke(long id, Instant now, LockRule rule) throws StorageException {
        return revokeWhere("id = ?", String.valueOf(id), now, rule, true);
    }

    @Override
    public int revokeBatch(String batchId, Instant now, LockRule rule) throws StorageException {
        return revokeWhere("batch_id = ?", batchId, now, rule, false);
    }

    /**
     * 未受け取りで、いま誰も開いていないものだけを取り消す。
     * 開いている最中のものを消すと、画面を閉じたときの書き戻しとぶつかるため避ける。
     */
    private int revokeWhere(String condition, String value, Instant now, LockRule rule, boolean numeric)
            throws StorageException {
        Connection conn = null;
        try {
            conn = borrow();
            try (PreparedStatement update = conn.prepareStatement("UPDATE " + mails
                    + " SET status = 'REVOKED', locked_by = NULL, locked_at = NULL"
                    + " WHERE " + condition + " AND status = 'PENDING'"
                    + " AND (locked_by IS NULL OR locked_at IS NULL OR locked_at < ?)")) {
                if (numeric) {
                    update.setLong(1, Long.parseLong(value));
                } else {
                    update.setString(1, value);
                }
                update.setTimestamp(2, Timestamp.from(now.minus(rule.staleAfter())));
                return update.executeUpdate();
            }
        } catch (SQLException e) {
            throw new StorageException("取り消せませんでした", e);
        } finally {
            release(conn);
        }
    }

    @Override
    public int countPendingInBatch(String batchId) throws StorageException {
        Connection conn = null;
        try {
            conn = borrow();
            try (PreparedStatement select = conn.prepareStatement("SELECT COUNT(*) FROM " + mails
                    + " WHERE batch_id = ? AND status = 'PENDING'")) {
                select.setString(1, batchId);
                try (ResultSet rs = select.executeQuery()) {
                    return rs.next() ? rs.getInt(1) : 0;
                }
            }
        } catch (SQLException e) {
            throw new StorageException("件数を数えられませんでした", e);
        } finally {
            release(conn);
        }
    }

    @Override
    public void touchPlayer(UUID uuid, String name, Instant now) throws StorageException {
        Connection conn = null;
        try {
            conn = borrow();
            try (PreparedStatement upsert = conn.prepareStatement("INSERT INTO " + players
                    + " (uuid, name, last_seen) VALUES (?, ?, ?)"
                    + " ON DUPLICATE KEY UPDATE name = VALUES(name), last_seen = VALUES(last_seen)")) {
                upsert.setString(1, uuid.toString());
                upsert.setString(2, name);
                upsert.setTimestamp(3, Timestamp.from(now));
                upsert.executeUpdate();
            }
        } catch (SQLException e) {
            throw new StorageException("名簿を更新できませんでした", e);
        } finally {
            release(conn);
        }
    }

    @Override
    public List<PlayerRef> playersSeenSince(Instant since) throws StorageException {
        Connection conn = null;
        try {
            conn = borrow();
            String sql = "SELECT uuid, name FROM " + players
                    + (since == null ? "" : " WHERE last_seen >= ?");
            try (PreparedStatement select = conn.prepareStatement(sql)) {
                if (since != null) {
                    select.setTimestamp(1, Timestamp.from(since));
                }
                try (ResultSet rs = select.executeQuery()) {
                    List<PlayerRef> refs = new ArrayList<>();
                    while (rs.next()) {
                        refs.add(new PlayerRef(UUID.fromString(rs.getString("uuid")), rs.getString("name")));
                    }
                    return refs;
                }
            }
        } catch (SQLException e) {
            throw new StorageException("名簿を読めませんでした", e);
        } finally {
            release(conn);
        }
    }

    @Override
    public void recordJoin(UUID uuid, String name, String server, Instant now) throws StorageException {
        Connection conn = null;
        try {
            conn = borrow();
            try (PreparedStatement insert = conn.prepareStatement("INSERT INTO " + sessions
                    + " (uuid, name, server, joined_at) VALUES (?, ?, ?, ?)")) {
                insert.setString(1, uuid.toString());
                insert.setString(2, name);
                insert.setString(3, server);
                insert.setTimestamp(4, Timestamp.from(now));
                insert.executeUpdate();
            }
        } catch (SQLException e) {
            throw new StorageException("ログインを記録できませんでした", e);
        } finally {
            release(conn);
        }
    }

    @Override
    public void recordQuit(UUID uuid, String server, Instant now) throws StorageException {
        Connection conn = null;
        try {
            conn = borrow();
            // 同じ人の開きっぱなしの行だけを閉じる
            try (PreparedStatement update = conn.prepareStatement("UPDATE " + sessions
                    + " SET quit_at = ? WHERE uuid = ? AND server = ? AND quit_at IS NULL")) {
                update.setTimestamp(1, Timestamp.from(now));
                update.setString(2, uuid.toString());
                update.setString(3, server);
                update.executeUpdate();
            }
        } catch (SQLException e) {
            throw new StorageException("ログアウトを記録できませんでした", e);
        } finally {
            release(conn);
        }
    }

    @Override
    public void closeDanglingSessions(String server, Instant now) throws StorageException {
        Connection conn = null;
        try {
            conn = borrow();
            try (PreparedStatement update = conn.prepareStatement("UPDATE " + sessions
                    + " SET quit_at = ? WHERE server = ? AND quit_at IS NULL")) {
                update.setTimestamp(1, Timestamp.from(now));
                update.setString(2, server);
                int closed = update.executeUpdate();
                if (closed > 0) {
                    plugin.getLogger().info("前回の起動で開きっぱなしだった記録 " + closed + " 件を閉じました");
                }
            }
        } catch (SQLException e) {
            throw new StorageException("古い記録を閉じられませんでした", e);
        } finally {
            release(conn);
        }
    }

    @Override
    public List<PlayerRef> playersInPeriod(Instant from, Instant to) throws StorageException {
        Connection conn = null;
        try {
            conn = borrow();
            // 期間と重なるセッション。まだ終わっていない（quit_at IS NULL）ものは「いまも継続中」
            try (PreparedStatement select = conn.prepareStatement("SELECT DISTINCT uuid, name FROM "
                    + sessions + " WHERE joined_at <= ? AND (quit_at IS NULL OR quit_at >= ?)")) {
                select.setTimestamp(1, Timestamp.from(to));
                select.setTimestamp(2, Timestamp.from(from));
                try (ResultSet rs = select.executeQuery()) {
                    List<PlayerRef> refs = new ArrayList<>();
                    while (rs.next()) {
                        refs.add(new PlayerRef(UUID.fromString(rs.getString("uuid")), rs.getString("name")));
                    }
                    return refs;
                }
            }
        } catch (SQLException e) {
            throw new StorageException("期間の対象を読めませんでした", e);
        } finally {
            release(conn);
        }
    }

    private List<Mail> query(String sql, UUID recipient, long id) throws StorageException {
        Connection conn = null;
        try {
            conn = borrow();
            try (PreparedStatement select = conn.prepareStatement(sql)) {
                if (recipient != null) {
                    select.setString(1, recipient.toString());
                } else {
                    select.setLong(1, id);
                }
                try (ResultSet rs = select.executeQuery()) {
                    List<Mail> found = new ArrayList<>();
                    while (rs.next()) {
                        found.add(read(rs));
                    }
                    return found;
                }
            }
        } catch (SQLException e) {
            throw new StorageException("受け取りを読めませんでした", e);
        } finally {
            release(conn);
        }
    }

    private static Mail read(ResultSet rs) throws SQLException {
        return new Mail(rs.getLong("id"),
                UUID.fromString(rs.getString("recipient_uuid")),
                rs.getString("recipient_name"),
                rs.getString("sender_name"),
                rs.getString("subject"),
                rs.getBytes("items"),
                instant(rs.getTimestamp("created_at")),
                instant(rs.getTimestamp("expires_at")),
                MailStatus.valueOf(rs.getString("status")),
                instant(rs.getTimestamp("claimed_at")),
                rs.getString("locked_by"),
                instant(rs.getTimestamp("locked_at")),
                rs.getString("batch_id"));
    }

    private static Instant instant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }

    private static void setTimestampOrNull(PreparedStatement statement, int index, Instant instant)
            throws SQLException {
        if (instant == null) {
            statement.setNull(index, java.sql.Types.TIMESTAMP);
        } else {
            statement.setTimestamp(index, Timestamp.from(instant));
        }
    }

    private Connection borrow() throws SQLException {
        synchronized (pool) {
            while (!pool.isEmpty()) {
                Connection conn = pool.pollLast();
                try {
                    if (conn.isValid(2)) {
                        return conn;
                    }
                    conn.close();
                } catch (SQLException ignored) {
                    // 壊れていた。開き直す
                }
            }
        }
        return DriverManager.getConnection(url, username, password);
    }

    private void release(Connection conn) {
        if (conn == null) {
            return;
        }
        if (closed) {
            closeQuietly(conn);
            return;
        }
        synchronized (pool) {
            if (pool.size() >= 4) {
                closeQuietly(conn);
                return;
            }
            pool.addLast(conn);
        }
    }

    private static void closeQuietly(Connection conn) {
        try {
            conn.close();
        } catch (SQLException ignored) {
            // 閉じられないものは諦める
        }
    }

    @Override
    public void close() {
        closed = true;
        synchronized (pool) {
            while (!pool.isEmpty()) {
                closeQuietly(pool.pollLast());
            }
        }
    }
}
