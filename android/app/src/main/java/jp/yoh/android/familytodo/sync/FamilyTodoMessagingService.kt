package jp.yoh.android.familytodo.sync

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

/**
 * 家族のトピック family_{familyId} への「更新あり」データメッセージを受ける（設計書11章）。
 * 本文に中身は無いので、受けたらすぐ取得処理を始める。自分が送った通知かどうかは SyncWorker が見分ける。
 */
class FamilyTodoMessagingService : FirebaseMessagingService() {
    override fun onMessageReceived(message: RemoteMessage) {
        if (message.data["type"] != "changed") return
        Work.syncNow(applicationContext, message.data["sender"])
    }
    // トピック送信なので、端末のトークンをサーバーへ送る処理（onNewToken）は要らない
}
