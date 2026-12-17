package net.domcraft.mailbox.menu;

import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;

/**
 * 「受け取りボックスへは入れられない」を守るための判定。
 *
 * <p>入れる経路は1つではない。**置く・ドラッグ・shift クリック・数値キー・オフハンド交換**の
 * どれか1つでも塞ぎ忘れると倉庫として使われてしまうので、判定をここへ集めて
 * サーバー無しで検証できるようにしてある（{@code SelfTest}）。
 */
public final class MenuGuard {

    /**
     * 箱の画面でのクリックを止めるべきか。
     *
     * @param clickedBox クリックした先が箱側か（false ならプレイヤーの持ち物側）
     */
    public static boolean shouldCancel(boolean clickedBox, InventoryAction action, ClickType click) {
        // 数値キーとオフハンド交換は、どちら側を押しても箱のスロットと入れ替わりうる
        if (click == ClickType.NUMBER_KEY || click == ClickType.SWAP_OFFHAND) {
            return true;
        }
        // 持ち物側からの shift クリックは箱へ飛ぶ
        if (!clickedBox) {
            return click.isShiftClick();
        }
        return switch (action) {
            // 取り出す向きだけ通す
            case PICKUP_ALL, PICKUP_HALF, PICKUP_ONE, PICKUP_SOME,
                 MOVE_TO_OTHER_INVENTORY, DROP_ALL_SLOT, DROP_ONE_SLOT,
                 COLLECT_TO_CURSOR, NOTHING -> false;
            // 置く・混ぜる・交換・複製はすべて止める（クリエイティブの直接編集も含む）
            default -> true;
        };
    }

    /** ドラッグが箱のスロットに1つでも触れていたら止める。 */
    public static boolean shouldCancelDrag(java.util.Collection<Integer> rawSlots, int boxSize) {
        for (int slot : rawSlots) {
            if (slot < boxSize) {
                return true;
            }
        }
        return false;
    }

    private MenuGuard() {
    }
}
