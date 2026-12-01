package sellermap.showcase.payment.iap.web;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import sellermap.showcase.common.exception.ErrorCode;
import sellermap.showcase.payment.iap.ledger.IapEntitlementProjector;
import sellermap.showcase.payment.iap.ledger.IapPremiumSlotRepository;
import sellermap.showcase.user.entity.Subscriber;
import sellermap.showcase.payment.iap.ledger.IapLineageRepository;
import sellermap.showcase.payment.iap.ledger.IapLineageValidity;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

/**
 * 웹 구독 경로가 스토어 구독을 판별하는 유일한 입구. 웹 코드 곳곳에 스토어 조회를 흩지 않고, 구독 등록 · 주문 생성 · 청구 확정
 * 직전에 이 판정만 다시 부른다.
 *
 * <p>막는 경우는 둘이다. 스토어 구독이 지금 권한을 쥐고 있거나, 권한은 끝났어도 스토어가 결제를 재시도하는 중이다.
 * 둘 다 웹 결제를 받으면 같은 기간을 두 곳에서 청구하게 된다. 만료 · 회수 · 재시도 기한이 지난 구독은 막지 않는다.
 * 판정에 세는 계보와 유효 판정은 권한 투영과 같은 함수({@link IapLineageValidity})를 쓴다.
 *
 * <p>스토어 구독 행이 아직 없어도, 앱에서 시작한 구독 구매가 끝나지 않았으면 막는다. Apple 결제 시트가 떠 있거나 청구 뒤 서버 검증
 * 전인 짧은 창에서 웹 결제가 시작되는 것을 막기 위해서다.
 *
 * <p>웹 정기결제 원장과 맞닿는 곳도 여기 모았다. 모두 호출자가 그 사용자 행 잠금을 쥔 트랜잭션 안에서 부른다.
 * <ul>
 *   <li>{@link #storeManaged}: 구독 칸이 스토어 구독의 투영이다. 웹 갱신 배치는 이 사용자를 청구 · 강등 · 격리하지 않는다.</li>
 *   <li>{@link #afterWebDowngrade}: 웹 강등 직후 스토어 권한이 남았으면 칸을 스토어 투영으로 넘긴다.</li>
 *   <li>{@link #afterWebPosting}: 웹 결제가 칸을 웹 값으로 덮은 직후 슬롯을 지운다. 스토어 구독도 권한을 쥐고 있으면 이중 청구 경보.</li>
 * </ul>
 */
@Component
public class StoreSubscriptionGuard {

    private static final Logger log = LoggerFactory.getLogger(StoreSubscriptionGuard.class);

    private final IapLineageRepository lineages;
    private final IapPremiumSlotRepository slots;
    private final IapEntitlementProjector projector;
    private final Clock clock;
    private final boolean sandboxAllowed;

    public StoreSubscriptionGuard(IapLineageRepository lineages, IapPremiumSlotRepository slots,
                                  IapEntitlementProjector projector, Clock clock,
                                  @Value("${iap.sandbox-allowed:false}") boolean sandboxAllowed) {
        this.lineages = lineages;
        this.slots = slots;
        this.projector = projector;
        this.clock = clock;
        this.sandboxAllowed = sandboxAllowed;
    }

    /** 웹 구독 시작을 막는 사유. 앱에서 시작한 미결 구매 판정은 이 저장소에 없어 계보만 본다. */
    public Optional<ErrorCode> webStartBlock(Long owner) {
        return webStartBlock(owner, false);
    }

    /** 웹 구독 시작을 막는 사유. 호출자는 그 사용자 행 잠금을 쥔 트랜잭션 안에서 부른다. */
    public Optional<ErrorCode> webStartBlock(Long owner, boolean unresolvedStorePurchase) {
        List<StoreLineage> owned = IapLineageValidity.counted(lineages.findByOwnerId(owner), sandboxAllowed).stream()
                .map(StoreLineage::of)
                .toList();
        return webStartBlock(owned, unresolvedStorePurchase, LocalDateTime.now(clock.withZone(ZoneOffset.UTC)));
    }

    public boolean storeManaged(Long owner) {
        return slots.existsById(owner);
    }

    public void afterWebDowngrade(Subscriber u) {
        projector.project(u);
    }

    /** @return 스토어 구독도 지금 권한을 쥐고 있어 양쪽이 같은 기간을 청구했으면 true */
    public boolean afterWebPosting(Subscriber u) {
        slots.findById(u.getId()).ifPresent(slots::delete);
        boolean doubleBilled = projector.entitled(u.getId(), LocalDateTime.now(clock.withZone(ZoneOffset.UTC))).isPresent();
        if (doubleBilled) {
            // 양쪽 원장은 그대로 두고 권한은 합집합이다. 환불 판단은 운영자가 한다. 사용자는 내부 ID로만 남긴다.
            log.warn("[WEB_STORE_DOUBLE_BILLING] userId={}", u.getId());
        }
        return doubleBilled;
    }

    public static Optional<ErrorCode> webStartBlock(List<StoreLineage> owned, boolean unresolvedStorePurchase,
                                                    LocalDateTime nowUtc) {
        boolean retry = false;
        for (StoreLineage lineage : owned) {
            if (lineage.entitled(nowUtc)) {
                return Optional.of(ErrorCode.STORE_SUBSCRIPTION_ACTIVE);
            }
            if (lineage.retrying(nowUtc)) {
                retry = true;
            }
        }
        if (retry) {
            return Optional.of(ErrorCode.STORE_SUBSCRIPTION_BILLING_RETRY);
        }
        return unresolvedStorePurchase ? Optional.of(ErrorCode.STORE_SUBSCRIPTION_ACTIVE) : Optional.empty();
    }
}
