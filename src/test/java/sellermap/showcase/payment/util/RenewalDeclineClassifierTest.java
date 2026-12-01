package sellermap.showcase.payment.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link RenewalDeclineClassifier} 순수 함수 단위 테스트 — 카드 측 거절(강등)과 그 외(격리)를 가르는 allowlist 판정.
 */
class RenewalDeclineClassifierTest {

    @ParameterizedTest(name = "\"{0}\" → 카드 측 거절")
    @ValueSource(strings = {
            "[1254][실시간빌링실패|잔액부족]",   // 코드 allowlist
            "[1254][기타 문구]",                // 코드만으로 판정
            "  [ 1254 ][x]",                    // 앞뒤 공백 허용
            "[9999][실시간빌링실패|한도초과]",   // 코드 미상 + 문구
            "[9999][분실카드]",
            "[9999][도난카드]",
            "[9999][거래정지카드]",
            "[9999][유효기간 오류]",
            "[9999][실시간빌링실패|정지된 카드]",    // 공백 제거 후 정지된카드
            "[9999][실시간빌링실패|분실신고 카드]",
            "[9999][카드 정지]",
            "[9999][도난 신고]",
            "잔액 부족",                        // 대괄호 없음 + 공백 포함 문구
            "한도 초과"
    })
    void cardDecline_true(String pgMessage) {
        assertThat(RenewalDeclineClassifier.isCardDecline(pgMessage)).isTrue();
    }

    @ParameterizedTest(name = "\"{0}\" → 격리(카드 측 거절 아님)")
    @NullAndEmptySource
    @ValueSource(strings = {
            "   ",
            "[1208][실시간빌링실패|미등록 가맹점]", // 가맹점 설정 오류 — 5월 운영 사례
            "[9999][실시간빌링실패|기타]",
            "[9999][실시간빌링실패|가맹점 거래정지]", // 가맹점 측 — 맨 "정지" 미매칭
            "[9999][정지]",
            "[9999][분실]",
            "[9999][도난]",
            "시스템 점검",
            "[][잔액]"
    })
    void cardDecline_false(String pgMessage) {
        assertThat(RenewalDeclineClassifier.isCardDecline(pgMessage)).isFalse();
    }

    @Test
    @DisplayName("parseInicisCode: 첫 대괄호 안 코드만 추출, 형식 불일치는 null")
    void parseInicisCode() {
        assertThat(RenewalDeclineClassifier.parseInicisCode("[1254][실시간빌링실패|잔액부족]")).isEqualTo("1254");
        assertThat(RenewalDeclineClassifier.parseInicisCode(" [ 1208 ][미등록 가맹점]")).isEqualTo("1208");
        assertThat(RenewalDeclineClassifier.parseInicisCode("잔액부족")).isNull();
        assertThat(RenewalDeclineClassifier.parseInicisCode("[]잔액부족")).isNull();
        assertThat(RenewalDeclineClassifier.parseInicisCode("[1254")).isNull();
        assertThat(RenewalDeclineClassifier.parseInicisCode(null)).isNull();
    }

    @ParameterizedTest(name = "\"{0}\" → 격리(코드는 선두 첫 대괄호 전체 일치만)")
    @ValueSource(strings = {
            "[12540][실시간빌링실패|기타]",   // 1254 접두 — 부분일치 금지
            "[01254][실시간빌링실패|기타]",   // 1254 접미 — 부분일치 금지
            "[[1254]][실시간빌링실패|기타]",  // 중첩 대괄호 → 코드 "[1254"
            "[9999][1254]",                  // 1254가 두 번째 대괄호 — 첫 대괄호만 코드
            "실시간빌링실패 [1254]",          // 선두가 대괄호가 아님
            "1254",
            "[1254",                          // 닫는 대괄호 없음
            "]1254["
    })
    void inicisCode_exactLeadingBracketOnly(String pgMessage) {
        assertThat(RenewalDeclineClassifier.isCardDecline(pgMessage)).isFalse();
    }

