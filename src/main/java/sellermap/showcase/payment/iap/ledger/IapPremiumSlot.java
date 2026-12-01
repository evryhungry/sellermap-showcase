package sellermap.showcase.payment.iap.ledger;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * 행이 있으면 사용자의 구독 칸은 IAP 투영이다. 사용자 표에 칸을 더하지 않고 이 표로 가른다.
 * 웹 갱신 배치는 이 행이 있는 사용자를 청구하지 않는다.
 */
@Entity
public class IapPremiumSlot {

    @Id
    private Long userId;

    @Column(nullable = false)
    private String store;

    @Column(nullable = false)
    private Long lineageId;

    /** 칸에 써 넣은 만료일(KST 날짜). */
    @Column(nullable = false)
    private LocalDate projectedExpiration;

    @Column(nullable = false)
    private LocalDateTime updatedAt;

    protected IapPremiumSlot() {
    }

    static IapPremiumSlot of(Long userId, String store, Long lineageId, LocalDate projectedExpiration,
                             LocalDateTime now) {
        IapPremiumSlot slot = new IapPremiumSlot();
        slot.userId = userId;
        slot.update(store, lineageId, projectedExpiration, now);
        return slot;
    }

    void update(String store, Long lineageId, LocalDate projectedExpiration, LocalDateTime now) {
        this.store = store;
        this.lineageId = lineageId;
        this.projectedExpiration = projectedExpiration;
        this.updatedAt = now;
    }

    public Long getUserId() { return userId; }
    public String getStore() { return store; }
    public Long getLineageId() { return lineageId; }
    public LocalDate getProjectedExpiration() { return projectedExpiration; }
}
