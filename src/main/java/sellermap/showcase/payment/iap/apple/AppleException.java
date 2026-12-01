package sellermap.showcase.payment.iap.apple;

/** Apple 검증·조회 실패를 원인별로 나눈다. 메시지에 JWS·거래 ID를 싣지 않는다. */
public class AppleException extends RuntimeException {

    public enum Kind {
        /** 서명·체인·번들이 맞지 않는다. 다시 보내도 같다. */
        PROOF_INVALID,
        /** Apple이 거래를 아직 모른다. 잠시 뒤 다시 확인할 수 있다. */
        TRANSACTION_NOT_FOUND,
        /** 시간 초과·5xx·OCSP 실패 같은 일시 장애. */
        PROVIDER_UNAVAILABLE,
        /** 401·403 같은 거절. 우리 설정 오류를 의심한다. */
        PROVIDER_REJECTED,
        /** 키·번들 설정이 비어 있다. */
        NOT_CONFIGURED
    }

    private final Kind kind;
    private final Integer httpStatus;

    public AppleException(Kind kind, Integer httpStatus) {
        super("Apple " + kind + (httpStatus == null ? "" : " http=" + httpStatus));
        this.kind = kind;
        this.httpStatus = httpStatus;
    }

    public AppleException(Kind kind) {
        this(kind, null);
    }

    public Kind kind() {
        return kind;
    }

    public Integer httpStatus() {
        return httpStatus;
    }
}
