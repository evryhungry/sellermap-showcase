package sellermap.showcase.payment.ledger;

import org.springframework.stereotype.Component;
import sellermap.showcase.payment.entity.PaymentHistory;
import sellermap.showcase.payment.repo.PaymentHistoryRepository;
import sellermap.showcase.payment.service.BillingGateway.ChargeResult;
import sellermap.showcase.payment.service.BillingGateway.PaymentLookup;
import sellermap.showcase.payment.util.RenewalDeclineClassifier;
import sellermap.showcase.user.entity.Subscriber;

import java.time.LocalDate;
import java.util.Objects;

/** 주문의 결과를 구독에 반영한다. 확정과 거절 모두 사용자 행을 잠근 뒤 주문 상태를 다시 보고 한 번만 기록한다. */
@Component
public class SubscriptionPostings {

    public static final String PG_PROVIDER = "PG_PROVIDER";
    public static final String PG_LOOKUP_UNAVAILABLE = "PG_LOOKUP_UNAVAILABLE";

    private final SubscriptionOrders ledger;
    private final PaymentHistoryRepository histories;

    public SubscriptionPostings(SubscriptionOrders ledger, PaymentHistoryRepository histories) {
        this.ledger = ledger;
        this.histories = histories;
    }

    /** @param fresh 이번 호출이 확정했으면 true. 이미 확정된 주문을 다시 만나면 false다 */
    public record Posted(PaymentOrder order, boolean fresh) {}

    /**
     * 대행사 조회 결과로 주문을 확정한다. 결제가 확인되지 않으면 주문 상태만 남기고 구독은 건드리지 않는다.
     *
     * @param evidence 대행사 조회 결과. 조회에 실패했으면 null
     */
    public Posted post(Long owner, String payment, PaymentLookup evidence) {
        return ledger.transaction(() -> {
            Subscriber u = ledger.lock(owner);
            PaymentOrder o = ledger.owned(owner, payment);
            SubscriptionIntent i = ledger.intent(o);
            if (o.isFinalized() || PaymentOrder.DECLINED.equals(o.getState())
                    || PaymentOrder.CANCELLED.equals(o.getState())) {
                return new Posted(o, false);
            }
            if (evidence != PaymentLookup.PAID) {
                if (!PaymentOrder.RETRYABLE.equals(o.getState())) {
                    o.observe(evidence == PaymentLookup.FAILED ? PaymentOrder.RETRYABLE : PaymentOrder.UNKNOWN,
                            evidence == null ? PG_LOOKUP_UNAVAILABLE : "UNVERIFIED_PAYMENT");
                }
                return new Posted(o, false);
            }
            LocalDate start = ledger.today();
            LocalDate end = start.plusMonths(1);
            // 첫 구독은 이 결제의 빌링키로 다음 갱신을 잇는다. 갱신은 결제가 오가는 사이 사용자가 자동갱신을 끄거나 카드를 바꿨으면,
            // 이번 기간은 주되 다음 갱신은 하지 않는다.
            boolean renew = !PaymentOrder.RENEWAL.equals(o.getProduct())
                    || u.isAutoRenewalEnabled() && Objects.equals(u.getBillingKey(), i.getBillingKey());
            if (renew) {
                u.startPaidPeriod(end, i.getBillingKey());
            } else {
                u.extendTo(end);
                u.stopAutoRenewal();
            }
            // 칸이 다시 웹 소유가 됐다(다음 갱신 배치 대상). 스토어 구독도 권한을 쥐고 있으면 양쪽이 청구한 것이라 경보만 남긴다.
            ledger.storeGuard.afterWebPosting(u);
            histories.save(PaymentHistory.paid(payment, owner, o.getAmount(), start, end));
            i.posted(start, end);
            o.finalizePayment(ledger.now());
            return new Posted(o, true);
        });
    }

    /**
     * 대행사가 거절한 주문. 카드 사유가 확정됐을 때만 강등하고 true를 돌려준다. 빌링키는 남겨 사용자가 카드를 고치면 다시 결제할 수 있게 한다.
     * 그 밖의 거절은 주문만 재시도 대기로 두고 false다. 구독은 그대로다.
     */
    public boolean declineOrIsolate(Long owner, String payment, ChargeResult response) {
        return ledger.transaction(() -> {
            Subscriber u = ledger.lock(owner);
            PaymentOrder o = ledger.owned(owner, payment);
            if (o.isFinalized() || PaymentOrder.DECLINED.equals(o.getState())) {
                return false;
            }
            boolean card = response != null
                    && PG_PROVIDER.equals(response.errorType())
                    && RenewalDeclineClassifier.isCardDecline(response.pgCode(), response.pgMessage());
            if (card) {
                o.observe(PaymentOrder.DECLINED, "CARD_DECLINE");
                if (PaymentOrder.RENEWAL.equals(o.getProduct())) {   // 첫 구독은 내릴 구독이 없다
                    histories.save(PaymentHistory.failedRenewal(payment, owner, o.getAmount(), response.pgMessage()));
                    ledger.downgrade(u);
                }
                return true;
            }
            // 대행사가 실패를 확정한 응답이면 다음 날 같은 결제 ID로 한 번 더 보낼 수 있다.
            boolean confirmed = response != null && PG_PROVIDER.equals(response.errorType());
            o.observe(confirmed ? PaymentOrder.RETRYABLE : PaymentOrder.UNKNOWN, "PAYMENT_ISOLATED");
            return false;
        });
    }
}
