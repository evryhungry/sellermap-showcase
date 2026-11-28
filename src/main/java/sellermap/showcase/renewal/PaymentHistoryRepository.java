package sellermap.showcase.renewal;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface PaymentHistoryRepository extends JpaRepository<PaymentHistory, Long> {

    Optional<PaymentHistory> findByMerchantUid(String merchantUid);

    List<PaymentHistory> findByOwnerId(Long ownerId);
}
