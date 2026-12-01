package sellermap.showcase.auth.presentation.guard;

public enum ViolationType {

    NO_TOKEN(false),

    INVALID_TOKEN(false),

    SUBJECT_MISMATCH(false),

    UNCLASSIFIED(false),

    TARGET_UNRESOLVED(true),

    OWNER_LOOKUP_FAILED(true),

    REGISTRY_NOT_READY(true),

    DECLARATION_MISMATCH(true);

    private final boolean infrastructureSignal;

    ViolationType(boolean infrastructureSignal) {
        this.infrastructureSignal = infrastructureSignal;
    }

    public boolean isInfrastructureSignal() {
        return infrastructureSignal;
    }

    public boolean countsTowardClientCompliance() {
        return !infrastructureSignal;
    }

    public boolean countsTowardZeroStreak() {
        return this == NO_TOKEN || this == SUBJECT_MISMATCH;
    }
}
