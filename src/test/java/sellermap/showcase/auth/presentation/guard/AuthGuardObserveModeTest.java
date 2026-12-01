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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 모든 그룹이 OBSERVE일 때: 위반은 기록되지만 요청은 하나도 막히지 않는다. */
@SpringBootTest(properties = {
        "auth.enforcement.mode.PAYMENT=OBSERVE",
        "auth.enforcement.mode.MEDIA=OBSERVE"
})
@AutoConfigureMockMvc
class AuthGuardObserveModeTest {

    @Autowired MockMvc mvc;
    @Autowired AuthViolationRecorder recorder;

    @BeforeEach
    void clear() {
        recorder.clear();
    }

    @Test
    @DisplayName("남의 userId로 환불을 요청해도 통과시키고 위반만 기록한다")
    void mismatchPassesAndIsRecorded() throws Exception {
        mvc.perform(post("/payment/refund/2").header("Authorization", "Bearer demo-1"))
                .andExpect(status().isOk());

        assertThat(recorder.recent()).singleElement().satisfies(v -> {
            assertThat(v.type()).isEqualTo(ViolationType.SUBJECT_MISMATCH);
            assertThat(v.pattern()).isEqualTo("/payment/refund/{userId}");
            assertThat(v.mode()).isEqualTo("OBSERVE");
            assertThat(v.subject()).isEqualTo(1L);
            assertThat(v.target()).isEqualTo(2L);
        });
    }

    @Test
    @DisplayName("토큰 없는 요청도 통과시키고 기록한다")
    void missingTokenPassesAndIsRecorded() throws Exception {
        mvc.perform(get("/users/1/design")).andExpect(status().isOk());

        assertThat(recorder.recent()).singleElement()
                .satisfies(v -> assertThat(v.type()).isEqualTo(ViolationType.NO_TOKEN));
    }

    @Test
    @DisplayName("남의 이미지를 지우는 요청도 통과시키고 기록한다")
    void indirectMismatchPassesAndIsRecorded() throws Exception {
        mvc.perform(delete("/images/img-2").header("Authorization", "Bearer demo-1"))
                .andExpect(status().isOk());

        assertThat(recorder.recent()).singleElement()
                .satisfies(v -> assertThat(v.type()).isEqualTo(ViolationType.SUBJECT_MISMATCH));
    }

    @Test
    @DisplayName("정상 요청은 아무것도 기록하지 않는다")
    void legitimateRequestsRecordNothing() throws Exception {
        mvc.perform(post("/payment/refund/1").header("Authorization", "Bearer demo-1")).andExpect(status().isOk());
        mvc.perform(get("/payment/plans")).andExpect(status().isOk());
        mvc.perform(get("/stores/hello")).andExpect(status().isOk());

        assertThat(recorder.recent()).isEmpty();
    }
}
