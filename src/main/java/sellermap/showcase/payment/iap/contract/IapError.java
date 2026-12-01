package sellermap.showcase.payment.iap.contract;

/** 200 결과 안의 안전 코드. 사람이 읽는 메시지는 앱이 코드로 고른다. */
public record IapError(String code, boolean retryable) {
}
