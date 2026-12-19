package jp.yoh.android.familytodo.e2e

import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Instant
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

    /** Google でサインインした人（確認済みのメール）。アプリより先に家族を作る役に使う */
    fun signInWithGoogle(email: String): User {
        val idToken = JSONObject().put("sub", "emulator-$email").put("email", email).put("email_verified", true)
        val res = JSONObject(
            request(
                "POST", "$AUTH/identitytoolkit.googleapis.com/v1/accounts:signInWithIdp?key=fake",
                JSONObject()
                    .put("postBody", "providerId=google.com&id_token=" + URLEncoder.encode(idToken.toString(), "UTF-8"))
                    .put("requestUri", "http://localhost").put("returnSecureToken", true),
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
     * TODO の作成と家族の changedAt の更新を1回で書く。done なら完了者は user、完了時刻はサーバー時刻
     */
    fun addTodoAs(
        user: User,
        familyId: String,
        categoryId: String,
        todoId: String,
        title: String,
        important: Boolean = false,
        dueDate: String? = null,
        assigneeUid: String? = null,
        done: Boolean = false,
        order: Double = -100.0,
    ) {
        val todo = JSONObject()
            .put("categoryId", str(categoryId)).put("title", str(title))
            .put("done", bool(done))
            .put("important", bool(important))
            .put("order", JSONObject().put("doubleValue", order))
            .put("createdBy", str(user.uid))
        dueDate?.let { todo.put("dueDate", str(it)) }
        assigneeUid?.let { todo.put("assigneeUid", str(it)) }
        if (done) todo.put("doneBy", str(user.uid))
        val transforms = JSONArray().put(serverTime("createdAt")).put(serverTime("updatedAt"))
        if (done) transforms.put(serverTime("doneAt"))
        commitWithChangedAt(user, familyId, "todos/$todoId", todo, transforms)
    }

    /** 家族の一員としてカテゴリを追加する（セキュリティルールを通る） */
    fun addCategoryAs(user: User, familyId: String, categoryId: String, name: String, order: Double) {
        val category = JSONObject()
            .put("name", str(name))
            .put("order", JSONObject().put("doubleValue", order))
            .put("deleting", bool(false))
            .put("createdBy", str(user.uid))
        val transforms = JSONArray().put(serverTime("createdAt")).put(serverTime("updatedAt"))
        commitWithChangedAt(user, familyId, "categories/$categoryId", category, transforms)
    }

    /** 家族の一員として TODO に削除の印を付ける（アプリと同じ形。セキュリティルールを通る） */
    fun markDeletedAs(user: User, familyId: String, todoId: String) =
        updateTodoAs(user, familyId, todoId, "deleted", bool(true), serverTime("deletedAt"))

    /** 家族の一員として TODO を重要にする（アプリと同じ形。セキュリティルールを通る） */
    fun markImportantAs(user: User, familyId: String, todoId: String) =
        updateTodoAs(user, familyId, todoId, "important", bool(true))

    /** 家族の一員として TODO の順番を変える（アプリと同じ形。セキュリティルールを通る） */
    fun reorderTodoAs(user: User, familyId: String, todoId: String, order: Double) =
        updateTodoAs(user, familyId, todoId, "order", JSONObject().put("doubleValue", order))

    /** 家族の一員としてカテゴリの名前と順番を変える（セキュリティルールを通る） */
    fun updateCategoryAs(user: User, familyId: String, categoryId: String, name: String, order: Double) {
        val family = "$DOCS/families/$familyId"
        val fields = JSONObject().put("name", str(name)).put("order", JSONObject().put("doubleValue", order))
        val writes = JSONArray()
            .put(
                JSONObject()
                    .put("update", JSONObject().put("name", "$family/categories/$categoryId").put("fields", fields))
                    .put("updateMask", JSONObject().put("fieldPaths", JSONArray().put("name").put("order")))
                    .put("updateTransforms", JSONArray().put(serverTime("updatedAt")))
                    .put("currentDocument", JSONObject().put("exists", true)),
            )
            .put(changedAtWrite(family))
        request("POST", "$FIRESTORE/v1/$DOCS:commit", JSONObject().put("writes", writes), "Bearer ${user.idToken}")
    }

    /** 家族の一員として自分のニックネームを変える（セキュリティルールを通る） */
    fun changeNicknameAs(user: User, familyId: String, nickname: String) {
        val names = JSONObject().put("mapValue", JSONObject().put("fields", JSONObject().put(user.uid, str(nickname))))
        val write = JSONObject()
            .put("update", JSONObject().put("name", "$DOCS/families/$familyId").put("fields", JSONObject().put("memberNames", names)))
            .put("updateMask", JSONObject().put("fieldPaths", JSONArray().put("memberNames.`${user.uid}`")))
            .put("updateTransforms", JSONArray().put(serverTime("changedAt")))
        request("POST", "$FIRESTORE/v1/$DOCS:commit", JSONObject().put("writes", JSONArray().put(write)), "Bearer ${user.idToken}")
    }

    /** 完了した時刻を書き換える（管理者として。前の日に完了した TODO を作るため） */
    fun setDoneAt(familyId: String, todoId: String, doneAt: Instant) {
        val write = JSONObject()
            .put(
                "update",
                JSONObject().put("name", "$DOCS/families/$familyId/todos/$todoId")
                    .put("fields", JSONObject().put("doneAt", JSONObject().put("timestampValue", doneAt.toString()))),
            )
            .put("updateMask", JSONObject().put("fieldPaths", JSONArray().put("doneAt")))
        request("POST", "$FIRESTORE/v1/$DOCS:commit", JSONObject().put("writes", JSONArray().put(write)), "Bearer $OWNER")
    }

    /** 招待コードの期限を過ぎたことにする（管理者として） */
    fun expireInvite(code: String) {
        val past = JSONObject().put("timestampValue", Instant.now().minusSeconds(60).toString())
        val write = JSONObject()
            .put("update", JSONObject().put("name", "$DOCS/invites/$code").put("fields", JSONObject().put("expiresAt", past)))
            .put("updateMask", JSONObject().put("fieldPaths", JSONArray().put("expiresAt")))
        request("POST", "$FIRESTORE/v1/$DOCS:commit", JSONObject().put("writes", JSONArray().put(write)), "Bearer $OWNER")
    }

    private fun updateTodoAs(user: User, familyId: String, todoId: String, field: String, value: JSONObject, transform: JSONObject? = null) {
        val family = "$DOCS/families/$familyId"
        val transforms = JSONArray().put(serverTime("updatedAt"))
        transform?.let { transforms.put(it) }
        val writes = JSONArray()
            .put(
                JSONObject()
                    .put("update", JSONObject().put("name", "$family/todos/$todoId").put("fields", JSONObject().put(field, value)))
                    .put("updateMask", JSONObject().put("fieldPaths", JSONArray().put(field)))
                    .put("updateTransforms", transforms)
                    .put("currentDocument", JSONObject().put("exists", true)),
            )
            .put(changedAtWrite(family))
        request("POST", "$FIRESTORE/v1/$DOCS:commit", JSONObject().put("writes", writes), "Bearer ${user.idToken}")
    }

    /**
     * 管理者が Firebase コンソールでメンバーを外す操作（設計書13章「メンバーの削除・脱退」の1）。
     * コンソールと同じく changedAt は変えない
     */
    fun removeMember(familyId: String, uid: String) {
        val write = JSONObject()
            .put("update", JSONObject().put("name", "$DOCS/families/$familyId").put("fields", JSONObject()))
            .put("updateMask", JSONObject().put("fieldPaths", JSONArray().put("memberNames.`$uid`")))
            .put(
                "updateTransforms",
                JSONArray().put(
                    JSONObject().put("fieldPath", "memberUids")
                        .put("removeAllFromArray", JSONObject().put("values", JSONArray().put(str(uid)))),
                ),
            )
        request("POST", "$FIRESTORE/v1/$DOCS:commit", JSONObject().put("writes", JSONArray().put(write)), "Bearer $OWNER")
    }

    /** カテゴリの削除が途中で止まった状態にする（Worker が deleting を付けたあとに失敗した形。changedAt も進む） */
    fun markCategoryDeleting(familyId: String, categoryId: String) {
        val write = JSONObject()
            .put(
                "update",
                JSONObject().put("name", "$DOCS/families/$familyId/categories/$categoryId")
                    .put("fields", JSONObject().put("deleting", bool(true))),
            )
            .put("updateMask", JSONObject().put("fieldPaths", JSONArray().put("deleting")))
        val writes = JSONArray().put(write).put(changedAtWrite("$DOCS/families/$familyId"))
        request("POST", "$FIRESTORE/v1/$DOCS:commit", JSONObject().put("writes", writes), "Bearer $OWNER")
    }

    private fun changedAtWrite(family: String) = JSONObject()
        .put("update", JSONObject().put("name", family).put("fields", JSONObject()))
        .put("updateMask", JSONObject().put("fieldPaths", JSONArray()))
        .put("updateTransforms", JSONArray().put(serverTime("changedAt")))

    /** 家族の下に新しいドキュメントを作り、同じ書き込みで家族の changedAt も進める */
    private fun commitWithChangedAt(user: User, familyId: String, path: String, fields: JSONObject, transforms: JSONArray) {
        val family = "$DOCS/families/$familyId"
        val writes = JSONArray()
            .put(
                JSONObject()
                    .put("update", JSONObject().put("name", "$family/$path").put("fields", fields))
                    .put("updateTransforms", transforms)
                    .put("currentDocument", JSONObject().put("exists", false)),
            )
            .put(changedAtWrite(family))
        request("POST", "$FIRESTORE/v1/$DOCS:commit", JSONObject().put("writes", writes), "Bearer ${user.idToken}")
    }

    private fun serverTime(field: String) = JSONObject().put("fieldPath", field).put("setToServerValue", "REQUEST_TIME")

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

    private fun bool(v: Boolean) = JSONObject().put("booleanValue", v)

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
