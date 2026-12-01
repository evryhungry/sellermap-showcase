package sellermap.showcase.auth.presentation.guard;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 기본 설정: PAYMENT·MEDIA는 ENFORCE, 나머지 그룹은 값이 없어 OBSERVE. */
@SpringBootTest
@AutoConfigureMockMvc
class AuthGuardEnforceModeTest {

    @Autowired MockMvc mvc;
    @Autowired AuthViolationRecorder recorder;

    @BeforeEach
    void clear() {
        recorder.clear();
    }

    @Test
    @DisplayName("남의 userId로 환불을 요청하면 403으로 막고 기록도 남긴다")
    void refundForAnotherUserIsBlocked() throws Exception {
        mvc.perform(post("/payment/refund/2").header("Authorization", "Bearer demo-1"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("RESOURCE_OWNER_MISMATCH"));

        assertThat(recorder.recent()).singleElement()
                .satisfies(v -> assertThat(v.mode()).isEqualTo("ENFORCE"));
    }

    @Test
    @DisplayName("본인 환불은 통과한다")
    void ownRefundPasses() throws Exception {
        mvc.perform(post("/payment/refund/1").header("Authorization", "Bearer demo-1"))
                .andExpect(status().isOk());
        assertThat(recorder.recent()).isEmpty();
    }

    @Test
    @DisplayName("토큰이 없으면 401, 읽을 수 없는 토큰도 401이다")
    void missingOrInvalidTokenIsUnauthorized() throws Exception {
        mvc.perform(post("/payment/refund/1"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("AUTH_TOKEN_REQUIRED"));
        mvc.perform(post("/payment/refund/1").header("Authorization", "Bearer something-else"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_TOKEN"));
    }

    @Test
    @DisplayName("남의 이미지 삭제는 소유자 조회로 찾아 막는다")
    void deletingAnotherUsersImageIsBlocked() throws Exception {
        mvc.perform(delete("/images/img-2").header("Authorization", "Bearer demo-1"))
                .andExpect(status().isForbidden());
        mvc.perform(delete("/images/img-1").header("Authorization", "Bearer demo-1"))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("소유자를 찾을 수 없는 자원은 막지 않고 기록만 한다. 없는 자원의 응답은 핸들러 몫이다")
    void unresolvedTargetIsRecordedButNotBlocked() throws Exception {
        mvc.perform(delete("/images/unknown").header("Authorization", "Bearer demo-1"))
                .andExpect(status().isOk());

        assertThat(recorder.recent()).singleElement()
                .satisfies(v -> assertThat(v.type()).isEqualTo(ViolationType.TARGET_UNRESOLVED));
    }

    @Test
    @DisplayName("같은 위반이라도 차단으로 옮기지 않은 그룹은 통과한다")
    void groupsStillObservingAreNotBlocked() throws Exception {
        mvc.perform(get("/users/2/design").header("Authorization", "Bearer demo-1"))
                .andExpect(status().isOk());

        assertThat(recorder.recent()).singleElement().satisfies(v -> {
            assertThat(v.group()).isEqualTo(AuthGroup.USER_DESIGN);
            assertThat(v.mode()).isEqualTo("OBSERVE");
        });
    }

    @Test
    @DisplayName("공개·내부 등급은 차단 그룹 안에서도 토큰 없이 열린다")
    void tokenFreeGradesStayOpen() throws Exception {
        mvc.perform(get("/payment/plans")).andExpect(status().isOk());
        mvc.perform(post("/webhooks/store-notifications")).andExpect(status().isOk());
        assertThat(recorder.recent()).isEmpty();
    }

    @Test
    @DisplayName("프리플라이트 요청은 판정하지 않는다")
    void preflightIsNotJudged() throws Exception {
        mvc.perform(options("/payment/refund/2")
                        .header("Origin", "https://example.com")
                        .header("Access-Control-Request-Method", "POST"));
        assertThat(recorder.recent()).isEmpty();
    }
}
