package sellermap.showcase.payment.iap.ledger;

import sellermap.showcase.user.entity.Subscriber;

import java.time.LocalDate;

/**
 * "웹 정기결제가 구독 칸을 소유하는가"의 단일 정의. 웹 소유인 칸에 IAP 권한을 투영하면 웹 갱신 배치와 스토어가 같은 기간을 함께 청구한다.
 *
 * <p>웹 소유 = 슬롯 행 없음 ∧ 다음 중 하나
 * <ul>
 *   <li>{@link #inPeriod}: PRO ∧ 만료일 ≥ 오늘(KST). 해지했어도 기간이 남으면 소유</li>
 *   <li>{@link #renewalPending}: PRO ∧ 자동갱신 ∧ 빌링키 있음. 만료일이 지났어도 갱신 배치가 아직 청구하거나 격리 후 재시도할 수 있다</li>
 * </ul>
 */
public final class WebSubscriptionOwnership {

    private WebSubscriptionOwnership() {
    }

    public static boolean inPeriod(Subscriber u, LocalDate todayKst) {
        return u.getPlan() == Subscriber.Plan.PRO
                && u.getExpirationDate() != null && !u.getExpirationDate().isBefore(todayKst);
    }

    public static boolean renewalPending(Subscriber u) {
        return u.getPlan() == Subscriber.Plan.PRO && u.isAutoRenewalEnabled() && u.getBillingKey() != null;
    }

    public static boolean ownsSlot(Subscriber u, boolean slotRow, LocalDate todayKst) {
        if (slotRow || u == null) {
            return false;
        }
        return inPeriod(u, todayKst) || renewalPending(u);
    }
}
