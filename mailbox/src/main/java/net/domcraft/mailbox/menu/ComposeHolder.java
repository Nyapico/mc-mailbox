package net.domcraft.mailbox.menu;

import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.UUID;

/**
 * 運営が中身を置いて送る画面。
 *
 * <p>閉じた時点で送信する。**ここは自由に出し入れできる**（送る側の作業机なので）。
 *
 * @param targets 宛先。1人宛なら1件、sendall なら名簿ぶん
 */
public record ComposeHolder(List<Target> targets, String subject, int expireDays,
                            String batchId, Ref ref) implements InventoryHolder {

    public record Target(UUID uuid, String name) {
    }

    /** Inventory を後から入れるための入れ物（record は書き換えられないため）。 */
    public static final class Ref {
        private Inventory inventory;

        public void attach(Inventory inventory) {
            this.inventory = inventory;
        }

        public Inventory inventory() {
            return inventory;
        }
    }

    @Override
    public @NotNull Inventory getInventory() {
        return ref.inventory();
    }
}
