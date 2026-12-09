package io.nncdevel.utcp.impl;

import io.nncdevel.utcp.data.Tool;
import io.nncdevel.utcp.spi.ConcurrentToolRepository;
import io.nncdevel.utcp.spi.ToolSearchStrategy;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/**
 * Ranks tools by how well their tags and description match the words of a query. Registered as the
 * {@code tag_and_description_word_match} search strategy type with the options {@code tag_weight} (default
 * {@value #DEFAULT_TAG_WEIGHT}) and {@code description_weight} (default {@value #DEFAULT_DESCRIPTION_WEIGHT}).
 *
 * <p>
 * Scoring, with words being the distinct runs of Unicode word characters ({@code \w+}) of the lower-cased text:
 * <ul>
 * <li>Each non-empty tag adds {@code tag_weight} at most once: when the lower-cased tag occurs anywhere in the
 * lower-cased query (so multi-word tags such as {@code "current weather"} match as a phrase), or when any word of the
 * tag is a query word.</li>
 * <li>Each distinct description word longer than two characters that is also a query word adds
 * {@code description_weight}. Short words such as "a" or "of" are ignored because they match almost everything.</li>
 * </ul>
 *
 * <p>
 * Tools with a score of zero are kept and ranked last, as the specification describes, so that a vague query still
 * lists the available tools. Tools with equal scores keep the repository order. When {@code anyOfTagsRequired} is
 * non-empty, only tools with at least one of those tags (compared case-insensitively) are considered; {@code null} or
 * an empty list means no tag filter, because an empty requirement cannot be meant to exclude every tool.
 *
 * @param tagWeight the score added per matching tag
 * @param descriptionWeight the score added per matching description word
 */
public record TagAndDescriptionWordMatchStrategy(double tagWeight, double descriptionWeight)
        implements
            ToolSearchStrategy {

    /** The value of {@code tool_search_strategy_type}. */
    public static final String TYPE = "tag_and_description_word_match";
    /** The default value of {@code tag_weight}. */
    public static final double DEFAULT_TAG_WEIGHT = 3.0;
    /** The default value of {@code description_weight}. */
    public static final double DEFAULT_DESCRIPTION_WEIGHT = 1.0;

    private static final int MIN_DESCRIPTION_WORD_LENGTH = 3;
    private static final int ZERO_WIDTH_NON_JOINER = 0x200C;
    private static final int ZERO_WIDTH_JOINER = 0x200D;

    /** Creates the strategy with the default weights. */
    public TagAndDescriptionWordMatchStrategy() {
        this(DEFAULT_TAG_WEIGHT, DEFAULT_DESCRIPTION_WEIGHT);
    }

    @Override
    public List<Tool> searchTools(ConcurrentToolRepository toolRepository, String query, int limit,
            @Nullable List<String> anyOfTagsRequired) {
        String lowerQuery = query.toLowerCase(Locale.ROOT);
        Set<String> queryWords = words(lowerQuery);
        Set<String> requiredTags = Objects.requireNonNullElse(anyOfTagsRequired, List.<String>of()).stream()
                .map(t -> t.toLowerCase(Locale.ROOT))
                .collect(Collectors.toSet());

        List<Scored> scored = new ArrayList<>();
        for (Tool tool : toolRepository.getTools()) {
            if (requiredTags.isEmpty() || hasAnyTag(tool, requiredTags)) {
                scored.add(new Scored(tool, score(tool, lowerQuery, queryWords)));
            }
        }
        // List.sort is stable, so equal scores keep the repository order.
        scored.sort(Comparator.comparingDouble(Scored::score).reversed());
        long maxResults = Long.MAX_VALUE;
        if (limit > 0) {
            maxResults = limit;
        }
        return scored.stream().limit(maxResults).map(Scored::tool).toList();
    }

    private double score(Tool tool, String lowerQuery, Set<String> queryWords) {
        double score = 0;
        for (String tag : tool.tags()) {
            String lowerTag = tag.toLowerCase(Locale.ROOT);
            if (lowerTag.isEmpty()) {
                continue;
            }
            if (lowerQuery.contains(lowerTag) || words(lowerTag).stream().anyMatch(queryWords::contains)) {
                score += tagWeight;
            }
        }
        for (String word : words(tool.description().toLowerCase(Locale.ROOT))) {
            if (word.length() >= MIN_DESCRIPTION_WORD_LENGTH && queryWords.contains(word)) {
                score += descriptionWeight;
            }
        }
        return score;
    }

    private static boolean hasAnyTag(Tool tool, Set<String> lowerTags) {
        return tool.tags().stream().anyMatch(t -> lowerTags.contains(t.toLowerCase(Locale.ROOT)));
    }

    /**
     * Returns the maximal runs of word code points, in order of first appearance.
     *
     * @param text the text
     * @return the distinct words
     */
    static Set<String> words(String text) {
        Set<String> words = new LinkedHashSet<>();
        int start = -1;
        int i = 0;
        while (i < text.length()) {
            int c = text.codePointAt(i);
            if (!isWordCodePoint(c) && start >= 0) {
                words.add(text.substring(start, i));
                start = -1;
            } else if (isWordCodePoint(c) && start < 0) {
                start = i;
            }
            i += Character.charCount(c);
        }
        if (start >= 0) {
            words.add(text.substring(start));
        }
        return words;
    }

    /**
     * Tells whether a code point is a word character in the Unicode sense: alphabetic, a mark, a decimal digit,
     * connector punctuation such as {@code _}, or a join control (U+200C, U+200D).
     *
     * @param c the code point
     * @return {@code true} for a word character
     */
    static boolean isWordCodePoint(int c) {
        int type = Character.getType(c);
        return Character.isAlphabetic(c) || type == Character.NON_SPACING_MARK || type == Character.ENCLOSING_MARK
                || type == Character.COMBINING_SPACING_MARK || type == Character.DECIMAL_DIGIT_NUMBER
                || type == Character.CONNECTOR_PUNCTUATION || c == ZERO_WIDTH_NON_JOINER || c == ZERO_WIDTH_JOINER;
    }

    private record Scored(Tool tool, double score) {
    }
}
