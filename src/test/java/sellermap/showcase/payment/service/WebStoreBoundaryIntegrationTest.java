package sellermap.showcase.payment.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import sellermap.showcase.payment.iap.account.IapAccountToken;
import sellermap.showcase.payment.iap.account.IapAccountTokenRepository;
import sellermap.showcase.payment.iap.ledger.IapLedger;
import sellermap.showcase.payment.iap.ledger.IapLedgerOutcome;
import sellermap.showcase.payment.iap.ledger.IapLineageState;
import sellermap.showcase.payment.iap.ledger.IapPremiumSlotRepository;
import sellermap.showcase.payment.iap.ledger.IapPurchaseFact;
import sellermap.showcase.payment.ledger.PaymentOrder;
import sellermap.showcase.payment.ledger.PaymentOrderRepository;
import sellermap.showcase.payment.ledger.SubscriptionOrders;
import sellermap.showcase.payment.service.BillingGateway.ChargeResult;
import sellermap.showcase.user.entity.Subscriber;
import sellermap.showcase.user.repo.SubscriberRepository;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 웹 정기결제 원장과 인앱결제 원장이 만나는 곳. 구독 칸은 하나이고, 칸이 스토어 구독의 투영이면(슬롯 행) 웹 갱신은 청구하지 않는다.
 */
@SpringBootTest
class WebStoreBoundaryIntegrationTest {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");

    @TestConfiguration
    static class Fakes {
        @Bean
        @Primary
        FakeBillingGateway fakeBillingGateway() {
            return new FakeBillingGateway();
        }

        @Bean
        @Primary
        MovableClock movableClock() {
            return new MovableClock();
        }
    }

    @Autowired SubscriptionPaymentService renewals;
    @Autowired SubscriptionOrders ledger;
    @Autowired IapLedger iap;
    @Autowired SubscriberRepository subscribers;
    @Autowired IapAccountTokenRepository tokens;
    @Autowired IapPremiumSlotRepository slots;
    @Autowired PaymentOrderRepository orders;
    @Autowired FakeBillingGateway gateway;
    @Autowired MovableClock clock;
    @Autowired JdbcTemplate jdbc;

    private LocalDate today;

    @BeforeEach
    void reset() {
        gateway.reset();
        clock.reset();
        today = LocalDate.now(clock);
    }

    /** 스토어 구독을 산다. 권한은 {@code inclusiveEnd}(KST)까지다. */
    private IapLedgerOutcome buyInApp(Long userId, LocalDate inclusiveEnd) {
        String token = UUID.randomUUID().toString();
        tokens.save(IapAccountToken.issue(IapPurchaseFact.APPLE, token, userId));
        LocalDateTime validUntil = utc(inclusiveEnd.plusDays(1));
        LocalDateTime purchased = utc(today);
        String id = UUID.randomUUID().toString();
        IapLineageState active = new IapLineageState(IapLineageState.ACTIVE, "monthly_pro", validUntil, validUntil,
                true, purchased);
        return iap.apply(new IapPurchaseFact(IapPurchaseFact.APPLE, id, token, id, "monthly_pro", purchased, validUntil,
                false, false, false, active), userId);
    }

    /** 예약 뒤에 스토어 구독이 칸을 가져간 상황. 투영 슬롯 행만 만든다. */
    private void storeTakesSlot(Long userId) {
        jdbc.update("insert into iap_premium_slot(user_id, store, lineage_id, projected_expiration, updated_at) "
                + "values (?, 'apple', 0, ?, ?)", userId, today.plusDays(30), LocalDateTime.now(clock));
    }

    private static LocalDateTime utc(LocalDate kstDay) {
        return kstDay.atStartOfDay(KST).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
    }

    private PaymentOrder orderOf(Long userId) {
        return orders.findAll().stream().filter(o -> o.getOwnerId().equals(userId)).findFirst().orElseThrow();
    }

    @Test
    @DisplayName("스토어 구독자는 만료 알림이 누락돼 갱신 대상에 걸려도 PortOne이 청구 · 강등 · 격리하지 않는다")
    void storeSubscriberIsNotChargedByWebRenewal() {
        Long id = subscribers.save(Subscriber.basic()).getId();
        assertThat(buyInApp(id, today.plusDays(30))).isEqualTo(IapLedgerOutcome.GRANTED);
        clock.advanceDays(32);

        assertThat(renewals.renewSubscriptionWithOutcome(id).result()).isEqualTo(RenewalResult.SKIPPED_NOT_TARGET);

        assertThat(gateway.chargeCalls()).isZero();
        assertThat(subscribers.findById(id).orElseThrow().getPlan()).isEqualTo(Subscriber.Plan.PRO);
    }

