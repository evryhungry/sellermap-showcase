package sellermap.showcase.instagram.repo;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

/**
 * Spring Data MongoDB가 {@link LocalDateTime}을 BSON Date로 쓰는 방식을 옮긴 대역.
 *
 * <p>BSON Date에는 시간대 칸이 없고 UTC 기준 시점 하나만 남는다. 시간대 없는 값을 시점으로 바꿀 때
 * Spring은 JVM 기본 시간대를 기준으로 삼는다({@code Jsr310Converters.LocalDateTimeToDateConverter}).
 * 그래서 같은 코드라도 JVM이 UTC면 KST 15:00이 {@code 15:00Z}로, KST면 {@code 06:00Z}로 저장된다.
 */
public final class MongoDateWriter {

    private MongoDateWriter() {
    }

    public static Instant write(LocalDateTime value) {
        return write(value, ZoneId.systemDefault());
    }

    /** 변환 기준을 인자로 받는 형태. 테스트가 JVM 전역 설정을 건드리지 않고 두 경우를 비교한다. */
    public static Instant write(LocalDateTime value, ZoneId jvmDefault) {
        return value.atZone(jvmDefault).toInstant();
    }
}
