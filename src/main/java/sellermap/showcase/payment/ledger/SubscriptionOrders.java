package sellermap.showcase.payment.ledger;

import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import sellermap.showcase.payment.entity.PaymentHistory;
import sellermap.showcase.payment.repo.PaymentHistoryRepository;
import sellermap.showcase.payment.service.RenewalIsolatedException;
import sellermap.showcase.payment.service.RenewalResult;
import sellermap.showcase.user.entity.Subscriber;
import sellermap.showcase.user.repo.SubscriberRepository;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * 갱신 원장. 주문을 만들고(reserve), 대행사에 보낼 권리를 한 실행에만 주고(claim), 확정과 거절은
 * {@link SubscriptionPostings}가 같은 잠금 규칙으로 기록한다. 모든 단계가 사용자 행을 잠근 독립 트랜잭션이라,
 * 배치가 겹쳐 돌거나 한 사용자가 실패해도 다른 사용자의 결과가 함께 되돌려지지 않는다.
 */
@Component
public class SubscriptionOrders {

    public static final long MONTHLY_PRO_PRICE = 9_900L;
    public static final String MONTHLY_PRO_PRODUCT = "monthly_pro";

    private final SubscriberRepository subscribers;
    private final PaymentOrderRepository orders;
    private final SubscriptionIntentRepository intents;
    private final PaymentHistoryRepository histories;
    private final TransactionTemplate tx;
    private final Clock clock;

    public SubscriptionOrders(SubscriberRepository subscribers, PaymentOrderRepository orders,
                              SubscriptionIntentRepository intents, PaymentHistoryRepository histories,
                              PlatformTransactionManager transactionManager, Clock clock) {
        this.subscribers = subscribers;
        this.orders = orders;
        this.intents = intents;
        this.histories = histories;
        this.tx = new TransactionTemplate(transactionManager);
        this.tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.clock = clock;
    }

    /** @param result 청구 없이 끝났으면 그 결과, 주문을 이어가야 하면 null이고 order가 있다 */
    public record RenewalReservation(PaymentOrder order, RenewalResult result) {

        static RenewalReservation done(RenewalResult result) {
            return new RenewalReservation(null, result);
        }
    }

    public RenewalReservation reserveRenewal(Long owner) {
        return transaction(() -> {
            Subscriber u = lock(owner);
            // 만료된 구독의 강등은 미결 주문과 무관하다. 돈의 결과는 주문에 남겨 두고, 해지한 사용자를 PRO로 두지 않는다.
            if (expiredPro(u) && !u.isAutoRenewalEnabled()) {
                u.removeBillingKey();
                downgrade(u);
                return RenewalReservation.done(RenewalResult.DOWNGRADED_NO_AUTORENEWAL);
            }
            // 앞선 실행이 남긴 미결 주문이 있으면 새로 만들지 않고 그 주문을 이어간다.
            List<PaymentOrder> pending = orders.findByOwnerIdAndProductAndStateIn(
                    owner, PaymentOrder.RENEWAL, PaymentOrder.UNRESOLVED);
            if (pending.size() > 1) {
                throw new IllegalStateException("unresolved renewal orders: " + pending.size());
            }
            if (!pending.isEmpty()) {
                return new RenewalReservation(pending.get(0), null);
            }
            if (!expiredPro(u)) {
                return RenewalReservation.done(RenewalResult.SKIPPED_NOT_TARGET);
            }
            // 결제 ID가 멱등 키다. 만료일이 그대로면 몇 번을 실행해도 같은 ID가 나온다.
            String payment = paymentIdOf(owner, u.getExpirationDate());
            if (histories.existsByMerchantUidAndStatus(payment, PaymentHistory.PAID)) {
                return RenewalReservation.done(RenewalResult.SKIPPED_IDEMPOTENT);
            }
            if (u.getBillingKey() == null) {
                throw new RenewalIsolatedException(RenewalIsolatedException.Reason.NO_BILLING_KEY,
                        null, null, null, null);
            }
            PaymentOrder o = orders.save(PaymentOrder.renewal(payment, owner, MONTHLY_PRO_PRICE));
            intents.save(SubscriptionIntent.renewal(o.getId(), MONTHLY_PRO_PRODUCT, u.getBillingKey(),
                    u.getExpirationDate()));
            return new RenewalReservation(o, null);
        });
    }

    public record RenewalRetryProbe(String paymentId, LocalDate dispatchedDay) {}

