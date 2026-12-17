package net.domcraft.mailbox.model;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 誰に送るかの条件。
 *
 * <p>実際の宛先へ展開するのは storage 層（DB と Plan を見る）。
 * ここは「何を指定したか」だけを持つ。
 */
public final class TargetSpec {

    public enum Kind {
        /** MCID を並べて指定。 */
        INDIVIDUAL("個別指定"),
        /** その期間に接続していた人。 */
        PERIOD("期間指定"),
        /** 名簿にいる人全部。 */
        ALL("全員"),
        /** いまこのサーバーに居る人。 */
        ONLINE("オンライン");

        private final String label;

        Kind(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }

        public Kind next() {
            Kind[] values = values();
            return values[(ordinal() + 1) % values.length];
        }
    }

    private Kind kind = Kind.INDIVIDUAL;
    private final Set<String> names = new LinkedHashSet<>();
    private Instant from;
    private Instant to;

    public Kind kind() {
        return kind;
    }

    public void kind(Kind kind) {
        this.kind = kind;
    }

    public List<String> names() {
        return new ArrayList<>(names);
    }

    /** 同じ MCID を2回入れても1つ。大文字小文字は元のまま保つ。 */
    public void addName(String name) {
        names.removeIf(existing -> existing.equalsIgnoreCase(name));
        names.add(name);
    }

    public void removeName(String name) {
        names.removeIf(existing -> existing.equalsIgnoreCase(name));
    }

    public void clearNames() {
        names.clear();
    }

    public Instant from() {
        return from;
    }

    public void from(Instant from) {
        this.from = from;
    }

    public Instant to() {
        return to;
    }

    public void to(Instant to) {
        this.to = to;
    }

    /** いま送れる状態か。理由つきで返す（null なら送れる）。 */
    public String problem() {
        return switch (kind) {
            case INDIVIDUAL -> names.isEmpty() ? "宛先が1人も指定されていません" : null;
            case PERIOD -> {
                if (from == null || to == null) {
                    yield "期間の開始と終了を指定してください";
                }
                yield from.isBefore(to) ? null : "開始が終了より後になっています";
            }
            case ALL, ONLINE -> null;
        };
    }

    /** 期間が重なっているか（storage へ渡す前の素の判定。SelfTest の対象）。 */
    public static boolean overlaps(Instant sessionStart, Instant sessionEnd, Instant from, Instant to) {
        if (sessionStart == null) {
            return false;
        }
        // まだ終わっていないセッションは「いまも続いている」とみなす
        Instant end = sessionEnd == null ? Instant.MAX : sessionEnd;
        return !sessionStart.isAfter(to) && !end.isBefore(from);
    }
}
