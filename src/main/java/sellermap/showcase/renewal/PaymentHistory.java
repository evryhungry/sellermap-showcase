package sellermap.showcase.renewal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/** 결제 원장 한 줄. merchantUid가 유니크라 같은 만료일의 갱신은 한 줄만 생긴다. */
@Entity
@Table(uniqueConstraints = @UniqueConstraint(name = "uk_payment_history_merchant_uid", columnNames = "merchantUid"))
public class PaymentHistory {

    public static final String PREPARED = "PREPARED";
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

    @Column(length = FAIL_REASON_MAX)
    private String failReason;

    protected PaymentHistory() {
    }

    static PaymentHistory prepared(String merchantUid, Long ownerId, long amount) {
        PaymentHistory h = new PaymentHistory();
        h.merchantUid = merchantUid;
        h.ownerId = ownerId;
        h.amount = amount;
        h.status = PREPARED;
        return h;
    }

    void markPaid() {
        this.status = PAID;
    }

    /** 대행사가 준 문구를 그대로 남긴다. 컬럼 길이를 넘으면 자른다. */
    void markFailed(String pgMessage) {
        this.status = FAILED;
        this.failReason = pgMessage != null && pgMessage.length() > FAIL_REASON_MAX
                ? pgMessage.substring(0, FAIL_REASON_MAX) : pgMessage;
    }

    public String getMerchantUid() { return merchantUid; }
    public Long getOwnerId() { return ownerId; }
    public String getStatus() { return status; }
    public long getAmount() { return amount; }
    public String getFailReason() { return failReason; }
}
