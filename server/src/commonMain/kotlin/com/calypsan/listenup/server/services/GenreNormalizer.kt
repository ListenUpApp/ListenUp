package com.calypsan.listenup.server.services

import com.calypsan.listenup.api.result.AppResult

/**
 * Built-in genre normalization.
 *
 * Resolves a raw scanner genre string to canonical taxonomy slug(s) via a baked-in
 * alias map (Audible's category taxonomy + common variations). This is the AUTO path;
 * the curator `genre_aliases` DB table (custom mappings) and `pending_book_genres`
 * (unresolved) remain the higher-precedence and fallback paths respectively, in
 * [BookRepository.processGenreStrings].
 *
 * Keys and lookups both go through [GenreSlug] so the map aligns with the seeded
 * taxonomy's canonical slugs (see [GenreSlug]'s KDoc on the deliberate `& -> and` rule).
 */
object GenreNormalizer {
    private fun slugify(raw: String): String? =
        when (val r = GenreSlug.normalize(raw)) {
            is AppResult.Success -> r.data
            is AppResult.Failure -> null
        }

    /**
     * Canonical taxonomy slugs the alias map resolves to — the single source of truth for the
     * right-hand side of [RAW_ALIASES]. Named constants keep the taxonomy typo-proof and let the
     * map read as "raw key -> canonical slug" instead of a wall of repeated string literals.
     */
    private object Slug {
        const val ADVENTURE = "adventure"
        const val BIOGRAPHY_MEMOIR = "biography-memoir"
        const val BUSINESS_FINANCE = "business-finance"
        const val CHILDREN_YOUNG_ADULT = "children-young-adult"
        const val CONTEMPORARY_ROMANCE = "contemporary-romance"
        const val COZY_MYSTERY = "cozy-mystery"
        const val CRIME_FICTION = "crime-fiction"
        const val EPIC_FANTASY = "epic-fantasy"
        const val FANTASY = "fantasy"
        const val FICTION = "fiction"
        const val HEALTH_FITNESS = "health-fitness"
        const val HISTORICAL_FICTION = "historical-fiction"
        const val HISTORY = "history"
        const val HORROR = "horror"
        const val HUMOR = "humor"
        const val LITERARY_FICTION = "literary-fiction"
        const val LITRPG = "litrpg"
        const val MYSTERY_THRILLER = "mystery-thriller"
        const val NON_FICTION = "non-fiction"
        const val PARANORMAL_ROMANCE = "paranormal-romance"
        const val POLITICS_SOCIAL = "politics-social"
        const val PROGRESSION_FANTASY = "progression-fantasy"
        const val RELIGION_SPIRITUALITY = "religion-spirituality"
        const val ROMANCE = "romance"
        const val ROMANTASY = "romantasy"
        const val SCIENCE_FICTION = "science-fiction"
        const val SCIENCE_NATURE = "science-nature"
        const val SELF_HELP = "self-help"
        const val SWORD_AND_SORCERY = "sword-and-sorcery"
        const val TECHNOLOGY = "technology"
        const val TRAVEL = "travel"
        const val YOUNG_ADULT = "young-adult"
    }

