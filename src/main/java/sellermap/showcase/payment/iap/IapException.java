package sellermap.showcase.payment.iap;

/** IAP HTTP 오류. 본문은 {@code {code, retryable}}이다. 앱은 retryable일 때만 같은 증빙으로 다시 보낸다. */
public class IapException extends RuntimeException {

    public static final String INVALID_REQUEST = "INVALID_REQUEST";
    public static final String AUTH_REQUIRED = "AUTH_REQUIRED";
    public static final String IAP_PROOF_INVALID = "IAP_PROOF_INVALID";
    public static final String IAP_STORE_NOT_SUPPORTED = "IAP_STORE_NOT_SUPPORTED";
    public static final String IAP_PROVIDER_UNAVAILABLE = "IAP_PROVIDER_UNAVAILABLE";
    public static final String IAP_UNAVAILABLE = "IAP_UNAVAILABLE";

    private final int status;
    private final String code;
    private final boolean retryable;

    public IapException(int status, String code, boolean retryable) {
        super(code);
        this.status = status;
        this.code = code;
        this.retryable = retryable;
    }

    public int status() {
        return status;
    }

    public String code() {
        return code;
    }

    public boolean retryable() {
        return retryable;
    }

    public static IapException invalid() {
        return new IapException(400, INVALID_REQUEST, false);
    }

    public static IapException unavailable() {
        return new IapException(503, IAP_UNAVAILABLE, true);
    }

    public static IapException authRequired() {
        return new IapException(401, AUTH_REQUIRED, false);
    }

    public static IapException providerUnavailable() {
        return new IapException(500, IAP_PROVIDER_UNAVAILABLE, true);
    }
}
