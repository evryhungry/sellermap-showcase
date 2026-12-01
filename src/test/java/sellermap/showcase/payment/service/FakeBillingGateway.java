package sellermap.showcase.payment.service;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/** paymentId가 같으면 한 번만 결제하는 대행사 대역. 실제 결제 횟수와 호출 횟수를 따로 센다. */
class FakeBillingGateway implements BillingGateway {

    private final Set<String> paid = ConcurrentHashMap.newKeySet();
    private final Set<String> failed = ConcurrentHashMap.newKeySet();
    private final AtomicInteger captures = new AtomicInteger();
    private final AtomicInteger chargeCalls = new AtomicInteger();
    private volatile Supplier<ChargeResult> next = ChargeResult::success;
    private volatile boolean unreachable;
    private volatile boolean dropRequests;

    void reset() {
        paid.clear();
        failed.clear();
        captures.set(0);
        chargeCalls.set(0);
        next = ChargeResult::success;
        unreachable = false;
        dropRequests = false;
    }

    void respondWith(ChargeResult result) {
        this.next = () -> result;
    }

    /** 결제는 되지만 응답이 돌아오지 않고, 조회도 닿지 않는 상황. */
    void becomeUnreachableAfterCharging(boolean on) {
        this.unreachable = on;
    }

    /** 요청이 대행사에 닿기 전에 끊기는 상황. 결제는 일어나지 않는다. */
    void dropChargeRequests(boolean on) {
        this.dropRequests = on;
    }

    int captures() {
        return captures.get();
    }

    int chargeCalls() {
        return chargeCalls.get();
    }

    @Override
    public ChargeResult charge(String paymentId, String billingKey, long amount) {
        chargeCalls.incrementAndGet();
        if (dropRequests) {
            throw new IllegalStateException("connect timed out");
        }
        ChargeResult result = next.get();
        if (result.paid() && paid.add(paymentId)) {
            captures.incrementAndGet();
        }
        if (!result.paid()) {
            failed.add(paymentId);
        }
        if (unreachable) {
            throw new IllegalStateException("read timed out");
        }
        return result;
    }

    @Override
    public PaymentLookup lookup(String paymentId) {
        if (unreachable) {
            throw new IllegalStateException("lookup timed out");
        }
        if (paid.contains(paymentId)) {
            return PaymentLookup.PAID;
        }
        return failed.contains(paymentId) ? PaymentLookup.FAILED : PaymentLookup.NOT_FOUND;
    }
}
