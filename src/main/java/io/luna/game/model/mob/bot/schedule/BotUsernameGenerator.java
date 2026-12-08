package io.luna.game.model.mob.bot.schedule;

import com.google.common.collect.ImmutableSet;
import com.google.common.primitives.Chars;
import io.luna.game.model.mob.PlayerCredentials;
import io.luna.util.RandomUtils;
import io.luna.util.markov.MarkovChain;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Generates bot usernames from the username {@link MarkovChain}, then cleans and filters them so they read like names
 * a player would pick.
 * <p>
 * The username model has no end-of-name state, and its digit transitions only repeat a few patterns. Raw output
 * starts and stops mid-word and often ends in a long run of the same digit. This generator starts every name at a
 * word boundary, keeps the words before the first digit, and cuts long names at a break between words. A small
 * share of new names use digits in place of letters inside a word.
 *
 * @author TheLining
 */
public final class BotUsernameGenerator {

    /**
     * The maximum length of a username.
     */
    private static final int MAX_LENGTH = 12;

    /**
     * The minimum length of a username.
     */
    private static final int MIN_LENGTH = 4;

    /**
     * The number of states generated per attempt, including the leading space. This is longer than
     * {@link #MAX_LENGTH} so long names can be cut back to a break between words.
     */
    private static final int GENERATED_LENGTH = 18;

    /**
     * The number of attempts made before giving up when readable base names are already in use.
     */
    private static final int MAX_ATTEMPTS = 96;

    /**
     * The chance of stylizing a name with one or more internal digit substitutions.
     */
    private static final double LEET_CHANCE = 0.08;
    private static final double MULTIPLE_SUBSTITUTIONS_CHANCE = 0.25;
    private static final String LEET_LETTERS = "oieast";
    private static final String LEET_DIGITS = "013457";

    /**
     * Matches number suffixes and their optional separators in existing names.
     */
    private static final Pattern NUMBER_SUFFIX = Pattern.compile("[0-9_ ]+$");

    /**
     * The minimum next-state entropy, in bits, for a position to count as a break between two words.
     * <p>
     * Inside a word only a few letters tend to follow, but after a complete word almost any letter can.
     */
    private static final double WORD_BREAK_ENTROPY = 3.0;

    /**
     * Matches the letters and spaces before the first digit.
     */
    private static final Pattern LEADING_WORDS = Pattern.compile("^[a-z ]+");

    /**
     * Matches a character repeated three or more times in a row.
     */
    private static final Pattern REPEATED_CHARACTER = Pattern.compile("(.)\\1{2,}");

    /**
     * Matches two or more spaces in a row.
     */
    private static final Pattern REPEATED_SPACES = Pattern.compile(" {2,}");

    /**
     * Matches a vowel.
     */
    private static final Pattern VOWEL = Pattern.compile("[aeiouy]");

    /**
     * Matches a run of four or more consonants.
     */
    private static final Pattern CONSONANT_RUN = Pattern.compile("[^aeiouy ]{4,}");

    /**
     * Matches a word that starts by repeating itself, or is repeated by the next word.
     */
    private static final Pattern REPEATED_WORD = Pattern.compile("(?:^| )([a-z]{3,}) ?\\1");

    /**
     * The username Markov chain.
     */
    private final MarkovChain<Character> chain;

    /**
     * The longest context in the chain's transition table.
     */
    private final int contextSize;

    /**
     * Creates a new {@link BotUsernameGenerator}.
     *
     * @param chain The username Markov chain.
     */
    public BotUsernameGenerator(MarkovChain<Character> chain) {
        this.chain = chain;
        contextSize = chain.getTransitions().keySet().stream().mapToInt(List::size).max().orElse(0);
    }

