package sellermap.showcase.payment.iap.apple;

/**
 * App Store Server API. 앱이 보낸 거래를 그대로 믿지 않고 Apple에 다시 물어 현재 사실을 받는다.
 * 구현은 열린 {@link sellermap.showcase.payment.iap.IapCallBudget}의 남은 시간을 요청 타임아웃으로 쓴다.
 */
public interface AppleApiClients {

    boolean isActive();

    /** @throws AppleException 거래를 모르면 TRANSACTION_NOT_FOUND */
    AppleFacts.Transaction transactionInfo(AppleFacts.Environment environment, String transactionId);

    AppleFacts.SubscriptionStatuses subscriptionStatuses(AppleFacts.Environment environment,
                                                         String originalTransactionId);
}
