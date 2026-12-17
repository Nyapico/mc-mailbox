package net.domcraft.mailbox.menu;

import net.domcraft.mailbox.MailClock;
import net.domcraft.mailbox.model.ComposeSession;
import net.domcraft.mailbox.model.Mail;
import net.domcraft.mailbox.model.TargetSpec;
import net.domcraft.mailbox.storage.ItemCodec;
import net.domcraft.mailbox.util.DateParse;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.List;

/** 運営画面の組み立て。ボタンの位置はここだけで決める。 */
public final class AdminMenus {

    // メイン画面のスロット
    public static final int SLOT_TARGET = 10;
    public static final int SLOT_SUBJECT = 12;
    public static final int SLOT_EXPIRE = 14;
    public static final int SLOT_CONTENTS = 16;
    public static final int SLOT_SEND = 30;
    public static final int SLOT_CANCEL = 32;
    public static final int SLOT_HISTORY = 34;

    // 宛先画面のスロット
    public static final int SLOT_KIND = 11;
    public static final int SLOT_ADD_NAME = 13;
    public static final int SLOT_CLEAR_NAMES = 15;
    public static final int SLOT_FROM = 20;
    public static final int SLOT_TO = 22;
    public static final int SLOT_BACK = 31;

    // 確認画面
    public static final int SLOT_CONFIRM_YES = 11;
    public static final int SLOT_CONFIRM_NO = 15;

    private final MailClock clock;

    public AdminMenus(MailClock clock) {
        this.clock = clock;
    }

    public Inventory main(ComposeSession session, int targetCount) {
        AdminHolder holder = new AdminHolder(AdminScreen.MAIN, session);
        Inventory inventory = Bukkit.createInventory(holder, 45, Component.text("補填の送信"));
        holder.attach(inventory);

        inventory.setItem(SLOT_TARGET, button(Material.PLAYER_HEAD, "宛先: " + session.target().kind().label(),
                targetLore(session.target(), targetCount)));
        inventory.setItem(SLOT_SUBJECT, button(Material.NAME_TAG, "件名", List.of(
                session.subject(), "", "クリックで変更")));
        inventory.setItem(SLOT_EXPIRE, button(Material.CLOCK, "受け取り期限", List.of(
                session.expireDays() == 0 ? "無期限" : session.expireDays() + " 日",
                "", "クリックで変更（0 で無期限）")));
        inventory.setItem(SLOT_CONTENTS, button(Material.CHEST, "中身", List.of(
                ItemCodec.countItems(session.contents()) + " 個",
                "", "クリックで編集（閉じてもここへ戻ります）")));

        String problem = session.problem();
        inventory.setItem(SLOT_SEND, problem == null
                ? button(Material.LIME_DYE, "送信する", List.of(targetCount + " 人へ送ります"))
                : button(Material.GRAY_DYE, "まだ送れません", List.of(problem)));
        inventory.setItem(SLOT_CANCEL, button(Material.BARRIER, "取消",
                List.of("中身は手元へ返します")));
        inventory.setItem(SLOT_HISTORY, button(Material.WRITABLE_BOOK, "送信履歴",
                List.of("最近送ったものを見る")));
        return inventory;
    }

    private List<String> targetLore(TargetSpec target, int count) {
        List<String> lore = new ArrayList<>();
        switch (target.kind()) {
            case INDIVIDUAL -> {
                if (target.names().isEmpty()) {
                    lore.add("（まだ誰も指定していません）");
                } else {
                    lore.addAll(target.names());
                }
            }
            case PERIOD -> {
                lore.add("開始: " + DateParse.format(target.from(), clock.zone()));
                lore.add("終了: " + DateParse.format(target.to(), clock.zone()));
            }
            case ALL -> {
                lore.add("これまでにログインした全員");
                lore.add("（名簿 + Plan の記録 + この鯖の playerdata）");
            }
            case ONLINE -> lore.add("いまこのサーバーに居る人");
        }
        lore.add("");
        lore.add("いまの対象: " + count + " 人");
        lore.add("クリックで宛先を設定");
        return lore;
    }

    public Inventory contents(ComposeSession session) {
        AdminHolder holder = new AdminHolder(AdminScreen.CONTENTS, session);
        Inventory inventory = Bukkit.createInventory(holder, ItemCodec.SIZE,
                Component.text("中身を入れて閉じる（送信されません）"));
        holder.attach(inventory);
        inventory.setContents(session.contents());
        return inventory;
    }

    public Inventory target(ComposeSession session, int count) {
        AdminHolder holder = new AdminHolder(AdminScreen.TARGET, session);
        Inventory inventory = Bukkit.createInventory(holder, 45, Component.text("宛先の指定"));
        holder.attach(inventory);
        TargetSpec spec = session.target();

        inventory.setItem(SLOT_KIND, button(Material.COMPASS, "種類: " + spec.kind().label(), List.of(
                "クリックで切り替え",
                "個別 → 期間 → 全員 → オンライン")));

        if (spec.kind() == TargetSpec.Kind.INDIVIDUAL) {
            List<String> names = spec.names();
            inventory.setItem(SLOT_ADD_NAME, button(Material.PLAYER_HEAD, "MCID を追加",
                    names.isEmpty() ? List.of("（まだ誰も指定していません）") : names));
            inventory.setItem(SLOT_CLEAR_NAMES, button(Material.BARRIER, "宛先を全部消す", List.of()));
        }
        if (spec.kind() == TargetSpec.Kind.PERIOD) {
            inventory.setItem(SLOT_FROM, button(Material.SUNFLOWER, "開始日時", List.of(
                    DateParse.format(spec.from(), clock.zone()),
                    "", "例: 2026-09-01 12:00 / 9/1 12:00")));
            inventory.setItem(SLOT_TO, button(Material.CLOCK, "終了日時", List.of(
                    DateParse.format(spec.to(), clock.zone()),
                    "", "例: 2026-09-03 18:00")));
        }

        inventory.setItem(SLOT_BACK, button(Material.ARROW, "戻る", List.of("いまの対象: " + count + " 人")));
        return inventory;
    }

