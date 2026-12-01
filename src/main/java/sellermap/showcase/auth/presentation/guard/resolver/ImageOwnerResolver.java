package sellermap.showcase.auth.presentation.guard.resolver;

import org.springframework.stereotype.Component;
import sellermap.showcase.auth.presentation.guard.OwnerResolver;

import java.util.Map;
import java.util.Optional;

/** 경로에 사용자 ID가 없는 자원의 소유자를 찾아 준다. 예시라 메모리의 표를 본다. */
@Component
public class ImageOwnerResolver implements OwnerResolver {

    private static final Map<String, Long> OWNERS = Map.of("img-1", 1L, "img-2", 2L);

    @Override
    public Optional<Long> resolveOwnerUserId(String resourceId) {
        return Optional.ofNullable(OWNERS.get(resourceId));
    }
}
