package sellermap.showcase.payment.ledger;

import org.springframework.stereotype.Component;
import sellermap.showcase.common.exception.ApiException;
import sellermap.showcase.common.exception.ErrorCode;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import sellermap.showcase.payment.entity.PaymentHistory;
import sellermap.showcase.payment.repo.PaymentHistoryRepository;
import sellermap.showcase.payment.iap.web.StoreSubscriptionGuard;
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
import java.util.Optional;
import java.util.UUID;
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
    final StoreSubscriptionGuard storeGuard;

    public SubscriptionOrders(SubscriberRepository subscribers, PaymentOrderRepository orders,
                              SubscriptionIntentRepository intents, PaymentHistoryRepository histories,
                              PlatformTransactionManager transactionManager, Clock clock,
                              StoreSubscriptionGuard storeGuard) {
        this.storeGuard = storeGuard;
        this.subscribers = subscribers;
        this.orders = orders;
        this.intents = intents;
        this.histories = histories;
        this.tx = new TransactionTemplate(transactionManager);
        this.tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.clock = clock;
    }

    /**
     * @param result 청구 없이 끝났으면 그 결과, 주문을 이어가야 하면 null이고 order가 있다
     * @param storeManaged 구독 칸이 스토어 구독의 투영이다. 호출자는 이 주문을 청구하지 않고 조회로 확정하거나 닫기만 한다
     */
    public record RenewalReservation(PaymentOrder order, RenewalResult result, boolean storeManaged) {

        RenewalReservation(PaymentOrder order, RenewalResult result) {
            this(order, result, false);
        }

        static RenewalReservation done(RenewalResult result) {
            return new RenewalReservation(null, result);
        }
    }

    public RenewalReservation reserveRenewal(Long owner) {
        return transaction(() -> {
            Subscriber u = lock(owner);
            // 대상 조회와 이 잠금 사이에 스토어 구독이 칸을 가져갔을 수 있다. 스토어 구독자는 PortOne으로 청구·강등·격리하지 않는다.
            if (storeGuard.storeManaged(owner)) {
                return storeManagedRenewal(owner);
            }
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
            // 웹 첫 결제가 아직 결과를 기다리는 중이면 갱신 주문을 따로 만들지 않는다. 그 주문이 끝난 뒤 다음 실행이 본다.
            if (orders.existsByOwnerIdAndProductAndStateIn(owner, PaymentOrder.SUBSCRIPTION, PaymentOrder.UNRESOLVED)) {
                throw new RenewalIsolatedException(RenewalIsolatedException.Reason.INFRA, null, null, null, null);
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

    /** 스토어 구독자의 미결 갱신 주문. 보낸 적 없는 주문은 닫고, 보낸 주문은 조회로 확정하도록 돌려준다. */
    private RenewalReservation storeManagedRenewal(Long owner) {
        List<PaymentOrder> pending = orders.findByOwnerIdAndProductAndStateIn(
                owner, PaymentOrder.RENEWAL, PaymentOrder.UNRESOLVED);
        if (pending.size() > 1) {
            throw new IllegalStateException("unresolved renewal orders: " + pending.size());
        }
        if (pending.isEmpty()) {
            return RenewalReservation.done(RenewalResult.SKIPPED_NOT_TARGET);
        }
        PaymentOrder o = pending.get(0);
        SubscriptionIntent i = intent(o);
        if (i.getDispatchedDay() == null) {
            closeStoreManaged(o, i, "STORE_MANAGED_NOT_CHARGED");
            return RenewalReservation.done(RenewalResult.SKIPPED_NOT_TARGET);
        }
        return new RenewalReservation(o, null, true);
    }

    /**
     * 조회 뒤에도 확정되지 않은 스토어 구독자의 갱신 주문을 닫는다. 대행사가 실패를 확정했거나(RETRYABLE), 어제 이전에 보냈는데
     * 대행사가 모른다고 확인된 주문만 닫는다. 여전히 결과를 모르면 다음 실행에 맡긴다. 구독 칸과 빌링키는 건드리지 않는다.
     */
    public boolean closeStoreManagedRenewal(Long owner, String payment, boolean confirmedMissing) {
        return transaction(() -> {
            lock(owner);
            if (!storeGuard.storeManaged(owner)) {
                return false;
            }
            PaymentOrder o = owned(owner, payment);
            if (!PaymentOrder.UNRESOLVED.contains(o.getState())) {
                return false;
            }
            SubscriptionIntent i = intent(o);
            boolean failed = PaymentOrder.RETRYABLE.equals(o.getState());
            boolean missing = confirmedMissing && PaymentOrder.UNKNOWN.equals(o.getState())
                    && i.getDispatchedDay() != null && i.getDispatchedDay().isBefore(today());
            if (!failed && !missing) {
                return false;
            }
            closeStoreManaged(o, i, failed ? "STORE_MANAGED_PG_FAILED" : "STORE_MANAGED_PG_NOT_FOUND");
            return true;
        });
    }

    private void closeStoreManaged(PaymentOrder o, SubscriptionIntent i, String code) {
        i.cancel();
        o.observe(PaymentOrder.CANCELLED, code);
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
        ErrorCode[] blocked = {null};
        boolean claimed = transaction(() -> {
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
            if (PaymentOrder.SUBSCRIPTION.equals(o.getProduct())) {
                // 웹 첫 결제의 대행사 호출 직전 마지막 확인. 주문을 만든 뒤에 스토어 구독이 생겼으면 청구하지 않고 주문을 닫는다.
                // 닫은 결과는 남기고(커밋), 호출자에게는 차단 사유를 돌려준다.
                Optional<ErrorCode> block = storeBlock(owner);
                if (block.isPresent()) {
                    closeForStore(o, i);
                    blocked[0] = block.get();
                    return false;
                }
                if (i.getBillingKey() == null) {
                    throw new ApiException(ErrorCode.PAYMENT_ORDER_UNRESOLVED);
                }
            } else {
                // 갱신의 대행사 호출 직전 마지막 확인. 예약 뒤에 스토어 구독이 칸을 가져갔으면 청구하지 않고 닫는다.
                // 아직 보내지 않았거나(PREPARED) 대행사가 실패를 확정한(RETRYABLE) 주문이라 닫아도 돈이 오간 적이 없다.
                if (storeGuard.storeManaged(owner)) {
                    closeStoreManaged(o, i, PaymentOrder.RETRYABLE.equals(o.getState())
                            ? "STORE_MANAGED_PG_FAILED" : "STORE_MANAGED_NOT_CHARGED");
                    return false;
                }
                if (!u.isAutoRenewalEnabled() || !Objects.equals(u.getBillingKey(), i.getBillingKey())) {
                    return false;
                }
            }
            i.dispatched(today());
            o.observe(PaymentOrder.UNKNOWN, null);
            return true;
        });
        if (blocked[0] != null) {
            throw new StoreSubscriptionBlocked(blocked[0]);
        }
        return claimed;
    }

    // ---- 웹 첫 구독 ----

    /**
     * 웹 첫 구독 주문을 만들거나, 결과를 기다리는 같은 주문을 이어간다. 사용자 행을 잠근 채로 스토어 구독과 웹 구독을 확인한다.
     * 이어가는 주문도 스토어 구독 확인을 건너뛰지 않는다. 주문이 스토어 구독보다 먼저 만들어졌을 수 있기 때문이다.
     */
    public PaymentOrder first(Long owner, String product) {
        try {
            return transaction(() -> firstAdmitted(lock(owner), product));
        } catch (ClosedForStore closed) {
            // 주문 생성 트랜잭션은 통째로 되돌리고, 주문 닫기만 새 트랜잭션에서 잠금 아래 다시 확인해 한다.
            ErrorCode code = transaction(() -> closeBlockedFirst(closed.owner, closed.payment).orElse(closed.code));
            throw new StoreSubscriptionBlocked(code);
        }
    }

    private PaymentOrder firstAdmitted(Subscriber u, String product) {
        Long owner = u.getId();
        List<PaymentOrder> pending = orders.findByOwnerIdAndProductInAndStateIn(
                owner, List.of(PaymentOrder.SUBSCRIPTION, PaymentOrder.RENEWAL), PaymentOrder.UNRESOLVED);
        if (pending.size() > 1) {
            throw new ApiException(ErrorCode.PAYMENT_ORDER_UNRESOLVED);
        }
        if (!pending.isEmpty()) {
            PaymentOrder o = pending.get(0);
            if (!PaymentOrder.SUBSCRIPTION.equals(o.getProduct())) {
                throw new ApiException(ErrorCode.PAYMENT_ORDER_UNRESOLVED);
            }
            SubscriptionIntent i = intent(o);
            Optional<ErrorCode> block = storeBlock(owner);
            if (block.isPresent() && closableForStore(o, i)) {
                throw new ClosedForStore(block.get(), owner, o.getPaymentId());
            }
            if (!Objects.equals(i.getProductId(), product)) {
                throw new ApiException(ErrorCode.PAYMENT_ORDER_UNRESOLVED);
            }
            return o;
        }
        requireNoActiveSubscription(u);
        long amount = quote(product);
        PaymentOrder o = orders.save(PaymentOrder.subscription("sub_" + UUID.randomUUID(), owner, amount));
        intents.save(SubscriptionIntent.first(o.getId(), product, u.getBillingKey()));
        return o;
    }

    /** 사용자가 등록한 카드의 빌링키를 주문에 묶는다. 이미 다른 키가 묶였으면 거절한다. */
    public void bind(Long owner, String payment, String billingKey) {
        transaction(() -> {
            lock(owner);
            SubscriptionIntent i = intent(owned(owner, payment));
            if (i.getBillingKey() != null) {
                if (!i.getBillingKey().equals(billingKey)) {
                    throw new ApiException(ErrorCode.PAYMENT_ORDER_INPUT_CONFLICT);
                }
                return null;
            }
            i.bind(billingKey);
            return null;
        });
    }

    /** 스토어 구독이 막는 기존 첫 주문을 닫는다(별도 트랜잭션). 현재 차단 사유를 돌려준다. */
    private Optional<ErrorCode> closeBlockedFirst(Long owner, String payment) {
        lock(owner);
        PaymentOrder o = owned(owner, payment);
        Optional<ErrorCode> block = storeBlock(owner);
        if (block.isPresent() && !o.isFinalized()) {
            closeForStore(o, intent(o));
        }
        return block;
    }

    /**
     * 스토어 구독이 막는 첫 주문을 닫는다. 돈이 오갈 수 없었던 주문(보낸 적 없음)이나 대행사가 실패를 확정한 주문(RETRYABLE)만 닫는다.
     * 이미 청구됐을 수 있는 주문은 조회로 확정하는 길에 남긴다. 늦게 승인되면 양쪽 원장을 두고 권한은 합집합, 이중 청구 경보를 남긴다.
     */
    private boolean closeForStore(PaymentOrder o, SubscriptionIntent i) {
        if (!closableForStore(o, i)) {
            return false;
        }
        i.cancel();
        o.observe(PaymentOrder.CANCELLED, "STORE_SUBSCRIPTION");
        return true;
    }

    private static boolean closableForStore(PaymentOrder o, SubscriptionIntent i) {
        if (!PaymentOrder.SUBSCRIPTION.equals(o.getProduct())) {
            return false;
        }
        boolean neverDispatched = PaymentOrder.PREPARED.equals(o.getState()) && i.getDispatchedDay() == null;
        return neverDispatched || PaymentOrder.RETRYABLE.equals(o.getState());
    }

    private Optional<ErrorCode> storeBlock(Long owner) {
        return storeGuard.webStartBlock(owner);
    }

    /** 스토어 구독이 웹 구독 시작을 막고, 웹 구독이 기간 안이면 새로 시작하지 않는다. 같은 사용자 행 잠금 안에서 본다. */
    private void requireNoActiveSubscription(Subscriber u) {
        Optional<ErrorCode> block = storeBlock(u.getId());
        if (block.isPresent()) {
            throw new StoreSubscriptionBlocked(block.get());
        }
        if (u.getPlan() == Subscriber.Plan.PRO && u.getExpirationDate() != null
                && !u.getExpirationDate().isBefore(today())) {
            throw new AlreadySubscribed();
        }
    }

    /** 정가만 받는다. 금액은 서버가 정하고, 클라이언트가 보낸 금액은 쓰지 않는다. */
    private static long quote(String product) {
        if (!MONTHLY_PRO_PRODUCT.equals(product)) {
            throw new ApiException(ErrorCode.INVALID_SUBSCRIPTION_PRODUCT);
        }
        return MONTHLY_PRO_PRICE;
    }

    public static class AlreadySubscribed extends ApiException {

        public AlreadySubscribed() {
            super(ErrorCode.ALREADY_SUBSCRIBED);
        }

        AlreadySubscribed(ErrorCode code) {
            super(code);
        }
    }

    /** 스토어 구독이 웹 구독 시작을 막는다. 409와 함께 차단 사유를 그대로 돌려준다. */
    public static class StoreSubscriptionBlocked extends AlreadySubscribed {

        StoreSubscriptionBlocked(ErrorCode code) {
            super(code);
        }
    }

    /** 내부 신호: 이어가려던 첫 주문을 스토어 구독이 막아 닫아야 한다. 주문 생성 트랜잭션은 되돌린다. */
    private static final class ClosedForStore extends RuntimeException {
        final ErrorCode code;
        final Long owner;
        final String payment;

        ClosedForStore(ErrorCode code, Long owner, String payment) {
            super(null, null, false, false);
            this.code = code;
            this.owner = owner;
            this.payment = payment;
        }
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

    /** 웹 강등. 스토어 구독 권한이 남아 있으면 그 권한이 칸을 이어받는다(기간을 더하지 않는다). */
    void downgrade(Subscriber u) {
        u.downgrade();
        storeGuard.afterWebDowngrade(u);
    }

    /** 이미 닫힌 스토어 구독자 주문인지. 청구권을 못 받은 이유를 가른다. */
    public static boolean closedStoreManaged(PaymentOrder o) {
        return PaymentOrder.CANCELLED.equals(o.getState())
                && o.getVerificationCode() != null && o.getVerificationCode().startsWith("STORE_MANAGED");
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
