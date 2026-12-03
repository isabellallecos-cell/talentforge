package com.talentforge.api.interview;

import java.util.List;

/** The requested slot overlaps scheduled interviews (409 {@code scheduling_conflict}). */
public class SchedulingConflictException extends RuntimeException {

    private final List<SchedulingConflict> conflicts;

    public SchedulingConflictException(List<SchedulingConflict> conflicts) {
        super("The interview overlaps " + conflicts.size()
                + " scheduled interview(s) of the same people. Choose another time or other interviewers.");
        this.conflicts = List.copyOf(conflicts);
    }

    public List<SchedulingConflict> getConflicts() {
        return conflicts;
    }

    /** Body of the 409: the usual envelope plus the clashes. */
    public record Body(String code, String message, List<SchedulingConflict> conflicts) {
    }
}
