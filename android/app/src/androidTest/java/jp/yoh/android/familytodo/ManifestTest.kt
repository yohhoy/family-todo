package jp.yoh.android.familytodo

import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.PackageManager.PackageInfoFlags
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.xmlpull.v1.XmlPullParser

/** 端末側のセキュリティ（設計書15章）。インストールされたアプリの設定を見る。バックエンドは使わない */
@RunWith(AndroidJUnit4::class)
class ManifestTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    /** 編集や削除の画面を他のアプリから開かせない。公開する部品を増やすときは、ここも意識して直す */
    @Test
    fun onlyTheNecessaryComponentsAreExported() {
        val flags = PackageManager.GET_ACTIVITIES or PackageManager.GET_RECEIVERS or
            PackageManager.GET_SERVICES or PackageManager.GET_PROVIDERS
        val info = context.packageManager.getPackageInfo(context.packageName, PackageInfoFlags.of(flags.toLong()))
        val components = listOf(info.activities, info.receivers, info.services, info.providers).flatMap { it?.toList().orEmpty() }
        // ライブラリが足す部品は除く
        val exported = components.filter { it.exported && it.name.startsWith("jp.yoh.") }
            .map { it.name.removePrefix("jp.yoh.android.familytodo") }
        assertEquals(
            setOf(".MainActivity", ".widget.WidgetConfigureActivity", ".widget.TodoWidgetReceiver"),
            exported.toSet(),
        )
    }

    @Test
    fun dataIsExcludedFromBackupAndTransfer() {
        assertEquals(0, context.applicationInfo.flags and ApplicationInfo.FLAG_ALLOW_BACKUP)

        val excluded = mutableMapOf<String, MutableSet<String>>()
        var section = ""
        val xml = context.resources.getXml(R.xml.data_extraction_rules)
        while (xml.next() != XmlPullParser.END_DOCUMENT) {
            if (xml.eventType != XmlPullParser.START_TAG) continue
            when (xml.name) {
                "cloud-backup", "device-transfer" -> section = xml.name
                "exclude" -> if (xml.getAttributeValue(null, "path") == ".") {
                    excluded.getOrPut(section) { mutableSetOf() } += xml.getAttributeValue(null, "domain")
                }
            }
        }
        // DataStore は file、Firestore のキャッシュは database に置かれる
        for (s in listOf("cloud-backup", "device-transfer")) {
            assertTrue("$s: ${excluded[s]}", excluded[s].orEmpty().containsAll(listOf("root", "file", "database", "sharedpref")))
        }
    }
}
