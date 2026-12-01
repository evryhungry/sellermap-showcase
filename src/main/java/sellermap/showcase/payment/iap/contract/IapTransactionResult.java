package sellermap.showcase.payment.iap.contract;

import java.util.Set;

/**
 * 구매 검증 결과. 앱은 {@code finalization}이 {@code finish_apple}일 때만 StoreKit 거래를 finish한다.
 * 지급·회수가 확정되지 않은 결과에서 finish하면 Apple이 같은 거래를 다시 알려 주지 않는다.
 *
 * @param appleTransactionId 앱이 finish할 거래. 확정된 결과에만 싣는다
 */
public record IapTransactionResult(String status, String store, String productId, String finalization,
                                   String appleTransactionId, IapError error) {

    public static final String GRANTED = "granted";
    public static final String ALREADY_GRANTED = "already_granted";
    public static final String REVOKED = "revoked";
    public static final String REJECTED = "rejected";
    public static final String PENDING = "pending";
    public static final String ACCOUNT_MISMATCH = "account_mismatch";

    public static final String FINALIZATION_NONE = "none";
    public static final String FINISH_APPLE = "finish_apple";

    /** 소유자가 정해지고 원장이 확정한 결과. 이때만 앱이 거래를 마무리한다. */
    public static final Set<String> OWNED_TERMINAL = Set.of(GRANTED, ALREADY_GRANTED, REVOKED);

    public IapTransactionResult {
        if (OWNED_TERMINAL.contains(status)) {
            if (appleTransactionId == null || appleTransactionId.isEmpty()) {
                throw new IllegalStateException("IAP owned result requires transaction identity");
            }
        } else {
            finalization = FINALIZATION_NONE;
            appleTransactionId = null;
        }
    }
}
