package sellermap.showcase.payment.iap.ledger;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import sellermap.showcase.payment.iap.account.IapAccountToken;
import sellermap.showcase.payment.iap.account.IapAccountTokenRepository;
import sellermap.showcase.payment.iap.apple.AppleFacts;
import sellermap.showcase.payment.iap.apple.AppleTransactionFact;
import sellermap.showcase.user.entity.Subscriber;
import sellermap.showcase.user.repo.SubscriberRepository;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Objects;

/**
 * 인앱 결제 원장. 앱이 보낸 구매 응답과 스토어가 보낸 알림은 같은 거래를 서로 다른 시점에 들고 온다.
 * 어느 쪽이 먼저 와도 지급은 한 번이어야 하므로, 두 경로 모두 {@link #apply} 하나로 들어온다.
 *
 * <p>순서는 고정이다. 잠금 밖에서 소유자를 판정하고({@link IapAttribution}), 그 소유자의 행을 잠근 뒤 다시 판정해 같을 때만
 * 거래 행을 유니크 키로 찾거나 만들고, 그 행의 상태로 지급표({@link #applyTable})를 탄다. 구독 권한은 거래가 아니라 계보의
 * 현재 상태({@link IapLineages})가 정하고, 웹 구독과 같은 칸에 투영한다({@link IapEntitlementProjector}).
 */
@Component
public class IapLedger {

    private static final int MAX_ATTEMPTS = 3;

    private final SubscriberRepository users;
    private final IapTransactionRepository transactions;
    private final IapAccountTokenRepository tokens;
    private final IapLineageRepository lineages;
    private final IapLineages lineageSync;
    private final IapEntitlementProjector projector;
    private final TransactionTemplate tx;
    private final TransactionTemplate readTx;
    private final Clock clock;
    private final boolean sandboxAllowed;

    public IapLedger(SubscriberRepository users, IapTransactionRepository transactions, IapAccountTokenRepository tokens,
                     IapLineageRepository lineages, IapLineages lineageSync, IapEntitlementProjector projector,
                     PlatformTransactionManager transactionManager, Clock clock,
                     @Value("${iap.sandbox-allowed:false}") boolean sandboxAllowed) {
        this.users = users;
        this.transactions = transactions;
        this.tokens = tokens;
        this.lineages = lineages;
        this.lineageSync = lineageSync;
        this.projector = projector;
        this.tx = new TransactionTemplate(transactionManager);
        this.readTx = new TransactionTemplate(transactionManager);
        this.readTx.setReadOnly(true);
        this.clock = clock;
        this.sandboxAllowed = sandboxAllowed;
    }

