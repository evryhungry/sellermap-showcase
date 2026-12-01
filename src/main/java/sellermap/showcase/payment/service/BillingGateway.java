package sellermap.showcase.payment.service;

/**
 * 결제 대행사 경계. 운영에서는 PortOne V2 빌링키 결제였다.
 * paymentId가 같은 요청은 대행사가 한 번만 결제한다는 계약에 기대어 재시도한다.
 */
public interface BillingGateway {

    /** 청구 응답. 성공 응답이어도 그대로 믿지 않고, 확정은 {@link #lookup} 결과로만 한다. */
    ChargeResult charge(String paymentId, String billingKey, long amount);

    /** 대행사에 남은 결제 상태를 조회한다. 대행사에 닿지 못하면 예외를 던진다. */
    PaymentLookup lookup(String paymentId);

    enum PaymentLookup {
        PAID,
        /** 대행사가 실패를 확정했다. */
        FAILED,
        /** 이 결제 ID로 들어온 요청이 없다. */
        NOT_FOUND
    }

    record ChargeResult(boolean paid, String errorType, Integer httpStatus, String pgCode, String pgMessage) {

        public static ChargeResult success() {
            return new ChargeResult(true, null, 200, null, null);
        }

        public static ChargeResult failed(String errorType, Integer httpStatus, String pgCode, String pgMessage) {
            return new ChargeResult(false, errorType, httpStatus, pgCode, pgMessage);
        }
    }
}
