package sellermap.showcase.payment.repo;

import org.springframework.data.jpa.repository.JpaRepository;
import sellermap.showcase.payment.entity.PaymentHistory;

import java.util.List;

public interface PaymentHistoryRepository extends JpaRepository<PaymentHistory, Long> {

    boolean existsByMerchantUidAndStatus(String merchantUid, String status);

    List<PaymentHistory> findByOwnerId(Long ownerId);
}
