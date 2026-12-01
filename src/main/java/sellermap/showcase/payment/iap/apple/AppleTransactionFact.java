package sellermap.showcase.payment.iap.apple;

import sellermap.showcase.payment.iap.ledger.IapPurchaseFact;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

/**
 * 재조회한 Apple 거래 + 같은 요청의 구독 상태 → 원장이 받는 store 중립 사실. 원장은 Apple 타입을 모른다.
 * 회수 여부는 재조회한 거래의 {@code revocationDate}로만 정한다(앱이 보낸 JWS의 값이 아니다).
 */
public final class AppleTransactionFact {

    private AppleTransactionFact() {
    }

    public static IapPurchaseFact of(AppleFacts.Transaction t, AppleFacts.SubscriptionStatuses statuses) {
        return new IapPurchaseFact(IapPurchaseFact.APPLE, t.transactionId(), t.appAccountToken(),
                t.originalTransactionId(), t.productId(), utc(t.purchaseDate()), utc(t.expiresDate()),
                t.environment() == AppleFacts.Environment.SANDBOX,
                false,   // Apple은 결제가 끝난 거래만 발급한다. 보류(Ask to Buy)는 거래가 생기기 전 단계다
                t.revocationDate() != null,
                AppleLineageMapping.map(statuses, t.originalTransactionId()).orElse(null));
    }

    static LocalDateTime utc(Instant instant) {
        return instant == null ? null : LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