    /** Go `CanonicalAliases`, transcribed verbatim from `internal/genre/aliases.go`. Keys re-normalized via [GenreSlug] at load. */
    private val RAW_ALIASES: Map<String, List<String>> =
        mapOf(
            // ===========================================
            // AUDIBLE TOP-LEVEL CATEGORIES (24 categories)
            // ===========================================
            // Arts & Entertainment
            "arts-entertainment" to [Slug.FICTION],
            "arts-and-entertainment" to [Slug.FICTION],
            "arts & entertainment" to [Slug.FICTION],
            // Biographies & Memoirs
            "biographies-memoirs" to [Slug.BIOGRAPHY_MEMOIR],
            "biographies-and-memoirs" to [Slug.BIOGRAPHY_MEMOIR],
            "biographies & memoirs" to [Slug.BIOGRAPHY_MEMOIR],
            "biography-memoirs" to [Slug.BIOGRAPHY_MEMOIR],
            "biography & memoir" to [Slug.BIOGRAPHY_MEMOIR],
            // Business & Careers
            "business-careers" to [Slug.BUSINESS_FINANCE],
            "business-and-careers" to [Slug.BUSINESS_FINANCE],
            "business & careers" to [Slug.BUSINESS_FINANCE],
            // Children's Audiobooks
            "children-s-audiobooks" to [Slug.CHILDREN_YOUNG_ADULT],
            "childrens-audiobooks" to [Slug.CHILDREN_YOUNG_ADULT],
            "children-s-books" to [Slug.CHILDREN_YOUNG_ADULT],
            "childrens-books" to [Slug.CHILDREN_YOUNG_ADULT],
            "children" to [Slug.CHILDREN_YOUNG_ADULT],
            // Comedy & Humor
            "comedy-humor" to [Slug.HUMOR],
            "comedy-and-humor" to [Slug.HUMOR],
            "comedy & humor" to [Slug.HUMOR],
            "comedy" to [Slug.HUMOR],
            // Computers & Technology
            "computers-technology" to [Slug.TECHNOLOGY],
            "computers-and-technology" to [Slug.TECHNOLOGY],
            "computers & technology" to [Slug.TECHNOLOGY],
            // Education & Learning
            "education-learning" to [Slug.NON_FICTION],
            "education-and-learning" to [Slug.NON_FICTION],
            "education & learning" to [Slug.NON_FICTION],
            "education" to [Slug.NON_FICTION],
            // Erotica (& Sexuality)
            "erotica-sexuality" to [Slug.ROMANCE],
            "erotica" to [Slug.ROMANCE],
            // Health & Wellness
            "health-wellness" to [Slug.HEALTH_FITNESS],
            "health-and-wellness" to [Slug.HEALTH_FITNESS],
            "health & wellness" to [Slug.HEALTH_FITNESS],
            // History (top-level)
            "history" to [Slug.HISTORY],
            // Home & Garden
            "home-garden" to [Slug.NON_FICTION],
            "home-and-garden" to [Slug.NON_FICTION],
            "home & garden" to [Slug.NON_FICTION],
            // LGBTQ+ Audiobooks
            "lgbtq-audiobooks" to [Slug.FICTION],
            "lgbtq" to [Slug.FICTION],
            "lgbt" to [Slug.FICTION],
            // Literature & Fiction
            "literature-fiction" to [Slug.FICTION],
            "literature-and-fiction" to [Slug.FICTION],
            "literature & fiction" to [Slug.FICTION],
            "literature" to [Slug.FICTION],
            // Money & Finance
            "money-finance" to [Slug.BUSINESS_FINANCE],
            "money-and-finance" to [Slug.BUSINESS_FINANCE],
            "money & finance" to [Slug.BUSINESS_FINANCE],
            // Mystery, Thriller & Suspense
            "mystery-thriller-suspense" to [Slug.MYSTERY_THRILLER],
            "mystery-thriller-and-suspense" to [Slug.MYSTERY_THRILLER],
            "mystery-thriller & suspense" to [Slug.MYSTERY_THRILLER],
            "mystery, thriller & suspense" to [Slug.MYSTERY_THRILLER],
            "mystery, thriller and suspense" to [Slug.MYSTERY_THRILLER],
            // Politics & Social Sciences
            "politics-social-sciences" to [Slug.POLITICS_SOCIAL],
            "politics-and-social-sciences" to [Slug.POLITICS_SOCIAL],
            "politics & social sciences" to [Slug.POLITICS_SOCIAL],
            // Relationships, Parenting & Personal Development
            "relationships-parenting-personal-development" to [Slug.SELF_HELP],
            "relationships-parenting-and-personal-development" to [Slug.SELF_HELP],
            "parenting-families" to [Slug.SELF_HELP],
            "parenting-and-families" to [Slug.SELF_HELP],
            "parenting & families" to [Slug.SELF_HELP],
            "personal-development" to [Slug.SELF_HELP],
            // Religion & Spirituality
            "religion-spirituality" to [Slug.RELIGION_SPIRITUALITY],
            "religion-and-spirituality" to [Slug.RELIGION_SPIRITUALITY],
            "religion & spirituality" to [Slug.RELIGION_SPIRITUALITY],
            // Romance
            "romance" to [Slug.ROMANCE],
            // Science & Engineering
            "science-engineering" to [Slug.SCIENCE_NATURE],
            "science-and-engineering" to [Slug.SCIENCE_NATURE],
            "science & engineering" to [Slug.SCIENCE_NATURE],
            // Science Fiction & Fantasy
            "science-fiction-fantasy" to [Slug.SCIENCE_FICTION, Slug.FANTASY],
            "science-fiction-and-fantasy" to [Slug.SCIENCE_FICTION, Slug.FANTASY],
            "science fiction & fantasy" to [Slug.SCIENCE_FICTION, Slug.FANTASY],
            "sci-fi-fantasy" to [Slug.SCIENCE_FICTION, Slug.FANTASY],
            "sci-fi & fantasy" to [Slug.SCIENCE_FICTION, Slug.FANTASY],
            // Sports & Outdoors
            "sports-outdoors" to [Slug.NON_FICTION],
            "sports-and-outdoors" to [Slug.NON_FICTION],
            "sports & outdoors" to [Slug.NON_FICTION],
            // Teen & Young Adult
            "teens-young-adult" to [Slug.YOUNG_ADULT],
            "teen-young-adult" to [Slug.YOUNG_ADULT],
            "teen-and-young-adult" to [Slug.YOUNG_ADULT],
            "teen & young adult" to [Slug.YOUNG_ADULT],
            // Travel & Tourism
            "travel-tourism" to [Slug.TRAVEL],
            "travel-and-tourism" to [Slug.TRAVEL],
            "travel & tourism" to [Slug.TRAVEL],
            // ===========================================
            // LITERATURE & FICTION SUBCATEGORIES
            // ===========================================
            // Action & Adventure
            "action-adventure" to [Slug.ADVENTURE],
            "action-and-adventure" to [Slug.ADVENTURE],
            "action & adventure" to [Slug.ADVENTURE],
            // African American
            "african-american" to [Slug.FICTION],
            "african-american-fiction" to [Slug.FICTION],
            // Ancient, Classical & Medieval Literature
            "ancient-classical-medieval-literature" to [Slug.LITERARY_FICTION],
            "classical-literature" to [Slug.LITERARY_FICTION],
            "medieval-literature" to [Slug.LITERARY_FICTION],
            // Anthologies & Short Stories
            "anthologies-short-stories" to [Slug.FICTION],
            "anthologies-and-short-stories" to [Slug.FICTION],
            "anthologies & short stories" to [Slug.FICTION],
            "short-stories" to [Slug.FICTION],
            "anthologies" to [Slug.FICTION],
            // Classics
            "classics" to [Slug.LITERARY_FICTION],
            "classic" to [Slug.LITERARY_FICTION],
            "classic-fiction" to [Slug.LITERARY_FICTION],
            // Drama & Plays
            "drama-plays" to [Slug.FICTION],
            "drama-and-plays" to [Slug.FICTION],
            "drama & plays" to [Slug.FICTION],
            "drama" to [Slug.FICTION],
            "plays" to [Slug.FICTION],
            // Essays
            "essays" to [Slug.NON_FICTION],
            // Genre Fiction
            "genre-fiction" to [Slug.FICTION],
            "general-fiction" to [Slug.FICTION],
            // Historical Fiction
            "historical" to [Slug.HISTORICAL_FICTION],
            "historical-fiction" to [Slug.HISTORICAL_FICTION],
            "historical fiction" to [Slug.HISTORICAL_FICTION],
            // Horror
            "horror" to [Slug.HORROR],
            "scary" to [Slug.HORROR],
            // Humor & Satire
            "humor-satire" to [Slug.HUMOR],
            "humor-and-satire" to [Slug.HUMOR],
            "humor & satire" to [Slug.HUMOR],
            "satire" to [Slug.HUMOR],
            // Literary History & Criticism
            "literary-history-criticism" to [Slug.NON_FICTION],
            "literary-history-and-criticism" to [Slug.NON_FICTION],
            "literary-criticism" to [Slug.NON_FICTION],
            // Poetry
            "poetry" to [Slug.FICTION],
            // Women's Fiction
            "womens-fiction" to [Slug.FICTION],
            "women-s-fiction" to [Slug.FICTION],
            // World Literature
            "world-literature" to [Slug.LITERARY_FICTION],
            // ===========================================
            // SCIENCE FICTION & FANTASY SUBCATEGORIES
            // ===========================================
            // Science Fiction variations
            "sci-fi" to [Slug.SCIENCE_FICTION],
            "scifi" to [Slug.SCIENCE_FICTION],
            "sf" to [Slug.SCIENCE_FICTION],
            "science fiction" to [Slug.SCIENCE_FICTION],
            // Fantasy variations
            "high fantasy" to [Slug.EPIC_FANTASY],
            "sword and sorcery" to [Slug.SWORD_AND_SORCERY],
            "s&s" to [Slug.SWORD_AND_SORCERY],
            // Combined
            "fantasy-romance" to [Slug.FANTASY, Slug.ROMANCE],
            "romantic-fantasy" to [Slug.ROMANTASY],
            // ===========================================
            // MYSTERY, THRILLER & SUSPENSE SUBCATEGORIES
            // ===========================================
            "thriller" to [Slug.MYSTERY_THRILLER],
            "suspense" to [Slug.MYSTERY_THRILLER],
            "thriller-suspense" to [Slug.MYSTERY_THRILLER],
            "thriller-and-suspense" to [Slug.MYSTERY_THRILLER],
            "thriller & suspense" to [Slug.MYSTERY_THRILLER],
            "suspense-thriller" to [Slug.MYSTERY_THRILLER],
            "mystery-suspense" to [Slug.MYSTERY_THRILLER],
            "mysteries" to [Slug.MYSTERY_THRILLER],
            "thrillers" to [Slug.MYSTERY_THRILLER],
            "mystery-thriller" to [Slug.MYSTERY_THRILLER],
            "mystery" to [Slug.MYSTERY_THRILLER],
            "crime" to [Slug.CRIME_FICTION],
            "crime-fiction" to [Slug.CRIME_FICTION],
            "crime fiction" to [Slug.CRIME_FICTION],
            "detective" to [Slug.MYSTERY_THRILLER],
            "traditional-detectives" to [Slug.MYSTERY_THRILLER],
            "traditional detectives" to [Slug.MYSTERY_THRILLER],
            "cozy" to [Slug.COZY_MYSTERY],
            "cozy-mystery" to [Slug.COZY_MYSTERY],
            "whodunit" to [Slug.MYSTERY_THRILLER],
            // ===========================================
            // YOUNG ADULT VARIATIONS
            // ===========================================
            "ya" to [Slug.YOUNG_ADULT],
            "young adult" to [Slug.YOUNG_ADULT],
            "teen" to [Slug.YOUNG_ADULT],
            // ===========================================
            // NON-FICTION VARIATIONS
            // ===========================================
            "self-help" to [Slug.SELF_HELP],
            "selfhelp" to [Slug.SELF_HELP],
            "self help" to [Slug.SELF_HELP],
            // ===========================================
            // LITRPG / PROGRESSION FANTASY
            // ===========================================
            "litrpg" to [Slug.LITRPG],
            "lit-rpg" to [Slug.LITRPG],
            "lit rpg" to [Slug.LITRPG],
            "gamelit" to [Slug.LITRPG],
            "progression" to [Slug.PROGRESSION_FANTASY],
            "progression-fantasy" to [Slug.PROGRESSION_FANTASY],
            "cultivation" to [Slug.PROGRESSION_FANTASY],
            // ===========================================
            // ROMANCE SUBCATEGORIES
            // ===========================================
            "contemporary-romance" to [Slug.CONTEMPORARY_ROMANCE],
            "modern-romance" to [Slug.CONTEMPORARY_ROMANCE],
            "paranormal-romance" to [Slug.PARANORMAL_ROMANCE],
            "pnr" to [Slug.PARANORMAL_ROMANCE],
            // ===========================================
            // ANIMAL/CHILDREN'S FICTION
            // ===========================================
            "animal-fiction" to [Slug.FICTION],
            "animal fiction" to [Slug.FICTION],
            "animals" to [Slug.FICTION],
            // ===========================================
            // BASE CATEGORIES (identity mappings for validation)
            // ===========================================
            "fiction" to [Slug.FICTION],
            "non-fiction" to [Slug.NON_FICTION],
            "nonfiction" to [Slug.NON_FICTION],
        )

    private val CANONICAL_ALIASES: Map<String, List<String>> =
        buildMap {
            RAW_ALIASES.forEach { [rawKey, canonical] ->
                slugify(rawKey)?.let { put(it, canonical) }
            }
        }

    /**
     * Normalize a raw genre string to canonical slug(s).
     * - blank / symbol-only / over-long -> [emptyList].
     * - a known alias -> its mapped canonical slug(s).
     * - otherwise -> the bare slug (matched against the live taxonomy upstream).
     */
    fun normalizeToSlugs(raw: String): List<String> {
        val slug = slugify(raw) ?: return []
        return CANONICAL_ALIASES[slug] ?: [slug]
    }

    /** Distinct canonical slugs this map can produce — used by the taxonomy-alignment test. */
    internal fun canonicalSlugs(): Set<String> = CANONICAL_ALIASES.values.flatten().toSet()
}
