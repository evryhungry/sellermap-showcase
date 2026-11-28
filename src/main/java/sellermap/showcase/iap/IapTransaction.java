package sellermap.showcase.iap;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.LocalDateTime;

/** 스토어 거래 한 건. (store, transactionId)가 유니크라 같은 거래의 행은 하나뿐이다. */
@Entity
@Table(uniqueConstraints = @UniqueConstraint(name = "uk_iap_transaction_store_key",
        columnNames = {"store", "transactionId"}))
public class IapTransaction {

    public static final String PENDING = "PENDING";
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

    @Column(nullable = false)
    private Long ownerId;

    @Column(nullable = false)
    private String productId;

    @Column(nullable = false)
    private String state;

    private String reasonCode;

    private LocalDateTime grantedAt;

    private LocalDateTime updatedAt;

    protected IapTransaction() {
    }

    static IapTransaction pending(IapPurchaseFact f, LocalDateTime now) {
        IapTransaction row = new IapTransaction();
        row.store = f.store();
        row.transactionId = f.transactionId();
        row.ownerId = f.ownerId();
        row.productId = f.productId();
        row.state = PENDING;
        row.updatedAt = now;
        return row;
    }

    void grant(LocalDateTime now) {
        this.state = GRANTED;
        this.grantedAt = now;
        this.updatedAt = now;
    }

    void reject(String reasonCode, LocalDateTime now) {
        this.state = REJECTED;
        this.reasonCode = reasonCode;
        this.updatedAt = now;
    }

    void revoke(LocalDateTime now) {
        this.state = REVOKED;
        this.updatedAt = now;
    }

    public Long getOwnerId() { return ownerId; }
    public String getState() { return state; }
    public String getReasonCode() { return reasonCode; }
    public LocalDateTime getGrantedAt() { return grantedAt; }
}
