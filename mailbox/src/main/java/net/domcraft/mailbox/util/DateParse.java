package net.domcraft.mailbox.util;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;

/**
 * 運営が打ち込む日時を解釈する。
 *
 * <p>受け付ける形:
 * <pre>
 *   2026-09-01 12:00   2026/09/01 12:00   2026-09-01T12:00
 *   9/1 12:00          09-01 12:00          ← 年を省くと「いまの年」
 *   2026-09-01         9/1                  ← 時刻を省くと 0:00
 *   2026-09-01 12:00:30                     ← 秒まで書いてもよい
 * </pre>
 *
 * <p><b>解釈は必ず日本時間。</b> 本番サーバーの OS は UTC なので、
 * ここで明示しないと 9 時間ずれたものを送ってしまう。
 */
public final class DateParse {

    private static final DateTimeFormatter DISPLAY = DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm");

    /** 解釈できなければ null。 */
    public static Instant parse(String input, ZoneId zone, LocalDate today) {
        if (input == null) {
            return null;
        }
        // 全角スペース・全角数字・全角スラッシュを直してから読む
        String text = normalize(input);
        if (text.isEmpty()) {
            return null;
        }

        String[] parts = text.split(" ");
        String datePart = parts[0];
        String timePart = parts.length > 1 ? parts[1] : "00:00";

        LocalDate date = parseDate(datePart, today);
        if (date == null) {
            return null;
        }
        java.time.LocalTime time = parseTime(timePart);
        if (time == null) {
            return null;
        }
        return LocalDateTime.of(date, time).atZone(zone).toInstant();
    }

    /** 画面に出す形（日本時間）。 */
    public static String format(Instant instant, ZoneId zone) {
        return instant == null ? "未設定" : LocalDateTime.ofInstant(instant, zone).format(DISPLAY);
    }

    private static LocalDate parseDate(String text, LocalDate today) {
        String[] parts = text.split("-");
        if (parts.length == 1) {
            return null;
        }
        try {
            if (parts.length >= 3) {
                return LocalDate.of(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]),
                        Integer.parseInt(parts[2]));
            }
            // 年を省いた形。いまの年として読む
            return LocalDate.of(today.getYear(), Integer.parseInt(parts[0]), Integer.parseInt(parts[1]));
        } catch (NumberFormatException | java.time.DateTimeException e) {
            return null;
        }
    }

    private static java.time.LocalTime parseTime(String text) {
        String[] parts = text.split(":");
        try {
            int hour = Integer.parseInt(parts[0]);
            int minute = parts.length > 1 ? Integer.parseInt(parts[1]) : 0;
            int second = parts.length > 2 ? Integer.parseInt(parts[2]) : 0;
            return java.time.LocalTime.of(hour, minute, second);
        } catch (NumberFormatException | java.time.DateTimeException e) {
            return null;
        }
    }

    /** 区切りの揺れを吸収する。 */
    private static String normalize(String input) {
        StringBuilder out = new StringBuilder();
        for (char c : input.trim().toCharArray()) {
            if (c >= '０' && c <= '９') {
                out.append((char) ('0' + (c - '０')));   // 全角数字
            } else if (c == '　') {
                out.append(' ');                          // 全角スペース
            } else if (c == '／' || c == '/' || c == '.' || c == '－' || c == '−' || c == '—') {
                out.append('-');                          // 日付の区切り（全角ハイフン・マイナス含む）は - に寄せる
            } else if (c == '：') {
                out.append(':');
            } else if (c == 'T' || c == 't') {
                out.append(' ');                          // ISO の T
            } else {
                out.append(c);
            }
        }
        // 連続した空白を1つに
        return out.toString().replaceAll(" +", " ").trim();
    }

    private DateParse() {
    }
}
