package com.interviewme.moderation.profanity;

import com.interviewme.moderation.profanity.repository.ProfanityWhitelistRepository;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Pattern;

/**
 * Word-boundary + Levenshtein-1 profanity gate for public-facing name-like
 * fields (Company.name, Company.tagline, Company.agentName, Profile.agentName,
 * Profile.headline). Loads en + pt-BR + es lists from classpath at startup; reads
 * admin overrides from the profanity_whitelist table on startup and on a
 * 5-minute schedule (plus synchronous flush via {@link #flushWhitelistCache}).
 *
 * <p>Whole-word match only (Scunthorpe protection). Levenshtein-1 catches
 * trivial l33t substitutions ("f@ck", "sh1t"). Anything past distance 1 is
 * out of scope — false-positive rate explodes.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ProfanityChecker {

    private static final String EN_PATH = "moderation/profanity-en.txt";
    private static final String PT_BR_PATH = "moderation/profanity-pt-BR.txt";
    /** Spec 061 — short, Levenshtein-safe Spanish list (see the header of the file). */
    private static final String ES_PATH = "moderation/profanity-es.txt";
    /** Split on chars that are neither letter, digit, apostrophe, nor a
     *  l33t-substitution char ('@' for 'a', '$' for 's', '!' for 'i'), AND
     *  on lower-to-upper boundaries ("FuckYou" -> "Fuck","You"). The l33t
     *  carve-out keeps "F@ck" as a single token so Levenshtein-1 can match. */
    private static final Pattern TOKEN_SPLIT = Pattern.compile("[^\\p{L}\\p{N}'@$!]+|(?<=\\p{Ll})(?=\\p{Lu})|(?<=\\p{Lu})(?=\\p{Lu}\\p{Ll})");

    private final ProfanityWhitelistRepository whitelistRepository;

    private volatile Set<String> wordList = Collections.emptySet();
    private volatile Set<String> whitelist = Collections.emptySet();

    @PostConstruct
    public void init() {
        Set<String> combined = new HashSet<>();
        combined.addAll(loadList(EN_PATH));
        combined.addAll(loadList(PT_BR_PATH));
        combined.addAll(loadList(ES_PATH));
        this.wordList = Collections.unmodifiableSet(combined);
        log.info("ProfanityChecker loaded {} terms (en + pt-BR + es combined)", combined.size());
        refreshWhitelist();
    }

    @Scheduled(fixedDelay = 5 * 60 * 1000L)
    public void refreshWhitelist() {
        try {
            Set<String> fresh = whitelistRepository.findAllTerms();
            this.whitelist = fresh == null
                    ? Collections.emptySet()
                    : Collections.unmodifiableSet(new HashSet<>(fresh));
        } catch (Exception ex) {
            log.warn("ProfanityChecker whitelist refresh failed: {}", ex.getMessage());
        }
    }

    /**
     * Synchronous cache flush invoked after admin POST/DELETE on the
     * whitelist endpoint so the next request sees the override immediately.
     */
    public synchronized void flushWhitelistCache() {
        refreshWhitelist();
    }

    public ProfanityCheckResult check(String text) {
        if (text == null || text.isBlank()) {
            return ProfanityCheckResult.ok();
        }

        // Split first (case-aware on UPPER->lower transitions only at proper
        // word boundaries), then lowercase each token for matching. We also
        // include each space/punctuation chunk as a token so a contiguous
        // string like "FUCK" or "fUcK" matches the dictionary form once
        // case is normalised.
        String[] rawTokens = TOKEN_SPLIT.split(text);
        Set<String> hits = new LinkedHashSet<>();

        // Also tokenise on punctuation only (no case-split) so "FUCK" and
        // "fUcK" land as a single 4-letter token.
        java.util.List<String> all = new java.util.ArrayList<>();
        java.util.Collections.addAll(all, rawTokens);
        java.util.Collections.addAll(all, text.split("[^\\p{L}\\p{N}'@$!]+"));

        for (String raw : all) {
            if (raw == null || raw.isEmpty()) continue;
            String token = raw.toLowerCase(Locale.ROOT);
            if (whitelist.contains(token)) continue;

            // Literal whole-word match against the original lowercased token
            if (wordList.contains(token)) {
                hits.add(token);
                continue;
            }
            // l33t-normalised form: @->a, 0->o, 1->i, 3->e, 4->a, 5->s, 7->t, $->s, !->i
            String normalized = leetNormalize(token);
            if (!normalized.equals(token) && wordList.contains(normalized)) {
                hits.add(normalized);
                continue;
            }
            // Levenshtein-1 fuzzy match against either form
            String matched = fuzzyHit(token);
            if (matched == null && !normalized.equals(token)) {
                matched = fuzzyHit(normalized);
            }
            if (matched != null) hits.add(matched);
        }

        if (hits.isEmpty()) {
            return ProfanityCheckResult.ok();
        }
        return ProfanityCheckResult.dirty(new ArrayList<>(hits));
    }

    private String fuzzyHit(String token) {
        if (token.length() < 4) return null;
        for (String word : wordList) {
            if (word.length() < 4) continue;
            if (Math.abs(word.length() - token.length()) > 1) continue;
            if (whitelist.contains(word)) continue;
            if (Levenshtein.distance(token, word, 1) <= 1) {
                return word;
            }
        }
        return null;
    }

    private String leetNormalize(String token) {
        StringBuilder sb = new StringBuilder(token.length());
        for (int i = 0; i < token.length(); i++) {
            char c = token.charAt(i);
            switch (c) {
                case '@', '4' -> sb.append('a');
                case '0' -> sb.append('o');
                case '1', '!' -> sb.append('i');
                case '3' -> sb.append('e');
                case '5', '$' -> sb.append('s');
                case '7' -> sb.append('t');
                default -> sb.append(c);
            }
        }
        return sb.toString();
    }

    private Set<String> loadList(String classpath) {
        Set<String> out = new HashSet<>();
        ClassPathResource resource = new ClassPathResource(classpath);
        if (!resource.exists()) {
            log.warn("ProfanityChecker missing word list: {}", classpath);
            return out;
        }
        try (InputStream is = resource.getInputStream();
             BufferedReader reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                String trimmed = line.trim().toLowerCase(Locale.ROOT);
                if (trimmed.isEmpty() || trimmed.startsWith("#")) continue;
                out.add(trimmed);
            }
        } catch (Exception ex) {
            log.error("ProfanityChecker failed to read {}: {}", classpath, ex.getMessage());
        }
        return out;
    }
}
