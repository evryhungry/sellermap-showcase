package sellermap.showcase.auth.presentation.guard;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.context.support.StaticWebApplicationContext;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ApiGradeRegistryAuditTest {

    /** 컴포넌트 스캔에 걸리지 않도록 스테레오타입 없이 둔 테스트 전용 핸들러. */
    static class Handlers {

        @GetMapping("/undeclared")
        public String undeclared() {
            return "";
        }

        @AuthOwner(userIdPath = "sellerId")
        @GetMapping("/sellers/{userId}/orders")
        public String wrongPathVariable(@PathVariable Long userId) {
            return "";
        }

        @AuthRequired
        @PublicApi(reason = "둘 다 달았다")
        @GetMapping("/both")
        public String declaredTwice() {
            return "";
        }

        @AuthRequired
        @GetMapping("/fine")
        public String fine() {
            return "";
        }
    }

    private static RequestMappingHandlerMapping mappingOf(Class<?> handlerType) {
        StaticWebApplicationContext context = new StaticWebApplicationContext();
        context.registerSingleton("handlers", handlerType);
        RequestMappingHandlerMapping mapping = new RequestMappingHandlerMapping() {
            @Override
            protected boolean isHandler(Class<?> beanType) {
                return beanType == handlerType;
            }
        };
        mapping.setApplicationContext(context);
        mapping.afterPropertiesSet();
        return mapping;
    }

    @Test
    @DisplayName("등급 선언이 없는 핸들러는 미분류로 잡힌다")
    void undeclaredHandlerIsReportedAsUnclassified() {
        ApiGradeRegistry registry = new ApiGradeRegistry(mappingOf(Handlers.class), "false");

        ApiGradeRegistry.AuditReport audit = registry.buildAndAudit();

        assertThat(audit.handlerCount()).isEqualTo(4);
        assertThat(audit.unclassified()).singleElement().asString().contains("/undeclared");
    }

    @Test
    @DisplayName("선언한 경로 변수가 실제 경로에 없으면 선언 불일치로 잡힌다")
    void ownerPathThatDoesNotExistIsReported() {
        ApiGradeRegistry registry = new ApiGradeRegistry(mappingOf(Handlers.class), "false");

        assertThat(registry.buildAndAudit().declarationMismatches())
                .singleElement().asString().contains("sellerId").contains("/sellers/{userId}/orders");
    }

    @Test
    @DisplayName("등급을 두 개 단 핸들러는 중복 선언으로 잡힌다")
    void doubleDeclarationIsReported() {
        ApiGradeRegistry registry = new ApiGradeRegistry(mappingOf(Handlers.class), "false");

        assertThat(registry.buildAndAudit().multipleDeclarations()).singleElement().asString().contains("/both");
    }

    @Test
    @DisplayName("fail-on-unclassified가 켜져 있으면 미분류가 있을 때 기동을 멈춘다")
    void startupFailsWhenConfiguredTo() {
        ApiGradeRegistry strict = new ApiGradeRegistry(mappingOf(Handlers.class), "true");
        ApiGradeRegistry lenient = new ApiGradeRegistry(mappingOf(Handlers.class), "false");

        assertThatThrownBy(strict::afterSingletonsInstantiated).isInstanceOf(IllegalStateException.class);
        lenient.afterSingletonsInstantiated();
        assertThat(lenient.isReady()).isTrue();
    }

    @Test
    @DisplayName("설정값을 읽을 수 없으면 기동을 막지 않는 쪽으로 둔다")
    void unreadableSettingFallsBackToLenient() {
        assertThat(ApiGradeRegistry.parseFailOnUnclassified("ture")).isFalse();
        assertThat(ApiGradeRegistry.parseFailOnUnclassified(null)).isFalse();
        assertThat(ApiGradeRegistry.parseFailOnUnclassified(" ON ")).isTrue();
    }
}
