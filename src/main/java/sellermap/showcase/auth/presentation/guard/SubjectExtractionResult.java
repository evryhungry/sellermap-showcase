package sellermap.showcase.auth.presentation.guard;

import java.util.Optional;

public final class SubjectExtractionResult {

    public enum Failure {

        NO_TOKEN,

        INVALID_TOKEN
    }

    private static final SubjectExtractionResult NO_TOKEN =
            new SubjectExtractionResult(null, Failure.NO_TOKEN);
    private static final SubjectExtractionResult INVALID_TOKEN =
            new SubjectExtractionResult(null, Failure.INVALID_TOKEN);

    private final Long subject;
    private final Failure failure;

    private SubjectExtractionResult(Long subject, Failure failure) {
        this.subject = subject;
        this.failure = failure;
    }

    public static SubjectExtractionResult success(long subject) {
        return new SubjectExtractionResult(subject, null);
    }

    public static SubjectExtractionResult noToken() {
        return NO_TOKEN;
    }

    public static SubjectExtractionResult invalidToken() {
        return INVALID_TOKEN;
    }

    public boolean isSuccess() {
        return failure == null;
    }

    public Optional<Long> subject() {
        return Optional.ofNullable(subject);
    }

    public Optional<Failure> failure() {
        return Optional.ofNullable(failure);
    }

    @Override
    public String toString() {
        return isSuccess() ? "SubjectExtractionResult[subject=" + subject + "]"
                : "SubjectExtractionResult[failure=" + failure + "]";
    }
}
