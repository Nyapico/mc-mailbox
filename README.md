# mailbox（受け取りボックス）

運営が補填を置いておき、本人が好きなときに取り出す。**オフラインの相手にも渡せる。**

- 発行できるのは `mailbox.admin` を持つ人だけ。**プレイヤー同士のやりとりは無い**
- 1件につきラージチェスト1つ分（54スロット）
- 既定の期限は 30 日。期限切れは箱から消えるが、**記録と中身は残る**（`/mailbox resend <ID>`）
- 受け取り側は**取り出すだけ**。中に入れることはできない（倉庫として使わせない）
- hub / main / sigen のどこで開いても同じ中身。**保存先は MySQL 固定**

## コマンド

| | 権限 |
|---|---|
| `/mailbox`（別名 `/mb`） | 自分の箱を開く | `mailbox.use`（既定 true） |
| `/mailbox send <MCID> <件名…>` | 54 スロットの画面が開く。入れて閉じると送信 | `mailbox.admin` |
| `/mailbox sendall [--days N] <件名…>` | 名簿の全員へ。`--days` で「N日以内にログインした人」に絞る | `mailbox.admin` |
| `/mailbox list <MCID>` | 他人の箱を見る（閲覧のみ） | `mailbox.admin` |
| `/mailbox resend <ID>` | 期限切れ・受け取り済みから作り直して再送 | `mailbox.admin` |
| `/mailbox reload` | config 再読込 | `mailbox.admin` |

## 他プラグインから送る

呼び出し側は mailbox の JAR をコンパイル時の依存にし、`plugin.yml` に `depend: [mailbox]` を指定する。
JAR 内へ mailbox のクラスを同梱せず、`net.domcraft.mailbox.api.MailboxApi` を利用する。

```java
MailboxApi api = Bukkit.getServicesManager().load(MailboxApi.class);
// メインスレッド以外で実行する。StorageException は呼び出し側で処理する。
long mailId = api.sendSystem(recipientUuid, recipientName, "イベント報酬", "参加ありがとう", items, 30);
```

`items` は中身のある 1〜54 スロット分（持ち物からの取り出しは呼び出し側の責任）。
期限は 0 以下で無期限。保存した郵便の ID を返し、同じサーバーにいる受取人には既存と同じ通知を送る。
メインスレッドからの呼び出しは `IllegalStateException`、不正な `items` は `IllegalArgumentException` になる。

## 倉庫として使わせない

「入れられない」は1か所の判定では漏れる。入れる経路を `menu/MenuGuard` に集約し、
サーバー無しで検証している（`SelfTest`）。塞いでいるのは5つ。

1. 箱のスロットへ直接置く（`PLACE_*` / `SWAP_WITH_CURSOR`）
2. 持ち物側からの shift クリック
3. 数値キー（`NUMBER_KEY`）での入れ替え
4. オフハンド交換（`SWAP_OFFHAND`）
5. 箱のスロットに触れるドラッグ

クリエイティブの複製（`CLONE_STACK`）も止めている。ホッパー等は、そもそもブロックではない
（`Bukkit.createInventory`）ので届かない。

## 二重取りをどう防いでいるか

箱の中身は **DB が正**。開いている間はその受け取りに鍵をかけ、**1分ごとに鍵を更新し続ける**。
奪えるのは鍵が既定5分より古いとき＝「サーバーが落ちて鍵が残った」ときだけ。

- 鍵の中身は**1回の開封ごとの札**（`サーバー名/乱数`）。同じサーバーでも、開いている最中のものは開けない
  （1.2.1 までは鍵がサーバー名だったため、一覧のダブルクリックで同じ受け取りが2回開き、二重に受け取れた）
- 一覧でクリックすると一覧を閉じ、中身が開くまで同じ人のクリックは受け付けない
- 閉じたときに残りを書き戻し、空なら `CLAIMED` にする（書き戻しは1つの画面につき1回）
- もし鍵を失っていたら、**持ち帰った分で上書きしたうえで severe ログを残す**。上書きできた件数を確かめ、
  0 件ならそれもログに残す（1.2.1 は上書きの条件が `locked_by = NULL` になっていて一度も効いていなかった）
- 期限切れの片付けは、開いている最中のもの（鍵が新しい）を避ける。閉じたあとの次の片付けで処理する
- 停止時（onDisable）は、開いている箱をその場で書き戻してから閉じる

## ビルドと検証

```bash
bash build.sh
java -cp dist/mailbox-<version>.jar:$(ls ../NationSystem/libs/*.jar | tr "\n" ":") net.domcraft.mailbox.SelfTest
```

期限の計算・鍵の判定・入れられないことの判定を、サーバー無しで確認する。

## 置くときの注意

- **全サーバーで同じ DB を向けること。** 箱の中身は DB が正
- `server-name` は鯖ごとに違う名前にする（開いている間の鍵に使う）
- `characterEncoding` は **UTF-8**。`utf8mb4` と書くと接続できない
