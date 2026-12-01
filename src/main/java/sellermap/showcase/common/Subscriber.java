package sellermap.showcase.common;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;

import java.time.LocalDate;

/** 구독 상태를 가진 사용자. 웹 정기결제와 인앱 결제가 모두 이 행을 잠근 뒤 같은 필드에 결과를 반영한다. */
@Entity
public class Subscriber {

    public enum Plan { BASIC, PRO }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    private Plan plan = Plan.BASIC;

    private LocalDate expirationDate;

    private boolean autoRenewalEnabled;

    private String billingKey;

    protected Subscriber() {
    }

    public static Subscriber pro(LocalDate expirationDate, boolean autoRenewalEnabled, String billingKey) {
        Subscriber s = new Subscriber();
        s.plan = Plan.PRO;
        s.expirationDate = expirationDate;
        s.autoRenewalEnabled = autoRenewalEnabled;
        s.billingKey = billingKey;
        return s;
    }

    public static Subscriber basic() {
        return new Subscriber();
    }

    public void extendTo(LocalDate newExpirationDate) {
        this.plan = Plan.PRO;
        this.expirationDate = newExpirationDate;
    }

    public void downgrade() {
        this.plan = Plan.BASIC;
    }

    public void removeBillingKey() {
        this.billingKey = null;
    }

    /** 다음 갱신을 하지 않는다. 빌링키도 함께 지운다. */
    public void stopAutoRenewal() {
        this.autoRenewalEnabled = false;
        this.billingKey = null;
    }

    public Long getId() { return id; }
    public Plan getPlan() { return plan; }
    public LocalDate getExpirationDate() { return expirationDate; }
    public boolean isAutoRenewalEnabled() { return autoRenewalEnabled; }
    public String getBillingKey() { return billingKey; }
}
