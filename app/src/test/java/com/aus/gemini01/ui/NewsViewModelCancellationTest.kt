package com.aus.gemini01.ui

import android.content.Intent
import android.os.Bundle
import android.os.Looper
import androidx.core.net.toUri
import androidx.lifecycle.ViewModelProvider
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aus.gemini01.GeminiNewsApplication
import com.aus.gemini01.MainActivity
import com.aus.gemini01.data.Article
import com.aus.gemini01.data.NewsApiService
import com.aus.gemini01.data.NewsRepository
import com.aus.gemini01.data.NewsResponse
import com.aus.gemini01.data.ai.AiRepository
import com.aus.gemini01.data.ai.FakeAiResultDao
import com.aus.gemini01.data.ai.FakeAiTelemetry
import com.aus.gemini01.data.local.AiResultDao
import com.aus.gemini01.data.local.AiResultEntity
import com.aus.gemini01.data.local.AppDatabase
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

/** Top headlines suspend until [gate] completes. */
private class GatedNewsApiService : NewsApiService {
    val gate = CompletableDeferred<Unit>()
    val headlineCalls = AtomicInteger(0)

    override suspend fun getTopHeadlines(
        country: String,
        category: String?,
        page: Int,
        pageSize: Int,
        apiKey: String?
    ): NewsResponse {
        headlineCalls.incrementAndGet()
        gate.await()
        return NewsResponse(articles = listOf(Article(title = "Headline", url = "https://example.com/1")))
    }

    override suspend fun searchNews(
        query: String,
        page: Int,
        pageSize: Int,
        apiKey: String?
    ): NewsResponse = NewsResponse(articles = emptyList())
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [31])
class NewsViewModelCancellationTest {
    private lateinit var app: GeminiNewsApplication
    private lateinit var database: AppDatabase
    private val service = GatedNewsApiService()

    /** Never answers, which keeps an AI request in flight until it is cancelled. */
    private val hangingAiDao = object : AiResultDao by FakeAiResultDao() {
        override suspend fun get(key: String): AiResultEntity? = awaitCancellation()
    }

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        replaceLazy("newsRepository", NewsRepository(database.newsDao(), service, { "" }) { "test-key" })
        replaceLazy("aiRepository", AiRepository(hangingAiDao, FakeAiTelemetry()))
    }

    @After
    fun tearDown() {
        service.gate.complete(Unit)
        database.close()
    }

    @Test
    fun `cancelling an AI request leaves an unrelated feed load running`() {
        val viewModel = NewsViewModel(app)
        awaitCondition { service.headlineCalls.get() > 0 }

        viewModel.cancelAnalysis()
        service.gate.complete(Unit)

        awaitCondition { viewModel.uiState.value is NewsUiState.Success }
        assertEquals(1, (viewModel.uiState.value as NewsUiState.Success).articles.size)
    }

    @Test
    fun `cancelling For You leaves a retryable state instead of endless loading`() {
        val viewModel = NewsViewModel(app)
        runBlocking {
            app.newsRepository.addToHistory(Article(title = "Read", url = "https://example.com/read"))
        }
        awaitCondition { viewModel.history.value.isNotEmpty() }

        viewModel.fetchNews("for_you")
        assertEquals(true, viewModel.isAnalysingInterests.value)
        viewModel.cancelAnalysis()
        service.gate.complete(Unit)
        settle()

        assertEquals(NewsUiState.Error("Personalized feed cancelled."), viewModel.uiState.value)
        assertEquals(false, viewModel.isAnalysingInterests.value)
    }

    @Test
    fun `recreating the activity does not handle the launch link again`() {
        val intent = Intent(app, MainActivity::class.java)
            .setData("newsapp://article/open?url=https%3A%2F%2Fexample.com%2Fstory".toUri())

        // Only onCreate runs: it owns the decision, and the feed's endless shimmer
        // animation would keep a started activity's looper from going idle.
        val launched = Robolectric.buildActivity(MainActivity::class.java, intent).create()
        assertEquals("https://example.com/story", pendingArticleUrl(launched.get()))

        val recreated = Robolectric.buildActivity(MainActivity::class.java, intent).create(Bundle())
        assertNull(pendingArticleUrl(recreated.get()))
    }

    private fun pendingArticleUrl(activity: MainActivity): String? =
        ViewModelProvider(activity)[NewsViewModel::class.java].pendingArticleUrl.value

    /** The application owns these as `by lazy` values, so tests swap the delegate. */
    private fun replaceLazy(property: String, value: Any) {
        GeminiNewsApplication::class.java.getDeclaredField("$property\$delegate").apply {
            isAccessible = true
            set(app, lazyOf(value))
        }
    }

    private fun awaitCondition(timeoutMs: Long = 20_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(10)
        }
        throw AssertionError("Condition not met within ${timeoutMs}ms")
    }

    private fun settle() = repeat(20) {
        shadowOf(Looper.getMainLooper()).idle()
        Thread.sleep(10)
    }
}
