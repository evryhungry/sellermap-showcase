package sellermap.showcase.iap;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface IapTransactionRepository extends JpaRepository<IapTransaction, Long> {

    Optional<IapTransaction> findByStoreAndTransactionId(String store, String transactionId);
}
