package sellermap.showcase.renewal;

/** 배치 요약을 받는 곳. 운영에서는 Slack 채널이었다. */
public interface RenewalSummarySink {

    void send(BatchRenewalSummary summary);

    void circuitBreakerTripped(int consecutiveFailures);
}
