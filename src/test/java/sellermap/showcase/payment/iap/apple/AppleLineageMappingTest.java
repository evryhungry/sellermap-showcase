package sellermap.showcase.payment.iap.apple;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import sellermap.showcase.payment.iap.ledger.IapLineageState;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class AppleLineageMappingTest {

    private static final Instant SIGNED = Instant.parse("2026-11-01T00:00:00Z");
    private static final Instant EXPIRES = SIGNED.plus(30, ChronoUnit.DAYS);
    private static final Instant GRACE = EXPIRES.plus(6, ChronoUnit.DAYS);

    private static AppleFacts.Transaction last(String lineage) {
        return new AppleFacts.Transaction(AppleFacts.Environment.PRODUCTION, lineage + "-2", lineage, "monthly_pro",
                "Auto-Renewable Subscription", null, SIGNED, EXPIRES, SIGNED, null);
    }

    private static Optional<IapLineageState> map(int status, Integer autoRenew, Instant grace) {
        var s = new AppleFacts.SubscriptionStatus("L", status, last("L"),
                new AppleFacts.RenewalInfo(autoRenew, grace, SIGNED.plusSeconds(60)));
        return AppleLineageMapping.map(new AppleFacts.SubscriptionStatuses(AppleFacts.Environment.PRODUCTION,
                List.of(s)), "L");
    }

    @Test
    @DisplayName("활성은 자동갱신 여부로 active/cancelled를 가르고 권한은 최신 거래 만료까지다")
    void activeAndCancelled() {
        IapLineageState active = map(1, 1, null).orElseThrow();
        assertThat(active.status()).isEqualTo(IapLineageState.ACTIVE);
        assertThat(active.validUntil()).isEqualTo(AppleTransactionFact.utc(EXPIRES));
        assertThat(active.autoRenew()).isTrue();
        assertThat(active.signedAt()).isEqualTo(AppleTransactionFact.utc(SIGNED.plusSeconds(60)));

        IapLineageState cancelled = map(1, 0, null).orElseThrow();
        assertThat(cancelled.status()).isEqualTo(IapLineageState.CANCELLED);
        assertThat(cancelled.validUntil()).isEqualTo(AppleTransactionFact.utc(EXPIRES));
        assertThat(cancelled.autoRenew()).isFalse();
    }

    @Test
    @DisplayName("유예는 Apple이 준 유예 끝까지만, 없으면 권한 없음")
    void grace() {
        assertThat(map(4, 1, GRACE).orElseThrow().validUntil()).isEqualTo(AppleTransactionFact.utc(GRACE));
        assertThat(map(4, 1, null).orElseThrow().validUntil()).isNull();
    }

    @Test
    @DisplayName("결제 재시도·만료·회수는 권한 없는 상태로 옮긴다")
    void nonEntitling() {
        assertThat(map(3, 1, null).orElseThrow().status()).isEqualTo(IapLineageState.HOLD);
        assertThat(map(2, 0, null).orElseThrow().status()).isEqualTo(IapLineageState.EXPIRED);
        assertThat(map(5, 0, null).orElseThrow().status()).isEqualTo(IapLineageState.REVOKED);
        assertThat(map(5, 0, null).orElseThrow().validUntil()).isNull();
    }

    @Test
    @DisplayName("모르는 값은 지어내지 않고 빈 값이다")
    void unknownIsEmpty() {
        assertThat(map(9, 1, null)).isEmpty();
        assertThat(map(1, null, null)).isEmpty();
        assertThat(AppleLineageMapping.map(new AppleFacts.SubscriptionStatuses(AppleFacts.Environment.PRODUCTION,
                List.of(new AppleFacts.SubscriptionStatus("other", 1, last("other"), null))), "L")).isEmpty();
        assertThat(AppleLineageMapping.map(null, "L")).isEmpty();
    }
}
