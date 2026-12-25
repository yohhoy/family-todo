package jp.yoh.android.familytodo.data

/** 他のアプリから共有された内容を、追加シートの初期値に分けたもの（設計書6章） */
data class SharedText(
    val title: String,
    val note: String = "",
    /** メモに入りきらず、除いた URL がある */
    val droppedUrl: Boolean = false,
)

/** URL の後ろに空白なしで日本語が続くことがあるので、ASCII の範囲だけを URL とみなす */
private val URL = Regex("https?://[\\x21-\\x7E]+", RegexOption.IGNORE_CASE)
private val SCHEME = Regex("^https?://", RegexOption.IGNORE_CASE)
private val SPACES = Regex("\\s+")

/**
 * 共有された件名と本文を、タイトルとメモに分ける（設計書6章）。
 * 件名があれば件名を、なければ URL だけの行を除いた最初の行をタイトルにし、残りをメモに入れる。
 * URL しかなければ、タイトルは空にして、すべてメモに入れる（ページ名の代わりに URL が件名に入っているときも同じ）。
 * タイトルが上限を超えるときは、切る前の全文をメモに入れる。ただし、件名があり本文が URL だけなら（ブラウザのページなど）、
 * 開けば分かるので、メモは URL だけにする。
 */
fun parseSharedText(subject: String?, text: String?): SharedText {
    val lines = text.orEmpty().lines().map { it.trim() }.filter { it.isNotEmpty() }
    val name = subject.orEmpty().trim().replace(SPACES, " ").takeUnless { s -> lines.any { it.isSameUrl(s) } }.orEmpty()
    val title = name.ifEmpty { lines.firstOrNull { !URL.matches(it) }.orEmpty() }
    // 本文にも件名と同じ行を入れるアプリがあるので、重ねて入れない
    val rest = lines - title
    val cut = title.limit(Limits.TITLE).trimEnd()
    // URL がメモに入りきらず除かれるなら、開いて確かめられないので、全文を残す
    val onlyUrls = name.isNotEmpty() && rest.isNotEmpty() && rest.all { URL.matches(it) } &&
        rest.joinToString("\n").length <= Limits.NOTE
    val (note, dropped) = fitNote((if (cut == title || onlyUrls) rest else listOf(title) + rest).joinToString("\n"))
    return SharedText(cut, note, dropped)
}

/** この行が URL で、[other] も同じ URL か（件名では https:// や末尾の / が省かれていることがある） */
private fun String.isSameUrl(other: String): Boolean {
    fun bare(s: String) = s.replace(SCHEME, "").removeSuffix("/")
    return URL.matches(this) && bare(this) == bare(other)
}

/** メモの上限に収める。URL は途中で切ると開けないので、丸ごと残すか除くかにし、ほかの文より優先する */
private fun fitNote(full: String): Pair<String, Boolean> {
    if (full.length <= Limits.NOTE) return full to false
    val urls = URL.findAll(full).map { it.value }.distinct().toList()
    val kept = mutableListOf<String>()
    for (url in urls) {
        if ((kept + url).joinToString("\n").length <= Limits.NOTE) kept += url
    }
    val links = kept.joinToString("\n")
    val room = if (links.isEmpty()) Limits.NOTE else Limits.NOTE - links.length - 1
    val words = full.replace(URL, "").lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n")
        .limit(room.coerceAtLeast(0)).trimEnd()
    return listOf(words, links).filter { it.isNotEmpty() }.joinToString("\n") to (kept.size < urls.size)
}
