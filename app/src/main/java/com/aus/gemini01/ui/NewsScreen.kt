package com.aus.gemini01.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Article
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aus.gemini01.BuildConfig
import coil3.compose.AsyncImage
import com.aus.gemini01.data.Article
import com.aus.gemini01.ui.components.EmptyStateView
import com.aus.gemini01.ui.components.ErrorStateView
import com.aus.gemini01.ui.components.PulseIndicator
import com.aus.gemini01.ui.components.ShimmerList
import com.aus.gemini01.ui.theme.Dimens
import kotlinx.coroutines.flow.StateFlow
import java.time.Duration
import java.time.Instant

@Composable
fun NewsListContent(
    viewModel: NewsViewModel,
    onArticleSelected: (Article) -> Unit,
    onReadingModeSelected: (Article) -> Unit,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsState()
    val selectedCategory by viewModel.selectedCategory.collectAsState()
    val searchQuery by viewModel.searchQuery.collectAsState()
    val isRefreshing by viewModel.isRefreshing.collectAsState()
    val isLoadingMore by viewModel.isLoadingMore.collectAsState()
    val smartThemes by viewModel.smartThemes.collectAsState()
    val selectedSmartTheme by viewModel.selectedSmartTheme.collectAsState()
    val canRetrySmartThemes by viewModel.canRetrySmartThemes.collectAsState()
    val countryCode by viewModel.countryCode.collectAsState()
    val isServingCached by viewModel.isServingCached.collectAsState()
    val isLimitedResult by viewModel.isLimitedResult.collectAsState()
    val cachedAt by viewModel.cachedAt.collectAsState()
    val isListening by viewModel.isListening.collectAsState()
    val bookmarks by viewModel.bookmarks.collectAsState()
    val bookmarkedUrls = remember(bookmarks) { bookmarks.map { it.url }.toSet() }

    val context = LocalContext.current
    val focusManager = LocalFocusManager.current

    LaunchedEffect(Unit) {
        focusManager.clearFocus()
    }

    val categories = listOf(
        "general", "technology", "business", "entertainment", "sports", "science", "health", "for_you", "smart", "bookmarks", "history"
    )

    Column(modifier = modifier.fillMaxSize()) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Dimens.gutterDefault, vertical = Dimens.spaceS),
            shape = androidx.compose.foundation.shape.RoundedCornerShape(Dimens.radiusXXL),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 2.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(Dimens.searchBarHeight)
                    .padding(horizontal = Dimens.spaceS),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.Search,
                    contentDescription = null,
                    modifier = Modifier.padding(start = Dimens.spaceS),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )

                SearchTextField(
                    query = viewModel.searchQuery,
                    onQueryChange = { viewModel.searchNews(it) },
                    onSearch = { focusManager.clearFocus() },
                    modifier = Modifier.weight(1f)
                )

                val permissionLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestPermission()
                ) { isGranted ->
                    if (isGranted) viewModel.startVoiceSearch()
                }

                if (isListening) {
                    IconButton(onClick = { viewModel.stopVoiceSearch() }) {
                        PulseIndicator(color = MaterialTheme.colorScheme.primary)
                    }
                } else {
                    IconButton(onClick = {
                        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                            viewModel.startVoiceSearch()
                        } else {
                            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    }) {
                        Icon(
                            Icons.Default.MicNone,
                            contentDescription = "Voice search",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                if (searchQuery.isNotEmpty()) {
                    IconButton(onClick = {
                        viewModel.searchNews("")
                        focusManager.clearFocus()
                    }) {
                        Icon(
                            Icons.Default.Clear,
                            contentDescription = "Clear search",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        CategoryChips(
            categories = categories,
            selectedCategory = selectedCategory,
            onCategorySelected = {
                focusManager.clearFocus()
                viewModel.fetchNews(it)
            }
        )

        if (selectedCategory == "smart" && smartThemes.isNotEmpty()) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = Dimens.gutterDefault, vertical = Dimens.spaceXS),
                horizontalArrangement = Arrangement.spacedBy(Dimens.spaceS)
            ) {
                items(smartThemes.keys.toList()) { theme ->
                    FilterChip(
                        selected = selectedSmartTheme == theme,
                        onClick = { viewModel.selectSmartTheme(theme) },
                        label = { Text(theme, style = MaterialTheme.typography.labelMedium) },
                        shape = MaterialTheme.shapes.large
                    )
                }
            }
        }

        val hasHeadlines = (uiState as? NewsUiState.Success)?.articles?.isNotEmpty() == true
        if (selectedCategory == "smart" && canRetrySmartThemes && hasHeadlines) {
            SmartThemesRetryCard(onRetry = { viewModel.retrySmartThemes() })
        }

        if (selectedCategory == "history") {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Dimens.gutterDefault, vertical = Dimens.spaceXS),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Dimens.spaceL, vertical = Dimens.spaceS),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Default.AutoAwesome,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(Dimens.iconSizeM)
                        )
                        Spacer(modifier = Modifier.width(Dimens.spaceM))
                        Column {
                            Text(
                                "Weekly Reading Personality",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                "Synthesize your reading habits",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    FilledTonalButton(
                        onClick = { viewModel.fetchReadingStats() },
                        shape = MaterialTheme.shapes.medium,
                        contentPadding = PaddingValues(horizontal = Dimens.spaceM, vertical = Dimens.spaceXS)
                    ) {
                        Text("Analyze ✨", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }

        val showsFeed = searchQuery.isNotBlank() || selectedCategory !in setOf("bookmarks", "history")
        if ((isServingCached || isLimitedResult) && showsFeed) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Dimens.gutterDefault, vertical = Dimens.spaceXS),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = Dimens.spaceL, vertical = Dimens.spaceS),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Icon(
                            if (isLimitedResult) Icons.Default.Schedule else Icons.Default.CloudOff,
                            contentDescription = null,
                            modifier = Modifier.size(Dimens.iconSizeS),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.width(Dimens.spaceM))
                        Text(
                            if (isLimitedResult) {
                                "News search is slow. Showing only the latest matches."
                            } else {
                                "Showing saved results" +
                                    (cachedAt?.let { " • ${formatCacheAge(it)}" } ?: "")
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    TextButton(
                        onClick = { viewModel.retryFeed() },
                        contentPadding = PaddingValues(horizontal = Dimens.spaceS)
                    ) {
                        Text("Retry", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            PullToRefreshBox(
                isRefreshing = isRefreshing,
                onRefresh = { viewModel.fetchNews(isUserPull = true) },
                modifier = Modifier.fillMaxSize()
            ) {
                AnimatedContent(
                    targetState = uiState,
                    transitionSpec = {
                        fadeIn(animationSpec = tween(350)) togetherWith fadeOut(animationSpec = tween(250))
                    },
                    label = "NewsContentTransition"
                ) { state ->
                    when (state) {
                        is NewsUiState.Loading -> {
                            ShimmerList()
                        }
                        is NewsUiState.Error -> {
                            ErrorStateView(
                                message = state.message,
                                onRetry = { viewModel.retryFeed() }
                            )
                        }
                        is NewsUiState.Success -> {
                            if (state.articles.isEmpty()) {
                                EmptyStateView(
                                    icon = when (selectedCategory) {
                                        "bookmarks" -> Icons.Default.BookmarkBorder
                                        "history" -> Icons.Default.History
                                        "for_you" -> Icons.Default.PersonSearch
                                        "smart" -> Icons.Default.AutoAwesome
                                        else -> if (searchQuery.isNotEmpty()) Icons.Default.SearchOff else Icons.AutoMirrored.Filled.Article
                                    },
                                    title = when (selectedCategory) {
                                        "bookmarks" -> "No bookmarks yet"
                                        "history" -> "No reading history yet"
                                        "for_you" -> "Discover Your Tailored Feed"
                                        "smart" -> "No smart themes found"
                                        else -> if (searchQuery.isNotEmpty()) "No results found" else "No headlines available"
                                    },
                                    message = when (selectedCategory) {
                                        "bookmarks" -> "Tap the bookmark icon on any story to save it for offline reading."
                                        "history" -> "Stories you read or open will be saved here."
                                        "for_you" -> "Bookmark or read a few stories so Gemini AI can learn your reading interests."
                                        "smart" -> "Tap the button below to analyze today's news with Gemini."
                                        else -> if (searchQuery.isNotEmpty()) {
                                            "Try different keywords or check your connection."
                                        } else {
                                            "Pull down to refresh or explore other news categories."
                                        }
                                    },
                                    actionLabel = if (selectedCategory == "smart") "Generate Themes ✨" else null,
                                    onAction = if (selectedCategory == "smart") { { viewModel.fetchNews("smart") } } else null
                                )
                            } else {
                                NewsList(
                                    articles = state.articles,
                                    isLoadingMore = isLoadingMore,
                                    bookmarkedUrls = bookmarkedUrls,
                                    onSummarize = { article -> viewModel.summarizeArticle(article) },
                                    onBookmarkToggle = { article -> viewModel.toggleBookmark(article) },
                                    onLoadMore = { viewModel.loadNextPage() },
                                    onReadMore = { article ->
                                        viewModel.addToHistory(article)
                                        onArticleSelected(article)
                                    },
                                    onReadingMode = { article ->
                                        viewModel.addToHistory(article)
                                        onReadingModeSelected(article)
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun AIProgressOverlay(message: String, onCancel: (() -> Unit)? = null) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(Dimens.spaceXXL),
        contentAlignment = Alignment.BottomCenter
    ) {
        Surface(
            shape = androidx.compose.foundation.shape.RoundedCornerShape(Dimens.radiusXXL),
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
            tonalElevation = 6.dp,
            shadowElevation = 8.dp,
            border = BorderStroke(
                1.dp,
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
            )
        ) {
            Row(
                modifier = Modifier.padding(horizontal = Dimens.spaceL, vertical = Dimens.spaceM),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Dimens.spaceM)
            ) {
                AIOrb()
                Text(
                    text = message,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (onCancel != null) {
                    TextButton(onClick = onCancel, contentPadding = PaddingValues(horizontal = Dimens.spaceS)) {
                        Text("Cancel", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}

@Composable
private fun AIOrb() {
    val transition = rememberInfiniteTransition(label = "aiOrb")
    val pulse by transition.animateFloat(
        initialValue = 0.75f,
        targetValue = 1.2f,
        animationSpec = infiniteRepeatable(
            animation = tween(1100, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "orbPulse"
    )
    Icon(
        imageVector = Icons.Default.AutoAwesome,
        contentDescription = null,
        modifier = Modifier
            .size(Dimens.iconSizeM)
            .scale(pulse),
        tint = MaterialTheme.colorScheme.primary
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CategoryChips(
    categories: List<String>,
    selectedCategory: String,
    onCategorySelected: (String) -> Unit
) {
    val primaryCategories = categories.take(2)
    val moreCategories = categories.drop(2)
    val selectedMoreCategory = moreCategories.firstOrNull { it == selectedCategory }
    var moreExpanded by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.gutterDefault),
        verticalAlignment = Alignment.CenterVertically
    ) {
        LazyRow(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(
                end = Dimens.spaceS,
                top = Dimens.spaceXS,
                bottom = Dimens.spaceXS
            ),
            horizontalArrangement = Arrangement.spacedBy(Dimens.spaceS)
        ) {
            items(primaryCategories) { category ->
                CategoryFilterChip(
                    category = category,
                    selected = selectedCategory == category,
                    onClick = { onCategorySelected(category) }
                )
            }
        }

        Box {
            FilterChip(
                selected = selectedMoreCategory != null,
                onClick = { moreExpanded = true },
                label = {
                    Text(
                        selectedMoreCategory?.let(::categoryDisplayName) ?: "More",
                        style = MaterialTheme.typography.labelMedium
                    )
                },
                leadingIcon = {
                    Icon(Icons.Default.MoreHoriz, contentDescription = null, modifier = Modifier.size(Dimens.iconSizeXS))
                },
                trailingIcon = {
                    Icon(Icons.Default.ArrowDropDown, contentDescription = null, modifier = Modifier.size(Dimens.iconSizeS))
                },
                shape = MaterialTheme.shapes.large
            )
            DropdownMenu(
                expanded = moreExpanded,
                onDismissRequest = { moreExpanded = false }
            ) {
                moreCategories.forEach { category ->
                    DropdownMenuItem(
                        text = { Text(categoryDisplayName(category)) },
                        leadingIcon = { CategoryIcon(category) },
                        trailingIcon = if (selectedCategory == category) {
                            { Icon(Icons.Default.Check, contentDescription = "Selected") }
                        } else null,
                        onClick = {
                            moreExpanded = false
                            onCategorySelected(category)
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun CategoryFilterChip(
    category: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = {
            Text(
                categoryDisplayName(category),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
            )
        },
        leadingIcon = { CategoryIcon(category) },
        shape = MaterialTheme.shapes.large
    )
}

@Composable
private fun CategoryIcon(category: String) {
    val icon = when (category) {
        "general" -> Icons.AutoMirrored.Filled.TrendingUp
        "smart" -> Icons.Default.AutoAwesome
        "for_you" -> Icons.Default.Insights
        "business" -> Icons.Default.BusinessCenter
        "entertainment" -> Icons.Default.Movie
        "health" -> Icons.Default.HealthAndSafety
        "science" -> Icons.Default.Science
        "sports" -> Icons.Default.SportsBasketball
        "technology" -> Icons.Default.Memory
        "bookmarks" -> Icons.Default.Bookmark
        "history" -> Icons.Default.History
        else -> null
    } ?: return
    Icon(icon, contentDescription = null, modifier = Modifier.size(Dimens.iconSizeXS))
}

private fun categoryDisplayName(category: String): String = when (category) {
    "general" -> "Top Stories"
    "smart" -> "Smart Themes"
    "for_you" -> "For You"
    "bookmarks" -> "Bookmarks"
    "history" -> "History"
    else -> category.replaceFirstChar { it.uppercase() }
}

@Composable
fun NewsList(
    articles: List<Article>,
    isLoadingMore: Boolean,
    bookmarkedUrls: Set<String>,
    onSummarize: (Article) -> Unit,
    onBookmarkToggle: (Article) -> Unit,
    onLoadMore: () -> Unit,
    onReadMore: (Article) -> Unit,
    onReadingMode: (Article) -> Unit
) {
    val listState = rememberLazyListState()
    val context = LocalContext.current

    LaunchedEffect(listState, articles.size) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index }
            .collect { lastIndex ->
                if (lastIndex != null && lastIndex >= articles.size - 5) {
                    onLoadMore()
                }
            }
    }

    LazyColumn(
        state = listState,
        contentPadding = PaddingValues(
            start = Dimens.gutterDefault,
            end = Dimens.gutterDefault,
            top = Dimens.spaceXS,
            bottom = Dimens.spaceXXXL
        ),
        verticalArrangement = Arrangement.spacedBy(Dimens.cardVerticalSpacing)
    ) {
        items(articles, key = { it.url }) { article ->
            Box(modifier = Modifier.animateItem()) {
                ArticleCard(
                    article = article,
                    onSummarize = { onSummarize(article) },
                    onBookmarkToggle = { onBookmarkToggle(article) },
                    isBookmarked = article.url in bookmarkedUrls,
                    onReadMore = { onReadMore(article) },
                    onReadingMode = { onReadingMode(article) }
                )
            }
        }

        if (isLoadingMore) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(Dimens.spaceL),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(28.dp),
                        strokeWidth = 2.5.dp
                    )
                }
            }
        }

        if (BuildConfig.NEWS_PROVIDER == "gdelt" && BuildConfig.NEWS_PROXY_BASE_URL.isBlank()) {
            item {
                TextButton(
                    onClick = { ArticleNavigator.openArticle(context, "https://www.gdeltproject.org/") },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("News data from the GDELT Project")
                }
            }
        }
    }
}

/** True when the news provider supplied excerpt or body text suitable for AI Reader Mode. */
internal fun Article.hasReaderContent(): Boolean =
    !description.isNullOrBlank() || !content.isNullOrBlank()

@Composable
fun ArticleCard(
    article: Article,
    onSummarize: () -> Unit,
    onBookmarkToggle: () -> Unit,
    isBookmarked: Boolean,
    onReadMore: () -> Unit,
    onReadingMode: () -> Unit
) {
    val context = LocalContext.current
    val supportsReaderMode = article.hasReaderContent()

    ElevatedCard(
        onClick = if (supportsReaderMode) onReadingMode else onReadMore,
        modifier = Modifier.fillMaxWidth(),
        elevation = CardDefaults.elevatedCardElevation(
            defaultElevation = 1.5.dp,
            pressedElevation = 4.dp
        ),
        shape = MaterialTheme.shapes.extraLarge
    ) {
        Box {
            Column {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(Dimens.articleImageAspectRatio)
                        .background(
                            brush = androidx.compose.ui.graphics.Brush.linearGradient(
                                colors = listOf(
                                    MaterialTheme.colorScheme.primaryContainer,
                                    MaterialTheme.colorScheme.secondaryContainer
                                )
                            )
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = Icons.Default.Public,
                            contentDescription = null,
                            modifier = Modifier.size(36.dp),
                            tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
                        )
                        Spacer(modifier = Modifier.height(Dimens.spaceXS))
                        Text(
                            text = article.source.name,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    safeImageUrl(article.urlToImage)?.let { imageUrl ->
                        AsyncImage(
                            model = imageUrl,
                            contentDescription = null,
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(Dimens.articleImageAspectRatio),
                            contentScale = ContentScale.Crop
                        )
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(60.dp)
                            .align(Alignment.TopCenter)
                            .background(
                                brush = androidx.compose.ui.graphics.Brush.verticalGradient(
                                    colors = listOf(Color.Black.copy(alpha = 0.5f), Color.Transparent)
                                )
                            )
                    )
                }

                Column(modifier = Modifier.padding(Dimens.spaceL)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = article.source.name.uppercase(),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val timeAgo = formatTimeAgo(article.publishedAt)
                        if (timeAgo.isNotEmpty()) {
                            Text(
                                text = "  •  $timeAgo",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(Dimens.spaceS))

                    Text(
                        text = article.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurface
                    )

                    article.description?.let { desc ->
                        if (desc.isNotBlank()) {
                            Spacer(modifier = Modifier.height(Dimens.spaceS))
                            Text(
                                text = desc,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(Dimens.spaceL))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (supportsReaderMode) {
                            FilledTonalButton(
                                onClick = onReadingMode,
                                shape = MaterialTheme.shapes.large,
                                contentPadding = PaddingValues(horizontal = Dimens.spaceL, vertical = Dimens.spaceS)
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.MenuBook,
                                    contentDescription = null,
                                    modifier = Modifier.size(Dimens.iconSizeS),
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Spacer(modifier = Modifier.width(Dimens.spaceS))
                                Text("Read", style = MaterialTheme.typography.labelLarge)
                            }
                        } else {
                            FilledTonalButton(
                                onClick = onReadMore,
                                shape = MaterialTheme.shapes.large,
                                contentPadding = PaddingValues(horizontal = Dimens.spaceL, vertical = Dimens.spaceS)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Public,
                                    contentDescription = null,
                                    modifier = Modifier.size(Dimens.iconSizeS),
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Spacer(modifier = Modifier.width(Dimens.spaceS))
                                Text("Open Story", style = MaterialTheme.typography.labelLarge)
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(Dimens.spaceXS)) {
                            OutlinedButton(
                                onClick = onSummarize,
                                shape = MaterialTheme.shapes.large,
                                contentPadding = PaddingValues(horizontal = Dimens.spaceM, vertical = Dimens.spaceXS),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f))
                            ) {
                                Icon(
                                    imageVector = Icons.Default.AutoAwesome,
                                    contentDescription = null,
                                    modifier = Modifier.size(Dimens.iconSizeXS),
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Spacer(modifier = Modifier.width(Dimens.spaceXS))
                                Text("Summarize", style = MaterialTheme.typography.labelMedium)
                            }

                            if (supportsReaderMode) {
                                TextButton(
                                    onClick = onReadMore,
                                    contentPadding = PaddingValues(horizontal = Dimens.spaceS)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Public,
                                        contentDescription = null,
                                        modifier = Modifier.size(Dimens.iconSizeXS),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Spacer(modifier = Modifier.width(Dimens.spaceXXS))
                                    Text("Web", style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                    }
                }
            }

            Surface(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(Dimens.spaceS),
                color = Color.Black.copy(alpha = 0.5f),
                shape = androidx.compose.foundation.shape.CircleShape
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = {
                            runCatching {
                                val sendIntent = Intent().apply {
                                    action = Intent.ACTION_SEND
                                    putExtra(Intent.EXTRA_TEXT, "${article.title}\n\nRead more: ${article.url}")
                                    type = "text/plain"
                                }
                                context.startActivity(Intent.createChooser(sendIntent, "Share Article"))
                            }
                        },
                        modifier = Modifier.size(Dimens.touchTarget)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Share,
                            contentDescription = "Share Article",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    IconButton(
                        onClick = onBookmarkToggle,
                        modifier = Modifier.size(Dimens.touchTarget)
                    ) {
                        Icon(
                            imageVector = if (isBookmarked) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                            contentDescription = if (isBookmarked) "Remove Bookmark" else "Save Bookmark",
                            tint = if (isBookmarked) MaterialTheme.colorScheme.primaryContainer else Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }
}

private fun formatTimeAgo(publishedAt: String): String {
    return try {
        val published = Instant.parse(publishedAt)
        val minutes = Duration.between(published, Instant.now()).toMinutes()
        when {
            minutes < 0 -> "Future timestamp"
            minutes < 1 -> "Just now"
            minutes < 60 -> "${minutes}m ago"
            else -> {
                val hours = minutes / 60
                if (hours < 24) "${hours}h ago" else "${hours / 24}d ago"
            }
        }
    } catch (e: Exception) {
        ""
    }
}

private fun formatCacheAge(cachedAt: Long): String {
    val minutes = Duration.between(Instant.ofEpochMilli(cachedAt), Instant.now()).toMinutes()
    return when {
        minutes < 1 -> "saved just now"
        minutes < 60 -> "saved ${minutes}m ago"
        minutes < 24 * 60 -> "saved ${minutes / 60}h ago"
        else -> "saved ${minutes / (24 * 60)}d ago"
    }
}

@Composable
private fun SmartThemesRetryCard(onRetry: () -> Unit) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Dimens.gutterDefault, vertical = Dimens.spaceXS),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Dimens.spaceL, vertical = Dimens.spaceS),
            horizontalArrangement = Arrangement.spacedBy(Dimens.spaceM),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "These headlines aren't grouped into themes.",
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            FilledTonalButton(
                onClick = onRetry,
                shape = MaterialTheme.shapes.medium,
                contentPadding = PaddingValues(horizontal = Dimens.spaceM, vertical = Dimens.spaceXS)
            ) {
                Text("Try Again", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

/**
 * Keeps its own copy of the text. [query] reaches the screen a moment after each key press,
 * and drawing the field from it directly loses letters when the next key arrives first.
 */
@Composable
internal fun SearchTextField(
    query: StateFlow<String>,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    modifier: Modifier = Modifier
) {
    var text by remember { mutableStateOf(query.value) }
    // Follows changes made elsewhere: voice search, the clear button, picking a category.
    LaunchedEffect(query) { query.collect { text = it } }

    TextField(
        value = text,
        onValueChange = {
            text = it
            onQueryChange(it)
        },
        modifier = modifier,
        placeholder = {
            Text(
                "Search global headlines...",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
            )
        },
        colors = TextFieldDefaults.colors(
            focusedContainerColor = Color.Transparent,
            unfocusedContainerColor = Color.Transparent,
            disabledContainerColor = Color.Transparent,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
        ),
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onSearch() })
    )
}
