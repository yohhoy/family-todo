package jp.yoh.android.familytodo.widget

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 選択画面の見本を登録するかの判定（設計書15章） */
class NeedsWidgetPreviewTest {
    @Test
    fun registersOnceAfterInstall() {
        assertTrue(needsWidgetPreview(registeredFor = null, installedAt = 100, registered = false))
        assertFalse(needsWidgetPreview(registeredFor = 100, installedAt = 100, registered = true))
    }

    /** 見た目が変わっているかもしれないので、前の版の見本が残っていても登録し直す */
    @Test
    fun registersAgainAfterUpdate() =
        assertTrue(needsWidgetPreview(registeredFor = 100, installedAt = 200, registered = true))

    /** OS の側から見本が消えていたら、登録し直す */
    @Test
    fun registersAgainWhenThePreviewIsGone() =
        assertTrue(needsWidgetPreview(registeredFor = 100, installedAt = 100, registered = false))
}
