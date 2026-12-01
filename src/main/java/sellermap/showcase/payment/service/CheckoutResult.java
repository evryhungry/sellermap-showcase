package sellermap.showcase.payment.service;

import java.time.LocalDate;

/**
 * 웹 첫 구독 결제의 결과. 결과를 아직 모르면 PENDING이고, 같은 요청을 다시 보내면 같은 주문으로 확정을 이어간다.
 *
 * @param nextBillingDate 확정됐을 때만 값이 있다
 */
public record CheckoutResult(Status status, String paymentId, LocalDate nextBillingDate) {

    public enum Status {
        PAID,
        /** 카드 사유로 거절됐다. */
        DECLINED,
        /** 청구 결과를 아직 모른다. 같은 요청을 다시 보내면 조회로 확정한다. */
        PENDING,
        /** 청구하지 않고 닫혔다. */
        CANCELLED
    }
}
