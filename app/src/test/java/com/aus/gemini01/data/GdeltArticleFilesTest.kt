package com.aus.gemini01.data

import com.aus.gemini01.data.local.AppDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import retrofit2.HttpException
import retrofit2.Response
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import java.util.zip.GZIPOutputStream

private val NOW: Instant = Instant.parse("2026-12-26T03:01:00Z")

private fun row(
    title: String,
    domain: String = "apnews.com",
    path: String = title.replace(' ', '-'),
    date: String = "2026-12-26T02:30:00.000Z",
    desc: String = "",
    lang: String = "en"
) = """{"date":"$date","url":"https://$domain/$path","domain":"$domain","outletName":"Outlet",""" +
    """"title":"$title","image":"https://x/y.jpg","desc":"$desc","lang":"$lang","author":""}"""

private fun gzip(vararg rows: String): ByteArray = ByteArrayOutputStream().also { out ->
    GZIPOutputStream(out).use { it.write(rows.joinToString("\n").toByteArray()) }
}.toByteArray()

private class FakeFiles(private val content: MutableMap<String, ByteArray> = mutableMapOf()) {
    val requested = CopyOnWriteArrayList<String>()
    @Volatile var offline = false
    @Volatile var now: Instant = NOW

    fun put(name: String, vararg rows: String) = apply { content[name] = gzip(*rows) }

    val source = GdeltArticleFiles(now = { now }) { name ->
        requested += name
        if (offline) throw IOException("offline")
        content[name]?.inputStream()
    }
}

private class FakeDocApi(var answer: suspend () -> GdeltResponse) : GdeltNewsApiService {
    var calls = 0
    override suspend fun articles(
        query: String,
        mode: String,
        format: String,
        maxRecords: Int,
        timeSpan: String,
        sort: String
    ): GdeltResponse {
        calls++
        return answer()
    }
}

private fun rateLimited(): Nothing =
    throw HttpException(Response.error<GdeltResponse>(429, "Please limit requests".toResponseBody()))

private const val NEWEST = "20261226024600.gal.json.gz"
private const val OLDER = "20261226023100.gal.json.gz"