    public Inventory confirm(ComposeSession session, int count) {
        AdminHolder holder = new AdminHolder(AdminScreen.CONFIRM, session);
        Inventory inventory = Bukkit.createInventory(holder, 27, Component.text("本当に送りますか？"));
        holder.attach(inventory);
        List<String> lore = new ArrayList<>(List.of(
                "件名: " + session.subject(),
                "中身: " + ItemCodec.countItems(session.contents()) + " 個",
                "期限: " + (session.expireDays() == 0 ? "無期限" : session.expireDays() + " 日")));
        if (count >= 100) {
            lore.add("");
            lore.add("⚠ " + count + " 人ぶんまとめて作ります。取り消せません");
        }
        inventory.setItem(SLOT_CONFIRM_YES, button(Material.LIME_DYE, count + " 人へ送る", lore));
        inventory.setItem(SLOT_CONFIRM_NO, button(Material.BARRIER, "やめる", List.of("組み立てへ戻ります")));
        return inventory;
    }

    /** 取り消しの確認。 */
    public Inventory revokeConfirm(AdminHolder.Revoke revoke) {
        AdminHolder holder = new AdminHolder(AdminScreen.REVOKE_CONFIRM, null);
        holder.revoke(revoke);
        Inventory inventory = Bukkit.createInventory(holder, 27, Component.text("取り消しますか？"));
        holder.attach(inventory);
        List<String> lore = new ArrayList<>();
        lore.add("件名: " + revoke.subject());
        lore.add(revoke.batchId() == null ? "この1件を取り消します"
                : "この一括送信の未受け取り " + revoke.count() + " 件を取り消します");
        lore.add("");
        lore.add("既に受け取られたものはそのままです");
        lore.add("一部だけ取り出されていた場合、残りが消えます");
        inventory.setItem(SLOT_CONFIRM_YES, button(Material.REDSTONE_BLOCK, "取り消す", lore));
        inventory.setItem(SLOT_CONFIRM_NO, button(Material.ARROW, "やめる", List.of("履歴へ戻ります")));
        return inventory;
    }

    public Inventory history(List<Mail> mails) {
        AdminHolder holder = new AdminHolder(AdminScreen.HISTORY, null);
        int size = Math.max(9, Math.min(54, ((mails.size() + 8) / 9) * 9));
        Inventory inventory = Bukkit.createInventory(holder, size, Component.text("送信履歴"));
        holder.attach(inventory);
        for (int i = 0; i < mails.size() && i < size; i++) {
            Mail mail = mails.get(i);
            inventory.setItem(i, button(iconFor(mail), mail.subject(), List.of(
                    "宛先: " + mail.recipientName(),
                    "差出人: " + mail.senderName(),
                    "状態: " + statusLabel(mail),
                    "送信: " + clock.format(mail.createdAt()),
                    "ID: " + mail.id() + (mail.batchId() == null ? "" : "（一括送信の一部）"),
                    "",
                    "左クリック: 同じ内容を再送",
                    mail.status() == net.domcraft.mailbox.model.MailStatus.PENDING
                            ? "右クリック: この1件を取り消す" : "（取り消せるのは未受け取りだけ）",
                    mail.batchId() == null ? ""
                            : "Shift+右クリック: この一括送信をまとめて取り消す")));
            holder.put(i, mail.id());
        }
        return inventory;
    }

    private static Material iconFor(Mail mail) {
        return switch (mail.status()) {
            case PENDING -> Material.CHEST;
            case CLAIMED -> Material.LIME_STAINED_GLASS_PANE;
            case EXPIRED -> Material.GRAY_STAINED_GLASS_PANE;
            case REVOKED -> Material.RED_STAINED_GLASS_PANE;
        };
    }

    private static String statusLabel(Mail mail) {
        return switch (mail.status()) {
            case PENDING -> "未受け取り";
            case CLAIMED -> "受け取り済み";
            case EXPIRED -> "期限切れ";
            case REVOKED -> "取り消し済み";
        };
    }

    private static ItemStack button(Material material, String name, List<String> lore) {
        ItemStack stack = new ItemStack(material);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            meta.displayName(Component.text(name, NamedTextColor.YELLOW)
                    .decoration(TextDecoration.ITALIC, false));
            List<Component> lines = new ArrayList<>();
            for (String line : lore) {
                lines.add(Component.text(line, NamedTextColor.GRAY)
                        .decoration(TextDecoration.ITALIC, false));
            }
            meta.lore(lines);
            stack.setItemMeta(meta);
        }
        return stack;
    }

    /** 画面を開く（前の画面を閉じる扱いにしないための印は service 側で立てる）。 */
    public static void open(Player player, Inventory inventory) {
        player.openInventory(inventory);
    }
}
