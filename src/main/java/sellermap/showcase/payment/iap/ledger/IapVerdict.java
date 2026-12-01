package sellermap.showcase.payment.iap.ledger;

/** 스토어가 확인해 준 거래가 지급 대상인지에 대한 판정. */
public record IapVerdict(Kind kind, String reasonCode) {

    public enum Kind { ELIGIBLE, DEFERRED, INELIGIBLE }

    public static final String SANDBOX_NOT_ALLOWED = "SANDBOX_NOT_ALLOWED";
    public static final String UNKNOWN_PRODUCT = "UNKNOWN_PRODUCT";

    static IapVerdict ok() {
        return new IapVerdict(Kind.ELIGIBLE, null);
    }

    static IapVerdict deferred() {
        return new IapVerdict(Kind.DEFERRED, null);
    }

    static IapVerdict ineligible(String reasonCode) {
        return new IapVerdict(Kind.INELIGIBLE, reasonCode);
    }

    public boolean eligible() {
        return kind == Kind.ELIGIBLE;
    }

    public boolean isDeferred() {
        return kind == Kind.DEFERRED;
    }
}
