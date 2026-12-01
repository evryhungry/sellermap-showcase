package sellermap.showcase.payment.ledger;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import java.time.LocalDate;

/** 주문이 무엇을 사는지. 주문을 만들 때의 빌링키와 만료일을 고정해, 확정 시점에 바뀐 값과 비교한다. */
@Entity
public class SubscriptionIntent {

    @Id
    private Long orderId;

    private String productId;

    private String billingKey;

    /** 이 갱신이 이어 붙는 만료일. 결제 ID를 만든 값이다. */
    private LocalDate renewalAnchor;

    /** 대행사에 보낸 날. 같은 날에는 다시 보내지 않는다. */
    private LocalDate dispatchedDay;

    private LocalDate periodStart;

    private LocalDate periodEnd;

    protected SubscriptionIntent() {
    }

    static SubscriptionIntent renewal(Long orderId, String productId, String billingKey, LocalDate renewalAnchor) {
        SubscriptionIntent i = new SubscriptionIntent();
        i.orderId = orderId;
        i.productId = productId;
        i.billingKey = billingKey;
        i.renewalAnchor = renewalAnchor;
        return i;
    }

    void dispatched(LocalDate day) {
        this.dispatchedDay = day;
    }

    void cancel() {
        this.dispatchedDay = null;
    }

    void posted(LocalDate start, LocalDate end) {
        this.periodStart = start;
        this.periodEnd = end;
    }

    public Long getOrderId() { return orderId; }
    public String getProductId() { return productId; }
    public String getBillingKey() { return billingKey; }
    public LocalDate getRenewalAnchor() { return renewalAnchor; }
    public LocalDate getDispatchedDay() { return dispatchedDay; }
    public LocalDate getPeriodStart() { return periodStart; }
    public LocalDate getPeriodEnd() { return periodEnd; }
}
