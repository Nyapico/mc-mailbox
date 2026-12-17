package net.domcraft.mailbox;

import net.domcraft.mailbox.api.MailboxApi;
import net.domcraft.mailbox.api.MailboxApiImpl;
import net.domcraft.mailbox.command.MailboxCommand;
import net.domcraft.mailbox.input.ChatPrompt;
import net.domcraft.mailbox.input.Prompt;
import net.domcraft.mailbox.listener.JoinListener;
import net.domcraft.mailbox.menu.AdminClicks;
import net.domcraft.mailbox.menu.AdminMenus;
import net.domcraft.mailbox.menu.MenuListener;
import net.domcraft.mailbox.storage.PlanSessionSource;
import net.domcraft.mailbox.model.LockRule;
import net.domcraft.mailbox.storage.MailStorage;
import net.domcraft.mailbox.storage.MySqlMailStorage;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * 受け取りボックス。
 *
 * <p>運営が補填を置いておき、本人が好きなときに取り出す。オフラインでも渡せる。
 *
 * <p><b>保存先は MySQL 固定</b>。hub / main / sigen のどこで開いても同じ中身になる必要があるため、
 * ファイル保存は用意していない（用意すると鯖ごとに別の箱が育ってしまう）。
 */
public final class MailboxPlugin extends JavaPlugin {

    private MailStorage storage;
    private MailboxService service;

    @Override
    public void onEnable() {
        saveDefaultConfig();

        MySqlMailStorage mysql = new MySqlMailStorage(this);
        if (!mysql.init()) {
            getLogger().severe("MySQL に繋げませんでした。受け取りボックスを止めます"
                    + "（鯖ごとに別の箱ができるのを避けるため、ファイル保存へは切り替えません）");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        storage = mysql;

        MailClock clock = new MailClock(getConfig().getString("timezone", MailClock.DEFAULT_ZONE));
        String serverName = getConfig().getString("server-name", getServer().getPort() + "");
        LockRule lockRule = LockRule.ofMinutes(getConfig().getLong("lock-stale-minutes", 5L));
        service = new MailboxService(this, storage, clock, serverName, lockRule,
                getConfig().getInt("default-expire-days", 30));
        service.startHeartbeat();

        PlanSessionSource planSource = new PlanSessionSource(this, getConfig().getConfigurationSection("plan"));
        service.attach(new AdminMenus(clock), planSource);
        if (planSource.isEnabled()) {
            getLogger().info("期間指定で Plan の履歴も見ます（読み取りのみ）");
        }

        // 落ちたまま開きっぱなしになっていた記録を閉じる
        getServer().getScheduler().runTaskAsynchronously(this, () -> {
            try {
                storage.closeDanglingSessions(serverName, clock.now());
            } catch (Exception e) {
                getLogger().warning("古い記録を閉じられませんでした: " + e.getMessage());
            }
        });

        ChatPrompt chatPrompt = new ChatPrompt(this);
        getServer().getPluginManager().registerEvents(chatPrompt, this);
        Prompt prompt = new Prompt(this, chatPrompt, getConfig().getBoolean("use-dialogs", true));

        PluginCommand command = getCommand("mailbox");
        if (command == null) {
            getLogger().severe("plugin.yml に mailbox コマンドがありません");
        } else {
            MailboxCommand executor = new MailboxCommand(this, service);
            command.setExecutor(executor);
            command.setTabCompleter(executor);
        }

        getServer().getPluginManager().registerEvents(
                new MenuListener(service, new AdminClicks(service, prompt)), this);
        getServer().getPluginManager().registerEvents(new JoinListener(this, service, getConfig()), this);

        new ExpirySweeper(this, storage, clock, lockRule).start(getConfig().getLong("expiry-check-minutes", 60L));

        getServer().getServicesManager().register(MailboxApi.class,
                new MailboxApiImpl(this, service), this, ServicePriority.Normal);

        getLogger().info("受け取りボックスを開始しました（サーバー名: " + serverName
                + " / 既定の期限: " + getConfig().getInt("default-expire-days", 30) + " 日）");
    }

    public void reloadSettings() {
        reloadConfig();
    }

    public MailboxService service() {
        return service;
    }

    @Override
    public void onDisable() {
        getServer().getServicesManager().unregisterAll(this);
        // 停止時はプレイヤーの退出より先にプラグインが止まり、閉じるイベントで書き戻せない。
        // 開いている箱はここで書き戻してから閉じる（取り出した分が DB に残らないと二重取りになる）
        if (service != null && storage != null) {
            try {
                service.flushOpenBoxes();
            } catch (RuntimeException e) {
                getLogger().severe("停止時に開いている受け取りを書き戻せませんでした: " + e.getMessage());
            }
        }
        if (storage != null) {
            storage.close();
        }
    }
}
