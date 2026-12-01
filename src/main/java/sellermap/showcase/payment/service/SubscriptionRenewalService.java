package sellermap.showcase.payment.service;

import org.springframework.stereotype.Service;
import sellermap.showcase.payment.ledger.PaymentFinalizer;
import sellermap.showcase.payment.ledger.SubscriptionIntent;
import sellermap.showcase.payment.ledger.SubscriptionOrders;
import sellermap.showcase.payment.ledger.SubscriptionOrders.RenewalReservation;
import sellermap.showcase.payment.ledger.SubscriptionPostings;
import sellermap.showcase.payment.ledger.SubscriptionPostings.Posted;
import sellermap.showcase.payment.service.BillingGateway.ChargeResult;
import sellermap.showcase.payment.service.BillingGateway.PaymentLookup;
import sellermap.showcase.payment.service.RenewalIsolatedException.Reason;

/**
 * 사용자 한 명의 갱신. 주문 예약 → 청구권 → 청구 → 거절 처리 → 확정 순서로 원장을 거친다.
 * 강등은 자동갱신 꺼짐과 카드 사유가 확정된 거절 두 길뿐이고 정상 반환으로 알린다.
 * 그 밖의 모든 실패는 {@link RenewalIsolatedException}으로 던져 구독을 건드리지 않는다.
 */
@Service
public class SubscriptionRenewalService {

    private static final String TIMEOUT = "TIMEOUT";

    private final SubscriptionOrders ledger;
    private final SubscriptionPostings postings;
    private final PaymentFinalizer finalizer;
    private final BillingGateway gateway;

    public SubscriptionRenewalService(SubscriptionOrders ledger, SubscriptionPostings postings,
                                      PaymentFinalizer finalizer, BillingGateway gateway) {
        this.ledger = ledger;
        this.postings = postings;
        this.finalizer = finalizer;
        this.gateway = gateway;
    }

    public RenewalOutcome renewSubscriptionWithOutcome(Long owner) {
        RenewalReservation reserved = ledger.reserveRenewal(owner);
        if (reserved.result() != null) {
            return RenewalOutcome.of(reserved.result());
        }
        String payment = reserved.order().getPaymentId();

        // 어제 보냈는데 결과를 모르는 주문은, 대행사가 이 결제 ID를 모른다고 확인될 때만 다시 보낸다.
        var retry = ledger.renewalRetryProbe(owner, payment);
        if (retry != null && confirmedMissing(payment)) {
            ledger.allowMissingRenewalRetry(owner, retry);
        }

        ChargeResult response = null;
        if (ledger.claim(owner, payment)) {
            SubscriptionIntent i = ledger.snapshot(reserved.order().getId());
            response = charge(payment, i.getBillingKey(), reserved.order().getAmount());
            if (!response.paid() && SubscriptionPostings.PG_PROVIDER.equals(response.errorType())) {
                if (postings.declineOrIsolate(owner, payment, response)) {
                    return new RenewalOutcome(RenewalResult.DOWNGRADED_PAYMENT_FAILED, payment, null);
                }
                throw isolated(response, Reason.NON_CARD_PG_DECLINE);
            }
        }

        // 청구 응답이 성공이어도 확정은 조회로 한다. 청구권을 못 받은 실행도 여기서 같은 주문을 확정한다.
        Posted completed = finalizer.finalizeSubscription(owner, payment);
        if (completed.order().isFinalized()) {
            return completed.fresh()
                    ? new RenewalOutcome(RenewalResult.RENEWED, payment, completed.order().getAmount())
                    : RenewalOutcome.of(RenewalResult.SKIPPED_IDEMPOTENT);
        }
        throw isolated(response, response != null && TIMEOUT.equals(response.errorType())
                ? (SubscriptionPostings.PG_LOOKUP_UNAVAILABLE.equals(completed.order().getVerificationCode())
                        ? Reason.TIMEOUT_PROBE_FAILED
                        : Reason.TIMEOUT_UNPAID)
                : isolationReason(response == null ? null : response.errorType()));
    }

    /** 응답을 받지 못한 청구는 TIMEOUT으로 태깅한다. 운영에서는 PortOne 클라이언트가 이 태깅을 한다. */
    private ChargeResult charge(String payment, String billingKey, long amount) {
        try {
            return gateway.charge(payment, billingKey, amount);
        } catch (RuntimeException e) {
            return ChargeResult.failed(TIMEOUT, null, null, null);
        }
    }

    private boolean confirmedMissing(String payment) {
        try {
            return gateway.lookup(payment) == PaymentLookup.NOT_FOUND;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static RenewalIsolatedException isolated(ChargeResult r, Reason reason) {
        return new RenewalIsolatedException(reason,
                r == null ? null : r.errorType(),
                r == null ? null : r.httpStatus(),
                r == null ? null : r.pgCode(),
                r == null ? null : r.pgMessage());
    }

    private static Reason isolationReason(String type) {
        if (type == null) {
            return Reason.INFRA;
        }
        return switch (type) {
            case "PG_PROVIDER" -> Reason.NON_CARD_PG_DECLINE;
            case "INVALID_REQUEST", "DISCOUNT_AMOUNT_EXCEEDS_TOTAL_AMOUNT", "SUM_OF_PARTS_EXCEEDS_TOTAL_AMOUNT" ->
                    Reason.INVALID_REQUEST;
            case "BILLING_KEY_NOT_FOUND", "BILLING_KEY_ALREADY_DELETED" -> Reason.BILLING_KEY_GONE;
            default -> Reason.INFRA;
        };
    }
}
