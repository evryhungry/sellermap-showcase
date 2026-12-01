package sellermap.showcase.auth.presentation.guard;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;
import sellermap.showcase.common.exception.ApiException;
import sellermap.showcase.common.exception.ErrorCode;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * 요청마다 선언된 등급과 토큰 주체를 대조한다. 위반은 항상 기록하고, 막을지는 그룹의 모드가 정한다.
 * 판정 자체가 실패하면 요청을 통과시킨다. 가드의 결함이 서비스 장애로 번지지 않게 하기 위해서다.
 */
@Component
public class AuthGuardInterceptor implements HandlerInterceptor {

    private static final Logger log = LoggerFactory.getLogger(AuthGuardInterceptor.class);

    private static final String BASE_PACKAGE = ApiGradeRegistry.BASE_PACKAGE;

    private final Supplier<ApiGradeRegistry> gradeRegistrySource;

    private volatile ApiGradeRegistry gradeRegistry;

    private final TokenSubjectExtractor subjectExtractor;
    private final AuthEnforcementModeProvider modeProvider;
    private final AuthViolationRecorder recorder;

    private final Supplier<List<OwnerResolver>> resolverSource;

    private final ConcurrentHashMap<Class<? extends OwnerResolver>, Optional<OwnerResolver>> resolverCache =
            new ConcurrentHashMap<>();

    @Autowired
    public AuthGuardInterceptor(ObjectProvider<ApiGradeRegistry> gradeRegistryProvider,
                                TokenSubjectExtractor subjectExtractor,
                                AuthEnforcementModeProvider modeProvider,
                                AuthViolationRecorder recorder,
                                ObjectProvider<OwnerResolver> resolverProvider) {
        this(gradeRegistryProvider::getObject, subjectExtractor, modeProvider, recorder,
                () -> resolverProvider.orderedStream().toList());
    }

    AuthGuardInterceptor(ApiGradeRegistry gradeRegistry,
                         TokenSubjectExtractor subjectExtractor,
                         AuthEnforcementModeProvider modeProvider,
                         AuthViolationRecorder recorder,
                         Supplier<List<OwnerResolver>> resolverSource) {
        this(() -> gradeRegistry, subjectExtractor, modeProvider, recorder, resolverSource);
    }

    private AuthGuardInterceptor(Supplier<ApiGradeRegistry> gradeRegistrySource,
                                 TokenSubjectExtractor subjectExtractor,
                                 AuthEnforcementModeProvider modeProvider,
                                 AuthViolationRecorder recorder,
                                 Supplier<List<OwnerResolver>> resolverSource) {
        this.gradeRegistrySource = gradeRegistrySource;
        this.subjectExtractor = subjectExtractor;
        this.modeProvider = modeProvider;
        this.recorder = recorder;
        this.resolverSource = resolverSource;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        try {
            return decide(request, handler);
        } catch (ApiException blocked) {
            throw blocked;
        } catch (Throwable unexpected) {
            log.error("[AUTHZ] 판정 중 예기치 못한 오류 — 요청은 통과시킨다 pattern={}",
                    patternOf(request), unexpected);
            return true;
        }
    }

    private boolean decide(HttpServletRequest request, Object handler) {
        if (isPreflight(request)) {
            return true;
        }

        if (!isGuardedHandler(request, handler)) {
            return true;
        }

        HandlerMethod handlerMethod = (HandlerMethod) handler;

        Optional<GradeSpec> found = lookupGrade(handlerMethod);
        if (found.isEmpty()) {
            recorder.record(ViolationType.REGISTRY_NOT_READY, request, AuthGroup.DEFAULT,
                    modeNameOf(AuthGroup.DEFAULT), null, null);
            return true;
        }
        GradeSpec spec = found.get();

        if (spec.declaredTokenFree()) {
            return true;
        }

        EnforcementMode mode = effectiveModeOf(spec.group());

        Verdict verdict = judge(request, spec);
        if (verdict == null) {
            return true;
        }

        recorder.record(verdict.type(), request, spec.group(), mode.name(),
                verdict.subject(), verdict.target());

        if (!mode.blocks()) {
            return true;
        }
        if (!blocksUnderEnforce(verdict.type())) {
            return true;
        }
        throw new ApiException(exceptionCodeOf(verdict.type()));
    }

    private Verdict judge(HttpServletRequest request, GradeSpec spec) {
        if (spec.declarationMismatch()) {
            log.error("[AUTHZ] 선언-경로 불일치 - pattern={} detail={}",
                    patternOf(request), spec.declarationMismatchDetail());
            return new Verdict(ViolationType.DECLARATION_MISMATCH, null, null);
        }

        SubjectExtractionResult extracted = subjectExtractor.extract(request);
        Long subject = extracted.subject().orElse(null);

        if (spec.grade() == AuthGrade.UNCLASSIFIED) {
            return new Verdict(ViolationType.UNCLASSIFIED, subject, null);
        }

        if (!extracted.isSuccess()) {
            ViolationType type = extracted.failure().orElse(SubjectExtractionResult.Failure.INVALID_TOKEN)
                    == SubjectExtractionResult.Failure.NO_TOKEN
                    ? ViolationType.NO_TOKEN : ViolationType.INVALID_TOKEN;
            return new Verdict(type, null, null);
        }

        if (spec.grade() == AuthGrade.AUTH_REQUIRED) {
            return null;
        }

        return spec.usesResolver()
                ? judgeIndirect(request, spec, subject)
                : judgeDirect(request, spec, subject);
    }

