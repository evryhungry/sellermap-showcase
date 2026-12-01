package sellermap.showcase.auth.presentation.guard;

import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerMapping;

import java.util.List;
import java.util.concurrent.ConcurrentLinkedDeque;

/** 위반을 로그와 최근 목록에 남긴다. 기록이 실패해도 요청 판정에는 영향을 주지 않는다. */
@Component
public class AuthViolationRecorder {

    private static final Logger log = LoggerFactory.getLogger(AuthViolationRecorder.class);
    private static final int MAX_RECENT = 1_000;

    private final ConcurrentLinkedDeque<AuthViolation> recent = new ConcurrentLinkedDeque<>();

    public void record(ViolationType type, HttpServletRequest request, AuthGroup group, String mode,
                       Long subject, Long target) {
        try {
            Object pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
            AuthViolation violation = new AuthViolation(type, request.getMethod(),
                    pattern == null ? "-" : pattern.toString(), group, mode, subject, target);
            recent.addLast(violation);
            while (recent.size() > MAX_RECENT) {
                recent.pollFirst();
            }
            log.warn("[AUTHZ] 위반 type={} mode={} group={} {} {} subject={} target={}",
                    type, mode, group, violation.httpMethod(), violation.pattern(), subject, target);
        } catch (RuntimeException e) {
            log.error("[AUTHZ] 위반 기록 실패 exceptionClass={}", e.getClass().getSimpleName());
        }
    }

    public List<AuthViolation> recent() {
        return List.copyOf(recent);
    }

    public void clear() {
        recent.clear();
    }
}
