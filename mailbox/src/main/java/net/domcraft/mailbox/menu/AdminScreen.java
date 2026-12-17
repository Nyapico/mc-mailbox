package net.domcraft.mailbox.menu;

/** 運営側の画面。どれも「閉じても送らない」。 */
public enum AdminScreen {
    /** 組み立てのメイン。宛先・件名・期限・中身・送信・取消 */
    MAIN,
    /** 中身（54スロット）。閉じるとメインへ戻る */
    CONTENTS,
    /** 宛先の指定 */
    TARGET,
    /** 送信前の確認 */
    CONFIRM,
    /** 送信履歴 */
    HISTORY,
    /** 取り消しの確認 */
    REVOKE_CONFIRM
}