    private Verdict judgeDirect(HttpServletRequest request, GradeSpec spec, Long subject) {
        String raw = pathVariable(request, spec.userIdPath());
        Long target = parseId(raw);
        if (target == null) {
            return new Verdict(ViolationType.TARGET_UNRESOLVED, subject, null);
        }
        return target.equals(subject) ? null
                : new Verdict(ViolationType.SUBJECT_MISMATCH, subject, target);
    }

    private Verdict judgeIndirect(HttpServletRequest request, GradeSpec spec, Long subject) {
        String resourceId = pathVariable(request, spec.resourceIdPath());
        if (resourceId == null || resourceId.isBlank()) {
            return new Verdict(ViolationType.TARGET_UNRESOLVED, subject, null);
        }

        Optional<OwnerResolver> resolver = resolverFor(spec.resolver());
        if (resolver.isEmpty()) {
            log.error("[AUTHZ] 리졸버 빈을 찾지 못했다 - pattern={} resolver={}",
                    patternOf(request), spec.resolver().getName());
            return new Verdict(ViolationType.OWNER_LOOKUP_FAILED, subject, null);
        }

        Optional<Long> owner;
        try {
            owner = resolver.get().resolveOwnerUserId(resourceId);
        } catch (Exception e) {
            log.error("[AUTHZ] 소유자 조회 실패 - pattern={} resolver={}",
                    patternOf(request), spec.resolver().getName(), e);
            return new Verdict(ViolationType.OWNER_LOOKUP_FAILED, subject, null);
        }

        if (owner == null || owner.isEmpty()) {
            return new Verdict(ViolationType.TARGET_UNRESOLVED, subject, null);
        }
        Long target = owner.get();
        return target.equals(subject) ? null
                : new Verdict(ViolationType.SUBJECT_MISMATCH, subject, target);
    }

    private boolean isPreflight(HttpServletRequest request) {
        try {
            return HttpMethod.OPTIONS.matches(request.getMethod());
        } catch (Exception e) {
            return false;
        }
    }

    private boolean isGuardedHandler(HttpServletRequest request, Object handler) {
        if (!(handler instanceof HandlerMethod handlerMethod)) {
            return false;
        }
        if (request.getDispatcherType() != DispatcherType.REQUEST) {
            return false;
        }
        Class<?> beanType = handlerMethod.getBeanType();
        return beanType != null && beanType.getName().startsWith(BASE_PACKAGE + ".");
    }

    private Optional<GradeSpec> lookupGrade(HandlerMethod handlerMethod) {
        ApiGradeRegistry registry = this.gradeRegistry;
        if (registry == null) {
            try {
                registry = gradeRegistrySource.get();
            } catch (RuntimeException e) {
                log.error("[AUTHZ] 등급 레지스트리를 얻지 못했다(판정을 건너뛴다): {}", e.toString());
                return Optional.empty();
            }
            this.gradeRegistry = registry;
        }
        return registry.lookup(handlerMethod);
    }

    private EnforcementMode effectiveModeOf(AuthGroup group) {
        EnforcementMode mode = modeProvider.modeOf(group);
        return mode == null ? EnforcementMode.OBSERVE : mode.effective();
    }

    private String modeNameOf(AuthGroup group) {
        return effectiveModeOf(group).name();
    }

    private String pathVariable(HttpServletRequest request, String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        Object attribute = request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
        if (!(attribute instanceof Map<?, ?> variables)) {
            return null;
        }
        Object value = variables.get(name);
        return value == null ? null : value.toString();
    }

    private static Long parseId(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String patternOf(HttpServletRequest request) {
        Object pattern = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        return pattern == null ? request.getRequestURI() : pattern.toString();
    }

    private Optional<OwnerResolver> resolverFor(Class<? extends OwnerResolver> type) {
        if (type == null || type == OwnerResolver.None.class) {
            return Optional.empty();
        }
        return resolverCache.computeIfAbsent(type, requested -> {
            for (OwnerResolver candidate : resolverSource.get()) {
                if (requested.isInstance(candidate)) {
                    return Optional.of(candidate);
                }
            }
            return Optional.empty();
        });
    }

    static boolean blocksUnderEnforce(ViolationType type) {
        return type != ViolationType.TARGET_UNRESOLVED && type != ViolationType.REGISTRY_NOT_READY;
    }

    static ErrorCode exceptionCodeOf(ViolationType type) {
        return switch (type) {
            case NO_TOKEN -> ErrorCode.AUTH_TOKEN_REQUIRED;
            case UNCLASSIFIED -> ErrorCode.AUTH_ENDPOINT_UNCLASSIFIED;
            case INVALID_TOKEN -> ErrorCode.INVALID_TOKEN;
            case SUBJECT_MISMATCH -> ErrorCode.RESOURCE_OWNER_MISMATCH;
            case OWNER_LOOKUP_FAILED -> ErrorCode.OWNER_LOOKUP_FAILED;
            case DECLARATION_MISMATCH -> ErrorCode.AUTH_DECLARATION_MISMATCH;
            case TARGET_UNRESOLVED, REGISTRY_NOT_READY -> throw new IllegalStateException(
                    "차단 대상이 아닌 위반 유형이다: " + type);
        };
    }

    record Verdict(ViolationType type, Long subject, Long target) {
    }
}
