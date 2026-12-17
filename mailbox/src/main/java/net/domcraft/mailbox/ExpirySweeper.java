package net.domcraft.mailbox;

import net.domcraft.mailbox.model.LockRule;
import net.domcraft.mailbox.storage.MailStorage;
import net.domcraft.mailbox.storage.StorageException;
import org.bukkit.Bukkit;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * 期限切れを片付ける。
 *
 * <p>**記録と中身は消さない。** status を EXPIRED にするだけなので、
 * あとから {@code /mailbox resend <ID>} で作り直せる。
 */
public final class ExpirySweeper {

    private final JavaPlugin plugin;
    private final MailStorage storage;
    private final MailClock clock;
    private final LockRule lockRule;

    public ExpirySweeper(JavaPlugin plugin, MailStorage storage, MailClock clock, LockRule lockRule) {
        this.plugin = plugin;
        this.storage = storage;
        this.clock = clock;
        this.lockRule = lockRule;
    }

    public void start(long intervalMinutes) {
        long ticks = Math.max(1L, intervalMinutes) * 60L * 20L;
        Bukkit.getScheduler().runTaskTimerAsynchronously(plugin, this::sweep, 20L * 30L, ticks);
    }

    void sweep() {
        try {
            // 開いている最中のものは避ける（閉じたあとの次の片付けで処理される）
            int count = storage.sweepExpired(clock.now(), lockRule);
            if (count > 0) {
                plugin.getLogger().info("[受け取りボックス] 期限切れ " + count + " 件を片付けました"
                        + "（記録は残っています。/mailbox resend <ID> で再送できます）");
            }
        } catch (StorageException e) {
            plugin.getLogger().warning("期限切れを片付けられませんでした: " + e.getMessage());
        }
    }
}
