package sellermap.showcase.auth.presentation.guard;

import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.springframework.web.util.pattern.PathPattern;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** 런타임 핸들러 목록과 등급 선언에서 분류표를 만든다. 사람이 쓰는 문서가 아니라 생성물이다. */
final class EndpointClassificationTable {

    private EndpointClassificationTable() {
    }

    record Row(String httpMethods, String path, String handler, GradeSpec spec) {

        AuthGrade grade() {
            return spec.grade();
        }

        String key() {
            return httpMethods + " " + path;
        }
    }

    static List<Row> rows(RequestMappingHandlerMapping mapping, ApiGradeRegistry registry) {
        List<Row> rows = new ArrayList<>();
        for (Map.Entry<RequestMappingInfo, HandlerMethod> mapped : mapping.getHandlerMethods().entrySet()) {
            HandlerMethod handlerMethod = mapped.getValue();
            if (!handlerMethod.getBeanType().getName().startsWith(ApiGradeRegistry.BASE_PACKAGE + ".")) {
                continue;
            }
            RequestMappingInfo info = mapped.getKey();
            String methods = info.getMethodsCondition().getMethods().stream()
                    .map(Enum::name).sorted().collect(Collectors.joining("|"));
            String path = info.getPathPatternsCondition().getPatterns().stream()
                    .map(PathPattern::getPatternString).sorted().collect(Collectors.joining("|"));
            String handler = handlerMethod.getBeanType().getSimpleName() + "#" + handlerMethod.getMethod().getName();
            rows.add(new Row(methods.isEmpty() ? "ANY" : methods, path, handler,
                    registry.lookup(handlerMethod).orElseThrow()));
        }
        rows.sort(Comparator.comparing(Row::path).thenComparing(Row::httpMethods));
        return rows;
    }

    static String render(List<Row> rows) {
        StringBuilder sb = new StringBuilder();
        sb.append("# 엔드포인트 등급 분류표 (골든 파일)\n\n");
        sb.append("> 이 파일은 손으로 고치지 않는다. `EndpointClassificationTest`가 런타임 핸들러 목록과 등급 선언에서\n");
        sb.append("> 생성하고, 생성 결과와 다르면 테스트가 실패한다. 분류를 바꾸려면 컨트롤러의 어노테이션을 고친 뒤\n");
        sb.append("> 테스트가 출력한 `build/endpoint-classification.actual.md`로 이 파일을 교체한다.\n\n");
        sb.append("- 핸들러 ").append(rows.size()).append("건\n");
        Map<String, Long> grades = new java.util.TreeMap<>();
        rows.forEach(r -> grades.merge(r.grade().name(), 1L, Long::sum));
        sb.append("- 등급: ").append(grades.toString()).append("\n\n");
        sb.append("| # | HTTP 메서드 | 경로 | 컨트롤러#메서드 | 등급 | 그룹 | 대상 사용자 식별 | 근거 |\n");
        sb.append("|---:|---|---|---|---|---|---|---|\n");
        int n = 1;
        for (Row row : rows) {
            sb.append(String.format("| %d | `%s` | `%s` | `%s` | `%s` | `%s` | %s | %s |\n",
                    n++, row.httpMethods(), row.path(), row.handler(), row.grade(), row.spec().group(),
                    targetOf(row.spec()), row.spec().reason() == null ? "-" : row.spec().reason()));
        }
        return sb.toString();
    }

    private static String targetOf(GradeSpec spec) {
        if (spec.grade() != AuthGrade.AUTH_OWNER) {
            return "-";
        }
        return spec.usesResolver()
                ? "`{" + spec.resourceIdPath() + "}` → " + spec.resolver().getSimpleName()
                : "경로 `{" + spec.userIdPath() + "}`";
    }
}
