package sellermap.showcase.auth.presentation.guard;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.web.util.pattern.PathPattern;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 기동 시 모든 핸들러의 등급 선언을 읽어 둔다. 선언이 없는 핸들러는 미분류로 남아 테스트와 기동 감사에서 걸린다.
 */
@Component
public class ApiGradeRegistry implements SmartInitializingSingleton {

    private static final Logger log = LoggerFactory.getLogger(ApiGradeRegistry.class);

    static final String BASE_PACKAGE = "sellermap.showcase";

    private static final Pattern PATH_VARIABLE = Pattern.compile("\\{\\*?([^/{}:]+)(?::[^{}]*)?}");

    private final RequestMappingHandlerMapping handlerMapping;
    private final boolean failOnUnclassified;

    private volatile Map<Method, GradeSpec> specs;

    private volatile AuditReport report;

    public ApiGradeRegistry(
            @Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping handlerMapping,
            @Value("${auth.enforcement.fail-on-unclassified:false}") String failOnUnclassified) {
        this.handlerMapping = handlerMapping;
        this.failOnUnclassified = parseFailOnUnclassified(failOnUnclassified);
    }

    static boolean parseFailOnUnclassified(String raw) {
        if (raw == null || raw.isBlank()) {
            return false;
        }
        String value = raw.trim().toLowerCase();
        if (TRUTHY.contains(value)) {
            return true;
        }
        if (FALSY.contains(value)) {
            return false;
        }
        log.warn("[AUTHZ] auth.enforcement.fail-on-unclassified 값을 읽을 수 없어 false 로 둔다 - value={}", value);
        return false;
    }

    private static final Set<String> TRUTHY = Set.of("true", "on", "yes", "1");
    private static final Set<String> FALSY = Set.of("false", "off", "no", "0");

    @Override
    public void afterSingletonsInstantiated() {
        AuditReport audited = buildAndAudit();
        logAudit(audited);

        if (failOnUnclassified && !audited.unclassified().isEmpty()) {
            throw new IllegalStateException(String.format(
                    "[AUTHZ] 미분류 엔드포인트 %d건 — auth.enforcement.fail-on-unclassified=true 이므로 기동을 중단한다. "
                            + "전건 목록은 위 로그 참조.", audited.unclassified().size()));
        }
    }

    public boolean isReady() {
        return specs != null;
    }

    public Optional<GradeSpec> lookup(HandlerMethod handlerMethod) {
        Map<Method, GradeSpec> snapshot = this.specs;
        if (snapshot == null) {
            return Optional.empty();
        }
        GradeSpec found = snapshot.get(handlerMethod.getMethod());
        return Optional.of(found != null ? found : GradeSpec.unclassified(AuthGroup.DEFAULT));
    }

    public AuditReport auditReport() {
        return report;
    }

    AuditReport buildAndAudit() {
        List<HandlerEntry> entries = new ArrayList<>();
        Map<Method, GradeSpec> resolved = new LinkedHashMap<>();
        List<String> multipleDeclarations = new ArrayList<>();

        for (Map.Entry<RequestMappingInfo, HandlerMethod> mapped : handlerMapping.getHandlerMethods().entrySet()) {
            HandlerMethod handlerMethod = mapped.getValue();
            if (!isOwnHandler(handlerMethod)) {
                continue;
            }
            RequestMappingInfo info = mapped.getKey();
            List<String> patterns = patternsOf(info);
            Set<String> pathVariables = pathVariablesOf(patterns);

            GradeSpec spec = specOf(handlerMethod, pathVariables, multipleDeclarations, patterns);
            resolved.put(handlerMethod.getMethod(), spec);
            entries.add(new HandlerEntry(handlerMethod, spec, patterns, httpMethodsOf(info)));
        }

        this.specs = Map.copyOf(resolved);

        AuditReport audited = new AuditReport(
                entries.size(),
                countBy(entries, e -> e.spec().grade(), AuthGrade.class),
                countBy(entries, e -> e.spec().group(), AuthGroup.class),
                describeAll(entries, e -> e.spec().grade() == AuthGrade.UNCLASSIFIED),
                declarationMismatches(entries),
                List.copyOf(multipleDeclarations));
        this.report = audited;
        return audited;
    }

    private static boolean isOwnHandler(HandlerMethod handlerMethod) {
        Class<?> beanType = handlerMethod.getBeanType();
        return beanType != null && beanType.getName().startsWith(BASE_PACKAGE + ".");
    }

    private GradeSpec specOf(HandlerMethod handlerMethod, Set<String> pathVariables,
                             List<String> multipleDeclarations, List<String> patterns) {
        AuthOwner owner = handlerMethod.getMethodAnnotation(AuthOwner.class);
        AuthRequired required = handlerMethod.getMethodAnnotation(AuthRequired.class);
        InternalApi internal = handlerMethod.getMethodAnnotation(InternalApi.class);
        PublicApi publicApi = handlerMethod.getMethodAnnotation(PublicApi.class);

        long declared = Arrays.stream(new Object[]{owner, required, internal, publicApi})
                .filter(java.util.Objects::nonNull).count();
        if (declared > 1) {
            multipleDeclarations.add(describe(handlerMethod, patterns, null)
                    + " — 등급 어노테이션이 " + declared + "개 달려 있다 (정확히 하나여야 한다)");
        }

        AuthGroupOf classGroup = handlerMethod.getBeanType().getAnnotation(AuthGroupOf.class);
        AuthGroup inherited = (classGroup == null || classGroup.value() == AuthGroup.INHERIT)
                ? AuthGroup.DEFAULT : classGroup.value();

        if (owner != null) {
            AuthGroup group = owner.group() == AuthGroup.INHERIT ? inherited : owner.group();
            return GradeSpec.authOwner(group, owner.userIdPath(), owner.resolver(), owner.resourceIdPath(),
                    mismatchDetailOf(owner, pathVariables));
        }
        if (required != null) {
            return GradeSpec.authRequired(required.group() == AuthGroup.INHERIT ? inherited : required.group());
        }
        if (internal != null) {
            return GradeSpec.internalApi(inherited, internal.verifiedBy());
        }
        if (publicApi != null) {
            return GradeSpec.publicApi(inherited, publicApi.reason());
        }
        return GradeSpec.unclassified(inherited);
    }

