package sellermap.showcase.payment.iap;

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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import sellermap.showcase.payment.iap.account.IapAccountToken;
import sellermap.showcase.payment.iap.account.IapAccountTokenRepository;
import sellermap.showcase.payment.iap.apple.AppleException;
import sellermap.showcase.payment.iap.apple.AppleFacts;
import sellermap.showcase.payment.iap.contract.IapTransactionResult;
import sellermap.showcase.payment.iap.ledger.IapPurchaseFact;
import sellermap.showcase.payment.iap.ledger.IapTransaction;
import sellermap.showcase.payment.iap.ledger.IapTransactionRepository;
import sellermap.showcase.payment.iap.ledger.IapVerdict;
import sellermap.showcase.payment.iap.read.IapResultRenderer;
import sellermap.showcase.user.entity.Subscriber;
import sellermap.showcase.user.repo.SubscriberRepository;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 인앱 구매 검증. 앱이 보낸 JWS를 검증하고 Apple에 다시 물은 사실로만 원장에 반영한다.
 * 경계 검사에서 걸리는 요청은 Apple을 한 번도 부르지 않고, Apple 쪽 실패는 원장에 아무것도 남기지 않는다.
 */
@SpringBootTest(properties = {"iap.verification.apple.enabled=true", "iap.verify.budget-ms=5000"})
@AutoConfigureMockMvc
class IapVerifyIntegrationTest {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final String SUBSCRIPTION = "Auto-Renewable Subscription";

    @TestConfiguration
    static class Fakes {
        /** 검증기와 조회기를 함께 대신한다. */
        @Bean
        @Primary
        FakeApple fakeApple() {
            return new FakeApple();
        }
    }

    @Autowired IapVerifyService verifies;
    @Autowired FakeApple apple;
    @Autowired SubscriberRepository subscribers;
    @Autowired IapAccountTokenRepository tokens;
    @Autowired IapTransactionRepository transactions;
    @Autowired PlatformTransactionManager transactionManager;
    @Autowired MockMvc mvc;

    /** 스토어 기간 끝(exclusive)은 KST 자정이다. 웹 칸 만료일은 그 전날이다. */
    private final LocalDate expires = LocalDate.now(KST).plusDays(30);
    private final Instant expiresAt = expires.plusDays(1).atStartOfDay(KST).toInstant();
    private final Instant purchasedAt = Instant.now().minus(1, ChronoUnit.HOURS);

    @BeforeEach
    void reset() {
        apple.reset();
    }

    private record Buyer(Long id, String token) {}

    private Buyer buyer() {
        Long id = subscribers.save(Subscriber.basic()).getId();
        String token = UUID.randomUUID().toString();
        tokens.save(IapAccountToken.issue(IapPurchaseFact.APPLE, token, id));
        return new Buyer(id, token);
    }

    private AppleFacts.Transaction transaction(String id, String token, AppleFacts.Environment env, Instant revokedAt) {
        return new AppleFacts.Transaction(env, id, id, "monthly_pro", SUBSCRIPTION, token, purchasedAt, expiresAt,
                purchasedAt, revokedAt);
    }

    private AppleFacts.SubscriptionStatuses active(AppleFacts.Transaction last) {
        return new AppleFacts.SubscriptionStatuses(last.environment(), List.of(new AppleFacts.SubscriptionStatus(
                last.originalTransactionId(), 1, last, new AppleFacts.RenewalInfo(1, null, purchasedAt))));
    }

    /** 앱이 받은 JWS와 Apple의 현재 사실이 같은 거래. JWS 문자열을 돌려준다. */
    private String purchase(Buyer b) {
        String id = UUID.randomUUID().toString();
        AppleFacts.Transaction t = transaction(id, b.token(), AppleFacts.Environment.PRODUCTION, null);
        String jws = "jws-" + id;
        apple.sign(jws, t);
        apple.current(t);
        apple.status(id, active(t));
        return jws;
    }

    private static String body(String jws) {
        return "{\"appleJws\":\"" + jws + "\"}";
    }

    private Subscriber user(Long id) {
        return subscribers.findById(id).orElseThrow();
    }

    private static int httpStatusOf(Runnable call) {
        try {
            call.run();
        } catch (IapException e) {
            return e.status();
        }
        throw new AssertionError("expected IapException");
    }

