package net.domcraft.mailbox.model;

import net.domcraft.mailbox.storage.ItemCodec;
import org.bukkit.inventory.ItemStack;

import java.util.UUID;

/**
 * 運営が組み立て中の1通。
 *
 * <p>**送信ボタンを押すまで送らない。** 画面を行き来しても、ここに載っている内容は消えない。
 * メモリだけで持つので、サーバーが落ちると作りかけは消える（中身は差出人の持ち物から出たもの）。
 */
public final class ComposeSession {

    private final UUID staff;
    private final TargetSpec target = new TargetSpec();
    private String subject = "運営からのお知らせ";
    private int expireDays;
    private ItemStack[] contents = new ItemStack[ItemCodec.SIZE];

    public ComposeSession(UUID staff, int defaultExpireDays) {
        this.staff = staff;
        this.expireDays = defaultExpireDays;
    }

    public UUID staff() {
        return staff;
    }

    public TargetSpec target() {
        return target;
    }

    public String subject() {
        return subject;
    }

    public void subject(String subject) {
        if (subject != null && !subject.isBlank()) {
            this.subject = subject.length() > 128 ? subject.substring(0, 128) : subject;
        }
    }

    public int expireDays() {
        return expireDays;
    }

    public void expireDays(int expireDays) {
        this.expireDays = Math.max(0, Math.min(3650, expireDays));
    }

    public ItemStack[] contents() {
        return contents;
    }

    public void contents(ItemStack[] contents) {
        ItemStack[] copy = new ItemStack[ItemCodec.SIZE];
        for (int i = 0; i < ItemCodec.SIZE && i < contents.length; i++) {
            copy[i] = contents[i] == null ? null : contents[i].clone();
        }
        this.contents = copy;
    }

    public boolean hasContents() {
        return !ItemCodec.isEmpty(contents);
    }

    /** 送れない理由。null なら送れる。 */
    public String problem() {
        if (!hasContents()) {
            return "中身が空です";
        }
        return target.problem();
    }
}
