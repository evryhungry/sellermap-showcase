package sellermap.showcase.payment.iap.ledger;

/**
 * 귀속 판정. 순수 함수이고, DB 조회는 {@link IapLedger}가 해서 결과만 넘긴다.
 * <ol>
 *   <li>거래에 토큰이 없으면 {@link #TOKEN_MISSING}, 서버가 발급한 적 없으면 {@link #TOKEN_UNKNOWN},
 *       탈퇴로 연결이 끊겼으면 {@link #TOKEN_UNLINKED}, 살아 있으면 토큰 소유자 K.</li>
 *   <li>계보 소유자 L이 이미 있으면 L = K여야 한다. 아니면 {@link #LINEAGE_OWNER_CONFLICT}.</li>
 * </ol>
 * 로그인 계정(요청자)으로 소유자를 정하거나 덮어쓰지 않는다. 요청자는 {@link #mismatch}에서 비교만 한다.
 */
public final class IapAttribution {

    private IapAttribution() {
    }

    public static final String TOKEN_UNKNOWN = "TOKEN_UNKNOWN";
    public static final String TOKEN_UNLINKED = "TOKEN_UNLINKED";
    public static final String TOKEN_MISSING = "TOKEN_MISSING";
    public static final String LINEAGE_OWNER_CONFLICT = "LINEAGE_OWNER_CONFLICT";

    /** 토큰 행 조회 결과. 없으면 null로 넘긴다. */
    public record TokenRow(Long id, boolean active, Long ownerId) {}

    /** owner와 reason 중 정확히 하나가 있다. */
    public record Decision(Long owner, String reason) {

        public Decision {
            if ((owner == null) == (reason == null)) {
                throw new IllegalArgumentException("IAP attribution decision");
            }
        }

        public boolean attributed() {
            return owner != null;
        }

        static Decision owner(Long owner) {
            return new Decision(owner, null);
        }

        static Decision quarantine(String reason) {
            return new Decision(null, reason);
        }
    }

    /** 이미 소유자가 기록된 거래는 그 귀속을 그대로 쓴다. 과거 거래의 귀속은 바뀌지 않는다. */
    public static Decision recorded(Long owner) {
        return Decision.owner(owner);
    }

    public static Decision decide(String token, TokenRow tokenRow, Long lineageOwner) {
        if (token == null || token.isEmpty()) {
            return Decision.quarantine(TOKEN_MISSING);
        }
        if (tokenRow == null) {
            return Decision.quarantine(TOKEN_UNKNOWN);
        }
        if (!tokenRow.active() || tokenRow.ownerId() == null) {
            return Decision.quarantine(TOKEN_UNLINKED);
        }
        if (lineageOwner != null && !lineageOwner.equals(tokenRow.ownerId())) {
            return Decision.quarantine(LINEAGE_OWNER_CONFLICT);
        }
        return Decision.owner(tokenRow.ownerId());
    }

    /**
     * 요청 경로(앱의 구매 검증)에서 이 거래를 요청자 원장에 반영할 수 없는가.
     * 소유자 중립 경로(요청자 null, 스토어 알림·정기 대조)는 항상 false다.
     */
    public static boolean mismatch(Decision d, Long requester) {
        return requester != null && (!d.attributed() || !d.owner().equals(requester));
    }
}
