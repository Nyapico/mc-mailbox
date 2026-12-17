package net.domcraft.mailbox.model;

/** 受け取りの状態。 */
public enum MailStatus {
    /** 未受け取り。箱と一覧に出る。 */
    PENDING,
    /** 中身を全部取り出した。 */
    CLAIMED,
    /** 期限切れ。箱からは消えるが記録は残り、/mailbox resend で作り直せる。 */
    EXPIRED,
    /**
     * 運営が取り消した。
     *
     * <p><b>既に受け取られたものには触らない。</b> 取り消せるのは未受け取りのものだけで、
     * 一部だけ取り出されていた場合、持ち帰られた分はそのまま。残りが箱から消える。
     */
    REVOKED
}
