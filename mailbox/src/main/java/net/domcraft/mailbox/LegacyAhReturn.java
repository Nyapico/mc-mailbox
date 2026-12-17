package net.domcraft.mailbox;

import net.domcraft.mailbox.model.Mail;
import net.domcraft.mailbox.storage.ItemCodec;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.io.BukkitObjectInputStream;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 旧 AuctionHouse の {@code notes.json} に残った出品を、持ち主の受け取りボックスへ返す。
 *
 * <p>新 AH（domauction）へ取り込めなかったぶんの受け皿。旧プラグインは価格に上限が無く、
 * 1e28〜1e80 円という出品が残っていて、これは新 AH の列（DECIMAL(20,2)）に入らない。
 * 中身のアイテムに罪は無いので、出品者へ返す。
 *
 * <p>同じ人の出品はまとめて1通にする（54 スロットを超えたら次の通へ）。
 * {@code itemData} は Bukkit 直列化の Base64 なので、**復元には動いているサーバーが要る**。
 */
public final class LegacyAhReturn {

    private final JavaPlugin plugin;
    private final MailboxService service;

    public LegacyAhReturn(JavaPlugin plugin, MailboxService service) {
        this.plugin = plugin;
        this.service = service;
    }

    /** 1人ぶんの返却。 */
    public record Result(int mails, int items, int recipients, int failed) {}

    /**
     * @param file      notes.json 形式のファイル
     * @param subject   件名
     * @param senderName 差出人として残す名前
     */
    public Result run(File file, String subject, String senderName) throws Exception {
        String json = Files.readString(file.toPath(), StandardCharsets.UTF_8);
        // Bukkit に同梱の snakeyaml で読む（JSON は YAML の部分集合）
        Object loaded = new org.yaml.snakeyaml.Yaml().load(json);
        if (!(loaded instanceof List<?> entries)) {
            throw new IllegalArgumentException(file.getName() + " の形が違います（配列ではありません）");
        }

        // 出品者ごとにまとめる。名前は最後に見たものを使う
        Map<UUID, List<ItemStack>> byOwner = new LinkedHashMap<>();
        Map<UUID, String> names = new LinkedHashMap<>();
        int failed = 0;
        for (Object element : entries) {
            if (!(element instanceof Map<?, ?> note)) {
                failed++;
                continue;
            }
            try {
                UUID owner = UUID.fromString(String.valueOf(note.get("playerUUID")));
                ItemStack item = decodeLegacyItem(String.valueOf(note.get("itemData")));
                if (item == null) {
                    failed++;
                    continue;
                }
                byOwner.computeIfAbsent(owner, k -> new ArrayList<>()).add(item);
                names.put(owner, String.valueOf(note.get("playerName")));
            } catch (Exception e) {
                failed++;
                Throwable cause = e.getCause() == null ? e : e.getCause();
                plugin.getLogger().warning("[受け取りボックス] 返せなかった出品があります: " + cause);
            }
        }

        Instant now = service.clock().now();
        Instant expiresAt = service.clock().expiresAt(service.defaultExpireDays());
        String batchId = "ah-return-" + now.toEpochMilli();
        int mails = 0;
        int items = 0;
        for (Map.Entry<UUID, List<ItemStack>> entry : byOwner.entrySet()) {
            List<ItemStack> all = entry.getValue();
            for (int from = 0; from < all.size(); from += ItemCodec.SIZE) {
                List<ItemStack> part = all.subList(from, Math.min(from + ItemCodec.SIZE, all.size()));
                ItemStack[] contents = new ItemStack[ItemCodec.SIZE];
                for (int i = 0; i < part.size(); i++) {
                    contents[i] = part.get(i);
                }
                long id = service.storage().insert(Mail.create(entry.getKey(), names.get(entry.getKey()),
                        senderName, subject, ItemCodec.encode(contents), now, expiresAt, batchId));
                plugin.getLogger().info("[受け取りボックス] " + names.get(entry.getKey()) + " へ "
                        + part.size() + " 個を返却（ID " + id + "）");
                mails++;
                items += part.size();
            }
        }
        return new Result(mails, items, byOwner.size(), failed);
    }

    /** 旧形式のアイテム（Base64 + Bukkit 直列化）を復元する。 */
    private static ItemStack decodeLegacyItem(String base64) throws Exception {
        byte[] raw = Base64.getDecoder().decode(base64);
        try (BukkitObjectInputStream in = new BukkitObjectInputStream(new ByteArrayInputStream(raw))) {
            Object value = in.readObject();
            if (value instanceof ItemStack item) {
                return item;
            }
            if (value instanceof Map<?, ?> map) {
                @SuppressWarnings("unchecked")
                ItemStack item = ItemStack.deserialize((Map<String, Object>) map);
                return item;
            }
            return null;
        }
    }
}
