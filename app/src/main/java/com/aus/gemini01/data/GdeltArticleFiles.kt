package com.aus.gemini01.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.io.InputStream
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream

private const val ARTICLE_FILES_URL =
    "https://storage.googleapis.com/data.gdeltproject.org/gdeltv3/gal/"
private const val FILE_INTERVAL_MINUTES = 15L
private const val FILE_PUBLISH_DELAY_MINUTES = 3L
private const val FILES_PER_FEED = 4

/** Two hours of news: how far back to look when an hour of it is not enough. */
internal const val MAX_ARTICLE_FILES = 8
private const val MAX_FILE_CHARS = 16_000_000
private const val MIN_TITLE_WORDS = 5
private val MAX_ARTICLE_AGE: Duration = Duration.ofHours(24)

/** One line of a GDELT Article List file. Its image and author fields are deliberately not read. */
@Serializable
internal data class GdeltFileRow(
    val date: String = "",
    val url: String = "",
    val domain: String = "",
    val outletName: String = "",
    val title: String = "",
    /** Only used to match categories and searches. It is never shown, stored or sent anywhere. */
    val desc: String = "",
    val lang: String = ""
)

internal data class GdeltFileArticle(
    val article: Article,
    val searchText: String,
    val isUsOutlet: Boolean
)

/**
 * Recent English headlines from the GDELT Article List: static files that GDELT publishes
 * every 15 minutes. Unlike the DOC search API they are not rate-limited, but they can
 * only be filtered on the device.
 *
 * [openFile] returns null when a file does not exist, which is normal for a quiet or
 * late quarter hour. A published file never changes, so each one is read only once.
 */
internal class GdeltArticleFiles(
    private val now: () -> Instant = Instant::now,
    private val openFile: (name: String) -> InputStream? = ::openArticleFile
) {
    private val mutex = Mutex()
    private val files = mutableMapOf<String, List<GdeltFileArticle>>()

    /** Newest first. Throws [IOException] only when no file could be read at all. */
    suspend fun recentArticles(
        fileCount: Int = FILES_PER_FEED,
        usOutletsOnly: Boolean = true
    ): List<GdeltFileArticle> = mutex.withLock {
        val current = now()
        val names = articleFileNames(current, fileCount)
        val results = withContext(Dispatchers.IO) {
            coroutineScope {
                names.filterNot(files::containsKey)
                    .map { name -> async { name to runCatchingIo { openFile(name)?.use(::readRows) } } }
                    .awaitAll()
            }
        }
        results.forEach { (name, rows) -> rows.getOrNull()?.let { files[name] = it } }
        files.keys.retainAll(articleFileNames(current, MAX_ARTICLE_FILES).toSet())

        val available = names.mapNotNull(files::get)
        if (available.isEmpty()) results.firstNotNullOfOrNull { it.second.exceptionOrNull() }?.let { throw it }

        val oldest = current.minus(MAX_ARTICLE_AGE)
        available.flatten()
            // Before removing duplicates, so a listed outlet's copy is not lost to another site's.
            .filter { it.isUsOutlet || !usOutletsOnly }
            .map { it to Instant.parse(it.article.publishedAt) }
            .filter { (_, date) -> date in oldest..current }
            .sortedByDescending { (_, date) -> date }
            .map { (row, _) -> row }
            .distinctBy { it.article.url }
            // Sister stations publish the same story under the same headline.
            .distinctBy { it.article.title.lowercase(Locale.ROOT) }
    }

    private fun readRows(input: InputStream): List<GdeltFileArticle> {
        var chars = 0L
        return GZIPInputStream(input).bufferedReader().lineSequence()
            .takeWhile { line ->
                chars += line.length
                chars <= MAX_FILE_CHARS
            }
            .mapNotNull(::parseArticleFileRow)
            .toList()
    }

    private inline fun <T> runCatchingIo(block: () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: IOException) {
        Result.failure(e)
    }
}

/** Files appear a few minutes after :01, :16, :31 and :46 UTC. Newest first. */
internal fun articleFileNames(now: Instant, count: Int): List<String> {
    val published = now.minus(FILE_PUBLISH_DELAY_MINUTES + 1, ChronoUnit.MINUTES)
    val intervalSeconds = FILE_INTERVAL_MINUTES * 60
    val latest = published.epochSecond / intervalSeconds * intervalSeconds + 60
    val format = DateTimeFormatter.ofPattern("yyyyMMddHHmmss", Locale.ROOT).withZone(ZoneOffset.UTC)
    return (0 until count).map { step ->
        "${format.format(Instant.ofEpochSecond(latest - step * intervalSeconds))}.gal.json.gz"
    }
}

private val rowJson = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
}
private val nonArticlePath = Regex("/(tags?|topics?|category|author|people|section)/", RegexOption.IGNORE_CASE)

/** Returns null for anything that does not look like an English news story. */
internal fun parseArticleFileRow(line: String): GdeltFileArticle? {
    if (line.isBlank()) return null
    val row = runCatching { rowJson.decodeFromString<GdeltFileRow>(line) }.getOrNull() ?: return null
    val title = row.title.trim()
    if (row.lang != "en") return null
    if (title.split(' ').size < MIN_TITLE_WORDS || title.startsWith("Tag:")) return null
    if (nonArticlePath.containsMatchIn(row.url)) return null
    val url = com.aus.gemini01.ui.safeArticleUrl(row.url) ?: return null
    val date = runCatching { Instant.parse(row.date) }.getOrNull() ?: return null
    return GdeltFileArticle(
        article = Article(
            source = Source(name = row.outletName.trim().ifBlank { row.domain }),
            title = title,
            url = url,
            publishedAt = date.toString()
        ),
        searchText = "$title ${row.desc}",
        isUsOutlet = isUsOutlet(row.domain)
    )
}

