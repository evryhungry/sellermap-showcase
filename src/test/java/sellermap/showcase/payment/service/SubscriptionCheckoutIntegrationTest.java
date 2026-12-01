package sellermap.showcase.payment.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import sellermap.showcase.common.exception.ErrorCode;
import sellermap.showcase.payment.iap.account.IapAccountToken;
import sellermap.showcase.payment.iap.account.IapAccountTokenRepository;
import sellermap.showcase.payment.iap.ledger.IapLedger;
import sellermap.showcase.payment.iap.ledger.IapLedgerOutcome;
import sellermap.showcase.payment.iap.ledger.IapLineageState;
import sellermap.showcase.payment.iap.ledger.IapPurchaseFact;
import sellermap.showcase.payment.ledger.PaymentOrder;
import sellermap.showcase.payment.ledger.PaymentOrderRepository;
import sellermap.showcase.payment.ledger.SubscriptionOrders;
import sellermap.showcase.payment.repo.PaymentHistoryRepository;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 웹 첫 구독 결제. 갱신과 같은 원장(주문 → 청구권 → 청구 → 거절 처리 → 확정)을 거치고, 스토어 구독이 있으면 시작하지 않는다. */
@SpringBootTest
@AutoConfigureMockMvc
class SubscriptionCheckoutIntegrationTest {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final String MONTHLY = SubscriptionOrders.MONTHLY_PRO_PRODUCT;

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

    @Autowired SubscriptionPaymentService payments;
    @Autowired SubscriptionOrders ledger;
    @Autowired IapLedger iap;
    @Autowired SubscriberRepository subscribers;
    @Autowired IapAccountTokenRepository tokens;
    @Autowired PaymentOrderRepository orders;
    @Autowired PaymentHistoryRepository histories;
    @Autowired FakeBillingGateway gateway;
    @Autowired MovableClock clock;
    @Autowired MockMvc mvc;

    private LocalDate today;

    @BeforeEach
    void reset() {
        gateway.reset();
        clock.reset();
        today = LocalDate.now(clock);
    }

    private Long basicUser() {
        return subscribers.save(Subscriber.basic()).getId();
    }

    private Subscriber user(Long id) {
        return subscribers.findById(id).orElseThrow();
    }

    private void buyInApp(Long userId) {
        String token = UUID.randomUUID().toString();
        tokens.save(IapAccountToken.issue(IapPurchaseFact.APPLE, token, userId));
        LocalDateTime validUntil = today.plusDays(31).atStartOfDay(KST).withZoneSameInstant(ZoneOffset.UTC)
                .toLocalDateTime();
        LocalDateTime purchased = validUntil.minusDays(31);
        String id = UUID.randomUUID().toString();
        IapLineageState active = new IapLineageState(IapLineageState.ACTIVE, "monthly_pro", validUntil, validUntil,
                true, purchased);
        assertThat(iap.apply(new IapPurchaseFact(IapPurchaseFact.APPLE, id, token, id, "monthly_pro", purchased,
                validUntil, false, false, false, active), userId)).isEqualTo(IapLedgerOutcome.GRANTED);
    }

    private long ordersOf(Long userId) {
        return orders.findAll().stream().filter(o -> o.getOwnerId().equals(userId)).count();
    }

    @Test
    @DisplayName("첫 결제가 확정되면 정가로 한 달을 주고, 이 결제의 빌링키로 다음 갱신을 잇는다")
    void firstCheckoutStartsSubscription() {
        Long id = basicUser();

        CheckoutResult result = payments.registerSubscription(id, MONTHLY, "key-1");

        assertThat(result.status()).isEqualTo(CheckoutResult.Status.PAID);
        assertThat(result.nextBillingDate()).isEqualTo(today.plusMonths(1));
        Subscriber after = user(id);
        assertThat(after.getPlan()).isEqualTo(Subscriber.Plan.PRO);
        assertThat(after.isAutoRenewalEnabled()).isTrue();
        assertThat(after.getBillingKey()).isEqualTo("key-1");
        assertThat(histories.findByOwnerId(id)).singleElement()
                .satisfies(h -> assertThat(h.getAmount()).isEqualTo(SubscriptionOrders.MONTHLY_PRO_PRICE));
    }

    @Test
    @DisplayName("첫 결제로 시작한 구독은 만료 뒤 같은 원장의 갱신으로 이어진다")
    void firstCheckoutThenRenewal() {
        Long id = basicUser();
        payments.registerSubscription(id, MONTHLY, "key-1");

        clock.advanceDays(32);
        assertThat(payments.renewSubscriptionWithOutcome(id).result()).isEqualTo(RenewalResult.RENEWED);

        assertThat(gateway.chargeCalls()).isEqualTo(2);
        assertThat(histories.findByOwnerId(id)).hasSize(2);
    }

