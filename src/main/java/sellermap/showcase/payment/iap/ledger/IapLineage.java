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
 * 스토어 구독 하나의 계보(Apple originalTransactionId). 갱신 거래가 몇 개든 계보는 하나이고, 권한은 거래가 아니라 계보의 현재 상태가 정한다.
 * 소유자는 최초 지급 때 고정하고 덮어쓰지 않는다. 시각은 UTC다.
 */
@Entity
@Table(uniqueConstraints = @UniqueConstraint(name = "uk_iap_lineage", columnNames = {"store", "lineageKey"}))
public class IapLineage {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String store;

    @Column(nullable = false)
    private String lineageKey;

    private Long ownerId;

    @Column(nullable = false)
    private String productId;

    @Column(nullable = false)
    private String status;

    private LocalDateTime paidExpiresAt;

    private LocalDateTime validUntil;

    private boolean autoRenew;

    private LocalDateTime lastSignedAt;

    private LocalDateTime lastSyncedAt;

    /** 상태를 다시 조회하지 못해 마지막으로 아는 값에 머물러 있다. */
    private boolean stale;

    /** 샌드박스 거래로 생긴 계보. 샌드박스가 허용된 계정에서만 판정에 센다. */
    private boolean testLedger;

    @Column(nullable = false)
    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    protected IapLineage() {
    }

    static IapLineage unknown(IapPurchaseFact f, LocalDateTime now) {
        IapLineage l = new IapLineage();
        l.store = f.store();
        l.lineageKey = f.lineageKey();
        l.productId = f.productId();
        l.status = IapLineageState.UNKNOWN;
        l.stale = true;
        l.testLedger = f.sandbox();
        l.createdAt = now;
        l.updatedAt = now;
        return l;
    }

    /** 최초 지급 때만 채운다. 다른 소유자는 귀속 판정이 이미 격리했어야 하므로 여기 오면 불변식 위반이다. */
    void claimOwner(Long owner, LocalDateTime now) {
        if (owner == null) {
            throw new IllegalArgumentException("IAP lineage owner");
        }
        if (ownerId != null) {
            if (!ownerId.equals(owner)) {
                throw new IllegalStateException("IAP lineage owner is immutable");
            }
            return;
        }
        ownerId = owner;
        updatedAt = now;
    }

    /**
     * 스토어의 현재 상태로 덮는다. 기간을 더하지 않는다. 이미 반영한 것보다 먼저 서명된 상태(늦게 도착한 알림)는 무시한다.
     *
     * @return 반영했으면 true
     */
    boolean sync(IapLineageState s, LocalDateTime now) {
        if (s.signedAt() != null && lastSignedAt != null && s.signedAt().isBefore(lastSignedAt)) {
            return false;
        }
        productId = s.productId();
        status = s.status();
        paidExpiresAt = s.paidExpiresAt();
        validUntil = s.validUntil();
        autoRenew = s.autoRenew();
        if (s.signedAt() != null) {
            lastSignedAt = s.signedAt();
        }
        lastSyncedAt = now;
        stale = false;
        updatedAt = now;
        return true;
    }

    void markStale(LocalDateTime now) {
        stale = true;
        updatedAt = now;
    }

    /**
     * 임시 권한. 지급 때 상태 조회가 실패하면 검증된 거래의 만료까지만 active로 둔다. 스토어 사실처럼 보이지 않게 서명·동기화 시각과
     * 자동갱신 여부는 건드리지 않고, 다음 {@link #sync}가 실제 상태로 덮는다. 기간을 더하지 않는다.
     *
     * @return 반영했으면 true
     */
    boolean provisional(String productId, LocalDateTime purchaseAt, LocalDateTime expiresAt, LocalDateTime now) {
        if (expiresAt == null || !now.isBefore(expiresAt)) {
            return false;
        }
        // 이 거래 이후에 서명된 상태가 이미 있으면, 그 상태가 이 거래를 반영한 실제 값이다.
        if (lastSignedAt != null && (purchaseAt == null || !purchaseAt.isAfter(lastSignedAt))) {
            return false;
        }
        if (IapLineageState.ENTITLING.contains(status) && validUntil != null && !validUntil.isBefore(expiresAt)) {
            return false;
        }
        this.productId = productId;
        this.status = IapLineageState.ACTIVE;
        this.validUntil = expiresAt;
        this.paidExpiresAt = expiresAt;
        this.updatedAt = now;
        return true;
    }

    /** 서버 시각 기준 권한. */
    public boolean entitledAt(LocalDateTime nowUtc) {
        return IapLineageValidity.entitled(status, validUntil, nowUtc);
    }

    public Long getId() { return id; }
    public String getStore() { return store; }
    public String getLineageKey() { return lineageKey; }
    public Long getOwnerId() { return ownerId; }
    public String getProductId() { return productId; }
    public String getStatus() { return status; }
    public LocalDateTime getPaidExpiresAt() { return paidExpiresAt; }
    public LocalDateTime getValidUntil() { return validUntil; }
    public boolean isAutoRenew() { return autoRenew; }
    public LocalDateTime getLastSyncedAt() { return lastSyncedAt; }
    public boolean isStale() { return stale; }
    public boolean isTestLedger() { return testLedger; }
    public LocalDateTime getCreatedAt() { return createdAt; }
}
