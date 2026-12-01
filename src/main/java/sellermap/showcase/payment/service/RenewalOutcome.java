package sellermap.showcase.payment.service;

public record RenewalOutcome(RenewalResult result, String paymentId, Long chargedAmount) {

    public static RenewalOutcome of(RenewalResult result) {
        return new RenewalOutcome(result, null, null);
    }
}
