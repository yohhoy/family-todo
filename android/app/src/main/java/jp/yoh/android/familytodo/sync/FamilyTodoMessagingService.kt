package jp.yoh.android.familytodo.sync

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

/**
 * 家族のトピック family_{familyId} への「更新あり」データメッセージを受ける（設計書11章）。
 *
 * これから実装すること:
 * - 送信元が自分の端末（FirebaseのインストールIDが一致）なら何もしない
 * - それ以外は、定期更新と同じ取得処理を WorkManager ですぐに始める
 *   （家族ドキュメントの changedAt が変わっていたときだけ差分取得）
 */
class FamilyTodoMessagingService : FirebaseMessagingService() {
    override fun onMessageReceived(message: RemoteMessage) {
        // TODO: 取得処理（WorkManager）の登録
    }
    // トピック送信なので、端末のトークンをサーバーへ送る処理（onNewToken）は要らない
}
