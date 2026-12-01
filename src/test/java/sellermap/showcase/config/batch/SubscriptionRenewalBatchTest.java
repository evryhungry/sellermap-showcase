package sellermap.showcase.config.batch;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Pageable;
import org.springframework.test.util.ReflectionTestUtils;
import sellermap.showcase.common.slack.BatchRenewalSummary;
import sellermap.showcase.common.slack.RenewalSummarySink;
import sellermap.showcase.payment.service.RenewalIsolatedException;
import sellermap.showcase.payment.service.RenewalIsolatedException.Reason;
import sellermap.showcase.payment.service.RenewalOutcome;
import sellermap.showcase.payment.service.RenewalResult;
import sellermap.showcase.payment.service.SubscriptionRenewalService;
import sellermap.showcase.user.entity.Subscriber;
import sellermap.showcase.user.repo.SubscriberRepository;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.LongStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SubscriptionRenewalBatchTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 9, 15);

    private SubscriberRepository subscribers;
    private SubscriptionRenewalService service;
    private RenewalSummarySink sink;
    private SubscriptionRenewalBatch batch;

    @BeforeEach
    void setUp() {
        subscribers = mock(SubscriberRepository.class);
        service = mock(SubscriptionRenewalService.class);
        sink = mock(RenewalSummarySink.class);
        batch = new SubscriptionRenewalBatch(subscribers, service, sink, Clock.systemUTC());
    }

    /** 어제 만료된(첫 시도) 사용자. */
    private static Subscriber user(long id) {
        return user(id, TODAY.minusDays(1));
    }

    private static Subscriber user(long id, LocalDate expirationDate) {
        Subscriber s = Subscriber.pro(expirationDate, true, "key-" + id);
        ReflectionTestUtils.setField(s, "id", id);
        return s;
    }

    private void targets(Subscriber... users) {
        when(subscribers.findRenewalTargets(eq(Subscriber.Plan.PRO), eq(TODAY), eq(0L), any(Pageable.class)))
                .thenReturn(List.of(users));
    }

    private void renews(long id) {
        when(service.renewSubscriptionWithOutcome(id)).thenReturn(RenewalOutcome.of(RenewalResult.RENEWED));
    }

    private void isolates(long id, Reason reason) {
        when(service.renewSubscriptionWithOutcome(id))
                .thenThrow(new RenewalIsolatedException(reason, "PG_PROVIDER", 200, "01", "[1208][미등록 가맹점]"));
    }

    private BatchRenewalSummary sentSummary() {
        ArgumentCaptor<BatchRenewalSummary> captor = ArgumentCaptor.forClass(BatchRenewalSummary.class);
        verify(sink, times(1)).send(captor.capture());
        return captor.getValue();
    }

    @Test
    @DisplayName("한 사용자의 예외가 나머지 사용자의 처리를 막지 않는다")
    void oneFailureDoesNotBlockTheRest() {
        targets(user(1), user(2), user(3));
        renews(1);
        isolates(2, Reason.NON_CARD_PG_DECLINE);
        renews(3);

        BatchRenewalSummary summary = batch.run(TODAY);

        assertThat(summary.renewed()).containsExactly(1L, 3L);
        assertThat(summary.failed()).isEqualTo(1);
        assertThat(summary.circuitBreakerTripped()).isFalse();
    }

    @Test
    @DisplayName("결과별로 집계한다")
    void countsEachOutcome() {
        targets(user(1), user(2), user(3), user(4), user(5));
        renews(1);
        when(service.renewSubscriptionWithOutcome(2L)).thenReturn(RenewalOutcome.of(RenewalResult.DOWNGRADED_NO_AUTORENEWAL));
        when(service.renewSubscriptionWithOutcome(3L)).thenReturn(RenewalOutcome.of(RenewalResult.DOWNGRADED_PAYMENT_FAILED));
        when(service.renewSubscriptionWithOutcome(4L)).thenReturn(RenewalOutcome.of(RenewalResult.SKIPPED_NOT_TARGET));
        when(service.renewSubscriptionWithOutcome(5L)).thenReturn(RenewalOutcome.of(RenewalResult.SKIPPED_IDEMPOTENT));

        BatchRenewalSummary summary = batch.run(TODAY);

        assertThat(summary.renewed()).containsExactly(1L);
        assertThat(summary.downgradedNoAutoRenewal()).containsExactly(2L);
        assertThat(summary.downgradedPaymentFailed()).containsExactly(3L);
        assertThat(summary.skippedNotTarget()).isEqualTo(1);
        assertThat(summary.skippedIdempotent()).isEqualTo(1);
        assertThat(summary.failed()).isZero();
    }

    @Test
    @DisplayName("연속 격리 5건이면 배치를 멈추고 뒤 사용자는 건드리지 않는다")
    void fiveConsecutiveIsolationsTripTheBreaker() {
        targets(user(1), user(2), user(3), user(4), user(5), user(6));
        LongStream.rangeClosed(1, 5).forEach(id -> isolates(id, Reason.NON_CARD_PG_DECLINE));

        assertThatThrownBy(() -> batch.run(TODAY)).isInstanceOf(IllegalStateException.class);

        verify(service, never()).renewSubscriptionWithOutcome(6L);
        verify(sink).circuitBreakerTripped(5);
        BatchRenewalSummary summary = sentSummary();
        assertThat(summary.circuitBreakerTripped()).isTrue();
        assertThat(summary.failed()).isEqualTo(5);
    }

    @Test
    @DisplayName("격리 4건 뒤 정상 반환이 나오면 카운터가 리셋된다")
    void aNormalReturnResetsTheCounter() {
        targets(user(1), user(2), user(3), user(4), user(5), user(6), user(7), user(8), user(9));
        LongStream.rangeClosed(1, 4).forEach(id -> isolates(id, Reason.INFRA));
        renews(5);
        LongStream.rangeClosed(6, 9).forEach(id -> isolates(id, Reason.INFRA));

        BatchRenewalSummary summary = batch.run(TODAY);

        assertThat(summary.failed()).isEqualTo(8);
        assertThat(summary.circuitBreakerTripped()).isFalse();
    }

    @Test
    @DisplayName("카드 사유 강등도 정상 반환이라 카운터를 리셋한다")
    void cardDeclineDowngradeResetsTheCounter() {
        targets(user(1), user(2), user(3), user(4), user(5), user(6), user(7), user(8), user(9));
        LongStream.rangeClosed(1, 4).forEach(id -> isolates(id, Reason.INFRA));
        when(service.renewSubscriptionWithOutcome(5L)).thenReturn(RenewalOutcome.of(RenewalResult.DOWNGRADED_PAYMENT_FAILED));
        LongStream.rangeClosed(6, 9).forEach(id -> isolates(id, Reason.INFRA));

        assertThat(batch.run(TODAY).circuitBreakerTripped()).isFalse();
    }

    @Test
    @DisplayName("빌링키 없음 격리는 몇 건이 이어져도 서킷을 올리지 않는다")
    void missingBillingKeyIsNeutral() {
        targets(user(1), user(2), user(3), user(4), user(5), user(6), user(7));
        LongStream.rangeClosed(1, 7).forEach(id -> isolates(id, Reason.NO_BILLING_KEY));

        BatchRenewalSummary summary = batch.run(TODAY);

        assertThat(summary.failed()).isEqualTo(7);
        assertThat(summary.circuitBreakerTripped()).isFalse();
    }

    @Test
    @DisplayName("빌링키 없음 격리는 쌓인 카운터를 리셋하지도 않는다")
    void neutralIsolationDoesNotResetTheCounter() {
        targets(user(1), user(2), user(3), user(4), user(5), user(6));
        LongStream.rangeClosed(1, 4).forEach(id -> isolates(id, Reason.INFRA));
        isolates(5, Reason.NO_BILLING_KEY);
        isolates(6, Reason.INFRA);

        assertThatThrownBy(() -> batch.run(TODAY)).isInstanceOf(IllegalStateException.class);
        verify(sink).circuitBreakerTripped(5);
    }

    @Test
    @DisplayName("만료 후 여러 날 지난 반복 격리는 서킷을 올리지 않아 뒤 사용자까지 처리된다")
    void repeatedIsolationIsNeutral() {
        LocalDate longAgo = TODAY.minusDays(10);
        targets(user(1, longAgo), user(2, longAgo), user(3, longAgo), user(4, longAgo), user(5, longAgo),
                user(6, longAgo), user(7));
        LongStream.rangeClosed(1, 6).forEach(id -> isolates(id, Reason.NON_CARD_PG_DECLINE));
        renews(7);

        BatchRenewalSummary summary = batch.run(TODAY);

        assertThat(summary.renewed()).containsExactly(7L);
        assertThat(summary.failed()).isEqualTo(6);
        assertThat(summary.circuitBreakerTripped()).isFalse();
    }

    @Test
    @DisplayName("분류되지 않은 예외도 그 사용자만 격리하고 서킷에 센다")
    void unexpectedExceptionIsIsolatedAndCounted() {
        targets(user(1), user(2));
        when(service.renewSubscriptionWithOutcome(1L)).thenThrow(new IllegalStateException("boom"));
        renews(2);

        BatchRenewalSummary summary = batch.run(TODAY);

        assertThat(summary.failed()).isEqualTo(1);
        assertThat(summary.isolationLines()).isEmpty();
        assertThat(summary.renewed()).containsExactly(2L);
    }

    @Test
    @DisplayName("격리 상세에는 ID·사유·응답 코드·경과일만 남고 대행사 문구는 남지 않는다")
    void isolationDetailCarriesNoProviderTextOrContact() {
        targets(user(42));
        isolates(42, Reason.NON_CARD_PG_DECLINE);

        BatchRenewalSummary summary = batch.run(TODAY);

        assertThat(summary.isolationLines())
                .containsExactly("ID:42 reason=NON_CARD_PG_DECLINE status=200 경과=1일");
    }

    @Test
    @DisplayName("요약은 정상 종료에서 정확히 한 번 나간다")
    void summaryIsSentExactlyOnce() {
        targets(user(1));
        renews(1);

        batch.run(TODAY);

        assertThat(sentSummary().renewed()).containsExactly(1L);
    }

    @Test
    @DisplayName("요약 전송이 실패해도 배치 결과는 바뀌지 않는다")
    void summaryFailureDoesNotChangeTheResult() {
        targets(user(1));
        renews(1);
        doThrow(new IllegalStateException("slack down")).when(sink).send(any());

        assertThat(batch.run(TODAY).renewed()).containsExactly(1L);
    }

    @Test
    @DisplayName("한 페이지가 가득 차면 마지막 id 다음부터 이어서 읽는다")
    void keysetPaginationContinuesAfterTheLastId() {
        List<Subscriber> firstPage = new ArrayList<>();
        LongStream.rangeClosed(1, SubscriptionRenewalBatch.PAGE_SIZE).forEach(id -> firstPage.add(user(id)));
        when(subscribers.findRenewalTargets(any(), any(), eq(0L), any(Pageable.class))).thenReturn(firstPage);
        when(subscribers.findRenewalTargets(any(), any(), eq(100L), any(Pageable.class))).thenReturn(List.of(user(101)));
        when(service.renewSubscriptionWithOutcome(anyLong())).thenReturn(RenewalOutcome.of(RenewalResult.RENEWED));

        BatchRenewalSummary summary = batch.run(TODAY);

        assertThat(summary.renewed()).hasSize(101);
        verify(subscribers, times(2)).findRenewalTargets(any(), any(), anyLong(), any(Pageable.class));
    }

    @Test
    @DisplayName("격리된 사용자를 같은 실행에서 다시 읽지 않도록 커서는 실패해도 전진한다")
    void cursorAdvancesPastAFailedUser() {
        List<Subscriber> firstPage = new ArrayList<>();
        LongStream.rangeClosed(1, SubscriptionRenewalBatch.PAGE_SIZE).forEach(id -> firstPage.add(user(id)));
        when(subscribers.findRenewalTargets(any(), any(), eq(0L), any(Pageable.class))).thenReturn(firstPage);
        when(subscribers.findRenewalTargets(any(), any(), eq(100L), any(Pageable.class))).thenReturn(List.of());
        when(service.renewSubscriptionWithOutcome(anyLong())).thenReturn(RenewalOutcome.of(RenewalResult.RENEWED));
        isolates(100, Reason.INFRA);

        batch.run(TODAY);

        verify(subscribers).findRenewalTargets(any(), any(), eq(100L), any(Pageable.class));
        verify(service, times(1)).renewSubscriptionWithOutcome(100L);
    }
}
