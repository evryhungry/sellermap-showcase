package sellermap.showcase.payment.iap.ledger;

import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/**
 * 구독 계보 동기화. 지급 트랜잭션 안(소유자 행 잠금을 쥔 상태)에서만 부른다.
 * <ol>
 *   <li>계보 행을 없으면 unknown으로 만들고 잠가 읽는다.</li>
 *   <li>소유자는 최초 지급 때 고정한다.</li>
 *   <li>스토어 상태가 있으면 그 값으로 덮는다. 없으면(상태 조회 실패) stale로 표시하고, 지급 경로일 때만 거래 만료까지 임시 권한을 준다.</li>
 * </ol>
 */
@Component
public class IapLineages {

    private final IapLineageRepository lineages;

    public IapLineages(IapLineageRepository lineages) {
        this.lineages = lineages;
    }

    /** @param provisionalAllowed 구독 거래 지급(PENDING → GRANTED) 경로일 때만 true. 회수·재제출·알림 재동기화는 false */
    public IapLineage sync(IapPurchaseFact f, Long owner, boolean provisionalAllowed, LocalDateTime now) {
        if (f.lineageKey() == null) {
            throw new IllegalArgumentException("IAP subscription fact without lineage");
        }
        IapLineage lineage = upsertLocked(f, now);
        lineage.claimOwner(owner, now);
        IapLineageState state = f.lineageState();
        if (state != null) {
            lineage.sync(state, now);
        } else {
            if (provisionalAllowed && !f.revoked()) {
                lineage.provisional(f.productId(), f.purchaseAt(), f.expiresAt(), now);
            }
            lineage.markStale(now);
        }
        return lineage;
    }

    private IapLineage upsertLocked(IapPurchaseFact f, LocalDateTime now) {
        return lineages.findLocked(f.store(), f.lineageKey())
                .orElseGet(() -> lineages.saveAndFlush(IapLineage.unknown(f, now)));
    }
}
