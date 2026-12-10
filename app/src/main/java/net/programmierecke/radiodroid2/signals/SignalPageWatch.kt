package net.programmierecke.radiodroid2.signals

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.select.NodeTraversor
import org.jsoup.select.NodeVisitor
import java.io.IOException

internal data class PageChoice(val selector: String, val text: String)

internal data class PagePreview(
    val url: String, val title: String, val etag: String, val modified: String,
    val choices: List<PageChoice>
)

internal data class PageWatch(val source: String, val url: String, val selector: String, val text: String) {
    companion object {
        const val PREFIX = "page-watch:"
    }
}

internal data class PageSnapshot(val text: String, val etag: String, val modified: String)

internal data class PageDiff(val added: List<String>, val removed: List<String>) {
    val changed get() = added.isNotEmpty() || removed.isNotEmpty()
}

internal object SignalPageWatch {
    private const val SECTIONS = "main, [role=main], article, section, ul, ol, table, div[id]"
    private val whitespace = Regex("[\\s\\u00a0]+")

    fun preview(html: String, url: String, etag: String, modified: String): PagePreview {
        val page = document(html, url)
        val choices = (page.select(SECTIONS).asSequence().take(100) + sequenceOf(page.body()))
            .map { PageChoice(it.cssSelector(), extract(it)) }
            .filter { it.text.isNotBlank() }
            .distinctBy(PageChoice::text)
            .take(20).toList()
        return PagePreview(url, page.title().ifBlank { url }.take(200), etag, modified, choices)
    }

    fun snapshot(html: String, url: String, selector: String): String {
        val section = document(html, url).selectFirst(selector) ?: throw IOException("Watched section moved")
        return extract(section).ifBlank { throw IOException("Watched section is empty") }
    }

    private fun document(html: String, url: String) = Jsoup.parse(html, url).apply {
        select("script, style, iframe, form, nav, footer, aside, dialog, [role=navigation], [hidden]").remove()
    }

    private fun extract(section: Element): String {
        val lines = mutableListOf<String>()
        val line = StringBuilder()
        var length = 0
        fun flush() {
            val text = line.toString().replace(whitespace, " ").trim()
            line.setLength(0)
            if (text.isNotEmpty() && lines.size < 350 && length < 50_000) {
                lines.add(text.take(50_000 - length))
                length += lines.last().length + 1
            }
        }
        NodeTraversor.traverse(object : NodeVisitor {
            override fun head(node: Node, depth: Int) {
                when {
                    node is Element && (node.tag().isBlock || node.normalName() == "br") -> flush()
                    node is TextNode && line.length < 50_000 -> line.append(node.wholeText.take(50_000 - line.length))
                }
            }

            override fun tail(node: Node, depth: Int) {
                if (node is Element && node.tag().isBlock) flush()
            }
        }, section)
        flush()
        return lines.joinToString("\n")
    }

    fun diff(previous: String, current: String): PageDiff {
        val before = previous.lines()
        val after = current.lines()
        fun missing(from: List<String>, inOther: List<String>): List<String> {
            val counts = inOther.groupingBy { it }.eachCount().toMutableMap()
            return from.filter { line ->
                val count = counts[line] ?: 0
                if (count > 0) counts[line] = count - 1
                count == 0 && line.isNotBlank()
            }
        }
        return PageDiff(missing(after, before), missing(before, after))
    }
}
