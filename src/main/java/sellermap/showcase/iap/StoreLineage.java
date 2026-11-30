package sellermap.showcase.iap;

import java.time.LocalDateTime;
import java.util.Set;

/**
 * 한 사용자의 스토어 구독 하나를 요약한 사실. 스토어 알림과 조회 결과로 갱신되며, 시각은 UTC다.
 *
 * @param validUntil 권한이 끝나는 시각. 알림이 누락돼 상태가 남아 있어도 이 시각이 지나면 권한은 없다
 * @param retryUntil 스토어가 결제를 재시도하는 마지막 시각. null이면 마지막으로 받은 상태를 그대로 믿는다
 */
public record StoreLineage(String status, LocalDateTime validUntil, LocalDateTime retryUntil) {

    public static final String ACTIVE = "active";
    public static final String CANCELLED = "cancelled";
    public static final String GRACE = "grace";
    public static final String HOLD = "hold";
    public static final String PAUSED = "paused";
    public static final String EXPIRED = "expired";
    public static final String REVOKED = "revoked";

    /** 자동갱신을 끈(cancelled) 구독도 만료 전까지는 권한이 있다. */
    private static final Set<String> ENTITLING = Set.of(ACTIVE, CANCELLED, GRACE);

    public boolean entitled(LocalDateTime nowUtc) {
        return ENTITLING.contains(status) && validUntil != null && nowUtc.isBefore(validUntil);
    }

    /** 권한은 끝났지만 스토어가 아직 결제를 다시 시도하는 중이다. 이때 웹 결제를 받으면 재시도가 성공하는 순간 이중 청구가 된다. */
    public boolean retrying(LocalDateTime nowUtc) {
        boolean retryState = HOLD.equals(status) || PAUSED.equals(status)
                || GRACE.equals(status) && !entitled(nowUtc);
        return retryState && (retryUntil == null || nowUtc.isBefore(retryUntil));
    }
}
