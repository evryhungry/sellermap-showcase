package sellermap.showcase.payment.iap.ledger;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.LocalDateTime;

/**
 * 스토어 거래 한 건. (store, transactionId)가 유니크라 같은 거래의 행은 하나뿐이다.
 * 소유자는 귀속 판정이 처음 정할 때 한 번만 채우고 바꾸지 않는다. 귀속하지 못한 거래는 QUARANTINED로 남는다.
 */
@Entity
@Table(uniqueConstraints = @UniqueConstraint(name = "uk_iap_transaction_store_key",
        columnNames = {"store", "transactionId"}))
public class IapTransaction {

    public static final String PENDING = "PENDING";
    public static final String QUARANTINED = "QUARANTINED";
    public static final String GRANTED = "GRANTED";
    public static final String REVOKED = "REVOKED";
    public static final String REJECTED = "REJECTED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String store;

    @Column(nullable = false)
    private String transactionId;

    private Long ownerId;

    @Column(nullable = false)
    private String productId;

    @Column(nullable = false)
    private String state;

    private String reasonCode;

    private Long lineageId;

    /** 한 번이라도 지급됐으면 값이 있다. 회수 뒤에도 남아, 복원할 지급이 있었는지 가른다. */
    private LocalDateTime grantedAt;

    private LocalDateTime revokedAt;

    private LocalDateTime updatedAt;

    protected IapTransaction() {
    }

    static IapTransaction pending(IapPurchaseFact f, LocalDateTime now) {
        IapTransaction row = new IapTransaction();
        row.store = f.store();
        row.transactionId = f.transactionId();
        row.productId = f.productId();
        row.state = PENDING;
        row.updatedAt = now;
        return row;
    }

    void attribute(Long owner, LocalDateTime now) {
        if (owner == null) {
            throw new IllegalArgumentException("IAP owner");
        }
        if (ownerId != null) {
            if (!ownerId.equals(owner)) {
                throw new IllegalStateException("IAP transaction owner is immutable");
            }
            return;
        }
        if (!PENDING.equals(state) && !QUARANTINED.equals(state)) {
            throw new IllegalStateException("IAP owned state without owner");
        }
        ownerId = owner;
        state = PENDING;
        reasonCode = null;
        updatedAt = now;
    }

    /** 귀속하지 못한 거래. 소유자가 없는 PENDING 행만 격리한다. */
    void quarantine(String reason, LocalDateTime now) {
        if (!PENDING.equals(state) || ownerId != null) {
            throw new IllegalStateException("IAP quarantine requires an unattributed pending row");
        }
        state = QUARANTINED;
        reasonCode = reason;
        updatedAt = now;
    }

    void reject(String reasonCode, LocalDateTime now) {
        requireUndecided();
        this.state = REJECTED;
        this.reasonCode = reasonCode;
        this.updatedAt = now;
    }

    void grantSubscription(Long lineageId, LocalDateTime now) {
        requireUndecided();
        this.state = GRANTED;
        this.lineageId = lineageId;
        this.grantedAt = now;
        this.updatedAt = now;
    }

    /** 지급 전에 이미 회수된 거래. 되돌릴 지급이 없다. */
    void revokeBeforeGrant(LocalDateTime now) {
        requireUndecided();
        this.state = REVOKED;
        this.revokedAt = now;
        this.updatedAt = now;
    }

    void revokeGranted(LocalDateTime now) {
        if (!GRANTED.equals(state) || !granted()) {
            throw new IllegalStateException("IAP revoke requires a grant");
        }
        this.state = REVOKED;
        this.revokedAt = now;
        this.updatedAt = now;
    }

    /** 환불 취소. 직전 회수가 되돌린 지급만 다시 살린다. */
    void restoreGranted(LocalDateTime now) {
        if (!REVOKED.equals(state) || !granted()) {
            throw new IllegalStateException("IAP restore requires a revoked grant");
        }
        this.state = GRANTED;
        this.revokedAt = null;
        this.updatedAt = now;
    }

    /** 지급 전 회수가 취소됐다. 되돌릴 지급이 없으니 처음 지급되는 거래로 돌아간다. */
    void reopenUngranted(LocalDateTime now) {
        if (!REVOKED.equals(state) || granted()) {
            throw new IllegalStateException("IAP reopen requires an ungranted revoked row");
        }
        this.state = PENDING;
        this.revokedAt = null;
        this.updatedAt = now;
    }

    void attachLineage(Long lineageId, LocalDateTime now) {
        this.lineageId = lineageId;
        this.updatedAt = now;
    }

    boolean granted() {
        return grantedAt != null;
    }

    private void requireUndecided() {
        if (!PENDING.equals(state) || ownerId == null) {
            throw new IllegalStateException("IAP transaction is not an attributed pending row");
        }
    }

    public Long getId() { return id; }
    public String getStore() { return store; }
    public String getTransactionId() { return transactionId; }
    public Long getOwnerId() { return ownerId; }
    public String getProductId() { return productId; }
    public String getState() { return state; }
    public String getReasonCode() { return reasonCode; }
    public Long getLineageId() { return lineageId; }
    public LocalDateTime getGrantedAt() { return grantedAt; }
}