    /**
     * Generates a cleaned username.
     *
     * @param available Tests whether a username can still be used.
     * @return The username, or an empty optional if no usable name was generated.
     */
    public Optional<String> generate(Predicate<String> available) {
        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            String username = nextUsername();
            if (username != null && available.test(username)) {
                return Optional.of(username);
            }
        }
        return Optional.empty();
    }

    /**
     * Generates and cleans one username.
     *
     * @return The username, or {@code null} if the generated name was rejected.
     */
    private String nextUsername() {
        // Starting from a space puts the first letters in the same contexts as the start of a word.
        List<Character> generated = chain.generate(' ', GENERATED_LENGTH, ImmutableSet.of());
        String raw = new String(Chars.toArray(generated)).toLowerCase(Locale.ROOT);
        Matcher leadingWords = LEADING_WORDS.matcher(raw);
        if (!leadingWords.find()) {
            return null;
        }
        String words = REPEATED_CHARACTER.matcher(leadingWords.group()).replaceAll("$1$1");
        words = REPEATED_SPACES.matcher(words).replaceAll(" ").trim();

        if (words.length() > MAX_LENGTH) {
            int wordBreak = findWordBreak(words);
            if (wordBreak == -1) {
                return null;
            }
            words = words.substring(0, wordBreak).trim();
        }
        if (!isReadable(words)) {
            return null;
        }
        String username = words.replace(' ', '_');
        if (RandomUtils.roll(LEET_CHANCE)) {
            username = stylize(username);
        }
        return PlayerCredentials.isValidUsername(username) ? username : null;
    }

    /**
     * Returns the letters of a bot's name with its word boundaries, for matching its activity tags.
     *
     * @param username The saved or generated username.
     * @return The name with a legacy number suffix removed and internal digit substitutions reversed.
     */
    static String baseName(String username) {
        String name = NUMBER_SUFFIX.matcher(username.toLowerCase(Locale.ROOT)).replaceFirst("");
        StringBuilder letters = new StringBuilder(name);
        for (int i = 0; i < letters.length(); i++) {
            int digit = LEET_DIGITS.indexOf(letters.charAt(i));
            if (digit != -1) {
                letters.setCharAt(i, LEET_LETTERS.charAt(digit));
            }
        }
        return letters.toString();
    }

    /**
     * Identifies bot names that differ only by a numeric suffix, separators or supported digit substitutions.
     *
     * @param username The saved or generated username.
     * @return The key used to check whether the bot name's base is taken.
     */
    public static String baseKey(String username) {
        return baseName(username).replace("_", "").replace(" ", "");
    }

    /**
     * Substitutes digits inside words so the original letters can be recovered from a saved name.
     *
     * @param username The cleaned, unstyled username.
     * @return The styled name, or the original if there are no eligible letters.
     */
    private static String stylize(String username) {
        List<Integer> positions = new ArrayList<>();
        for (int i = 1; i < username.length() - 1; i++) {
            if (LEET_LETTERS.indexOf(username.charAt(i)) != -1 &&
                    username.charAt(i - 1) != '_' && username.charAt(i + 1) != '_') {
                positions.add(i);
            }
        }
        if (positions.isEmpty()) {
            return username;
        }

        Collections.shuffle(positions, ThreadLocalRandom.current());
        int substitutions = positions.size() > 1 && RandomUtils.roll(MULTIPLE_SUBSTITUTIONS_CHANCE) ?
                RandomUtils.inclusive(2, Math.min(3, positions.size())) : 1;
        StringBuilder styled = new StringBuilder(username);
        for (int i = 0; i < substitutions; i++) {
            int position = positions.get(i);
            int letter = LEET_LETTERS.indexOf(username.charAt(position));
            styled.setCharAt(position, LEET_DIGITS.charAt(letter));
        }
        return styled.toString();
    }

    /**
     * Finds the last break between words that keeps the name within the username length limit.
     *
     * @param words The words to cut.
     * @return The index to cut at, or {@code -1} if there is no break.
     */
    private int findWordBreak(String words) {
        for (int index = MAX_LENGTH; index >= MIN_LENGTH; index--) {
            if (words.charAt(index) == ' ' || nextStateEntropy(words.substring(0, index)) >= WORD_BREAK_ENTROPY) {
                return index;
            }
        }
        return -1;
    }

    /**
     * Computes the entropy of the states that can follow {@code prefix}, using the chain's longest context.
     *
     * @param prefix The generated text so far.
     * @return The entropy in bits, or {@code 0} if the chain has no transitions for the context.
     */
    private double nextStateEntropy(String prefix) {
        if (prefix.length() < contextSize) {
            return 0;
        }
        List<Character> context = Chars.asList(prefix.substring(prefix.length() - contextSize).toCharArray());
        Map<Character, Long> nextStates = chain.getTransitions().get(context);
        if (nextStates == null || nextStates.isEmpty()) {
            return 0;
        }
        double total = nextStates.values().stream().mapToLong(Long::longValue).sum();
        double entropy = 0;
        for (long weight : nextStates.values()) {
            double probability = weight / total;
            entropy -= probability * Math.log(probability) / Math.log(2);
        }
        return entropy;
    }

    /**
     * Checks whether {@code words} read like a name: long enough, at most two words, every word has a vowel, and no
     * long consonant runs or repeated words.
     *
     * @param words The words to check.
     * @return {@code true} if the words can be used in a username.
     */
    private boolean isReadable(String words) {
        if (words.length() < MIN_LENGTH || CONSONANT_RUN.matcher(words).find() ||
                REPEATED_WORD.matcher(words).find()) {
            return false;
        }
        String[] split = words.split(" ");
        if (split.length > 2) {
            return false;
        }
        for (String word : split) {
            if (!VOWEL.matcher(word).find()) {
                return false;
            }
        }
        return true;
    }
}
