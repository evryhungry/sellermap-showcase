package sellermap.showcase.user.repo;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import sellermap.showcase.user.entity.Subscriber;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface SubscriberRepository extends JpaRepository<Subscriber, Long> {

    /** 원장 규칙의 첫 문장. 같은 사용자의 결제·지급 판정을 한 줄로 세운다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from Subscriber s where s.id = :id")
    Optional<Subscriber> findByIdForUpdate(@Param("id") Long id);

    /** 만료가 지난 구독자를 id 순 키셋으로 읽는다. 처리 중 대상이 줄어도 건너뛰는 행이 없다. */
    @Query("""
            select s from Subscriber s
            where s.plan = :plan and s.expirationDate < :today and s.id > :lastId
            order by s.id asc
            """)
    List<Subscriber> findRenewalTargets(@Param("plan") Subscriber.Plan plan, @Param("today") LocalDate today,
                                        @Param("lastId") Long lastId, Pageable pageable);
}
