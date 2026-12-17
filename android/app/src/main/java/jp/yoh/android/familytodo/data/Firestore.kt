package jp.yoh.android.familytodo.data

import com.google.firebase.Timestamp
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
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

fun DocumentSnapshot.toCategory(): Category? {
    if (!exists()) return null
    return Category(
        id = id,
        name = getString("name") ?: "",
        order = getDouble("order") ?: 0.0,
        deleting = getBoolean("deleting") ?: false,
    )
}

fun Long.toTimestamp(): Timestamp = Timestamp(this / 1000, ((this % 1000) * 1_000_000).toInt())

val Throwable.isOffline: Boolean
    get() = this is FirebaseFirestoreException && code == FirebaseFirestoreException.Code.UNAVAILABLE

val Throwable.isPermissionDenied: Boolean
    get() = this is FirebaseFirestoreException && code == FirebaseFirestoreException.Code.PERMISSION_DENIED
