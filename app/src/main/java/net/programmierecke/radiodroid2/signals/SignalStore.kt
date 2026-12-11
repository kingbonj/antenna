package net.programmierecke.radiodroid2.signals

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.util.Locale
import java.util.concurrent.TimeUnit

internal data class SignalSubscription(
    val source: SignalSource,
    val etag: String,
    val modified: String,
    val next: String,
    val lastSuccess: Long,
    val retryAt: Long,
    val failures: Int,
    val interval: Int,
    val mode: String,
    val keywords: String,
    val lastDigest: Long,
    val expiresAt: Long
)

internal data class SignalArticle(
    val id: String, val feed: String, val publisher: String, val title: String, val url: String,
    val date: Long, val html: String, val text: String, val image: String, val read: Boolean,
    val pinned: Boolean, val offlineBytes: Long, val previous: String, val updatedAt: Long
) {
    val isPageUpdate get() = feed.startsWith(PageWatch.PREFIX)
}

internal data class SignalTopic(
    val id: Long, val title: String, val query: String, val exclude: String, val source: String,
    val alerts: Boolean, val autoSave: Boolean, val groupStories: Boolean
)

internal data class CheckedArticles(val added: List<String>, val topicSaves: Set<String>)

internal data class SignalArticleCursor(val date: Long, val id: String)
internal data class SignalArticlePage(val articles: List<SignalArticle>, val next: SignalArticleCursor?)

