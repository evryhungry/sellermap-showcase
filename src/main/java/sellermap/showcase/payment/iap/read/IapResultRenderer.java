package sellermap.showcase.payment.iap.read;

import org.springframework.stereotype.Component;
import sellermap.showcase.payment.iap.contract.IapError;
import sellermap.showcase.payment.iap.contract.IapTransactionResult;
import sellermap.showcase.payment.iap.ledger.IapLedgerOutcome;
import sellermap.showcase.payment.iap.ledger.IapPurchaseFact;
import sellermap.showcase.payment.iap.ledger.IapTransaction;
import sellermap.showcase.payment.iap.ledger.IapTransactionRepository;

/**
 * 원장 결과 → 응답. 렌더링은 이 한 곳에서만 한다. 원장이 커밋된 뒤에 부른다.
 *
 * <table>
 *   <tr><th>원장 결과</th><th>status</th><th>finalization</th><th>error</th></tr>
 *   <tr><td>GRANTED / ALREADY_GRANTED / REVOKED</td><td>그대로</td><td>finish_apple</td><td>null</td></tr>
 *   <tr><td>PENDING</td><td>pending</td><td>none</td><td>{IAP_PROVIDER_PENDING, true}</td></tr>
 *   <tr><td>REJECTED</td><td>rejected</td><td>none</td><td>{거래 행의 사유 코드, false}</td></tr>
 *   <tr><td>ACCOUNT_MISMATCH / QUARANTINED</td><td>account_mismatch</td><td>none</td><td>{IAP_ACCOUNT_MISMATCH, false}</td></tr>
 * </table>
 * 요청 경로에서 귀속하지 못한 경우(QUARANTINED)도 account_mismatch로 보인다. 다른 소유자의 존재·식별자를 드러내지 않는다.
 */
@Component
public class IapResultRenderer {

    public static final String PROVIDER_PENDING = "IAP_PROVIDER_PENDING";
    public static final String ACCOUNT_MISMATCH_CODE = "IAP_ACCOUNT_MISMATCH";

    private final IapTransactionRepository transactions;

    public IapResultRenderer(IapTransactionRepository transactions) {
        this.transactions = transactions;
    }

    /** @param transactionId 재조회로 확인한 거래. 앱이 finish할 거래와 같다 */
    public IapTransactionResult render(IapLedgerOutcome outcome, String store, String transactionId, String productId) {
        return switch (outcome) {
            case GRANTED -> owned(IapTransactionResult.GRANTED, store, transactionId, productId);
            case ALREADY_GRANTED -> owned(IapTransactionResult.ALREADY_GRANTED, store, transactionId, productId);
            case REVOKED -> owned(IapTransactionResult.REVOKED, store, transactionId, productId);
            case PENDING -> new IapTransactionResult(IapTransactionResult.PENDING, store, productId, null, null,
                    new IapError(PROVIDER_PENDING, true));
            case REJECTED -> new IapTransactionResult(IapTransactionResult.REJECTED, store, productId, null, null,
                    new IapError(reason(store, transactionId), false));
            case ACCOUNT_MISMATCH, QUARANTINED -> new IapTransactionResult(IapTransactionResult.ACCOUNT_MISMATCH,
                    store, productId, null, null, new IapError(ACCOUNT_MISMATCH_CODE, false));
        };
    }

    /** Apple이 거래를 아직 모르는 pending. 원장을 거치지 않는다. */
    public static IapTransactionResult pending(String productId) {
        return new IapTransactionResult(IapTransactionResult.PENDING, IapPurchaseFact.APPLE, productId, null, null,
                new IapError(PROVIDER_PENDING, true));
    }

    private static IapTransactionResult owned(String status, String store, String transactionId, String productId) {
        return new IapTransactionResult(status, store, productId, IapTransactionResult.FINISH_APPLE, transactionId,
                null);
    }

    private String reason(String store, String transactionId) {
        return transactions.findByStoreAndTransactionId(store, transactionId)
                .map(IapTransaction::getReasonCode)
                .orElseThrow(() -> new IllegalStateException("IAP rejected row missing"));
    }
}
