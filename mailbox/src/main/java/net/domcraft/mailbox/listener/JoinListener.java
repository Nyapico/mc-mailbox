package net.domcraft.mailbox.listener;

import net.domcraft.mailbox.MailboxService;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;

/** 未受け取りがあれば知らせる。ついでに sendall 用の名簿を更新する。 */
public final class JoinListener implements Listener {

    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacyAmpersand();

    private final JavaPlugin plugin;
    private final MailboxService service;
    private final long delayTicks;
    private final String header;
    private final String line;
    private final String serverName;

    public JoinListener(JavaPlugin plugin, MailboxService service, FileConfiguration config) {
        this.plugin = plugin;
        this.service = service;
        this.delayTicks = config.getLong("notify-delay-ticks", 40L);
        this.serverName = config.getString("server-name", "unknown");
        this.header = config.getString("messages.notify",
                "&e[受け取りボックス] &f未受け取りが &e%count% &f件あります: &a/mailbox");
        this.line = config.getString("messages.notify-subject", "&7 ・%subject%");
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                service.storage().recordQuit(event.getPlayer().getUniqueId(), serverName,
                        service.clock().now());
            } catch (Exception e) {
                plugin.getLogger().warning("ログアウトを記録できませんでした: " + e.getMessage());
            }
        });
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        // 名簿は毎回更新する（sendall の宛先になる）
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                service.storage().touchPlayer(event.getPlayer().getUniqueId(),
                        event.getPlayer().getName(), service.clock().now());
                // 期間指定の材料。いつからいつまで居たかを残す
                service.storage().recordJoin(event.getPlayer().getUniqueId(),
                        event.getPlayer().getName(), serverName, service.clock().now());
            } catch (Exception e) {
                plugin.getLogger().warning("名簿を更新できませんでした: " + e.getMessage());
            }
        });

        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!event.getPlayer().isOnline()) {
                return;
            }
            service.notifyPending(event.getPlayer(), (count, subjects) -> {
                event.getPlayer().sendMessage(LEGACY.deserialize(
                        header.replace("%count%", String.valueOf(count))));
                for (String subject : subjects) {
                    event.getPlayer().sendMessage(LEGACY.deserialize(line.replace("%subject%", subject)));
                }
                if (count > subjects.size()) {
                    event.getPlayer().sendMessage(Component.text("  ほか " + (count - subjects.size()) + " 件"));
                }
            });
        }, delayTicks);
    }
}
