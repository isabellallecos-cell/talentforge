package com.talentforge.api.application;

import static com.talentforge.api.application.ApplicationStage.HIRED;
import static com.talentforge.api.application.ApplicationStage.INTERVIEW;
import static com.talentforge.api.application.ApplicationStage.OFFER;
import static com.talentforge.api.application.ApplicationStage.REJECTED;
import static com.talentforge.api.application.ApplicationStage.SCREENING;
import static com.talentforge.api.application.ApplicationStage.SUBMITTED;
import static com.talentforge.api.application.ApplicationStage.WITHDRAWN;

import com.talentforge.api.access.Permission;
import com.talentforge.api.access.RolePermissions;
import com.talentforge.api.identity.Role;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * Hiring stages and the moves between them. No I/O, so every rule is unit
 * tested in {@code ApplicationPipelineTest}.
 *
 * <pre>
 * submitted ─▶ screening ─▶ interview ─▶ offer ─▶ hired
 *                  ▲  ◀─back─┘   ▲ ◀─back─┘
 *                  │             │
 *   rejected ──reconsider        any active stage ─▶ rejected | withdrawn
 * </pre>
 *
 * Moving forward needs no reason. Stepping back, rejecting, withdrawing and
 * reconsidering a rejection always record why. Hired and withdrawn are final.
 */
public final class ApplicationPipeline {

    /** The permission every stage move needs. */
    public static final Permission MOVE_PERMISSION = Permission.CANDIDATES_MANAGE;

    private static final Map<ApplicationStage, Set<ApplicationStage>> MOVES = new EnumMap<>(ApplicationStage.class);

    static {
        MOVES.put(SUBMITTED, EnumSet.of(SCREENING, REJECTED, WITHDRAWN));
        MOVES.put(SCREENING, EnumSet.of(INTERVIEW, REJECTED, WITHDRAWN));
        MOVES.put(INTERVIEW, EnumSet.of(OFFER, SCREENING, REJECTED, WITHDRAWN));
        MOVES.put(OFFER, EnumSet.of(HIRED, INTERVIEW, REJECTED, WITHDRAWN));
        MOVES.put(HIRED, EnumSet.noneOf(ApplicationStage.class));
        MOVES.put(REJECTED, EnumSet.of(SCREENING));
        MOVES.put(WITHDRAWN, EnumSet.noneOf(ApplicationStage.class));
        MOVES.replaceAll((stage, targets) -> Collections.unmodifiableSet(targets));
    }

    private ApplicationPipeline() {
    }

    public static boolean canMove(ApplicationStage from, ApplicationStage to) {
        return MOVES.get(from).contains(to);
    }

    /** Stages reachable from {@code from} in one move, whoever asks. */
    public static Set<ApplicationStage> targets(ApplicationStage from) {
        return MOVES.get(from);
    }

    /** A reason is required unless the move goes one step forward through the pipeline. */
    public static boolean requiresReason(ApplicationStage from, ApplicationStage to) {
        return to == REJECTED || to == WITHDRAWN || from == REJECTED || to.ordinal() < from.ordinal();
    }

    /** Stages the caller can move the application to right now; the web app shows exactly these. */
    public static Set<ApplicationStage> allowedTargets(ApplicationStage from, Role role) {
        return RolePermissions.allows(role, MOVE_PERMISSION) ? MOVES.get(from) : Set.of();
    }
}
