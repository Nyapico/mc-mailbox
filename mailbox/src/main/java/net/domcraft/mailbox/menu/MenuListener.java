package net.domcraft.mailbox.menu;

import net.domcraft.mailbox.MailboxService;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;

/** すべての画面（一覧・箱・運営の組み立て）の操作をさばく。 */
public final class MenuListener implements Listener {

    private final MailboxService service;
    private final AdminClicks admin;

    public MenuListener(MailboxService service, AdminClicks admin) {
        this.service = service;
        this.admin = admin;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onClick(InventoryClickEvent event) {
        Inventory top = event.getView().getTopInventory();
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }

        if (top.getHolder(false) instanceof ListHolder holder) {
            // 一覧はボタンなので、何をしても持ち物は動かさない
            event.setCancelled(true);
            if (event.getClickedInventory() != top) {
                return;
            }
            Long mailId = holder.mailAt(event.getSlot());
            if (mailId != null) {
                // 一覧を閉じてから開く。開く処理の途中のクリック（ダブルクリック等）は受け付けない
                service.openFromList(player, mailId, holder.takeAllowed());
            }
            return;
        }

        if (top.getHolder(false) instanceof AdminHolder holder) {
            if (holder.screen() == AdminScreen.CONTENTS) {
                // 中身の編集画面。運営の作業机なので自由に触らせる
                return;
            }
            // ボタンの画面。持ち物は動かさない
            event.setCancelled(true);
            if (event.getClickedInventory() != top) {
                return;
            }
            switch (holder.screen()) {
                case MAIN -> admin.onMain(player, holder.session(), event.getSlot());
                case TARGET -> admin.onTarget(player, holder.session(), event.getSlot());
                case CONFIRM -> admin.onConfirm(player, holder.session(), event.getSlot());
                case HISTORY -> admin.onHistory(player, holder, event.getSlot(),
                        event.getClick().isRightClick(), event.getClick().isShiftClick());
                case REVOKE_CONFIRM -> admin.onRevokeConfirm(player, holder, event.getSlot());
                default -> {
                    // CONTENTS は上で返している
                }
            }
            return;
        }

        if (top.getHolder(false) instanceof BoxHolder holder) {
            if (!holder.takeAllowed()) {
                // 運営が他人の箱を覗いているとき。触らせない
                event.setCancelled(true);
                return;
            }
            boolean clickedBox = event.getClickedInventory() == top;
            if (MenuGuard.shouldCancel(clickedBox, event.getAction(), event.getClick())) {
                event.setCancelled(true);
                if (!clickedBox || event.getClick().isShiftClick()) {
                    player.sendMessage(Component.text("受け取りボックスには入れられません", NamedTextColor.RED));
                }
            }
        }
        // 作成画面（ComposeHolder）は運営の作業机なので触らない
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDrag(InventoryDragEvent event) {
        Inventory top = event.getView().getTopInventory();
        if (top.getHolder(false) instanceof ListHolder) {
            event.setCancelled(true);
            return;
        }
        if (top.getHolder(false) instanceof AdminHolder holder && holder.screen() != AdminScreen.CONTENTS) {
            event.setCancelled(true);
            return;
        }
        if (top.getHolder(false) instanceof BoxHolder holder) {
            if (!holder.takeAllowed()
                    || MenuGuard.shouldCancelDrag(event.getRawSlots(), top.getSize())) {
                event.setCancelled(true);
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onClose(InventoryCloseEvent event) {
        Inventory top = event.getInventory();
        if (!(event.getPlayer() instanceof Player player)) {
            return;
        }
        if (top.getHolder(false) instanceof BoxHolder holder && holder.takeAllowed()) {
            service.closeBox(player, holder, top.getContents());
            return;
        }
        if (top.getHolder(false) instanceof AdminHolder holder) {
            switch (holder.screen()) {
                // **閉じても送らない。**中身を覚えてメイン画面へ戻すだけ
                case CONTENTS -> service.saveContents(player, holder.session(), top.getContents());
                case MAIN -> {
                    // ボタンで移動した場合は取消にしない
                    if (!service.isNavigating(player)) {
                        service.cancelCompose(player);
                    }
                }
                default -> {
                    // TARGET / CONFIRM / HISTORY は閉じても何もしない
                }
            }
        }
    }
}
