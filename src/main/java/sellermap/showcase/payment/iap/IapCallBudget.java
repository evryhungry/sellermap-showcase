package sellermap.showcase.payment.iap;

/**
 * 요청 하나가 스토어 호출에 쓸 수 있는 시간의 합. 호출마다 타임아웃을 따로 주면 호출 수만큼 길어진다.
 * 같은 스레드에서 연 예산을 클라이언트가 {@link #remainingMillis}로 나눠 쓴다. try-with-resources로 닫는다.
 */
public final class IapCallBudget implements AutoCloseable {

    private static final ThreadLocal<Long> DEADLINE = new ThreadLocal<>();

    private final Long previous;

    private IapCallBudget(long milliseconds) {
        previous = DEADLINE.get();
        long deadline = System.nanoTime() + milliseconds * 1_000_000L;
        DEADLINE.set(previous == null ? deadline : Math.min(previous, deadline));   // 바깥 예산보다 길어지지 않는다
    }

    public static IapCallBudget open(long milliseconds) {
        return new IapCallBudget(milliseconds);
    }

    /** 남은 예산(ms, 최대 {@code maximum}). 열린 예산이 없으면 {@code maximum}, 소진됐으면 0. */
    public static long remainingMillis(long maximum) {
        Long deadline = DEADLINE.get();
        if (deadline == null) {
            return maximum;
        }
        long left = (deadline - System.nanoTime()) / 1_000_000L;
        return Math.max(0, Math.min(maximum, left));
    }

    @Override
    public void close() {
        if (previous == null) {
            DEADLINE.remove();
        } else {
            DEADLINE.set(previous);
        }
    }
}