    @ParameterizedTest(name = "\"{0}\" → 카드 측 거절(탭·개행 등 공백 제거)")
    @ValueSource(strings = {
            "잔액\t부족",
            "잔액\n부족",
            "[9999][한도 \r\n 초과]",
            "유효기간 오류"                   // RK-11 수용 리스크: 단독 키워드 유효기간은 입력 오류성 문구도 매칭
    })
    void keyword_whitespaceStripped(String pgMessage) {
        assertThat(RenewalDeclineClassifier.isCardDecline(pgMessage)).isTrue();
    }

    // U+3000(전각 공백)·U+00A0(NBSP)은 눈에 보이지 않아 유니코드 이스케이프로 명시한다.
    @ParameterizedTest(name = "\"{0}\" → 카드 측 거절(U+3000/U+00A0 유니코드 공백 제거)")
    @ValueSource(strings = {
            "잔액\u3000부족",                            // 전각 공백
            "잔액\u00A0부족",                            // NBSP
            "[9999][한도\u3000\u00A0초과]",
            "[9999][실시간빌링실패|정지된\u00A0카드]",
            "\u3000[1254][x]",                           // 선두 전각 공백 + 코드
            "\u00A0[\u00A01254\u3000][x]"                // 선두·대괄호 안 NBSP/전각 공백 + 코드
    })
    void unicodeWhitespace_stripped(String pgMessage) {
        assertThat(RenewalDeclineClassifier.isCardDecline(pgMessage)).isTrue();
    }

    @ParameterizedTest(name = "\"{0}\" → 격리(유니코드 공백만 있거나 가맹점 측)")
    @ValueSource(strings = {
            "\u3000",
            "\u00A0\u00A0",
            "\u00A0[1208][미등록\u3000가맹점]",
            "[9999][가맹점\u00A0거래정지]"
    })
    void unicodeWhitespace_nonCard_false(String pgMessage) {
        assertThat(RenewalDeclineClassifier.isCardDecline(pgMessage)).isFalse();
    }

    @Test
    @DisplayName("parseInicisCode: U+3000/U+00A0 앞뒤 공백도 제거한다")
    void parseInicisCode_unicodeWhitespace() {
        assertThat(RenewalDeclineClassifier.parseInicisCode("\u00A0[\u30001254\u00A0][x]")).isEqualTo("1254");
        assertThat(RenewalDeclineClassifier.parseInicisCode("\u3000[1208][x]")).isEqualTo("1208");
        assertThat(RenewalDeclineClassifier.parseInicisCode("[\u3000\u00A0][x]")).isNull();
    }

    @Test
    @DisplayName("parseInicisCode: 첫 대괄호 안 전체를 코드로 보고 부분 추출하지 않는다")
    void parseInicisCode_exactToken() {
        assertThat(RenewalDeclineClassifier.parseInicisCode("[12540][x]")).isEqualTo("12540");
        assertThat(RenewalDeclineClassifier.parseInicisCode("[01254][x]")).isEqualTo("01254");
        assertThat(RenewalDeclineClassifier.parseInicisCode("[[1254]][x]")).isEqualTo("[1254");
        assertThat(RenewalDeclineClassifier.parseInicisCode("[9999][1254]")).isEqualTo("9999");
        assertThat(RenewalDeclineClassifier.parseInicisCode("x[1254]")).isNull();
    }

    // ---------- 카카오페이 정기결제 (카카오페이 결제 오류코드 v1.7) ----------

