package net.programmierecke.radiodroid2.signals

import android.text.SpannableStringBuilder
import androidx.core.text.HtmlCompat

internal object SignalArticleText {
    private val images = Regex("<img\\b[^>]*>", RegexOption.IGNORE_CASE)
    private val trailingLineSpaces = Regex("[ \\t]+(?=\\n)")

    fun formatted(html: String): CharSequence {
        val text = HtmlCompat.fromHtml(html.replace(images, ""), HtmlCompat.FROM_HTML_SEPARATOR_LINE_BREAK_LIST_ITEM)
        val spaces = trailingLineSpaces.findAll(text).map { it.range }.toList()
        if (spaces.isEmpty()) return text
        return SpannableStringBuilder(text).apply {
            for (range in spaces.asReversed()) delete(range.first, range.last + 1)
        }
    }

    fun plain(html: String) = formatted(html).toString().trim()
}