internal class SignalStore(context: Context) : SQLiteOpenHelper(context, "signals.db", null, 5) {
    override fun onConfigure(db: SQLiteDatabase) = db.setForeignKeyConstraintsEnabled(true)

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE feeds (
            url TEXT PRIMARY KEY, title TEXT NOT NULL, site TEXT NOT NULL, etag TEXT NOT NULL,
            modified TEXT NOT NULL, next TEXT NOT NULL, lastSuccess INTEGER NOT NULL, retryAt INTEGER NOT NULL DEFAULT 0,
            failures INTEGER NOT NULL DEFAULT 0, interval INTEGER NOT NULL DEFAULT -1,
            mode TEXT NOT NULL DEFAULT 'immediate', keywords TEXT NOT NULL DEFAULT '', lastDigest INTEGER NOT NULL DEFAULT 0,
            followed INTEGER NOT NULL DEFAULT 1, expiresAt INTEGER NOT NULL DEFAULT 0
        )""")
        db.execSQL("""CREATE TABLE articles (
            id TEXT PRIMARY KEY, feed TEXT NOT NULL REFERENCES feeds(url) ON DELETE CASCADE,
            title TEXT NOT NULL, url TEXT NOT NULL, canonical TEXT NOT NULL, date INTEGER NOT NULL, html TEXT NOT NULL,
            text TEXT NOT NULL, image TEXT NOT NULL, read INTEGER NOT NULL DEFAULT 0, pinned INTEGER NOT NULL DEFAULT 0,
            offlineBytes INTEGER NOT NULL DEFAULT 0, savedAt INTEGER NOT NULL DEFAULT 0,
            previous TEXT NOT NULL DEFAULT '', updatedAt INTEGER NOT NULL DEFAULT 0, pending INTEGER NOT NULL DEFAULT 0
        )""")
        db.execSQL("CREATE INDEX signal_feed_date ON articles(feed,date DESC)")
        db.execSQL("CREATE INDEX signal_article_link ON articles(feed,canonical)")
        createTimelineIndexes(db)
        db.execSQL("CREATE VIRTUAL TABLE article_search USING fts4(id, title, body, notindexed=id, tokenize=unicode61)")
        db.execSQL("CREATE TRIGGER signal_delete AFTER DELETE ON articles BEGIN DELETE FROM article_search WHERE id = old.id; END")
        createTopicAndWatchTables(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) db.execSQL("ALTER TABLE feeds ADD COLUMN expiresAt INTEGER NOT NULL DEFAULT 0")
        if (oldVersion < 3) createTopicAndWatchTables(db)
        if (oldVersion < 4) {
            // Reparse followed feeds once so the new artwork fields populate existing articles.
            db.execSQL("UPDATE feeds SET etag='', modified='' WHERE followed=1 AND url NOT LIKE 'page-watch:%'")
        }
        if (oldVersion < 5) createTimelineIndexes(db)
    }

    private fun createTimelineIndexes(db: SQLiteDatabase) {
        db.execSQL("CREATE INDEX signal_timeline_date ON articles(date DESC,id DESC)")
        db.execSQL("CREATE INDEX signal_unread_date ON articles(date DESC,id DESC) WHERE read=0")
    }

    private fun createTopicAndWatchTables(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE signal_topics (
            id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, query TEXT NOT NULL, excluded TEXT NOT NULL,
            source TEXT NOT NULL, alerts INTEGER NOT NULL, autoSave INTEGER NOT NULL, groupStories INTEGER NOT NULL
        )""")
        db.execSQL("""CREATE TABLE page_watches (
            source TEXT PRIMARY KEY REFERENCES feeds(url) ON DELETE CASCADE, url TEXT NOT NULL,
            selector TEXT NOT NULL, snapshot TEXT NOT NULL
        )""")
    }

    fun topics(): List<SignalTopic> = readableDatabase.query(
        "signal_topics", null, null, null, null, null, "title COLLATE NOCASE"
    ).use { rows -> generateSequence { if (rows.moveToNext()) rows.topic() else null }.toList() }

    fun topic(id: Long): SignalTopic? = readableDatabase.query(
        "signal_topics", null, "id=?", arrayOf(id.toString()), null, null, null
    ).use { if (it.moveToFirst()) it.topic() else null }

    fun saveTopic(topic: SignalTopic): Long {
        require(searchWords(topic.query).isNotEmpty())
        val values = ContentValues().apply {
            put("title", topic.title)
            put("query", topic.query)
            put("excluded", topic.exclude)
            put("source", topic.source)
            put("alerts", topic.alerts)
            put("autoSave", topic.autoSave)
            put("groupStories", topic.groupStories)
        }
        if (topic.id == 0L) return writableDatabase.insertOrThrow("signal_topics", null, values)
        return if (writableDatabase.update("signal_topics", values, "id=?", arrayOf(topic.id.toString())) > 0)
            topic.id else 0
    }

    fun deleteTopic(id: Long) {
        writableDatabase.delete("signal_topics", "id=?", arrayOf(id.toString()))
    }

    fun pageWatch(source: String): PageWatch? = readableDatabase.query(
        "page_watches", null, "source=?", arrayOf(source), null, null, null
    ).use { if (it.moveToFirst()) PageWatch(source, it.string("url"), it.string("selector"), it.string("snapshot")) else null }

    fun subscribePage(preview: PagePreview, choice: PageChoice, title: String, expiresAt: Long): String = write { db ->
        val key = PageWatch.PREFIX + SignalFeedClient.hash("${preview.url}\n${choice.selector}")
        val feed = SignalFeed(SignalSource(key, title, preview.url), emptyList(),
            etag = preview.etag, modified = preview.modified)
        if (subscribe(feed, expiresAt = expiresAt)) {
            db.replaceOrThrow("page_watches", null, ContentValues().apply {
                put("source", key)
                put("url", preview.url)
                put("selector", choice.selector)
                put("snapshot", choice.text)
            })
        }
        key
    }

    fun subscriptions(): List<SignalSubscription> = readableDatabase.query(
        "feeds", null, "followed=1", null, null, null, "title COLLATE NOCASE"
    ).use { rows -> generateSequence { if (rows.moveToNext()) rows.subscription() else null }.toList() }

    fun subscription(url: String): SignalSubscription? = readableDatabase.query(
        "feeds", null, "url=? AND followed=1", arrayOf(url), null, null, null
    ).use { if (it.moveToFirst()) it.subscription() else null }

    fun subscribe(feed: SignalFeed, previewed: Boolean = true, expiresAt: Long = 0): Boolean = write { db ->
        val source = feed.source
        val result = db.insertWithOnConflict("feeds", null, ContentValues().apply {
            put("url", source.url)
            put("title", source.title.ifBlank { source.url })
            put("site", source.site)
            put("etag", feed.etag)
            put("modified", feed.modified)
            put("next", feed.next)
            put("lastSuccess", if (previewed) System.currentTimeMillis() else 0L)
            put("expiresAt", expiresAt)
        }, SQLiteDatabase.CONFLICT_IGNORE)
        if (result == -1L) {
            val resumed = db.update("feeds", ContentValues().apply {
                put("followed", 1)
                put("lastSuccess", if (previewed) System.currentTimeMillis() else 0L)
                put("etag", feed.etag)
                put("modified", feed.modified)
                put("next", feed.next)
                put("retryAt", 0)
                put("failures", 0)
                put("expiresAt", expiresAt)
            }, "url=? AND followed=0", arrayOf(source.url))
            if (resumed == 0) return@write false
        }
        insertEntries(db, source.url, feed.entries, false, false)
        true
    }

    fun configure(url: String, title: String, interval: Int, mode: String, keywords: String,
                  expiresAt: Long? = null) = write { db ->
        val old = subscription(url) ?: return@write
        db.update("feeds", ContentValues().apply {
            put("title", title.ifBlank { old.source.title })
            put("interval", interval)
            put("mode", mode)
            put("keywords", keywords)
            if (expiresAt != null) put("expiresAt", expiresAt)
            if (mode != old.mode && mode == "digest") put("lastDigest", System.currentTimeMillis())
        }, "url=?", arrayOf(url))
        if (mode != old.mode) db.update("articles", ContentValues().apply { put("pending", 0) },
            "feed=?", arrayOf(url))
    }

    fun unsubscribe(urls: Collection<String>): List<String> = write { db ->
        urls.distinct().flatMap { removeSubscription(db, it) }
    }

    fun expireSubscriptions(now: Long): List<String>? = write { db ->
        val urls = db.query("feeds", arrayOf("url"), "followed=1 AND expiresAt>0 AND expiresAt<=?",
            arrayOf(now.toString()), null, null, null).use { rows ->
            generateSequence { if (rows.moveToNext()) rows.getString(0) else null }.toList()
        }
        if (urls.isEmpty()) null else urls.flatMap { removeSubscription(db, it) }
    }

    private fun removeSubscription(db: SQLiteDatabase, url: String): List<String> {
        val ids = db.query("articles", arrayOf("id"), "feed=?", arrayOf(url), null, null, null).use { rows ->
            generateSequence { if (rows.moveToNext()) rows.getString(0) else null }.toList()
        }
        db.delete("articles", "feed=? AND offlineBytes=0 AND pinned=0", arrayOf(url))
        db.update("articles", ContentValues().apply { put("pending", 0) }, "feed=?", arrayOf(url))
        val removed = db.delete("feeds", "url=? AND NOT EXISTS (SELECT 1 FROM articles WHERE feed=?)", arrayOf(url, url))
        if (removed == 0) db.update("feeds", ContentValues().apply {
            put("followed", 0)
            put("expiresAt", 0L)
        }, "url=?", arrayOf(url))
        return ids
    }

    fun checked(url: String, feed: SignalFeed?, alerts: Boolean, snapshot: String? = null): CheckedArticles = write { db ->
        val subscription = subscription(url) ?: return@write CheckedArticles(emptyList(), emptySet())
        db.update("feeds", ContentValues().apply {
            put("lastSuccess", System.currentTimeMillis())
            put("retryAt", 0)
            put("failures", 0)
            if (feed != null) {
                put("etag", feed.etag)
                put("modified", feed.modified)
                if (feed.next.isNotEmpty()) put("next", feed.next)
            }
        }, "url=?", arrayOf(url))
        if (snapshot != null) db.update("page_watches", ContentValues().apply { put("snapshot", snapshot) },
            "source=?", arrayOf(url))
        val entries = feed?.entries.orEmpty()
        val matches = when {
            !alerts || subscription.lastSuccess == 0L || subscription.mode == "silent" -> emptySet()
            subscription.mode == "rules" -> {
                val words = subscription.keywords.split(',').map(String::trim).filter(String::isNotEmpty)
                entries.filter { entry -> words.any { entry.title.contains(it, true) || entry.text.contains(it, true) } }
                    .mapTo(hashSetOf()) { it.key }
            }
            else -> entries.mapTo(hashSetOf()) { it.key }
        }
        val added = insertEntries(db, url, entries, true, subscription.mode == "digest", matches)
        val saves = linkedSetOf<String>()
        if (added.isNotEmpty()) {
            val rules = topics().filter { (it.source.isEmpty() || it.source == url) && (it.autoSave || alerts && it.alerts) }
            val pending = linkedSetOf<String>()
            for (rule in rules) {
                val where = mutableListOf("a.id IN (${added.joinToString(",") { "?" }})")
                val args = added.toMutableList()
                filterTopic(rule, where, args)
                val ids = db.rawQuery("SELECT a.id FROM articles a WHERE ${where.joinToString(" AND ")}",
                    args.toTypedArray()).use { rows ->
                    generateSequence { if (rows.moveToNext()) rows.getString(0) else null }.toList()
                }
                if (rule.autoSave) saves.addAll(ids)
                if (alerts && rule.alerts && subscription.lastSuccess != 0L) pending.addAll(ids)
            }
            if (pending.isNotEmpty()) db.update("articles", ContentValues().apply { put("pending", 1) },
                "id IN (${pending.joinToString(",") { "?" }})", pending.toTypedArray())
        }
        CheckedArticles(added, saves)
    }

    fun failed(feed: SignalSubscription, frontOff: Long) {
        val failures = (feed.failures + 1).coerceAtMost(8)
        val delay = TimeUnit.MINUTES.toMillis(5L shl (failures - 1)).coerceAtMost(DAY)
        writableDatabase.update("feeds", ContentValues().apply {
            put("failures", failures)
            put("retryAt", System.currentTimeMillis() + maxOf(delay, frontOff.coerceAtMost(DAY)))
        }, "url=?", arrayOf(feed.source.url))
    }

    fun archive(url: String, requested: String, feed: SignalFeed) = write { db ->
        if (subscription(url)?.next != requested) return@write
        db.update("feeds", ContentValues().apply {
            put("next", feed.next.takeUnless { it == requested || it == url }.orEmpty())
        }, "url=?", arrayOf(url))
        insertEntries(db, url, feed.entries, false, false)
    }

    fun article(id: String): SignalArticle? = articles("a.id=?", listOf(id), 1).firstOrNull()

    fun articles(feed: String?, saved: Boolean, query: String, unread: Boolean = false,
                 includeUnfollowedSaved: Boolean = false, topic: SignalTopic? = null): List<SignalArticle> {
        val (where, args) = articleFilter(feed, saved, query, unread, includeUnfollowedSaved, topic)
        return articles(where.joinToString(" AND ") { "($it)" }, args, 240)
    }

    fun timeline(feed: String?, unread: Boolean, includeUnfollowedSaved: Boolean,
                 after: SignalArticleCursor? = null): SignalArticlePage {
        val (where, args) = articleFilter(feed, false, "", unread, includeUnfollowedSaved, null)
        if (after != null) {
            where += "a.date<=? AND (a.date<? OR (a.date=? AND a.id<?))"
            val date = after.date.toString()
            args.addAll(listOf(date, date, date, after.id))
        }
        val fetched = articles(where.joinToString(" AND ") { "($it)" }, args, PAGE_SIZE + 1, includePreview = false)
        val items = fetched.take(PAGE_SIZE)
        val next = if (fetched.size > PAGE_SIZE) items.last().let { SignalArticleCursor(it.date, it.id) } else null
        return SignalArticlePage(items, next)
    }

    private fun articleFilter(feed: String?, saved: Boolean, query: String, unread: Boolean,
                              includeUnfollowedSaved: Boolean, topic: SignalTopic?):
        Pair<MutableList<String>, MutableList<String>> {
        val where = mutableListOf<String>()
        val args = mutableListOf<String>()
        if (feed != null) {
            where += "a.feed=?"
            args += feed
        }
        where += when {
            saved -> "a.pinned=1 OR a.offlineBytes>0"
            includeUnfollowedSaved -> "f.followed=1 OR a.pinned=1 OR a.offlineBytes>0"
            else -> "f.followed=1"
        }
        if (unread) where += "a.read=0"
        if (topic != null) filterTopic(topic, where, args)
        val words = searchWords(query)
        if (words.isNotEmpty()) {
            where += "a.id IN (SELECT id FROM article_search WHERE article_search MATCH ?)"
            args += words.joinToString(" ") { "\"$it*\"" }
        }
        return where to args
    }

    private fun filterTopic(topic: SignalTopic, where: MutableList<String>, args: MutableList<String>) {
        if (topic.source.isNotEmpty()) {
            where += "a.feed=?"
            args += topic.source
        }
        where += "a.id IN (SELECT id FROM article_search WHERE article_search MATCH ?)"
        args += searchWords(topic.query).joinToString(" ") { "\"$it*\"" }
        val exclusions = searchWords(topic.exclude)
        if (exclusions.isNotEmpty()) {
            where += "a.id NOT IN (SELECT id FROM article_search WHERE article_search MATCH ?)"
            args += exclusions.joinToString(" OR ") { "\"$it*\"" }
        }
    }

    fun related(story: SignalArticle): List<SignalArticle> =
        articles("a.id!=? AND a.date>=? AND a.date<=?", listOf(story.id, (story.date - 3 * DAY).toString(),
            (story.date + 3 * DAY).toString()), 120).filter { sameStory(story, it) }.take(8)

    fun relatedSearch(query: String, candidates: List<SignalArticle>): List<SignalArticle> {
        val terms = headlineWords(query).take(8)
        if (terms.size < 2) return emptyList()
        val documents = candidates.take(160).map { it to headlineWords(it.title + " " + it.text) }
        val synonyms = terms.associateWith { term ->
            val matching = documents.filter { term in it.second }
            matching.flatMap { it.second }.filter { it !in terms }.groupingBy { it }.eachCount()
                .filterValues { it >= 2 }.entries.sortedByDescending { it.value }.take(5).map { it.key }.toSet()
        }
        return documents.map { (article, words) ->
            val score = terms.sumOf { term ->
                when {
                    term in words -> 3
                    synonyms.getValue(term).any { it in words } -> 1
                    else -> 0
                }
            }
            article to score
        }.filter { (_, score) -> score >= terms.size + 2 }
            .sortedByDescending { it.second }.take(12).map { it.first }
    }

    fun markRead(id: String, read: Boolean) {
        writableDatabase.update("articles", ContentValues().apply {
            put("read", if (read) 1 else 0)
            if (read) put("pending", 0)
        }, "id=?", arrayOf(id))
    }

    fun markAllRead(feed: String?, alertIds: List<String>): Pair<Int, Set<String>> = write { db ->
        val scope = if (feed == null) "feed IN (SELECT url FROM feeds WHERE followed=1)"
            else "feed IN (SELECT url FROM feeds WHERE followed=1 AND url=?)"
        val args = listOfNotNull(feed)
        val count = db.update("articles", ContentValues().apply {
            put("read", 1)
            put("pending", 0)
        }, "$scope AND read=0", args.toTypedArray())
        db.update("articles", ContentValues().apply { put("pending", 0) }, "$scope AND pending!=0", args.toTypedArray())
        val alerts = if (alertIds.isEmpty()) emptySet() else db.query(
            "articles", arrayOf("id"), "$scope AND id IN (${alertIds.joinToString(",") { "?" }})",
            (args + alertIds).toTypedArray(), null, null, null
        ).use { rows -> generateSequence { if (rows.moveToNext()) rows.getString(0) else null }.toSet() }
        count to alerts
    }

    fun storeOffline(id: String, bytes: Long, pin: Boolean?, now: Long = System.currentTimeMillis()): Boolean =
        writableDatabase.update("articles", ContentValues().apply {
            put("offlineBytes", bytes)
            put("savedAt", now)
            if (pin != null) put("pinned", if (pin) 1 else 0)
        }, "id=?", arrayOf(id)) > 0

    fun offlineEntries(): List<Pair<String, Long>> = readableDatabase.query("articles", arrayOf("id", "offlineBytes"),
        "offlineBytes>0", null, null, null, "pinned DESC, savedAt DESC").use { rows ->
        generateSequence { if (rows.moveToNext()) rows.getString(0) to rows.getLong(1) else null }.toList()
    }

    fun pending(now: Long): List<SignalArticle> = articles(
        "a.pending=1 OR (a.pending=2 AND f.lastDigest<=?)", listOf((now - DAY).toString()), 100)

    fun delivered(items: List<SignalArticle>, now: Long) = write { db ->
        items.forEach { item ->
            db.update("articles", ContentValues().apply { put("pending", 0) }, "id=?", arrayOf(item.id))
            db.update("feeds", ContentValues().apply { put("lastDigest", now) },
                "url=? AND mode='digest'", arrayOf(item.feed))
        }
    }

    fun prune() {
        writableDatabase.execSQL("""DELETE FROM articles WHERE pinned=0 AND pending=0 AND offlineBytes=0 AND id NOT IN
            (SELECT id FROM articles ORDER BY date DESC LIMIT 2400)""")
    }

    private fun articles(where: String, args: List<String>, limit: Int, includePreview: Boolean = true): List<SignalArticle> {
        val content = when {
            limit == 1 -> "a.html,a.text,a.previous"
            includePreview -> "'' AS html,substr(a.text,1,220) AS text,'' AS previous"
            else -> "'' AS html,'' AS text,'' AS previous"
        }
        return readableDatabase.rawQuery("""SELECT a.id,a.feed,f.title AS publisher,a.title,a.url,a.date,$content,a.image,
            a.read,a.pinned,a.offlineBytes,a.updatedAt FROM articles a
            JOIN feeds f ON a.feed=f.url ${if (where.isEmpty()) "" else "WHERE $where"}
            ORDER BY a.date DESC,a.id DESC LIMIT $limit""", args.toTypedArray()).use { rows ->
            generateSequence { if (rows.moveToNext()) rows.article() else null }.toList()
        }
    }

    private fun insertEntries(db: SQLiteDatabase, feed: String, entries: List<SignalEntry>, update: Boolean,
                              digest: Boolean, matches: Set<String> = emptySet()): List<String> {
        val ids = mutableListOf<String>()
        for (entry in entries.distinctBy { it.key }) {
            val canonical = SignalFeedClient.articleKey(entry.url)
            val hash = SignalFeedClient.hash("$feed\n${entry.key}")
            val id = if (canonical.isEmpty() || feed.startsWith(PageWatch.PREFIX) || article(hash) != null) hash
            else db.query("articles", arrayOf("id"), "feed=? AND canonical=?", arrayOf(feed, canonical),
                null, null, null, "1").use { if (it.moveToFirst()) it.getString(0) else hash }
            val old = article(id)
            if (old != null && (!update || (old.title == entry.title && old.html == entry.html &&
                        old.url == entry.url && old.image == entry.image))) continue
            val values = ContentValues().apply {
                put("title", entry.title)
                put("url", entry.url)
                put("canonical", canonical)
                put("html", entry.html)
                put("text", entry.text)
                put("image", entry.image)
                if (old == null) {
                    put("date", entry.date.takeIf { it > 0 } ?: System.currentTimeMillis())
                    put("id", id)
                    put("feed", feed)
                    if (entry.key in matches) put("pending", if (digest) 2 else 1)
                } else if (old.text != entry.text || old.title != entry.title) {
                    put("previous", old.text.take(16_000))
                    put("updatedAt", System.currentTimeMillis())
                }
            }
            if (old == null) {
                db.insertOrThrow("articles", null, values)
                ids += id
            } else {
                db.update("articles", values, "id=?", arrayOf(id))
                db.delete("article_search", "id=?", arrayOf(id))
            }
            db.insertOrThrow("article_search", null, ContentValues().apply {
                put("id", id)
                put("title", entry.title)
                put("body", entry.text)
            })
        }
        return ids
    }

    private inline fun <T> write(action: (SQLiteDatabase) -> T): T {
        val db = writableDatabase
        db.beginTransaction()
        try {
            return action(db).also { db.setTransactionSuccessful() }
        } finally {
            db.endTransaction()
        }
    }

    private fun Cursor.string(column: String) = getString(getColumnIndexOrThrow(column))
    private fun Cursor.long(column: String) = getLong(getColumnIndexOrThrow(column))

    private fun Cursor.subscription() = SignalSubscription(SignalSource(string("url"), string("title"), string("site")),
        string("etag"), string("modified"), string("next"), long("lastSuccess"), long("retryAt"), long("failures").toInt(),
        long("interval").toInt(), string("mode"), string("keywords"), long("lastDigest"), long("expiresAt"))

    private fun Cursor.article() = SignalArticle(string("id"), string("feed"), string("publisher"), string("title"),
        string("url"), long("date"), string("html"), string("text"), string("image"), long("read") != 0L,
        long("pinned") != 0L, long("offlineBytes"), string("previous"), long("updatedAt"))

    private fun Cursor.topic() = SignalTopic(long("id"), string("title"), string("query"), string("excluded"),
        string("source"), long("alerts") != 0L, long("autoSave") != 0L, long("groupStories") != 0L)

    companion object {
        internal const val PAGE_SIZE = 40
        val DAY = TimeUnit.DAYS.toMillis(1)
        private val WORD = Regex("[\\p{L}\\p{N}]+")

        fun searchWords(query: String) = WORD.findAll(query).map { it.value.lowercase(Locale.ROOT) }.take(12).toList()
        private val common = setOf("about", "after", "from", "have", "into", "more", "that", "their",
            "there", "these", "this", "what", "when", "where", "will", "with", "your")

        fun sameStory(a: SignalArticle, b: SignalArticle): Boolean {
            if (a.feed == b.feed || a.isPageUpdate || b.isPageUpdate) return false
            val link = SignalFeedClient.articleKey(a.url)
            if (link.isNotEmpty() && link == SignalFeedClient.articleKey(b.url)) return true
            val left = headlineWords(a.title)
            val right = headlineWords(b.title)
            val shared = left.intersect(right).size
            return shared >= 3 && shared * 5 >= (left.size + right.size - shared) * 4
        }

        private fun headlineWords(title: String) = WORD.findAll(title.lowercase(Locale.ROOT)).map { it.value }
            .filter { it.length >= 4 && it !in common }.toSet()
    }
}
