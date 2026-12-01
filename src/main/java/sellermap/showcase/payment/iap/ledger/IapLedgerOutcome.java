package sellermap.showcase.payment.iap.ledger;

public enum IapLedgerOutcome {
    /** 이번 호출이 지급했다. */
    GRANTED,
    /** 같은 거래가 이미 지급돼 있다. 다시 지급하지 않았다. */
    ALREADY_GRANTED,
    PENDING,
    REJECTED,
    REVOKED,
    /** 누구의 거래인지 정하지 못했다. 거래 행만 남기고 아무에게도 지급하지 않는다. */
    QUARANTINED,
    /** 요청자의 거래가 아니다. 상대의 존재를 드러내지 않도록 이유를 덧붙이지 않는다. */
    ACCOUNT_MISMATCH
}
