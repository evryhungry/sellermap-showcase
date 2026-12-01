package sellermap.showcase.auth.presentation.guard;

import jakarta.servlet.http.HttpServletRequest;

/** 요청의 토큰에서 로그인 주체(사용자 ID)를 꺼낸다. */
public interface TokenSubjectExtractor {

    SubjectExtractionResult extract(HttpServletRequest request);
}