private val categoryPatterns: Map<String, Regex> = mapOf(
    "business" to "business|economy|economic|finance|financial|markets?|stocks?|banks?|inflation|jobs|tariffs?|retail",
    "entertainment" to "entertainment|films?|movies?|music|tv|television|albums?|actors?|actress|celebrity|singer|box office",
    "health" to "health|medicine|medical|hospitals?|disease|vaccines?|cancer|doctors?|flu|patients?",
    "science" to "science|scientists?|researchers?|space|nasa|climate|astronomers?|fossils?|physics",
    "sports" to "sports?|football|soccer|basketball|baseball|hockey|nfl|nba|nhl|mlb|quarterback|playoffs?|touchdowns?",
    "technology" to "technology|tech|software|cybersecurity|ai|artificial intelligence|apps?|smartphones?|chips?|robots?"
).mapValues { (_, words) -> Regex("\\b($words)\\b", RegexOption.IGNORE_CASE) }

internal fun GdeltFileArticle.matchesCategory(category: String): Boolean =
    categoryPatterns[category.lowercase(Locale.ROOT)]?.containsMatchIn(searchText) ?: true

private val searchStopWords = setOf("a", "an", "and", "for", "in", "not", "of", "on", "or", "the", "to")

private fun wordPattern(word: String): Regex {
    val stem = if (word.length > 3 && word.endsWith("s", ignoreCase = true)) word.dropLast(1) else word
    return Regex("(?<![\\p{L}\\p{N}])${Regex.escape(stem)}(e?s)?(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE)
}

/**
 * Stories matching every word of [query], or of any one topic when it is a comma-separated
 * list. Headline matches come first, then listed US outlets, then the newest.
 *
 * With [loose], topics that match nothing are retried on any of their longer words. That
 * suits recommendations, but would be misleading for something the reader typed.
 */
internal fun List<GdeltFileArticle>.search(query: String, loose: Boolean): List<Article> {
    val topics = query.split(',')
        .map { topic ->
            Regex("[\\p{L}\\p{N}]+").findAll(topic).map { it.value }
                .filter { it.lowercase(Locale.ROOT) !in searchStopWords }
                .toList()
        }
        .filter { it.isNotEmpty() }
    val patterns = topics.map { words -> words.map(::wordPattern) }
    fun matches(text: String) = patterns.any { words -> words.all { it.containsMatchIn(text) } }

    val found = filter { matches(it.searchText) }
        .sortedWith(
            compareByDescending<GdeltFileArticle> { matches(it.article.title) }
                .thenByDescending { it.isUsOutlet }
        )
    if (found.isNotEmpty() || !loose) return found.map { it.article }

    val longWords = topics.flatten().filter { it.length >= 4 }.map(::wordPattern)
    return filter { row -> longWords.any { it.containsMatchIn(row.article.title) } }
        .sortedByDescending { it.isUsOutlet }
        .map { it.article }
}

/** The files do not say which country a site is from, so US news means these outlets. */
private val usOutlets: Set<String> = """
    apnews.com npr.org pbs.org cnn.com nbcnews.com cbsnews.com abcnews.go.com abcnews.com foxnews.com
    usatoday.com nytimes.com washingtonpost.com wsj.com latimes.com politico.com thehill.com axios.com
    bloomberg.com cnbc.com forbes.com fortune.com businessinsider.com marketwatch.com time.com newsweek.com
    theatlantic.com vox.com slate.com propublica.org csmonitor.com usnews.com nypost.com nydailynews.com
    chicagotribune.com sfgate.com sfchronicle.com seattletimes.com denverpost.com dallasnews.com
    houstonchronicle.com bostonglobe.com boston.com miamiherald.com startribune.com spokesman.com
    mercurynews.com ocregister.com nj.com oregonlive.com cleveland.com al.com mlive.com baltimoresun.com
    inquirer.com ajc.com tampabay.com orlandosentinel.com nbcchicago.com nbcdfw.com nbcbayarea.com
    nbclosangeles.com nbcsandiego.com nbcconnecticut.com nbcnewyork.com nbcphiladelphia.com
    nbcwashington.com nbcmiami.com nbcboston.com wbur.org kqed.org gothamist.com techcrunch.com
    theverge.com wired.com arstechnica.com engadget.com cnet.com zdnet.com gizmodo.com mashable.com
    scientificamerican.com space.com livescience.com sciencenews.org statnews.com espn.com cbssports.com
    si.com nfl.com nba.com mlb.com bleacherreport.com variety.com hollywoodreporter.com deadline.com
    billboard.com rollingstone.com ew.com people.com
""".split(Regex("\\s+")).filter { it.isNotBlank() }.toSet()

internal fun isUsOutlet(domain: String): Boolean {
    val host = domain.lowercase(Locale.ROOT)
    return host in usOutlets || usOutlets.any { host.endsWith(".$it") }
}

private val articleFileClient by lazy {
    OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .callTimeout(20, TimeUnit.SECONDS)
        .build()
}

private fun openArticleFile(name: String): InputStream? {
    // Asking for the stored bytes keeps OkHttp from unpacking the gzip file itself.
    val request = Request.Builder().url(ARTICLE_FILES_URL + name).header("Accept-Encoding", "identity").build()
    val response = articleFileClient.newCall(request).execute()
    val body = response.body
    if (response.isSuccessful && body != null) return body.byteStream()
    response.close()
    if (response.code == 404) return null
    throw IOException("GDELT article file returned HTTP ${response.code}")
}
