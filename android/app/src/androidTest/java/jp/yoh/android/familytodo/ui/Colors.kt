package jp.yoh.android.familytodo.ui

import android.graphics.Color

/**
 * 赤く見える色か。端末の配色（ダイナミックカラー）で実際の値は変わるので、色相で見分ける。
 * 今日が期限のオレンジ（色相20度以上）は含めない
 */
internal fun isRed(argb: Int): Boolean {
    val hsv = FloatArray(3).also { Color.colorToHSV(argb, it) }
    return (hsv[0] <= 15f || hsv[0] >= 345f) && hsv[1] >= 0.2f
}
