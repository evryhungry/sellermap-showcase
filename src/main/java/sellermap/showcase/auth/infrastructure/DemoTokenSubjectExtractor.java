package sellermap.showcase.auth.infrastructure;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;
import sellermap.showcase.auth.presentation.guard.SubjectExtractionResult;
import sellermap.showcase.auth.presentation.guard.TokenSubjectExtractor;

/**
 * 예시용 토큰 해석기. {@code Authorization: Bearer demo-<사용자 ID>}만 받는다.
 * 실제 서비스에서는 서명된 토큰을 검증하는 구현이 이 자리에 온다. 가드는 이 인터페이스만 안다.
 */
@Component
public class DemoTokenSubjectExtractor implements TokenSubjectExtractor {

    private static final String PREFIX = "Bearer demo-";

    @Override
    public SubjectExtractionResult extract(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        if (header == null || header.isBlank()) {
            return SubjectExtractionResult.noToken();
        }
        if (!header.startsWith(PREFIX)) {
            return SubjectExtractionResult.invalidToken();
        }
        try {
            return SubjectExtractionResult.success(Long.parseLong(header.substring(PREFIX.length())));
        } catch (NumberFormatException e) {
            return SubjectExtractionResult.invalidToken();
        }
    }
}
