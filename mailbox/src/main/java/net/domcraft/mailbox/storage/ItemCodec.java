package net.domcraft.mailbox.storage;

import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;

/**
 * 54 スロットぶんのアイテムと byte[] の変換。
 *
 * <p>Paper の {@code ItemStack.serializeItemsAsBytes} を使う。エンチャントや NBT が付いていても
 * そのまま保存でき、Minecraft の版が上がってもデータ修復が効く。
 * 自前で YAML へ潰すと、版が変わったときに壊れる。
 */
public final class ItemCodec {

    public static final int SIZE = 54;

    /** 空きスロットは null で来るので、直列化の前に AIR へ揃える。 */
    public static byte[] encode(ItemStack[] contents) {
        ItemStack[] normalized = new ItemStack[SIZE];
        for (int i = 0; i < SIZE; i++) {
            ItemStack item = i < contents.length ? contents[i] : null;
            normalized[i] = item == null ? new ItemStack(Material.AIR) : item.clone();
        }
        return ItemStack.serializeItemsAsBytes(normalized);
    }

    public static ItemStack[] decode(byte[] data) {
        ItemStack[] contents = new ItemStack[SIZE];
        if (data == null || data.length == 0) {
            return contents;
        }
        ItemStack[] stored = ItemStack.deserializeItemsFromBytes(data);
        for (int i = 0; i < SIZE && i < stored.length; i++) {
            ItemStack item = stored[i];
            contents[i] = item == null || item.getType().isAir() ? null : item;
        }
        return contents;
    }

    /** 中身が空か（＝受け取り済みにしてよいか）。 */
    public static boolean isEmpty(ItemStack[] contents) {
        for (ItemStack item : contents) {
            if (item != null && !item.getType().isAir()) {
                return false;
            }
        }
        return true;
    }

    /** 一覧に出す「入っている個数」。 */
    public static int countItems(ItemStack[] contents) {
        int total = 0;
        for (ItemStack item : contents) {
            if (item != null && !item.getType().isAir()) {
                total += item.getAmount();
            }
        }
        return total;
    }

    private ItemCodec() {
    }
}
