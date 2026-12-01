package sellermap.showcase.payment.iap.apple;

import sellermap.showcase.payment.iap.ledger.IapLineageState;

import java.time.Instant;
import java.util.Optional;

/**
 * Apple 구독 상태 → 계보 상태. 순수 함수다.
 *
 * <table>
 *   <tr><th>Apple status</th><th>계보 status</th><th>validUntil</th></tr>
 *   <tr><td>1, autoRenewStatus=1</td><td>active</td><td>최신 거래 expiresDate</td></tr>
 *   <tr><td>1, autoRenewStatus=0</td><td>cancelled</td><td>최신 거래 expiresDate</td></tr>
 *   <tr><td>4 Billing Grace</td><td>grace</td><td>gracePeriodExpiresDate(없으면 권한 없음)</td></tr>
 *   <tr><td>3 Billing Retry</td><td>hold</td><td>null</td></tr>
 *   <tr><td>2 Expired</td><td>expired</td><td>null</td></tr>
 *   <tr><td>5 Revoked</td><td>revoked</td><td>null</td></tr>
 *   <tr><td>그 밖</td><td colspan="2">빈 값. 원장은 상태 없이 거래 사실로 진행한다</td></tr>
 * </table>
 */
public final class AppleLineageMapping {

    public static final int ACTIVE = 1;
    public static final int EXPIRED = 2;
    public static final int BILLING_RETRY = 3;
    public static final int BILLING_GRACE = 4;
    public static final int REVOKED = 5;

    private AppleLineageMapping() {
    }

    /** 응답에서 이 계보(originalTransactionId)의 항목을 찾아 옮긴다. 없거나 매핑 밖이면 빈 값. */
    public static Optional<IapLineageState> map(AppleFacts.SubscriptionStatuses statuses, String originalTransactionId) {
        if (statuses == null || originalTransactionId == null) {
            return Optional.empty();
        }
        return statuses.items().stream()
                .filter(s -> originalTransactionId.equals(lineageKey(s)))
                .findFirst()
                .flatMap(AppleLineageMapping::map);
    }

    static Optional<IapLineageState> map(AppleFacts.SubscriptionStatus s) {
        if (s.status() == null || s.lastTransaction() == null || s.lastTransaction().productId() == null) {
            return Optional.empty();
        }
        AppleFacts.Transaction last = s.lastTransaction();
        AppleFacts.RenewalInfo renewal = s.renewalInfo();
        Integer autoRenewStatus = renewal == null ? null : renewal.autoRenewStatus();
        String status;
        Instant validUntil = null;
        switch (s.status()) {
            case ACTIVE -> {
                if (Integer.valueOf(1).equals(autoRenewStatus)) {
                    status = IapLineageState.ACTIVE;
                } else if (Integer.valueOf(0).equals(autoRenewStatus)) {
                    status = IapLineageState.CANCELLED;
                } else {
                    return Optional.empty();
                }
                if (last.expiresDate() == null) {
                    return Optional.empty();
                }
                validUntil = last.expiresDate();
            }
            case BILLING_GRACE -> {
                status = IapLineageState.GRACE;
                validUntil = renewal == null ? null : renewal.gracePeriodExpiresDate();
            }
            case BILLING_RETRY -> status = IapLineageState.HOLD;
            case EXPIRED -> status = IapLineageState.EXPIRED;
            case REVOKED -> status = IapLineageState.REVOKED;
            default -> {
                return Optional.empty();
            }
        }
        boolean autoRenew = Integer.valueOf(1).equals(autoRenewStatus);
        return Optional.of(new IapLineageState(status, last.productId(), AppleTransactionFact.utc(last.expiresDate()),
                AppleTransactionFact.utc(validUntil), autoRenew,
                AppleTransactionFact.utc(latest(last.signedDate(), renewal == null ? null : renewal.signedDate()))));
    }

    private static String lineageKey(AppleFacts.SubscriptionStatus s) {
        if (s.originalTransactionId() != null) {
            return s.originalTransactionId();
        }
        return s.lastTransaction() == null ? null : s.lastTransaction().originalTransactionId();
    }

    private static Instant latest(Instant a, Instant b) {
        if (a == null) {
            return b;
        }
        if (b == null) {
            return a;
        }
        return a.isAfter(b) ? a : b;
    }
}
