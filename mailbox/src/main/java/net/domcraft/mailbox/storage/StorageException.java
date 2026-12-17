package net.domcraft.mailbox.storage;

/** 保存先に触れなかった。呼び出し側は「渡さない・消さない」で扱う。 */
public class StorageException extends Exception {

    public StorageException(String message, Throwable cause) {
        super(message, cause);
    }
}
