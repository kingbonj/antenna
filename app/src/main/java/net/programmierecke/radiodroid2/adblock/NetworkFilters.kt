package net.programmierecke.radiodroid2.adblock

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.Reader
import java.util.Locale

internal enum class YouTubeSite(val host: String) {
    VIDEO("www.youtube.com"), MUSIC("music.youtube.com");

    val page: HttpUrl = "https://$host/".toHttpUrl()
    val mask: Int get() = 1 shl ordinal
}

internal enum class RequestKind {
    DOCUMENT, XMLHTTPREQUEST, SCRIPT, MEDIA, IMAGE, PING, OTHER,
    FONT, STYLESHEET, SUBDOCUMENT, WEBSOCKET, OBJECT;

    val mask: Int get() = 1 shl ordinal
}

internal data class YouTubeRequest(val site: YouTubeSite, val kind: RequestKind)

/** The URL-blocking subset of ABP. Cosmetic filters, snippets, rewrites and regex rules are inert. */
internal class NetworkFilters private constructor(
    private val hosts: Map<String, List<Rule>>,
    private val tokens: Map<Int, List<Rule>>,
    private val short: List<Rule>,
    private val siteExceptions: Int,
    val size: Int
) {
    enum class Decision { NONE, BLOCK, ALLOW, IMPORTANT }

    fun decide(url: HttpUrl, request: YouTubeRequest): Decision {
        val value = url.toString()
        val lower = value.lowercase(Locale.ROOT)
        val sameSite = (url.topPrivateDomain() ?: url.host) == "youtube.com"
        val port = if (url.port == HttpUrl.defaultPort(url.scheme)) "" else ":" + url.port
        val tail = port + url.encodedPath + (url.encodedQuery?.let { "?$it" } ?: "")
        val lowerTail = tail.lowercase(Locale.ROOT)
        var result = if (siteExceptions and request.site.mask != 0) Decision.ALLOW else Decision.NONE

        fun inspect(rules: List<Rule>?, scoped: Boolean) {
            rules?.forEach { rule ->
                if (rule.decision.ordinal <= result.ordinal || !rule.applies(request, sameSite)) return@forEach
                val target = if (scoped) {
                    if (rule.matchCase) tail else lowerTail
                } else if (rule.matchCase) value else lower
                if (globMatches(rule.pattern, target)) result = rule.decision
            }
        }

        var host = url.host
        while (host.isNotEmpty() && result != Decision.IMPORTANT) {
            inspect(hosts[host], true)
            host = host.substringAfter('.', "")
        }
        if (result == Decision.IMPORTANT) return result
        inspect(short, false)
        val seen = HashSet<Int>()
        for (index in 0..lower.length - 3) {
            val token = tokenAt(lower, index)
            if (tokens.containsKey(token) && seen.add(token)) inspect(tokens[token], false)
            if (result == Decision.IMPORTANT) break
        }
        return result
    }

    private data class Rule(
        val host: String?,
        val pattern: String,
        val decision: Decision,
        val matchCase: Boolean,
        val sites: Int,
        val types: Int,
        val excludedTypes: Int,
        val thirdParty: Boolean?
    ) {
        fun applies(request: YouTubeRequest, sameSite: Boolean): Boolean =
            sites and request.site.mask != 0 &&
                (types == 0 || types and request.kind.mask != 0) &&
                excludedTypes and request.kind.mask == 0 && (thirdParty == null || thirdParty == !sameSite)
    }

    companion object {
        private const val ALL_SITES = 3
        private val hostPattern = Regex("[a-z0-9-]+(?:\\.[a-z0-9-]+)+")
        private val types = RequestKind.entries.associateBy { it.name.lowercase(Locale.ROOT) }

        fun compile(reader: Reader, exceptionsOnly: Boolean = false): NetworkFilters {
            val hosts = HashMap<String, MutableList<Rule>>()
            val tokens = HashMap<Int, MutableList<Rule>>()
            val short = ArrayList<Rule>()
            val rules = LinkedHashMap<String, Rule>()
            val disabled = HashSet<String>()
            var conditionDepth = 0
            reader.buffered().useLines { lines ->
                lines.forEach { raw ->
                    val line = raw.trim().removePrefix("\uFEFF")
                    if (line.startsWith("!#if ")) conditionDepth++
                    if (line == "!#endif") conditionDepth = (conditionDepth - 1).coerceAtLeast(0)
                    if (conditionDepth > 0 || line.isEmpty() || line.length > 32768 ||
                        line[0] in "!#[<" || '#' in line) return@forEach
                    val options = line.substringAfterLast('$', "").split(',')
                    if ("badfilter" in options) {
                        val remaining = options.filterNot { it == "badfilter" }
                        val expression = line.substringBeforeLast('$')
                        disabled.add(if (remaining.isEmpty()) expression else expression + "$" + remaining.joinToString(","))
                        return@forEach
                    }
                    if (exceptionsOnly && !line.startsWith("@@")) return@forEach
                    parse(line)?.let { rules[line] = it }
                }
            }
            var siteExceptions = 0
            var count = 0
            for ((line, rule) in rules) {
                if (line in disabled) continue
                if (rule.decision == Decision.ALLOW && rule.types and RequestKind.DOCUMENT.mask != 0) {
                    for (site in YouTubeSite.entries) {
                        val applies = rule.applies(YouTubeRequest(site, RequestKind.DOCUMENT), true)
                        val matchingHost = rule.host == null || hostMatches(site.host, rule.host)
                        val origin = if (rule.host == null) site.page.toString() else "/"
                        if (applies && matchingHost && globMatches(rule.pattern, origin)) {
                            siteExceptions = siteExceptions or site.mask
                        }
                    }
                }
                if (rule.host != null) {
                    hosts.getOrPut(rule.host) { ArrayList() }.add(rule)
                } else {
                    val literal = rule.pattern.split('*', '^').maxByOrNull(String::length).orEmpty()
                    if (literal.length < 3) short.add(rule)
                    else tokens.getOrPut(tokenAt(literal.lowercase(Locale.ROOT), 0)) { ArrayList() }.add(rule)
                }
                count++
            }
            return NetworkFilters(hosts, tokens, short, siteExceptions, count)
        }

        private fun parse(line: String): Rule? {
            val allow = line.startsWith("@@")
            val body = line.removePrefix("@@")
            var pattern = body.substringBeforeLast('$', body)
            // Do not interpret regex filters as literal patterns.
            if (pattern.startsWith('/') && pattern.endsWith('/')) return null
            if (pattern.isBlank() || pattern.length > 2048 || pattern.any(Char::isWhitespace)) return null

            var decision = if (allow) Decision.ALLOW else Decision.BLOCK
            var includeTypes = 0
            var excludeTypes = 0
            var matchCase = false
            var sites = ALL_SITES
            var thirdParty: Boolean? = null
            val options = body.substringAfterLast('$', "")
            if (options.isNotEmpty()) for (option in options.split(',')) {
                val kind = types[option.removePrefix("~")]
                when {
                    kind != null -> {
                        if (option[0] == '~') excludeTypes = excludeTypes or kind.mask
                        else includeTypes = includeTypes or kind.mask
                    }
                    option == "match-case" -> matchCase = true
                    option == "important" && !allow -> decision = Decision.IMPORTANT
                    option == "third-party" -> thirdParty = true
                    option == "~third-party" -> thirdParty = false
                    option.startsWith("domain=") -> sites = sites and siteMask(option.substringAfter('='))
                    else -> return null
                }
            }
            if (sites == 0) return null

            val host: String?
            val startsAtAnchor = pattern.startsWith('|')
            val endsAtAnchor = pattern.endsWith('|')
            if (pattern.startsWith("||")) {
                val bodyPattern = pattern.removePrefix("||")
                val hostPart = bodyPattern.takeWhile { it.isLetterOrDigit() || it == '.' || it == '-' }
                host = hostPart.lowercase(Locale.ROOT).takeIf(hostPattern::matches) ?: return null
                pattern = bodyPattern.substring(hostPart.length).removeSuffix("|")
                if (pattern.startsWith('*')) return null  // Wildcards within host names need a browser-style matcher.
            } else {
                host = null
                pattern = pattern.removePrefix("|").removeSuffix("|")
            }
            if (pattern.isBlank() && host == null) return null
            if (!matchCase) pattern = pattern.lowercase(Locale.ROOT)
            if (!startsAtAnchor) pattern = "*" + pattern
            if (!endsAtAnchor) pattern += "*"
            return Rule(host, pattern, decision, matchCase, sites, includeTypes, excludeTypes, thirdParty)
        }

        private fun siteMask(value: String): Int {
            var include = 0
            var exclude = 0
            var restricted = false
            for (item in value.split('|')) {
                if (item.isEmpty()) continue
                val domain = item.removePrefix("~").lowercase(Locale.ROOT)
                val negative = item.startsWith('~')
                if (!negative) restricted = true
                for (site in YouTubeSite.entries) {
                    if (!hostMatches(site.host, domain)) continue
                    if (negative) exclude = exclude or site.mask
                    else include = include or site.mask
                }
            }
            return (if (restricted) include else ALL_SITES) and exclude.inv()
        }

        private fun hostMatches(host: String, domain: String) = host == domain || host.endsWith(".$domain")

        private fun tokenAt(text: String, i: Int): Int =
            (text[i].code * 65599 + text[i + 1].code) * 65599 + text[i + 2].code

        // Only * and ^ are special. Avoid evaluating executable regular expressions from subscriptions.
        private fun globMatches(pattern: String, value: String): Boolean {
            var p = 0
            var v = 0
            var star = -1
            var retry = 0
            while (v < value.length) {
                val part = pattern.getOrNull(p)
                when {
                    part == '*' -> {
                        star = p++
                        retry = v
                    }
                    part == value[v] || part == '^' && isSeparator(value[v]) -> {
                        p++
                        v++
                    }
                    star >= 0 -> {
                        p = star + 1
                        v = ++retry
                    }
                    else -> return false
                }
            }
            while (p < pattern.length && (pattern[p] == '*' || pattern[p] == '^')) p++
            return p == pattern.length
        }

        private fun isSeparator(character: Char): Boolean =
            character !in 'a'..'z' && character !in 'A'..'Z' && character !in '0'..'9' &&
                character !in "_-.%"
    }
}
