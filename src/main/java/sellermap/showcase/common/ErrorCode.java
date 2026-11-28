package sellermap.showcase.common;

import org.springframework.http.HttpStatus;

public enum ErrorCode {

    AUTH_TOKEN_REQUIRED(HttpStatus.UNAUTHORIZED),
    INVALID_TOKEN(HttpStatus.UNAUTHORIZED),
    RESOURCE_OWNER_MISMATCH(HttpStatus.FORBIDDEN),
    AUTH_ENDPOINT_UNCLASSIFIED(HttpStatus.FORBIDDEN),
    OWNER_LOOKUP_FAILED(HttpStatus.INTERNAL_SERVER_ERROR),
    AUTH_DECLARATION_MISMATCH(HttpStatus.INTERNAL_SERVER_ERROR);

    private final HttpStatus status;

    ErrorCode(HttpStatus status) {
        this.status = status;
    }

    public HttpStatus status() {
        return status;
    }
}
