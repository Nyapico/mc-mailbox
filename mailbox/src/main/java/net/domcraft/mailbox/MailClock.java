package net.domcraft.mailbox;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/**
 * 期限の判定と表示を決める唯一の場所。
 *
 * <p>本番サーバーの OS は UTC なので、日本時間で見せたいものはここで変換する。
 * 保存は UTC の {@link Instant} のまま持ち、表示のときだけ日本時間にする。
 */
public final class MailClock {

    public static final String DEFAULT_ZONE = "Asia/Tokyo";

    private static final DateTimeFormatter FORMAT = DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm");

    private final ZoneId zone;
    private final Clock clock;

    public MailClock(String zoneId) {
        this(zoneId, Clock.systemUTC());
    }

    /** 検証用。clock を差し替えて期限の境目を確かめる。 */
    public MailClock(String zoneId, Clock clock) {
        ZoneId parsed;
        try {
            parsed = ZoneId.of(zoneId == null || zoneId.isBlank() ? DEFAULT_ZONE : zoneId);
        } catch (Exception e) {
            parsed = ZoneId.of(DEFAULT_ZONE);
        }
        this.zone = parsed;
        this.clock = clock;
    }

    public Instant now() {
        return clock.instant();
    }

    /** 期限。days が 0 以下なら無期限（null）。 */
    public Instant expiresAt(int days) {
        return days <= 0 ? null : now().plus(Duration.ofDays(days));
    }

    public boolean isExpired(Instant expiresAt) {
        return expiresAt != null && !expiresAt.isAfter(now());
    }

    /** 残り日数（切り上げ）。無期限は -1。 */
    public long remainingDays(Instant expiresAt) {
        if (expiresAt == null) {
            return -1;
        }
        Duration left = Duration.between(now(), expiresAt);
        if (left.isNegative()) {
            return 0;
        }
        return (left.toHours() + 23) / 24;
    }

    /** 一覧に出す日本時間の文字列。 */
    public String format(Instant instant) {
        return instant == null ? "無期限" : LocalDateTime.ofInstant(instant, zone).format(FORMAT);
    }

    public ZoneId zone() {
        return zone;
    }
}
