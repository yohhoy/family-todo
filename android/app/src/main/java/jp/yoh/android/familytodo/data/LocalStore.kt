package jp.yoh.android.familytodo.data

import android.content.Context
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.Serializer
import androidx.datastore.dataStoreFile
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

private val json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = false
    allowStructuredMapKeys = true
}

internal object LocalStateSerializer : Serializer<LocalState> {
    override val defaultValue = LocalState()

    override suspend fun readFrom(input: InputStream): LocalState = try {
        json.decodeFromString(LocalState.serializer(), input.readBytes().decodeToString())
    } catch (e: SerializationException) {
        throw CorruptionException("local state is unreadable", e)
    }

    override suspend fun writeTo(t: LocalState, output: OutputStream) {
        output.write(json.encodeToString(LocalState.serializer(), t).encodeToByteArray())
    }
}

/**
 * 端末内の状態（TODO、カテゴリ、メンバー、同期の基準、端末の設定）。
 * ファイルは files/datastore/ に置かれ、自動バックアップと端末間の移行の対象外（data_extraction_rules.xml）。
 */
class LocalStore(context: Context) {
    private val store: DataStore<LocalState> = DataStoreFactory.create(
        serializer = LocalStateSerializer,
        // 読めなくなったら空から始め、サーバーから取り直す
        corruptionHandler = androidx.datastore.core.handlers.ReplaceFileCorruptionHandler { LocalState() },
        produceFile = { context.dataStoreFile("family_todo_state.json") },
    )

    val state: Flow<LocalState> = store.data

    suspend fun current(): LocalState = store.data.first()

    suspend fun update(transform: (LocalState) -> LocalState): LocalState = store.updateData(transform)
}
