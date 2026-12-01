package sellermap.showcase.payment.iap.ledger;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import sellermap.showcase.common.exception.ErrorCode;
import sellermap.showcase.payment.iap.account.IapAccountToken;
import sellermap.showcase.payment.iap.account.IapAccountTokenRepository;
import sellermap.showcase.payment.iap.web.StoreSubscriptionGuard;
import sellermap.showcase.user.entity.Subscriber;
import sellermap.showcase.user.repo.SubscriberRepository;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class IapLedgerIntegrationTest {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    /** 웹 칸에 들어갈 만료일(포함). 스토어의 validUntil은 그다음 날 00:00 KST(exclusive)다. */
    private static final LocalDate EXPIRES = LocalDate.now(KST).plusDays(45);
    private static final LocalDateTime VALID_UNTIL = utc(EXPIRES.plusDays(1));
    private static final LocalDateTime PURCHASED = utc(LocalDate.now(KST).minusDays(1));

    @Autowired IapLedger ledger;
    @Autowired StoreSubscriptionGuard guard;
    @Autowired SubscriberRepository subscribers;
    @Autowired IapTransactionRepository transactions;
    @Autowired IapLineageRepository lineages;
    @Autowired IapPremiumSlotRepository slots;
    @Autowired IapAccountTokenRepository tokens;

    private static LocalDateTime utc(LocalDate kstDay) {
        return kstDay.atStartOfDay(KST).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
    }

    private record Buyer(Long id, String token) {}

    /** 구매 전에 서버가 계정 토큰을 발급한 사용자. */
    private Buyer buyer(String store) {
        Long id = subscribers.save(Subscriber.basic()).getId();
        String token = UUID.randomUUID().toString();
        tokens.save(IapAccountToken.issue(store, token, id));
        return new Buyer(id, token);
    }

    private static IapLineageState state(String status, int signedHours) {
        boolean autoRenew = !IapLineageState.CANCELLED.equals(status);
        return new IapLineageState(status, "monthly_pro", VALID_UNTIL, VALID_UNTIL, autoRenew,
                PURCHASED.plusHours(signedHours));
    }

    private static IapPurchaseFact fact(String store, String token, String transactionId, IapLineageState state) {
        return new IapPurchaseFact(store, transactionId, token, transactionId, "monthly_pro", PURCHASED, VALID_UNTIL,
                false, false, false, state);
    }

    private static IapPurchaseFact active(String store, String token, String transactionId) {
        return fact(store, token, transactionId, state(IapLineageState.ACTIVE, 0));
    }

    private static IapPurchaseFact revoked(IapPurchaseFact f, int signedHours) {
        return new IapPurchaseFact(f.store(), f.transactionId(), f.accountToken(), f.lineageKey(), f.productId(),
                f.purchaseAt(), f.expiresAt(), f.sandbox(), f.paymentPending(), true,
                state(IapLineageState.REVOKED, signedHours));
    }

    private static String tx() {
        return UUID.randomUUID().toString();
    }

    private Subscriber user(Long id) {
        return subscribers.findById(id).orElseThrow();
    }

    @Test
    @DisplayName("먼저 온 쪽이 지급하고 나중 온 쪽은 확인만 한다. 권한은 웹 구독 칸에 투영되고 웹 구독 시작은 막힌다")
    void firstArrivalGrantsSecondConfirms() {
        Buyer b = buyer(IapPurchaseFact.APPLE);
        IapPurchaseFact f = active(IapPurchaseFact.APPLE, b.token(), tx());

        assertThat(ledger.apply(f, b.id())).isEqualTo(IapLedgerOutcome.GRANTED);
        assertThat(ledger.apply(f, null)).isEqualTo(IapLedgerOutcome.ALREADY_GRANTED);

        assertThat(user(b.id()).getPlan()).isEqualTo(Subscriber.Plan.PRO);
        assertThat(user(b.id()).getExpirationDate()).isEqualTo(EXPIRES);
        assertThat(slots.findById(b.id())).isPresent();
        assertThat(guard.webStartBlock(b.id(), false)).isEqualTo(Optional.of(ErrorCode.STORE_SUBSCRIPTION_ACTIVE));
    }

    @Test
    @DisplayName("구매 응답과 스토어 알림이 동시에 와도 지급은 한 번이다")
    void concurrentArrivalsGrantOnce() throws Exception {
        Buyer b = buyer(IapPurchaseFact.APPLE);
        IapPurchaseFact f = active(IapPurchaseFact.APPLE, b.token(), tx());
        int arrivals = 6;
        CountDownLatch start = new CountDownLatch(1);

        ExecutorService pool = Executors.newFixedThreadPool(arrivals);
        try {
            List<Future<IapLedgerOutcome>> futures = new ArrayList<>();
            for (int i = 0; i < arrivals; i++) {
                Long requester = i % 2 == 0 ? b.id() : null;   // 짝수는 앱의 구매 검증, 홀수는 스토어 알림
                Callable<IapLedgerOutcome> apply = () -> {
                    start.await();
                    return ledger.apply(f, requester);
                };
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
    @DisplayName("누구의 거래인지는 로그인 계정이 아니라 계정 토큰이 정한다")
    void accountTokenDecidesOwnerNotRequester() {
        Buyer owner = buyer(IapPurchaseFact.APPLE);
        Buyer other = buyer(IapPurchaseFact.APPLE);
        IapPurchaseFact f = active(IapPurchaseFact.APPLE, owner.token(), tx());

        assertThat(ledger.apply(f, other.id())).isEqualTo(IapLedgerOutcome.ACCOUNT_MISMATCH);
        assertThat(user(other.id()).getPlan()).isEqualTo(Subscriber.Plan.BASIC);

        assertThat(ledger.apply(f, null)).isEqualTo(IapLedgerOutcome.GRANTED);
        assertThat(user(owner.id()).getPlan()).isEqualTo(Subscriber.Plan.PRO);
    }

    @Test
    @DisplayName("서버가 발급하지 않은 토큰의 거래는 누구에게도 지급하지 않고 격리한다")
    void unknownTokenIsQuarantined() {
        Buyer requester = buyer(IapPurchaseFact.APPLE);
        IapPurchaseFact f = active(IapPurchaseFact.APPLE, "never-issued-" + tx(), tx());

        assertThat(ledger.apply(f, null)).isEqualTo(IapLedgerOutcome.QUARANTINED);
        assertThat(ledger.apply(f, requester.id())).isEqualTo(IapLedgerOutcome.ACCOUNT_MISMATCH);

        assertThat(transactions.findByStoreAndTransactionId(f.store(), f.transactionId()).orElseThrow())
                .satisfies(row -> {
                    assertThat(row.getState()).isEqualTo(IapTransaction.QUARANTINED);
                    assertThat(row.getReasonCode()).isEqualTo(IapAttribution.TOKEN_UNKNOWN);
                    assertThat(row.getOwnerId()).isNull();
                });
        assertThat(user(requester.id()).getPlan()).isEqualTo(Subscriber.Plan.BASIC);
    }

    @Test
    @DisplayName("다른 사용자에게 귀속된 거래를 들고 오면 지급하지 않는다")
    void anotherUsersTransactionIsNotGranted() {
        Buyer first = buyer(IapPurchaseFact.APPLE);
        Buyer second = buyer(IapPurchaseFact.APPLE);
        String id = tx();
        ledger.apply(active(IapPurchaseFact.APPLE, first.token(), id), first.id());

        assertThat(ledger.apply(active(IapPurchaseFact.APPLE, second.token(), id), second.id()))
                .isEqualTo(IapLedgerOutcome.ACCOUNT_MISMATCH);
        assertThat(user(second.id()).getPlan()).isEqualTo(Subscriber.Plan.BASIC);
    }

    @Test
    @DisplayName("결제가 확정되지 않은 거래는 보류로 남고, 확정된 뒤 다시 오면 지급한다")
    void deferredStaysPendingUntilConfirmed() {
        Buyer b = buyer(IapPurchaseFact.GOOGLE);
        String id = tx();
        IapPurchaseFact pending = new IapPurchaseFact(IapPurchaseFact.GOOGLE, id, b.token(), id, "monthly_pro",
                PURCHASED, VALID_UNTIL, false, true, false, null);

        assertThat(ledger.apply(pending, b.id())).isEqualTo(IapLedgerOutcome.PENDING);
        assertThat(user(b.id()).getPlan()).isEqualTo(Subscriber.Plan.BASIC);

        assertThat(ledger.apply(active(IapPurchaseFact.GOOGLE, b.token(), id), b.id()))
                .isEqualTo(IapLedgerOutcome.GRANTED);
        assertThat(user(b.id()).getPlan()).isEqualTo(Subscriber.Plan.PRO);
    }

    @Test
    @DisplayName("회수 취소가 없는 스토어에서 지급 전에 회수된 거래는 다시 와도 지급하지 않는다")
    void revokedBeforeGrantIsNeverGranted() {
        Buyer b = buyer(IapPurchaseFact.GOOGLE);
        IapPurchaseFact f = active(IapPurchaseFact.GOOGLE, b.token(), tx());

        assertThat(ledger.apply(revoked(f, 1), b.id())).isEqualTo(IapLedgerOutcome.REVOKED);
        assertThat(ledger.apply(f, b.id())).isEqualTo(IapLedgerOutcome.REVOKED);
        assertThat(user(b.id()).getPlan()).isEqualTo(Subscriber.Plan.BASIC);
    }

    @Test
    @DisplayName("지급 뒤 환불 알림이 오면 권한을 회수하고 투영 슬롯을 지운다")
    void refundAfterGrantRevokesEntitlement() {
        Buyer b = buyer(IapPurchaseFact.APPLE);
        IapPurchaseFact f = active(IapPurchaseFact.APPLE, b.token(), tx());
        ledger.apply(f, b.id());

        assertThat(ledger.apply(revoked(f, 1), null)).isEqualTo(IapLedgerOutcome.REVOKED);
        assertThat(user(b.id()).getPlan()).isEqualTo(Subscriber.Plan.BASIC);
        assertThat(slots.findById(b.id())).isEmpty();
        assertThat(guard.webStartBlock(b.id(), false)).isEmpty();
    }

    @Test
    @DisplayName("Apple 환불이 취소되면 회수했던 지급을 되살린다")
    void appleRefundReversalRestoresGrant() {
        Buyer b = buyer(IapPurchaseFact.APPLE);
        String id = tx();
        IapPurchaseFact f = active(IapPurchaseFact.APPLE, b.token(), id);
        ledger.apply(f, b.id());
        ledger.apply(revoked(f, 1), null);

        IapPurchaseFact reversed = fact(IapPurchaseFact.APPLE, b.token(), id, state(IapLineageState.ACTIVE, 2));
        assertThat(ledger.apply(reversed, null)).isEqualTo(IapLedgerOutcome.ALREADY_GRANTED);

        assertThat(transactions.findByStoreAndTransactionId(IapPurchaseFact.APPLE, id).orElseThrow().getState())
                .isEqualTo(IapTransaction.GRANTED);
        assertThat(user(b.id()).getPlan()).isEqualTo(Subscriber.Plan.PRO);
    }

    @Test
    @DisplayName("늦게 도착한 옛 상태는 계보의 새 상태를 덮지 않는다")
    void staleNotificationDoesNotOverwriteNewerState() {
        Buyer b = buyer(IapPurchaseFact.APPLE);
        String id = tx();
        IapPurchaseFact f = active(IapPurchaseFact.APPLE, b.token(), id);
        ledger.apply(f, b.id());
        ledger.apply(fact(IapPurchaseFact.APPLE, b.token(), id, state(IapLineageState.CANCELLED, 3)), null);

        ledger.apply(f, null);   // 서명 시각이 더 이른 active 알림이 늦게 왔다

        assertThat(lineages.findByStoreAndLineageKey(IapPurchaseFact.APPLE, id).orElseThrow().getStatus())
                .isEqualTo(IapLineageState.CANCELLED);
        assertThat(user(b.id()).isAutoRenewalEnabled()).isFalse();
    }

    @Test
    @DisplayName("상태 조회에 실패한 지급은 검증된 거래의 만료까지만 임시 권한을 준다")
    void provisionalEntitlementWhenStatusLookupFails() {
        Buyer b = buyer(IapPurchaseFact.APPLE);
        String id = tx();

        assertThat(ledger.apply(fact(IapPurchaseFact.APPLE, b.token(), id, null), b.id()))
                .isEqualTo(IapLedgerOutcome.GRANTED);

        IapLineage lineage = lineages.findByStoreAndLineageKey(IapPurchaseFact.APPLE, id).orElseThrow();
        assertThat(lineage.getStatus()).isEqualTo(IapLineageState.ACTIVE);
        assertThat(lineage.getValidUntil()).isEqualTo(VALID_UNTIL);
        assertThat(lineage.isStale()).isTrue();
        assertThat(user(b.id()).getExpirationDate()).isEqualTo(EXPIRES);
    }

    @Test
    @DisplayName("웹 구독이 기간 안이면 IAP 지급은 기록하되 구독 칸을 덮지 않는다")
    void webOwnedSlotIsNotOverwritten() {
        LocalDate webExpiry = LocalDate.now(KST).plusDays(10);
        Long id = subscribers.save(Subscriber.pro(webExpiry, true, "web-key")).getId();
        String token = UUID.randomUUID().toString();
        tokens.save(IapAccountToken.issue(IapPurchaseFact.APPLE, token, id));

        assertThat(ledger.apply(active(IapPurchaseFact.APPLE, token, tx()), id)).isEqualTo(IapLedgerOutcome.GRANTED);

        assertThat(user(id).getExpirationDate()).isEqualTo(webExpiry);
        assertThat(user(id).getBillingKey()).isEqualTo("web-key");
        assertThat(slots.findById(id)).isEmpty();
    }

    @Test
    @DisplayName("허용되지 않은 샌드박스 거래는 거절하고, 다시 와도 재판정하지 않는다")
    void sandboxIsRejectedAndNotReJudged() {
        Buyer b = buyer(IapPurchaseFact.APPLE);
        String id = tx();
        IapPurchaseFact sandbox = new IapPurchaseFact(IapPurchaseFact.APPLE, id, b.token(), id, "monthly_pro",
                PURCHASED, VALID_UNTIL, true, false, false, state(IapLineageState.ACTIVE, 0));

        assertThat(ledger.apply(sandbox, b.id())).isEqualTo(IapLedgerOutcome.REJECTED);
        assertThat(ledger.apply(active(IapPurchaseFact.APPLE, b.token(), id), b.id()))
                .isEqualTo(IapLedgerOutcome.REJECTED);
        assertThat(transactions.findByStoreAndTransactionId(IapPurchaseFact.APPLE, id).orElseThrow().getReasonCode())
                .isEqualTo(IapVerdict.SANDBOX_NOT_ALLOWED);
        assertThat(user(b.id()).getPlan()).isEqualTo(Subscriber.Plan.BASIC);
    }

    @Test
    @DisplayName("같은 거래가 다시 와도 기간은 더해지지 않고 스토어의 현재 만료일로 맞춰진다")
    void resubmissionDoesNotAddTime() {
        Buyer b = buyer(IapPurchaseFact.APPLE);
        IapPurchaseFact f = active(IapPurchaseFact.APPLE, b.token(), tx());
        ledger.apply(f, b.id());
        ledger.apply(f, b.id());
        ledger.apply(f, null);

        assertThat(user(b.id()).getExpirationDate()).isEqualTo(EXPIRES);
    }
}
