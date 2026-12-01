package sellermap.showcase.payment.ledger;

import org.springframework.data.jpa.repository.JpaRepository;

public interface SubscriptionIntentRepository extends JpaRepository<SubscriptionIntent, Long> {
}
