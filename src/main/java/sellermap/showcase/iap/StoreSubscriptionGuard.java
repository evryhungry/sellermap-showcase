package sellermap.showcase.iap;

import sellermap.showcase.common.ErrorCode;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * 웹 구독 경로가 스토어 구독을 판별하는 유일한 입구. 웹 코드 곳곳에 스토어 조회를 흩지 않고, 구독 등록 · 주문 생성 · 청구 확정
 * 직전에 이 판정만 다시 부른다.
 *
 * <p>막는 경우는 둘이다. 스토어 구독이 지금 권한을 쥐고 있거나, 권한은 끝났어도 스토어가 결제를 재시도하는 중이다.
 * 둘 다 웹 결제를 받으면 같은 기간을 두 곳에서 청구하게 된다. 만료 · 회수 · 재시도 기한이 지난 구독은 막지 않는다.
 *
 * <p>스토어 구독 행이 아직 없어도, 앱에서 시작한 구독 구매가 끝나지 않았으면 막는다. Apple 결제 시트가 떠 있거나 청구 뒤 서버 검증
 * 전인 짧은 창에서 웹 결제가 시작되는 것을 막기 위해서다.
 */
public final class StoreSubscriptionGuard {

    private StoreSubscriptionGuard() {
    }

    public static Optional<ErrorCode> webStartBlock(List<StoreLineage> owned, boolean unresolvedStorePurchase,
                                                    LocalDateTime nowUtc) {
        boolean retry = false;
        for (StoreLineage lineage : owned) {
            if (lineage.entitled(nowUtc)) {
                return Optional.of(ErrorCode.STORE_SUBSCRIPTION_ACTIVE);
            }
            if (lineage.retrying(nowUtc)) {
                retry = true;
            }
        }
        if (retry) {
            return Optional.of(ErrorCode.STORE_SUBSCRIPTION_BILLING_RETRY);
        }
        return unresolvedStorePurchase ? Optional.of(ErrorCode.STORE_SUBSCRIPTION_ACTIVE) : Optional.empty();
    }
}
