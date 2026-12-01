package sellermap.showcase.payment.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.concurrent.atomic.AtomicReference;

/** 다음 날 배치 실행을 재현하려고 날짜를 옮길 수 있는 시계. */
class MovableClock extends Clock {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");

    private final AtomicReference<Instant> now = new AtomicReference<>(Instant.now());

    void reset() {
        now.set(Instant.now());
    }

    void advanceDays(int days) {
        now.updateAndGet(i -> i.plus(Duration.ofDays(days)));
    }

    @Override
    public ZoneId getZone() {
        return KST;
    }

    @Override
    public Clock withZone(ZoneId zone) {
        return Clock.fixed(now.get(), zone);
    }

    @Override
    public Instant instant() {
        return now.get();
    }
}
