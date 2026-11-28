package sellermap.showcase.renewal;

import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/** paymentId가 같으면 한 번만 결제하는 대행사 대역. 실제 결제 횟수와 호출 횟수를 따로 센다. */
class FakeBillingGateway implements BillingGateway {

    private final Set<String> paid = ConcurrentHashMap.newKeySet();
    private final AtomicInteger captures = new AtomicInteger();
    private final AtomicInteger chargeCalls = new AtomicInteger();
    private volatile Supplier<ChargeResult> next = ChargeResult::success;
    private volatile boolean loseResponse;

    void reset() {
        paid.clear();
        captures.set(0);
        chargeCalls.set(0);
        next = ChargeResult::success;
        loseResponse = false;
    }

    void respondWith(ChargeResult result) {
        this.next = () -> result;
    }

    /** 결제는 되지만 응답이 돌아오지 않는 상황. */
    void loseNextResponses(boolean lose) {
        this.loseResponse = lose;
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
        ChargeResult result = next.get();
        if (result.paid() && paid.add(paymentId)) {
            captures.incrementAndGet();
        }
        if (loseResponse) {
            throw new IllegalStateException("read timed out");
        }
        return result;
    }

    @Override
    public Optional<ChargeResult> find(String paymentId) {
        return paid.contains(paymentId) ? Optional.of(ChargeResult.success()) : Optional.empty();
    }
}
