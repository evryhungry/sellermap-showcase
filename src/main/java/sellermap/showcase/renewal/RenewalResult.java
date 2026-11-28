package sellermap.showcase.renewal;

public enum RenewalResult {
    RENEWED,
    DOWNGRADED_NO_AUTORENEWAL,
    DOWNGRADED_PAYMENT_FAILED,
    SKIPPED_NOT_TARGET,
    SKIPPED_IDEMPOTENT
}
