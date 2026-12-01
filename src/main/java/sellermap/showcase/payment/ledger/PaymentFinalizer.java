package sellermap.showcase.payment.ledger;

import org.springframework.stereotype.Service;
import sellermap.showcase.payment.ledger.SubscriptionPostings.Posted;
import sellermap.showcase.payment.service.BillingGateway;
import sellermap.showcase.payment.service.BillingGateway.PaymentLookup;

/**
 * 결제 확정의 유일한 입구. 대행사를 조회만 하고, 확정은 원장 트랜잭션 하나로 기록한다. 청구는 하지 않는다.
 * 청구 응답을 받은 실행, 응답을 잃은 실행, 겹쳐서 청구권을 못 받은 실행이 모두 이 길로 확정한다.
 */
@Service
public class PaymentFinalizer {

    private final SubscriptionOrders ledger;
    private final SubscriptionPostings postings;
    private final BillingGateway gateway;

    public PaymentFinalizer(SubscriptionOrders ledger, SubscriptionPostings postings, BillingGateway gateway) {
        this.ledger = ledger;
        this.postings = postings;
        this.gateway = gateway;
    }

    public Posted finalizeSubscription(Long owner, String payment) {
        PaymentOrder order = ledger.readOwned(owner, payment);
        if (order.isFinalized()) {
            return new Posted(order, false);
        }
        PaymentLookup evidence = null;
        try {
            evidence = gateway.lookup(payment);
        } catch (RuntimeException ignored) {
            // 조회 실패는 null로 넘겨 주문에 PG_LOOKUP_UNAVAILABLE로 남긴다.
        }
        return postings.post(owner, payment, evidence);
    }
}