@RunWith(AndroidJUnit4::class)
@Config(sdk = [31])
class GdeltArticleFilesTest {
    private val database = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext(),
        AppDatabase::class.java
    ).allowMainThreadQueries().build()

    @After
    fun tearDown() = database.close()

    @Test
    fun `file names follow the published quarter hours`() {
        assertEquals(listOf(NEWEST, OLDER), articleFileNames(NOW, 2))
        assertEquals("20261226030100.gal.json.gz", articleFileNames(NOW.plusSeconds(180), 1).single())
        assertEquals("20261225234600.gal.json.gz", articleFileNames(Instant.parse("2026-12-26T00:02:00Z"), 1).single())
    }

    @Test
    fun `only English news stories are kept, and US outlets are recognised`() {
        val story = "Senate passes the annual budget bill"
        assertTrue(parseArticleFileRow(row(story))!!.isUsOutlet)
        assertTrue(parseArticleFileRow(row(story, domain = "www.apnews.com"))!!.isUsOutlet)
        assertFalse(parseArticleFileRow(row(story, domain = "notapnews.com"))!!.isUsOutlet)
        assertNull(parseArticleFileRow(row(story, lang = "es")))
        assertNull(parseArticleFileRow(row("Jennifer Ludden")))
        assertNull(parseArticleFileRow(row("Tag: Chicago Weather and Forecast News")))
        assertNull(parseArticleFileRow(row(story, path = "tag/budget")))
        assertNull(parseArticleFileRow(row(story, date = "yesterday")))
        assertNull(parseArticleFileRow("not json"))
        assertNull(parseArticleFileRow(row(story))!!.article.urlToImage)
        assertNull(parseArticleFileRow(row(story, desc = "Full text"))!!.article.description)
    }

    @Test
    fun `stories are recent, unique and newest first`() = runBlocking {
        val files = FakeFiles()
            .put(
                NEWEST,
                row("Older story about the city budget", date = "2026-12-26T01:00:00.000Z"),
                row("Newest story about the winter storm", date = "2026-12-26T02:40:00.000Z"),
                row("Last week story about the election", date = "2026-12-19T02:40:00.000Z"),
                row("Future story about the weather forecast", date = "2026-12-26T09:00:00.000Z")
            )
            .put(OLDER, row("Newest story about the winter storm", domain = "nbcnews.com"))

        val titles = files.source.recentArticles().map { it.article.title }

        assertEquals(listOf("Newest story about the winter storm", "Older story about the city budget"), titles)
    }

    @Test
    fun `a published file is downloaded once and a missing one is asked for again`() = runBlocking {
        val files = FakeFiles().put(NEWEST, row("Newest story about the winter storm"))

        files.source.recentArticles()
        files.source.recentArticles()

        assertEquals(1, files.requested.count { it == NEWEST })
        assertEquals(2, files.requested.count { it == OLDER })
    }

    @Test
    fun `being offline is an error unless some files were already read`() = runBlocking {
        val files = FakeFiles().put(NEWEST, row("Newest story about the winter storm"))
        files.offline = true
        try {
            files.source.recentArticles()
            fail("Expected an IOException")
        } catch (_: IOException) {
        }

        files.offline = false
        files.source.recentArticles()
        files.offline = true
        assertEquals(1, files.source.recentArticles().size)
    }

    @Test
    fun `top stories load without the rate limited search API`() = runBlocking {
        val doc = FakeDocApi { rateLimited() }
        val files = FakeFiles().put(NEWEST, *(1..25).map { row("Story number $it about the news") }.toTypedArray())
        val repository = repository(doc, files)

        val first = repository.getTopHeadlines("general", page = 1)
        val second = repository.getTopHeadlines("general", page = 2)

        assertFalse(first.isLimited)
        assertEquals(20, first.articles.size)
        assertEquals(5, second.articles.size)
        assertFalse(first.fromCache)
        assertEquals(0, doc.calls)
        assertEquals(20, database.newsDao().getCachedArticles("general", "us").size)
    }

    @Test
    fun `top stories use the search API when the files are unavailable`() = runBlocking {
        val doc = FakeDocApi { docAnswer("Story from the search API") }
        val repository = repository(doc, FakeFiles().apply { offline = true })

        assertEquals("Story from the search API", repository.getTopHeadlines("general").articles.single().title)
    }

    @Test
    fun `a rate limited category shows matching stories from the files`() = runBlocking {
        val files = FakeFiles().put(
            NEWEST,
            row("Markets rally after the latest report"),
            row("Mayor opens the new city library"),
            row("Retailers cheer a strong season", desc = "Inflation cooled")
        )
        val repository = repository(FakeDocApi { rateLimited() }, files)

        val result = repository.getTopHeadlines("business")

        assertEquals(
            setOf("Markets rally after the latest report", "Retailers cheer a strong season"),
            result.articles.map { it.title }.toSet()
        )
        assertTrue(result.isLimited)
        // A thin fallback must not replace a fuller saved feed.
        assertTrue(database.newsDao().getCachedArticles("business", "us").isEmpty())
    }

    @Test
    fun `saved stories come before the files, and no match keeps the real error`() = runBlocking {
        val doc = FakeDocApi { docAnswer("Saved business story from earlier") }
        val files = FakeFiles().put(NEWEST, row("Markets rally after the latest report"))
        repository(doc, files).getTopHeadlines("business")
        doc.answer = { rateLimited() }

        val saved = repository(doc, files).getTopHeadlines("business")
        assertTrue(saved.fromCache)
        assertEquals("Saved business story from earlier", saved.articles.single().title)

        try {
            repository(doc, files).getTopHeadlines("science")
            fail("Expected the rate limit error")
        } catch (e: HttpException) {
            assertEquals(429, e.code())
        }
    }

    @Test
    fun `the background check reads only the newest file`() = runBlocking {
        val files = FakeFiles().put(NEWEST, row("Newest story about the winter storm"))

        repository(FakeDocApi { rateLimited() }, files).getTopHeadlines(allowOfflineFallback = false)

        assertEquals(listOf(NEWEST), files.requested.toList())
    }

    @Test
    fun `after a refusal the throttle fails at once instead of waiting`() = runBlocking {
        var clock = 1_000_000L
        val throttle = GdeltRequestThrottle { clock }
        var calls = 0
        suspend fun attempt(): Int? = try {
            throttle.execute<Unit> {
                calls++
                rateLimited()
            }
            null
        } catch (e: HttpException) {
            e.code()
        }

        assertEquals(429, attempt())
        clock += 30_000
        assertEquals(429, attempt())
        assertEquals(1, calls)
        clock += 31_000
        assertEquals(429, attempt())
        assertEquals(2, calls)
    }

    @Test
    fun `top stories look further back only when an hour has too few`() = runBlocking {
        val fifthFile = articleFileNames(NOW, 5).last()
        val busy = FakeFiles().put(NEWEST, *(1..40).map { row("Story number $it about the news") }.toTypedArray())
        repository(FakeDocApi { rateLimited() }, busy).getTopHeadlines("general")
        assertFalse(fifthFile in busy.requested)

        val quiet = FakeFiles()
            .put(NEWEST, row("Newest story about the winter storm"))
            .put(fifthFile, row("Older story about the city budget", date = "2026-12-26T01:00:00.000Z"))
        val result = repository(FakeDocApi { rateLimited() }, quiet).getTopHeadlines("general")
        assertEquals(2, result.articles.size)
    }

    @Test
    fun `a refused search shows matches from the files and says so`() = runBlocking {
        val files = FakeFiles().put(
            NEWEST,
            row("Leaders discuss the war in Ukraine", domain = "example.org"),
            row("Markets steady as traders wait", desc = "Ukraine talks continue"),
            row("Ukraine and allies agree new deal"),
            row("Mayor opens the new city library")
        )
        val repository = repository(FakeDocApi { rateLimited() }, files)

        val result = repository.searchNewsResult("ukraine")

        assertEquals(
            listOf(
                "Ukraine and allies agree new deal",
                "Leaders discuss the war in Ukraine",
                "Markets steady as traders wait"
            ),
            result.articles.map { it.title }
        )
        assertTrue(result.isLimited)
        assertTrue(repository.searchNewsResult("ukraine", page = 2).articles.isEmpty())
    }

    @Test
    fun `a search without any match keeps the real error`() = runBlocking {
        val files = FakeFiles().put(NEWEST, row("Mayor opens the new city library"))
        try {
            repository(FakeDocApi { rateLimited() }, files).searchNewsResult("electric cars")
            fail("Expected the rate limit error")
        } catch (e: HttpException) {
            assertEquals(429, e.code())
        }
    }

    @Test
    fun `a slow search gives way to the files and is not repeated for a minute`() = runBlocking {
        val doc = FakeDocApi { awaitCancellation() }
        val files = FakeFiles().put(NEWEST, row("Ukraine and allies agree new deal"))
        val repository = repository(doc, files, searchHeadStartMs = 50)

        assertTrue(repository.searchNewsResult("ukraine").isLimited)
        assertTrue(repository.searchNewsResult("allies").isLimited)

        assertEquals(1, doc.calls)
    }

    @Test
    fun `a working search is used as it is`() = runBlocking {
        val files = FakeFiles().put(NEWEST, row("Ukraine and allies agree new deal"))

        val result = repository(FakeDocApi { docAnswer("Story from the search API") }, files).searchNewsResult("ukraine")

        assertEquals("Story from the search API", result.articles.single().title)
        assertFalse(result.isLimited)
        assertTrue(files.requested.isEmpty())
    }

    @Test
    fun `For You matches any topic, loosely when nothing fits exactly`() = runBlocking {
        val files = FakeFiles().put(
            NEWEST,
            row("New rocket reaches space after delay"),
            row("Senate debates electric vehicle credits"),
            row("Mayor opens the new city library")
        )
        val repository = repository(FakeDocApi { rateLimited() }, files)

        fun titles(result: FeedResult) = result.articles.map { it.title }
        assertEquals(
            listOf("Senate debates electric vehicle credits"),
            titles(repository.searchForYouResult("Quantum Computing, Electric Vehicles"))
        )
        assertEquals(
            listOf("New rocket reaches space after delay"),
            titles(repository.searchForYouResult("Space Exploration, Chess"))
        )
    }

    @Test
    fun `search matches whole words and simple plurals`() {
        val rows = listOf("Rain said to ease by Monday", "AI chips face new export limits")
            .mapNotNull { parseArticleFileRow(row(it)) }

        fun titles(query: String) = rows.search(query, loose = false).map { it.title }
        assertEquals(listOf("AI chips face new export limits"), titles("ai"))
        assertEquals(listOf("AI chips face new export limits"), titles("the AI chip"))
        assertTrue(titles("...").isEmpty())
    }

    private fun repository(
        doc: FakeDocApi,
        files: FakeFiles,
        searchHeadStartMs: Long = 5_000
    ) = NewsRepository(
        newsDao = database.newsDao(),
        proxyUrlProvider = { "" },
        gdeltApiService = doc,
        articleFiles = files.source,
        gdeltThrottle = GdeltRequestThrottle(),
        searchHeadStartMs = searchHeadStartMs
    )

    private fun docAnswer(title: String) = GdeltResponse(
        listOf(GdeltArticle(url = "https://example.com/doc", title = title, domain = "example.com"))
    )
}
