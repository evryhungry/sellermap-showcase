package sellermap.showcase.payment.iap.apple;

import java.time.Instant;
import java.util.List;

/**
 * Apple 서명(JWS)을 검증한 뒤 꺼낸 값. 검증하지 않은 값은 이 타입이 되지 않는다.
 * {@code toString}에 거래 ID·계정 토큰을 싣지 않는다(로그로 새지 않게).
 */
public final class AppleFacts {

    private AppleFacts() {
    }

    public enum Environment { PRODUCTION, SANDBOX }

    public record Transaction(Environment environment, String transactionId, String originalTransactionId,
                              String productId, String type, String appAccountToken, Instant purchaseDate,
                              Instant expiresDate, Instant signedDate, Instant revocationDate) {
        @Override
        public String toString() {
            return "AppleFacts.Transaction(environment=" + environment + ", productId=" + productId + ", type=" + type
                    + ", revoked=" + (revocationDate != null) + ")";
        }
    }

    public record RenewalInfo(Integer autoRenewStatus, Instant gracePeriodExpiresDate, Instant signedDate) {
    }

    /** 구독 상태 조회의 계보 1건. {@code status}는 Apple 원값(1 활성 ~ 5 회수). */
    public record SubscriptionStatus(String originalTransactionId, Integer status, Transaction lastTransaction,
                                     RenewalInfo renewalInfo) {
    }

    public record SubscriptionStatuses(Environment environment, List<SubscriptionStatus> items) {
        public SubscriptionStatuses {
            items = List.copyOf(items);
        }
    }
}
