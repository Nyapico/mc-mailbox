package net.domcraft.mailbox.storage;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.plugin.java.JavaPlugin;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Player Analytics（Plan）の履歴を読む。**読み取り専用。**
 *
 * <p>「この期間に居た人」を、このプラグインを入れる前まで遡って出せるようにするために使う。
 * 無くても動く（読めなければ自前の記録だけで続ける）。
 *
 * <p>本番の Plan は MySQL の {@code plan} DB に
 * {@code plan_sessions(user_id, session_start, session_end)}（エポックミリ秒）と
 * {@code plan_users(id, uuid, name)} を持っている。
 * <b>Plan 側の作りが変わるとここは壊れる。</b>壊れても自前分で動くようにしてある。
 */
public final class PlanSessionSource {

    private final JavaPlugin plugin;
    private final boolean enabled;
    private final String url;
    private final String username;
    private final String password;
    private final String prefix;

    public PlanSessionSource(JavaPlugin plugin, ConfigurationSection config) {
        this.plugin = plugin;
        if (config == null || !config.getBoolean("enabled", false)) {
            this.enabled = false;
            this.url = null;
            this.username = null;
            this.password = null;
            this.prefix = "plan_";
            return;
        }
        this.enabled = true;
        this.url = "jdbc:mysql://" + config.getString("host", "localhost")
                + ":" + config.getInt("port", 3306)
                + "/" + config.getString("database", "plan")
                + "?useSSL=" + config.getBoolean("useSSL", false)
                + "&allowPublicKeyRetrieval=" + config.getBoolean("allowPublicKeyRetrieval", true)
                + "&useUnicode=true&characterEncoding=UTF-8"
                + "&serverTimezone=" + config.getString("serverTimezone", "Asia/Tokyo");
        this.username = config.getString("username", "");
        this.password = config.getString("password", "");
        this.prefix = config.getString("table-prefix", "plan_");
    }

    public boolean isEnabled() {
        return enabled;
    }

    /**
     * Plan が知っている**すべての人**（一度でもログインしたことがある人）。
     *
     * @return 読めなければ null
     */
    public List<MailStorage.PlayerRef> allPlayers() {
        if (!enabled) {
            return null;
        }
        String sql = "SELECT uuid, name FROM " + prefix + "users";
        try (Connection conn = DriverManager.getConnection(url, username, password);
             PreparedStatement select = conn.prepareStatement(sql);
             ResultSet rs = select.executeQuery()) {
            List<MailStorage.PlayerRef> refs = new ArrayList<>();
            while (rs.next()) {
                try {
                    refs.add(new MailStorage.PlayerRef(UUID.fromString(rs.getString("uuid")),
                            rs.getString("name")));
                } catch (IllegalArgumentException ignored) {
                    // uuid が壊れている行は飛ばす
                }
            }
            return refs;
        } catch (Exception e) {
            plugin.getLogger().warning("Plan の名簿を読めませんでした: " + e);
            return null;
        }
    }

    /**
     * その期間に重なるセッションを持っていた人。
     *
     * @return 読めなければ null（呼ぶ側は「Plan 分は出せなかった」と伝える）
     */
    public List<MailStorage.PlayerRef> playersInPeriod(Instant from, Instant to) {
        if (!enabled) {
            return null;
        }
        String sql = "SELECT DISTINCT u.uuid, u.name FROM " + prefix + "sessions s"
                + " JOIN " + prefix + "users u ON u.id = s.user_id"
                + " WHERE s.session_start <= ? AND s.session_end >= ?";
        try (Connection conn = DriverManager.getConnection(url, username, password);
             PreparedStatement select = conn.prepareStatement(sql)) {
            select.setLong(1, to.toEpochMilli());
            select.setLong(2, from.toEpochMilli());
            try (ResultSet rs = select.executeQuery()) {
                List<MailStorage.PlayerRef> refs = new ArrayList<>();
                while (rs.next()) {
                    try {
                        refs.add(new MailStorage.PlayerRef(UUID.fromString(rs.getString("uuid")),
                                rs.getString("name")));
                    } catch (IllegalArgumentException ignored) {
                        // uuid が壊れている行は飛ばす
                    }
                }
                return refs;
            }
        } catch (Exception e) {
            plugin.getLogger().warning("Plan の履歴を読めませんでした（自前の記録だけで出します）: " + e);
            return null;
        }
    }
}
