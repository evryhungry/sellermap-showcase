package sellermap.showcase.payment.iap.ledger;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import sellermap.showcase.user.entity.Subscriber;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.Optional;

/**
 * IAP 권한을 웹 구독과 같은 칸에 투영한다. 권한 판정이 결제 수단을 몰라도 되게 하기 위해서다.
 * 호출자는 그 사용자 행 잠금을 쥔 트랜잭션이다.
 * <ol>
 *   <li>E = 권한 있는 계보 중 validUntil이 가장 늦은 것.</li>
 *   <li>칸이 웹 소유면({@link WebSubscriptionOwnership#ownsSlot}) 건드리지 않는다.</li>
 *   <li>E가 있으면 PRO, 만료일 = E.validUntil 직전 순간의 KST 날짜, 자동갱신 = E.autoRenew. 슬롯을 만들거나 갱신한다.</li>
 *   <li>E가 없고 슬롯이 있으면 BASIC으로 내리고 슬롯을 지운다.</li>
 *   <li>슬롯도 E도 없으면 그대로 둔다.</li>
 * </ol>
 * 빌링키는 어느 분기에서도 건드리지 않는다. 기간을 합산하지 않는다.
 */
@Component
public class IapEntitlementProjector {

    public enum Result { WEB_OWNED, PROJECTED, CLEARED, UNCHANGED }

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");

    private final IapLineageRepository lineages;
    private final IapPremiumSlotRepository slots;
    private final Clock clock;
    private final boolean sandboxAllowed;

    public IapEntitlementProjector(IapLineageRepository lineages, IapPremiumSlotRepository slots, Clock clock,
                                   @Value("${iap.sandbox-allowed:false}") boolean sandboxAllowed) {
        this.lineages = lineages;
        this.slots = slots;
        this.clock = clock;
        this.sandboxAllowed = sandboxAllowed;
    }

    public Result project(Subscriber u) {
        LocalDateTime now = LocalDateTime.now(clock.withZone(ZoneOffset.UTC));
        IapPremiumSlot slot = slots.findById(u.getId()).orElse(null);
        if (WebSubscriptionOwnership.ownsSlot(u, slot != null, LocalDate.now(clock.withZone(KST)))) {
            return Result.WEB_OWNED;
        }

        Optional<IapLineage> best = entitled(u.getId(), now);
        if (best.isPresent()) {
            IapLineage e = best.get();
            LocalDate expiration = ceilKst(e.getValidUntil());
            u.projectStoreEntitlement(expiration, e.isAutoRenew());
            if (slot == null) {
                slots.save(IapPremiumSlot.of(u.getId(), e.getStore(), e.getId(), expiration, now));
            } else {
                slot.update(e.getStore(), e.getId(), expiration, now);
            }
            return Result.PROJECTED;
        }
        if (slot == null) {
            return Result.UNCHANGED;
        }
        u.clearStoreEntitlement();
        slots.delete(slot);
        return Result.CLEARED;
    }

    public Optional<IapLineage> entitled(Long owner, LocalDateTime nowUtc) {
        return IapLineageValidity.counted(lineages.findByOwnerId(owner), sandboxAllowed).stream()
                .filter(l -> l.entitledAt(nowUtc))
                .max(Comparator.comparing(IapLineage::getValidUntil).thenComparing(IapLineage::getId));
    }

    /** exclusive 종료 시각의 직전 순간이 속한 KST 날짜. 웹 칸의 만료일은 그 날짜까지 유효하므로 결제 기간을 덜 주지 않는다. */
    static LocalDate ceilKst(LocalDateTime exclusiveEndUtc) {
        return LocalDate.ofInstant(exclusiveEndUtc.toInstant(ZoneOffset.UTC).minusNanos(1), KST);
    }
}
