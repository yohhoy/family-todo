package jp.yoh.android.familytodo.ui

import jp.yoh.android.familytodo.R
import org.junit.Assert.assertEquals
import org.junit.Test

/** Workers のエラーコードと、利用者に出す文の対応（設計書2章・12章）。画面に出ることは SetupErrorsE2ETest */
class ErrorMessageTest {
    @Test
    fun refusedInviteCodesAreExplained() {
        assertEquals(R.string.error_invalid_code, AppViewModel.ERROR_MESSAGES["invalid_code"])
        assertEquals(R.string.error_code_used, AppViewModel.ERROR_MESSAGES["code_used"])
        assertEquals(R.string.error_code_expired, AppViewModel.ERROR_MESSAGES["code_expired"])
    }
}
