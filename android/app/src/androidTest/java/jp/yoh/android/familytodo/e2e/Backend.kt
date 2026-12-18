package jp.yoh.android.familytodo.e2e

import java.net.HttpURLConnection
import java.net.URL
import jp.yoh.android.familytodo.BuildConfig
import org.json.JSONArray
import org.json.JSONObject

/**
 * E2E テストから手元のエミュレータ（adb reverse した 127.0.0.1）と Worker を直接操作する。
 * 2人目の家族の端末の代わりや、サーバーに書かれた内容の確認に使う。
 */
object Backend {
    private const val PROJECT = "demo-family-todo"
    private const val FIRESTORE = "http://127.0.0.1:8080"
    private const val AUTH = "http://127.0.0.1:9099"
    private const val DOCS = "projects/$PROJECT/databases/(default)/documents"

    /** エミュレータの「管理者」トークン。セキュリティルールを通さずに読み書きする */
    private const val OWNER = "owner"

    data class User(val uid: String, val idToken: String)

    /** Firestore と Auth のエミュレータを空にする */
    fun reset() {
        request("DELETE", "$FIRESTORE/emulator/v1/$DOCS")
        request("DELETE", "$AUTH/emulator/v1/projects/$PROJECT/accounts")
    }

    /** メールとパスワードのアカウントを作る（招待コードでの参加は Google アカウントでなくてよい） */
    fun signUp(email: String): User {
        val res = JSONObject(
            request(
                "POST", "$AUTH/identitytoolkit.googleapis.com/v1/accounts:signUp?key=fake",
                JSONObject().put("email", email).put("password", "secret12").put("returnSecureToken", true),
            ),
        )
        return User(res.getString("localId"), res.getString("idToken"))
    }

    fun worker(path: String, user: User, body: JSONObject): JSONObject =
        JSONObject(request("POST", BuildConfig.WORKER_BASE_URL.trimEnd('/') + path, body, "Bearer ${user.idToken}"))

    /** ドキュメントのフィールドを、型の包みを外した値で返す。ないときは null */
    fun get(path: String): Map<String, Any?>? {
        val text = request("GET", "$FIRESTORE/v1/$DOCS/$path", auth = "Bearer $OWNER", allow404 = true) ?: return null
        return fields(JSONObject(text))
    }

    /** コレクションの全ドキュメント（ID → フィールド） */
    fun list(path: String): Map<String, Map<String, Any?>> {
        val docs = JSONObject(request("GET", "$FIRESTORE/v1/$DOCS/$path?pageSize=300", auth = "Bearer $OWNER")!!)
            .optJSONArray("documents") ?: return emptyMap()
        return (0 until docs.length()).associate { i ->
            val d = docs.getJSONObject(i)
            d.getString("name").substringAfterLast('/') to fields(d)
        }
    }

    /**
     * 家族の一員としてアプリと同じ形で TODO を追加する（セキュリティルールを通る）。
     * TODO の作成と家族の changedAt の更新を1回で書く
     */
    fun addTodoAs(user: User, familyId: String, categoryId: String, todoId: String, title: String) {
        val family = "$DOCS/families/$familyId"
        val serverTime = { field: String -> JSONObject().put("fieldPath", field).put("setToServerValue", "REQUEST_TIME") }
        val todo = JSONObject()
            .put("categoryId", str(categoryId)).put("title", str(title))
            .put("done", JSONObject().put("booleanValue", false))
            .put("important", JSONObject().put("booleanValue", false))
            .put("order", JSONObject().put("doubleValue", -100.0))
            .put("createdBy", str(user.uid))
        val writes = JSONArray()
            .put(
                JSONObject()
                    .put("update", JSONObject().put("name", "$family/todos/$todoId").put("fields", todo))
                    .put("updateTransforms", JSONArray().put(serverTime("createdAt")).put(serverTime("updatedAt")))
                    .put("currentDocument", JSONObject().put("exists", false)),
            )
            .put(
                JSONObject()
                    .put("update", JSONObject().put("name", family).put("fields", JSONObject()))
                    .put("updateMask", JSONObject().put("fieldPaths", JSONArray()))
                    .put("updateTransforms", JSONArray().put(serverTime("changedAt"))),
            )
        request("POST", "$FIRESTORE/v1/$DOCS:commit", JSONObject().put("writes", writes), "Bearer ${user.idToken}")
    }

    /** 条件が成り立つまで待つ（サーバー側の反映待ち） */
    fun <T : Any> await(timeoutMs: Long = 15_000, what: String, probe: () -> T?): T {
        val until = System.currentTimeMillis() + timeoutMs
        while (true) {
            probe()?.let { return it }
            if (System.currentTimeMillis() > until) throw AssertionError("timed out: $what")
            Thread.sleep(300)
        }
    }

    private fun str(v: String) = JSONObject().put("stringValue", v)

    private fun fields(doc: JSONObject): Map<String, Any?> {
        val f = doc.optJSONObject("fields") ?: return emptyMap()
        return f.keys().asSequence().associateWith { k -> value(f.getJSONObject(k)) }
    }

    private fun value(v: JSONObject): Any? = when {
        v.has("stringValue") -> v.getString("stringValue")
        v.has("booleanValue") -> v.getBoolean("booleanValue")
        v.has("integerValue") -> v.getString("integerValue").toLong()
        v.has("doubleValue") -> v.getDouble("doubleValue")
        v.has("timestampValue") -> v.getString("timestampValue")
        v.has("nullValue") -> null
        v.has("arrayValue") -> v.getJSONObject("arrayValue").optJSONArray("values")
            ?.let { a -> (0 until a.length()).map { value(a.getJSONObject(it)) } }.orEmpty()
        v.has("mapValue") -> fields(v.getJSONObject("mapValue"))
        else -> v.toString()
    }

    private fun request(method: String, url: String, body: JSONObject? = null, auth: String? = null, allow404: Boolean = false): String? {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 5_000
            c.readTimeout = 15_000
            auth?.let { c.setRequestProperty("Authorization", it) }
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            val code = c.responseCode
            if (code == 404 && allow404) return null
            val text = (if (code < 400) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code >= 400) throw AssertionError("$method $url -> $code $text")
            return text
        } finally {
            c.disconnect()
        }
    }
}
