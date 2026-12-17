package net.domcraft.mailbox;

import net.domcraft.mailbox.menu.MenuGuard;
import net.domcraft.mailbox.model.LockRule;
import net.domcraft.mailbox.model.TargetSpec;
import net.domcraft.mailbox.util.DateParse;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

/**
 * サーバーを立てずに走らせる検証。
 *
 * <pre>
 *   java -cp dist/mailbox-1.0.0.jar:../NationSystem/libs/paper-api-*.jar \
 *        net.domcraft.mailbox.SelfTest
 * </pre>
 *
 * <p>見るのは3つ。期限の計算、鍵の判定、そして<b>「箱へ入れられない」判定</b>。
 * 3つ目が今回いちばん壊れやすいので、入れる経路を1つずつ並べて確かめる。
 */
public final class SelfTest {

    private static final Instant NOW = Instant.parse("2026-09-22T03:00:00Z");

    private static int ok;
    private static int ng;

    public static void main(String[] args) {
        expiry();
        locks();
        guard();
        dates();
        periods();
        targets();

        System.out.printf("%n== selftest: OK %d / NG %d%n", ok, ng);
        if (ng > 0) {
            System.exit(1);
        }
    }

    private static MailClock clock() {
        return new MailClock("Asia/Tokyo", Clock.fixed(NOW, ZoneOffset.UTC));
    }

    // --- 期限 ---------------------------------------------------------------

    private static void expiry() {
        section("期限");
        MailClock clock = clock();

        check("30 日後になる", clock.expiresAt(30).equals(NOW.plus(Duration.ofDays(30))));
        check("0 を渡すと無期限", clock.expiresAt(0) == null);
        check("負の数も無期限", clock.expiresAt(-1) == null);

        check("期限前は切れていない", !clock.isExpired(NOW.plus(Duration.ofSeconds(1))));
        check("ちょうどは切れている", clock.isExpired(NOW));
        check("無期限は切れない", !clock.isExpired(null));

        check("残り日数は切り上げ（あと 25 時間なら 2 日）",
                clock.remainingDays(NOW.plus(Duration.ofHours(25))) == 2);
        check("残り 30 日ちょうど", clock.remainingDays(NOW.plus(Duration.ofDays(30))) == 30);
        check("切れていたら 0", clock.remainingDays(NOW.minus(Duration.ofDays(1))) == 0);
        check("無期限は -1", clock.remainingDays(null) == -1);

        // 本番の OS は UTC。表示は日本時間になっていること（03:00Z = 12:00 JST）
        check("表示は日本時間: " + clock.format(NOW), clock.format(NOW).equals("2026/09/22 12:00"));
        check("無期限の表示", clock.format(null).equals("無期限"));
        check("知らないタイムゾーン名は Asia/Tokyo に落ちる",
                new MailClock("Mars/Olympus").zone().getId().equals("Asia/Tokyo"));
    }

    // --- 鍵 -----------------------------------------------------------------

    private static void locks() {
        section("鍵（二重取りを防ぐ）");
        LockRule rule = LockRule.ofMinutes(5);

        check("誰も開いていなければ取れる", rule.canTake(null, null, NOW));
        // 1.2.1 は同じサーバーの鍵を取り直せたため、同じ台で同じ受け取りを2回開けた（二重取り）
        String mine = LockRule.newToken("hub");
        check("同じサーバーでも開いている最中は取れない",
                !rule.canTake(mine, NOW.minus(Duration.ofSeconds(10)), NOW));
        check("他のサーバーが開いていたら取れない",
                !rule.canTake(LockRule.newToken("main"), NOW.minus(Duration.ofMinutes(1)), NOW));
        check("4分では奪えない",
                !rule.canTake("main/0011223344556677", NOW.minus(Duration.ofMinutes(4)), NOW));
        check("ちょうど5分ではまだ奪えない（SQL の locked_at < now-5分 と同じ）",
                !rule.canTake("main/0011223344556677", NOW.minus(Duration.ofMinutes(5)), NOW));
        check("5分を過ぎたら奪える（落ちた鯖の鍵を放置しない）",
                rule.canTake("main/0011223344556677", NOW.minus(Duration.ofMinutes(6)), NOW));
        check("時刻が無い壊れた鍵は奪える", rule.canTake("main", null, NOW));
        check("1.2.1 が残した「サーバー名だけ」の鍵も、新しければ取れない",
                !rule.canTake("hub", NOW.minus(Duration.ofSeconds(30)), NOW));
        check("0 分を渡しても最低 1 分は待つ",
                !LockRule.ofMinutes(0).canTake("main", NOW.minus(Duration.ofSeconds(30)), NOW));

        section("鍵の札（1回の開封ごと）");
        String a = LockRule.newToken("hub");
        String b = LockRule.newToken("hub");
        check("同じサーバーでも開封ごとに別の札: " + a + " / " + b, !a.equals(b));
        check("札にサーバー名が入る", a.startsWith("hub/"));
        String longName = LockRule.newToken("x".repeat(200));
        check("長いサーバー名でも列（64）に収まる: " + longName.length(),
                longName.length() <= LockRule.MAX_TOKEN_LENGTH);
        check("空のサーバー名でも札ができる", LockRule.newToken("").startsWith("server/")
                && LockRule.newToken(null).startsWith("server/"));

        section("書き戻しは1つの画面につき1回");
        net.domcraft.mailbox.menu.BoxHolder holder =
                new net.domcraft.mailbox.menu.BoxHolder(1L, true, a);
        check("1回目の書き戻しは通る", holder.finish());
        check("2回目（停止時に書き戻したあとの閉じるイベント）は通らない", !holder.finish());
        check("閲覧のみの画面は札を持たない",
                new net.domcraft.mailbox.menu.BoxHolder(1L, false, null).lockToken() == null);
    }

