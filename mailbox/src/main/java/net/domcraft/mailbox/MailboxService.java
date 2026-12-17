package net.domcraft.mailbox;

import net.domcraft.mailbox.menu.AdminMenus;
import net.domcraft.mailbox.menu.BoxHolder;
import net.domcraft.mailbox.menu.ComposeHolder;
import net.domcraft.mailbox.menu.ListHolder;
import net.domcraft.mailbox.model.ComposeSession;
import net.domcraft.mailbox.model.TargetSpec;
import net.domcraft.mailbox.storage.PlanSessionSource;
import net.domcraft.mailbox.model.LockRule;
import net.domcraft.mailbox.model.Mail;
import net.domcraft.mailbox.storage.ItemCodec;
import net.domcraft.mailbox.storage.MailStorage;
import net.domcraft.mailbox.storage.StorageException;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 受け取りボックスの本体。
 *
 * <p>DB に触るのは非同期、画面と持ち物に触るのは同期。
 *
 * <p><b>二重取りを防ぐ考え方</b>: 開いている間はその受け取りに鍵をかけ、
 * 開いている間ずっと鍵を更新し続ける（{@link #startHeartbeat}）。
 * こうしておくと「サーバーが落ちて鍵が残ったまま」だけが鍵を奪える条件になる。
 */
public final class MailboxService {

    private final JavaPlugin plugin;
    private final MailStorage storage;
    private final MailClock clock;
    private final String serverName;
    private final LockRule lockRule;
    private final int defaultExpireDays;

    /** いま開いている箱。札 -> 受け取り id。鍵の更新に使う（1回の開封ごとに1つ）。 */
    private final Map<String, Long> openBoxes = new ConcurrentHashMap<>();
    /** 一覧でクリックしてから中身が開くまでの人。この間の同じ人のクリックは受け付けない。 */
    private final java.util.Set<UUID> opening = ConcurrentHashMap.newKeySet();
    /** 運営が組み立て中の1通（送信ボタンを押すまで送らない）。 */
    private final Map<UUID, ComposeSession> composing = new ConcurrentHashMap<>();
    /** 画面を移動している最中。閉じても「取消」扱いにしないための印。 */
    private final java.util.Set<UUID> navigating = ConcurrentHashMap.newKeySet();
    /** いま送信中の運営。1446 件の INSERT には数秒かかるので、その間の押し直しを通さない。 */
    private final java.util.Set<UUID> sending = ConcurrentHashMap.newKeySet();
    /** 件名 -> 直近に送り終えた時刻。同じ件名の続けざまの送信を1回止めるために覚えておく。 */
    private final Map<String, Instant> lastSent = new ConcurrentHashMap<>();
    /** 「それでも送る」の押し直し待ち。UUID -> 警告を出した時刻。 */
    private final Map<UUID, Instant> resendOk = new ConcurrentHashMap<>();

    /** 同じ件名をこの時間内に送ろうとしたら1度止める。 */
    private static final java.time.Duration DUPLICATE_WINDOW = java.time.Duration.ofMinutes(10);
    /** 警告を出してからこの時間内にもう一度押せば送る。 */
    private static final java.time.Duration CONFIRM_WINDOW = java.time.Duration.ofSeconds(60);

    private AdminMenus menus;
    private PlanSessionSource planSource;

    public MailboxService(JavaPlugin plugin, MailStorage storage, MailClock clock,
                          String serverName, LockRule lockRule, int defaultExpireDays) {
        this.plugin = plugin;
        this.storage = storage;
        this.clock = clock;
        this.serverName = serverName;
        this.lockRule = lockRule;
        this.defaultExpireDays = defaultExpireDays;
    }

    public void attach(AdminMenus menus, PlanSessionSource planSource) {
        this.menus = menus;
        this.planSource = planSource;
    }

    public MailClock clock() {
        return clock;
    }

    public ComposeSession compose(Player staff) {
        return composing.get(staff.getUniqueId());
    }

    public MailStorage storage() {
        return storage;
    }

    public int defaultExpireDays() {
        return defaultExpireDays;
    }

    /** 開いている間、鍵が古くならないように更新し続ける。 */
    public void startHeartbeat() {
        long period = 20L * 60L;
        Bukkit.getScheduler().runTaskTimerAsynchronously(plugin, () -> {
            for (Map.Entry<String, Long> entry : openBoxes.entrySet()) {
                try {
                    if (!storage.refreshLock(entry.getValue(), entry.getKey(), clock.now())
                            && openBoxes.containsKey(entry.getKey())) {
                        plugin.getLogger().warning("受け取り " + entry.getValue()
                                + " の鍵を更新できませんでした（鍵を失っています。閉じたときに上書きします）");
                    }
                } catch (StorageException e) {
                    plugin.getLogger().warning("鍵を更新できませんでした: " + e.getMessage());
                }
            }
        }, period, period);
    }

    // --- 受け取り側 ---------------------------------------------------------

    /** 自分（または他人）の未受け取り一覧を開く。 */
    public void openList(Player viewer, UUID target, String targetName, boolean takeAllowed) {
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            List<Mail> mails;
            try {
                mails = storage.pending(target);
            } catch (StorageException e) {
                plugin.getLogger().warning("一覧を読めませんでした: " + e.getMessage());
                say(viewer, "いま受け取りボックスを開けません", NamedTextColor.RED);
                return;
            }
            Bukkit.getScheduler().runTask(plugin, () -> showList(viewer, targetName, mails, takeAllowed));
        });
    }

    private void showList(Player viewer, String targetName, List<Mail> mails, boolean takeAllowed) {
        if (mails.isEmpty()) {
            say(viewer, takeAllowed ? "受け取っていないものはありません"
                    : targetName + " の未受け取りはありません", NamedTextColor.GRAY);
            return;
        }
        int size = Math.min(54, ((mails.size() + 8) / 9) * 9);
        ListHolder holder = new ListHolder(takeAllowed);
        Inventory inventory = Bukkit.createInventory(holder, Math.max(9, size),
                Component.text(takeAllowed ? "受け取りボックス" : targetName + " の受け取り"));
        holder.attach(inventory);

        for (int i = 0; i < mails.size() && i < inventory.getSize(); i++) {
            Mail mail = mails.get(i);
            ItemStack[] contents = ItemCodec.decode(mail.items());
            ItemStack icon = new ItemStack(Material.CHEST);
            ItemMeta meta = icon.getItemMeta();
            if (meta != null) {
                meta.displayName(Component.text(mail.subject(), NamedTextColor.YELLOW));
                List<Component> lore = new ArrayList<>();
                lore.add(Component.text("差出人: " + mail.senderName(), NamedTextColor.GRAY));
                lore.add(Component.text("送信: " + clock.format(mail.createdAt()), NamedTextColor.GRAY));
                lore.add(Component.text(expiryLine(mail.expiresAt()), NamedTextColor.GRAY));
                lore.add(Component.text("中身: " + ItemCodec.countItems(contents) + " 個", NamedTextColor.GRAY));
                lore.add(Component.text(takeAllowed ? "クリックで開く" : "（閲覧のみ）", NamedTextColor.AQUA));
                meta.lore(lore);
                icon.setItemMeta(meta);
            }
            inventory.setItem(i, icon);
            holder.put(i, mail.id());
        }
        viewer.openInventory(inventory);
    }

    private String expiryLine(Instant expiresAt) {
        if (expiresAt == null) {
            return "期限: 無期限";
        }
        return "期限: " + clock.format(expiresAt) + "（あと " + clock.remainingDays(expiresAt) + " 日）";
    }

    /**
     * 一覧のクリックから1件を開く。
     *
     * <p>クリックした時点で一覧を閉じ、開く処理が終わるまで同じ人のクリックは受け付けない
     * （1.2.1 は一覧が開いたままで、続けてクリックすると同じ受け取りが2回開いた）。
     *
     * @return 受け付けたら true（開く処理の途中なら false）
     */
    public boolean openFromList(Player viewer, long mailId, boolean takeAllowed) {
        if (!opening.add(viewer.getUniqueId())) {
            return false;
        }
        // クリックのイベント中に画面を閉じない（Paper の注意）。次の tick で閉じる
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (viewer.getOpenInventory().getTopInventory().getHolder(false) instanceof ListHolder) {
                viewer.closeInventory();
            }
        });
        say(viewer, "開いています…", NamedTextColor.GRAY);
        openBox(viewer, mailId, takeAllowed);
        return true;
    }

    /** 開く処理の途中か（{@link #openFromList} から {@link #openBox} の終わりまで）。 */
    public boolean isOpening(Player viewer) {
        return opening.contains(viewer.getUniqueId());
    }

    /**
     * 1件を開く。鍵を取れたときだけ開く。
     *
     * <p>鍵は「サーバー名」ではなく、この1回の開封ごとの札で取る。同じ台で同じ受け取りを
     * もう一度開こうとしても、開いている最中なら取れない。
     */
    private void openBox(Player viewer, long mailId, boolean takeAllowed) {
        UUID viewerId = viewer.getUniqueId();
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            boolean handedOff = false;
            try {
                if (!takeAllowed) {
                    var found = storage.findById(mailId);
                    if (found.isPresent()) {
                        handedOff = true;
                        Bukkit.getScheduler().runTask(plugin, () -> {
                            try {
                                if (viewer.isOnline()) {
                                    showBox(viewer, found.get(), false, null);
                                }
                            } finally {
                                opening.remove(viewerId);
                            }
                        });
                    }
                    return;
                }
                String token = LockRule.newToken(serverName);
                var locked = storage.lock(mailId, token, clock.now(), lockRule);
                if (locked.isEmpty()) {
                    say(viewer, "この受け取りはいま開いています（別のサーバーか、開いている途中）。"
                            + "少しあとでもう一度どうぞ", NamedTextColor.RED);
                    return;
                }
                Mail mail = locked.get();
                if (clock.isExpired(mail.expiresAt())) {
                    storage.unlock(mailId, token);
                    say(viewer, "この受け取りは期限切れです", NamedTextColor.RED);
                    return;
                }
                // ここから先は画面を開く側で鍵を管理する。鍵の更新は開く前から始めておく
                openBoxes.put(token, mailId);
                handedOff = true;
                Bukkit.getScheduler().runTask(plugin, () -> {
                    boolean shown = false;
                    try {
                        if (viewer.isOnline()) {
                            showBox(viewer, mail, true, token);
                            shown = viewer.getOpenInventory().getTopInventory().getHolder(false) instanceof BoxHolder holder
                                    && token.equals(holder.lockToken());
                        }
                    } finally {
                        opening.remove(viewerId);
                        if (!shown) {
                            // 退出した・別のプラグインが開くのを止めた。何も取り出していないので鍵だけ外す
                            releaseUnopened(mailId, token);
                        }
                    }
                });
            } catch (StorageException e) {
                plugin.getLogger().warning("受け取りを開けませんでした: " + e.getMessage());
                say(viewer, "いま開けません。少しあとでもう一度どうぞ", NamedTextColor.RED);
            } finally {
                if (!handedOff) {
                    opening.remove(viewerId);
                }
            }
        });
    }

    private void releaseUnopened(long mailId, String token) {
        openBoxes.remove(token);
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                storage.unlock(mailId, token);
            } catch (StorageException e) {
                plugin.getLogger().warning("鍵を外せませんでした（受け取り " + mailId + "）: " + e.getMessage());
            }
        });
    }

    private void showBox(Player viewer, Mail mail, boolean takeAllowed, String token) {
        BoxHolder holder = new BoxHolder(mail.id(), takeAllowed, token);
        Inventory inventory = Bukkit.createInventory(holder, ItemCodec.SIZE,
                Component.text(mail.subject()));
        holder.attach(inventory);
        inventory.setContents(ItemCodec.decode(mail.items()));
        viewer.openInventory(inventory);
    }

    /** 閉じたときに残りを書き戻す。1つの画面につき1回だけ。 */
    public void closeBox(Player viewer, BoxHolder holder, ItemStack[] contents) {
        if (!holder.takeAllowed() || holder.lockToken() == null || !holder.finish()) {
            return;
        }
        long mailId = holder.mailId();
        String token = holder.lockToken();
        openBoxes.remove(token);
        byte[] items = ItemCodec.encode(contents);
        boolean empty = ItemCodec.isEmpty(contents);
        String name = viewer.getName();
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            if (writeBack(mailId, token, items, empty, name)) {
                if (empty) {
                    say(viewer, "受け取りを完了しました", NamedTextColor.GREEN);
                }
            }
        });
    }

    /**
     * 書き戻しの本体（DB を触るので非同期か、停止時だけ同期で呼ぶ）。
     *
     * @return 書き戻し（または強制上書き）ができたら true
     */
    private boolean writeBack(long mailId, String token, byte[] items, boolean empty, String viewerName) {
        try {
            if (storage.writeBackAndUnlock(mailId, items, empty, token, clock.now())) {
                return true;
            }
            // 鍵を失っていた。放っておくと「取ったのに DB には満杯のまま」で二重取りになるので、
            // こちらの内容で上書きし、痕跡をログに残す
            plugin.getLogger().severe("受け取り " + mailId + " の鍵を失っていました。"
                    + viewerName + " が持ち帰った分で上書きします");
            int count = storage.forceWriteBack(mailId, items, empty, clock.now());
            if (count == 0) {
                plugin.getLogger().severe("受け取り " + mailId + " を上書きできませんでした（0 件）。"
                        + viewerName + " が持ち帰った分が DB に反映されていません。運営で確認してください");
                return false;
            }
            plugin.getLogger().severe("受け取り " + mailId + " を " + viewerName + " が持ち帰った分で上書きしました（"
                    + (empty ? "受け取り済み" : "残りあり") + "）");
            return true;
        } catch (StorageException e) {
            plugin.getLogger().severe("中身を書き戻せませんでした（受け取り " + mailId + "、" + viewerName + "）: "
                    + e.getMessage());
            return false;
        }
    }

    /**
     * 停止時（onDisable）に、開いている箱をその場で書き戻して閉じる。
     * 停止中は非同期の処理を予約できないので、ここだけ同期で DB に書く。
     */
    public void flushOpenBoxes() {
        for (Player player : Bukkit.getOnlinePlayers()) {
            Inventory top = player.getOpenInventory().getTopInventory();
            if (!(top.getHolder(false) instanceof BoxHolder holder) || !holder.takeAllowed()
                    || holder.lockToken() == null || !holder.finish()) {
                continue;
            }
            openBoxes.remove(holder.lockToken());
            ItemStack[] contents = top.getContents();
            writeBack(holder.mailId(), holder.lockToken(), ItemCodec.encode(contents),
                    ItemCodec.isEmpty(contents), player.getName());
            player.closeInventory();
        }
    }

    // --- 送る側 -------------------------------------------------------------

    /** 中身を置いてもらう画面を開く。閉じた時点で送信する。 */
    public void startCompose(Player sender, List<ComposeHolder.Target> targets, String subject, int expireDays) {
        ComposeHolder.Ref ref = new ComposeHolder.Ref();
        ComposeHolder holder = new ComposeHolder(targets, subject, expireDays,
                targets.size() > 1 ? UUID.randomUUID().toString() : null, ref);
        Inventory inventory = Bukkit.createInventory(holder, ItemCodec.SIZE,
                Component.text("補填を入れて閉じる: " + subject));
        ref.attach(inventory);
        sender.openInventory(inventory);
        say(sender, "アイテムを入れて閉じると送信します（空のまま閉じると中止）", NamedTextColor.GRAY);
    }

    /** 作成画面を閉じたとき。 */
    public void finishCompose(Player sender, ComposeHolder holder, ItemStack[] contents) {
        if (ItemCodec.isEmpty(contents)) {
            say(sender, "空だったので送信しませんでした", NamedTextColor.GRAY);
            return;
        }
        byte[] items = ItemCodec.encode(contents);
        Instant now = clock.now();
        Instant expiresAt = clock.expiresAt(holder.expireDays());
        List<ComposeHolder.Target> targets = holder.targets();

        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            int sent = 0;
            for (ComposeHolder.Target target : targets) {
                Mail mail = Mail.create(target.uuid(), target.name(), sender.getName(),
                        holder.subject(), items, now, expiresAt, holder.batchId());
                try {
                    storage.insert(mail);
                    sent++;
                } catch (StorageException e) {
                    plugin.getLogger().severe("送信できませんでした（宛先 " + target.name() + "）: " + e.getMessage());
                }
            }
            int total = sent;
            plugin.getLogger().info("[受け取りボックス] " + sender.getName() + " が「" + holder.subject()
                    + "」を " + total + " 人へ送信（期限: " + (expiresAt == null ? "無期限" : clock.format(expiresAt)) + "）");
            if (total == 0) {
                Bukkit.getScheduler().runTask(plugin, () -> {
                    say(sender, "送信できませんでした。アイテムは返します", NamedTextColor.RED);
                    giveBack(sender, contents);
                });
                return;
            }
            say(sender, "「" + holder.subject() + "」を " + total + " 人へ送りました", NamedTextColor.GREEN);
        });
    }

    /** 非同期のところから返すとき用。インベントリはメインスレッドでしか触れない。 */
    private void giveBackLater(Player sender, ComposeSession session) {
        Bukkit.getScheduler().runTask(plugin, () -> giveBack(sender, session.contents()));
    }

    private void giveBack(Player sender, ItemStack[] contents) {
        for (ItemStack item : contents) {
            if (item == null || item.getType().isAir()) {
                continue;
            }
            sender.getInventory().addItem(item).values()
                    .forEach(left -> sender.getWorld().dropItemNaturally(sender.getLocation(), left));
        }
    }

    // --- 通知 ---------------------------------------------------------------

    public void notifyPending(Player player, java.util.function.BiConsumer<Integer, List<String>> callback) {
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                List<Mail> mails = storage.pending(player.getUniqueId());
                if (mails.isEmpty()) {
                    return;
                }
                List<String> subjects = new ArrayList<>();
                for (Mail mail : mails) {
                    if (subjects.size() >= 3) {
                        break;
                    }
                    subjects.add(mail.subject());
                }
                int count = mails.size();
                Bukkit.getScheduler().runTask(plugin, () -> callback.accept(count, subjects));
            } catch (StorageException e) {
                plugin.getLogger().warning("未受け取りを数えられませんでした: " + e.getMessage());
            }
        });
    }


    // --- 組み立て（運営） ---------------------------------------------------

    /** 組み立てを始める（または続きを開く）。 */
    public void openCompose(Player staff) {
        ComposeSession session = composing.computeIfAbsent(staff.getUniqueId(),
                id -> new ComposeSession(id, defaultExpireDays));
        openMain(staff, session);
    }

    public void openMain(Player staff, ComposeSession session) {
        countTargets(session, count -> navigate(staff, menus.main(session, count)));
    }

    public void openContents(Player staff, ComposeSession session) {
        navigate(staff, menus.contents(session));
    }

    public void openTarget(Player staff, ComposeSession session) {
        countTargets(session, count -> navigate(staff, menus.target(session, count)));
    }

    public void openConfirm(Player staff, ComposeSession session) {
        countTargets(session, count -> navigate(staff, menus.confirm(session, count)));
    }

    public void openHistory(Player staff) {
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                List<Mail> mails = storage.recent(50);
                Bukkit.getScheduler().runTask(plugin, () -> navigate(staff, menus.history(mails)));
            } catch (StorageException e) {
                say(staff, "履歴を読めませんでした: " + e.getMessage(), NamedTextColor.RED);
            }
        });
    }

    /** 画面を移すときは「閉じた」扱いにしない。 */
    private void navigate(Player staff, org.bukkit.inventory.Inventory inventory) {
        navigating.add(staff.getUniqueId());
        staff.openInventory(inventory);
        Bukkit.getScheduler().runTask(plugin, () -> navigating.remove(staff.getUniqueId()));
    }

    public boolean isNavigating(Player staff) {
        return navigating.contains(staff.getUniqueId());
    }

    /** 中身画面を閉じたとき。**送らない。**中身を覚えてメイン画面へ戻す。 */
    public void saveContents(Player staff, ComposeSession session, ItemStack[] contents) {
        session.contents(contents);
        Bukkit.getScheduler().runTask(plugin, () -> openMain(staff, session));
    }

    /** 取消（または組み立て画面を閉じた）。中身は手元へ返す。 */
    public void cancelCompose(Player staff) {
        ComposeSession session = composing.remove(staff.getUniqueId());
        if (session == null) {
            return;
        }
        if (session.hasContents()) {
            giveBack(staff, session.contents());
            say(staff, "組み立てをやめました（中身は返しました）", NamedTextColor.GRAY);
        }
    }

    /** 宛先が何人になるかを数える（画面に出す用）。 */
    public void countTargets(ComposeSession session, java.util.function.Consumer<Integer> callback) {
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            int count;
            try {
                count = resolveTargets(session).size();
            } catch (StorageException e) {
                plugin.getLogger().warning("宛先を数えられませんでした: " + e.getMessage());
                count = 0;
            }
            int found = count;
            Bukkit.getScheduler().runTask(plugin, () -> callback.accept(found));
        });
    }

    /**
     * 宛先を実際の一覧へ展開する。
     *
     * <p>期間指定は**自前の記録と Plan の履歴の和集合**。同じ人が両方に出ても1通しか送らない。
     */
    public List<ComposeHolder.Target> resolveTargets(ComposeSession session) throws StorageException {
        TargetSpec spec = session.target();
        java.util.LinkedHashMap<UUID, ComposeHolder.Target> found = new java.util.LinkedHashMap<>();
        switch (spec.kind()) {
            case INDIVIDUAL -> {
                for (String name : spec.names()) {
                    org.bukkit.OfflinePlayer target = Bukkit.getOfflinePlayerIfCached(name);
                    if (target != null) {
                        found.put(target.getUniqueId(), new ComposeHolder.Target(target.getUniqueId(),
                                target.getName() == null ? name : target.getName()));
                    }
                }
            }
            case ALL -> {
                // 「これまでにログインした全員」。3つの情報源を足し合わせる。
                // 1つでも欠けると取りこぼすので、使えるものは全部使う
                for (MailStorage.PlayerRef ref : storage.playersSeenSince(null)) {
                    found.put(ref.uuid(), new ComposeHolder.Target(ref.uuid(), ref.name()));
                }
                List<MailStorage.PlayerRef> fromPlan = planSource == null ? null : planSource.allPlayers();
                if (fromPlan != null) {
                    for (MailStorage.PlayerRef ref : fromPlan) {
                        found.putIfAbsent(ref.uuid(), new ComposeHolder.Target(ref.uuid(), ref.name()));
                    }
                }
                // このサーバーが覚えている人（playerdata / usercache）
                for (org.bukkit.OfflinePlayer offline : Bukkit.getOfflinePlayers()) {
                    if (offline.getName() == null) {
                        continue;
                    }
                    found.putIfAbsent(offline.getUniqueId(),
                            new ComposeHolder.Target(offline.getUniqueId(), offline.getName()));
                }
            }
            case ONLINE -> {
                for (Player online : Bukkit.getOnlinePlayers()) {
                    found.put(online.getUniqueId(),
                            new ComposeHolder.Target(online.getUniqueId(), online.getName()));
                }
            }
            case PERIOD -> {
                if (spec.from() == null || spec.to() == null) {
                    return List.of();
                }
                for (MailStorage.PlayerRef ref : storage.playersInPeriod(spec.from(), spec.to())) {
                    found.put(ref.uuid(), new ComposeHolder.Target(ref.uuid(), ref.name()));
                }
                List<MailStorage.PlayerRef> fromPlan =
                        planSource == null ? null : planSource.playersInPeriod(spec.from(), spec.to());
                if (fromPlan != null) {
                    for (MailStorage.PlayerRef ref : fromPlan) {
                        found.putIfAbsent(ref.uuid(), new ComposeHolder.Target(ref.uuid(), ref.name()));
                    }
                }
            }
        }
        return new ArrayList<>(found.values());
    }

    /** 送信ボタンが押されたとき。 */
    public void send(Player staff, ComposeSession session) {
        String problem = session.problem();
        if (problem != null) {
            say(staff, problem, NamedTextColor.RED);
            return;
        }
        Instant now = clock.now();

        // 同じ件名を続けざまに送ろうとしていたら、1度だけ止める。
        // 組み立てはまだ手放していないので、本当に送りたければもう一度「送信」を押せばよい。
        Instant sentBefore = lastSent.get(session.subject());
        Instant warnedAt = resendOk.get(staff.getUniqueId());
        boolean confirmed = warnedAt != null && warnedAt.isAfter(now.minus(CONFIRM_WINDOW));
        if (!confirmed && sentBefore != null && sentBefore.isAfter(now.minus(DUPLICATE_WINDOW))) {
            resendOk.put(staff.getUniqueId(), now);
            long minutes = java.time.Duration.between(sentBefore, now).toMinutes();
            staff.sendMessage(Component.text("「" + session.subject() + "」は "
                    + (minutes <= 0 ? "たった今" : minutes + " 分前")
                    + "にも送られています。二重配布かもしれません", NamedTextColor.YELLOW));
            staff.sendMessage(Component.text("送ったぶんを消すなら /mailbox batches"
                    + " → /mailbox revoke-batch <ID> --yes", NamedTextColor.GRAY));
            staff.sendMessage(Component.text("それでも送るなら、もう一度「送信」を押してください",
                    NamedTextColor.GRAY));
            return;
        }
        resendOk.remove(staff.getUniqueId());

        // 送っている最中の押し直しを通さない。1446 件の INSERT には数秒かかる
        if (!sending.add(staff.getUniqueId())) {
            say(staff, "送信中です。終わるまで待ってください", NamedTextColor.RED);
            return;
        }
        // 送信中に /mailbox で画面を開き直して押し直せないよう、組み立てはここで手放す
        composing.remove(staff.getUniqueId());
        staff.closeInventory();

        byte[] items = ItemCodec.encode(session.contents());
        Instant expiresAt = clock.expiresAt(session.expireDays());

        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
          try {
            List<ComposeHolder.Target> targets;
            try {
                targets = resolveTargets(session);
            } catch (StorageException e) {
                // 組み立ては上で手放している。ここで返さないと入れたものが丸ごと消える
                say(staff, "宛先を出せませんでした: " + e.getMessage(), NamedTextColor.RED);
                giveBackLater(staff, session);
                return;
            }
            if (targets.isEmpty()) {
                say(staff, "宛先が0人です。中身は返します", NamedTextColor.RED);
                giveBackLater(staff, session);
                return;
            }
            String batchId = targets.size() > 1 ? UUID.randomUUID().toString() : null;
            List<Mail> batch = new ArrayList<>();
            for (ComposeHolder.Target target : targets) {
                batch.add(Mail.create(target.uuid(), target.name(), staff.getName(),
                        session.subject(), items, now, expiresAt, batchId));
            }
            // insertAll はトランザクションになっている（失敗したら1通も入らない）。
            // だから sent == 0 のときだけ手元へ返せばよく、部分的に入ったぶんと二重にならない
            int sent;
            try {
                sent = storage.insertAll(batch);
            } catch (StorageException e) {
                plugin.getLogger().severe("送信できませんでした（1通も入っていません）: " + e.getMessage());
                sent = 0;
            }
            plugin.getLogger().info("[受け取りボックス] " + staff.getName() + " が「" + session.subject()
                    + "」を " + sent + "/" + targets.size() + " 人へ送信（期限: "
                    + (expiresAt == null ? "無期限" : clock.format(expiresAt)) + "）");
            int total = sent;
            if (total > 0) {
                // 古いものは覚えておく意味がないので、ここで捨てる（際限なく増やさない）
                lastSent.values().removeIf(at -> at.isBefore(now.minus(DUPLICATE_WINDOW)));
                lastSent.put(session.subject(), now);
            }
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (total == 0) {
                    say(staff, "送信できませんでした。中身は返します", NamedTextColor.RED);
                    giveBack(staff, session.contents());
                } else {
                    staff.sendMessage(Component.text("「" + session.subject() + "」を " + total
                            + " 人へ送りました", NamedTextColor.GREEN));
                }
            });
          } finally {
            sending.remove(staff.getUniqueId());
          }
        });
    }

    /**
     * 一括送信ぶんをまとめて取り消す。**コンソールからも使えるように、ここは Player を要求しない。**
     * 取り消せるのは未受け取りだけで、受け取り済みには触れない。
     *
     * @return 取り消した件数
     */
    public int revokeBatch(String batchId, String who) throws StorageException {
        int count = storage.revokeBatch(batchId, clock.now(), lockRule);
        plugin.getLogger().info("[受け取りボックス] " + who + " が一括送信 " + batchId
                + " を " + count + " 件取り消しました");
        return count;
    }

    /** 取り消しの確認画面を開く。 */
    public void askRevoke(Player staff, long mailId, boolean wholeBatchRequested) {
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                var found = storage.findById(mailId);
                if (found.isEmpty()) {
                    say(staff, "ID " + mailId + " が見つかりません", NamedTextColor.RED);
                    return;
                }
                Mail mail = found.get();
                // 一括指定でも、そもそも一括送信でなければ1件扱い
                boolean wholeBatch = wholeBatchRequested && mail.batchId() != null;
                if (!wholeBatch && mail.status() != net.domcraft.mailbox.model.MailStatus.PENDING) {
                    say(staff, "未受け取りのものだけ取り消せます（いまの状態: " + mail.status() + "）",
                            NamedTextColor.RED);
                    return;
                }
                int count = wholeBatch ? storage.countPendingInBatch(mail.batchId()) : 1;
                if (count == 0) {
                    say(staff, "取り消せるもの（未受け取り）がありません", NamedTextColor.RED);
                    return;
                }
                var payload = new net.domcraft.mailbox.menu.AdminHolder.Revoke(mail.id(),
                        wholeBatch ? mail.batchId() : null, count, mail.subject());
                Bukkit.getScheduler().runTask(plugin, () -> navigate(staff, menus.revokeConfirm(payload)));
            } catch (StorageException e) {
                say(staff, "取り消しの確認を出せませんでした: " + e.getMessage(), NamedTextColor.RED);
            }
        });
    }

    /** 確認画面で「取り消す」を押したとき。 */
    public void revoke(Player staff, net.domcraft.mailbox.menu.AdminHolder.Revoke revoke) {
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                int count = revoke.batchId() == null
                        ? storage.revoke(revoke.mailId(), clock.now(), lockRule)
                        : storage.revokeBatch(revoke.batchId(), clock.now(), lockRule);
                plugin.getLogger().info("[受け取りボックス] " + staff.getName() + " が「" + revoke.subject()
                        + "」を " + count + " 件取り消しました"
                        + (revoke.batchId() == null ? "（ID " + revoke.mailId() + "）" : "（一括送信ぶん）"));
                if (count == 0) {
                    say(staff, "取り消せるものがありませんでした（受け取り済み、または誰かが開いています）",
                            NamedTextColor.RED);
                } else {
                    say(staff, count + " 件を取り消しました（受け取り済みのものはそのままです）",
                            NamedTextColor.GREEN);
                }
                Bukkit.getScheduler().runTask(plugin, () -> openHistory(staff));
            } catch (StorageException e) {
                say(staff, "取り消せませんでした: " + e.getMessage(), NamedTextColor.RED);
            }
        });
    }

    /** 履歴から同じ内容を送り直す。 */
    public void resend(Player staff, long mailId) {
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                var found = storage.findById(mailId);
                if (found.isEmpty()) {
                    say(staff, "ID " + mailId + " が見つかりません", NamedTextColor.RED);
                    return;
                }
                Mail old = found.get();
                long newId = storage.insert(Mail.create(old.recipientUuid(), old.recipientName(),
                        staff.getName(), old.subject(), old.items(), clock.now(),
                        clock.expiresAt(defaultExpireDays), old.batchId()));
                plugin.getLogger().info("[受け取りボックス] " + staff.getName() + " が ID " + mailId
                        + " を再送（新しい ID " + newId + " / 宛先 " + old.recipientName() + "）");
                say(staff, old.recipientName() + " へ再送しました（新しい ID " + newId + "）", NamedTextColor.GREEN);
            } catch (StorageException e) {
                say(staff, "再送できませんでした: " + e.getMessage(), NamedTextColor.RED);
            }
        });
    }

    private void say(Player player, String message, NamedTextColor color) {
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (player.isOnline()) {
                player.sendMessage(Component.text(message, color));
            }
        });
    }

    /** 宛先をまとめて作る（sendall）。 */
    public List<ComposeHolder.Target> targetsSeenSince(Instant since) throws StorageException {
        List<ComposeHolder.Target> targets = new ArrayList<>();
        for (MailStorage.PlayerRef ref : storage.playersSeenSince(since)) {
            targets.add(new ComposeHolder.Target(ref.uuid(), ref.name()));
        }
        return targets;
    }

    public Map<String, Long> openBoxes() {
        return new HashMap<>(openBoxes);
    }
}
