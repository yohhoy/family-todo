package jp.yoh.android.familytodo.data

import com.google.firebase.auth.FirebaseAuth
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Workers が返したエラー。code は Workers の error（offline は通信できなかったとき） */
class ApiException(val status: Int, val code: String) : Exception("workers $status $code")

data class Invite(val code: String, val expiresAt: Instant)

/** Workers の応答を読む。失敗なら [ApiException]。JSON でない応答（Cloudflare のエラー画面など）は http_<状態コード> とする */
internal fun parseReply(status: Int, text: String): JSONObject {
    val obj = runCatching { JSONObject(text) }.getOrDefault(JSONObject())
    if (status !in 200..299) throw ApiException(status, obj.optString("error", "http_$status"))
    return obj
}

/**
 * Cloudflare Workers（family-todo-workers）の呼び出し（設計書12章）。
 * どの呼び出しにも Firebase の IDトークンを付ける。
 */
class WorkersApi(private val baseUrl: String, private val auth: () -> FirebaseAuth) {

    private suspend fun post(path: String, body: JSONObject = JSONObject()): JSONObject {
        if (baseUrl.isBlank()) throw ApiException(0, "worker_url_not_set")
        val user = auth().currentUser ?: throw ApiException(401, "unauthenticated")
        val token = try {
            user.getIdToken(false).await().token
        } catch (e: Exception) {
            throw ApiException(0, "offline")
        } ?: throw ApiException(401, "unauthenticated")

        return withContext(Dispatchers.IO) {
            val conn = URL(baseUrl.trimEnd('/') + path).openConnection() as HttpURLConnection
            try {
                conn.requestMethod = "POST"
                conn.connectTimeout = 15_000
                conn.readTimeout = 30_000
                conn.doOutput = true
                conn.setRequestProperty("authorization", "Bearer $token")
                conn.setRequestProperty("content-type", "application/json; charset=utf-8")
                conn.outputStream.use { it.write(body.toString().encodeToByteArray()) }
                val status = conn.responseCode
                val text = (if (status in 200..299) conn.inputStream else conn.errorStream)
                    ?.use { it.readBytes().decodeToString() }
                    .orEmpty()
                parseReply(status, text)
            } catch (e: IOException) {
                throw ApiException(0, "offline")
            } finally {
                conn.disconnect()
            }
        }
    }

    suspend fun createFamily(nickname: String): String =
        post("/families/create", JSONObject().put("nickname", nickname)).getString("familyId")

    suspend fun join(code: String, nickname: String): String =
        post("/join", JSONObject().put("code", code).put("nickname", nickname)).getString("familyId")

    suspend fun invite(): Invite {
        val r = post("/invite")
        return Invite(r.getString("code"), Instant.parse(r.getString("expiresAt")))
    }

    /** installationId は自分の端末を通知の対象から外すのに使う（設計書12章） */
    suspend fun notify(installationId: String?) {
        post("/notify", JSONObject().putOpt("installationId", installationId))
    }

    suspend fun deleteCategory(categoryId: String, moveTo: String, installationId: String?) {
        post(
            "/categories/delete",
            JSONObject()
                .put("categoryId", categoryId)
                .put("moveToCategoryId", moveTo)
                .putOpt("installationId", installationId),
        )
    }
}
