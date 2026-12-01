package sellermap.showcase.payment.iap.ledger;

import java.time.LocalDateTime;
import java.util.Set;

/**
 * 스토어가 알려 준 구독 계보의 현재 상태. 시각은 UTC다.
 *
 * @param validUntil 권한이 끝나는 시각(exclusive). 권한을 주는 상태에서만 값이 있다
 * @param signedAt 스토어가 이 상태에 서명한 시각. 늦게 도착한 옛 상태가 새 상태를 덮지 않게 비교한다
 */
public record IapLineageState(String status, String productId, LocalDateTime paidExpiresAt,
                              LocalDateTime validUntil, boolean autoRenew, LocalDateTime signedAt) {

    public static final String ACTIVE = "active";
    public static final String CANCELLED = "cancelled";
    public static final String GRACE = "grace";
    public static final String HOLD = "hold";
    public static final String PAUSED = "paused";
    public static final String EXPIRED = "expired";
    public static final String REVOKED = "revoked";
    /** 계보는 있지만 상태를 아직 모른다. 권한 없음. */
    public static final String UNKNOWN = "unknown";

    /** 자동갱신을 끈(cancelled) 구독도 만료 전까지는 권한이 있다. */
    public static final Set<String> ENTITLING = Set.of(ACTIVE, CANCELLED, GRACE);
    public static final Set<String> MAPPED = Set.of(ACTIVE, CANCELLED, GRACE, HOLD, PAUSED, EXPIRED, REVOKED);

    public IapLineageState {
        if (!MAPPED.contains(status) || productId == null) {
            throw new IllegalArgumentException("IAP lineage state");
        }
        if (!ENTITLING.contains(status)) {
            validUntil = null;
        }
    }
}
