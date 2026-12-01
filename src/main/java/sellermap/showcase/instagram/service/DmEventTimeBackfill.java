package sellermap.showcase.instagram.service;

import java.time.Duration;
import java.time.Instant;

/**
 * 수정 전에 쌓인 문서의 보정 규칙.
 *
 * <p>UTC JVM이 쓴 값은 KST 벽시계 값을 그대로 UTC로 읽은 시점이라 실제보다 9시간 늦다.
 * 9시간을 빼면 KST JVM이 처음부터 썼을 값과 같아지고, 조회 쿼리를 건드리지 않아도 과거 통계가 맞는 날짜로 돌아온다.
 * KST는 서머타임이 없어 차이가 항상 9시간이다. 운영에서는 수정 배포 전에 저장된 문서에 이 규칙을 일괄 적용했다.
 */
public final class DmEventTimeBackfill {

    private static final Duration KST_OFFSET = Duration.ofHours(9);

    private DmEventTimeBackfill() {
    }

    public static Instant correct(Instant writtenByUtcJvm) {
        return writtenByUtcJvm.minus(KST_OFFSET);
    }
}