    // --- 箱へ入れられないこと -----------------------------------------------

    private static void guard() {
        section("受け取りボックスへ入れられないこと");

        // 取り出す向き（箱側をクリック）は通す
        for (InventoryAction action : List.of(InventoryAction.PICKUP_ALL, InventoryAction.PICKUP_HALF,
                InventoryAction.PICKUP_ONE, InventoryAction.PICKUP_SOME,
                InventoryAction.MOVE_TO_OTHER_INVENTORY, InventoryAction.DROP_ALL_SLOT,
                InventoryAction.DROP_ONE_SLOT, InventoryAction.COLLECT_TO_CURSOR)) {
            check("取り出せる: " + action, !MenuGuard.shouldCancel(true, action, ClickType.LEFT));
        }

        // 入れる向きは全部止める
        for (InventoryAction action : List.of(InventoryAction.PLACE_ALL, InventoryAction.PLACE_SOME,
                InventoryAction.PLACE_ONE, InventoryAction.SWAP_WITH_CURSOR,
                InventoryAction.HOTBAR_SWAP, InventoryAction.HOTBAR_MOVE_AND_READD,
                InventoryAction.CLONE_STACK)) {
            check("入れられない: " + action, MenuGuard.shouldCancel(true, action, ClickType.LEFT));
        }

        check("持ち物側からの shift クリック（箱へ飛ぶ）を止める",
                MenuGuard.shouldCancel(false, InventoryAction.MOVE_TO_OTHER_INVENTORY, ClickType.SHIFT_LEFT));
        check("持ち物側の普通のクリックは邪魔しない",
                !MenuGuard.shouldCancel(false, InventoryAction.PICKUP_ALL, ClickType.LEFT));
        check("数値キーは箱側でも持ち物側でも止める",
                MenuGuard.shouldCancel(true, InventoryAction.HOTBAR_SWAP, ClickType.NUMBER_KEY)
                        && MenuGuard.shouldCancel(false, InventoryAction.HOTBAR_SWAP, ClickType.NUMBER_KEY));
        check("オフハンド交換も止める",
                MenuGuard.shouldCancel(true, InventoryAction.HOTBAR_SWAP, ClickType.SWAP_OFFHAND)
                        && MenuGuard.shouldCancel(false, InventoryAction.PICKUP_ALL, ClickType.SWAP_OFFHAND));

        check("箱のスロットに触れるドラッグは止める",
                MenuGuard.shouldCancelDrag(List.of(10, 60), 54));
        check("持ち物側だけのドラッグは通す",
                !MenuGuard.shouldCancelDrag(List.of(60, 70), 54));
    }

    // --- 日時の解釈 ---------------------------------------------------------

    private static void dates() {
        section("日時の解釈（入力は日本時間として読む）");
        java.time.ZoneId jst = java.time.ZoneId.of("Asia/Tokyo");
        java.time.LocalDate today = java.time.LocalDate.of(2026, 9, 22);

        // 2026-09-01 12:00 JST = 2026-08-31T03:00Z
        Instant expected = Instant.parse("2026-09-01T03:00:00Z");
        for (String input : List.of("2026-09-01 12:00", "2026/09/01 12:00", "2026-09-01T12:00",
                "2026-09-01　12:00", "２０２６－０９－０１ １２：００", "  2026-09-01   12:00  ")) {
            check("『" + input + "』を読める", expected.equals(DateParse.parse(input, jst, today)));
        }
        check("年を省くと今年として読む",
                Instant.parse("2026-09-01T03:00:00Z").equals(DateParse.parse("9/1 12:00", jst, today)));
        check("時刻を省くと 0:00",
                Instant.parse("2026-08-31T15:00:00Z").equals(DateParse.parse("2026-09-01", jst, today)));
        check("秒まで書ける",
                Instant.parse("2026-09-01T03:00:30Z").equals(DateParse.parse("2026-09-01 12:00:30", jst, today)));

        check("ありえない月は弾く", DateParse.parse("2026-13-01", jst, today) == null);
        check("ありえない日は弾く", DateParse.parse("2026-02-30", jst, today) == null);
        check("ありえない時刻は弾く", DateParse.parse("2026-09-01 25:00", jst, today) == null);
        check("文字は弾く", DateParse.parse("きのう", jst, today) == null);
        check("空は弾く", DateParse.parse("   ", jst, today) == null);

        check("表示は日本時間: " + DateParse.format(expected, jst),
                DateParse.format(expected, jst).equals("2026/09/01 12:00"));
        check("未設定の表示", DateParse.format(null, jst).equals("未設定"));
    }

