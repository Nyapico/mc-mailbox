package net.domcraft.mailbox.command;

import net.domcraft.mailbox.MailboxPlugin;
import net.domcraft.mailbox.MailboxService;
import net.domcraft.mailbox.model.ComposeSession;
import net.domcraft.mailbox.model.TargetSpec;
import net.domcraft.mailbox.model.Mail;
import net.domcraft.mailbox.storage.MailStorage;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** /mailbox。発行は運営だけ。 */
public final class MailboxCommand implements CommandExecutor, TabCompleter {

    /** 一括取り消しで要求する ID の最小長。/mailbox batches が出す桁数に合わせてある。 */
    private static final int MIN_BATCH_KEY = 8;

    private final MailboxPlugin plugin;
    private final MailboxService service;

    public MailboxCommand(MailboxPlugin plugin, MailboxService service) {
        this.plugin = plugin;
        this.service = service;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String sub = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "" -> {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage(Component.text("プレイヤーだけが使えます", NamedTextColor.RED));
                    return true;
                }
                if (!player.hasPermission("mailbox.use")) {
                    deny(sender);
                    return true;
                }
                service.openList(player, player.getUniqueId(), player.getName(), true);
            }
            case "send" -> send(sender, label, args);
            case "sendall" -> sendAll(sender, label, args);
            case "list" -> list(sender, label, args);
            case "history" -> {
                Player staff = staffOrNull(sender);
                if (staff != null) {
                    service.openHistory(staff);
                }
            }
            case "resend" -> resend(sender, label, args);
            case "revoke" -> revoke(sender, label, args);
            case "batches" -> batches(sender, label, args);
            case "revoke-batch" -> revokeBatch(sender, label, args);
            case "return-ah" -> returnAh(sender, label, args);
            case "reload" -> {
                if (!admin(sender)) {
                    return true;
                }
                plugin.reloadSettings();
                sender.sendMessage(Component.text("mailbox の設定を読み直しました", NamedTextColor.GREEN));
            }
            default -> sender.sendMessage(Component.text(
                    "使い方: /" + label + " | send [MCID] | sendall | history | list <MCID> | resend <ID>"
                            + " | revoke <ID> | batches [件数] | revoke-batch <ID> --yes"
                            + " | return-ah <ファイル名> [件名]",
                    NamedTextColor.RED));
        }
        return true;
    }

    /** /mailbox send <MCID> <件名…> */
    /** /mailbox send … 引数なしで組み立て画面を開く（1.1.0 から）。MCID を書けば宛先に入れておく */
    private void send(CommandSender sender, String label, String[] args) {
        Player staff = staffOrNull(sender);
        if (staff == null) {
            return;
        }
        service.openCompose(staff);
        if (args.length >= 2) {
            ComposeSession session = service.compose(staff);
            if (session != null) {
                session.target().kind(TargetSpec.Kind.INDIVIDUAL);
                session.target().addName(args[1]);
                service.openMain(staff, session);
            }
        }
    }

    /** /mailbox sendall … 宛先を「全員」にして組み立て画面を開く */
    private void sendAll(CommandSender sender, String label, String[] args) {
        Player staff = staffOrNull(sender);
        if (staff == null) {
            return;
        }
        service.openCompose(staff);
        ComposeSession session = service.compose(staff);
        if (session != null) {
            session.target().kind(TargetSpec.Kind.ALL);
            service.openMain(staff, session);
        }
    }

    /** 運営かつゲーム内から使っているか。画面を開くので、コンソールからは使えない */
    private Player staffOrNull(CommandSender sender) {
        if (!admin(sender)) {
            return null;
        }
        if (!(sender instanceof Player staff)) {
            sender.sendMessage(Component.text("中身を入れる画面を開くので、ゲーム内から使ってください",
                    NamedTextColor.RED));
            return null;
        }
        return staff;
    }

    private void list(CommandSender sender, String label, String[] args) {
        if (!admin(sender) || !(sender instanceof Player staff)) {
            return;
        }
        if (args.length < 2) {
            staff.sendMessage(Component.text("使い方: /" + label + " list <MCID>", NamedTextColor.RED));
            return;
        }
        OfflinePlayer target = Bukkit.getOfflinePlayerIfCached(args[1]);
        if (target == null) {
            staff.sendMessage(Component.text(args[1] + " が見つかりません", NamedTextColor.RED));
            return;
        }
        service.openList(staff, target.getUniqueId(),
                target.getName() == null ? args[1] : target.getName(), false);
    }

    private void resend(CommandSender sender, String label, String[] args) {
        if (!admin(sender)) {
            return;
        }
        if (args.length < 2) {
            sender.sendMessage(Component.text("使い方: /" + label + " resend <ID>", NamedTextColor.RED));
            return;
        }
        long id;
        try {
            id = Long.parseLong(args[1]);
        } catch (NumberFormatException e) {
            sender.sendMessage(Component.text("ID は数字です", NamedTextColor.RED));
            return;
        }
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                var found = service.storage().findById(id);
                if (found.isEmpty()) {
                    sender.sendMessage(Component.text("ID " + id + " が見つかりません", NamedTextColor.RED));
                    return;
                }
                Mail old = found.get();
                Mail fresh = Mail.create(old.recipientUuid(), old.recipientName(), sender.getName(),
                        old.subject(), old.items(), service.clock().now(),
                        service.clock().expiresAt(service.defaultExpireDays()), old.batchId());
                long newId = service.storage().insert(fresh);
                plugin.getLogger().info("[受け取りボックス] " + sender.getName() + " が ID " + id
                        + " を再送（新しい ID " + newId + " / 宛先 " + old.recipientName() + "）");
                sender.sendMessage(Component.text(old.recipientName() + " へ再送しました（新しい ID " + newId + "）",
                        NamedTextColor.GREEN));
            } catch (Exception e) {
                sender.sendMessage(Component.text("再送できませんでした: " + e.getMessage(), NamedTextColor.RED));
            }
        });
    }

    /** /mailbox revoke <ID> [--batch] */
    private void revoke(CommandSender sender, String label, String[] args) {
        Player staff = staffOrNull(sender);
        if (staff == null) {
            return;
        }
        if (args.length < 2) {
            staff.sendMessage(Component.text("使い方: /" + label + " revoke <ID> [--batch]",
                    NamedTextColor.RED));
            return;
        }
        try {
            boolean wholeBatch = args.length > 2 && args[2].equalsIgnoreCase("--batch");
            service.askRevoke(staff, Long.parseLong(args[1]), wholeBatch);
        } catch (NumberFormatException e) {
            staff.sendMessage(Component.text("ID は数字です", NamedTextColor.RED));
        }
    }

    /**
     * /mailbox return-ah <ファイル名> [件名…]
     *
     * <p>旧 AuctionHouse の notes.json 形式のファイルを読み、中のアイテムを出品者へ返す。
     * ファイルは受け取りボックスの設定フォルダに置く。コンソールからも使える。
     */
    private void returnAh(CommandSender sender, String label, String[] args) {
        if (!admin(sender)) {
            return;
        }
        if (args.length < 2) {
            sender.sendMessage(Component.text("使い方: /" + label + " return-ah <ファイル名> [件名…]",
                    NamedTextColor.RED));
            return;
        }
        String name = args[1];
        if (name.contains("/") || name.contains("\\") || name.contains("..")) {
            sender.sendMessage(Component.text("ファイル名だけを書いてください（設定フォルダの中を見ます）",
                    NamedTextColor.RED));
            return;
        }
        java.io.File file = new java.io.File(plugin.getDataFolder(), name);
        if (!file.isFile()) {
            sender.sendMessage(Component.text(file.getPath() + " がありません", NamedTextColor.RED));
            return;
        }
        String subject = args.length > 2 ? join(args, 2) : "旧オークションの出品の返却";
        String from = sender instanceof Player ? sender.getName() : "運営";
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                var result = new net.domcraft.mailbox.LegacyAhReturn(plugin, service)
                        .run(file, subject, from);
                String line = result.recipients() + " 人へ " + result.items() + " 個を "
                        + result.mails() + " 通で返しました"
                        + (result.failed() > 0 ? "（読めなかったもの " + result.failed() + " 件）" : "");
                plugin.getLogger().info("[受け取りボックス] " + from + " が " + name + " から返却: " + line);
                sender.sendMessage(Component.text(line, NamedTextColor.GREEN));
            } catch (Exception e) {
                sender.sendMessage(Component.text("返却できませんでした: " + e.getMessage(),
                        NamedTextColor.RED));
                plugin.getLogger().warning("[受け取りボックス] 返却に失敗: " + e);
            }
        });
    }

    /**
     * /mailbox batches [件数]
     *
     * <p>履歴（`history`）は1人1通の粒度なので、1446 人へ送ると同じ件名が 1446 行並ぶ。
     * こちらは一括送信1回を1行にまとめて出す。**コンソールからも使える。**
     */
    private void batches(CommandSender sender, String label, String[] args) {
        if (!admin(sender)) {
            return;
        }
        int limit = 10;
        if (args.length > 1) {
            try {
                limit = Math.max(1, Math.min(50, Integer.parseInt(args[1])));
            } catch (NumberFormatException e) {
                sender.sendMessage(Component.text("件数は数字です", NamedTextColor.RED));
                return;
            }
        }
        int max = limit;
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                List<MailStorage.BatchSummary> batches = service.storage().recentBatches(max);
                if (batches.isEmpty()) {
                    sender.sendMessage(Component.text("一括送信はまだありません", NamedTextColor.GRAY));
                    return;
                }
                sender.sendMessage(Component.text("直近の一括送信（新しい順）", NamedTextColor.AQUA));
                for (MailStorage.BatchSummary batch : batches) {
                    sender.sendMessage(Component.text(shortId(batch.batchId())
                            + "  「" + batch.subject() + "」"
                            + "  差出人: " + batch.senderName()
                            + "  " + (batch.createdAt() == null ? "?" : service.clock().format(batch.createdAt()))
                            + "  未受け取り " + batch.pending()
                            + " / 受け取り済み " + batch.claimed()
                            + " / 全 " + batch.total(), NamedTextColor.GRAY));
                }
                sender.sendMessage(Component.text("まとめて取り消す: /" + label
                        + " revoke-batch <先頭8桁> --yes", NamedTextColor.YELLOW));
            } catch (Exception e) {
                sender.sendMessage(Component.text("一覧を読めませんでした: " + e.getMessage(),
                        NamedTextColor.RED));
            }
        });
    }

    /**
     * /mailbox revoke-batch &lt;ID&gt; [--yes]
     *
     * <p>`--yes` を付けるまでは何件消えるかを見せるだけ。**コンソールからも使える**
     * （GUI の `revoke <ID> --batch` はプレイヤー専用で、RCON からは何も起きない）。
     */
    private void revokeBatch(CommandSender sender, String label, String[] args) {
        if (!admin(sender)) {
            return;
        }
        if (args.length < 2) {
            sender.sendMessage(Component.text("使い方: /" + label + " revoke-batch <ID> [--yes]"
                    + "（ID は /" + label + " batches で出る先頭8桁でよい）", NamedTextColor.RED));
            return;
        }
        String key = args[1].toLowerCase(Locale.ROOT);
        // 先頭一致なので、短い指定は「たまたま1件しか無いから通った」だけになりかねない。
        // 一括取り消しは戻せないので、最低 8 文字（/mailbox batches が出す桁数）を要求する
        if (key.length() < MIN_BATCH_KEY) {
            sender.sendMessage(Component.text("ID は " + MIN_BATCH_KEY + " 文字以上で指定してください"
                    + "（先頭一致です。1〜2 文字だと別の一括送信を消しかねません）", NamedTextColor.RED));
            sender.sendMessage(Component.text("使い方: /" + label + " revoke-batch <ID> [--yes]"
                    + "（ID は /" + label + " batches で出る先頭8桁でよい）", NamedTextColor.RED));
            return;
        }
        boolean yes = Arrays.stream(args).anyMatch(arg -> arg.equalsIgnoreCase("--yes"));
        String who = sender instanceof Player player ? player.getName() : "コンソール";
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                List<MailStorage.BatchSummary> hits = service.storage().recentBatches(50).stream()
                        .filter(batch -> batch.batchId().toLowerCase(Locale.ROOT).startsWith(key))
                        .toList();
                if (hits.isEmpty()) {
                    sender.sendMessage(Component.text(args[1] + " で始まる一括送信がありません（/"
                            + label + " batches で確かめてください）", NamedTextColor.RED));
                    return;
                }
                if (hits.size() > 1) {
                    sender.sendMessage(Component.text(args[1] + " で始まるものが " + hits.size()
                            + " 件あります。もう少し長く指定してください", NamedTextColor.RED));
                    return;
                }
                MailStorage.BatchSummary batch = hits.get(0);
                if (batch.pending() == 0) {
                    sender.sendMessage(Component.text("「" + batch.subject()
                            + "」に未受け取りはありません（受け取り済み " + batch.claimed()
                            + " 件は取り消せません）", NamedTextColor.RED));
                    return;
                }
                if (!yes) {
                    sender.sendMessage(Component.text("「" + batch.subject() + "」("
                            + shortId(batch.batchId()) + ") の未受け取り " + batch.pending()
                            + " 件を取り消します。受け取り済み " + batch.claimed()
                            + " 件はそのままです", NamedTextColor.YELLOW));
                    sender.sendMessage(Component.text("実行する: /" + label + " revoke-batch "
                            + shortId(batch.batchId()) + " --yes", NamedTextColor.YELLOW));
                    return;
                }
                int count = service.revokeBatch(batch.batchId(), who);
                sender.sendMessage(Component.text(count
                        + " 件を取り消しました（受け取り済みのものはそのままです）", NamedTextColor.GREEN));
            } catch (Exception e) {
                sender.sendMessage(Component.text("取り消せませんでした: " + e.getMessage(),
                        NamedTextColor.RED));
            }
        });
    }

    private static String shortId(String batchId) {
        return batchId.length() <= 8 ? batchId : batchId.substring(0, 8);
    }

    private static String join(String[] args, int from) {
        return String.join(" ", Arrays.copyOfRange(args, from, args.length));
    }

    private boolean admin(CommandSender sender) {
        if (sender.hasPermission("mailbox.admin")) {
            return true;
        }
        deny(sender);
        return false;
    }

    private static void deny(CommandSender sender) {
        sender.sendMessage(Component.text("権限がありません", NamedTextColor.RED));
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        List<String> options = new ArrayList<>();
        if (args.length == 1 && sender.hasPermission("mailbox.admin")) {
            options.addAll(List.of("send", "sendall", "history", "list", "resend", "revoke",
                    "batches", "revoke-batch", "return-ah", "reload"));
            options.removeIf(option -> !option.startsWith(args[0].toLowerCase(Locale.ROOT)));
        }
        return options;
    }
}
