package sellermap.showcase.payment.iap.contract;

/**
 * 구매 검증 요청. 둘 중 정확히 하나만 채운다. 가격·userId·환경 플래그 칸은 없다(서버가 스토어에 물어 정한다).
 */
public record VerifyIapTransactionCommand(String appleJws, String googlePurchaseToken) {
}
