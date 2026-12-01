package sellermap.showcase.config.batch;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import sellermap.showcase.common.slack.BatchRenewalSummary;
import sellermap.showcase.common.slack.RenewalSummarySink;
import sellermap.showcase.payment.service.RenewalIsolatedException;
import sellermap.showcase.payment.service.RenewalOutcome;
import sellermap.showcase.payment.service.SubscriptionRenewalService;
import sellermap.showcase.user.entity.Subscriber;
import sellermap.showcase.user.repo.SubscriberRepository;

import java.time.Clock;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 정기결제 갱신 배치. 만료가 지난 Pro 구독자를 id 순으로 읽어 한 명씩 갱신한다.
 *
 * <p>한 사용자의 예외는 그 사용자만 격리하고 나머지는 계속 처리한다. 격리가 연속으로
 * {@link #CONSECUTIVE_INFRA_FAILURE_THRESHOLD}건 쌓이면 대행사 장애나 설정 오류로 보고 배치를 멈춘다.
 * 정상 반환이 한 건이라도 나오면(강등 포함) 카운터는 0으로 돌아간다.
 *
 * <p>다음 격리는 카운터를 올리지도 리셋하지도 않는다.
 * <ul>
 *   <li>빌링키 없음: 대행사를 부르기 전에 격리되므로 시스템 장애의 신호가 아니다.</li>
 *   <li>만료 후 {@link #FIRST_ATTEMPT_MAX_ELAPSED_DAYS}일을 넘긴 반복 격리: 격리된 사용자는 매일 다시
 *       대상이 된다. 이들을 세면 id 앞쪽에 몰린 영구 격리 사용자 때문에 매일 같은 자리에서 멈춰
 *       뒤 사용자가 영영 처리되지 않는다.</li>
 * </ul>
 */
@Component
public class SubscriptionRenewalBatch {

    private static final Logger log = LoggerFactory.getLogger(SubscriptionRenewalBatch.class);

    static final int PAGE_SIZE = 100;
    static final int CONSECUTIVE_INFRA_FAILURE_THRESHOLD = 5;
    static final long FIRST_ATTEMPT_MAX_ELAPSED_DAYS = 1;

    private static final Set<RenewalIsolatedException.Reason> BREAKER_NEUTRAL_REASONS =
            Set.of(RenewalIsolatedException.Reason.NO_BILLING_KEY);

    private final SubscriberRepository subscribers;
    private final SubscriptionRenewalService renewalService;
    private final RenewalSummarySink summarySink;
    private final Clock clock;

    public SubscriptionRenewalBatch(SubscriberRepository subscribers, SubscriptionRenewalService renewalService,
                                    RenewalSummarySink summarySink, Clock clock) {
        this.subscribers = subscribers;
        this.renewalService = renewalService;
        this.summarySink = summarySink;
        this.clock = clock;
    }

    @Scheduled(cron = "0 0 9 * * *", zone = "Asia/Seoul")
    public void scheduled() {
        try {
            run(LocalDate.now(clock));
        } catch (Exception e) {
            log.error("[SubscriptionRenewalBatch] 배치 실행 실패 exceptionClass={}", e.getClass().getSimpleName());
        }
    }

    public BatchRenewalSummary run(LocalDate today) {
        List<Long> renewed = new ArrayList<>();
        List<Long> noAutoRenewal = new ArrayList<>();
        List<Long> paymentFailed = new ArrayList<>();
        List<String> isolationLines = new ArrayList<>();
        int skippedNotTarget = 0;
        int skippedIdempotent = 0;
        int failed = 0;
        boolean circuitBreakerTripped = false;
        int consecutiveInfraFailures = 0;
        long lastId = 0L;

        try {
            List<Subscriber> targets;
            do {
                targets = subscribers.findRenewalTargets(Subscriber.Plan.PRO, today, lastId, PageRequest.of(0, PAGE_SIZE));
                for (Subscriber user : targets) {
                    Long userId = user.getId();
                    // 커서는 결과와 무관하게 먼저 옮긴다. 예외가 난 사용자를 같은 실행에서 다시 읽지 않는다.
                    lastId = userId;
                    try {
                        RenewalOutcome outcome = renewalService.renewSubscriptionWithOutcome(userId);
                        switch (outcome.result()) {
                            case RENEWED -> renewed.add(userId);
                            case DOWNGRADED_NO_AUTORENEWAL -> noAutoRenewal.add(userId);
                            case DOWNGRADED_PAYMENT_FAILED -> paymentFailed.add(userId);
                            case SKIPPED_NOT_TARGET -> skippedNotTarget++;
                            case SKIPPED_IDEMPOTENT -> skippedIdempotent++;
                        }
                        consecutiveInfraFailures = 0;
                    } catch (Exception e) {
                        failed++;
                        String isolationDetail = null;
                        boolean breakerNeutral = false;
                        if (e instanceof RenewalIsolatedException isolated) {
                            isolationDetail = formatIsolationDetail(userId, isolated, user, today);
                            isolationLines.add(isolationDetail);
                            Long elapsedDays = elapsedDays(user, today);
                            breakerNeutral = BREAKER_NEUTRAL_REASONS.contains(isolated.getReason())
                                    || (elapsedDays != null && elapsedDays > FIRST_ATTEMPT_MAX_ELAPSED_DAYS);
                        }
                        if (!breakerNeutral) {
                            consecutiveInfraFailures++;
                        }
                        log.error("[SubscriptionRenewalBatch] 갱신 실패(격리) userId={} 연속={} 서킷 중립={} 상세={} exceptionClass={}",
                                userId, consecutiveInfraFailures, breakerNeutral, isolationDetail,
                                e.getClass().getSimpleName());

                        if (!breakerNeutral && consecutiveInfraFailures >= CONSECUTIVE_INFRA_FAILURE_THRESHOLD) {
                            circuitBreakerTripped = true;
                            notifyBreaker(consecutiveInfraFailures);
                            throw new IllegalStateException(
                                    "연속 갱신 실패(격리) " + consecutiveInfraFailures + "건, 배치 중단");
                        }
                    }
                }
            } while (targets.size() == PAGE_SIZE);

            return summaryOf(renewed, noAutoRenewal, paymentFailed, skippedNotTarget, skippedIdempotent, failed,
                    isolationLines, false);
        } finally {
            // 정상 종료와 중단 모두 요약을 한 번 남긴다. 요약 전송이 실패해도 배치 결과는 바뀌지 않는다.
            try {
                summarySink.send(summaryOf(renewed, noAutoRenewal, paymentFailed, skippedNotTarget,
                        skippedIdempotent, failed, isolationLines, circuitBreakerTripped));
            } catch (Exception e) {
                log.error("[SubscriptionRenewalBatch] 요약 전송 실패 exceptionClass={}", e.getClass().getSimpleName());
            }
        }
    }

    private void notifyBreaker(int consecutiveInfraFailures) {
        try {
            summarySink.circuitBreakerTripped(consecutiveInfraFailures);
        } catch (Exception e) {
            log.error("[SubscriptionRenewalBatch] 서킷브레이커 알림 실패 exceptionClass={}", e.getClass().getSimpleName());
        }
    }

    /** 격리 한 건을 한 줄로. 사용자 ID·사유·응답 코드·만료 경과일만 담고 대행사 문구와 연락처는 싣지 않는다. */
    static String formatIsolationDetail(Long userId, RenewalIsolatedException e, Subscriber user, LocalDate today) {
        Long elapsedDays = elapsedDays(user, today);
        String elapsed = elapsedDays != null ? elapsedDays + "일" : "-";
        Integer httpStatus = e.getHttpStatus();
        String status = httpStatus != null && httpStatus >= 100 && httpStatus <= 599 ? httpStatus.toString() : "-";
        return String.format("ID:%d reason=%s status=%s 경과=%s", userId, e.getReason(), status, elapsed);
    }

    private static Long elapsedDays(Subscriber user, LocalDate today) {
        LocalDate expirationDate = user.getExpirationDate();
        return expirationDate != null ? ChronoUnit.DAYS.between(expirationDate, today) : null;
    }

    private static BatchRenewalSummary summaryOf(List<Long> renewed, List<Long> noAutoRenewal, List<Long> paymentFailed,
                                                 int skippedNotTarget, int skippedIdempotent, int failed,
                                                 List<String> isolationLines, boolean tripped) {
        return new BatchRenewalSummary(List.copyOf(renewed), List.copyOf(noAutoRenewal), List.copyOf(paymentFailed),
                skippedNotTarget, skippedIdempotent, failed, List.copyOf(isolationLines), tripped);
    }
}
