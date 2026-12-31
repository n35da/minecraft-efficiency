package org.texboobcat.tessellate.region;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.annotation.Nullable;

// What every entity that a selector finds must have: a tag, or a score in an objective. When no
// entity can have one of them, the search is over before it starts. Datapacks run such searches
// every tick for things that are rarely there, a boss or a frozen mob, and each one walks every
// entity of the server on the main thread.
public final class SelectorNeeds {

    // As Brigadier reads an unquoted string.
    private static final String NAME = "[0-9A-Za-z_.+-]+";
    private static final Pattern TAG = Pattern.compile("tag\\s*=\\s*(" + NAME + ")");
    private static final Pattern SCORES = Pattern.compile("scores\\s*=\\s*\\{(.*)}",
        Pattern.DOTALL);
    private static final Pattern SCORE = Pattern.compile("(?:^|,)\\s*(" + NAME + ")\\s*=");

    private final List<String> tags = new ArrayList<>();
    private final List<String> objectives = new ArrayList<>();

    // option: one option as written, such as "tag=x", "tag=!x" or "scores={a=1..,b=2}". Anything
    // that is not a plain need, a negated tag for one, is ignored.
    public void read(String option) {
        String text = option.strip();
        Matcher tag = TAG.matcher(text);
        if (tag.matches()) {
            this.tags.add(tag.group(1));
            return;
        }
        Matcher scores = SCORES.matcher(text);
        if (scores.matches()) {
            Matcher score = SCORE.matcher(scores.group(1));
            while (score.find()) {
                this.objectives.add(score.group(1));
            }
        }
    }

    public boolean isEmpty() {
        return this.tags.isEmpty() && this.objectives.isEmpty();
    }

    public boolean cannotBeMet(Predicate<String> tagNeverSeen, Predicate<String> nobodyHasScore) {
        for (String tag : this.tags) {
            if (tagNeverSeen.test(tag)) {
                return true;
            }
        }
        for (String objective : this.objectives) {
            if (nobodyHasScore.test(objective)) {
                return true;
            }
        }
        return false;
    }

    // Implemented by EntitySelector.
    public interface Holder {
        void tessellate$setNeeds(@Nullable SelectorNeeds needs);
    }
}
