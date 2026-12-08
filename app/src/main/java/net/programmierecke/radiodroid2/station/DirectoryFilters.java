package net.programmierecke.radiodroid2.station;

import java.util.Map;

/** Exact category selections used together when searching the station directory. */
public final class DirectoryFilters {
    public static final DirectoryFilters EMPTY = new DirectoryFilters(null, null, null);

    private final String country;
    private final String language;
    private final String genre;

    public DirectoryFilters(String country, String language, String genre) {
        this.country = country;
        this.language = language;
        this.genre = genre;
    }

    public boolean isEmpty() {
        return country == null && language == null && genre == null;
    }

    void applyTo(Map<String, String> parameters) {
        if (country != null) parameters.put("countrycode", country);
        if (language != null) {
            parameters.put("language", language);
            parameters.put("languageExact", "true");
        }
        if (genre != null) {
            parameters.put("tag", genre);
            parameters.put("tagExact", "true");
        }
    }
}
