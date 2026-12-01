package sellermap.showcase.payment.util;

import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 갱신 결제 PG_PROVIDER 거절이 "카드 측 사유(확정)"인지 판정한다. 카드 측 사유만 BASIC 강등 대상이고,
 * 그 외(가맹점 설정 오류·미상 메시지 등)는 강등하지 않고 격리한다(Policy B).
 *
 * <p>이 상점은 pgCode가 항상 "01"이고 실제 이니시스 코드는 pgMessage 앞 대괄호에 있다.
 * 예: {@code [1254][실시간빌링실패|잔액부족]}, {@code [1208][실시간빌링실패|미등록 가맹점]}.
 *
 * <p>이니시스 전체 코드표를 확보하지 못해 allowlist 방식으로 운영한다. 목록 밖 거절은 격리되며
 * Slack 격리 알림으로 확인된 카드 측 코드/문구를 아래 두 상수에 추가해 확장한다.
 *
 * <p><b>카카오페이 정기결제.</b> 카카오페이는 원천사 거절 사유를 {@code method_result_code}/{@code method_result_message}로
 * 준다(카카오페이 결제 오류코드 v1.7). PortOne이 이 값을 pgCode/pgMessage에 어떻게 싣는지는 운영 실패 사례가 없어
 * 확인하지 못했으므로 두 경로를 모두 본다.
 * <ul>
 *   <li>pgMessage가 원천사 문구면 기존 문구 규칙이 그대로 잡는다(예: "계좌 잔액 부족", "사용 한도 초과",
 *       "거래 정지 카드", "유효기간 경과"). "계좌 잔액이 부족합니다."(머니 LACK_BALANCE)만 기존 문구에 안 걸려
 *       {@code 잔액이부족}을 추가했다.</li>
 *   <li>pgCode가 원천사 코드면 {@link #KAKAOPAY_DECLINE_CODES}로 정확 일치 판정한다. 이 상점 이니시스 pgCode는
 *       항상 "01"이라 겹치지 않는다.</li>
 * </ul>
 * 강등 범위는 이니시스와 같은 사유(잔액부족·한도초과·카드정지·유효기간)로 맞췄다. 그 밖의 카카오페이 거절과
 * 형식을 알 수 없는 거절은 이니시스와 똑같이 격리된다.
 */
public final class RenewalDeclineClassifier {

    /** 카드 측 거절로 확정된 이니시스 코드(pgMessage 첫 [...]). */
    private static final Set<String> CARD_DECLINE_INICIS_CODES = Set.of(
            "1254" // 잔액부족
    );

    /**
     * 카드 측 거절 문구(공백 제거 후 부분일치). 코드가 allowlist 밖이어도 이 문구가 있으면 카드 측 사유로 본다.
     * 반드시 카드 한정 문구로 둔다 — 맨 "정지"/"분실"/"도난"은 "가맹점 거래정지" 같은 가맹점 측 오류까지 매칭해
     * 전원 강등을 일으킬 수 있다.
     */
    private static final List<String> CARD_DECLINE_KEYWORDS = List.of(
            "잔액부족", "잔액이부족", "한도초과",
            "카드정지", "정지카드", "정지된카드", "거래정지카드",
            "분실카드", "분실신고", "도난카드", "도난신고",
            "유효기간"
    );

    /**
     * 카카오페이 원천사 거절 코드 중 카드 측 사유로 확정된 것(pgCode 정확 일치). 카카오페이 결제 오류코드 v1.7 기준.
     * 이니시스 allowlist와 같은 사유만 담는다 — 해지·사용불가·가맹점 측 코드는 넣지 않는다(격리).
     */
    private static final Set<String> KAKAOPAY_DECLINE_CODES = Set.of(
            // 카드: 계좌 잔액 부족
            "3511", "4511",
            // 카드: 사용 한도 초과
            "3510", "4510", "5510",
            // 카드: 거래 정지 카드
            "3406", "3504", "4406", "4504", "5504",
            // 카드: 유효기간 경과
            "3202", "4202", "5202",
            // 머니: 잔액 부족
            "LACK_BALANCE", "NOT_ENOUGH_BALANCE",
            // 머니: 1회·일일 한도 초과
            "LIMIT_ONE_TIME", "LIMIT_USE_PER_DAY"
    );

    /**
     * 카드 측 문구를 포함하지만 가맹점 측 사유인 문구(공백 제거 후 부분일치). 문구 규칙보다 먼저 보고 격리한다.
     * 예: 카카오페이 4602 "가맹점 한도 초과" — "한도초과"에 걸리지만 고객 카드 사유가 아니다.
     */
    private static final List<String> MERCHANT_SIDE_KEYWORDS = List.of(
            "가맹점한도초과"
    );

    /** 유니코드 공백(U+3000 전각 공백·U+00A0 NBSP 포함). 기본 \s·trim()은 ASCII 공백만 처리한다. */
    private static final Pattern WHITESPACE = Pattern.compile("\\s+", Pattern.UNICODE_CHARACTER_CLASS);
    private static final Pattern EDGE_WHITESPACE = Pattern.compile("^\\s+|\\s+$", Pattern.UNICODE_CHARACTER_CLASS);

    private RenewalDeclineClassifier() {
    }

    /**
     * pgCode가 카카오페이 카드 측 거절 코드이거나 pgMessage가 카드 측 거절이면 true.
     * 갱신 결제 판정은 이 메서드를 쓴다(카카오페이는 사유 코드가 pgCode로 올 수 있다).
     */
    public static boolean isCardDecline(String pgCode, String pgMessage) {
        if (pgCode != null && KAKAOPAY_DECLINE_CODES.contains(stripEdges(pgCode))) {
            return true;
        }
        return isCardDecline(pgMessage);
    }

    /** pgMessage가 카드 측 거절(코드 allowlist 또는 문구 매칭)이면 true. null/공백/미매칭은 false(격리). */
    public static boolean isCardDecline(String pgMessage) {
        if (pgMessage == null) {
            return false;
        }
        String compact = WHITESPACE.matcher(pgMessage).replaceAll("");
        if (compact.isEmpty()) {
            return false;
        }
        String code = parseInicisCode(pgMessage);
        if (code != null && CARD_DECLINE_INICIS_CODES.contains(code)) {
            return true;
        }
        for (String keyword : MERCHANT_SIDE_KEYWORDS) {
            if (compact.contains(keyword)) {
                return false;
            }
        }
        for (String keyword : CARD_DECLINE_KEYWORDS) {
            if (compact.contains(keyword)) {
                return true;
            }
        }
        return false;
    }

    /** pgMessage 첫 대괄호 안의 이니시스 코드. 대괄호로 시작하지 않거나 비어 있으면 null. */
    public static String parseInicisCode(String pgMessage) {
        if (pgMessage == null) {
            return null;
        }
        String trimmed = stripEdges(pgMessage);
        int close = trimmed.indexOf(']');
        if (!trimmed.startsWith("[") || close < 0) {
            return null;
        }
        String code = stripEdges(trimmed.substring(1, close));
        return code.isEmpty() ? null : code;
    }

    private static String stripEdges(String text) {
        return EDGE_WHITESPACE.matcher(text).replaceAll("");
    }
}
