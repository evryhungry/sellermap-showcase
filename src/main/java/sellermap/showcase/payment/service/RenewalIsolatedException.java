package sellermap.showcase.payment.service;

/**
 * 강등하지 않는 갱신 실패. 구독은 그대로 두고 다음 배치 실행에서 다시 대상이 된다.
 * 응답의 type·status·PG 코드와 문구만 담고 연락처는 담지 않는다.
 */
public class RenewalIsolatedException extends RuntimeException {

    public enum Reason {
        /** 자동갱신이 켜져 있는데 빌링키가 없다. 청구를 시도하지 않았다. */
        NO_BILLING_KEY,
        /** PG 거절이지만 카드 사유로 확정되지 않았다(가맹점 설정 오류, 모르는 문구 등). */
        NON_CARD_PG_DECLINE,
        INVALID_REQUEST,
        BILLING_KEY_GONE,
        /** 응답을 받지 못했고, 조회해 보니 결제되지 않았다. */
        TIMEOUT_UNPAID,
        /** 응답을 받지 못했고, 조회도 실패했다. 결제 여부는 다음 실행이 조회로 확인한다. */
        TIMEOUT_PROBE_FAILED,
        INFRA
    }

    private final Reason reason;
    private final String errorType;
    private final Integer httpStatus;
    private final String pgCode;
    private final String pgMessage;

    public RenewalIsolatedException(Reason reason, String errorType, Integer httpStatus,
                                    String pgCode, String pgMessage) {
        super("renewal isolated: " + reason);
        this.reason = reason;
        this.errorType = errorType;
        this.httpStatus = httpStatus;
        this.pgCode = pgCode;
        this.pgMessage = pgMessage;
    }

    public Reason getReason() { return reason; }
    public String getErrorType() { return errorType; }
    public Integer getHttpStatus() { return httpStatus; }
    public String getPgCode() { return pgCode; }
    public String getPgMessage() { return pgMessage; }
}
