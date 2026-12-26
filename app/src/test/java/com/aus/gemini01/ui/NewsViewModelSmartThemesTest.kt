package com.aus.gemini01.ui

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aus.gemini01.GeminiNewsApplication
import com.aus.gemini01.data.Article
import com.aus.gemini01.data.NewsApiService
import com.aus.gemini01.data.NewsRepository
import com.aus.gemini01.data.NewsResponse
import com.aus.gemini01.data.ai.AiFeature
import com.aus.gemini01.data.ai.AiRepository
import com.aus.gemini01.data.ai.FakeAiResultDao
import com.aus.gemini01.data.ai.FakeAiTelemetry
import com.aus.gemini01.data.local.AiResultDao
import com.aus.gemini01.data.local.AiResultEntity
import com.aus.gemini01.data.local.AppDatabase
import kotlinx.coroutines.CompletableDeferred
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList

/** Returns three headlines named after the requested category. */
private class CategoryNewsApiService : NewsApiService {
    val categories = CopyOnWriteArrayList<String?>()
    /** When set, headline requests suspend until it completes. */
    @Volatile var gate: CompletableDeferred<Unit>? = null

    override suspend fun getTopHeadlines(
        country: String,
        category: String?,
        page: Int,
        pageSize: Int,
        apiKey: String?
    ): NewsResponse {
        categories += category
        gate?.await()
        return NewsResponse(
            articles = (0..2).map { Article(title = "$category $it", url = "https://example.com/$category/$it") }
        )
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
class NewsViewModelSmartThemesTest {
    private lateinit var app: GeminiNewsApplication
    private lateinit var database: AppDatabase
    private val service = CategoryNewsApiService()

    /** Answers every AI request from the cache, so no test reaches Gemini. */
    private val themesDao = object : AiResultDao by FakeAiResultDao() {
        override suspend fun get(key: String) = AiResultEntity(
            cacheKey = key,
            kind = AiFeature.THEMES.id,
            articleUrl = null,
            result = "Economy: 0, 2\nSpace: 1",
            createdAt = System.currentTimeMillis()
        )
    }

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        app.replaceLazy("newsRepository", NewsRepository(database.newsDao(), service, { "" }) { "test-key" })
        app.replaceLazy("aiRepository", AiRepository(themesDao, FakeAiTelemetry()))
    }

    @After
    fun tearDown() {
        service.gate?.complete(Unit)
        database.close()
    }

    @Test
    fun `first tap loads headlines and groups them into themes`() {
        val viewModel = viewModelWithFeed()

        viewModel.fetchNews("smart")

        awaitCondition { viewModel.shownTitles() == listOf("general 0", "general 2") }
        assertEquals(setOf("Economy", "Space"), viewModel.smartThemes.value.keys)
        assertEquals("Economy", viewModel.selectedSmartTheme.value)
        assertTrue("smart is not a news category", "smart" !in service.categories)
    }

    @Test
    fun `returning to Smart Themes keeps the selected theme on screen`() {
        val viewModel = viewModelWithFeed()
        viewModel.fetchNews("smart")
        awaitCondition { viewModel.smartThemes.value.isNotEmpty() }
        viewModel.selectSmartTheme("Space")
        viewModel.fetchNews("technology")
        awaitCondition { viewModel.shownTitles().firstOrNull() == "technology 0" }

        viewModel.fetchNews("smart")
        settle()

        assertEquals("smart", viewModel.selectedCategory.value)
        assertEquals(listOf("general 1"), viewModel.shownTitles())
    }

    @Test
    fun `leaving before the headlines arrive does not generate themes`() {
        val viewModel = viewModelWithFeed()
        val gate = CompletableDeferred<Unit>().also { service.gate = it }
        val callsBefore = service.categories.size
        viewModel.fetchNews("smart")
        awaitCondition { service.categories.size > callsBefore }

        viewModel.fetchNews("technology")
        gate.complete(Unit)

        awaitCondition { viewModel.shownTitles().firstOrNull() == "technology 0" }
        settle()
        assertTrue(viewModel.smartThemes.value.isEmpty())
        assertEquals("technology 0", viewModel.shownTitles().first())
    }

    private fun viewModelWithFeed(): NewsViewModel = NewsViewModel(app).also { viewModel ->
        awaitCondition { viewModel.shownTitles().isNotEmpty() }
    }

    private fun NewsViewModel.shownTitles(): List<String> =
        (uiState.value as? NewsUiState.Success)?.articles.orEmpty().map { it.title }
}
