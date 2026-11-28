package sellermap.showcase.renewal;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import sellermap.showcase.common.Subscriber;
import sellermap.showcase.common.SubscriberRepository;
import sellermap.showcase.renewal.BillingGateway.ChargeResult;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
class RenewalIdempotencyIntegrationTest {

    @TestConfiguration
    static class Gateway {
        @Bean
        @Primary
        FakeBillingGateway fakeBillingGateway() {
            return new FakeBillingGateway();
        }
    }

    @Autowired SubscriptionRenewalService service;
    @Autowired SubscriberRepository subscribers;
    @Autowired PaymentHistoryRepository histories;
    @Autowired FakeBillingGateway gateway;

    private final LocalDate today = LocalDate.now(ZoneId.of("Asia/Seoul"));

    @BeforeEach
    void reset() {
        gateway.reset();
    }

    private Long expiredPro(boolean autoRenewal, String billingKey) {
        return subscribers.save(Subscriber.pro(today.minusDays(1), autoRenewal, billingKey)).getId();
    }

    @Test
    @DisplayName("같은 만료일을 두 번 갱신해도 결제와 기간 연장은 한 번이다")
    void renewingTwiceChargesOnce() {
        Long id = expiredPro(true, "key-1");

        assertThat(service.renewSubscriptionWithOutcome(id).result()).isEqualTo(RenewalResult.RENEWED);
        LocalDate extended = subscribers.findById(id).orElseThrow().getExpirationDate();
        assertThat(service.renewSubscriptionWithOutcome(id).result()).isEqualTo(RenewalResult.SKIPPED_NOT_TARGET);

        assertThat(gateway.captures()).isEqualTo(1);
        assertThat(extended).isEqualTo(today.plusMonths(1));
        assertThat(subscribers.findById(id).orElseThrow().getExpirationDate()).isEqualTo(extended);
    }

