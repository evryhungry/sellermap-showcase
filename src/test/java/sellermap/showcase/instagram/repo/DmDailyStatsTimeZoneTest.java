package sellermap.showcase.instagram.repo;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import sellermap.showcase.JvmTimeZone;
import sellermap.showcase.instagram.document.DmEvent;
import sellermap.showcase.instagram.service.DmEventTimeBackfill;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * DM 일별 통계가 하루 밀리던 원인과 수정, 기존 데이터 보정을 재현한다.
 * 저장 시점의 변환 기준(JVM 기본 시간대)만 바꿔 가며 같은 KST 시각이 어느 날짜로 집계되는지 본다.
 */
class DmDailyStatsTimeZoneTest {

    private static final ZoneId UTC_JVM = ZoneOffset.UTC;
    private static final ZoneId KST_JVM = JvmTimeZone.KST;
    private static final LocalDate MAR_12 = LocalDate.of(2026, 3, 12);
    private static final LocalDate MAR_13 = LocalDate.of(2026, 3, 13);

    private static LocalDateTime kst(String time) {
        return LocalDateTime.parse("2026-03-12T" + time);
    }

    private static LocalDate dayOf(Instant stored) {
        return DmDailyStats.countByKstDay(List.of(stored)).keySet().iterator().next();
    }

    @Test
    @DisplayName("UTC JVM: KST 15:00 발송이 다음 날로 집계된다 (셀러가 본 증상)")
    void utcJvm_fromThreePm_movesToNextDay() {
        DmEvent sent = DmEvent.sent(1L, Clock.fixed(Instant.parse("2026-03-12T06:00:00Z"), ZoneOffset.UTC));
        assertThat(sent.createdAt()).isEqualTo(kst("15:00"));

        assertThat(dayOf(MongoDateWriter.write(sent.createdAt(), UTC_JVM))).isEqualTo(MAR_13);
        assertThat(dayOf(MongoDateWriter.write(kst("23:59"), UTC_JVM))).isEqualTo(MAR_13);
    }

    @Test
    @DisplayName("UTC JVM: KST 14:59까지는 같은 날이라 오류가 하루치 전체가 아니라 오후에만 보인다")
    void utcJvm_beforeThreePm_staysSameDay() {
        assertThat(dayOf(MongoDateWriter.write(kst("00:00"), UTC_JVM))).isEqualTo(MAR_12);
        assertThat(dayOf(MongoDateWriter.write(kst("14:59"), UTC_JVM))).isEqualTo(MAR_12);
    }

    @Test
    @DisplayName("KST JVM: 같은 코드, 같은 쿼리로 모든 시각이 제 날짜에 집계된다")
    void kstJvm_keepsKstDay() {
        assertThat(dayOf(MongoDateWriter.write(kst("00:00"), KST_JVM))).isEqualTo(MAR_12);
        assertThat(dayOf(MongoDateWriter.write(kst("15:00"), KST_JVM))).isEqualTo(MAR_12);
        assertThat(dayOf(MongoDateWriter.write(kst("23:59"), KST_JVM))).isEqualTo(MAR_12);
    }

    @ParameterizedTest(name = "KST {0}: 9시간 보정값 = KST JVM 저장값")
    @ValueSource(strings = {"00:00", "08:59", "09:00", "14:59", "15:00", "23:59"})
    void backfill_equalsWhatKstJvmWouldHaveWritten(String time) {
        Instant legacy = MongoDateWriter.write(kst(time), UTC_JVM);
        assertThat(DmEventTimeBackfill.correct(legacy)).isEqualTo(MongoDateWriter.write(kst(time), KST_JVM));
    }

    @Test
    @DisplayName("보정 전후 일별 집계: 오후 발송이 다음 날에서 제 날짜로 돌아온다")
    void backfill_restoresDailyCounts() {
        List<LocalDateTime> sentAt = List.of(kst("10:00"), kst("16:00"), kst("21:00"));
        List<Instant> legacy = sentAt.stream().map(t -> MongoDateWriter.write(t, UTC_JVM)).toList();

        assertThat(DmDailyStats.countByKstDay(legacy)).isEqualTo(Map.of(MAR_12, 1L, MAR_13, 2L));
        assertThat(DmDailyStats.countByKstDay(legacy.stream().map(DmEventTimeBackfill::correct).toList()))
                .isEqualTo(Map.of(MAR_12, 3L));
    }

    @Test
    @DisplayName("pinToKst 뒤에는 인자 없는 write도 KST 기준으로 저장한다")
    void pinToKst_makesDefaultWriteCorrect() {
        TimeZone original = TimeZone.getDefault();
        try {
            TimeZone.setDefault(TimeZone.getTimeZone(UTC_JVM));
            JvmTimeZone.pinToKst();
            assertThat(dayOf(MongoDateWriter.write(kst("15:00")))).isEqualTo(MAR_12);
        } finally {
            TimeZone.setDefault(original);
        }
    }
}
