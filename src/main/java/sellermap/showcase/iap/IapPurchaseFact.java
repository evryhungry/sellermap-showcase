package sellermap.showcase.iap;

import java.time.LocalDate;
import java.util.Set;

/**
 * 스토어 API로 확인한 거래 사실. 앱이 보낸 영수증이든 스토어가 보낸 알림이든 서버가 스토어에 다시 물어
 * 같은 모양의 사실로 만든 뒤 원장에 넘긴다.
 *
 * @param paymentPending 스토어가 아직 결제를 확정하지 않았다(지급 보류)
 * @param revoked 환불·회수된 거래
 */
public record IapPurchaseFact(String store, String transactionId, Long ownerId, String productId,
                              LocalDate expiresAt, boolean sandbox, boolean paymentPending, boolean revoked) {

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
}