    @Test
    @DisplayName("겹쳐 실행된 두 배치가 같은 사용자를 동시에 갱신해도 결제는 한 번이다")
    void concurrentRunsChargeOnce() throws Exception {
        Long id = expiredPro(true, "key-1");
        CountDownLatch start = new CountDownLatch(1);
        Callable<RenewalResult> renew = () -> {
            start.await();
            return service.renewSubscriptionWithOutcome(id).result();
        };

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<RenewalResult> a = pool.submit(renew);
            Future<RenewalResult> b = pool.submit(renew);
            start.countDown();
            List<RenewalResult> results = List.of(a.get(), b.get());

            assertThat(results).filteredOn(r -> r == RenewalResult.RENEWED).hasSize(1);
            assertThat(gateway.captures()).isEqualTo(1);
            assertThat(subscribers.findById(id).orElseThrow().getExpirationDate()).isEqualTo(today.plusMonths(1));
            assertThat(histories.findByOwnerId(id)).hasSize(1);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("응답을 잃은 결제는 다음 실행이 조회로 확인해 다시 청구하지 않고 확정한다")
    void lostResponseIsConfirmedWithoutSecondCharge() {
        Long id = expiredPro(true, "key-1");
        gateway.loseNextResponses(true);

        assertThatThrownBy(() -> service.renewSubscriptionWithOutcome(id))
                .isInstanceOfSatisfying(RenewalIsolatedException.class,
                        e -> assertThat(e.getReason()).isEqualTo(RenewalIsolatedException.Reason.TIMEOUT_UNKNOWN));
        assertThat(subscribers.findById(id).orElseThrow().getPlan()).isEqualTo(Subscriber.Plan.PRO);

        gateway.loseNextResponses(false);
        assertThat(service.renewSubscriptionWithOutcome(id).result()).isEqualTo(RenewalResult.RENEWED);

        assertThat(gateway.captures()).isEqualTo(1);
        assertThat(gateway.chargeCalls()).isEqualTo(1);
    }

    @Test
    @DisplayName("가맹점 설정 오류는 카드 거절과 같은 유형으로 와도 강등하지 않고 격리한다")
    void merchantSideDeclineIsIsolated() {
        Long id = expiredPro(true, "key-1");
        gateway.respondWith(ChargeResult.failed("PG_PROVIDER", 200, "01", "[1208][실시간빌링실패|미등록 가맹점]"));

        assertThatThrownBy(() -> service.renewSubscriptionWithOutcome(id))
                .isInstanceOfSatisfying(RenewalIsolatedException.class,
                        e -> assertThat(e.getReason()).isEqualTo(RenewalIsolatedException.Reason.NON_CARD_PG_DECLINE));

        Subscriber after = subscribers.findById(id).orElseThrow();
        assertThat(after.getPlan()).isEqualTo(Subscriber.Plan.PRO);
        assertThat(after.getExpirationDate()).isEqualTo(today.minusDays(1));
    }

    @Test
    @DisplayName("격리된 사용자는 원인이 고쳐진 뒤 다음 실행에서 같은 결제 ID로 갱신된다")
    void isolatedUserRenewsOnNextRun() {
        Long id = expiredPro(true, "key-1");
        gateway.respondWith(ChargeResult.failed("PG_PROVIDER", 200, "01", "[1208][실시간빌링실패|미등록 가맹점]"));
        assertThatThrownBy(() -> service.renewSubscriptionWithOutcome(id)).isInstanceOf(RenewalIsolatedException.class);

        gateway.respondWith(ChargeResult.success());
        assertThat(service.renewSubscriptionWithOutcome(id).result()).isEqualTo(RenewalResult.RENEWED);

        assertThat(gateway.captures()).isEqualTo(1);
        assertThat(histories.findByOwnerId(id)).singleElement()
                .satisfies(h -> assertThat(h.getStatus()).isEqualTo(PaymentHistory.PAID));
    }

    @Test
    @DisplayName("카드 사유가 확정된 거절은 강등하고 빌링키는 남긴다")
    void cardDeclineDowngradesAndKeepsBillingKey() {
        Long id = expiredPro(true, "key-1");
        String message = "[1254][실시간빌링실패|잔액부족]";
        gateway.respondWith(ChargeResult.failed("PG_PROVIDER", 200, "01", message));

        assertThat(service.renewSubscriptionWithOutcome(id).result()).isEqualTo(RenewalResult.DOWNGRADED_PAYMENT_FAILED);

        Subscriber after = subscribers.findById(id).orElseThrow();
        assertThat(after.getPlan()).isEqualTo(Subscriber.Plan.BASIC);
        assertThat(after.getBillingKey()).isEqualTo("key-1");
        assertThat(histories.findByOwnerId(id)).singleElement()
                .satisfies(h -> assertThat(h.getFailReason()).isEqualTo(message));
    }

    @Test
    @DisplayName("자동갱신이 꺼진 사용자는 청구 없이 강등하고 빌링키를 지운다")
    void autoRenewalOffDowngradesWithoutCharge() {
        Long id = expiredPro(false, "key-1");

        assertThat(service.renewSubscriptionWithOutcome(id).result()).isEqualTo(RenewalResult.DOWNGRADED_NO_AUTORENEWAL);

        Subscriber after = subscribers.findById(id).orElseThrow();
        assertThat(after.getPlan()).isEqualTo(Subscriber.Plan.BASIC);
        assertThat(after.getBillingKey()).isNull();
        assertThat(gateway.chargeCalls()).isZero();
    }

    @Test
    @DisplayName("빌링키가 없으면 청구를 시도하지 않고 격리한다")
    void missingBillingKeyIsIsolatedBeforeCharging() {
        Long id = expiredPro(true, null);

        assertThatThrownBy(() -> service.renewSubscriptionWithOutcome(id))
                .isInstanceOfSatisfying(RenewalIsolatedException.class,
                        e -> assertThat(e.getReason()).isEqualTo(RenewalIsolatedException.Reason.NO_BILLING_KEY));
        assertThat(gateway.chargeCalls()).isZero();
        assertThat(subscribers.findById(id).orElseThrow().getPlan()).isEqualTo(Subscriber.Plan.PRO);
    }

    @Test
    @DisplayName("만료 전인 구독은 대상이 아니다")
    void activeSubscriptionIsNotATarget() {
        Long id = subscribers.save(Subscriber.pro(today, true, "key-1")).getId();

        assertThat(service.renewSubscriptionWithOutcome(id).result()).isEqualTo(RenewalResult.SKIPPED_NOT_TARGET);
        assertThat(gateway.chargeCalls()).isZero();
    }
}
