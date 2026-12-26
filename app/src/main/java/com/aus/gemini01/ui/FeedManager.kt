package com.aus.gemini01.ui

import com.aus.gemini01.data.Article
import com.aus.gemini01.data.NewsRepository
import com.aus.gemini01.data.newsFeedErrorMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

private const val PAGE_SIZE = 20

class FeedManager(
    private val repository: NewsRepository,
    private val scope: CoroutineScope,
    private val errorEvents: MutableSharedFlow<String>
) {
    private val _uiState = MutableStateFlow<NewsUiState>(NewsUiState.Loading)
    val uiState: StateFlow<NewsUiState> = _uiState.asStateFlow()

    private val _selectedCategory = MutableStateFlow("general")
    val selectedCategory: StateFlow<String> = _selectedCategory.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    private val _isServingCached = MutableStateFlow(false)
    val isServingCached: StateFlow<Boolean> = _isServingCached.asStateFlow()

    /** The news search did not answer, so only the latest matching stories are shown. */
    private val _isLimitedResult = MutableStateFlow(false)
    val isLimitedResult: StateFlow<Boolean> = _isLimitedResult.asStateFlow()

    private val _cachedAt = MutableStateFlow<Long?>(null)
    val cachedAt: StateFlow<Long?> = _cachedAt.asStateFlow()

    private val _pendingArticleUrl = MutableStateFlow<String?>(null)
    val pendingArticleUrl: StateFlow<String?> = _pendingArticleUrl.asStateFlow()

    private var currentPage = 1
    private var isLastPage = false
    private val _isLoadingMore = MutableStateFlow(false)
    val isLoadingMore: StateFlow<Boolean> = _isLoadingMore.asStateFlow()

    val bookmarkedArticles: StateFlow<List<Article>> = repository.getAllBookmarks()
        .stateIn(scope, SharingStarted.WhileSubscribed(5000), emptyList())

    val historyArticles: StateFlow<List<Article>> = repository.getAllHistory()
        .stateIn(scope, SharingStarted.WhileSubscribed(5000), emptyList())

    private var fetchJob: Job? = null
    private var searchJob: Job? = null
    private var pageJob: Job? = null
    private var fetchGeneration = 0L
    private var searchGeneration = 0L
    private var pageGeneration = 0L
    var forYouKeywords: String = ""

    fun selectCategory(category: String, countryCode: String) {
        if (_selectedCategory.value != category || _searchQuery.value.isNotBlank()) {
            _selectedCategory.value = category
            _searchQuery.value = ""
            fetchNews(category = category, countryCode = countryCode)
        }
    }

    /**
     * Opens Smart Themes on the general headlines, the news that Gemini groups.
     * [onLoaded] runs once they have arrived.
     */
    fun loadSmartThemeHeadlines(countryCode: String, onLoaded: (List<Article>) -> Unit) {
        _selectedCategory.value = "smart"
        _searchQuery.value = ""
        fetchNews(category = "general", countryCode = countryCode, onLoaded = onLoaded)
    }

    /** Opens [category] on articles that are already available, without a feed load. */
    fun showArticles(category: String, articles: List<Article>) {
        cancelActiveJobs()
        _selectedCategory.value = category
        _searchQuery.value = ""
        setSuccessArticles(articles)
    }

    fun fetchNews(
        category: String = _selectedCategory.value,
        countryCode: String = "us",
        isRefresh: Boolean = false,
        onLoaded: (List<Article>) -> Unit = {}
    ) {
        val generation = ++fetchGeneration
        searchGeneration++
        _isRefreshing.value = isRefresh
        if (!isRefresh) {
            _uiState.value = NewsUiState.Loading
        }

        currentPage = 1
        isLastPage = false

        fetchJob?.cancel()
        searchJob?.cancel()
        pageJob?.cancel()

        fetchJob = scope.launch(Dispatchers.IO) {
            try {
                if (category == "bookmarks") {
                    val bookmarks = bookmarkedArticles.value
                    _uiState.value = NewsUiState.Success(bookmarks)
                    _isServingCached.value = false
                    _isLimitedResult.value = false
                    _cachedAt.value = null
                    return@launch
                }

                if (category == "history") {
                    val history = historyArticles.value
                    _uiState.value = NewsUiState.Success(history)
                    _isServingCached.value = false
                    _isLimitedResult.value = false
                    _cachedAt.value = null
                    return@launch
                }

                if (category == "for_you" && forYouKeywords.isNotBlank()) {
                    val searchResult = repository.searchForYouResult(rawKeywords = forYouKeywords, page = 1)
                    isLastPage = searchResult.articles.size < PAGE_SIZE
                    _uiState.value = NewsUiState.Success(searchResult.articles)
                    _isServingCached.value = searchResult.fromCache
                    _isLimitedResult.value = searchResult.isLimited
                    _cachedAt.value = searchResult.cachedAt
                    return@launch
                }

                val result = repository.getTopHeadlines(category, currentPage, countryCode)
                isLastPage = result.articles.size < PAGE_SIZE
                _isServingCached.value = result.fromCache
                _isLimitedResult.value = result.isLimited
                _cachedAt.value = result.cachedAt
                _uiState.value = NewsUiState.Success(result.articles)
                onLoaded(result.articles)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _isServingCached.value = false
                _isLimitedResult.value = false
                _cachedAt.value = null
                _uiState.value = NewsUiState.Error(newsFeedErrorMessage(e))
            } finally {
                if (generation == fetchGeneration) _isRefreshing.value = false
            }
        }
    }

    fun loadMore(countryCode: String) {
        if (_isLoadingMore.value || isLastPage) return

        val categoryAtStart = _selectedCategory.value
        val activeSearch = _searchQuery.value
        if (activeSearch.isBlank()) {
            if (categoryAtStart in setOf("bookmarks", "history", "smart")) return
            if (categoryAtStart == "for_you" && forYouKeywords.isBlank()) return
        }

        val pageToLoad = nextPageToLoad(currentPage)
        val generation = ++pageGeneration
        _isLoadingMore.value = true

        pageJob?.cancel()
        pageJob = scope.launch(Dispatchers.IO) {
            try {
                val result = if (activeSearch.isNotBlank()) {
                    repository.searchNewsResult(activeSearch, pageToLoad)
                } else if (categoryAtStart == "for_you") {
                    repository.searchForYouResult(forYouKeywords, pageToLoad)
                } else {
                    repository.getTopHeadlines(categoryAtStart, pageToLoad, countryCode)
                }
                val newArticles = result.articles
                _isServingCached.value = _isServingCached.value || result.fromCache
                _isLimitedResult.value = _isLimitedResult.value || result.isLimited
                if (result.cachedAt != null) _cachedAt.value = result.cachedAt

                if (newArticles.isEmpty()) {
                    isLastPage = true
                } else {
                    if (newArticles.size < PAGE_SIZE) {
                        isLastPage = true
                    }
                    currentPage = pageToLoad
                    val currentList = (_uiState.value as? NewsUiState.Success)?.articles ?: emptyList()
                    val existingUrls = currentList.map { it.url }.toSet()
                    val filteredNew = newArticles.filter { !existingUrls.contains(it.url) }
                    _uiState.value = NewsUiState.Success(currentList + filteredNew)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                errorEvents.emit("Could not load more articles.")
            } finally {
                if (generation == pageGeneration) {
                    _isLoadingMore.value = false
                }
            }
        }
    }

    fun searchNews(query: String, isRefresh: Boolean = false) {
        val generation = ++searchGeneration
        fetchGeneration++
        pageGeneration++
        _searchQuery.value = query
        searchJob?.cancel()
        fetchJob?.cancel()
        pageJob?.cancel()
        _isLoadingMore.value = false

        if (query.isBlank()) {
            fetchNews(isRefresh = isRefresh)
            return
        }

        currentPage = 1
        isLastPage = false
        _isRefreshing.value = isRefresh
        if (!isRefresh) _uiState.value = NewsUiState.Loading

        searchJob = scope.launch(Dispatchers.IO) {
            delay(400)
            try {
                val result = repository.searchNewsResult(query, currentPage)
                isLastPage = result.articles.size < PAGE_SIZE
                _isServingCached.value = result.fromCache
                _isLimitedResult.value = result.isLimited
                _cachedAt.value = result.cachedAt
                _uiState.value = NewsUiState.Success(result.articles)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _isServingCached.value = false
                _isLimitedResult.value = false
                _cachedAt.value = null
                _uiState.value = NewsUiState.Error(newsFeedErrorMessage(e))
            } finally {
                if (generation == searchGeneration) _isRefreshing.value = false
            }
        }
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun toggleBookmark(article: Article) {
        scope.launch {
            if (isBookmarked(article)) {
                repository.deleteBookmark(article)
            } else {
                repository.saveBookmark(article)
            }
        }
    }

    fun isBookmarked(article: Article): Boolean {
        return bookmarkedArticles.value.any { it.url == article.url }
    }

    fun addToHistory(article: Article) {
        scope.launch {
            repository.addToHistory(article)
        }
    }

    fun openArticleFromDeepLink(url: String, countryCode: String) {
        _pendingArticleUrl.value = url
        val visible = (_uiState.value as? NewsUiState.Success)?.articles.orEmpty()
        if (visible.none { it.url == url }) {
            _selectedCategory.value = "general"
            _searchQuery.value = ""
            fetchNews(category = "general", countryCode = countryCode)
        }
    }

    fun clearPendingArticleUrl() {
        _pendingArticleUrl.value = null
    }

    fun clearCache() {
        scope.launch {
            repository.clearCache()
            _isServingCached.value = false
            _isLimitedResult.value = false
            _cachedAt.value = null
        }
    }

    fun clearHistory() {
        scope.launch {
            repository.clearHistory()
        }
    }

    fun setSuccessArticles(
        articles: List<Article>,
        fromCache: Boolean = false,
        cachedAt: Long? = null,
        isLimited: Boolean = false
    ) {
        isLastPage = articles.size < PAGE_SIZE
        _uiState.value = NewsUiState.Success(articles)
        _isServingCached.value = fromCache
        _isLimitedResult.value = isLimited
        _cachedAt.value = cachedAt
    }

    fun setError(message: String) {
        _isServingCached.value = false
        _isLimitedResult.value = false
        _cachedAt.value = null
        _uiState.value = NewsUiState.Error(message)
    }

    fun setLoading() {
        _uiState.value = NewsUiState.Loading
    }

    fun cancelActiveJobs() {
        fetchGeneration++
        searchGeneration++
        pageGeneration++
        fetchJob?.cancel()
        searchJob?.cancel()
        pageJob?.cancel()
        _isRefreshing.value = false
        _isLoadingMore.value = false
    }
}
