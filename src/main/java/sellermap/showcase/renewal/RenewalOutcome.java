package sellermap.showcase.renewal;

public record RenewalOutcome(RenewalResult result, String paymentId, Long chargedAmount) {

    static RenewalOutcome of(RenewalResult result) {
        return new RenewalOutcome(result, null, null);
    }
}
