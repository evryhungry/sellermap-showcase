package sellermap.showcase.iap;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import sellermap.showcase.common.Subscriber;
import sellermap.showcase.common.SubscriberRepository;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class IapLedgerIntegrationTest {

    private static final LocalDate EXPIRES = LocalDate.of(2027, 1, 15);

    @Autowired IapLedger ledger;
    @Autowired SubscriberRepository subscribers;
    @Autowired IapTransactionRepository transactions;

    private Long newUser() {
        return subscribers.save(Subscriber.basic()).getId();
    }

    private static IapPurchaseFact fact(Long owner, String transactionId) {
        return new IapPurchaseFact(IapPurchaseFact.APPLE, transactionId, owner, "monthly_pro", EXPIRES,
                false, false, false);
    }

    private static IapPurchaseFact revoked(IapPurchaseFact f) {
        return new IapPurchaseFact(f.store(), f.transactionId(), f.ownerId(), f.productId(), f.expiresAt(),
                f.sandbox(), f.paymentPending(), true);
    }

    private static String tx() {
        return UUID.randomUUID().toString();
    }

    @Test
    @DisplayName("먼저 온 쪽이 지급하고 나중 온 쪽은 확인만 한다")
    void firstArrivalGrantsSecondConfirms() {
        Long owner = newUser();
        IapPurchaseFact f = fact(owner, tx());

        assertThat(ledger.apply(f)).isEqualTo(IapLedgerOutcome.GRANTED);
        assertThat(ledger.apply(f)).isEqualTo(IapLedgerOutcome.ALREADY_GRANTED);

        Subscriber after = subscribers.findById(owner).orElseThrow();
        assertThat(after.getPlan()).isEqualTo(Subscriber.Plan.PRO);
        assertThat(after.getExpirationDate()).isEqualTo(EXPIRES);
    }

    @Test
    @DisplayName("구매 응답과 스토어 알림이 동시에 와도 지급은 한 번이다")
    void concurrentArrivalsGrantOnce() throws Exception {
        Long owner = newUser();
        IapPurchaseFact f = fact(owner, tx());
        int arrivals = 6;
        CountDownLatch start = new CountDownLatch(1);
        Callable<IapLedgerOutcome> apply = () -> {
            start.await();
            return ledger.apply(f);
        };

        ExecutorService pool = Executors.newFixedThreadPool(arrivals);
        try {
            List<Future<IapLedgerOutcome>> futures = new ArrayList<>();
            for (int i = 0; i < arrivals; i++) {
                futures.add(pool.submit(apply));
            }
            start.countDown();
            List<IapLedgerOutcome> outcomes = new ArrayList<>();
            for (Future<IapLedgerOutcome> future : futures) {
                outcomes.add(future.get());
            }

            assertThat(outcomes).filteredOn(o -> o == IapLedgerOutcome.GRANTED).hasSize(1);
            assertThat(outcomes).filteredOn(o -> o == IapLedgerOutcome.ALREADY_GRANTED).hasSize(arrivals - 1);
            assertThat(transactions.findByStoreAndTransactionId(f.store(), f.transactionId())).isPresent();
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("결제가 확정되지 않은 거래는 보류로 남고, 확정된 뒤 다시 오면 지급한다")
    void deferredStaysPendingUntilConfirmed() {
        Long owner = newUser();
        String id = tx();
        IapPurchaseFact pending = new IapPurchaseFact(IapPurchaseFact.GOOGLE, id, owner, "monthly_pro", EXPIRES,
                false, true, false);
        IapPurchaseFact confirmed = new IapPurchaseFact(IapPurchaseFact.GOOGLE, id, owner, "monthly_pro", EXPIRES,
                false, false, false);

        assertThat(ledger.apply(pending)).isEqualTo(IapLedgerOutcome.PENDING);
        assertThat(subscribers.findById(owner).orElseThrow().getPlan()).isEqualTo(Subscriber.Plan.BASIC);

        assertThat(ledger.apply(confirmed)).isEqualTo(IapLedgerOutcome.GRANTED);
        assertThat(subscribers.findById(owner).orElseThrow().getPlan()).isEqualTo(Subscriber.Plan.PRO);
    }

    @Test
    @DisplayName("지급 전에 회수된 거래는 지급하지 않는다")
    void revokedBeforeGrantIsNeverGranted() {
        Long owner = newUser();
        IapPurchaseFact f = fact(owner, tx());

        assertThat(ledger.apply(revoked(f))).isEqualTo(IapLedgerOutcome.REVOKED);
        assertThat(ledger.apply(f)).isEqualTo(IapLedgerOutcome.REVOKED);
        assertThat(subscribers.findById(owner).orElseThrow().getPlan()).isEqualTo(Subscriber.Plan.BASIC);
    }

    @Test
    @DisplayName("지급 뒤 환불 알림이 오면 권한을 회수한다")
    void refundAfterGrantRevokesEntitlement() {
        Long owner = newUser();
        IapPurchaseFact f = fact(owner, tx());
        ledger.apply(f);

        assertThat(ledger.apply(revoked(f))).isEqualTo(IapLedgerOutcome.REVOKED);
        assertThat(subscribers.findById(owner).orElseThrow().getPlan()).isEqualTo(Subscriber.Plan.BASIC);
    }

    @Test
    @DisplayName("허용되지 않은 샌드박스 거래는 거절하고, 다시 와도 재판정하지 않는다")
    void sandboxIsRejectedAndNotReJudged() {
        Long owner = newUser();
        String id = tx();
        IapPurchaseFact sandbox = new IapPurchaseFact(IapPurchaseFact.APPLE, id, owner, "monthly_pro", EXPIRES,
                true, false, false);

        assertThat(ledger.apply(sandbox)).isEqualTo(IapLedgerOutcome.REJECTED);
        assertThat(ledger.apply(fact(owner, id))).isEqualTo(IapLedgerOutcome.REJECTED);
        assertThat(transactions.findByStoreAndTransactionId(IapPurchaseFact.APPLE, id).orElseThrow().getReasonCode())
                .isEqualTo(IapVerdict.SANDBOX_NOT_ALLOWED);
        assertThat(subscribers.findById(owner).orElseThrow().getPlan()).isEqualTo(Subscriber.Plan.BASIC);
    }

    @Test
    @DisplayName("다른 사용자에게 귀속된 거래를 들고 오면 지급하지 않는다")
    void anotherUsersTransactionIsNotGranted() {
        Long first = newUser();
        Long second = newUser();
        String id = tx();
        ledger.apply(fact(first, id));

        assertThat(ledger.apply(fact(second, id))).isEqualTo(IapLedgerOutcome.ACCOUNT_MISMATCH);
        assertThat(subscribers.findById(second).orElseThrow().getPlan()).isEqualTo(Subscriber.Plan.BASIC);
    }

    @Test
    @DisplayName("같은 거래가 다시 와도 기간은 더해지지 않고 스토어의 현재 만료일로 맞춰진다")
    void resubmissionDoesNotAddTime() {
        Long owner = newUser();
        IapPurchaseFact f = fact(owner, tx());
        ledger.apply(f);
        ledger.apply(f);
        ledger.apply(f);

        assertThat(subscribers.findById(owner).orElseThrow().getExpirationDate()).isEqualTo(EXPIRES);
    }
}