    @Test
    @DisplayName("검증된 구매는 지급되고, 앱이 finish할 거래 ID와 finish_apple을 돌려준다")
    void grantsVerifiedPurchase() {
        Buyer b = buyer();
        String jws = purchase(b);

        IapTransactionResult r = verifies.verify(b.id(), body(jws));

        assertThat(r.status()).isEqualTo(IapTransactionResult.GRANTED);
        assertThat(r.finalization()).isEqualTo(IapTransactionResult.FINISH_APPLE);
        assertThat(r.appleTransactionId()).isEqualTo(jws.substring(4));
        assertThat(r.error()).isNull();
        assertThat(user(b.id()).getPlan()).isEqualTo(Subscriber.Plan.PRO);
        assertThat(user(b.id()).getExpirationDate()).isEqualTo(expires);
        assertThat(apple.verifyCalls.get()).isEqualTo(1);
        assertThat(apple.lookupCalls.get()).isEqualTo(1);
        assertThat(apple.statusCalls.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("같은 증빙을 다시 보내면 already_granted이고 거래 행은 하나다")
    void resubmitIsAlreadyGranted() {
        Buyer b = buyer();
        String jws = purchase(b);
        verifies.verify(b.id(), body(jws));

        IapTransactionResult again = verifies.verify(b.id(), body(jws));

        assertThat(again.status()).isEqualTo(IapTransactionResult.ALREADY_GRANTED);
        assertThat(again.finalization()).isEqualTo(IapTransactionResult.FINISH_APPLE);
        assertThat(transactions.findByStoreAndTransactionId(IapPurchaseFact.APPLE, jws.substring(4))).isPresent();
        assertThat(transactions.findAll().stream()
                .filter(t -> t.getTransactionId().equals(jws.substring(4))).count()).isEqualTo(1);
    }

    @Test
    @DisplayName("증빙이 정확히 하나가 아니거나 모양이 틀리면 Apple을 부르기 전에 400이다")
    void boundaryRejectsBeforeAnyProviderCall() {
        Long me = buyer().id();
        String longJws = "a".repeat(IapVerifyService.MAX_APPLE_JWS + 1);
        List<String> bad = List.of(
                "",
                "[]",
                "not json",
                "{}",
                "{\"appleJws\":null}",
                "{\"appleJws\":\"\"}",
                "{\"appleJws\":123}",
                "{\"appleJws\":\"" + longJws + "\"}",
                "{\"appleJws\":\"a\",\"googlePurchaseToken\":\"b\"}",
                "{\"appleJws\":\"a\",\"googlePurchaseToken\":\"\"}",
                "{\"appleJws\":\"a\",\"price\":0}",
                "{\"appleJws\":\"a\",\"userId\":1}",
                "{\"appleJws\":\"a\",\"appleJws\":\"b\"}",
                "{\"googlePurchaseToken\":\"has space\"}");
        for (String body : bad) {
            assertThat(httpStatusOf(() -> verifies.verify(me, body))).as(body).isEqualTo(400);
        }
        assertThat(apple.calls()).isZero();
    }

    @Test
    @DisplayName("구매 검증 경로가 없는 Google 증빙은 422 IAP_STORE_NOT_SUPPORTED이고 원장에 닿지 않는다")
    void googleProofIsNotSupported() {
        long before = transactions.count();

        assertThatThrownBy(() -> verifies.verify(buyer().id(), "{\"googlePurchaseToken\":\"token-1\"}"))
                .isInstanceOfSatisfying(IapException.class, e -> {
                    assertThat(e.status()).isEqualTo(422);
                    assertThat(e.code()).isEqualTo(IapException.IAP_STORE_NOT_SUPPORTED);
                });
        assertThat(apple.calls()).isZero();
        assertThat(transactions.count()).isEqualTo(before);
    }

    @Test
    @DisplayName("Apple 검증기·조회기가 비활성이면 503 IAP_UNAVAILABLE이다")
    void inactiveAppleIsUnavailable() {
        apple.active = false;

        assertThatThrownBy(() -> verifies.verify(buyer().id(), body("jws-x")))
                .isInstanceOfSatisfying(IapException.class, e -> {
                    assertThat(e.status()).isEqualTo(503);
                    assertThat(e.code()).isEqualTo(IapException.IAP_UNAVAILABLE);
                    assertThat(e.retryable()).isTrue();
                });
        assertThat(apple.calls()).isZero();
    }

    @Test
    @DisplayName("서명이 무효면 422 IAP_PROOF_INVALID이고 재조회하지 않는다")
    void invalidSignatureStopsBeforeLookup() {
        long before = transactions.count();

        assertThatThrownBy(() -> verifies.verify(buyer().id(), body("forged")))
                .isInstanceOfSatisfying(IapException.class, e -> {
                    assertThat(e.status()).isEqualTo(422);
                    assertThat(e.code()).isEqualTo(IapException.IAP_PROOF_INVALID);
                    assertThat(e.retryable()).isFalse();
                });
        assertThat(apple.lookupCalls.get()).isZero();
        assertThat(transactions.count()).isEqualTo(before);
    }

    @Test
    @DisplayName("Apple이 거래를 아직 모르면 200 pending(IAP_PROVIDER_PENDING)이고 원장은 그대로다")
    void unknownTransactionIsPending() {
        Buyer b = buyer();
        String id = UUID.randomUUID().toString();
        apple.sign("jws-" + id, transaction(id, b.token(), AppleFacts.Environment.PRODUCTION, null));
        long before = transactions.count();

        IapTransactionResult r = verifies.verify(b.id(), body("jws-" + id));

        assertThat(r.status()).isEqualTo(IapTransactionResult.PENDING);
        assertThat(r.finalization()).isEqualTo(IapTransactionResult.FINALIZATION_NONE);
        assertThat(r.appleTransactionId()).isNull();
        assertThat(r.error().code()).isEqualTo(IapResultRenderer.PROVIDER_PENDING);
        assertThat(r.error().retryable()).isTrue();
        assertThat(transactions.count()).isEqualTo(before);
        assertThat(user(b.id()).getPlan()).isEqualTo(Subscriber.Plan.BASIC);
    }

    @Test
    @DisplayName("재조회가 일시 장애·거절이면 500 재시도 가능이고 원장에 아무것도 남기지 않는다")
    void lookupFailureLeavesLedgerUntouched() {
        Buyer b = buyer();
        String jws = purchase(b);
        long before = transactions.count();

        for (AppleException failure : List.of(
                new AppleException(AppleException.Kind.PROVIDER_UNAVAILABLE, 503),
                new AppleException(AppleException.Kind.PROVIDER_REJECTED, 401))) {
            apple.lookupFailure = failure;
            assertThatThrownBy(() -> verifies.verify(b.id(), body(jws)))
                    .isInstanceOfSatisfying(IapException.class, e -> {
                        assertThat(e.status()).isEqualTo(500);
                        assertThat(e.code()).isEqualTo(IapException.IAP_PROVIDER_UNAVAILABLE);
                        assertThat(e.retryable()).isTrue();
                    });
        }
        assertThat(transactions.count()).isEqualTo(before);
        assertThat(user(b.id()).getPlan()).isEqualTo(Subscriber.Plan.BASIC);
    }

    @Test
    @DisplayName("Apple이 다른 거래를 돌려주면 확정하지 않는다")
    void mismatchedLookupIsNotFinalized() {
        Buyer b = buyer();
        String id = UUID.randomUUID().toString();
        AppleFacts.Transaction submitted = transaction(id, b.token(), AppleFacts.Environment.PRODUCTION, null);
        apple.sign("jws-" + id, submitted);
        apple.current(transaction(id, b.token(), AppleFacts.Environment.SANDBOX, null));   // 같은 ID, 다른 환경
        long before = transactions.count();

        assertThat(httpStatusOf(() -> verifies.verify(b.id(), body("jws-" + id)))).isEqualTo(500);
        assertThat(transactions.count()).isEqualTo(before);
    }

    @Test
    @DisplayName("구독 상태 조회가 실패해도 거래 사실로 지급한다(거래 만료까지)")
    void statusFailureStillGrants() {
        Buyer b = buyer();
        String jws = purchase(b);
        apple.statusFailure = new AppleException(AppleException.Kind.PROVIDER_UNAVAILABLE, 503);

        IapTransactionResult r = verifies.verify(b.id(), body(jws));

        assertThat(r.status()).isEqualTo(IapTransactionResult.GRANTED);
        assertThat(user(b.id()).getPlan()).isEqualTo(Subscriber.Plan.PRO);
        assertThat(user(b.id()).getExpirationDate()).isEqualTo(expires);
    }

    @Test
    @DisplayName("다른 사용자의 계정 토큰으로 산 거래는 account_mismatch이고 요청자에게도 소유자에게도 지급하지 않는다")
    void foreignTokenIsAccountMismatch() {
        Buyer owner = buyer();
        Buyer requester = buyer();
        String jws = purchase(owner);

        IapTransactionResult r = verifies.verify(requester.id(), body(jws));

        assertThat(r.status()).isEqualTo(IapTransactionResult.ACCOUNT_MISMATCH);
        assertThat(r.appleTransactionId()).isNull();
        assertThat(r.finalization()).isEqualTo(IapTransactionResult.FINALIZATION_NONE);
        assertThat(r.error().code()).isEqualTo(IapResultRenderer.ACCOUNT_MISMATCH_CODE);
        assertThat(user(requester.id()).getPlan()).isEqualTo(Subscriber.Plan.BASIC);
        assertThat(user(owner.id()).getPlan()).isEqualTo(Subscriber.Plan.BASIC);
    }

    @Test
    @DisplayName("앱이 보낸 JWS가 아니라 재조회한 거래로 판단한다: 그 사이 환불됐으면 지급하지 않고 revoked")
    void relookupDecidesRevocation() {
        Buyer b = buyer();
        String id = UUID.randomUUID().toString();
        AppleFacts.Transaction submitted = transaction(id, b.token(), AppleFacts.Environment.PRODUCTION, null);
        AppleFacts.Transaction refunded = transaction(id, b.token(), AppleFacts.Environment.PRODUCTION, Instant.now());
        apple.sign("jws-" + id, submitted);
        apple.current(refunded);
        apple.status(id, new AppleFacts.SubscriptionStatuses(AppleFacts.Environment.PRODUCTION, List.of(
                new AppleFacts.SubscriptionStatus(id, 5, refunded, new AppleFacts.RenewalInfo(0, null, Instant.now())))));

        IapTransactionResult r = verifies.verify(b.id(), body("jws-" + id));

        assertThat(r.status()).isEqualTo(IapTransactionResult.REVOKED);
        assertThat(user(b.id()).getPlan()).isEqualTo(Subscriber.Plan.BASIC);
        assertThat(transactions.findByStoreAndTransactionId(IapPurchaseFact.APPLE, id).orElseThrow().getState())
                .isEqualTo(IapTransaction.REVOKED);
    }

    @Test
    @DisplayName("샌드박스 거래는 운영에서 지급하지 않고 사유 코드와 함께 rejected")
    void sandboxIsRejected() {
        Buyer b = buyer();
        String id = UUID.randomUUID().toString();
        AppleFacts.Transaction t = transaction(id, b.token(), AppleFacts.Environment.SANDBOX, null);
        apple.sign("jws-" + id, t);
        apple.current(t);
        apple.status(id, active(t));

        IapTransactionResult r = verifies.verify(b.id(), body("jws-" + id));

        assertThat(r.status()).isEqualTo(IapTransactionResult.REJECTED);
        assertThat(r.error().code()).isEqualTo(IapVerdict.SANDBOX_NOT_ALLOWED);
        assertThat(r.error().retryable()).isFalse();
        assertThat(r.finalization()).isEqualTo(IapTransactionResult.FINALIZATION_NONE);
        assertThat(user(b.id()).getPlan()).isEqualTo(Subscriber.Plan.BASIC);
    }

    @Test
    @DisplayName("호출자 트랜잭션 안에서는 부를 수 없다(Apple 호출 동안 커넥션을 잡지 않는다)")
    void refusesCallerTransaction() {
        Long me = buyer().id();
        TransactionTemplate tx = new TransactionTemplate(transactionManager);

        assertThatThrownBy(() -> tx.executeWithoutResult(s -> verifies.verify(me, body("jws-x"))))
                .isInstanceOf(IllegalStateException.class);
        assertThat(apple.calls()).isZero();
    }

    @Test
    @DisplayName("재조회 두 번은 요청당 예산 하나를 나눠 쓰고, 끝나면 예산이 닫힌다")
    void lookupsShareOneBudget() {
        Buyer b = buyer();
        String jws = purchase(b);

        verifies.verify(b.id(), body(jws));

        assertThat(apple.lastRemaining).isBetween(1L, 5000L);
        assertThat(IapCallBudget.remainingMillis(FakeApple.MAX_TIMEOUT)).isEqualTo(FakeApple.MAX_TIMEOUT);
    }

    @Test
    @DisplayName("HTTP: 토큰이 없으면 401, 있으면 토큰의 사용자로 검증하고 오류는 {code, retryable}로 준다")
    void httpPath() throws Exception {
        Buyer b = buyer();
        String jws = purchase(b);

        mvc.perform(post("/payment/iap/transactions/verify").contentType(MediaType.APPLICATION_JSON)
                        .content(body(jws)))
                .andExpect(status().isUnauthorized());

        mvc.perform(post("/payment/iap/transactions/verify").header("Authorization", "Bearer demo-" + b.id())
                        .contentType(MediaType.APPLICATION_JSON).content(body(jws)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value(IapTransactionResult.GRANTED))
                .andExpect(jsonPath("$.finalization").value(IapTransactionResult.FINISH_APPLE));

        mvc.perform(post("/payment/iap/transactions/verify").header("Authorization", "Bearer demo-" + b.id())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"appleJws\":\"a\",\"userId\":1}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(IapException.INVALID_REQUEST))
                .andExpect(jsonPath("$.retryable").value(false));
    }
}
