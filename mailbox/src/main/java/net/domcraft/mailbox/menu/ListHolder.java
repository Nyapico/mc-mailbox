package net.domcraft.mailbox.menu;

import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.jetbrains.annotations.NotNull;

import java.util.HashMap;
import java.util.Map;

/** 受け取り一覧の画面。スロット番号 -> 受け取り id。 */
public final class ListHolder implements InventoryHolder {

    private final Map<Integer, Long> slots = new HashMap<>();
    private final boolean takeAllowed;
    private Inventory inventory;

    public ListHolder(boolean takeAllowed) {
        this.takeAllowed = takeAllowed;
    }

    public void put(int slot, long mailId) {
        slots.put(slot, mailId);
    }

    public Long mailAt(int slot) {
        return slots.get(slot);
    }

    public boolean takeAllowed() {
        return takeAllowed;
    }

    public void attach(Inventory inventory) {
        this.inventory = inventory;
    }

    @Override
    public @NotNull Inventory getInventory() {
        return inventory;
    }
}
