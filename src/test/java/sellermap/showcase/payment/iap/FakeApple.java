package sellermap.showcase.payment.iap;

import sellermap.showcase.payment.iap.apple.AppleApiClients;
import sellermap.showcase.payment.iap.apple.AppleException;
import sellermap.showcase.payment.iap.apple.AppleFacts;
import sellermap.showcase.payment.iap.apple.AppleVerifiers;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Apple 대역. JWS 문자열 → 서명 검증 결과, 거래 ID → 재조회 결과, 계보 키 → 구독 상태를 따로 정한다.
 * 앱이 보낸 값과 Apple의 현재 값이 다른 경우(회수·다른 거래)를 만들 수 있다. 호출 수와 호출 시점의 남은 예산을 기록한다.
 */
class FakeApple implements AppleVerifiers, AppleApiClients {

    static final long MAX_TIMEOUT = 60_000;

    private final Map<String, AppleFacts.Transaction> signed = new ConcurrentHashMap<>();
    private final Map<String, AppleFacts.Transaction> current = new ConcurrentHashMap<>();
    private final Map<String, AppleFacts.SubscriptionStatuses> statuses = new ConcurrentHashMap<>();
    final AtomicInteger verifyCalls = new AtomicInteger();
    final AtomicInteger lookupCalls = new AtomicInteger();
    final AtomicInteger statusCalls = new AtomicInteger();
    volatile boolean active = true;
    volatile AppleException verifyFailure;
    volatile AppleException lookupFailure;
    volatile AppleException statusFailure;
    volatile long lastRemaining = -1;

    void reset() {
        signed.clear();
        current.clear();
        statuses.clear();
        verifyCalls.set(0);
        lookupCalls.set(0);
        statusCalls.set(0);
        active = true;
        verifyFailure = null;
        lookupFailure = null;
        statusFailure = null;
        lastRemaining = -1;
    }

    void sign(String jws, AppleFacts.Transaction transaction) {
        signed.put(jws, transaction);
    }

    void current(AppleFacts.Transaction transaction) {
        current.put(transaction.transactionId(), transaction);
    }

    void status(String originalTransactionId, AppleFacts.SubscriptionStatuses s) {
        statuses.put(originalTransactionId, s);
    }

    int calls() {
        return verifyCalls.get() + lookupCalls.get() + statusCalls.get();
    }

    @Override
    public boolean isActive() {
        return active;
    }

    @Override
    public AppleFacts.Transaction verifyTransaction(String jws) {
        verifyCalls.incrementAndGet();
        if (verifyFailure != null) {
            throw verifyFailure;
        }
        AppleFacts.Transaction t = signed.get(jws);
        if (t == null) {
            throw new AppleException(AppleException.Kind.PROOF_INVALID);
        }
        return t;
    }

    @Override
    public AppleFacts.Transaction transactionInfo(AppleFacts.Environment environment, String transactionId) {
        lookupCalls.incrementAndGet();
        lastRemaining = IapCallBudget.remainingMillis(MAX_TIMEOUT);
        if (lookupFailure != null) {
            throw lookupFailure;
        }
        AppleFacts.Transaction t = current.get(transactionId);
        if (t == null) {
            throw new AppleException(AppleException.Kind.TRANSACTION_NOT_FOUND, 404);
        }
        return t;
    }

    @Override
    public AppleFacts.SubscriptionStatuses subscriptionStatuses(AppleFacts.Environment environment,
                                                                String originalTransactionId) {
        statusCalls.incrementAndGet();
        lastRemaining = Math.min(lastRemaining, IapCallBudget.remainingMillis(MAX_TIMEOUT));
        if (statusFailure != null) {
            throw statusFailure;
        }
        AppleFacts.SubscriptionStatuses s = statuses.get(originalTransactionId);
        if (s == null) {
            throw new AppleException(AppleException.Kind.PROVIDER_UNAVAILABLE, 503);
        }
        return s;
    }
}
