package net.programmierecke.radiodroid2;

import androidx.annotation.StringRes;

public interface ToolbarSearch {
    String getSearchQuery();
    @StringRes int getSearchHint();
    void onSearchChanged(String text);
    default void onSearchSubmitted(String text) {}
    default boolean isSearchAvailable() { return true; }
}
