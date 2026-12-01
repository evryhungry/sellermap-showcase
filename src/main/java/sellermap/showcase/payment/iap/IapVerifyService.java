package sellermap.showcase.payment.iap;

import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import sellermap.showcase.payment.iap.apple.AppleApiClients;
import sellermap.showcase.payment.iap.apple.AppleException;
import sellermap.showcase.payment.iap.apple.AppleFacts;
import sellermap.showcase.payment.iap.apple.AppleVerifiers;
import sellermap.showcase.payment.iap.contract.IapJson;
import sellermap.showcase.payment.iap.contract.IapTransactionResult;
import sellermap.showcase.payment.iap.contract.VerifyIapTransactionCommand;
import sellermap.showcase.payment.iap.ledger.IapLedger;
import sellermap.showcase.payment.iap.ledger.IapLedgerOutcome;
import sellermap.showcase.payment.iap.ledger.IapPurchaseFact;
import sellermap.showcase.payment.iap.read.IapResultRenderer;

import java.util.Objects;

/**
 * 앱이 보낸 인앱 구매 증빙을 검증하고 원장에 반영한다. 처리 순서:
 * <ol>
 *   <li>[밖] 경계 검사. <b>파싱 전</b> 원문에서 비어 있지 않은 증빙 문자열이 정확히 1개인지, 길이 상한을 넘지 않는지 본다. 스토어 호출 0.</li>
 *   <li>[밖] 엄격 파싱. 모르는 키는 400이다(가격·userId·환경 플래그를 받을 칸이 없다).</li>
 *   <li>경로 없는 store의 증빙 → 422 {@code IAP_STORE_NOT_SUPPORTED}. 검증 스위치 꺼짐·설정 불완전 → 503 {@code IAP_UNAVAILABLE}.</li>
 *   <li>[밖] JWS 서명 검증. 무효 → 422 {@code IAP_PROOF_INVALID}, 재조회하지 않는다.</li>
 *   <li>[밖] 재조회. 요청당 합계 예산({@link IapCallBudget}) 안에서 거래를 다시 묻고, 구독이면 상태도 묻는다(상태 조회 실패는 진행).</li>
 *   <li>[원장 TX] {@link IapLedger#applyApple}. 귀속·지급·회수가 한 트랜잭션에서 정해진다.</li>
 *   <li>[밖] 커밋된 결과 → {@link IapResultRenderer#render}.</li>
 * </ol>
 * 외부 호출 동안 DB 트랜잭션·커넥션을 잡지 않는다. 호출자 트랜잭션이 있으면 거부한다.
 *
 * <p>로그·예외에 JWS·계정 토큰·거래 ID 원문을 싣지 않는다. 분류·HTTP 코드·결과 상태만 남긴다.
 */
@Service
public class IapVerifyService {

    private static final Logger log = LoggerFactory.getLogger(IapVerifyService.class);

    /** JWS·purchaseToken은 ASCII라 문자 수 = 바이트 수. */
    static final int MAX_APPLE_JWS = 16 * 1024;
    static final int MAX_GOOGLE_TOKEN = 1024;
    static final String TYPE_AUTO_RENEWABLE = "Auto-Renewable Subscription";

    private final IapLedger ledger;
    private final IapResultRenderer renderer;
    private final AppleVerifiers verifiers;
    private final AppleApiClients apple;
    private final boolean appleEnabled;
    private final long budgetMs;

    public IapVerifyService(IapLedger ledger, IapResultRenderer renderer, AppleVerifiers verifiers, AppleApiClients apple,
                            @Value("${iap.verification.apple.enabled:false}") boolean appleEnabled,
                            @Value("${iap.verify.budget-ms:8000}") long budgetMs) {
        this.ledger = ledger;
        this.renderer = renderer;
        this.verifiers = verifiers;
        this.apple = apple;
        this.appleEnabled = appleEnabled;
        this.budgetMs = budgetMs;
    }

