package net.domcraft.mailbox.model;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;

/**
 * 「いま誰かが開いているか」の判定。
 *
 * <p>hub と main の両方で同じ受け取りを開けると、取り出したものが二重になる。
 * 開いている間は鍵をかけ、**鍵が古くなっていたら奪える**ようにしてある
 * （鍵を持ったままサーバーが落ちても、放置され続けない）。
 *
 * <p>鍵の中身は「サーバー名」ではなく<b>その1回の開封ごとの札</b>（{@link #newToken}）。
 * 1.2.1 までは同じサーバーの鍵を取り直せたため、同じ台で同じ受け取りを2回開けて
 * 二重に受け取れた。いまは、同じサーバーでも開いている最中のものは開けない。
 */
public record LockRule(Duration staleAfter) {

    /** DB の locked_by 列の長さ。 */
    public static final int MAX_TOKEN_LENGTH = 64;

    private static final SecureRandom RANDOM = new SecureRandom();

    public static LockRule ofMinutes(long minutes) {
        return new LockRule(Duration.ofMinutes(Math.max(1, minutes)));
    }

    /**
     * いま鍵を取れるか。
     *
     * <p>取れるのは「誰も持っていない」か「古くなった」ときだけ。
     * 自分のサーバーの鍵でも取り直せない（MySqlMailStorage#lock の SQL と同じ条件）。
     */
    public boolean canTake(String lockedBy, Instant lockedAt, Instant now) {
        if (lockedBy == null || lockedBy.isBlank()) {
            return true;
        }
        if (lockedAt == null) {
            return true;
        }
        return lockedAt.isBefore(now.minus(staleAfter));
    }

    /**
     * 1回の開封ごとの札を作る。「サーバー名/乱数」で、ログで見てもどの台か分かる。
     * 列の長さ（64）に必ず収める。
     */
    public static String newToken(String serverName) {
        byte[] random = new byte[8];
        RANDOM.nextBytes(random);
        String suffix = "/" + HexFormat.of().formatHex(random);
        String server = serverName == null || serverName.isBlank() ? "server" : serverName;
        int room = MAX_TOKEN_LENGTH - suffix.length();
        if (server.length() > room) {
            server = server.substring(0, room);
        }
        return server + suffix;
    }
}
