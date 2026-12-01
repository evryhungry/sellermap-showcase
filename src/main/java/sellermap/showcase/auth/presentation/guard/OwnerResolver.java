package sellermap.showcase.auth.presentation.guard;

import java.util.Optional;

public interface OwnerResolver {

    Optional<Long> resolveOwnerUserId(String resourceId);

    final class None implements OwnerResolver {

        private None() {
            throw new UnsupportedOperationException("OwnerResolver.None 은 '리졸버 미사용' 표식이며 인스턴스화하지 않는다");
        }

        @Override
        public Optional<Long> resolveOwnerUserId(String resourceId) {
            throw new UnsupportedOperationException("OwnerResolver.None 은 호출되지 않는다");
        }
    }
}
