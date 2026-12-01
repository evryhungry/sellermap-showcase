package sellermap.showcase.payment.iap.apple;

/**
 * 앱이 보낸 JWS의 서명을 검증한다. 운영 구현은 Apple 라이브러리로 PRODUCTION 검증기를 먼저 쓰고, 환경 불일치일 때만
 * SANDBOX 검증기로 다시 검증한다(OCSP 포함). 네트워크 호출이 있으므로 DB 트랜잭션 밖에서 부른다.
 */
public interface AppleVerifiers {

    boolean isActive();

    /** @throws AppleException PROOF_INVALID·PROVIDER_UNAVAILABLE·NOT_CONFIGURED */
    AppleFacts.Transaction verifyTransaction(String jws);
}