    // --- 期間の重なり -------------------------------------------------------

    private static void periods() {
        section("期間の重なり（その期間に居たか）");
        Instant from = Instant.parse("2026-09-01T00:00:00Z");
        Instant to = Instant.parse("2026-09-03T00:00:00Z");

        check("まるごと内側", TargetSpec.overlaps(
                Instant.parse("2026-09-01T10:00:00Z"), Instant.parse("2026-09-02T10:00:00Z"), from, to));
        check("前にはみ出す", TargetSpec.overlaps(
                Instant.parse("2026-08-31T10:00:00Z"), Instant.parse("2026-09-01T10:00:00Z"), from, to));
        check("後ろにはみ出す", TargetSpec.overlaps(
                Instant.parse("2026-09-02T10:00:00Z"), Instant.parse("2026-09-04T10:00:00Z"), from, to));
        check("期間をまたいで覆う", TargetSpec.overlaps(
                Instant.parse("2026-08-01T00:00:00Z"), Instant.parse("2026-10-01T00:00:00Z"), from, to));
        check("終わりが開始にちょうど接する", TargetSpec.overlaps(
                Instant.parse("2026-08-31T00:00:00Z"), from, from, to));
        check("前に離れていれば入らない", !TargetSpec.overlaps(
                Instant.parse("2026-08-30T00:00:00Z"), Instant.parse("2026-08-31T00:00:00Z"), from, to));
        check("後ろに離れていれば入らない", !TargetSpec.overlaps(
                Instant.parse("2026-09-04T00:00:00Z"), Instant.parse("2026-09-05T00:00:00Z"), from, to));
        check("まだ接続中（終わり未記録）は入る",
                TargetSpec.overlaps(Instant.parse("2026-09-02T00:00:00Z"), null, from, to));
        check("開始が無い壊れた記録は入らない", !TargetSpec.overlaps(null, to, from, to));
    }

    // --- 宛先の指定 ---------------------------------------------------------

    private static void targets() {
        section("宛先の指定");
        TargetSpec spec = new TargetSpec();

        check("初期は個別指定", spec.kind() == TargetSpec.Kind.INDIVIDUAL);
        check("誰も居なければ送れない", spec.problem() != null);
        spec.addName("Player_One");
        check("1人入れれば送れる", spec.problem() == null);
        spec.addName("player_one");
        check("大文字小文字違いは同じ人として1件", spec.names().size() == 1);
        spec.addName("player_two");
        check("別の人は足される", spec.names().size() == 2);
        spec.removeName("PLAYER_TWO");
        check("大文字小文字を無視して消せる", spec.names().size() == 1);

        spec.kind(TargetSpec.Kind.PERIOD);
        check("期間が未設定なら送れない", spec.problem() != null);
        spec.from(Instant.parse("2026-09-03T00:00:00Z"));
        spec.to(Instant.parse("2026-09-01T00:00:00Z"));
        check("開始が終了より後なら送れない", spec.problem() != null);
        spec.to(Instant.parse("2026-09-05T00:00:00Z"));
        check("順序が正しければ送れる", spec.problem() == null);

        spec.kind(TargetSpec.Kind.ALL);
        check("全員は条件なしで送れる", spec.problem() == null);
        check("種類は個別→期間→全員→オンラインと回る",
                TargetSpec.Kind.INDIVIDUAL.next() == TargetSpec.Kind.PERIOD
                        && TargetSpec.Kind.PERIOD.next() == TargetSpec.Kind.ALL
                        && TargetSpec.Kind.ALL.next() == TargetSpec.Kind.ONLINE
                        && TargetSpec.Kind.ONLINE.next() == TargetSpec.Kind.INDIVIDUAL);
    }

    // --- 道具 ---------------------------------------------------------------

    private static void section(String name) {
        System.out.println();
        System.out.println("== " + name);
    }

    private static void check(String label, boolean passed) {
        if (passed) {
            ok++;
            System.out.println("  OK   " + label);
        } else {
            ng++;
            System.out.println("  NG   " + label);
        }
    }

    private SelfTest() {
    }
}
