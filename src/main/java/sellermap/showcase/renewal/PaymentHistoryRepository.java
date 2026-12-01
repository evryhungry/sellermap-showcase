package sellermap.showcase.renewal;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface PaymentHistoryRepository extends JpaRepository<PaymentHistory, Long> {

    boolean existsByMerchantUidAndStatus(String merchantUid, String status);

    List<PaymentHistory> findByOwnerId(Long ownerId);
}
