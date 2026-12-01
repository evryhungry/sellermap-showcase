package sellermap.showcase.payment.iap.ledger;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface IapLineageRepository extends JpaRepository<IapLineage, Long> {

    Optional<IapLineage> findByStoreAndLineageKey(String store, String lineageKey);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select l from IapLineage l where l.store = :store and l.lineageKey = :lineageKey")
    Optional<IapLineage> findLocked(@Param("store") String store, @Param("lineageKey") String lineageKey);

    List<IapLineage> findByOwnerId(Long ownerId);
}
