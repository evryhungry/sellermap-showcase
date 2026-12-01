package sellermap.showcase.payment.iap.ledger;

import sellermap.showcase.payment.iap.web.StoreSubscriptionGuard;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 계보 유효 판정의 단일 정의. 권한 투영({@link IapEntitlementProjector})과 웹 구독 시작 차단({@link StoreSubscriptionGuard})이
 * 이 함수만 쓴다. 둘이 어긋나면 권한은 없는데 결제만 막히거나, 권한이 있는데 웹 결제를 받아 이중 청구가 된다.
 * 모두 "마지막으로 아는 상태 + 시각 경과"로 판정하므로, 알림이 누락돼도 기록된 종료 시각이 지나면 풀린다.
 */
public final class IapLineageValidity {

    private IapLineageValidity() {
    }

    /** 스토어 결제 재시도 창(마지막 유료 만료 기준). Apple billing retry는 최대 60일이다. */
    public static final Duration RETRY_WINDOW = Duration.ofDays(60);

    public static boolean entitled(String status, LocalDateTime validUntil, LocalDateTime nowUtc) {
        return IapLineageState.ENTITLING.contains(status) && validUntil != null && nowUtc.isBefore(validUntil);
    }

    /** 권한은 끝났지만 스토어가 아직 결제를 다시 시도하는 중이다. 이때 웹 결제를 받으면 재시도가 성공하는 순간 이중 청구가 된다. */
    public static boolean retrying(String status, LocalDateTime validUntil, LocalDateTime retryUntil,
                                   LocalDateTime nowUtc) {
        boolean retryState = IapLineageState.HOLD.equals(status) || IapLineageState.PAUSED.equals(status)
                || IapLineageState.GRACE.equals(status) && !entitled(status, validUntil, nowUtc);
        return retryState && (retryUntil == null || nowUtc.isBefore(retryUntil));
    }

    /** 판정에 세는 계보. 샌드박스 계보는 샌드박스가 허용된 계정일 때만 센다. */
    public static List<IapLineage> counted(List<IapLineage> owned, boolean sandboxAllowed) {
        return owned.stream().filter(l -> !l.isTestLedger() || sandboxAllowed).toList();
    }

    /** 재시도 종료 예상 시각: (마지막 유료 만료, 없으면 마지막 동기화, 없으면 생성 시각) + {@link #RETRY_WINDOW}. */
    public static LocalDateTime retryUntil(IapLineage l) {
        LocalDateTime anchor = l.getPaidExpiresAt() != null ? l.getPaidExpiresAt()
                : l.getLastSyncedAt() != null ? l.getLastSyncedAt() : l.getCreatedAt();
        return anchor == null ? null : anchor.plus(RETRY_WINDOW);
    }
}