    @Test
    @DisplayName("웹 구독이 카드 사유로 강등되면 남은 스토어 권한이 칸을 이어받는다")
    void webDowngradeHandsSlotToStoreEntitlement() {
        Long id = subscribers.save(Subscriber.pro(today.plusDays(2), true, "web-key")).getId();
        LocalDate storeEnd = today.plusDays(40);
        assertThat(buyInApp(id, storeEnd)).isEqualTo(IapLedgerOutcome.GRANTED);
        assertThat(slots.findById(id)).isEmpty();   // 웹 기간 안이라 칸은 웹 소유

        clock.advanceDays(3);
        gateway.respondWith(ChargeResult.failed("PG_PROVIDER", 200, "01", "[1254][실시간빌링실패|잔액부족]"));
        assertThat(renewals.renewSubscriptionWithOutcome(id).result())
                .isEqualTo(RenewalResult.DOWNGRADED_PAYMENT_FAILED);

        Subscriber after = subscribers.findById(id).orElseThrow();
        assertThat(after.getPlan()).isEqualTo(Subscriber.Plan.PRO);
        assertThat(after.getExpirationDate()).isEqualTo(storeEnd);
        assertThat(after.getBillingKey()).isEqualTo("web-key");
        assertThat(slots.findById(id)).isPresent();
    }

    @Test
    @DisplayName("예약 뒤에 스토어 구독이 칸을 가져가면 청구 직전 확인에서 주문을 닫고 청구하지 않는다")
    void claimClosesOrderWhenStoreTakesSlot() {
        Long id = subscribers.save(Subscriber.pro(today.minusDays(1), true, "web-key")).getId();
        PaymentOrder reserved = ledger.reserveRenewal(id).order();
        storeTakesSlot(id);

        assertThat(ledger.claim(id, reserved.getPaymentId())).isFalse();
        assertThat(orderOf(id).getState()).isEqualTo(PaymentOrder.CANCELLED);
        assertThat(orderOf(id).getVerificationCode()).isEqualTo("STORE_MANAGED_NOT_CHARGED");

        assertThat(renewals.renewSubscriptionWithOutcome(id).result()).isEqualTo(RenewalResult.SKIPPED_NOT_TARGET);
        assertThat(gateway.chargeCalls()).isZero();
        assertThat(subscribers.findById(id).orElseThrow().getPlan()).isEqualTo(Subscriber.Plan.PRO);
    }

    @Test
    @DisplayName("이미 보낸 주문은 스토어 구독자가 돼도 다시 청구하지 않고 조회로 확정하며, 확정되면 슬롯을 지운다")
    void dispatchedOrderIsConfirmedWithoutRecharge() {
        Long id = subscribers.save(Subscriber.pro(today.minusDays(1), true, "web-key")).getId();
        gateway.becomeUnreachableAfterCharging(true);
        assertThatThrownBy(() -> renewals.renewSubscriptionWithOutcome(id)).isInstanceOf(RenewalIsolatedException.class);
        storeTakesSlot(id);

        gateway.becomeUnreachableAfterCharging(false);
        assertThat(renewals.renewSubscriptionWithOutcome(id).result()).isEqualTo(RenewalResult.RENEWED);

        assertThat(gateway.chargeCalls()).isEqualTo(1);
        assertThat(slots.findById(id)).isEmpty();
        assertThat(subscribers.findById(id).orElseThrow().getExpirationDate()).isEqualTo(today.plusMonths(1));
    }

    @Test
    @DisplayName("대행사가 모른다고 확인된 스토어 구독자의 주문은 다시 보내지 않고 닫는다")
    void missingOrderOfStoreSubscriberIsClosed() {
        Long id = subscribers.save(Subscriber.pro(today.minusDays(1), true, "web-key")).getId();
        gateway.dropChargeRequests(true);
        assertThatThrownBy(() -> renewals.renewSubscriptionWithOutcome(id)).isInstanceOf(RenewalIsolatedException.class);
        gateway.dropChargeRequests(false);
        storeTakesSlot(id);

        clock.advanceDays(1);
        assertThat(renewals.renewSubscriptionWithOutcome(id).result()).isEqualTo(RenewalResult.SKIPPED_NOT_TARGET);

        assertThat(gateway.chargeCalls()).isEqualTo(1);
        assertThat(orderOf(id).getState()).isEqualTo(PaymentOrder.CANCELLED);
        assertThat(orderOf(id).getVerificationCode()).isEqualTo("STORE_MANAGED_PG_NOT_FOUND");
        assertThat(subscribers.findById(id).orElseThrow().getPlan()).isEqualTo(Subscriber.Plan.PRO);
    }
}