    /**
     * @param requester 앱의 구매 검증 요청이면 로그인 사용자, 스토어 알림·정기 대조처럼 소유자 중립 경로면 null.
     *                  요청자로 소유자를 정하지 않고 비교만 한다
     */
    public IapLedgerOutcome apply(IapPurchaseFact fact, Long requester) {
        for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++) {
            IapAttribution.Decision planned = readTx.execute(s -> resolve(fact));
            try {
                if (IapAttribution.mismatch(planned, requester)) {
                    return tx.execute(s -> mismatch(fact, requester));
                }
                return tx.execute(s -> decide(fact, planned, requester));
            } catch (OwnerMoved moved) {
                // 잠금 밖 판정과 잠금 안 판정이 달랐다(경합). 새 스냅샷으로 다시.
            } catch (DataIntegrityViolationException duplicate) {
                // 같은 거래·계보 행을 다른 호출이 먼저 만들었다. 다시 읽으면 그 행을 잠가 이어간다.
            }
        }
        throw new IllegalStateException("IAP attribution did not settle");
    }

    /**
     * Apple 진입점. {@code statuses}는 같은 요청에서 재조회한 구독 상태다. null(조회 실패)이면 거래 사실로만 지급하고
     * 계보 상태는 비워 둔다. 호출자는 트랜잭션 밖에서 부른다(Apple 호출을 이미 끝낸 뒤 사실만 넘긴다).
     */
    public IapLedgerOutcome applyApple(AppleFacts.Transaction transaction, AppleFacts.SubscriptionStatuses statuses,
                                       Long requester) {
        return apply(AppleTransactionFact.of(transaction, statuses), requester);
    }

    // ---- 지급 TX ----

    private IapLedgerOutcome decide(IapPurchaseFact f, IapAttribution.Decision planned, Long requester) {
        Subscriber owner = null;
        if (planned.attributed()) {   // 첫 문장이 사용자 행 잠금이다. 그 뒤의 읽기는 잠금을 얻은 이후의 상태를 본다.
            owner = users.findByIdForUpdate(planned.owner())
                    .orElseThrow(() -> new IllegalStateException("IAP owner row missing"));
        }
        IapAttribution.Decision d = resolve(f);
        if (!Objects.equals(d.owner(), planned.owner()) || IapAttribution.mismatch(d, requester)) {
            throw new OwnerMoved();
        }
        LocalDateTime now = nowUtc();
        IapTransaction row = upsertLocked(f, now);
        if (row.getOwnerId() != null && !row.getOwnerId().equals(d.owner())) {
            throw new OwnerMoved();
        }
        if (!d.attributed()) {   // 소유자 중립 경로의 격리
            if (IapTransaction.PENDING.equals(row.getState())) {
                row.quarantine(d.reason(), now);
            }
            return IapLedgerOutcome.QUARANTINED;
        }
        row.attribute(d.owner(), now);
        return applyTable(f, row, owner, now);
    }

    /** 지급표. 거래 행의 현재 상태와 이번 사실의 조합으로 결과가 하나로 정해진다. */
    private IapLedgerOutcome applyTable(IapPurchaseFact f, IapTransaction row, Subscriber owner, LocalDateTime now) {
        switch (row.getState()) {
            case IapTransaction.PENDING -> {   // 이 거래가 처음 지급되는 쪽
                IapVerdict verdict = f.classify(sandboxAllowed);
                if (verdict.isDeferred()) {    // 보류: 거래는 PENDING 그대로, 계보만 현재 사실로
                    resyncSubscription(f, row, owner, now);
                    return IapLedgerOutcome.PENDING;
                }
                if (!verdict.eligible()) {
                    row.reject(verdict.reasonCode(), now);
                    return IapLedgerOutcome.REJECTED;
                }
                if (f.revoked()) {             // 지급 전에 이미 회수된 거래
                    row.revokeBeforeGrant(now);
                    resyncSubscription(f, row, owner, now);
                    return IapLedgerOutcome.REVOKED;
                }
                grantSubscription(f, row, owner, now);
                return IapLedgerOutcome.GRANTED;
            }
            case IapTransaction.GRANTED -> {   // 같은 거래가 다시 온 쪽 (재제출, 스토어 알림)
                if (f.revoked()) {
                    revoke(f, row, owner, now);
                    return IapLedgerOutcome.REVOKED;
                }
                // 계보를 스토어의 현재 사실로 맞추기만 한다. 기간을 더하지 않는다.
                resyncSubscription(f, row, owner, now);
                return IapLedgerOutcome.ALREADY_GRANTED;
            }
            case IapTransaction.REVOKED -> {
                // 회수 취소가 없는 스토어(Google)는 다시 온 사실과 무관하게 회수를 유지한다.
                if (f.revoked() || !f.revocationReversible()) {
                    resyncSubscription(f, row, owner, now);
                    return IapLedgerOutcome.REVOKED;
                }
                if (!row.granted()) {          // 지급 전 회수가 취소됐다. 되돌릴 지급이 없으니 정상 지급
                    row.reopenUngranted(now);
                    return applyTable(f, row, owner, now);
                }
                restore(f, row, owner, now);
                return IapLedgerOutcome.ALREADY_GRANTED;
            }
            case IapTransaction.REJECTED -> {  // 다시 판정하지 않는다
                return IapLedgerOutcome.REJECTED;
            }
            default -> throw new IllegalStateException("IAP transaction state");
        }
    }

    /** 구독 지급: 계보 갱신 → 거래 GRANTED → 투영. 상태 조회가 실패했으면 거래 만료까지 임시 권한을 준다. */
    private void grantSubscription(IapPurchaseFact f, IapTransaction row, Subscriber owner, LocalDateTime now) {
        boolean provisional = !f.sandbox() || sandboxAllowed;
        IapLineage lineage = lineageSync.sync(f, owner.getId(), provisional, now);
        row.grantSubscription(lineage.getId(), now);
        projector.project(owner);
    }

    /** GRANTED → REVOKED. 이 거래의 지급만 회수하고, 권한은 계보의 현재 사실로 다시 투영한다. */
    private void revoke(IapPurchaseFact f, IapTransaction row, Subscriber owner, LocalDateTime now) {
        row.revokeGranted(now);
        resyncSubscription(f, row, owner, now);
    }

    /** REVOKED → GRANTED(환불 취소). 직전 회수가 되돌린 것만 다시 살린다. */
    private void restore(IapPurchaseFact f, IapTransaction row, Subscriber owner, LocalDateTime now) {
        row.restoreGranted(now);
        resyncSubscription(f, row, owner, now);
    }

    private void resyncSubscription(IapPurchaseFact f, IapTransaction row, Subscriber owner, LocalDateTime now) {
        if (f.lineageKey() == null) {
            return;
        }
        IapLineage lineage = lineageSync.sync(f, owner.getId(), false, now);
        row.attachLineage(lineage.getId(), now);
        projector.project(owner);
    }

    // ---- 요청자 불일치 ----

    /** 요청자의 원장에 반영할 수 없는 거래. 요청자 원장은 건드리지 않고, 귀속하지 못한 거래만 격리해 둔다. */
    private IapLedgerOutcome mismatch(IapPurchaseFact f, Long requester) {
        LocalDateTime now = nowUtc();
        IapTransaction row = upsertLocked(f, now);
        if (row.getOwnerId() != null) {
            if (row.getOwnerId().equals(requester)) {
                throw new OwnerMoved();
            }
            return IapLedgerOutcome.ACCOUNT_MISMATCH;   // 이미 다른 소유자 원장. 무변경
        }
        IapAttribution.Decision d = resolve(f);
        if (d.attributed() && d.owner().equals(requester)) {
            throw new OwnerMoved();
        }
        if (!d.attributed() && IapTransaction.PENDING.equals(row.getState())) {
            row.quarantine(d.reason(), now);
        }
        return IapLedgerOutcome.ACCOUNT_MISMATCH;
    }

    // ---- 공통 ----

    /** 소유자 후보: 기록된 거래 소유자 → 계정 토큰·계보 소유자 판정. 잠금 없는 일반 읽기다. */
    private IapAttribution.Decision resolve(IapPurchaseFact f) {
        Long recorded = transactions.findByStoreAndTransactionId(f.store(), f.transactionId())
                .map(IapTransaction::getOwnerId).orElse(null);
        if (recorded != null) {
            return IapAttribution.recorded(recorded);
        }
        IapAttribution.TokenRow tokenRow = f.accountToken() == null ? null : tokens
                .findByStoreAndToken(f.store(), f.accountToken())
                .map(t -> new IapAttribution.TokenRow(t.getId(), IapAccountToken.ACTIVE.equals(t.getState()),
                        t.getOwnerId()))
                .orElse(null);
        Long lineageOwner = f.lineageKey() == null ? null : lineages
                .findByStoreAndLineageKey(f.store(), f.lineageKey())
                .map(IapLineage::getOwnerId).orElse(null);
        return IapAttribution.decide(f.accountToken(), tokenRow, lineageOwner);
    }

    /** 거래 행을 없으면 PENDING으로 만들고, 있으면 잠가 현재 값을 읽는다. */
    private IapTransaction upsertLocked(IapPurchaseFact f, LocalDateTime now) {
        return transactions.findLocked(f.store(), f.transactionId())
                .orElseGet(() -> transactions.saveAndFlush(IapTransaction.pending(f, now)));
    }

    private LocalDateTime nowUtc() {
        return LocalDateTime.now(clock.withZone(ZoneOffset.UTC));
    }

    /** 잠금 밖 판정과 잠금 안 판정이 다르다. 트랜잭션을 되돌리고 다시 시작한다. */
    private static final class OwnerMoved extends RuntimeException {
        OwnerMoved() {
            super(null, null, false, false);
        }
    }
}
