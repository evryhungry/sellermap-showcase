package sellermap.showcase.iap;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import sellermap.showcase.common.Subscriber;
import sellermap.showcase.common.SubscriberRepository;

import java.time.Clock;
import java.time.LocalDateTime;

/**
 * 인앱 결제 원장. 앱이 보낸 구매 응답과 스토어가 보낸 알림은 같은 거래를 서로 다른 시점에 들고 온다.
 * 어느 쪽이 먼저 와도 지급은 한 번이어야 하므로, 두 경로 모두 이 함수 하나로 들어온다.
 *
 * <p>순서는 고정이다. 사용자 행을 잠그고, 거래 행을 유니크 키로 찾거나 만들고, 그 행의 상태로 판정한다.
 * 같은 사용자의 두 호출은 잠금에서 줄을 서고, 뒤에 온 쪽은 앞선 쪽이 커밋한 상태를 본다.
 */
@Component
public class IapLedger {

    private final SubscriberRepository users;
    private final IapTransactionRepository transactions;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final boolean sandboxAllowed;

    public IapLedger(SubscriberRepository users, IapTransactionRepository transactions,
                     PlatformTransactionManager transactionManager, Clock clock,
                     @Value("${iap.sandbox-allowed:false}") boolean sandboxAllowed) {
        this.users = users;
        this.transactions = transactions;
        this.tx = new TransactionTemplate(transactionManager);
        this.clock = clock;
        this.sandboxAllowed = sandboxAllowed;
    }

    public IapLedgerOutcome apply(IapPurchaseFact fact) {
        return tx.execute(status -> decide(fact));
    }

    private IapLedgerOutcome decide(IapPurchaseFact f) {
        // 첫 문장이 사용자 행 잠금이다. 그 뒤의 읽기는 잠금을 얻은 이후의 상태를 본다.
        Subscriber owner = users.findByIdForUpdate(f.ownerId())
                .orElseThrow(() -> new IllegalStateException("IAP owner row missing"));
        LocalDateTime now = LocalDateTime.now(clock);
        IapTransaction row = upsertLocked(f, now);
        if (!row.getOwnerId().equals(f.ownerId())) {
            return IapLedgerOutcome.ACCOUNT_MISMATCH;
        }

        switch (row.getState()) {
            case IapTransaction.PENDING -> {   // 이 거래가 처음 지급되는 쪽
                IapVerdict verdict = f.classify(sandboxAllowed);
                if (verdict.isDeferred()) {
                    return IapLedgerOutcome.PENDING;
                }
                if (!verdict.eligible()) {
                    row.reject(verdict.reasonCode(), now);
                    return IapLedgerOutcome.REJECTED;
                }
                if (f.revoked()) {             // 지급 전에 이미 회수된 거래
                    row.revoke(now);
                    return IapLedgerOutcome.REVOKED;
                }
                row.grant(now);
                project(owner, f);
                return IapLedgerOutcome.GRANTED;
            }
            case IapTransaction.GRANTED -> {   // 같은 거래가 다시 온 쪽 (재제출, 스토어 알림)
                if (f.revoked()) {
                    row.revoke(now);
                    owner.downgrade();
                    return IapLedgerOutcome.REVOKED;
                }
                // 구독을 스토어의 현재 사실로 맞추기만 한다. 기간을 더하지 않는다.
                project(owner, f);
                return IapLedgerOutcome.ALREADY_GRANTED;
            }
            case IapTransaction.REVOKED -> {
                return IapLedgerOutcome.REVOKED;
            }
            case IapTransaction.REJECTED -> {  // 다시 판정하지 않는다
                return IapLedgerOutcome.REJECTED;
            }
            default -> throw new IllegalStateException("IAP transaction state");
        }
    }

    /** 웹 구독과 같은 필드에 반영해, 권한 판정이 결제 수단을 몰라도 되게 한다. */
    private void project(Subscriber owner, IapPurchaseFact f) {
        owner.extendTo(f.expiresAt());
    }

    private IapTransaction upsertLocked(IapPurchaseFact f, LocalDateTime now) {
        return transactions.findByStoreAndTransactionId(f.store(), f.transactionId())
                .orElseGet(() -> transactions.saveAndFlush(IapTransaction.pending(f, now)));
    }
}
