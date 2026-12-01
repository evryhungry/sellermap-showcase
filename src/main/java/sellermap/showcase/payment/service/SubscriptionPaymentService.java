package sellermap.showcase.payment.service;

import org.springframework.stereotype.Service;
import sellermap.showcase.common.exception.ApiException;
import sellermap.showcase.common.exception.ErrorCode;
import sellermap.showcase.payment.ledger.PaymentFinalizer;
import sellermap.showcase.payment.ledger.PaymentOrder;
import sellermap.showcase.payment.ledger.SubscriptionIntent;
import sellermap.showcase.payment.ledger.SubscriptionOrders;
import sellermap.showcase.payment.ledger.SubscriptionOrders.RenewalReservation;
import sellermap.showcase.payment.ledger.SubscriptionPostings;
import sellermap.showcase.payment.ledger.SubscriptionPostings.Posted;
import sellermap.showcase.payment.service.BillingGateway.ChargeResult;
import sellermap.showcase.payment.service.BillingGateway.PaymentLookup;
import sellermap.showcase.payment.service.RenewalIsolatedException.Reason;

/**
 * 구독 결제. 웹 첫 구독({@link #registerSubscription})과 정기 갱신({@link #renewSubscriptionWithOutcome})이 같은 원장
 * (주문 → 청구권 → 청구 → 거절 처리 → 확정)을 거친다.
 *
 * <p>사용자 한 명의 갱신. 주문 예약 → 청구권 → 청구 → 거절 처리 → 확정 순서로 원장을 거친다.
 * 강등은 자동갱신 꺼짐과 카드 사유가 확정된 거절 두 길뿐이고 정상 반환으로 알린다.
 * 그 밖의 모든 실패는 {@link RenewalIsolatedException}으로 던져 구독을 건드리지 않는다.
 */
@Service
public class SubscriptionPaymentService {

    private static final String TIMEOUT = "TIMEOUT";

    private final SubscriptionOrders ledger;
    private final SubscriptionPostings postings;
    private final PaymentFinalizer finalizer;
    private final BillingGateway gateway;

    public SubscriptionPaymentService(SubscriptionOrders ledger, SubscriptionPostings postings,
                                      PaymentFinalizer finalizer, BillingGateway gateway) {
        this.ledger = ledger;
        this.postings = postings;
        this.finalizer = finalizer;
        this.gateway = gateway;
    }

    /**
     * 웹 첫 구독. 주문을 만들거나 이어가고({@link SubscriptionOrders#first}), 카드 빌링키를 묶은 뒤 같은 원장으로 결제한다.
     * 스토어 구독이 있으면 {@link SubscriptionOrders.StoreSubscriptionBlocked}(409), 웹 구독이 기간 안이면
     * {@link SubscriptionOrders.AlreadySubscribed}(409)를 던진다.
     */
    public CheckoutResult registerSubscription(Long owner, String product, String billingKey) {
        if (billingKey == null || !billingKey.matches("[A-Za-z0-9_-]{1,200}")) {
            throw new ApiException(ErrorCode.PAYMENT_ORDER_INPUT_CONFLICT);
        }
        PaymentOrder order = ledger.first(owner, product);
        ledger.bind(owner, order.getPaymentId(), billingKey);
        return executeFirst(owner, order.getPaymentId());
    }

    private CheckoutResult executeFirst(Long owner, String payment) {
        PaymentOrder current = ledger.readOwned(owner, payment);
        if (current.isFinalized() || PaymentOrder.CANCELLED.equals(current.getState())
                || PaymentOrder.DECLINED.equals(current.getState())) {
            return result(current);
        }
        if (ledger.claim(owner, payment)) {
            SubscriptionIntent i = ledger.snapshot(current.getId());
            ChargeResult response = charge(payment, i.getBillingKey(), current.getAmount());
            if (!response.paid() && SubscriptionPostings.PG_PROVIDER.equals(response.errorType())
                    && postings.declineOrIsolate(owner, payment, response)) {
                return new CheckoutResult(CheckoutResult.Status.DECLINED, payment, null);
            }
        }
        // 청구 응답이 성공이어도 확정은 조회로 한다. 갱신과 같은 확정 입구다.
        return result(finalizer.finalizeSubscription(owner, payment).order());
    }

    private CheckoutResult result(PaymentOrder o) {
        if (o.isFinalized()) {
            return new CheckoutResult(CheckoutResult.Status.PAID, o.getPaymentId(),
                    ledger.snapshot(o.getId()).getPeriodEnd());
        }
        if (PaymentOrder.DECLINED.equals(o.getState())) {
            return new CheckoutResult(CheckoutResult.Status.DECLINED, o.getPaymentId(), null);
        }
        if (PaymentOrder.CANCELLED.equals(o.getState())) {
            return new CheckoutResult(CheckoutResult.Status.CANCELLED, o.getPaymentId(), null);
        }
        return new CheckoutResult(CheckoutResult.Status.PENDING, o.getPaymentId(), null);
    }

    public RenewalOutcome renewSubscriptionWithOutcome(Long owner) {
        RenewalReservation reserved = ledger.reserveRenewal(owner);
        if (reserved.result() != null) {
            return RenewalOutcome.of(reserved.result());
        }
        String payment = reserved.order().getPaymentId();
        if (reserved.storeManaged()) {
            return reconcileStoreManaged(owner, payment);
        }

        // 어제 보냈는데 결과를 모르는 주문은, 대행사가 이 결제 ID를 모른다고 확인될 때만 다시 보낸다.
        var retry = ledger.renewalRetryProbe(owner, payment);
        if (retry != null && confirmedMissing(payment)) {
            ledger.allowMissingRenewalRetry(owner, retry);
        }

        ChargeResult response = null;
        boolean claimed = ledger.claim(owner, payment);
        // 예약 뒤에 스토어 구독이 칸을 가져가 청구권 확인에서 주문이 닫혔다. 청구하지 않았고 강등·격리할 일도 없다.
        if (!claimed && SubscriptionOrders.closedStoreManaged(ledger.readOwned(owner, payment))) {
            return RenewalOutcome.of(RenewalResult.SKIPPED_NOT_TARGET);
        }
        if (claimed) {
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

    /**
     * 스토어 구독자에게 남은, 이미 보낸 갱신 주문. 청구권을 가져가거나 청구하지 않고 조회와 공용 확정만 한다.
     * 결제됐으면 웹 확정(양쪽 원장 보존, 이중 청구 경보), 실패나 없음이 확정되면 주문을 닫고, 여전히 모르면 다음 실행에 맡긴다.
     * 스토어 구독자의 칸은 강등하거나 격리하지 않는다.
     */
    private RenewalOutcome reconcileStoreManaged(Long owner, String payment) {
        Posted completed = finalizer.finalizeSubscription(owner, payment);
        if (completed.order().isFinalized()) {
            return completed.fresh()
                    ? new RenewalOutcome(RenewalResult.RENEWED, payment, completed.order().getAmount())
                    : RenewalOutcome.of(RenewalResult.SKIPPED_IDEMPOTENT);
        }
        boolean missing = PaymentOrder.UNKNOWN.equals(completed.order().getState()) && confirmedMissing(payment);
        ledger.closeStoreManagedRenewal(owner, payment, missing);
        return RenewalOutcome.of(RenewalResult.SKIPPED_NOT_TARGET);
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
