package sellermap.showcase.iap;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface IapAccountTokenRepository extends JpaRepository<IapAccountToken, Long> {

    Optional<IapAccountToken> findByStoreAndToken(String store, String token);
}
