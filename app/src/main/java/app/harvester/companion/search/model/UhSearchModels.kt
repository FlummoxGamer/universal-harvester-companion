package app.harvester.companion.search.model

import android.graphics.Bitmap

enum class SearchHeaderClearKind {
    NONE,
    RECENT_SEARCHES,
    PRIVATE_SESSION,
    HISTORY,
}

sealed class UhSearchListItem {
    data class Header(
        val title: String,
        val clearKind: SearchHeaderClearKind = SearchHeaderClearKind.NONE,
    ) : UhSearchListItem()

    data class InstantAnswer(
        val expression: String,
        val result: String,
        val category: String,
    ) : UhSearchListItem()

    data class Suggestion(
        val title: String,
        val type: SuggestionType,
        val isPrivate: Boolean = false,
        val sourceUrls: List<String> = emptyList(),
    ) : UhSearchListItem()

    data class History(
        val title: String,
        val url: String,
        val icon: Bitmap?,
    ) : UhSearchListItem()

    data class CurrentTab(
        val title: String,
        val url: String,
        val icon: Bitmap?,
    ) : UhSearchListItem()

    val isDeletableHistory: Boolean
        get() = this is History || (this is Suggestion && this.type == SuggestionType.HISTORY)

    fun stableKey(): String = when (this) {
        is Header -> "header_${title}_${clearKind.name}"
        is InstantAnswer -> "instant_${category}_${expression}"
        is CurrentTab -> "current_tab"
        is Suggestion -> "sug_${type.name}_${isPrivate}_${title}"
        is History -> "hist_${url}"
    }
}

enum class SuggestionType {
    SEARCH,
    TRENDING,
    HISTORY,
}
