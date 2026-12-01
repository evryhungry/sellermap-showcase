package sellermap.showcase.common.exception;

import org.springframework.http.HttpStatus;

public enum ErrorCode {

    AUTH_TOKEN_REQUIRED(HttpStatus.UNAUTHORIZED),
    INVALID_TOKEN(HttpStatus.UNAUTHORIZED),
    RESOURCE_OWNER_MISMATCH(HttpStatus.FORBIDDEN),
    AUTH_ENDPOINT_UNCLASSIFIED(HttpStatus.FORBIDDEN),
    OWNER_LOOKUP_FAILED(HttpStatus.INTERNAL_SERVER_ERROR),
    AUTH_DECLARATION_MISMATCH(HttpStatus.INTERNAL_SERVER_ERROR),
    STORE_SUBSCRIPTION_ACTIVE(HttpStatus.CONFLICT),
    STORE_SUBSCRIPTION_BILLING_RETRY(HttpStatus.CONFLICT),
    ALREADY_SUBSCRIBED(HttpStatus.CONFLICT),
    PAYMENT_ORDER_UNRESOLVED(HttpStatus.CONFLICT),
    PAYMENT_ORDER_INPUT_CONFLICT(HttpStatus.CONFLICT),
    INVALID_SUBSCRIPTION_PRODUCT(HttpStatus.BAD_REQUEST);

    private final HttpStatus status;

    ErrorCode(HttpStatus status) {
        this.status = status;
    }

    public HttpStatus status() {
        return status;
    }
}
