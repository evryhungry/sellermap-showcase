package sellermap.showcase.instagram.repo;

import sellermap.showcase.JvmTimeZone;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.Map;
import java.util.TreeMap;

/**
 * 일별 DM 발송 수 집계. 운영 쿼리의 그룹 키를 그대로 옮겼다.
 *
 * <pre>{ '$dateToString': { 'format': '%Y-%m-%d', 'date': '$createdAt', 'timezone': 'Asia/Seoul' } }</pre>
 *
 * <p>저장된 시점을 KST 날짜로 바꿔 센다. 저장값이 실제 시점이면 맞고, KST 벽시계 값에 UTC 표시가 붙어 있으면
 * 9시간이 한 번 더 더해져 KST 15시 이후 이벤트가 다음 날로 넘어간다. 날짜 오류는 이 쿼리가 아니라 저장값에 있었다.
 */
public final class DmDailyStats {

    private DmDailyStats() {
    }

    public static Map<LocalDate, Long> countByKstDay(Collection<Instant> storedCreatedAt) {
        Map<LocalDate, Long> counts = new TreeMap<>();
        for (Instant at : storedCreatedAt) {
            counts.merge(LocalDate.ofInstant(at, JvmTimeZone.KST), 1L, Long::sum);
        }
        return counts;
    }
}
