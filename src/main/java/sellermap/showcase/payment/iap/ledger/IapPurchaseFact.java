package sellermap.showcase.payment.iap.ledger;

import java.time.LocalDateTime;
import java.util.Set;

/**
 * 스토어 API로 확인한 거래 사실. 앱이 보낸 영수증이든 스토어가 보낸 알림이든 서버가 스토어에 다시 물어
 * 같은 모양의 사실로 만든 뒤 원장에 넘긴다. 시각은 UTC다.
 *
 * <p>누구의 거래인지는 로그인 계정이 아니라 {@code accountToken}(구매 전에 서버가 발급해 앱이 스토어에 실어 보낸 값)으로 정한다.
 *
 * @param lineageKey 구독 계보 키(Apple originalTransactionId). 갱신 거래가 모두 같은 값을 가진다
 * @param expiresAt 이 거래가 산 기간의 끝(exclusive)
 * @param paymentPending 스토어가 아직 결제를 확정하지 않았다(지급 보류)
 * @param revoked 환불·회수된 거래
 * @param lineageState 같은 조회에서 받은 구독 계보의 현재 상태. 상태 조회에 실패했으면 null
 */
public record IapPurchaseFact(String store, String transactionId, String accountToken, String lineageKey,
                              String productId, LocalDateTime purchaseAt, LocalDateTime expiresAt, boolean sandbox,
                              boolean paymentPending, boolean revoked, IapLineageState lineageState) {

    public static final String APPLE = "apple";
    public static final String GOOGLE = "google";

    private static final Set<String> PRODUCTS = Set.of("monthly_pro", "yearly_pro");

    public IapVerdict classify(boolean sandboxAllowed) {
        if (paymentPending) {
            return IapVerdict.deferred();
        }
        if (sandbox && !sandboxAllowed) {
            return IapVerdict.ineligible(IapVerdict.SANDBOX_NOT_ALLOWED);
        }
        if (!PRODUCTS.contains(productId)) {
            return IapVerdict.ineligible(IapVerdict.UNKNOWN_PRODUCT);
        }
        return IapVerdict.ok();
    }

    /** Apple은 환불 취소(REFUND_REVERSED)가 있어 회수된 거래가 다시 유효해질 수 있다. Google에는 회수 취소가 없다. */
    public boolean revocationReversible() {
        return APPLE.equals(store);
    }
}
