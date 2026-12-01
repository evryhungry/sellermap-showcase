package sellermap.showcase.payment.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;

import java.time.LocalDate;

/** 구독 결제 내역. 주문이 확정(PAID)되거나 카드 사유로 거절(FAILED)됐을 때만 한 줄 남는다. */
@Entity
public class PaymentHistory {

    public static final String PAID = "PAID";
    public static final String FAILED = "FAILED";

    private static final int FAIL_REASON_MAX = 255;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String merchantUid;

    @Column(nullable = false)
    private Long ownerId;

    @Column(nullable = false)
    private String status;

    private long amount;

    private LocalDate billingCycleStart;

    private LocalDate billingCycleEnd;

    @Column(length = FAIL_REASON_MAX)
    private String failReason;

    protected PaymentHistory() {
    }

    public static PaymentHistory paid(String merchantUid, Long ownerId, long amount, LocalDate start, LocalDate end) {
        PaymentHistory h = of(merchantUid, ownerId, amount, PAID);
        h.billingCycleStart = start;
        h.billingCycleEnd = end;
        return h;
    }

    /** 대행사가 준 문구를 그대로 남긴다. 컬럼 길이를 넘으면 자른다. */
    public static PaymentHistory failedRenewal(String merchantUid, Long ownerId, long amount, String pgMessage) {
        PaymentHistory h = of(merchantUid, ownerId, amount, FAILED);
        h.failReason = pgMessage != null && pgMessage.length() > FAIL_REASON_MAX
                ? pgMessage.substring(0, FAIL_REASON_MAX) : pgMessage;
        return h;
    }

    private static PaymentHistory of(String merchantUid, Long ownerId, long amount, String status) {
        PaymentHistory h = new PaymentHistory();
        h.merchantUid = merchantUid;
        h.ownerId = ownerId;
        h.amount = amount;
        h.status = status;
        return h;
    }

    public String getMerchantUid() { return merchantUid; }
    public Long getOwnerId() { return ownerId; }
    public String getStatus() { return status; }
    public long getAmount() { return amount; }
    public LocalDate getBillingCycleStart() { return billingCycleStart; }
    public LocalDate getBillingCycleEnd() { return billingCycleEnd; }
    public String getFailReason() { return failReason; }
}
