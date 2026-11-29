package sellermap.showcase.dmstats;

import java.time.ZoneId;
import java.util.TimeZone;

/**
 * 날짜 오류의 수정. 필드 타입도 조회 쿼리도 바꾸지 않고, 저장할 때의 변환 기준만 KST로 고정한다.
 *
 * <p>조회 쪽에서 9시간을 빼는 길도 있었다. 그러면 저장값은 계속 틀린 채로 남고, 이 컬렉션을 읽는 모든 쿼리가
 * 보정 규칙을 알아야 한다. 그래서 원본이 실제 시점이 되도록 저장 쪽을 고쳤다.
 *
 * <p>운영에서는 애플리케이션 클래스의 static 초기화 블록과 컨테이너의 {@code -Duser.timezone=Asia/Seoul}
 * 두 곳에서 고정한다. DB 연결 풀이 첫 연결을 열기 전이어야 하기 때문이다.
 */
public final class JvmTimeZone {

    public static final ZoneId KST = ZoneId.of("Asia/Seoul");

    private JvmTimeZone() {
    }

    public static void pinToKst() {
        TimeZone.setDefault(TimeZone.getTimeZone(KST));
    }
}
