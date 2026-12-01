package sellermap.showcase.payment.iap.ledger;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface IapTransactionRepository extends JpaRepository<IapTransaction, Long> {

    Optional<IapTransaction> findByStoreAndTransactionId(String store, String transactionId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from IapTransaction t where t.store = :store and t.transactionId = :transactionId")
    Optional<IapTransaction> findLocked(@Param("store") String store, @Param("transactionId") String transactionId);
}
