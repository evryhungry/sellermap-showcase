package sellermap.showcase.payment.iap.web;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import sellermap.showcase.common.exception.ErrorCode;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link StoreSubscriptionGuard} 판정표. 스토어 구독이 권한을 쥐었거나 재시도 중일 때만 웹 구독 시작을 막는다.
 */
class StoreSubscriptionGuardTest {

    private static final LocalDateTime NOW = LocalDateTime.parse("2026-11-30T03:00:00");
    private static final LocalDateTime LATER = NOW.plusDays(3);
    private static final LocalDateTime EARLIER = NOW.minusDays(3);

    private static Optional<ErrorCode> block(StoreLineage... owned) {
        return StoreSubscriptionGuard.webStartBlock(List.of(owned), false, NOW);
    }

    private static StoreLineage lineage(String status, LocalDateTime validUntil, LocalDateTime retryUntil) {
        return new StoreLineage(status, validUntil, retryUntil);
    }

    @Test
    @DisplayName("스토어 구독이 없으면 웹 구독을 막지 않는다")
    void noStoreSubscription_allowed() {
        assertThat(block()).isEqualTo(Optional.empty());
    }

    @Test
    @DisplayName("활성 스토어 구독은 막는다")
    void active_blocked() {
        assertThat(block(lineage(StoreLineage.ACTIVE, LATER, null)))
                .isEqualTo(Optional.of(ErrorCode.STORE_SUBSCRIPTION_ACTIVE));
    }

    @Test
    @DisplayName("자동갱신을 끈 구독도 만료 전까지는 막는다")
    void cancelledBeforeExpiry_blocked() {
        assertThat(block(lineage(StoreLineage.CANCELLED, LATER, null)))
                .isEqualTo(Optional.of(ErrorCode.STORE_SUBSCRIPTION_ACTIVE));
    }

    @Test
    @DisplayName("만료 알림이 누락돼 active로 남아 있어도 종료 시각이 지나면 풀린다")
    void activeButPastValidUntil_allowed() {
        assertThat(block(lineage(StoreLineage.ACTIVE, EARLIER, null))).isEqualTo(Optional.empty());
    }

    @Test
    @DisplayName("유예 기간 중 권한이 남아 있으면 활성으로 막는다")
    void graceWithinValidUntil_blocked() {
        assertThat(block(lineage(StoreLineage.GRACE, LATER, LATER)))
                .isEqualTo(Optional.of(ErrorCode.STORE_SUBSCRIPTION_ACTIVE));
    }

    @Test
    @DisplayName("권한이 끝난 유예 기간이라도 스토어 재시도 중이면 재시도로 막는다")
    void graceAfterValidUntilWhileRetrying_blockedAsRetry() {
        assertThat(block(lineage(StoreLineage.GRACE, EARLIER, LATER)))
                .isEqualTo(Optional.of(ErrorCode.STORE_SUBSCRIPTION_BILLING_RETRY));
    }

    @Test
    @DisplayName("보류(hold)는 재시도 기한 전까지 막는다")
    void holdBeforeRetryUntil_blockedAsRetry() {
        assertThat(block(lineage(StoreLineage.HOLD, null, LATER)))
                .isEqualTo(Optional.of(ErrorCode.STORE_SUBSCRIPTION_BILLING_RETRY));
    }

    @Test
    @DisplayName("보류(hold)도 재시도 기한이 지나면 풀린다")
    void holdAfterRetryUntil_allowed() {
        assertThat(block(lineage(StoreLineage.HOLD, null, EARLIER))).isEqualTo(Optional.empty());
    }

    @Test
    @DisplayName("재시도 기한을 모르는 일시정지(paused)는 마지막 상태대로 막는다")
    void pausedWithoutRetryUntil_blockedAsRetry() {
        assertThat(block(lineage(StoreLineage.PAUSED, null, null)))
                .isEqualTo(Optional.of(ErrorCode.STORE_SUBSCRIPTION_BILLING_RETRY));
    }

    @Test
    @DisplayName("만료 · 회수된 구독은 막지 않는다")
    void expiredOrRevoked_allowed() {
        assertThat(block(lineage(StoreLineage.EXPIRED, EARLIER, null),
                lineage(StoreLineage.REVOKED, LATER, null))).isEqualTo(Optional.empty());
    }

    @Test
    @DisplayName("재시도 중인 구독과 활성 구독이 함께 있으면 활성으로 막는다")
    void activeWinsOverRetry() {
        assertThat(block(lineage(StoreLineage.HOLD, null, LATER), lineage(StoreLineage.ACTIVE, LATER, null)))
                .isEqualTo(Optional.of(ErrorCode.STORE_SUBSCRIPTION_ACTIVE));
    }

    @Test
    @DisplayName("스토어 구독 행이 없어도 앱 구매가 끝나지 않았으면 막는다 (결제 시트 · 검증 전 창)")
    void unresolvedStorePurchase_blocked() {
        assertThat(StoreSubscriptionGuard.webStartBlock(List.of(), true, NOW))
                .isEqualTo(Optional.of(ErrorCode.STORE_SUBSCRIPTION_ACTIVE));
    }
}
