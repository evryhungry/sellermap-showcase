package sellermap.showcase.payment.ledger;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 결제 주문 한 건의 상태. 돈이 오갔는지는 이 행의 상태로만 판단한다.
 * PREPARED(보내기 전) → UNKNOWN(보냈고 결과 모름) → FINALIZED(확정) | DECLINED(카드 거절) | RETRYABLE(대행사가 실패를 확정, 다음 날 재시도)
 * | CANCELLED(스토어 구독이 칸을 가져가 청구 없이 닫음).
 */
@Entity
@Table(uniqueConstraints = @UniqueConstraint(name = "uk_payment_order_payment_id", columnNames = "paymentId"))
public class PaymentOrder {

    public static final String RENEWAL = "RENEWAL";
    /** 웹 첫 구독 결제. */
    public static final String SUBSCRIPTION = "SUBSCRIPTION";

    public static final String PREPARED = "PREPARED";
    public static final String UNKNOWN = "UNKNOWN";
    public static final String RETRYABLE = "RETRYABLE";
    public static final String DECLINED = "DECLINED";
    public static final String FINALIZED = "FINALIZED";
    /** 청구하지 않고 닫았다. 스토어 구독이 구독 칸을 가져가 웹 갱신이 필요 없어진 주문이다. */
    public static final String CANCELLED = "CANCELLED";

    /** 아직 돈의 결과가 정해지지 않은 상태. 이 상태의 주문이 있으면 새 주문을 만들지 않고 그 주문을 이어간다. */
    public static final List<String> UNRESOLVED = List.of(PREPARED, UNKNOWN, RETRYABLE);

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** 대행사에 보내는 결제 ID. renewal_{사용자}_{만료일}이라 같은 만료일의 주문은 하나뿐이다. */
    @Column(nullable = false)
    private String paymentId;

    @Column(nullable = false)
    private Long ownerId;

    @Column(nullable = false)
    private String product;

    private long amount;

    @Column(nullable = false)
    private String state;

    /** 마지막으로 상태를 바꾼 근거. 조회 실패(PG_LOOKUP_UNAVAILABLE)와 미결제를 격리 사유에서 나눈다. */
    private String verificationCode;

    private LocalDateTime finalizedAt;

    protected PaymentOrder() {
    }

    static PaymentOrder renewal(String paymentId, Long ownerId, long amount) {
        return of(paymentId, ownerId, RENEWAL, amount);
    }

    static PaymentOrder subscription(String paymentId, Long ownerId, long amount) {
        return of(paymentId, ownerId, SUBSCRIPTION, amount);
    }

    private static PaymentOrder of(String paymentId, Long ownerId, String product, long amount) {
        PaymentOrder o = new PaymentOrder();
        o.paymentId = paymentId;
        o.ownerId = ownerId;
        o.product = product;
        o.amount = amount;
        o.state = PREPARED;
        return o;
    }

    void observe(String state, String verificationCode) {
        this.state = state;
        this.verificationCode = verificationCode;
    }

    void finalizePayment(LocalDateTime now) {
        this.state = FINALIZED;
        this.verificationCode = null;
        this.finalizedAt = now;
    }

    public boolean isFinalized() {
        return FINALIZED.equals(state);
    }

    public Long getId() { return id; }
    public String getPaymentId() { return paymentId; }
    public Long getOwnerId() { return ownerId; }
    public String getProduct() { return product; }
    public long getAmount() { return amount; }
    public String getState() { return state; }
    public String getVerificationCode() { return verificationCode; }
    public LocalDateTime getFinalizedAt() { return finalizedAt; }
}
