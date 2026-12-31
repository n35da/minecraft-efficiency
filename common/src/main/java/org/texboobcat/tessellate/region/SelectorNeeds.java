package org.texboobcat.tessellate.region;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.annotation.Nullable;

// What every entity that a selector finds must have: a tag, or a score in some range. When no
// entity can have one of them, the search is over before it starts. Datapacks run such searches
// every tick for things that are rarely there, a boss or a frozen mob, and each one walks every
// entity of the server on the main thread.
public final class SelectorNeeds {

    // As Brigadier reads an unquoted string.
    private static final String NAME = "[0-9A-Za-z_.+-]+";
    private static final Pattern TAG = Pattern.compile("tag\\s*=\\s*(" + NAME + ")");
    private static final Pattern TYPE_TAG = Pattern.compile("type\\s*=\\s*#([0-9a-z_.:/-]+)");
    private static final Pattern SCORES = Pattern.compile("scores\\s*=\\s*\\{(.*)}",
        Pattern.DOTALL);
    private static final Pattern SCORE = Pattern.compile("(?:^|,)\\s*(" + NAME
        + ")\\s*=\\s*([^,\\s]*)");
    private static final Pattern RANGE = Pattern.compile("(-?\\d+)?(\\.\\.)?(-?\\d+)?");

    private final List<String> tags = new ArrayList<>();
    private final List<ScoreNeed> scores = new ArrayList<>();
    @Nullable
    private String typeTag;

    // A score in the objective from min to max, both included.
    public record ScoreNeed(String objective, int min, int max) {

        public boolean isMetBy(int score) {
            return score >= this.min && score <= this.max;
        }

        // As vanilla writes a range: 5, 1.., ..5 or 1..5. A range that cannot be read here counts
        // as any score.
        static ScoreNeed of(String objective, String range) {
            Matcher parts = RANGE.matcher(range);
            try {
                if (parts.matches() && (parts.group(1) != null || parts.group(3) != null)) {
                    boolean open = parts.group(2) != null;
                    int min = parts.group(1) == null ? Integer.MIN_VALUE
                        : Integer.parseInt(parts.group(1));
                    int max = parts.group(3) == null ? Integer.MAX_VALUE
                        : Integer.parseInt(parts.group(3));
                    return new ScoreNeed(objective, min, open ? max : min);
                }
            } catch (NumberFormatException tooLarge) {
                // Any score, below.
            }
            return new ScoreNeed(objective, Integer.MIN_VALUE, Integer.MAX_VALUE);
        }
    }

    // option: one option as written, such as "tag=x", "tag=!x" or "scores={a=1..,b=2}". Anything
    // that is not a plain need, a negated tag for one, is ignored.
    public void read(String option) {
        String text = option.strip();
        Matcher tag = TAG.matcher(text);
        if (tag.matches()) {
            this.tags.add(tag.group(1));
            return;
        }
        Matcher type = TYPE_TAG.matcher(text);
        if (type.matches()) {
            this.typeTag = this.typeTag == null ? type.group(1) : this.typeTag;
            return;
        }
        Matcher scores = SCORES.matcher(text);
        if (scores.matches()) {
            Matcher score = SCORE.matcher(scores.group(1));
            while (score.find()) {
                this.scores.add(ScoreNeed.of(score.group(1), score.group(2)));
            }
        }
    }

    // The first tag that the type must be in, as written, or null.
    @Nullable
    public String typeTag() {
        return this.typeTag;
    }

    // Whether cannotBeMet has nothing to look at.
    public boolean isEmpty() {
        return this.tags.isEmpty() && this.scores.isEmpty();
    }

    public boolean cannotBeMet(Predicate<String> tagNeverSeen,
                               Predicate<ScoreNeed> nobodyHasScore) {
        for (String tag : this.tags) {
            if (tagNeverSeen.test(tag)) {
                return true;
            }
        }
        for (ScoreNeed score : this.scores) {
            if (nobodyHasScore.test(score)) {
                return true;
            }
        }
        return false;
    }

    // Implemented by EntitySelector.
    public interface Holder {
        void tessellate$setNeeds(SelectorNeeds needs);
    }
}
