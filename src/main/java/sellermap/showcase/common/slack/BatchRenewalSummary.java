package sellermap.showcase.common.slack;

import java.util.List;

/** 배치 한 번의 결과. 사용자는 내부 ID로만 가리킨다. */
public record BatchRenewalSummary(
        List<Long> renewed,
        List<Long> downgradedNoAutoRenewal,
        List<Long> downgradedPaymentFailed,
        int skippedNotTarget,
        int skippedIdempotent,
        int failed,
        List<String> isolationLines,
        boolean circuitBreakerTripped) {
}
