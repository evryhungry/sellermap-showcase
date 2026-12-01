package sellermap.showcase.payment.iap.account;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

/** 구매 전에 서버가 사용자에게 발급한 계정 토큰. 앱이 스토어 결제에 실어 보내고, 스토어 사실에 그대로 돌아온다. */
@Entity
@Table(uniqueConstraints = @UniqueConstraint(name = "uk_iap_account_token", columnNames = {"store", "token"}))
public class IapAccountToken {

    public static final String ACTIVE = "ACTIVE";
    /** 탈퇴로 연결이 끊겼다. 이 토큰으로 온 거래는 누구에게도 지급하지 않는다. */
    public static final String UNLINKED = "UNLINKED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String store;

    @Column(nullable = false)
    private String token;

    private Long ownerId;

    @Column(nullable = false)
    private String state;

    protected IapAccountToken() {
    }

    public static IapAccountToken issue(String store, String token, Long ownerId) {
        IapAccountToken t = new IapAccountToken();
        t.store = store;
        t.token = token;
        t.ownerId = ownerId;
        t.state = ACTIVE;
        return t;
    }

    public void unlink() {
        this.state = UNLINKED;
        this.ownerId = null;
    }

    public Long getId() { return id; }
    public String getStore() { return store; }
    public String getToken() { return token; }
    public Long getOwnerId() { return ownerId; }
    public String getState() { return state; }
}