    @ParameterizedTest(name = "pgCode=\"{0}\" → 카드 측 거절(pgMessage가 일반 문구여도)")
    @ValueSource(strings = {
            "3511", "4511",                          // 계좌 잔액 부족
            "3510", "4510", "5510",                  // 사용 한도 초과
            "3406", "3504", "4406", "4504", "5504",  // 거래 정지 카드
            "3202", "4202", "5202",                  // 유효기간 경과
            "LACK_BALANCE", "NOT_ENOUGH_BALANCE",    // 머니 잔액 부족
            "LIMIT_ONE_TIME", "LIMIT_USE_PER_DAY",   // 머니 한도 초과
            " 4511 "                                 // 앞뒤 공백 허용
    })
    void kakaoPayDeclineCode_true(String pgCode) {
        assertThat(RenewalDeclineClassifier.isCardDecline(pgCode, "subscription failure!")).isTrue();
    }

    @ParameterizedTest(name = "pgCode=\"{0}\" → 격리(카드 측 사유로 확정 안 됨)")
    @ValueSource(strings = {
            "01",                       // 이 상점 이니시스 pgCode
            "-782",                     // 카카오페이 정기결제 실패(사유 미상)
            "-780",
            "4500",                     // 해지 카드 — 이니시스 allowlist에도 없는 사유
            "4505",                     // 사용 불가 카드
            "4601",                     // 이용 불가 가맹점 — 가맹점 측
            "4901",                     // 일시적인 오류
            "USER_LOCKED",              // 진행 중 거래
            "INVALID_PAYMENT_KEY",      // 결제키 만료 — 빌링키 소멸과 같은 격리
            "LIMIT_BALANCE",            // 머니 보유 한도(충전) — 결제 거절 사유 아님
            "45110",                    // 부분일치 금지
            "lack_balance"              // 대소문자 정확 일치
    })
    void kakaoPayOtherCode_false(String pgCode) {
        assertThat(RenewalDeclineClassifier.isCardDecline(pgCode, "subscription failure!")).isFalse();
    }

    @ParameterizedTest(name = "pgMessage=\"{0}\" → 카드 측 거절(카카오페이 원천사 문구)")
    @ValueSource(strings = {
            "계좌 잔액 부족",
            "계좌 잔액이 부족합니다.",
            "잔액 부족",
            "사용 한도 초과",
            "1회 한도 초과",
            "일일 결제한도 초과입니다.",
            "거래 정지 카드 - 정지 해제 후 이용 가능",
            "영구사용불가카드 - 유효기간 경과",
            "유효기간 경과 카드"
    })
    void kakaoPayDeclineMessage_true(String pgMessage) {
        assertThat(RenewalDeclineClassifier.isCardDecline("-782", pgMessage)).isTrue();
    }

    @ParameterizedTest(name = "pgMessage=\"{0}\" → 격리(카카오페이 비카드 사유 문구)")
    @ValueSource(strings = {
            "이용 불가 가맹점",
            "가맹점 한도 초과",                        // 4602 가맹점 측 — '한도초과'에 걸리지만 격리
            "[9999][실시간빌링실패|가맹점 한도초과]",
            "일시적인 오류 - 잠시 후 재시도 요망",
            "진행중인 거래가 있습니다. 잠시 후 다시 시도해 주세요.",
            "결제키 검증에 실패했습니다. 등록되지 않았거나 이미 만료된 결제키 입니다.",
            "subscription failure!"
    })
    void kakaoPayOtherMessage_false(String pgMessage) {
        assertThat(RenewalDeclineClassifier.isCardDecline("-782", pgMessage)).isFalse();
    }

    @Test
    @DisplayName("단일 인자 isCardDecline(pgMessage)는 기존 동작 그대로 — pgCode null도 동일")
    void singleArg_unchanged() {
        assertThat(RenewalDeclineClassifier.isCardDecline(null, "[1254][실시간빌링실패|잔액부족]")).isTrue();
        assertThat(RenewalDeclineClassifier.isCardDecline(null, "[1208][실시간빌링실패|미등록 가맹점]")).isFalse();
        assertThat(RenewalDeclineClassifier.isCardDecline("01", "[1208][실시간빌링실패|미등록 가맹점]")).isFalse();
        assertThat(RenewalDeclineClassifier.isCardDecline(null, null)).isFalse();
    }
}
