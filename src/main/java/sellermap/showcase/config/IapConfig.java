package sellermap.showcase.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import sellermap.showcase.payment.iap.apple.AppleApiClients;
import sellermap.showcase.payment.iap.apple.AppleException;
import sellermap.showcase.payment.iap.apple.AppleFacts;
import sellermap.showcase.payment.iap.apple.AppleVerifiers;

/**
 * 예시 저장소에는 Apple 키·인증서가 없다. 기본 빈은 비활성이라 검증 요청은 503 {@code IAP_UNAVAILABLE}로 끝난다.
 * 운영에서는 Apple 라이브러리로 만든 구현이 이 자리에 온다. 테스트는 대역으로 바꾼다.
 */
@Configuration
public class IapConfig {

    @Bean
    AppleVerifiers appleVerifiers() {
        return new AppleVerifiers() {
            @Override
            public boolean isActive() {
                return false;
            }

            @Override
            public AppleFacts.Transaction verifyTransaction(String jws) {
                throw new AppleException(AppleException.Kind.NOT_CONFIGURED);
            }
        };
    }

    @Bean
    AppleApiClients appleApiClients() {
        return new AppleApiClients() {
            @Override
            public boolean isActive() {
                return false;
            }

            @Override
            public AppleFacts.Transaction transactionInfo(AppleFacts.Environment environment, String transactionId) {
                throw new AppleException(AppleException.Kind.NOT_CONFIGURED);
            }

            @Override
            public AppleFacts.SubscriptionStatuses subscriptionStatuses(AppleFacts.Environment environment,
                                                                        String originalTransactionId) {
                throw new AppleException(AppleException.Kind.NOT_CONFIGURED);
            }
        };
    }
}
