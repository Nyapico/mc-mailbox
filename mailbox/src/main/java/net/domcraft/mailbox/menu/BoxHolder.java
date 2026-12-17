package net.domcraft.mailbox.menu;

import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.jetbrains.annotations.NotNull;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 受け取り1件を開いている画面の目印。
 *
 * <p>イベント側はこの目印で「うちの画面か」を判定する。
 *
 * <p>{@code lockToken} はこの1回の開封で取った鍵の札。閉じたときの書き戻しはこの札で照合する。
 * 書き戻しは1つの画面につき1回だけ（{@link #finish}）。停止時に先に書き戻した画面を、
 * そのあとの閉じるイベントでもう一度書き戻さないため。
 *
 * @param takeAllowed 取り出してよいか（運営が他人の箱を覗くときは false）
 */
public final class BoxHolder implements InventoryHolder {

    private final long mailId;
    private final boolean takeAllowed;
    private final String lockToken;
    private final AtomicBoolean finished = new AtomicBoolean(false);
    private Inventory inventory;

    public BoxHolder(long mailId, boolean takeAllowed, String lockToken) {
        this.mailId = mailId;
        this.takeAllowed = takeAllowed;
        this.lockToken = lockToken;
    }

    public long mailId() {
        return mailId;
    }

    public boolean takeAllowed() {
        return takeAllowed;
    }

    /** 閲覧のみの画面では null。 */
    public String lockToken() {
        return lockToken;
    }

    /** 書き戻しを始めてよければ true（2回目以降は false）。 */
    public boolean finish() {
        return finished.compareAndSet(false, true);
    }

    public void attach(Inventory inventory) {
        this.inventory = inventory;
    }

    @Override
    public @NotNull Inventory getInventory() {
        return inventory;
    }
}