    public IapTransactionResult verify(Long owner, String body) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("IAP verify must not run inside a caller transaction");
        }
        JsonNode raw = IapJson.readTree(body);
        boolean appleProof = proof(raw, "appleJws", MAX_APPLE_JWS);
        boolean googleProof = proof(raw, "googlePurchaseToken", MAX_GOOGLE_TOKEN);
        if (appleProof == googleProof) {   // 0개·2개
            throw IapException.invalid();
        }
        if (googleProof && !visibleAscii(raw.get("googlePurchaseToken").textValue())) {
            throw IapException.invalid();
        }
        VerifyIapTransactionCommand c = IapJson.read(raw, VerifyIapTransactionCommand.class);
        String store = appleProof ? IapPurchaseFact.APPLE : IapPurchaseFact.GOOGLE;
        if (!IapStoreFlows.purchaseFlow(store)) {   // 원장에 닿지 않는다
            throw new IapException(422, IapException.IAP_STORE_NOT_SUPPORTED, false);
        }
        if (!appleEnabled || !verifiers.isActive() || !apple.isActive()) {
            throw IapException.unavailable();
        }
        return verifyApple(owner, c.appleJws());
    }

    private IapTransactionResult verifyApple(Long owner, String jws) {
        AppleFacts.Transaction submitted;
        try {
            submitted = verifiers.verifyTransaction(jws);   // 트랜잭션 밖(OCSP 포함)
        } catch (AppleException e) {
            throw failure(e, "JWS 검증");
        }
        AppleFacts.Transaction current;
        AppleFacts.SubscriptionStatuses statuses = null;
        try (IapCallBudget ignored = IapCallBudget.open(budgetMs)) {   // 호출 2개의 합 예산
            try {
                current = apple.transactionInfo(submitted.environment(), submitted.transactionId());
            } catch (AppleException e) {
                if (e.kind() == AppleException.Kind.TRANSACTION_NOT_FOUND) {
                    log.info("[IAP] verify 거래 미조회 env={} → 200 pending", submitted.environment());
                    return IapResultRenderer.pending(submitted.productId());   // 원장 무변경
                }
                throw failure(e, "거래 재조회");
            }
            if (!Objects.equals(current.transactionId(), submitted.transactionId())
                    || current.environment() != submitted.environment()) {
                // Apple이 다른 거래를 돌려줬다. 앱이 finish할 거래와 다르므로 확정하지 않는다(재시도 가능).
                log.warn("[IAP] verify 재조회 거래 불일치 → 500");
                throw IapException.providerUnavailable();
            }
            if (TYPE_AUTO_RENEWABLE.equals(current.type()) && current.originalTransactionId() != null) {
                try {
                    statuses = apple.subscriptionStatuses(current.environment(), current.originalTransactionId());
                } catch (AppleException e) {
                    // 상태 없이 거래 사실로 진행한다. 원장은 거래 만료까지만 임시 권한을 주고 계보는 다음 동기화가 채운다.
                    log.warn("[IAP] verify 구독 상태 재조회 실패 kind={} http={} → 상태 없이 진행", e.kind(), e.httpStatus());
                }
            }
        }
        IapLedgerOutcome outcome = ledger.applyApple(current, statuses, owner);   // 원장 TX
        IapTransactionResult result =
                renderer.render(outcome, IapPurchaseFact.APPLE, current.transactionId(), current.productId());   // 커밋 후
        log.info("[IAP] verify env={} status={}", current.environment(), result.status());
        return result;
    }

    /** {@link AppleException.Kind} → HTTP. TRANSACTION_NOT_FOUND는 거래 재조회 지점이 pending으로 처리한다. */
    private IapException failure(AppleException e, String step) {
        switch (e.kind()) {
            case PROOF_INVALID -> {
                log.warn("[IAP] verify {} 무효 → 422", step);
                return new IapException(422, IapException.IAP_PROOF_INVALID, false);
            }
            case NOT_CONFIGURED -> {
                log.warn("[IAP] verify {} 설정 불완전 → 503", step);
                return IapException.unavailable();
            }
            case PROVIDER_REJECTED -> {
                log.warn("[IAP] verify {} Apple 거절(설정 오류 의심) http={} → 500", step, e.httpStatus());
                return IapException.providerUnavailable();
            }
            default -> {   // PROVIDER_UNAVAILABLE, 그리고 거래 조회 밖에서 온 TRANSACTION_NOT_FOUND
                log.warn("[IAP] verify {} 일시 장애 http={} → 500", step, e.httpStatus());
                return IapException.providerUnavailable();
            }
        }
    }

    /**
     * 증빙 칸이 있으면(null 아닌 값) true. 있는데 비어 있지 않은 문자열이 아니거나 상한을 넘으면 400. 한쪽이 빈 문자열인
     * "둘 다" 요청이 조용히 다른 쪽으로 처리되지 않게 한다. 키 없음·JSON null은 false.
     */
    static boolean proof(JsonNode raw, String field, int max) {
        JsonNode v = raw.get(field);
        if (v == null || v.isNull()) {
            return false;
        }
        if (!v.isTextual() || v.textValue().isEmpty() || v.textValue().length() > max) {
            throw IapException.invalid();
        }
        return true;
    }

    /** purchaseToken은 공백·제어문자·비ASCII가 없는 문자열(0x21~0x7E)만 받는다. */
    static boolean visibleAscii(String v) {
        for (int i = 0; i < v.length(); i++) {
            char ch = v.charAt(i);
            if (ch < 0x21 || ch > 0x7e) {
                return false;
            }
        }
        return true;
    }
}
