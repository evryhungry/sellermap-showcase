package sellermap.showcase.iap;

public enum IapLedgerOutcome {
    /** 이번 호출이 지급했다. */
    GRANTED,
    /** 같은 거래가 이미 지급돼 있다. 다시 지급하지 않았다. */
    ALREADY_GRANTED,
    PENDING,
    REJECTED,
    REVOKED,
    /** 다른 사용자에게 귀속된 거래. 상대의 존재를 드러내지 않도록 이유를 덧붙이지 않는다. */
    ACCOUNT_MISMATCH
}