    /** 어제 이전에 보냈는데 결과를 모르는 주문이면, 대행사에 요청이 없었는지 확인해 볼 대상으로 돌려준다. */
    public RenewalRetryProbe renewalRetryProbe(Long owner, String payment) {
        return transaction(() -> {
            Subscriber u = subscribers.findById(owner).orElseThrow();
            PaymentOrder o = owned(owner, payment);
            SubscriptionIntent i = intent(o);
            return canProbeMissingRenewal(u, o, i) ? new RenewalRetryProbe(payment, i.getDispatchedDay()) : null;
        });
    }

    /** 대행사가 이 결제 ID를 모른다고 확인했다. 잠금 안에서 같은 주문인지 다시 보고 재시도를 허용한다. */
    public void allowMissingRenewalRetry(Long owner, RenewalRetryProbe probe) {
        transaction(() -> {
            Subscriber u = lock(owner);
            PaymentOrder o = owned(owner, probe.paymentId());
            SubscriptionIntent i = intent(o);
            if (canProbeMissingRenewal(u, o, i) && Objects.equals(i.getDispatchedDay(), probe.dispatchedDay())) {
                o.observe(PaymentOrder.RETRYABLE, "PG_PAYMENT_NOT_FOUND");
            }
            return null;
        });
    }

    private boolean canProbeMissingRenewal(Subscriber u, PaymentOrder o, SubscriptionIntent i) {
        return PaymentOrder.UNKNOWN.equals(o.getState())
                && u.isAutoRenewalEnabled()
                && Objects.equals(u.getBillingKey(), i.getBillingKey())
                && i.getDispatchedDay() != null
                && i.getDispatchedDay().isBefore(today());
    }

    /**
     * 대행사에 보낼 권리를 가져간다. 겹쳐 돈 실행 중 한 곳만 true를 받고, 나머지는 보내지 않고 조회로 확정한다.
     * 대행사가 실패를 확정한 주문(RETRYABLE)도 같은 날에는 다시 보내지 않는다.
     */
    public boolean claim(Long owner, String payment) {
        return transaction(() -> {
            Subscriber u = lock(owner);
            PaymentOrder o = owned(owner, payment);
            SubscriptionIntent i = intent(o);
            if (o.isFinalized()) {
                return false;
            }
            if (!PaymentOrder.PREPARED.equals(o.getState()) && !PaymentOrder.RETRYABLE.equals(o.getState())) {
                return false;
            }
            if (i.getDispatchedDay() != null && !i.getDispatchedDay().isBefore(today())) {
                return false;
            }
            if (!u.isAutoRenewalEnabled() || !Objects.equals(u.getBillingKey(), i.getBillingKey())) {
                return false;
            }
            i.dispatched(today());
            o.observe(PaymentOrder.UNKNOWN, null);
            return true;
        });
    }

    public PaymentOrder readOwned(Long owner, String payment) {
        return transaction(() -> owned(owner, payment));
    }

    public SubscriptionIntent snapshot(Long orderId) {
        return transaction(() -> intents.findById(orderId).orElseThrow());
    }

    static String paymentIdOf(Long owner, LocalDate expirationDate) {
        return "renewal_" + owner + "_" + expirationDate.format(DateTimeFormatter.BASIC_ISO_DATE);
    }

    // ---- SubscriptionPostings와 함께 쓰는 원장 규칙 ----

    void downgrade(Subscriber u) {
        u.downgrade();
    }

    PaymentOrder owned(Long owner, String payment) {
        return orders.findByOwnerIdAndPaymentId(owner, payment)
                .orElseThrow(() -> new IllegalStateException("payment order missing"));
    }

    SubscriptionIntent intent(PaymentOrder o) {
        return intents.findById(o.getId()).orElseThrow(() -> new IllegalStateException("intent missing"));
    }

    /** 원장 규칙의 첫 문장. 같은 사용자의 예약·청구권·확정을 한 줄로 세운다. */
    Subscriber lock(Long owner) {
        return subscribers.findByIdForUpdate(owner)
                .orElseThrow(() -> new IllegalStateException("subscriber row missing"));
    }

    LocalDate today() {
        return LocalDate.now(clock);
    }

    LocalDateTime now() {
        return LocalDateTime.now(clock);
    }

    <T> T transaction(Supplier<T> work) {
        return tx.execute(status -> work.get());
    }

    private boolean expiredPro(Subscriber u) {
        return u.getPlan() == Subscriber.Plan.PRO
                && u.getExpirationDate() != null
                && u.getExpirationDate().isBefore(today());
    }
}
