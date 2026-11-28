package sellermap.showcase.renewal;

import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import sellermap.showcase.common.Subscriber;
import sellermap.showcase.common.SubscriberRepository;

import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.function.Supplier;

/**
 * 갱신 원장. 모든 단계가 사용자 행을 잠근 독립 트랜잭션이라, 배치가 겹쳐 돌거나 한 사용자가 실패해도
 * 다른 사용자의 결과가 함께 되돌려지지 않는다.
 */
@Component
public class SubscriptionOrders {

    public static final long MONTHLY_PRO_PRICE = 9_900L;

    private final SubscriberRepository subscribers;
    private final PaymentHistoryRepository histories;
    private final TransactionTemplate tx;
    private final Clock clock;

    public SubscriptionOrders(SubscriberRepository subscribers, PaymentHistoryRepository histories,
                              PlatformTransactionManager transactionManager, Clock clock) {
        this.subscribers = subscribers;
        this.histories = histories;
        this.tx = new TransactionTemplate(transactionManager);
        this.tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.clock = clock;
    }

    /**
     * @param result 청구 없이 끝났으면 그 결과, 청구를 이어가야 하면 null
     * @param resumed 앞선 실행이 남긴 미결 주문이면 true. 청구 전에 결제 여부부터 조회해야 한다
     */
    public record RenewalReservation(RenewalResult result, String paymentId, String billingKey, long amount,
                                     boolean resumed) {

        static RenewalReservation done(RenewalResult result) {
            return new RenewalReservation(result, null, null, 0L, false);
        }
    }

    public RenewalReservation reserveRenewal(Long owner) {
        return transaction(() -> {
            Subscriber u = lock(owner);
            if (!expiredPro(u)) {
                return RenewalReservation.done(RenewalResult.SKIPPED_NOT_TARGET);
            }
            if (!u.isAutoRenewalEnabled()) {
                u.removeBillingKey();
                u.downgrade();
                return RenewalReservation.done(RenewalResult.DOWNGRADED_NO_AUTORENEWAL);
            }
            // 결제 ID가 멱등 키다. 만료일이 그대로면 몇 번을 실행해도 같은 ID가 나온다.
            String payment = paymentIdOf(owner, u.getExpirationDate());
            PaymentHistory existing = histories.findByMerchantUid(payment).orElse(null);
            if (existing != null && PaymentHistory.PAID.equals(existing.getStatus())) {
                return RenewalReservation.done(RenewalResult.SKIPPED_IDEMPOTENT);
            }
            if (u.getBillingKey() == null) {
                throw new RenewalIsolatedException(RenewalIsolatedException.Reason.NO_BILLING_KEY,
                        null, null, null, null);
            }
            if (existing == null) {
                histories.save(PaymentHistory.prepared(payment, owner, MONTHLY_PRO_PRICE));
            }
            return new RenewalReservation(null, payment, u.getBillingKey(), MONTHLY_PRO_PRICE, existing != null);
        });
    }

    /** 결제가 확인된 주문을 확정한다. 이미 확정된 주문이면 기간을 다시 늘리지 않는다. */
    public RenewalResult finalizePaid(Long owner, String paymentId) {
        return transaction(() -> {
            Subscriber u = lock(owner);
            PaymentHistory order = histories.findByMerchantUid(paymentId).orElseThrow();
            if (PaymentHistory.PAID.equals(order.getStatus())) {
                return RenewalResult.SKIPPED_IDEMPOTENT;
            }
            order.markPaid();
            u.extendTo(today().plusMonths(1));
            return RenewalResult.RENEWED;
        });
    }

    /** 카드 사유가 확정된 거절. 구독은 내리되 빌링키는 남겨 사용자가 카드를 고치면 다시 결제할 수 있게 한다. */
    public RenewalResult downgradeForCardDecline(Long owner, String paymentId, String pgMessage) {
        return transaction(() -> {
            Subscriber u = lock(owner);
            PaymentHistory order = histories.findByMerchantUid(paymentId).orElseThrow();
            if (PaymentHistory.PAID.equals(order.getStatus())) {
                return RenewalResult.SKIPPED_IDEMPOTENT;
            }
            order.markFailed(pgMessage);
            u.downgrade();
            return RenewalResult.DOWNGRADED_PAYMENT_FAILED;
        });
    }

    static String paymentIdOf(Long owner, LocalDate expirationDate) {
        return "renewal_" + owner + "_" + expirationDate.format(DateTimeFormatter.BASIC_ISO_DATE);
    }

    private boolean expiredPro(Subscriber u) {
        return u.getPlan() == Subscriber.Plan.PRO
                && u.getExpirationDate() != null
                && u.getExpirationDate().isBefore(today());
    }

    private LocalDate today() {
        return LocalDate.now(clock);
    }

    private Subscriber lock(Long owner) {
        return subscribers.findByIdForUpdate(owner)
                .orElseThrow(() -> new IllegalStateException("subscriber row missing"));
    }

    private <T> T transaction(Supplier<T> work) {
        return tx.execute(status -> work.get());
    }
}
