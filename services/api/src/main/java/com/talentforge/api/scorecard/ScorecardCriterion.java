package com.talentforge.api.scorecard;

import java.util.Arrays;
import java.util.Optional;

/**
 * The fixed criteria every interviewer rates. Asking the same questions of
 * every candidate keeps feedback comparable; the list is code (and a CHECK in
 * V8) so a change is reviewed and migrated like any other.
 */
public enum ScorecardCriterion {
    ROLE_SKILLS("role_skills", "Role skills",
            "Shows the skills the job needs, with concrete examples."),
    PROBLEM_SOLVING("problem_solving", "Problem solving",
            "Breaks a problem down, weighs options and explains trade-offs."),
    COMMUNICATION("communication", "Communication",
            "Explains ideas clearly and checks they were understood."),
    COLLABORATION("collaboration", "Collaboration",
            "Works with others, gives and takes feedback, shares credit.");

    private final String key;
    private final String label;
    private final String description;

    ScorecardCriterion(String key, String label, String description) {
        this.key = key;
        this.label = label;
        this.description = description;
    }

    public String key() {
        return key;
    }

    public String label() {
        return label;
    }

    public String description() {
        return description;
    }

    public static Optional<ScorecardCriterion> parse(String key) {
        return Arrays.stream(values()).filter(c -> c.key.equals(key)).findFirst();
    }
}
