package net.domcraft.mailbox.menu;

import net.domcraft.mailbox.MailboxService;
import net.domcraft.mailbox.input.Prompt;
import net.domcraft.mailbox.model.ComposeSession;
import net.domcraft.mailbox.model.TargetSpec;
import net.domcraft.mailbox.util.DateParse;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.entity.Player;

import java.time.Instant;
import java.time.LocalDate;

/** 運営画面のクリックを処理する。画面の組み立ては {@link AdminMenus}。 */
public final class AdminClicks {

    private final MailboxService service;
    private final Prompt prompt;

    public AdminClicks(MailboxService service, Prompt prompt) {
        this.service = service;
        this.prompt = prompt;
    }

    public void onMain(Player staff, ComposeSession session, int slot) {
        switch (slot) {
            case AdminMenus.SLOT_TARGET -> service.openTarget(staff, session);
            case AdminMenus.SLOT_CONTENTS -> service.openContents(staff, session);
            case AdminMenus.SLOT_HISTORY -> service.openHistory(staff);
            case AdminMenus.SLOT_SUBJECT -> prompt.text(staff, "件名", "例: 9/1 の不具合のお詫び",
                    session.subject(), value -> {
                        session.subject(value);
                        service.openMain(staff, session);
                    });
            case AdminMenus.SLOT_EXPIRE -> prompt.number(staff, "受け取り期限（日）",
                    "0 を入れると無期限", 0, 3650, session.expireDays(), value -> {
                        session.expireDays(value);
                        service.openMain(staff, session);
                    });
            case AdminMenus.SLOT_SEND -> {
                String problem = session.problem();
                if (problem != null) {
                    staff.sendMessage(Component.text(problem, NamedTextColor.RED));
                    return;
                }
                // 宛先が複数なら確認を挟む
                service.countTargets(session, count -> {
                    if (count > 1) {
                        service.openConfirm(staff, session);
                    } else {
                        service.send(staff, session);
                    }
                });
            }
            case AdminMenus.SLOT_CANCEL -> {
                service.cancelCompose(staff);
                staff.closeInventory();
            }
            default -> {
                // 飾り。何もしない
            }
        }
    }

    public void onTarget(Player staff, ComposeSession session, int slot) {
        TargetSpec spec = session.target();
        switch (slot) {
            case AdminMenus.SLOT_KIND -> {
                spec.kind(spec.kind().next());
                service.openTarget(staff, session);
            }
            case AdminMenus.SLOT_ADD_NAME -> {
                if (spec.kind() != TargetSpec.Kind.INDIVIDUAL) {
                    return;
                }
                prompt.text(staff, "宛先の MCID", "1人ずつ追加します", "", value -> {
                    spec.addName(value);
                    service.openTarget(staff, session);
                });
            }
            case AdminMenus.SLOT_CLEAR_NAMES -> {
                if (spec.kind() != TargetSpec.Kind.INDIVIDUAL) {
                    return;
                }
                spec.clearNames();
                service.openTarget(staff, session);
            }
            case AdminMenus.SLOT_FROM -> askDateTime(staff, session, true);
            case AdminMenus.SLOT_TO -> askDateTime(staff, session, false);
            case AdminMenus.SLOT_BACK -> service.openMain(staff, session);
            default -> {
                // 何もしない
            }
        }
    }

    private void askDateTime(Player staff, ComposeSession session, boolean isFrom) {
        if (session.target().kind() != TargetSpec.Kind.PERIOD) {
            return;
        }
        String title = isFrom ? "開始日時" : "終了日時";
        Instant current = isFrom ? session.target().from() : session.target().to();
        prompt.text(staff, title, "例: 2026-09-01 12:00 / 9/1 12:00 / 2026-09-01",
                DateParse.format(current, service.clock().zone()).replace("未設定", ""), value -> {
                    Instant parsed = DateParse.parse(value, service.clock().zone(),
                            LocalDate.now(service.clock().zone()));
                    if (parsed == null) {
                        staff.sendMessage(Component.text("日時を読めませんでした: " + value, NamedTextColor.RED));
                        staff.sendMessage(Component.text("例: 2026-09-01 12:00", NamedTextColor.GRAY));
                    } else {
                        if (isFrom) {
                            session.target().from(parsed);
                        } else {
                            session.target().to(parsed);
                        }
                        // 読み違えていないか本人に見せる
                        staff.sendMessage(Component.text(title + " を "
                                + DateParse.format(parsed, service.clock().zone()) + " として扱います",
                                NamedTextColor.GRAY));
                    }
                    service.openTarget(staff, session);
                });
    }

    public void onConfirm(Player staff, ComposeSession session, int slot) {
        switch (slot) {
            case AdminMenus.SLOT_CONFIRM_YES -> service.send(staff, session);
            case AdminMenus.SLOT_CONFIRM_NO -> service.openMain(staff, session);
            default -> {
                // 何もしない
            }
        }
    }

    /**
     * 履歴のクリック。
     * 左＝再送 / 右＝この1件を取り消す / Shift+右＝一括送信ぶんをまとめて取り消す。
     */
    public void onHistory(Player staff, AdminHolder holder, int slot,
                          boolean rightClick, boolean shift) {
        Long mailId = holder.mailAt(slot);
        if (mailId == null) {
            return;
        }
        if (rightClick) {
            service.askRevoke(staff, mailId, shift);
        } else {
            service.resend(staff, mailId);
        }
    }

    public void onRevokeConfirm(Player staff, AdminHolder holder, int slot) {
        switch (slot) {
            case AdminMenus.SLOT_CONFIRM_YES -> {
                if (holder.revoke() != null) {
                    service.revoke(staff, holder.revoke());
                }
            }
            case AdminMenus.SLOT_CONFIRM_NO -> service.openHistory(staff);
            default -> {
                // 何もしない
            }
        }
    }
}
