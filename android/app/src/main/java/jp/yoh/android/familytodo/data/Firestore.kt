package jp.yoh.android.familytodo.data

import com.google.firebase.Timestamp
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException

/** Firestore のパス（設計書13章） */
object Refs {
    fun user(db: FirebaseFirestore, uid: String): DocumentReference = db.collection("users").document(uid)
    fun family(db: FirebaseFirestore, familyId: String): DocumentReference = db.collection("families").document(familyId)
    fun todos(db: FirebaseFirestore, familyId: String): CollectionReference = family(db, familyId).collection("todos")
    fun categories(db: FirebaseFirestore, familyId: String): CollectionReference = family(db, familyId).collection("categories")
    fun topic(familyId: String) = "family_$familyId"
}

/** 書き込み直後でサーバー時刻がまだ決まっていないフィールドは、端末の見積もりで読む */
private val ESTIMATE = DocumentSnapshot.ServerTimestampBehavior.ESTIMATE

private fun DocumentSnapshot.millis(field: String): Long? = getTimestamp(field, ESTIMATE)?.toDate()?.time

fun DocumentSnapshot.toTodo(): TodoItem? {
    if (!exists()) return null
    return TodoItem(
        id = id,
        categoryId = getString(Field.CATEGORY_ID) ?: return null,
        title = getString(Field.TITLE) ?: "",
        note = getString(Field.NOTE) ?: "",
        done = getBoolean(Field.DONE) ?: false,
        doneBy = getString(Field.DONE_BY),
        doneAt = millis(Field.DONE_AT),
        assigneeUid = getString(Field.ASSIGNEE),
        dueDate = getString(Field.DUE_DATE),
        important = getBoolean(Field.IMPORTANT) ?: false,
        order = getDouble(Field.ORDER) ?: 0.0,
        deleted = getBoolean(Field.DELETED) ?: false,
        createdBy = getString(Field.CREATED_BY) ?: "",
        createdAt = millis(Field.CREATED_AT) ?: 0,
        updatedAt = millis(Field.UPDATED_AT) ?: 0,
    )
}

/** 新規登録で書くドキュメント。すべての項目を書き、作成・更新時刻はサーバー時刻にする（設計書13章・14章） */
fun TodoItem.toNewDocument(): Map<String, Any?> = mapOf(
    Field.CATEGORY_ID to categoryId,
    Field.TITLE to title,
    Field.NOTE to note,
    Field.DONE to false,
    Field.DONE_BY to null,
    Field.DONE_AT to null,
    Field.ASSIGNEE to assigneeUid,
    Field.DUE_DATE to dueDate,
    Field.IMPORTANT to important,
    Field.ORDER to order,
    Field.DELETED to false,
    Field.DELETED_AT to null,
    Field.CREATED_BY to createdBy,
    Field.CREATED_AT to FieldValue.serverTimestamp(),
    Field.UPDATED_AT to FieldValue.serverTimestamp(),
)

fun DocumentSnapshot.toCategory(): Category? {
    if (!exists()) return null
    return Category(
        id = id,
        name = getString(CategoryField.NAME) ?: "",
        order = getDouble(CategoryField.ORDER) ?: 0.0,
        deleting = getBoolean(CategoryField.DELETING) ?: false,
    )
}

fun Long.toTimestamp(): Timestamp = Timestamp(this / 1000, ((this % 1000) * 1_000_000).toInt())

val Throwable.isOffline: Boolean
    get() = this is FirebaseFirestoreException && code == FirebaseFirestoreException.Code.UNAVAILABLE

val Throwable.isPermissionDenied: Boolean
    get() = this is FirebaseFirestoreException && code == FirebaseFirestoreException.Code.PERMISSION_DENIED
