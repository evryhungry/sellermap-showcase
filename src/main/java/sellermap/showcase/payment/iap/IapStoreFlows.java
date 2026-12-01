package sellermap.showcase.payment.iap;

import sellermap.showcase.payment.iap.ledger.IapPurchaseFact;

/** store별 구매 검증 경로가 있는지. 경로가 없는 store의 증빙은 원장에 닿기 전에 422로 끝난다. */
public final class IapStoreFlows {

    private IapStoreFlows() {
    }

    public static boolean purchaseFlow(String store) {
        return IapPurchaseFact.APPLE.equals(store);
    }
}
