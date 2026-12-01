package sellermap.showcase.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import sellermap.showcase.common.slack.BatchRenewalSummary;
import sellermap.showcase.common.slack.RenewalSummarySink;
import sellermap.showcase.payment.service.BillingGateway;

import java.time.Clock;
import java.time.ZoneId;

@Configuration
public class RenewalConfig {

    private static final Logger log = LoggerFactory.getLogger(RenewalConfig.class);

    /** 대상 조회의 "오늘", 스케줄, 재검증이 모두 같은 시간대를 쓴다. */
    @Bean
    @ConditionalOnMissingBean
    Clock clock() {
        return Clock.system(ZoneId.of("Asia/Seoul"));
    }

    @Bean
    @ConditionalOnMissingBean
    RenewalSummarySink renewalSummarySink() {
        return new RenewalSummarySink() {
            @Override
            public void send(BatchRenewalSummary summary) {
                log.info("[RenewalSummary] {}", summary);
            }

            @Override
            public void circuitBreakerTripped(int consecutiveFailures) {
                log.warn("[RenewalSummary] 서킷브레이커 발동 - 연속 격리 {}건", consecutiveFailures);
            }
        };
    }

    /** 대행사 연동이 없는 실행 환경에서는 청구하지 않고 격리한다. */
    @Bean
    @ConditionalOnMissingBean
    BillingGateway billingGateway() {
        return new BillingGateway() {
            @Override
            public ChargeResult charge(String paymentId, String billingKey, long amount) {
                return ChargeResult.failed("GATEWAY_NOT_CONFIGURED", null, null, null);
            }

            @Override
            public PaymentLookup lookup(String paymentId) {
                return PaymentLookup.NOT_FOUND;
            }
        };
    }
}
