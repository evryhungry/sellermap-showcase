package sellermap.showcase.auth.presentation.guard;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import sellermap.showcase.auth.presentation.guard.EndpointClassificationTable.Row;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class EndpointClassificationTest {

    private static final Path GOLDEN = Path.of("src", "test", "resources", "golden", "endpoint-classification.md");
    private static final Path ACTUAL = Path.of("build", "endpoint-classification.actual.md");

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping mapping;

    @Autowired
    ApiGradeRegistry registry;

    private List<Row> rows;

    @BeforeEach
    void classify() {
        rows = EndpointClassificationTable.rows(mapping, registry);
    }

    @Test
    @DisplayName("생성한 분류표가 골든 파일과 같다. 새 엔드포인트가 분류 없이 들어오면 여기서 깨진다")
    void generatedTableMatchesGoldenFile() throws IOException {
        String generated = EndpointClassificationTable.render(rows);
        if (!Files.exists(GOLDEN)) {
            writeActual(generated);
            throw new AssertionError("골든 파일이 없다: " + GOLDEN + "\n생성 결과를 " + ACTUAL + " 에 떨어뜨렸다.");
        }
        String expected = normalize(Files.readString(GOLDEN, StandardCharsets.UTF_8));
        String actual = normalize(generated);
        if (!expected.equals(actual)) {
            writeActual(generated);
        }
        assertThat(actual)
                .as("""
                    분류표가 골든 파일과 다르다. 셋 중 하나다.
                      (1) 새 엔드포인트가 들어왔다: 등급 어노테이션을 선언하고 골든을 갱신한다
                      (2) 기존 엔드포인트의 등급·그룹·근거가 바뀌었다: 의도한 변경이면 골든을 갱신한다
                      (3) 엔드포인트가 사라졌다: 골든에서 그 행을 지운다
                    갱신 방법: %s 로 %s 를 교체한다.
                    """.formatted(ACTUAL, GOLDEN))
                .isEqualTo(expected);
    }

    @Test
    @DisplayName("미분류 0건이고 행 수가 기동 감사의 핸들러 수와 같다")
    void noUnclassifiedRows() {
        ApiGradeRegistry.AuditReport audit = registry.auditReport();

        assertThat(rows).hasSize(audit.handlerCount());
        assertThat(rows).filteredOn(r -> r.grade() == AuthGrade.UNCLASSIFIED).isEmpty();
        assertThat(audit.unclassified()).isEmpty();
        assertThat(audit.declarationMismatches()).isEmpty();
        assertThat(audit.multipleDeclarations()).isEmpty();
    }

    @Test
    @DisplayName("토큰 없이 열리는 등급은 모두 근거를 적었다")
    void tokenFreeGradesCarryTheirJustification() {
        for (Row row : rows) {
            if (row.spec().declaredTokenFree()) {
                assertThat(row.spec().reason())
                        .as("%s: 근거 없는 %s 분류는 그 자체가 결함이다", row.key(), row.grade())
                        .isNotBlank();
            }
        }
    }

    private static String normalize(String text) {
        return text.replace("\r\n", "\n").strip();
    }

    private static void writeActual(String generated) throws IOException {
        Files.createDirectories(ACTUAL.getParent());
        Files.writeString(ACTUAL, generated, StandardCharsets.UTF_8);
    }
}
