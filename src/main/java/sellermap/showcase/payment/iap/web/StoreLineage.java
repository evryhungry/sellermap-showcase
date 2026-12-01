package sellermap.showcase.payment.iap.web;

import sellermap.showcase.payment.iap.ledger.IapLineage;
import sellermap.showcase.payment.iap.ledger.IapLineageState;
import sellermap.showcase.payment.iap.ledger.IapLineageValidity;

import java.time.LocalDateTime;

/**
 * 웹 구독 차단 판정에 넘기는 계보 요약. 판정은 투영과 같은 {@link IapLineageValidity}를 쓴다. 시각은 UTC다.
 *
 * @param validUntil 권한이 끝나는 시각. 알림이 누락돼 상태가 남아 있어도 이 시각이 지나면 권한은 없다
 * @param retryUntil 스토어가 결제를 재시도하는 마지막 시각. null이면 마지막으로 받은 상태를 그대로 믿는다
 */
public record StoreLineage(String status, LocalDateTime validUntil, LocalDateTime retryUntil) {

    public static final String ACTIVE = IapLineageState.ACTIVE;
    public static final String CANCELLED = IapLineageState.CANCELLED;
    public static final String GRACE = IapLineageState.GRACE;
    public static final String HOLD = IapLineageState.HOLD;
    public static final String PAUSED = IapLineageState.PAUSED;
    public static final String EXPIRED = IapLineageState.EXPIRED;
    public static final String REVOKED = IapLineageState.REVOKED;

    public static StoreLineage of(IapLineage l) {
        return new StoreLineage(l.getStatus(), l.getValidUntil(), IapLineageValidity.retryUntil(l));
    }

    public boolean entitled(LocalDateTime nowUtc) {
        return IapLineageValidity.entitled(status, validUntil, nowUtc);
    }

    public boolean retrying(LocalDateTime nowUtc) {
        return IapLineageValidity.retrying(status, validUntil, retryUntil, nowUtc);
    }
}