    private static String mismatchDetailOf(AuthOwner owner, Set<String> pathVariables) {
        boolean usesResolver = owner.resolver() != OwnerResolver.None.class;
        if (usesResolver) {
            if (owner.resourceIdPath().isBlank()) {
                return "resolver=" + owner.resolver().getSimpleName()
                        + " 를 지정했으나 resourceIdPath 가 비어 있다 (경로 변수: " + pathVariables + ")";
            }
            if (!pathVariables.contains(owner.resourceIdPath())) {
                return "resourceIdPath=\"" + owner.resourceIdPath()
                        + "\" 가 경로 템플릿에 없다 (실제 경로 변수: " + pathVariables + ")";
            }
            return null;
        }
        if (!pathVariables.contains(owner.userIdPath())) {
            return "userIdPath=\"" + owner.userIdPath()
                    + "\" 가 경로 템플릿에 없다 (실제 경로 변수: " + pathVariables + ")";
        }
        return null;
    }

    private static List<String> declarationMismatches(List<HandlerEntry> entries) {
        return entries.stream()
                .filter(e -> e.spec().declarationMismatch())
                .map(e -> e.describe() + " — " + e.spec().declarationMismatchDetail())
                .toList();
    }

    private void logAudit(AuditReport audited) {
        for (String line : audited.unclassified()) {
            log.error("[AUTHZ] 미분류 엔드포인트 - {}", line);
        }
        audited.declarationMismatches()
                .forEach(line -> log.error("[AUTHZ] 선언-경로 불일치(DECLARATION_MISMATCH) - {}", line));
        audited.multipleDeclarations()
                .forEach(line -> log.error("[AUTHZ] 등급 중복 선언 - {}", line));

        log.info("[AUTHZ] 기동 감사 완료 - 핸들러 {}건 | 등급 {} | 그룹 {} | 미분류 {}건 · 선언불일치 {}건 · 중복선언 {}건",
                audited.handlerCount(), audited.gradeCounts(), audited.groupCounts(),
                audited.unclassified().size(), audited.declarationMismatches().size(),
                audited.multipleDeclarations().size());
    }

    private static List<String> patternsOf(RequestMappingInfo info) {
        if (info.getPathPatternsCondition() != null) {
            return info.getPathPatternsCondition().getPatterns().stream()
                    .map(PathPattern::getPatternString).sorted().toList();
        }
        if (info.getPatternsCondition() != null) {
            return info.getPatternsCondition().getPatterns().stream().sorted().toList();
        }
        return List.of();
    }

    private static Set<String> pathVariablesOf(List<String> patterns) {
        Set<String> names = new LinkedHashSet<>();
        for (String pattern : patterns) {
            Matcher matcher = PATH_VARIABLE.matcher(pattern);
            while (matcher.find()) {
                names.add(matcher.group(1));
            }
        }
        return names;
    }

    private static Set<HttpMethod> httpMethodsOf(RequestMappingInfo info) {
        Set<RequestMethod> declared = info.getMethodsCondition().getMethods();
        if (declared.isEmpty()) {
            return Arrays.stream(RequestMethod.values())
                    .map(m -> HttpMethod.valueOf(m.name()))
                    .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
        }
        return declared.stream()
                .map(m -> HttpMethod.valueOf(m.name()))
                .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
    }

    private static <E extends Enum<E>> Map<E, Integer> countBy(
            List<HandlerEntry> entries, java.util.function.Function<HandlerEntry, E> key, Class<E> type) {
        Map<E, Integer> counts = new EnumMap<>(type);
        for (HandlerEntry entry : entries) {
            counts.merge(key.apply(entry), 1, Integer::sum);
        }
        return Map.copyOf(counts);
    }

    private static List<String> describeAll(List<HandlerEntry> entries,
                                            java.util.function.Predicate<HandlerEntry> filter) {
        return entries.stream().filter(filter).map(HandlerEntry::describe).sorted().toList();
    }

    private static String describe(HandlerMethod handlerMethod, List<String> patterns, Set<HttpMethod> httpMethods) {
        String methods = (httpMethods == null || httpMethods.size() > 8)
                ? "ANY" : String.join("|", httpMethods.stream().map(HttpMethod::name).toList());
        return methods + " " + String.join("|", patterns)
                + " → " + handlerMethod.getBeanType().getSimpleName() + "#" + handlerMethod.getMethod().getName();
    }

    private record HandlerEntry(HandlerMethod handlerMethod, GradeSpec spec,
                                List<String> patterns, Set<HttpMethod> httpMethods) {

        String describe() {
            return ApiGradeRegistry.describe(handlerMethod, patterns, httpMethods);
        }
    }

    public record AuditReport(
            int handlerCount,
            Map<AuthGrade, Integer> gradeCounts,
            Map<AuthGroup, Integer> groupCounts,
            List<String> unclassified,
            List<String> declarationMismatches,
            List<String> multipleDeclarations) {

        public boolean hasFindings() {
            return !unclassified.isEmpty() || !declarationMismatches.isEmpty()
                    || !multipleDeclarations.isEmpty();
        }
    }
}
