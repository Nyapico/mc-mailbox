package net.domcraft.mailbox.menu;

import net.domcraft.mailbox.model.ComposeSession;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.jetbrains.annotations.NotNull;

import java.util.HashMap;
import java.util.Map;

/** 運営画面の目印。どの画面か・どの組み立てかを持つ。 */
public final class AdminHolder implements InventoryHolder {

    private final AdminScreen screen;
    private final ComposeSession session;
    /** 履歴画面で使う「スロット -> 受け取り id」。 */
    private final Map<Integer, Long> slots = new HashMap<>();
    private Inventory inventory;

    public AdminHolder(AdminScreen screen, ComposeSession session) {
        this.screen = screen;
        this.session = session;
    }

    public AdminScreen screen() {
        return screen;
    }

    public ComposeSession session() {
        return session;
    }

    public void put(int slot, long mailId) {
        slots.put(slot, mailId);
    }

    public Long mailAt(int slot) {
        return slots.get(slot);
    }

    /** 取り消しの確認画面で「何を取り消すか」。 */
    public record Revoke(long mailId, String batchId, int count, String subject) {
    }

    private Revoke revoke;

    public Revoke revoke() {
        return revoke;
    }

    public void revoke(Revoke revoke) {
        this.revoke = revoke;
    }

    public void attach(Inventory inventory) {
        this.inventory = inventory;
    }

    @Override
    public @NotNull Inventory getInventory() {
        return inventory;
    }
}
