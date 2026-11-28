package sellermap.showcase.renewal;

import java.util.Optional;

/**
 * 결제 대행사 경계. 운영에서는 PortOne V2 빌링키 결제였다.
 * paymentId가 같은 요청은 대행사가 한 번만 결제한다는 계약에 기대어 재시도한다.
 */
public interface BillingGateway {

    ChargeResult charge(String paymentId, String billingKey, long amount);

    /** 응답을 받지 못한 결제가 실제로 결제됐는지 확인한다. 결제 기록이 없으면 비어 있다. */
    Optional<ChargeResult> find(String paymentId);

    record ChargeResult(boolean paid, String errorType, Integer httpStatus, String pgCode, String pgMessage) {

        public static ChargeResult success() {
            return new ChargeResult(true, null, 200, null, null);
        }

        public static ChargeResult failed(String errorType, Integer httpStatus, String pgCode, String pgMessage) {
            return new ChargeResult(false, errorType, httpStatus, pgCode, pgMessage);
        }
    }
}