    @Test
    @DisplayName("응답을 잃은 첫 결제는 결과를 모른다고 답하고, 같은 요청을 다시 보내면 다시 청구하지 않고 확정한다")
    void lostResponseIsConfirmedOnRetry() {
        Long id = basicUser();
        gateway.becomeUnreachableAfterCharging(true);

        assertThat(payments.registerSubscription(id, MONTHLY, "key-1").status())
                .isEqualTo(CheckoutResult.Status.PENDING);

        gateway.becomeUnreachableAfterCharging(false);
        assertThat(payments.registerSubscription(id, MONTHLY, "key-1").status())
                .isEqualTo(CheckoutResult.Status.PAID);

        assertThat(gateway.chargeCalls()).isEqualTo(1);
        assertThat(ordersOf(id)).isEqualTo(1);
    }

    @Test
    @DisplayName("카드 사유로 거절되면 구독을 시작하지 않는다")
    void cardDeclineDoesNotStart() {
        Long id = basicUser();
        gateway.respondWith(ChargeResult.failed("PG_PROVIDER", 200, "01", "[1254][실시간빌링실패|잔액부족]"));

        assertThat(payments.registerSubscription(id, MONTHLY, "key-1").status())
                .isEqualTo(CheckoutResult.Status.DECLINED);

        assertThat(user(id).getPlan()).isEqualTo(Subscriber.Plan.BASIC);
        assertThat(user(id).getBillingKey()).isNull();
    }

    @Test
    @DisplayName("스토어 구독이 권한을 쥐고 있으면 웹 구독을 시작하지 않는다(409)")
    void activeStoreSubscriptionBlocksWebStart() {
        Long id = basicUser();
        buyInApp(id);

        assertThatThrownBy(() -> payments.registerSubscription(id, MONTHLY, "key-1"))
                .isInstanceOfSatisfying(SubscriptionOrders.StoreSubscriptionBlocked.class,
                        e -> assertThat(e.code()).isEqualTo(ErrorCode.STORE_SUBSCRIPTION_ACTIVE));

        assertThat(gateway.chargeCalls()).isZero();
        assertThat(ordersOf(id)).isZero();
    }

    @Test
    @DisplayName("주문을 만든 뒤 스토어 구독이 생기면 청구 직전 확인에서 주문을 닫고 청구하지 않는다")
    void storeSubscriptionBeforeClaimClosesOrder() {
        Long id = basicUser();
        PaymentOrder order = ledger.first(id, MONTHLY);
        ledger.bind(id, order.getPaymentId(), "key-1");
        buyInApp(id);

        assertThatThrownBy(() -> ledger.claim(id, order.getPaymentId()))
                .isInstanceOf(SubscriptionOrders.StoreSubscriptionBlocked.class);

        assertThat(ledger.readOwned(id, order.getPaymentId()).getState()).isEqualTo(PaymentOrder.CANCELLED);
        assertThat(gateway.chargeCalls()).isZero();
    }

    @Test
    @DisplayName("결과를 기다리던 첫 주문도 다시 이어갈 때 스토어 구독이 있으면 닫고 시작하지 않는다")
    void reusedOrderIsClosedWhenStoreSubscriptionAppears() {
        Long id = basicUser();
        PaymentOrder order = ledger.first(id, MONTHLY);
        buyInApp(id);

        assertThatThrownBy(() -> payments.registerSubscription(id, MONTHLY, "key-1"))
                .isInstanceOf(SubscriptionOrders.StoreSubscriptionBlocked.class);

        assertThat(ledger.readOwned(id, order.getPaymentId()).getState()).isEqualTo(PaymentOrder.CANCELLED);
        assertThat(gateway.chargeCalls()).isZero();
    }

    @Test
    @DisplayName("웹 구독이 기간 안이면 새로 시작하지 않는다(409)")
    void activeWebSubscriptionBlocks() {
        Long id = subscribers.save(Subscriber.pro(today.plusDays(10), true, "key-0")).getId();

        assertThatThrownBy(() -> payments.registerSubscription(id, MONTHLY, "key-1"))
                .isInstanceOfSatisfying(SubscriptionOrders.AlreadySubscribed.class,
                        e -> assertThat(e.code()).isEqualTo(ErrorCode.ALREADY_SUBSCRIBED));
        assertThat(gateway.chargeCalls()).isZero();
    }

    @Test
    @DisplayName("HTTP로 들어와도 남의 userId는 인가 가드가 막고(403), 스토어 구독자는 409와 차단 사유를 받는다")
    void httpPathIsGuardedAndReturnsStoreBlock() throws Exception {
        Long me = basicUser();
        Long other = basicUser();
        String body = "{\"subscriptionProductId\":\"monthly_pro\",\"billingKey\":\"key-1\"}";

        mvc.perform(post("/subscription/payment-info/" + other).header("Authorization", "Bearer demo-" + me)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());

        buyInApp(me);
        mvc.perform(post("/subscription/payment-info/" + me).header("Authorization", "Bearer demo-" + me)
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("STORE_SUBSCRIPTION_ACTIVE"));
        assertThat(gateway.chargeCalls()).isZero();
    }
}
