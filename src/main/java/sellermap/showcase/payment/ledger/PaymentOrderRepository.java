package sellermap.showcase.payment.ledger;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface PaymentOrderRepository extends JpaRepository<PaymentOrder, Long> {

    Optional<PaymentOrder> findByOwnerIdAndPaymentId(Long ownerId, String paymentId);

    List<PaymentOrder> findByOwnerIdAndProductAndStateIn(Long ownerId, String product, Collection<String> states);

    List<PaymentOrder> findByOwnerIdAndProductInAndStateIn(Long ownerId, Collection<String> products,
                                                         Collection<String> states);

    boolean existsByOwnerIdAndProductAndStateIn(Long ownerId, String product, Collection<String> states);
}
