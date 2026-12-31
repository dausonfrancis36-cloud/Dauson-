package com.example.ui.screens.search

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.outlined.ContactPage
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.sms.ContactsDataSource
import com.example.data.sms.SenderIdRecognizer
import com.example.domain.model.AttachmentKind
import com.example.domain.model.ContactInfo
import com.example.domain.model.MessageProtocol
import com.example.domain.model.SearchAttachmentFilter
import com.example.domain.model.SearchDateFilter
import com.example.domain.model.SearchProtocolFilter
import com.example.domain.model.SearchSortOrder
import com.example.domain.model.SmartSearchResult
import com.example.domain.search.SmartSearchEngine
import com.example.ui.components.AvatarBadge
import com.example.ui.components.EmptyStateView
import com.example.ui.util.TimestampFormatter
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SmartSearchScreen(
    uiState: SmartSearchUiState,
    showBackButton: Boolean = true,
    onBackClick: () -> Unit,
    onQueryChanged: (String) -> Unit,
    onProtocolFilterSelected: (SearchProtocolFilter) -> Unit,
    onAttachmentFilterSelected: (SearchAttachmentFilter) -> Unit,
    onDateFilterSelected: (SearchDateFilter) -> Unit,
    onCustomDateRangeSelected: (Long, Long) -> Unit,
    onSortOrderSelected: (SearchSortOrder) -> Unit = {},
    onRetry: () -> Unit = {},
    onResetFilters: () -> Unit,
    onClearAll: () -> Unit,
    onCommitHistory: () -> Unit,
    onApplyRecentSearch: (String) -> Unit,
    onRemoveRecentSearch: (String) -> Unit,
    onClearSearchHistory: () -> Unit,
    onResultClick: (SmartSearchResult) -> Unit,
    onContactClick: (ContactInfo) -> Unit,
    modifier: Modifier = Modifier
) {
    val focusRequester = remember { FocusRequester() }
    var showDatePicker by remember { mutableStateOf(false) }
    var showSortMenu by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }

    if (showDatePicker) {
        val pickerState = rememberDateRangePickerState(
            initialSelectedStartDateMillis = uiState.criteria.customStartMillis,
            initialSelectedEndDateMillis = uiState.criteria.customEndMillis
        )
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        val start = pickerState.selectedStartDateMillis
                        val end = pickerState.selectedEndDateMillis ?: start
                        if (start != null && end != null) {
                            onCustomDateRangeSelected(start, end)
                        }
                        showDatePicker = false
                    },
                    enabled = pickerState.selectedStartDateMillis != null
                ) {
                    Text("Apply")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) {
                    Text("Cancel")
                }
            }
        ) {
            DateRangePicker(
                state = pickerState,
                title = {
                    Text(
                        text = "Select message date range",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp)
                    )
                },
                modifier = Modifier.height(420.dp)
            )
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0)
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            // Search App Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (showBackButton) {
                    IconButton(
                        onClick = onBackClick,
                        modifier = Modifier.testTag("search_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Navigate back"
                        )
                    }
                } else {
                    Spacer(modifier = Modifier.width(6.dp))
                }

                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shape = RoundedCornerShape(28.dp),
                    tonalElevation = 1.dp,
                    border = BorderStroke(
                        1.dp,
                        if (uiState.criteria.query.isNotEmpty()) {
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                        } else {
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
                        }
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Box(
                            modifier = Modifier.weight(1f),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            if (uiState.criteria.query.isEmpty()) {
                                Text(
                                    text = "Search messages, contacts, numbers...",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            BasicTextField(
                                value = uiState.criteria.query,
                                onValueChange = onQueryChanged,
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(onSearch = { onCommitHistory() }),
                                textStyle = MaterialTheme.typography.bodyMedium.copy(
                                    color = MaterialTheme.colorScheme.onSurface
                                ),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(focusRequester)
                                    .testTag("smart_search_input")
                            )
                        }

                        if (uiState.criteria.query.isNotEmpty()) {
                            IconButton(
                                onClick = { onQueryChanged("") },
                                modifier = Modifier.testTag("smart_search_clear_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Clear search query",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Protocol & Date Filter Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SearchProtocolFilter.entries.forEach { protocol ->
                    FilterChip(
                        selected = uiState.criteria.protocolFilter == protocol,
                        onClick = { onProtocolFilterSelected(protocol) },
                        label = { Text(protocol.label) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                        ),
                        modifier = Modifier.testTag("search_protocol_${protocol.name}")
                    )
                }

                Spacer(modifier = Modifier.width(4.dp))

                SearchDateFilter.entries.forEach { dateFilter ->
                    val label = if (dateFilter == SearchDateFilter.CUSTOM_RANGE &&
                        uiState.criteria.customStartMillis != null
                    ) {
                        formatCustomRangeLabel(
                            uiState.criteria.customStartMillis,
                            uiState.criteria.customEndMillis
                        )
                    } else {
                        dateFilter.label
                    }
                    FilterChip(
                        selected = uiState.criteria.dateFilter == dateFilter,
                        onClick = {
                            if (dateFilter == SearchDateFilter.CUSTOM_RANGE) {
                                showDatePicker = true
                            } else {
                                onDateFilterSelected(dateFilter)
                            }
                        },
                        leadingIcon = if (dateFilter == SearchDateFilter.CUSTOM_RANGE) {
                            {
                                Icon(
                                    imageVector = Icons.Outlined.CalendarToday,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        } else {
                            null
                        },
                        label = { Text(label) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onSecondaryContainer
                        ),
                        modifier = Modifier.testTag("search_date_${dateFilter.name}")
                    )
                }
            }

            // Attachment Filter Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SearchAttachmentFilter.entries.forEach { attFilter ->
                    FilterChip(
                        selected = uiState.criteria.attachmentFilter == attFilter,
                        onClick = { onAttachmentFilterSelected(attFilter) },
                        leadingIcon = attachmentFilterIcon(attFilter)?.let { icon ->
                            {
                                Icon(
                                    imageVector = icon,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        },
                        label = { Text(attFilter.label) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.tertiaryContainer,
                            selectedLabelColor = MaterialTheme.colorScheme.onTertiaryContainer
                        ),
                        modifier = Modifier.testTag("search_attachment_${attFilter.name}")
                    )
                }

                if (uiState.criteria.hasActiveFilters) {
                    TextButton(
                        onClick = onResetFilters,
                        modifier = Modifier.testTag("reset_search_filters_button")
                    ) {
                        Text("Reset filters")
                    }
                }
            }

            AnimatedVisibility(visible = uiState.isSearching || uiState.isRepositoryLoading) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                )
            }

            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                modifier = Modifier.padding(top = 4.dp)
            )

            if (!uiState.hasReadSmsPermission) {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.72f),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                        .testTag("search_permission_notice")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ErrorOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "SMS permission is required to search your SMS and MMS messages.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            if (uiState.errorMessage != null && !uiState.showErrorState) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.8f),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                        .testTag("search_error_banner")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ErrorOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = uiState.errorMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = onRetry,
                            modifier = Modifier.testTag("search_retry_button")
                        ) {
                            Text("Retry")
                        }
                    }
                }
            }

            when {
                uiState.showHistoryEmptyState -> {
                    SearchHistoryAndQuickFiltersContent(
                        recentSearches = uiState.recentSearches,
                        onApplyRecentSearch = onApplyRecentSearch,
                        onRemoveRecentSearch = onRemoveRecentSearch,
                        onClearSearchHistory = onClearSearchHistory,
                        onQuickAttachmentFilter = onAttachmentFilterSelected,
                        onQuickProtocolFilter = onProtocolFilterSelected,
                        onQuickDateFilter = onDateFilterSelected
                    )
                }

                uiState.showErrorState -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(16.dp)
                            .testTag("search_error_state"),
                        contentAlignment = Alignment.Center
                    ) {
                        EmptyStateView(
                            title = "Search unavailable",
                            subtitle = uiState.errorMessage
                                ?: "Unable to search your messages right now. Please try again.",
                            actionLabel = "Retry",
                            onActionClick = onRetry
                        )
                    }
                }

                uiState.showNoResults -> {
                    val emptySubtitle = if (uiState.criteria.trimmedQuery.isNotEmpty()) {
                        "No SMS or MMS messages matched \"${uiState.criteria.trimmedQuery}\" with your current filters."
                    } else {
                        "No SMS or MMS messages matched your selected filters."
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(16.dp)
                            .testTag("search_empty_state"),
                        contentAlignment = Alignment.Center
                    ) {
                        EmptyStateView(
                            title = "No matching messages",
                            subtitle = emptySubtitle,
                            actionLabel = "Clear search & filters",
                            onActionClick = onClearAll
                        )
                    }
                }

                else -> {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("smart_search_results_list"),
                        contentPadding = PaddingValues(
                            start = 14.dp,
                            end = 14.dp,
                            top = 10.dp,
                            bottom = 28.dp
                        ),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (uiState.results.isNotEmpty()) {
                            item(key = "results_count_header") {
                                val count = uiState.results.size
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 4.dp, vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = if (count == 1) "1 matching message" else "$count matching messages",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Box {
                                        FilterChip(
                                            selected = uiState.criteria.sortOrder != SearchSortOrder.NEWEST_FIRST,
                                            onClick = { showSortMenu = true },
                                            leadingIcon = {
                                                Icon(
                                                    imageVector = Icons.Rounded.SwapVert,
                                                    contentDescription = "Sort results by date",
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            },
                                            label = { Text(uiState.criteria.sortOrder.label) },
                                            modifier = Modifier.testTag("search_sort_toggle")
                                        )
                                        DropdownMenu(
                                            expanded = showSortMenu,
                                            onDismissRequest = { showSortMenu = false }
                                        ) {
                                            SearchSortOrder.entries.forEach { order ->
                                                DropdownMenuItem(
                                                    text = { Text(order.label) },
                                                    onClick = {
                                                        showSortMenu = false
                                                        onSortOrderSelected(order)
                                                    },
                                                    modifier = Modifier.testTag("search_sort_${order.name}")
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            items(
                                items = uiState.results,
                                key = { it.uniqueKey }
                            ) { result ->
                                SmartSearchResultCard(
                                    result = result,
                                    query = uiState.criteria.trimmedQuery,
                                    onClick = {
                                        onCommitHistory()
                                        onResultClick(result)
                                    }
                                )
                            }
                        }

                        if (uiState.matchingContacts.isNotEmpty()) {
                            item(key = "search_contacts_header") {
                                Text(
                                    text = "Contacts",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(
                                        start = 4.dp,
                                        top = if (uiState.results.isNotEmpty()) 12.dp else 2.dp,
                                        bottom = 2.dp
                                    )
                                )
                            }

                            items(
                                items = uiState.matchingContacts,
                                key = { "search_contact_${it.id}_${it.normalizedNumber}" }
                            ) { contact ->
                                SearchContactCard(
                                    contact = contact,
                                    query = uiState.criteria.trimmedQuery,
                                    onClick = {
                                        onCommitHistory()
                                        onContactClick(contact)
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
private fun SearchHistoryAndQuickFiltersContent(
    recentSearches: List<String>,
    onApplyRecentSearch: (String) -> Unit,
    onRemoveRecentSearch: (String) -> Unit,
    onClearSearchHistory: () -> Unit,
    onQuickAttachmentFilter: (SearchAttachmentFilter) -> Unit,
    onQuickProtocolFilter: (SearchProtocolFilter) -> Unit,
    onQuickDateFilter: (SearchDateFilter) -> Unit
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("search_history_container"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (recentSearches.isNotEmpty()) {
            item(key = "recent_header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Recent searches",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    TextButton(
                        onClick = onClearSearchHistory,
                        modifier = Modifier.testTag("clear_search_history_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteSweep,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Clear history")
                    }
                }
            }

            items(
                items = recentSearches,
                key = { "history_$it" }
            ) { term ->
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .clickable { onApplyRecentSearch(term) }
                        .testTag("recent_search_item_$term")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.History,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = term,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = { onRemoveRecentSearch(term) }
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Remove from search history",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }

        item(key = "search_tips_card") {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Find messages fast",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Search privately on-device across contact names, phone numbers, SMS/MMS text, and attachments.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = false,
                            onClick = { onQuickAttachmentFilter(SearchAttachmentFilter.PHOTO) },
                            leadingIcon = {
                                Icon(Icons.Outlined.Image, contentDescription = null, modifier = Modifier.size(16.dp))
                            },
                            label = { Text("Photos") }
                        )
                        FilterChip(
                            selected = false,
                            onClick = { onQuickAttachmentFilter(SearchAttachmentFilter.VIDEO) },
                            leadingIcon = {
                                Icon(Icons.Outlined.Videocam, contentDescription = null, modifier = Modifier.size(16.dp))
                            },
                            label = { Text("Videos") }
                        )
                        FilterChip(
                            selected = false,
                            onClick = { onQuickAttachmentFilter(SearchAttachmentFilter.AUDIO) },
                            leadingIcon = {
                                Icon(Icons.Outlined.AudioFile, contentDescription = null, modifier = Modifier.size(16.dp))
                            },
                            label = { Text("Audio") }
                        )
                        FilterChip(
                            selected = false,
                            onClick = { onQuickProtocolFilter(SearchProtocolFilter.MMS_ONLY) },
                            label = { Text("MMS only") }
                        )
                        FilterChip(
                            selected = false,
                            onClick = { onQuickDateFilter(SearchDateFilter.LAST_7_DAYS) },
                            label = { Text("Last 7 days") }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SmartSearchResultCard(
    result: SmartSearchResult,
    query: String,
    onClick: () -> Unit
) {
    val highlightBg = MaterialTheme.colorScheme.primaryContainer
    val highlightFg = MaterialTheme.colorScheme.onPrimaryContainer
    val contactName = result.contactName
    val hasSavedContact = !contactName.isNullOrBlank() &&
        ContactsDataSource.isActualContactName(
            contactName,
            ContactsDataSource.normalizePhoneKey(result.address)
        )
    val resolvedSenderTitle = SenderIdRecognizer.resolveDisplayTitle(
        address = result.address,
        contactName = contactName
    )
    val titleText = resolvedSenderTitle
        ?: stringResource(R.string.unknown_number)
    val numberSubtitle = result.formattedAddress.ifBlank { result.address }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .testTag("search_result_${result.uniqueKey}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AvatarBadge(
                displayName = resolvedSenderTitle.orEmpty(),
                phoneNumber = numberSubtitle,
                photoUri = if (hasSavedContact) result.contactPhotoUri else null,
                size = 46.dp
            )

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = buildHighlightedAnnotatedString(
                            text = titleText,
                            query = query,
                            highlightBg = highlightBg,
                            highlightFg = highlightFg
                        ),
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontWeight = if (result.isUnread) FontWeight.Bold else FontWeight.Normal
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )

                    Spacer(modifier = Modifier.width(8.dp))

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (result.isUnread) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary)
                                    .testTag("search_unread_dot_${result.uniqueKey}")
                            )
                        }
                        ProtocolBadge(protocol = result.protocol)
                        Text(
                            text = TimestampFormatter.formatConversationTime(result.timestamp),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = if (result.isUnread) FontWeight.Bold else FontWeight.Normal
                            ),
                            color = if (result.isUnread) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                }

                if (numberSubtitle.isNotBlank() && numberSubtitle != titleText) {
                    Text(
                        text = buildHighlightedAnnotatedString(
                            text = numberSubtitle,
                            query = query,
                            highlightBg = highlightBg,
                            highlightFg = highlightFg
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(modifier = Modifier.height(4.dp))

                val previewDisplay = if (result.isOutgoing && result.body.isNotBlank()) {
                    "You: ${result.previewText}"
                } else {
                    result.previewText
                }

                Text(
                    text = buildHighlightedAnnotatedString(
                        text = previewDisplay,
                        query = query,
                        highlightBg = highlightBg,
                        highlightFg = highlightFg
                    ),
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontWeight = if (result.isUnread) FontWeight.Bold else FontWeight.Normal
                    ),
                    color = if (result.isUnread) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                val attachmentSummary = result.matchedAttachmentLabel
                if (!attachmentSummary.isNullOrBlank() || result.attachments.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    val firstKind = result.attachments.firstOrNull()?.kind
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = attachmentKindIcon(firstKind),
                            contentDescription = "Attachment indicator",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = buildHighlightedAnnotatedString(
                                text = attachmentSummary ?: (firstKind?.label ?: "Attachment"),
                                query = query,
                                highlightBg = highlightBg,
                                highlightFg = highlightFg
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchContactCard(
    contact: ContactInfo,
    query: String,
    onClick: () -> Unit
) {
    val highlightBg = MaterialTheme.colorScheme.primaryContainer
    val highlightFg = MaterialTheme.colorScheme.onPrimaryContainer

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .testTag("smart_search_contact_${contact.id}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AvatarBadge(
                displayName = contact.displayName,
                phoneNumber = contact.phoneNumber,
                photoUri = contact.photoUri,
                size = 44.dp
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = buildHighlightedAnnotatedString(
                        text = contact.displayName,
                        query = query,
                        highlightBg = highlightBg,
                        highlightFg = highlightFg
                    ),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${contact.phoneNumber} · ${contact.phoneTypeLabel}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun ProtocolBadge(protocol: MessageProtocol) {
    val container = if (protocol == MessageProtocol.MMS) {
        MaterialTheme.colorScheme.tertiaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val content = if (protocol == MessageProtocol.MMS) {
        MaterialTheme.colorScheme.onTertiaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        color = container,
        shape = RoundedCornerShape(6.dp)
    ) {
        Text(
            text = protocol.name,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = content,
            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
        )
    }
}

private fun buildHighlightedAnnotatedString(
    text: String,
    query: String,
    highlightBg: Color,
    highlightFg: Color
): AnnotatedString {
    val ranges = SmartSearchEngine.findHighlightRanges(text, query)
    if (ranges.isEmpty()) return AnnotatedString(text)
    return buildAnnotatedString {
        append(text)
        ranges.forEach { range ->
            val start = range.first.coerceIn(0, text.length)
            val endExclusive = (range.last + 1).coerceIn(start, text.length)
            if (endExclusive > start) {
                addStyle(
                    style = SpanStyle(
                        background = highlightBg,
                        color = highlightFg,
                        fontWeight = FontWeight.Bold
                    ),
                    start = start,
                    end = endExclusive
                )
            }
        }
    }
}

private fun attachmentFilterIcon(filter: SearchAttachmentFilter) = when (filter) {
    SearchAttachmentFilter.ANY_MESSAGE -> null
    SearchAttachmentFilter.WITH_ATTACHMENTS -> Icons.Outlined.AttachFile
    SearchAttachmentFilter.PHOTO -> Icons.Outlined.Image
    SearchAttachmentFilter.VIDEO -> Icons.Outlined.Videocam
    SearchAttachmentFilter.AUDIO -> Icons.Outlined.AudioFile
    SearchAttachmentFilter.DOCUMENT -> Icons.Outlined.Description
    SearchAttachmentFilter.VCARD -> Icons.Outlined.ContactPage
    SearchAttachmentFilter.LOCATION -> Icons.Outlined.LocationOn
}

private fun attachmentKindIcon(kind: AttachmentKind?) = when (kind) {
    AttachmentKind.IMAGE -> Icons.Outlined.Image
    AttachmentKind.VIDEO -> Icons.Outlined.Videocam
    AttachmentKind.AUDIO -> Icons.Outlined.AudioFile
    AttachmentKind.DOCUMENT -> Icons.Outlined.Description
    AttachmentKind.VCARD -> Icons.Outlined.ContactPage
    AttachmentKind.LOCATION -> Icons.Outlined.LocationOn
    null -> Icons.Outlined.AttachFile
}

private fun formatCustomRangeLabel(startMillis: Long?, endMillis: Long?): String {
    if (startMillis == null) return "Date range"
    val fmt = DateFormat.getDateInstance(DateFormat.SHORT)
    val startStr = fmt.format(Date(startMillis))
    val endStr = endMillis?.let { fmt.format(Date(it)) }
    return if (endStr == null || endStr == startStr) startStr else "$startStr – $endStr"
}
