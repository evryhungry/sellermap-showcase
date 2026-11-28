package sellermap.showcase.renewal;

import org.springframework.stereotype.Service;
import sellermap.showcase.renewal.BillingGateway.ChargeResult;
import sellermap.showcase.renewal.RenewalIsolatedException.Reason;
import sellermap.showcase.renewal.SubscriptionOrders.RenewalReservation;

import java.util.Optional;
import java.util.Set;

/**
 * 사용자 한 명의 갱신. 강등은 자동갱신 꺼짐과 카드 사유가 확정된 거절 두 길뿐이고 정상 반환으로 알린다.
 * 그 밖의 모든 실패는 {@link RenewalIsolatedException}으로 던져 구독을 건드리지 않는다.
 */
@Service
public class SubscriptionRenewalService {

    private static final String PG_PROVIDER = "PG_PROVIDER";
    private static final Set<String> INVALID_REQUEST_TYPES = Set.of(
            "INVALID_REQUEST", "DISCOUNT_AMOUNT_EXCEEDS_TOTAL_AMOUNT", "SUM_OF_PARTS_EXCEEDS_TOTAL_AMOUNT");
    private static final Set<String> BILLING_KEY_GONE_TYPES = Set.of(
            "BILLING_KEY_NOT_FOUND", "BILLING_KEY_ALREADY_DELETED");

    private final SubscriptionOrders orders;
    private final BillingGateway gateway;

    public SubscriptionRenewalService(SubscriptionOrders orders, BillingGateway gateway) {
        this.orders = orders;
        this.gateway = gateway;
    }

    public RenewalOutcome renewSubscriptionWithOutcome(Long userId) {
        RenewalReservation reserved = orders.reserveRenewal(userId);
        if (reserved.result() != null) {
            return RenewalOutcome.of(reserved.result());
        }

        ChargeResult charged = reserved.resumed() ? resume(reserved) : charge(reserved);
        if (charged.paid()) {
            RenewalResult result = orders.finalizePaid(userId, reserved.paymentId());
            return new RenewalOutcome(result, reserved.paymentId(), reserved.amount());
        }
        if (PG_PROVIDER.equals(charged.errorType())
                && RenewalDeclineClassifier.isCardDecline(charged.pgCode(), charged.pgMessage())) {
            RenewalResult result = orders.downgradeForCardDecline(userId, reserved.paymentId(), charged.pgMessage());
            return new RenewalOutcome(result, reserved.paymentId(), null);
        }
        throw new RenewalIsolatedException(reasonOf(charged.errorType()), charged.errorType(),
                charged.httpStatus(), charged.pgCode(), charged.pgMessage());
    }

    /** 앞선 실행이 응답을 못 받고 끝난 주문. 이미 결제됐으면 다시 청구하지 않고 확정만 한다. */
    private ChargeResult resume(RenewalReservation reserved) {
        Optional<ChargeResult> known;
        try {
            known = gateway.find(reserved.paymentId());
        } catch (RuntimeException e) {
            throw new RenewalIsolatedException(Reason.TIMEOUT_UNKNOWN, "TIMEOUT", null, null, null);
        }
        if (known.isPresent() && known.get().paid()) {
            return known.get();
        }
        return charge(reserved);
    }

    private ChargeResult charge(RenewalReservation reserved) {
        try {
            return gateway.charge(reserved.paymentId(), reserved.billingKey(), reserved.amount());
        } catch (RuntimeException e) {
            throw new RenewalIsolatedException(Reason.TIMEOUT_UNKNOWN, "TIMEOUT", null, null, null);
        }
    }

    private static Reason reasonOf(String errorType) {
        if (PG_PROVIDER.equals(errorType)) {
            return Reason.NON_CARD_PG_DECLINE;
        }
        if (errorType != null && INVALID_REQUEST_TYPES.contains(errorType)) {
            return Reason.INVALID_REQUEST;
        }
        if (errorType != null && BILLING_KEY_GONE_TYPES.contains(errorType)) {
            return Reason.BILLING_KEY_GONE;
        }
        return Reason.INFRA;
    }
}
