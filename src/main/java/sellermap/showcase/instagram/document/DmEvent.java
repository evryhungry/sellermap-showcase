package sellermap.showcase.instagram.document;

import sellermap.showcase.JvmTimeZone;
import sellermap.showcase.instagram.repo.MongoDateWriter;

import java.time.Clock;
import java.time.LocalDateTime;

/**
 * 인스타그램 DM 발송 이벤트. 운영에서는 MongoDB {@code dm_events} 컬렉션의 문서다.
 *
 * <p>{@code createdAt}은 시간대 정보가 없는 KST 벽시계 시각이다. 날짜 오류를 고칠 때 이 타입은 바꾸지 않았다.
 * 같은 값이 DB에 어떤 시점으로 남는지는 {@link MongoDateWriter}가 정한다.
 */
public record DmEvent(long userId, LocalDateTime createdAt) {

    public static DmEvent sent(long userId, Clock clock) {
        return new DmEvent(userId, LocalDateTime.now(clock.withZone(JvmTimeZone.KST)));
    }
}
